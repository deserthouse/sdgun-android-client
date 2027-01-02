package io.github.deserthouse.sdgun.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 帖子阅读客户端（G2-A05，R-A0 实测）：
 * - 主楼 = app 域 threadView（tid+fid → 40 字段独立端点，G0-C01a 契约）
 * - 楼层 = app 域 commentList（tid/p/order/authorid；floor 恒从 2 起；total_page 权威；step 忽略）
 * - 只看楼主 = commentList + authorid=(发帖人 uid，从主楼 user_id 取)
 * - order 枚举：2=正序 1=倒序
 * - 正文 HTML 块化解析由 UI 层处理（G2-A05 页面规格）
 */
object ThreadRepository {

    const val THREAD_VIEW_URL = "https://app.sdgun.com.cn/mag/circle/v1/forum/threadView"
    const val COMMENT_LIST_URL = "https://app.sdgun.com.cn/mag/circle/v1/Forum/commentList"

    /** 主楼（threadView data 40 字段的关键子集） */
    data class ThreadOP(
        val tid: Long,
        val pid: Long,
        val fid: Long,
        val title: String,
        val contentHtml: String,
        val authorName: String?,
        val authorId: Long?,
        val avatarUrl: String?,
        val createTime: String?,
        val viewCount: String?,
        val replyCount: String?,
        val pics: List<String>,
        /** A-07：所在板块名（threadView `forum_name`，如「卫星区」）；主楼头的板块名入口用 */
        val forumName: String? = null,
        /** 批 F（独立复审 R2-05）：这个人赞过没有（threadView 的 is_applaud；登录了的回答里才有）；null = 回答里没说 */
        val applauded: Boolean? = null,
    )

    /** 楼层（commentList 关键子集） */
    data class Floor(
        val pid: Long,
        val floor: Int,
        val authorName: String?,
        val authorId: Long?,
        val avatarUrl: String?,
        val contentHtml: String,
        val pics: List<String>,
        val createTime: String?,
        val applaudCount: Int?,
        val isPublisher: Boolean,
        /** 批 F（独立复审 R2-05）：这个人赞过没有（commentList 行的 is_applaud；登录了的回答里才有）；null = 回答里没说 */
        val applauded: Boolean? = null,
        /** X1-2（A1104-F09）：supplemental_surface 元信息（2026-10-15 扩展实采字段名） */
        val medalUrl: String? = null,
        val certUrl: String? = null,
        val groupIcoUrl: String? = null,
        val ipLocation: String? = null,
        /** R6：被引用楼层摘要（to_comment；空=无引用） */
        val quoteAuthor: String? = null,
        val quoteText: String? = null,
        /** A1-4（AF29-03）：被引用楼层 pid（to_comment.id；null=无引用/已删缺字段） */
        val quotedPid: Long? = null,
        /** R7：视频附件 URL（非空=有视频，UI 给外链占位） */
        val videoUrl: String? = null,
        /** A-17：这一楼在第几页（commentList 的 p）。底部页码「n/N」的 n 取屏幕最上面可见楼层的页号 */
        val page: Int = 1,
        /**
         * 批 6 ②（审查报告 §四十二）：站方置顶的楼层（commentList 行的 is_stick）。站方把它们排在第 1 页的最前面、不按楼层号
         * （2027-01-02 实取：`43, 705, 2, 3…`），后面的页里不重复——没有标记的话看上去就是「92 楼排在 2 楼前面」
         */
        val pinned: Boolean = false,
    )

    data class FloorsPage(
        val floors: List<Floor>,
        val page: Int,
        val totalPages: Int,
    )

    /** 解析 threadView JSON → 主楼（纯函数，JVM 可测） */
    fun parseOP(json: String): ThreadOP? {
        return try {
            val obj = JSONObject(json)
            val d = obj.optJSONObject("data") ?: return null
            val tid = d.optLong("tid", 0L)
            val title = d.optString("title").trim()
            if (tid <= 0 || title.isBlank()) return null
            val user = d.optJSONObject("user")
            ThreadOP(
                tid = tid,
                pid = d.optLong("pid", 0L),
                fid = d.optLong("fid", 0L),
                title = title,
                contentHtml = d.optString("content"),
                authorName = d.optString("user_name").takeIf { it.isNotBlank() && it != "null" },
                authorId = user?.optLong("user_id", 0L)?.takeIf { it > 0 }
                    ?: d.optLong("user_id", 0L).takeIf { it > 0 },
                avatarUrl = (user?.optString("head") ?: d.optString("user_head"))
                    .takeIf { it.startsWith("http") },
                createTime = d.optString("create_time").takeIf { it.isNotBlank() && it != "null" },
                viewCount = d.optString("click").takeIf { it.isNotBlank() && it != "null" },
                replyCount = d.optString("reply_count").takeIf { it.isNotBlank() && it != "null" },
                pics = emptyList(),
                forumName = d.optString("forum_name").takeIf { it.isNotBlank() && it != "null" },
                applauded = parseApplauded(d),
            )
        } catch (e: Exception) {
            null
        }
    }

    /** 解析 commentList JSON → 楼层页（纯函数，JVM 可测） */
    fun parseFloors(json: String, page: Int): FloorsPage? {
        return try {
            val obj = JSONObject(json)
            val arr = obj.optJSONArray("list") ?: return null
            val floors = (0 until arr.length()).mapNotNull { i ->
                val f = arr.optJSONObject(i) ?: return@mapNotNull null
                val pid = f.optLong("id", 0L)
                if (pid <= 0) return@mapNotNull null
                Floor(
                    pid = pid,
                    floor = f.optInt("floor", 0),
                    authorName = f.optString("user_name").takeIf { it.isNotBlank() && it != "null" },
                    authorId = f.optLong("user_id", 0L).takeIf { it > 0 },
                    avatarUrl = f.optString("user_head").takeIf { it.startsWith("http") },
                    contentHtml = f.optString("content"),
                    pics = emptyList(),
                    createTime = f.optString("time").takeIf { it.isNotBlank() && it != "null" },
                    applaudCount = f.optInt("applaud_count", -1).takeIf { it >= 0 },
                    isPublisher = f.optBoolean("is_publisher"),
                    // R6 引用 / R7 视频（to_comment 形态=作者+正文+id=被引 pid；videos=外链数组首项）
                    quoteAuthor = f.optJSONObject("to_comment")?.optString("user_name")
                        ?.takeIf { it.isNotBlank() && it != "null" },
                    quoteText = f.optJSONObject("to_comment")?.optString("content")
                        ?.takeIf { it.isNotBlank() && it != "null" },
                    quotedPid = f.optJSONObject("to_comment")?.optLong("id", 0L)
                        ?.takeIf { it > 0 },
                    // X1-2：supplemental_surface（medal/cert/group_ico=小图标；ip=属地文本）
                    medalUrl = f.optString("medal_pic_url").takeIf { it.startsWith("http") },
                    certUrl = f.optString("cert_pic_url").takeIf { it.startsWith("http") },
                    groupIcoUrl = f.optString("group_ico_src").takeIf { it.startsWith("http") },
                    ipLocation = f.optString("ip_address").takeIf { it.isNotBlank() && it != "null" },
                    videoUrl = f.optJSONArray("videos")?.optString(0)
                        ?.takeIf { it.startsWith("http") },
                    page = page,
                    pinned = parseFlag(f, "is_stick") == true,
                    applauded = parseApplauded(f),
                )
            }
            FloorsPage(
                floors = floors,
                page = page,
                totalPages = obj.optInt("total_page", 1).takeIf { it > 0 } ?: 1,
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun get(url: String): String? = try {
        // 批 F（独立复审 R1-03 / R2-05）：登录了带身份——登录限定板块的帖子站方只给登录了的账号；
        // 回答里才有「这个人赞过没有」（is_applaud）。游客照旧是普通的浏览器 UA；令牌过期了站方回 1001，按游客再取一次
        io.github.deserthouse.sdgun.core.network.SdApi.readBody(url)
    } catch (e: Exception) {
        null
    }

    /**
     * 站方回答里的 `is_applaud`（这个人赞过没有）→ true / false；没有这个键、或认不出来 = null（没说）。
     * 只有登录了的请求的回答里才有这个键（2026-11-03 登录态的结构采样：threadView 的 data、commentList 的行、forumView 的行都有；
     * 游客的回答和夹具里没有）。值的写法没有采样到——布尔、0 / 1、「1」都认。纯函数。
     */
    fun parseApplauded(o: JSONObject): Boolean? = parseFlag(o, "is_applaud")

    /**
     * 站方回答里一个开关键的值（纯函数；批 6 ② 从 parseApplauded 抽出来，is_stick 共用）：布尔、0 / 1、「1」/「true」都认；
     * 没有这个键、或认不出来 = null（没说）
     */
    fun parseFlag(o: JSONObject, key: String): Boolean? = when (val v = o.opt(key)) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> when (v.trim()) {
            "1", "true" -> true
            "0", "false" -> false
            else -> null
        }
        else -> null
    }

    suspend fun fetchOP(tid: Long, fid: Long): ThreadOP? = withContext(Dispatchers.IO) {
        parseOP(get("$THREAD_VIEW_URL?tid=$tid&fid=$fid") ?: return@withContext null)
    }

    suspend fun fetchFloors(tid: Long, page: Int, descending: Boolean, authorId: Long?): FloorsPage? =
        withContext(Dispatchers.IO) {
            // 正序=order 2 / 倒序=order 1（R-A0 实测：正序从 floor=2 起，倒序从 floor=N 起）
            val order = if (descending) "1" else "2"
            val url = buildString {
                append("$COMMENT_LIST_URL?tid=$tid&p=$page&order=$order")
                authorId?.let { append("&authorid=$it") }
            }
            parseFloors(get(url) ?: return@withContext null, page)
        }

    // ── Q3：发帖栏目参数（threadAddColumnInfoV2）──

    const val THREAD_ADD_COLUMN_INFO =
        "https://mag1.sdgun.net/mag/circle/v1/forum/threadAddColumnInfoV2"

    /**
     * 发帖栏目参数（threadAddColumnInfoV2，GET fid）。2026-12-05 实测的形状：
     * `data.types=[{id,name}]` 分类、`data.type_require` 是否必选分类、顶层 `publish_tips_text` 版块的发帖说明。
     * 这个响应里**没有** circle_id——发帖要的 circle_id 是板块树（circleTree）节点的 id（见 BoardRepository.circleIdFor）；
     * 旧注释写成「data.circle_id 服务端下发」是照 jadx 的编辑分支抄的，新建帖走不到那条路。
     */
    data class PostColumnInfo(
        val types: List<Pair<Int, String>>,
        val typeRequire: Boolean = false,
        val publishTips: String? = null,
        /** 发视频的限制（同一个响应的 user_publish_privacy.video_config）；响应里没有 = null（没说） */
        val video: VideoRule? = null,
    )

    /**
     * 发视频的限制。2026-12-05 登录态只读实测：`{"is_open":1,"add_max_time":15,"edit_max_time":15,"max_size":5}`。
     * 官方客户端在裁剪、压缩之后把关：时长不超过 add_max_time 秒（官方包里的提示语「视频时长不能大于15秒」），
     * 大小要小于 max_size **MB**（VideoTrimActivity：「该视频尺寸太大，视频大小要小于」+ videoSize +「M」，
     * 2026-12-05 dex 反汇编核对）。is_open=0 这个账号不能发视频。
     */
    data class VideoRule(val open: Boolean, val maxSeconds: Int, val maxMb: Int)

    /** video_config 对象 → 规则；上限取不到按 0（=没说，不拦） */
    fun parseVideoRule(config: JSONObject?): VideoRule? {
        config ?: return null
        return VideoRule(
            open = config.optInt("is_open", 1) != 0,
            maxSeconds = config.optInt("add_max_time", 0).coerceAtLeast(0),
            maxMb = config.optInt("max_size", 0).coerceAtLeast(0),
        )
    }

    /** 纯函数解析（S05 口径：null=失败/拒绝/未知信封；合法空 types=空列表） */
    fun parsePostColumnInfo(json: String): PostColumnInfo? {
        return try {
            val obj = JSONObject(json)
            val success = obj.opt("success")
            if (success !is Boolean || !success) return null
            val d = obj.optJSONObject("data") ?: return null
            val types = mutableListOf<Pair<Int, String>>()
            d.optJSONArray("types")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optInt("id", 0)
                    val name = o.optString("name")
                    if (id > 0 && name.isNotBlank()) types.add(id to name)
                }
            }
            PostColumnInfo(
                types = types,
                typeRequire = d.opt("type_require") == true,
                publishTips = obj.optString("publish_tips_text")
                    .takeIf { it.isNotBlank() && it != "null" && it != "内容" },
                video = parseVideoRule(obj.optJSONObject("user_publish_privacy")?.optJSONObject("video_config")),
            )
        } catch (e: Exception) { null }
    }

    suspend fun fetchPostColumnInfo(token: String, fid: Long): PostColumnInfo? =
        withContext(Dispatchers.IO) {
            if (token.isBlank() || fid <= 0) return@withContext null
            try {
                val conn = URL("$THREAD_ADD_COLUMN_INFO?fid=$fid").openConnection()
                    as HttpURLConnection
                conn.connectTimeout = 12000
                conn.readTimeout = 15000
                conn.setRequestProperty(
                    "User-Agent",
                    io.github.deserthouse.sdgun.core.network.SdApi.identityUa(token),
                )
                try {
                    parsePostColumnInfo(conn.inputStream.bufferedReader().readText())
                } finally { conn.disconnect() }
            } catch (e: Exception) { null }
        }

    /**
     * Q3 成功定位：threadAdd 成功响应体中的新帖 tid（data.tid 或顶层 tid；
     * 形态待真数据核=使用自然覆盖，解析不到返回 null=仅刷新列表定位）。
     */
    fun parseThreadAddTid(body: String?): Long? {
        if (body.isNullOrBlank()) return null
        return try {
            val obj = JSONObject(body)
            val d = obj.optJSONObject("data")
            val fromData = d?.optLong("tid", 0L) ?: 0L
            fromData.takeIf { it > 0 } ?: obj.optLong("tid", 0L).takeIf { it > 0 }
        } catch (e: Exception) { null }
    }
}
