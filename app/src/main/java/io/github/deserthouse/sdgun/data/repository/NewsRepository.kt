package io.github.deserthouse.sdgun.data.repository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** 资讯条目（AF-01）：infoListByCatId 字段归一化 */
/** WP1-A（A1104-U01）：资讯条目的内容目标（解析一次；null=不可点） */
sealed interface FeedTarget {
    /** 论坛帖（tid 从已证 URL 派生；InfoId 不冒充 tid） */
    data class Thread(val tid: Long, val pid: Long? = null) : FeedTarget

    /** 站内可识别但非帖（官方文章/资讯详情等）——受控容器承载 */
    data class Article(val url: String) : FeedTarget

    /** 真外站——系统交接 */
    data class External(val url: String) : FeedTarget
}

data class NewsItem(
    val id: Long,
    val title: String,
    val summary: String,
    val coverUrl: String?,
    val source: String,
    val timeText: String?,
    val comments: Int?,
    val link: String,
    /** WP1-A：目标（parseItem 内由 link 经 TargetParser 派生一次；null=不可点） */
    val target: FeedTarget? = null,
    /** A0-6：作者（卡片上显示头像与名字、可点进资料页）。四个板块频道的条目只带 user_id，没有名字和头像 */
    val authorId: Long? = null,
    val authorName: String? = null,
    val authorAvatar: String? = null,
)

/**
 * mag1 资讯流只读客户端（游客面，无凭据；legal_boundary 10-09 定性 + 10-15 复测可用）。
 * 分页：p= 递增；该端点不返回 total_page——以返回空列表为终点（每页条数固定拉 20）。
 */
object NewsRepository {

    const val ENDPOINT = "https://mag1.sdgun.net/mag/info/v2/channel/infoListByCatId"
    const val PAGE_STEP = 20
    const val MAX_PAGES_PER_REQUEST = 2

    private val cache = HashMap<Int, Pair<Long, List<NewsItem>>>()
    private const val TTL_MS = 30L * 60 * 1000

    fun cached(catId: Int): List<NewsItem>? {
        synchronized(cache) {
            val (stamp, list) = cache[catId] ?: return null
            return if (System.currentTimeMillis() - stamp < TTL_MS) list else null
        }
    }

    fun putCache(catId: Int, list: List<NewsItem>) {
        synchronized(cache) { cache[catId] = System.currentTimeMillis() to list }
    }

    fun pageUrls(catId: Int, startPage: Int, pageCount: Int): List<String> =
        (startPage until startPage + pageCount.coerceIn(1, MAX_PAGES_PER_REQUEST))
            .map { "$ENDPOINT?cat_id=$catId&step=$PAGE_STEP&p=$it" }

    /**
     * AV-02：网络必须在 IO 线程（主线程联网抛 NetworkOnMainThreadException，
     * 曾被 runCatching 吞成 null 后文案甩锅"服务器波动"）。
     * 返回 null=请求失败（调用方保留旧内容）；空列表=成功但无数据（真分页终点）。
     */
    /**
     * 测试注入点：JVM 测试用它模拟失败/空页语义。
     * 真机链路无法可靠注入失败——HttpURLConnection 对代理失败会自动 failover 直连，
     * "死代理"在直连通的环境里等于没死（2026-10-21 AVD 实测）。
     */
    internal var fetchOverride: ((String) -> String?)? = null

    suspend fun fetchPage(catId: Int, page: Int, pageCount: Int = 1): List<NewsItem>? =
        withContext(Dispatchers.IO) {
            var anySuccess = false
            val out = ArrayList<NewsItem>()
            for (url in pageUrls(catId, page, pageCount)) {
                val body = (fetchOverride ?: ::fetchNews)(url) ?: continue
                anySuccess = true
                out.addAll(parseNewsList(body))
            }
            if (anySuccess) out else null
        }

    private fun fetchNews(url: String): String? = runCatching {
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 12000
        conn.readTimeout = 15000
        conn.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Linux; Android 16; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36",
        )
        conn.setRequestProperty("Accept", "application/json")
        conn.inputStream.use { it.bufferedReader().readText() }
    }.onFailure {
        android.util.Log.d("SDGNews", "fetch fail ${it.javaClass.simpleName}: ${it.message}")
    }.getOrNull()

    /** 纯函数：按 id 去重合并（旧在前）；返回合并结果与是否有新增 */
    fun mergeById(old: List<NewsItem>, fresh: List<NewsItem>): Pair<List<NewsItem>, Boolean> {
        val merged = LinkedHashMap<Long, NewsItem>()
        old.forEach { merged[it.id] = it }
        var added = false
        fresh.forEach { if (merged.put(it.id, it) == null) added = true }
        return merged.values.toList() to added
    }

    /** 纯函数：解析资讯列表；fail-closed 空列表。[catName] 是频道名（响应顶层的 cat_name），条目自己没带板块名时用它 */
    fun parseNewsList(json: String): List<NewsItem> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val obj = JSONObject(json)
            if (!obj.optBoolean("success", false)) return emptyList()
            val arr = obj.optJSONArray("list") ?: return emptyList()
            val catName = obj.optString("cat_name").trim()
            val out = ArrayList<NewsItem>()
            for (i in 0 until arr.length()) {
                parseItem(arr.optJSONObject(i) ?: continue, catName)?.let { out.add(it) }
            }
            out
        }.getOrDefault(emptyList())
    }

    /**
     * link 缺失（无可读详情页）的条目丢弃——壳只做只读浏览，无详情不进列表。
     *
     * A0-3（2026-11-30 用户真机打回）：聚焦里「晒照 / 市场 / 装备 / 求助」四个频道的条目 link 是**相对路径**
     * （`/mag/circle/v1/forum/threadViewPage?tid=…`），此前要求 http 开头 → 整页丢弃 → 频道显示「暂无内容」，
     * 而接口每个频道都有二十来条。现在：相对路径按接口主机补全；type=2（论坛帖）直接拿 type_value 当帖子编号进原生帖页。
     */
    internal fun parseItem(o: JSONObject, catName: String = ""): NewsItem? {
        val id = o.optLong("id", 0L)
        val rawLink = o.optString("link").trim()
        val link = if (rawLink.startsWith("/")) "$RELATIVE_BASE$rawLink" else rawLink
        if (id <= 0 || !link.startsWith("http")) return null
        // WP1-A：目标派生（一次）——Thread 原生；Web 且站方域（bbs/app/mag1）=Article
        // 受控容器；其余=External 系统交接。InfoId(id) 不冒充 tid。
        val threadTid = o.optString("type_value").toLongOrNull()?.takeIf { it > 0 && o.optInt("type", 0) == 2 }
        val target = if (threadTid != null) FeedTarget.Thread(threadTid) else when (val t = io.github.deserthouse.sdgun.core.navigation.TargetParser.parse(link)) {
            is io.github.deserthouse.sdgun.core.navigation.Target.Thread ->
                FeedTarget.Thread(t.tid, t.pid)
            is io.github.deserthouse.sdgun.core.navigation.Target.Web ->
                if (link.contains("sdgun.com.cn") || link.contains("sdgun.net")) FeedTarget.Article(link)
                else FeedTarget.External(link)
            else -> FeedTarget.External(link)
        }
        // 「最新」频道的条目带 user{head} 与顶层的 user_name / user_id；四个板块频道的条目只有 user_id
        val user = o.optJSONObject("user")
        val name = listOfNotNull(user?.optString("name"), user?.optString("user_name"), o.optString("user_name"))
            .firstOrNull { it.isNotBlank() && it != "null" }?.trim()
        val uid = (user?.optLong("id") ?: 0L).takeIf { it > 0 }
            ?: o.optLong("user_id", 0L).takeIf { it > 0 }
        return NewsItem(
            id = id,
            title = o.optString("title").trim(),
            // A24-07 摘要清洗：剥"本帖最后由…编辑"痕迹（装机走查实测上屏）
            summary = cleanSummary(o.optString("des")),
            coverUrl = firstCover(o),
            source = o.optString("forum_name").trim().ifBlank { catName },
            timeText = o.optString("publish_time_str").takeIf { it.isNotBlank() },
            comments = if (o.has("comment_count")) o.optInt("comment_count") else null,
            link = link,
            target = target,
            authorId = uid,
            authorName = name,
            authorAvatar = listOfNotNull(user?.optString("head"), o.optString("user_head"))
                .firstOrNull { it.isNotBlank() && it != "null" },
        )
    }

    /** 相对路径的 link 按接口所在主机补全（infoListByCatId 在 mag1） */
    private const val RELATIVE_BASE = "https://mag1.sdgun.net"

    /**
     * 摘要清洗（A24-07）：剥编辑痕迹前缀"本帖最后由 X 于 …[编辑]"与 @提及行首痕迹。
     * 纯函数 JVM 可测；不改动 des 原文语义，只去版式噪声。
     */
    internal fun cleanSummary(raw: String): String {
        // WP9/N1：HTML 实体解码（服务端 des 含 &amp; 等实体，直出上屏=乱码）
        // 迭代解码（服务端实测存在双重转义 &amp;amp;——单次不解干净；上限 3 轮防死循环）
        var raw2 = raw
        var round = 0
        while (round < 3) {
            val prev = raw2
            raw2 = raw2
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ")
            if (raw2 == prev) break
            round++
        }
        var s = raw2.trim()
        // 迭代剥：组合前缀（[分类] 本帖最后由…编辑 正文）需多轮直到稳定
        while (true) {
            val prev = s
            s = s.replace(Regex("""^本帖最后由[^于]{1,24}于[^编]{1,40}编辑\s*"""), "")
            s = s.replace(Regex("""^\[[^\]]{1,20}\]\s*"""), "")
            if (s == prev) break
        }
        return s.trim()
    }

    private fun firstCover(o: JSONObject): String? {
        val arr = o.optJSONArray("pics_arr") ?: return null
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            // C1：实际字段是 url/tburl（实测 API 无 pic 字段——此前恒空，封面从未显示）
            val u = p.optString("url").ifBlank { p.optString("tburl") }
            // A0-4：统一走地址规范化（一部分封面是站点域名下的明文图片代理地址，此前被应用自己拦掉 → 留白框）
            io.github.deserthouse.sdgun.core.image.normalizeImageUrl(u)?.let { return it }
        }
        return null
    }
}
