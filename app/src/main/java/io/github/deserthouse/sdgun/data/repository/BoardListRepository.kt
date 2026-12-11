package io.github.deserthouse.sdgun.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * forumView 板块帖子列表客户端（G2-A04，R-A0 实测）：
 * - app 域 forumView 游客/登录态均通（fid/p/step/order）。
 * - forumDetail 给板块元数据+orders 枚举+threadtypes 筛选。
 * - order 官方枚举：空=默认/最新 lastpost/热门 heat/热帖 hot/发帖时间 dateline/回复 replies/查看 views。
 * - step 被服务端忽略（恒返满页 ~49/页），total_page 为权威分页。
 */
object BoardListRepository {

    const val BASE = "https://app.sdgun.com.cn/mag/circle/v1/forum"

    /** 官方排序枚举（forumDetail.orders 同源） */
    val ORDERS = listOf(
        "" to "默认",
        "lastpost" to "最新",
        "heat" to "热门",
        "hot" to "热帖",
        "dateline" to "发帖时间",
        "replies" to "回复",
        "views" to "查看",
    )

    data class ThreadRow(
        val tid: Long,
        val title: String,
        val authorName: String?,
        val authorId: Long?,
        val avatarUrl: String?,
        val coverUrl: String?,
        val replyCount: String?,
        val viewCount: String?,
        val lastReplyTime: String?,
        val isTop: Boolean,
        val isDigest: Boolean,
        val applaudCount: String?,
        /** WP2-A：真实 des 摘要（仅服务端携带且非空；不捏造、不 subject 回退） */
        val summary: String? = null,
        /** WP2-A：pics 数组计数（>1 行内角标；coverUrl=首图） */
        val picCount: Int = 0,
        /** 这条帖子的分类编号（接口的 typeid；没有 = null）。板块页选了分类之后按它在客户端过滤，见 [filterTyped] */
        val typeId: String? = null,
    )

    data class BoardMeta(
        val fid: Long,
        val name: String,
        val iconUrl: String?,
        val postToday: String?,
        val threadCount: String?,
        val postCount: String?,
        val orders: List<Pair<String, String>>, // value to label
        val threadTypes: List<Pair<String, String>>, // typeid to name
        /** 批 A2 / A-16：板块简介（des）。游客的板块树里这个字段全是空的，只有这里有 */
        val description: String? = null,
    )

    data class PageResult(
        val rows: List<ThreadRow>,
        val page: Int,
        val totalPages: Int,
        /** 2026-10-22 实测：登录限定板块 success=false + msg="尚未登录"（无 list 字段） */
        val authRequired: Boolean = false,
        /** success=false 时的服务端消息（权限不足等） */
        val errorMsg: String? = null,
        /** 一行都没有时界面写的那句话；null = 用默认的「该板块暂无帖子」（选了分类时是「这个分类最近没有帖子」） */
        val emptyHint: String? = null,
    )

    /**
     * 解析 forumView JSON → 行列表（纯函数，JVM 可测）。
     * 形态不对（不是 JSON、没有 list 数组）也回空列表——一页是不是「真的空」要用 [parsePage] 判断。
     */
    fun parseRows(json: String): List<ThreadRow> {
        val arr = runCatching { JSONObject(json).optJSONArray("list") }.getOrNull() ?: return emptyList()
        return runCatching { rowsOf(arr) }.getOrDefault(emptyList())
    }

    private fun rowsOf(arr: JSONArray): List<ThreadRow> =
        (0 until arr.length()).mapNotNull { i ->
                val r = arr.optJSONObject(i) ?: return@mapNotNull null
                val tid = r.optLong("tid", 0L)
                // 标题含裸 HTML（实测 <img src=…> 直出上屏）——剥标签只留文本，实体还原
                // （2026-12-10，独立复审 R1-07：标题里的 &quot; &amp; 原来照原样上屏）
                val title = HtmlText.plain(r.optString("title")).trim()
                if (tid <= 0 || title.isBlank()) return@mapNotNull null
                ThreadRow(
                    tid = tid,
                    title = title,
                    authorName = r.optString("user_name").takeIf { it.isNotBlank() && it != "null" },
                    authorId = r.optLong("user_id", 0L).takeIf { it > 0 },
                    avatarUrl = r.optString("user_head").takeIf { it.startsWith("http") },
                    coverUrl = firstPic(r),
                    // A24-07 字段实测（forumView 真响应）：reply_count（字符串）而非 replies；
                    // last_reply_time=unix 秒需格式化（原样泄漏时间戳上屏属缺陷）
                    replyCount = r.optString("reply_count").takeIf { it.isNotBlank() && it != "null" },
                    viewCount = r.optString("click").takeIf { it.isNotBlank() && it != "null" },
                    lastReplyTime = r.optString("last_reply_time")
                        .takeIf { it.isNotBlank() && it != "null" }
                        ?.let { relativeTime(it) },
                    isTop = r.optInt("is_top", 0) > 0,
                    isDigest = r.optInt("digest", 0) > 0,
                    applaudCount = r.optString("applaud_count").takeIf { it.isNotBlank() && it != "null" },
                    summary = r.optString("des").takeIf { it.isNotBlank() && it != "null" },
                    picCount = r.optJSONArray("pics")?.length() ?: 0,
                    typeId = r.optString("typeid").takeIf { it.isNotBlank() && it != "null" },
                )
            }

    /**
     * 一页原始列表的 JSON → 结果（纯函数，JVM 可测）。
     *
     * null = 形态不对：不是 JSON 对象、成功却没有 list 数组、或者 list 里有东西却一行都认不出来（字段改名）。
     * 这几种按「没取到」报（第一页出失败和重试，后面某一页出失败行），不冒充空页——此前解析失败一律回空列表，
     * 网关页 / 拦截页到了界面上就是「该板块暂无帖子」或者列表无声到头（2026-12-10，独立复审 R1-01）。
     *
     * 什么算合法（2026-12-10 实测 forumView）：正常页和翻过头的页都是 success=true + list 数组（到头之后 list 是空的）；
     * 板块不存在是 success=false + msg，没有 list。success=false 按消息分型（登录限定板块 → [PageResult.authRequired]）。
     */
    fun parsePage(json: String, page: Int): PageResult? {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (!obj.optBoolean("success", true)) {
            val msg = obj.optString("msg").takeIf { it.isNotBlank() } ?: "服务端拒绝访问"
            return PageResult(
                rows = emptyList(), page = page, totalPages = page,
                authRequired = msg.contains("登录"), errorMsg = msg,
            )
        }
        val arr = obj.optJSONArray("list") ?: return null
        val rows = rowsOf(arr)
        if (rows.isEmpty() && arr.length() > 0) return null
        // forumView 信封无 total_page 字段（2026-10-22 实测 fid=198 翻到 p=49 空页）：
        // 末页以空 list 标记，翻页依据=本页有行则可尝试下一页
        return PageResult(rows, page, if (rows.isEmpty()) page else page + 1)
    }

    /** unix 秒 → "yyyy-M-d HH:mm"；非纯数字（已是格式化文本）原样保留（JVM 可测） */
    fun formatUnixTime(raw: String): String =
        runCatching {
            val sec = raw.toLong()
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = sec * 1000 }
            java.text.SimpleDateFormat("yyyy-M-d HH:mm", java.util.Locale.CHINA).format(cal.time)
        }.getOrDefault(raw)

    /**
     * B1-7：相对时间——刚刚/N 分钟前/N 小时前/N 天前，≥7 天回落绝对时间。
     * 非纯数字原样保留；未来时间（时钟偏差）按「刚刚」处理不出现负数。
     * nowMillis 注入供 JVM 测试。
     */
    fun relativeTime(raw: String, nowMillis: Long = System.currentTimeMillis()): String {
        val sec = raw.toLongOrNull() ?: return raw
        val diffMin = (nowMillis / 1000 - sec) / 60
        return when {
            diffMin < 1 -> "刚刚"
            diffMin < 60 -> "$diffMin 分钟前"
            diffMin < 60 * 24 -> "${diffMin / 60} 小时前"
            diffMin < 60 * 24 * 7 -> "${diffMin / 60 / 24} 天前"
            else -> formatUnixTime(raw)
        }
    }

    private fun firstPic(r: JSONObject): String? {
        val arr = r.optJSONArray("pics") ?: return null
        for (i in 0 until arr.length()) {
            val u = arr.optString(i)
            if (u.startsWith("http")) return u
        }
        return null
    }

    /** 解析 forumDetail JSON → 板块元数据（纯函数，JVM 可测） */
    fun parseBoardMeta(json: String): BoardMeta? {
        return try {
            val obj = JSONObject(json)
            val d = obj.optJSONObject("data") ?: return null
            val fid = d.optLong("fid", 0L)
            val name = d.optString("name")
            if (fid <= 0 || name.isBlank()) return null
            val orders = mutableListOf<Pair<String, String>>()
            d.optJSONArray("orders")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    orders.add((o.optString("value") to o.optString("name")))
                }
            }
            val types = mutableListOf<Pair<String, String>>()
            // A1（三轮审查跨域发现）：threadtypes 真实存在三种形态，三优先级依次尝试——
            // ① data.types.types = [{id, name}]（官方规范数组，fid=175/54 等字典板块）
            // ② threadtypes.types = {"204": "集优质内容…"}（threadtypes 内嵌键值对）
            // ③ threadtypes = {key: {name: "…"}}（旧假设形态，兼容兜底）
            // 旧代码只走 ③——字典板块 4/5 分类筛选恒空（实采 fd_175 模拟 parse 得 [("types","")]）
            d.optJSONObject("types")?.optJSONArray("types")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optInt("id", 0)
                    val name = o.optString("name")
                    if (id > 0 && name.isNotBlank()) types.add("$id" to name)
                }
            }
            if (types.isEmpty()) {
                d.optJSONObject("threadtypes")?.optJSONObject("types")?.let { inner ->
                    inner.keys().asSequence().forEach { k ->
                        val name = inner.optString(k)
                        if (k.isNotBlank() && name.isNotBlank()) types.add(k to name)
                    }
                }
            }
            if (types.isEmpty()) {
                d.optJSONObject("threadtypes")?.let { tt ->
                    tt.keys().asSequence().forEach { k ->
                        val v = tt.optJSONObject(k)
                        if (v != null) types.add(k to v.optString("name"))
                    }
                }
            }
            BoardMeta(
                fid = fid, name = name,
                iconUrl = d.optString("icon").takeIf { it.startsWith("http") },
                postToday = d.optString("post_today").takeIf { it.isNotBlank() },
                threadCount = d.optString("thread").takeIf { it.isNotBlank() },
                postCount = d.optString("post").takeIf { it.isNotBlank() },
                orders = orders, threadTypes = types,
                description = d.optString("des").takeIf { it.isNotBlank() && it != "null" },
            )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 列表地址。不带分类：站方的 forumView 不按 typeid 筛（2026-12-09 实测——带不带 typeid、换 sortid / filter 写法、
     * v1 / v2，回的都是同一批；官方 App 用的 sortid 在这里回 0 条），选了分类之后在客户端过滤，见 [filterTyped]。
     */
    fun listUrl(fid: Long, page: Int, order: String): String =
        buildString {
            append("$BASE/forumView?fid=$fid&p=$page")
            if (order.isNotBlank()) append("&order=$order")
        }

    fun detailUrl(fid: Long): String = "$BASE/forumDetail?fid=$fid"

    /** 分类筛选一次要凑够几条（和一页差不多）；一次最多连看几页原始列表（每页二十来条） */
    const val FILTER_TARGET = 20
    const val FILTER_MAX_PAGES = 10

    /** 选了分类、一条都没凑到时界面写的话（没选分类时是「该板块暂无帖子」） */
    const val FILTER_EMPTY_TEXT = "这个分类最近没有帖子"

    /**
     * 选了分类之后的一页：应用自己按行的 typeid 从原始列表里挑（站方接口不筛，见 [listUrl]）。
     * [raw] 是按页码排好的原始页（第 i 项 = 第 firstPage + i 页），看到空页算列表到头。
     * 返回的 page = 看到的最后一页的页码（下一次从它后面接着看）；totalPages 按原始列表算：
     * 到头了 = 最后一页的页码，没到头 = 还能往后翻。纯函数，JVM 可测。
     */
    fun filterTyped(typeId: String, firstPage: Int, raw: List<List<ThreadRow>>): PageResult {
        val picked = ArrayList<ThreadRow>()
        var last = firstPage
        var ended = false
        for ((i, page) in raw.withIndex()) {
            last = firstPage + i
            if (page.isEmpty()) {
                ended = true
                last -= 1 // 空页不算看过的一页
                break
            }
            picked.addAll(page.filter { it.typeId == typeId })
            if (picked.size >= FILTER_TARGET) break
        }
        return PageResult(
            rows = picked,
            page = last.coerceAtLeast(1),
            totalPages = (if (ended) last else last + 1).coerceAtLeast(1),
            emptyHint = FILTER_EMPTY_TEXT,
        )
    }

    /**
     * 一页。没选分类 = 原始的一页。选了分类 = 从 [page] 起连看几页原始列表，挑出这个分类的帖子凑成一批（见 [typedPage]）。
     * null 代表传输层失败。
     */
    suspend fun fetchPage(
        fid: Long, page: Int, order: String = "", typeId: String = "",
    ): PageResult? = withContext(Dispatchers.IO) {
        typedPage(typeId, page) { p -> fetchRawPage(fid, p, order) }
    }

    /**
     * 选了分类时怎么从原始列表里凑一页（纯逻辑，不起网络；[fetch] = 取某一页原始列表，JVM 可测）。
     * 没选分类、第一页就是空的或被站方拒绝 = 原样返回。否则从 [page] 起一页页往后看，挑出这个分类的帖子（见 [filterTyped]），
     * 凑够 [FILTER_TARGET] 条、列表到头（空页）或看满 [FILTER_MAX_PAGES] 页就停。
     * 后面的页取不到（传输失败，或者站方拒绝了这一页）：前面已经凑到了的照用、那一页下次再取；一条都没凑到就按「这一页没取到」
     * 报（null）——没看过的页里有没有这个分类的帖子不知道，不能写成「这个分类最近没有帖子」。
     */
    suspend fun typedPage(
        typeId: String,
        page: Int,
        fetch: suspend (Int) -> PageResult?,
    ): PageResult? {
        val first = fetch(page) ?: return null
        if (typeId.isBlank() || first.authRequired || first.errorMsg != null || first.rows.isEmpty()) return first
        val raw = arrayListOf(first.rows)
        var matched = first.rows.count { it.typeId == typeId }
        for (i in 1 until FILTER_MAX_PAGES) {
            if (matched >= FILTER_TARGET) break
            currentCoroutineContext().ensureActive() // 换了筛选之后不再往后看
            val pr = fetch(page + i)
            if (pr == null || pr.authRequired || pr.errorMsg != null) {
                if (matched == 0) return null
                break // 这一段路断了：前面的页照用，这一页下次再取
            }
            raw += pr.rows
            if (pr.rows.isEmpty()) break // 列表到头
            matched += pr.rows.count { it.typeId == typeId }
        }
        return filterTyped(typeId, page, raw)
    }

    // ── debug 构建的故障注入（广播接收器只在 debug 构建注册，见 MainActivity；这段逻辑本身 JVM 可测）。
    // 上机验证「形态不对按失败呈现」（R1-01）和「后面某一页被拒绝时出失败行」用，和 NewsRepository 的那套同构 ──

    /** 接下来 [count] 次请求回成什么：transport（没回应）/ rejected（success:false，msg=尚未登录）/ malformed（HTML 错误页） */
    class Fault(val kind: String, var count: Int)

    @Volatile
    internal var fault: Fault? = null

    /** 上机脚本：`am broadcast -a io.github.deserthouse.sdgun.FAULT --es target board --es kind malformed --ei count 1` */
    fun setFault(kind: String?, count: Int) {
        fault = if (kind == null || kind == "off" || count <= 0) null else Fault(kind, count)
        io.github.deserthouse.sdgun.core.model.DebugFaultStore.save(
            io.github.deserthouse.sdgun.core.model.DebugFaultStore.BOARD,
            fault?.let { "${it.kind} ${it.count}" },
        )
    }

    /** 进程起来时取回落盘的故障（只在 debug 构建调用，见 MainActivity） */
    fun restoreFault() {
        if (fault != null) return
        val parts = io.github.deserthouse.sdgun.core.model.DebugFaultStore.take(
            io.github.deserthouse.sdgun.core.model.DebugFaultStore.BOARD,
        )?.split(' ') ?: return
        val count = parts.getOrNull(1)?.toIntOrNull() ?: return
        fault = Fault(parts[0], count)
    }

    private sealed interface FaultOutcome {
        /** 没有故障，或者已经用完 */
        data object Miss : FaultOutcome

        /** 命中：这次请求回成 [body]；null = 当成没回应 */
        data class Hit(val body: String?) : FaultOutcome
    }

    private fun takeFault(): FaultOutcome {
        val f = fault ?: return FaultOutcome.Miss
        if (f.count <= 0) {
            fault = null
            return FaultOutcome.Miss
        }
        f.count--
        // 最后一次用掉就清：之后全是真请求（不留一个计数为 0 的故障挂在内存里）
        if (f.count <= 0) fault = null
        io.github.deserthouse.sdgun.core.model.DebugFaultStore.save(
            io.github.deserthouse.sdgun.core.model.DebugFaultStore.BOARD, null,
        )
        // JVM 单测里 android.util.Log 不可用，包一层
        runCatching { android.util.Log.d("SdBoardList", "fault ${f.kind}, ${f.count} more") }
        return FaultOutcome.Hit(
            when (f.kind) {
                "transport" -> null
                "malformed" -> "<html>upstream error</html>"
                else -> """{"success":false,"code":502,"msg":"尚未登录"}"""
            },
        )
    }

    /** 原始的一页（不带分类） */
    private suspend fun fetchRawPage(fid: Long, page: Int, order: String): PageResult? = withContext(Dispatchers.IO) {
        val hit = takeFault()
        if (hit is FaultOutcome.Hit) return@withContext hit.body?.let { parsePage(it, page) }
        try {
            val conn = URL(listUrl(fid, page, order)).openConnection() as HttpURLConnection
            conn.connectTimeout = 12000
            conn.readTimeout = 15000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16; Pixel 8)")
            try {
                // 信封在 parsePage 里分型：success=false 是服务端明确拒绝（登录限定板块 / 权限不足），不得吞成「空板块」；
                // 形态不对（网关页 / 拦截页 / 字段变了）回 null 按失败报，同样不冒充空页（R1-01）。
                // 空页返回结果对象（null 只代表没取到，两者必须可区分）
                parsePage(conn.inputStream.bufferedReader().readText(), page)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun fetchBoardMeta(fid: Long): BoardMeta? = withContext(Dispatchers.IO) {
        try {
            val conn = URL(detailUrl(fid)).openConnection() as HttpURLConnection
            conn.connectTimeout = 12000
            conn.readTimeout = 15000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16; Pixel 8)")
            try {
                parseBoardMeta(conn.inputStream.bufferedReader().readText())
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    // ── Q5（A1-10）：圈子搜索（allTopicSearch，DataPage 族=GET p；jadx
    // AllTopicSearchActivity：param keyword，DataViewType icon_name_line→icon/name/link 行）──
    const val ALL_TOPIC_SEARCH = "https://mag1.sdgun.net/mag/circle/v1/show/allTopicSearch"

    data class TopicSearchRow(
        val name: String,
        val icon: String?,
        val link: String?,
        /** 行下面那行小字；null = 显示 link（站方圈子搜索的结果行原来就是这样） */
        val hint: String? = null,
    )

    /**
     * 按板块名找板块（对照官方清单打勾，审查报告 §十七 D3）：站方的圈子搜索 allTopicSearch 对真实关键词都回 0 条，
     * 「搜索圈子」页签原来永远「未找到相关圈子」。板块的名字、编号、图标都在板块树里，自己找：
     * 名字含关键词（不分大小写）的板块，按树里的顺序，同一个板块只留一个，最多 [limit] 个。返回 (分组名, 板块)。
     * 纯函数，JVM 可测。
     */
    fun searchBoardsByName(
        groups: List<BoardRepository.Group>,
        keyword: String,
        limit: Int = 20,
    ): List<Pair<String, BoardRepository.Board>> {
        val kw = keyword.trim()
        if (kw.isEmpty()) return emptyList()
        return groups.asSequence()
            .flatMap { g -> g.boards.asSequence().map { g.name to it } }
            .filter { (_, b) -> b.name.contains(kw, ignoreCase = true) }
            .distinctBy { (_, b) -> b.fid }
            .take(limit)
            .toList()
    }

    /** 搜出来的一条结果 = 板块树里的一个板块；点进去是原生板块页（路由与 circleTree 的 link 同一个写法）。行下面的小字写它所在的分组 */
    fun boardSearchRow(group: String, board: BoardRepository.Board) = TopicSearchRow(
        name = board.name,
        icon = board.iconUrl,
        link = "shuidan://forumThreadList?fid=${board.fid}",
        hint = group,
    )

    /** 纯函数解析（S05 口径：null=失败/拒绝/未知信封；合法空=空列表） */
    fun parseTopicSearch(json: String): List<TopicSearchRow>? {
        return try {
            val obj = JSONObject(json)
            if (obj.has("success") && !obj.optBoolean("success")) return null
            val arr = obj.optJSONArray("list") ?: return null
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name").takeIf { it.isNotBlank() && it != "null" }
                    ?: return@mapNotNull null
                TopicSearchRow(
                    name = name,
                    icon = o.optString("icon").takeIf { it.startsWith("http") },
                    link = o.optString("link").takeIf { it.startsWith("http") },
                )
            }
        } catch (e: Exception) { null }
    }

    /** 圈子搜索（GET keyword+p；游客可用性=使用自然验证，失败诚实呈现） */
    suspend fun searchTopics(token: String, keyword: String, page: Int = 1): List<TopicSearchRow>? =
        withContext(Dispatchers.IO) {
            if (keyword.isBlank()) return@withContext emptyList<TopicSearchRow>()
            try {
                val url = "$ALL_TOPIC_SEARCH?keyword=" +
                    java.net.URLEncoder.encode(keyword, "UTF-8") + "&p=$page"
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 12000
                conn.readTimeout = 15000
                conn.setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 16; Pixel 8) MAGAPPX|6.4.0-2.90-30042|" +
                        "Android 16 google Pixel 8|shuidan|koPx4DY3tw7hrg5nKpSmc3|" +
                        "88af41c4c24832860d97d44e436f8842|174e1e66702c31aa7e949f5ab30db60b|$token",
                )
                try {
                    parseTopicSearch(conn.inputStream.bufferedReader().readText())
                } finally { conn.disconnect() }
            } catch (e: Exception) { null }
        }
}
