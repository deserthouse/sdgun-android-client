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
    /** 批 A2 / A-15：卡片上的图，最多 3 张（地址规范化过，不能用的丢掉）。决定卡片用哪种版式 */
    val pics: List<String> = emptyList(),
    /** 能用的图片地址一共几个（多于 3 个时卡片在第 3 张上标「+N」） */
    val picCount: Int = 0,
)

/**
 * 一页频道内容的结果（A-18，Codex 2026-12-01 审查 AND-01）。只有 [Ok] 算拿到了这一页——空表是合法的末页，
 * 是分页的终点；其余三种都是失败，调用方必须保住已有内容和翻页游标，不能显示成「暂无内容」。
 * 2026-12-03 实测接口：翻过末页回 `{"success":true,"code":100,"list":[]}`；
 * 业务失败回 `{"success":false,"code":0,"msg":"cat_id不可为空"}`（没有 list 字段）。
 */
sealed interface ChannelPage {
    data class Ok(val items: List<NewsItem>) : ChannelPage

    /** 请求没拿到回应：断网、超时、HTTP 错误 */
    data object Transport : ChannelPage

    /** 服务端明确回了失败（success:false） */
    data class Business(val code: Int, val message: String) : ChannelPage

    /** 拿到了回应，但不是这个接口该给的形状：HTML 错误页、缺 list、不是 JSON，或整页没有一条可用条目 */
    data object Malformed : ChannelPage
}

/** 这一种失败在界面上叫什么（给横幅和错误页用） */
fun ChannelPage.failureLabel(): String = when (this) {
    is ChannelPage.Ok -> ""
    ChannelPage.Transport -> "网络未连接"
    is ChannelPage.Business -> "服务器暂时无法提供内容"
    ChannelPage.Malformed -> "返回内容异常"
}

/**
 * 信息流接口的两个版本（批 4，2026-12-13 游客实测，审查报告 §二十五.1）：分类 1 ~ 7 只在 v2 里（v3 对它们回 0 条），
 * 今日热议 106、本周最热 79 只在 v3 里（v2 回 0 条）。条目的键两边一样，v3 多几个，[NewsRepository.parseItem] 不用改。
 */
enum class FeedApi(val endpoint: String, val cats: Set<Int>) {
    V2(NewsRepository.ENDPOINT, emptySet()),
    V3(NewsRepository.ENDPOINT_V3, setOf(106, 79));

    companion object {
        /** v3 的那两路；其余一律 v2 */
        fun forCat(catId: Int): FeedApi = entries.firstOrNull { catId in it.cats } ?: V2
    }
}

/**
 * mag1 资讯流只读客户端（游客面，无凭据；legal_boundary 10-09 定性 + 10-15 复测可用）。
 * 分页：p= 递增；该端点不返回 total_page——以返回空列表为终点（每页条数固定拉 20）。
 */
object NewsRepository {

    const val ENDPOINT = "https://mag1.sdgun.net/mag/info/v2/channel/infoListByCatId"
    /** v3 的信息流接口：哪几路走它见 [FeedApi] */
    const val ENDPOINT_V3 = "https://mag1.sdgun.net/mag/info/v3/info/infoListByCatId"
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

    /** 这一路信息流走哪个版本的接口（批 4：106、79 是 v3，其余 v2） */
    fun endpoint(catId: Int): String = FeedApi.forCat(catId).endpoint

    fun pageUrls(catId: Int, startPage: Int, pageCount: Int): List<String> =
        (startPage until startPage + pageCount.coerceIn(1, MAX_PAGES_PER_REQUEST))
            .map { "${endpoint(catId)}?cat_id=$catId&step=$PAGE_STEP&p=$it" }

    /**
     * AV-02：网络必须在 IO 线程（主线程联网抛 NetworkOnMainThreadException，
     * 曾被 runCatching 吞成 null 后文案甩锅"服务器波动"）。
     * 结果见 [ChannelPage]：失败是失败、合法空页是空页，两者不再折叠（A-18）。
     * 一次请求多页时（生产只用单页）只要有一页拿到就按拿到返回，失败的页丢弃；全失败才回失败。
     *
     * 测试注入点 [fetchOverride]：JVM 测试用它模拟失败/空页语义，整条链路都由它接管（请求不再经过 [fetchNews]）。
     * 真机链路无法可靠注入失败——HttpURLConnection 对代理失败会自动 failover 直连，
     * "死代理"在直连通的环境里等于没死（2026-10-21 AVD 实测）。
     */
    internal var fetchOverride: ((String) -> String?)? = null

    suspend fun fetchPage(catId: Int, page: Int, pageCount: Int = 1): ChannelPage =
        withContext(Dispatchers.IO) {
            var failure: ChannelPage? = null
            val out = ArrayList<NewsItem>()
            var ok = false
            val injected = fetchOverride != null
            for (url in pageUrls(catId, page, pageCount)) {
                val body = (fetchOverride ?: ::fetchNews)(url)
                val parsed = if (body == null) ChannelPage.Transport else parseChannelPage(body)
                if (parsed is ChannelPage.Ok) {
                    ok = true
                    out.addAll(parsed.items)
                } else if (failure == null) {
                    failure = parsed
                }
                if (!injected && parsed !is ChannelPage.Ok) {
                    log("page $url -> ${parsed::class.simpleName}")
                }
            }
            if (ok) ChannelPage.Ok(out) else failure ?: ChannelPage.Transport
        }

    // ── debug 构建的故障注入（广播接收器只在 debug 构建注册，见 MainActivity；这段逻辑本身 JVM 可测）──
    /** 接下来 [count] 次请求回成什么：transport（没回应）/ business（success:false）/ malformed（HTML 错误页） */
    class Fault(val kind: String, var count: Int)

    @Volatile
    internal var fault: Fault? = null

    /**
     * 上机脚本验证失败态用：`am broadcast -a io.github.deserthouse.sdgun.FAULT --es kind business --ei count 2`。
     * 写完落盘：脚本总是先注入、再冷启应用，新进程起来时由 [restoreFault] 装回来。
     */
    fun setFault(kind: String?, count: Int) {
        fault = if (kind == null || kind == "off" || count <= 0) null else Fault(kind, count)
        io.github.deserthouse.sdgun.core.model.DebugFaultStore.save(
            io.github.deserthouse.sdgun.core.model.DebugFaultStore.NEWS,
            fault?.let { "${it.kind} ${it.count}" },
        )
    }

    /** 进程起来时取回落盘的故障（只在 debug 构建调用，见 MainActivity） */
    fun restoreFault() {
        if (fault != null) return
        val parts = io.github.deserthouse.sdgun.core.model.DebugFaultStore.take(
            io.github.deserthouse.sdgun.core.model.DebugFaultStore.NEWS,
        )?.split(' ') ?: return
        val count = parts.getOrNull(1)?.toIntOrNull() ?: return
        fault = Fault(parts[0], count)
    }

    /** 日志出口（JVM 测试换掉：android.util.Log 在 JVM 里不可用） */
    internal var log: (String) -> Unit = { android.util.Log.d("SDGNews", it) }

    private sealed interface FaultOutcome {
        /** 没有故障，或者已经用完 */
        data object Miss : FaultOutcome

        /** 命中：这次请求回成 [body]；null=当成没回应。必须和 Miss 分开写——
         *  写成 `takeFault() ?: 真请求` 的话，「没回应」这个故障会直接落到真请求上（2026-12-03 av19 首轮抓到） */
        data class Hit(val body: String?) : FaultOutcome
    }

    private fun takeFault(): FaultOutcome {
        val f = fault ?: return FaultOutcome.Miss
        if (f.count <= 0) {
            fault = null
            return FaultOutcome.Miss
        }
        f.count--
        // 这份故障已经在活着的进程里用上了，落盘的那份只留给「注入后冷启」的情况，用掉就删
        io.github.deserthouse.sdgun.core.model.DebugFaultStore.save(
            io.github.deserthouse.sdgun.core.model.DebugFaultStore.NEWS, null,
        )
        log("fault ${f.kind}, ${f.count} more")
        return FaultOutcome.Hit(
            when (f.kind) {
                "transport" -> null
                "malformed" -> "<html>upstream error</html>"
                else -> """{"success":false,"code":502,"msg":"temporarily unavailable"}"""
            },
        )
    }

    private fun fetchNews(url: String): String? {
        val hit = takeFault()
        if (hit is FaultOutcome.Hit) return hit.body
        return runCatching {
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
        log("fetch fail ${it.javaClass.simpleName}: ${it.message}")
    }.getOrNull()
    }

    /** 纯函数：按 id 去重合并（旧在前）；返回合并结果与是否有新增 */
    fun mergeById(old: List<NewsItem>, fresh: List<NewsItem>): Pair<List<NewsItem>, Boolean> {
        val merged = LinkedHashMap<Long, NewsItem>()
        old.forEach { merged[it.id] = it }
        var added = false
        fresh.forEach { if (merged.put(it.id, it) == null) added = true }
        return merged.values.toList() to added
    }

    /**
     * 纯函数：一页响应 → [ChannelPage]。失败不折叠成空表（旧实现把业务失败、缺 list、非 JSON 都回成空表，
     * 聚焦页据此显示「暂无内容」、把翻页当成到了末页——A-18）。[catName] 是频道名（响应顶层的 cat_name），
     * 条目自己没带板块名时用它。
     */
    fun parseChannelPage(json: String): ChannelPage {
        val obj = try {
            JSONObject(json)
        } catch (e: Exception) {
            return ChannelPage.Malformed
        }
        if (!obj.optBoolean("success", false)) {
            return ChannelPage.Business(obj.optInt("code", 0), obj.optString("msg").trim())
        }
        val arr = obj.optJSONArray("list") ?: return ChannelPage.Malformed
        val catName = obj.optString("cat_name").trim()
        val out = ArrayList<NewsItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: return ChannelPage.Malformed
            parseItem(o, catName)?.let { out.add(it) }
        }
        // 服务端说这一页有内容、却一条都解析不出来：按「返回内容异常」处理，不冒充「暂无内容」
        return if (arr.length() > 0 && out.isEmpty()) ChannelPage.Malformed else ChannelPage.Ok(out)
    }

    /**
     * link 缺失（无可读详情页）的条目丢弃——壳只做只读浏览，无详情不进列表。
     *
     * A0-3（2026-11-30 用户真机打回）：聚焦里除第一个频道之外的四个频道（今日新帖 / 玩具交易 / 卫星 / NERF讨论；
     * 当时叫「晒照 / 市场 / 装备 / 求助」）的条目 link 是**相对路径**
     * （`/mag/circle/v1/forum/threadViewPage?tid=…`），此前要求 http 开头 → 整页丢弃 → 频道显示「暂无内容」，
     * 而接口每个频道都有二十来条。现在：相对路径按接口主机补全；type=2（论坛帖）直接拿 type_value 当帖子编号进原生帖页。
     */
    internal fun parseItem(o: JSONObject, catName: String = ""): NewsItem? {
        val id = o.optLong("id", 0L)
        val rawLink = o.optString("link").trim()
        val link = if (rawLink.startsWith("/")) "$RELATIVE_BASE$rawLink" else rawLink
        if (id <= 0 || !link.startsWith("http")) return null
        // WP1-A：目标派生（一次）——Thread 原生；Web 且站方主机 = Article 受控容器；其余 = External 系统交接。
        // InfoId(id) 不冒充 tid。
        // 2026-12-12（独立复审 R7-14）：「站方」按主机名判（UrlRules.isSiteHost）。原来看整条地址里有没有 sdgun.com.cn / sdgun.net
        // 这两个子串——`https://外站/页?ref=sdgun.net` 也被当成站方文章，在应用内带着论坛 Cookie 的网页组件里打开。
        // 现网的形态实测过（2026-12-12：五个频道 187 条，站方文章全在 mag1.sdgun.net），去向一条不变
        val threadTid = o.optString("type_value").toLongOrNull()?.takeIf { it > 0 && o.optInt("type", 0) == 2 }
        val target = if (threadTid != null) FeedTarget.Thread(threadTid) else when (val t = io.github.deserthouse.sdgun.core.navigation.TargetParser.parse(link)) {
            is io.github.deserthouse.sdgun.core.navigation.Target.Thread ->
                FeedTarget.Thread(t.tid, t.pid)
            is io.github.deserthouse.sdgun.core.navigation.Target.Web ->
                if (io.github.deserthouse.sdgun.web.UrlRules.isSiteHost(link)) FeedTarget.Article(link)
                else FeedTarget.External(link)
            else -> FeedTarget.External(link)
        }
        // 「最新」频道的条目带 user{head} 与顶层的 user_name / user_id；四个板块频道的条目只有 user_id
        val user = o.optJSONObject("user")
        val name = listOfNotNull(user?.optString("name"), user?.optString("user_name"), o.optString("user_name"))
            .firstOrNull { it.isNotBlank() && it != "null" }?.trim()
        val uid = (user?.optLong("id") ?: 0L).takeIf { it > 0 }
            ?: o.optLong("user_id", 0L).takeIf { it > 0 }
        val pics = cardPics(o)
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
            pics = pics.take(3),
            picCount = pics.size,
        )
    }

    /**
     * 批 A2 / A-15：卡片能用的图片地址，按接口里的顺序，重复的只留第一个。
     * 每张优先取缩略图地址（tburl），没有再取 url（2026-12-08 实测：接口的 tburl 与 url 是同一个地址，没有单独的小图）；
     * 空的、不是 http(s) 的、条目不是对象的都丢掉。
     */
    internal fun cardPics(o: JSONObject): List<String> {
        val arr = o.optJSONArray("pics_arr") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val u = p.optString("tburl").ifBlank { p.optString("url") }
            val n = io.github.deserthouse.sdgun.core.image.normalizeImageUrl(u) ?: continue
            if (n !in out) out.add(n)
        }
        return out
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
