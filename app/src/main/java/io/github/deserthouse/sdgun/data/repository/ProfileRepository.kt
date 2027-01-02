package io.github.deserthouse.sdgun.data.repository

import io.github.deserthouse.sdgun.core.model.MutationResult
import io.github.deserthouse.sdgun.core.model.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 登录态个人面端点客户端（G3，api_survey §六 已测绘）。
 * 全部需要 token（MAGAPPX UA 第 8 段）。
 */
object ProfileRepository {

    /**
     * Q4（A0-6）：私有读统一三型——鉴权失效必须与传输失败分型：
     * AuthExpired→UI 呈 AuthRequired（引导重登，不串私有内容、不误导重试）；
     * Failed→RetryableError（可重试）。null 语义自本版起不再外泄到调用方。
     */
    sealed class PrivateResult<out T> {
        data class Ok<T>(val value: T) : PrivateResult<T>()
        object AuthExpired : PrivateResult<Nothing>()
        object Failed : PrivateResult<Nothing>()
    }


    /** 他人/本人帖子列表（userForumOrShowPage；config_id=3=论坛帖子 tab，扩展域 soak 实证 n=20） */
    // ── X2（A1104-F13/F18/F20）：用户内容/关系端点（扩展域 soak 实证）──

    const val USER_FORUM_OR_SHOW_PAGE = "https://mag1.sdgun.net/mag/user/v2/user/userForumOrShowPage"
    const val USER_FANS_LIST = "https://mag1.sdgun.net/mag/user/v3/user/userFansList"
    const val USER_FOLLOW_LIST = "https://mag1.sdgun.net/mag/user/v3/user/userFollowList"

    /** 用户帖子行（userForumOrShowPage：user_id+config_id=3+p+step；行=tid+title+reply 等） */
    data class UserThreadRow(
        val tid: Long,
        val title: String,
        val replyCount: String?,
        val viewCount: String?,
        val timeText: String?,
    )

    /** 解析（S05 口径：null=失败/拒绝；空=合法空）——行字段宽采（forum/show 混合形态） */
    fun parseUserThreads(json: String): List<UserThreadRow>? {
        return try {
            val obj = JSONObject(json)
            if (obj.has("success") && !obj.optBoolean("success")) return null
            val arr = obj.optJSONArray("list") ?: return null
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val tid = o.optLong("tid", o.optLong("id", 0L))
                val title = o.optString("title").replace(Regex("<[^>]*>"), "").trim()
                if (tid <= 0 || title.isBlank()) return@mapNotNull null
                UserThreadRow(
                    tid = tid,
                    title = title,
                    replyCount = o.optString("reply_count").takeIf { it.isNotBlank() && it != "null" },
                    viewCount = o.optString("click").takeIf { it.isNotBlank() && it != "null" },
                    timeText = o.optString("last_reply_time").takeIf { it.isNotBlank() && it != "null" }
                        ?.let { BoardListRepository.relativeTime(it) },
                )
            }
        } catch (e: Exception) { null }
    }

    suspend fun fetchUserThreads(token: String, uid: Long, page: Int = 1): PrivateResult<List<UserThreadRow>> =
        withContext(Dispatchers.IO) {
            if (token.isBlank() || uid <= 0) return@withContext PrivateResult.Failed
            try {
                val conn = URL("$USER_FORUM_OR_SHOW_PAGE?user_id=$uid&config_id=3&p=$page&step=20")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 12000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", magappxUa(token))
                try {
                    val body = conn.inputStream.bufferedReader().readText()
                    if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
                    val rows = parseUserThreads(body) ?: return@withContext PrivateResult.Failed
                    PrivateResult.Ok(rows)
                } finally { conn.disconnect() }
            } catch (e: Exception) { PrivateResult.Failed }
        }

    /** 粉丝/关注列表（v3 GET user_id+p+step；行=user_id+name+head+status 互关标记） */
    suspend fun fetchUserFansOrFollows(token: String, uid: Long, fans: Boolean, page: Int = 1): PrivateResult<List<PersonItem>> =
        withContext(Dispatchers.IO) {
            if (token.isBlank() || uid <= 0) return@withContext PrivateResult.Failed
            val url = if (fans) USER_FANS_LIST else USER_FOLLOW_LIST
            try {
                val conn = URL("$url?user_id=$uid&p=$page&step=20")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 12000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", magappxUa(token))
                try {
                    val body = conn.inputStream.bufferedReader().readText()
                    if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
                    val rows = parsePeople(body) ?: return@withContext PrivateResult.Failed
                    PrivateResult.Ok(rows)
                } finally { conn.disconnect() }
            } catch (e: Exception) { PrivateResult.Failed }
        }

    /** WP3/A1104-S01：私有资料结果→UI 态映射（纯函数，JVM 可测； MainActivity user 页消费） */
    const val PRIVACY_FIND_SET = "https://mag1.sdgun.net//mag/user/v1/user/privacyFindSet"
    const val SET_HOME_VISIBLE = "https://mag1.sdgun.net/mag/user/v1/user/homePageSetting"

    /**
     * 隐私开关（jadx hideTimeClick/hideDistanceClick：GET type+privacy）。
     * type 1=隐藏在线状态 2=隐藏距离；privacy 1=开(-隐藏) / -1=关。合成关闭制。
     */
    suspend fun setPrivacy(token: String, type: Int, privacy: Int): MutationResult =
        withContext(Dispatchers.IO) {
            if (token.isBlank()) return@withContext MutationResult.OutcomeUnknown
            try {
                val conn = URL("$PRIVACY_FIND_SET?type=$type&privacy=$privacy")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 12000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", magappxUa(token))
                try {
                    val body = conn.inputStream.bufferedReader().readText()
                    val obj = JSONObject(body)
                    val success = obj.opt("success")
                    when {
                        success is Boolean && success -> MutationResult.Confirmed("已更新")
                        success is Boolean -> MutationResult.Rejected(0, obj.optString("msg").ifBlank { "设置失败" })
                        else -> MutationResult.OutcomeUnknown
                    }
                } finally { conn.disconnect() }
            } catch (e: Exception) { MutationResult.OutcomeUnknown }
        }

    /**
     * 主页谁能看（jadx PrivacySettingActivity.toNetSetHome：POST type；合成关闭制）。
     * [type] 是官方的分级：1 所有人 / 2 仅自己 / 3 粉丝 / 4 我关注的人 / 5 互相关注的人（见 feature.account.PrivacySettings）。
     */
    suspend fun setHomeVisible(token: String, type: Int): MutationResult =
        withContext(Dispatchers.IO) {
            if (token.isBlank()) return@withContext MutationResult.OutcomeUnknown
            try {
                val conn = URL(SET_HOME_VISIBLE).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 12000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", magappxUa(token))
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                try {
                    conn.outputStream.use { it.write("type=$type".toByteArray(Charsets.UTF_8)) }
                    val body = conn.inputStream.bufferedReader().readText()
                    val obj = JSONObject(body)
                    val success = obj.opt("success")
                    when {
                        success is Boolean && success -> MutationResult.Confirmed("已更新")
                        success is Boolean -> MutationResult.Rejected(0, obj.optString("msg").ifBlank { "设置失败" })
                        else -> MutationResult.OutcomeUnknown
                    }
                } finally { conn.disconnect() }
            } catch (e: Exception) { MutationResult.OutcomeUnknown }
        }

    /** WP3/A1104-S01：私有资料结果→UI 态映射（纯函数，JVM 可测； MainActivity user 页消费） */
    fun mapUserProfileResult(r: PrivateResult<UserProfile>): UiState<UserProfile> = when (r) {
        is PrivateResult.Ok -> UiState.Data(r.value)
        PrivateResult.AuthExpired -> UiState.AuthRequired
        PrivateResult.Failed -> UiState.RetryableError("资料加载失败（可能需要登录或该用户不存在）")
    }

    /**
     * 鉴权拒绝识别（纯函数，JVM 可测）：success:false 且 code==1001（token 失效，
     * api_survey 实测形态）或 msg 含登录/过期/身份——BoardListRepository A70-05
     * 消息分型先例的统一化。
     */
    fun isAuthRejected(json: String): Boolean {
        return try {
            val obj = JSONObject(json)
            // success 严格布尔（A28-02 同口径：optBoolean 会把字符串 "false" parse 成
            // 拒绝——字符串形态属未知信封，不参与鉴权分型）
            val success = obj.opt("success")
            if (success is Boolean && !success) {
                obj.optInt("code", 0) == 1001 ||
                    obj.optString("msg").let {
                        it.contains("登录") || it.contains("过期") || it.contains("身份")
                    }
            } else false
        } catch (e: Exception) { false }
    }

    const val MY_INFO = "https://mag1.sdgun.net/mag/user/v1/User/getUserInfo"
    const val MY_VISITOR = "https://mag1.sdgun.net/mag/user/v3/User/myVisitor"
    const val MY_VIEW_USER = "https://mag1.sdgun.net/mag/user/v3/User/myViewUser"
    const val MY_FOLLOW = "https://mag1.sdgun.net/mag/user/v5/user/myFollowUserList"
    const val MY_TOPIC = "https://mag1.sdgun.net/mag/circle/v1/show/myTopic"
    const val MY_AUDITED = "https://mag1.sdgun.net/mag/user/v1/user/myAuditedContent"
    const val MESSAGE_GROUP = "https://mag1.sdgun.net/mag/user/v1/UserNotify/userMessageGroupList"
    const val NOTIFY_INDEX = "https://mag1.sdgun.net/mag/user/v1/UserNotify/userNotifyIndex"
    /** R1/A2-1：收藏列表（C4-3 静态取证，GET p 分页；信封待登录实测） */
    const val MY_COLLECT_LIST = "https://mag1.sdgun.net/mag/user/v1/User/userCollectList"
    /** R3/A4：私信会话历史（C4-4 静态取证，GET uid+p 分页；read-may-mutate 契约披露） */
    const val USER_MESSAGE_LIST = "https://mag1.sdgun.net/mag/user/v1/UserNotify/userMessageList"
    /** R3/A4-4：通知历史（C4-1 静态取证 v3 路径，POST query p 分页；read-may-mutate 披露） */
    const val NOTIFY_LIST_V3 = "https://mag1.sdgun.net/mag/user/v3/UserNotify/notifyList"
    /** A-09：未读角标的来源（官方底栏用的就是 v3 这一个，jadx IndexTabActivity.updateUnreadLabel） */
    const val NOTIFY_INDEX_V3 = "https://mag1.sdgun.net/mag/user/v3/UserNotify/userNotifyIndex"

    /** A-09：未读。[count]=各通知分类未读数之和（at / focus / applaud / comment / chat …）；[hasLetter]=有未读私信 */
    data class Unread(val count: Int, val hasLetter: Boolean)

    /**
     * 解析 v3 userNotifyIndex（纯函数，JVM 可测）。2026-12-05 只读探针实测的形态：
     * `data.notifyList[]` 每项 `{code, count, content, create_time, create_time_str}`，`data.has_letter` 是布尔。
     * 拒绝 / 形态不对返回 null——调用方保持上次的值，不把「取不到」当成 0。
     */
    fun parseUnread(json: String): Unread? {
        return try {
            val obj = JSONObject(json)
            val success = obj.opt("success")
            if (success !is Boolean || !success) return null
            val d = obj.optJSONObject("data") ?: return null
            var sum = 0L
            d.optJSONArray("notifyList")?.let { arr ->
                for (i in 0 until arr.length()) {
                    sum += when (val c = arr.optJSONObject(i)?.opt("count")) {
                        is Number -> c.toLong()
                        is String -> c.trim().toLongOrNull() ?: 0L
                        else -> 0L
                    }
                }
            }
            Unread(
                count = sum.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                hasLetter = when (val h = d.opt("has_letter")) {
                    is Boolean -> h
                    is Number -> h.toInt() != 0
                    is String -> h == "true" || h == "1"
                    else -> false
                },
            )
        } catch (e: Exception) { null }
    }

    /** 未读数（POST，不带参数）。⚠️ 读取可能标记已读（消息族统一披露）；本端只读它算角标，不做真实账号的自动化 */
    suspend fun fetchUnread(token: String): PrivateResult<Unread> =
        withContext(Dispatchers.IO) {
            if (token.isBlank()) return@withContext PrivateResult.Failed
            val body = post(NOTIFY_INDEX_V3, token) ?: return@withContext PrivateResult.Failed
            if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
            val u = parseUnread(body) ?: return@withContext PrivateResult.Failed
            PrivateResult.Ok(u)
        }

    private fun post(url: String, token: String): String? =
        postForm(url, token, "")

    data class UserProfile(
        val userId: Long,
        val name: String,
        val head: String?,
        val groupName: String?,
        val groupLevel: String?,
        val score: String?,
        val sex: String?,
        val sign: String?,
        val hasPhone: Boolean,
        val isVip: Int,
        /** Q2：relation_status（1=已关注；缺失=null=未知→关注钮不渲染，不猜） */
        val relationStatus: Int? = null,
        /** A5-2：一次性 setuserlogin 桥 URL（getUserInfo 响应内嵌；null=响应未携带） */
        val webSessionUrl: String? = null,
        /**
         * 隐私设置的当前值，取自同一份返回（2026-12-10，独立复审 R7-04）。官方 App 的隐私设置页读的就是这三个字段
         * （jadx UserApi.getUserInfor → UserPreference.hide_active / hide_distance / privacy）。
         * [hideActive]=隐藏在线状态；[hideDistance]=隐藏距离；
         * [homePrivacy]=主页谁能看，官方的分级：1 所有人 / 2 仅自己 / 3 粉丝 / 4 我关注的人 / 5 互相关注的人。
         * 响应里没有、或者值认不出 = null（不猜）。
         */
        val hideActive: Boolean? = null,
        val hideDistance: Boolean? = null,
        val homePrivacy: Int? = null,
        /**
         * 绑定的手机号（批 6 ②，改密要用它收验证码）：getUserInfo 回答里的 `phone`——2027-01-02 登录态实取是 11 位、全数字、
         * 不带星号。全数字才收（去掉头尾空白），别的一律 null（打码的、空的）；官方的来源也是这一份（jadx UserApi.getUserInfor）。
         */
        val phone: String? = null,
    )

    /** 整数字段：没有、或者不是数字 = null（不用 optInt 的 0 冒充） */
    private fun intField(d: JSONObject, key: String): Int? = when (val v = d.opt(key)) {
        is Number -> v.toInt()
        is String -> v.trim().toIntOrNull()
        else -> null
    }

    /** 手机号字段：全数字才收（批 6 ②；纯函数，JVM 可测） */
    fun phoneField(d: JSONObject, key: String = "phone"): String? =
        d.optString(key).trim().takeIf { it.isNotEmpty() && it.all { c -> c.isDigit() } }

    /** 官方的开 / 关写法：1=开，-1=关；别的值认不出 = null */
    private fun onOff(v: Int?): Boolean? = when (v) {
        1 -> true
        -1 -> false
        else -> null
    }

    data class PersonItem(
        val userId: Long,
        val name: String,
        val head: String?,
        val extra: String?,
    )

    /** A0-7：用户主页上的三个计数（帖 / 粉丝 / 关注） */
    data class UserCounts(val threads: Long?, val fans: Long?, val following: Long?)

    data class MessageGroup(
        val id: String,
        val name: String,
        val count: Int,
        /** R3：对方 uid（userMessageList 参数）；<=0=合成/未知（真链分支不触发） */
        val uid: Long = 0L,
        /** A0-1：对方头像（接口给了就用；没给时界面按 uid 向论坛头像接口取） */
        val head: String? = null,
    )

    /** 解析 getUserInfo 明文 dict → UserProfile（纯函数，JVM 可测） */
    fun parseUserInfo(json: String): UserProfile? {
        return try {
            val obj = JSONObject(json)
            val d = obj.optJSONObject("data") ?: return null
            val uid = d.optLong("user_id", 0L)
            val name = d.optString("name")
            if (uid <= 0 || name.isBlank()) return null
            // A5-2：桥 URL 形态=服务器动态下发（server_topology §三：一次性
            // bbs.../magmobileapi.php?mag_fuc=setuserlogin&uid&t&k；jadx 无此常量）——
            // 对原始体做宽容正则提取，缺失=诚实 null（不构造、不猜测）
            val webSessionUrl = Regex(
                "https?://[^\"]*mag_fuc=setuserlogin[^\"]*",
            ).find(json)?.value?.takeIf { it.isNotBlank() }
            UserProfile(
                userId = uid, name = name,
                head = d.optString("head").takeIf { it.startsWith("http") },
                groupName = d.optString("group_name").takeIf { it.isNotBlank() },
                groupLevel = d.optString("group_level").takeIf { it.isNotBlank() },
                score = d.optString("score").takeIf { it.isNotBlank() },
                sex = d.optString("sex").takeIf { it.isNotBlank() },
                sign = d.optString("sign").takeIf { it.isNotBlank() },
                hasPhone = d.optBoolean("has_phone"),
                isVip = d.optInt("is_vip", 0),
                // Q2：relation_status 仅在服务端携带时成立（optInt 缺键会回默认值=猜）
                relationStatus = if (d.has("relation_status")) d.optInt("relation_status") else null,
                webSessionUrl = webSessionUrl,
                hideActive = onOff(intField(d, "hide_active")),
                hideDistance = onOff(intField(d, "hide_distance")),
                homePrivacy = intField(d, "privacy"),
                phone = phoneField(d),
            )
        } catch (e: Exception) { null }
    }

    /**
     * 解析列表 JSON → PersonItem 列表（纯函数；A28-06 修正 typed 语义）：
     * null=解析失败/服务端拒绝（HTML 网关页、success:false、畸形 JSON）；
     * emptyList=仅服务端确认的空结果（成功信封无 list）。两者必须可区分——
     * 旧实现把失败吞成空列表，鉴权失败被 UI 呈现为"暂无内容"。
     */
    fun parsePeople(json: String): List<PersonItem>? {
        return try {
            val obj = JSONObject(json)
            // 鉴权/权限拒绝信封（success:false）不得伪装成空列表
            if (obj.has("success") && !obj.optBoolean("success")) return null
            // R1/S05：未知信封（无 success 且无 list 键=空对象/畸形）→ null（协议错），
            // 仅「合法成功信封（含 list 键，可为空数组）」产出列表
            val arr = obj.optJSONArray("list") ?: return null
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val uid = o.optLong("user_id", o.optLong("id", 0L))
                val name = o.optString("user_name", o.optString("name"))
                if (uid <= 0) return@mapNotNull null
                PersonItem(userId = uid, name = name,
                    // A-10：用户搜索（userSearch）的头像键是 head（2026-11-05 真数据实采）；粉丝 / 关注等列表是 user_head。两种都认
                    head = firstHttp(o, "user_head", "head", "avatar"),
                    extra = o.optString("time").takeIf { it.isNotBlank() })
            }
        } catch (e: Exception) { null }
    }

    /** 行里第一个是 http 地址的头像字段；都没有 = null */
    private fun firstHttp(o: JSONObject, vararg keys: String): String? =
        keys.firstNotNullOfOrNull { k -> o.optString(k).takeIf { it.startsWith("http") } }

    /**
     * 收藏行里的帖子编号：link 里 `tid=` 后面的数字（userCollectList 的行带的是这个帖子的网页地址）；认不出 = 0。
     * 纯函数。批 F（独立复审 R8-07）：帖子页的「已收藏」从这里对——收藏列表取到了，这些帖子就是收藏过的。
     */
    fun collectTid(link: String?): Long =
        Regex("[?&]tid=(\\d+)").find(link.orEmpty())?.groupValues?.get(1)?.toLongOrNull() ?: 0L

    /** R1（A2-1）收藏行（userCollectList：id/title/pic/catName/key/link/createTimeStr/name） */
    data class CollectRow(
        val key: String,
        val title: String,
        val link: String?,
        val catName: String?,
        val pic: String?,
        val timeText: String?,
    )

    /**
     * 解析收藏列表 JSON → CollectRow 列表（纯函数；S05 口径：null=失败/拒绝/未知信封，
     * emptyList=合法成功空）。行字段缺失容忍（schema 全 optional）。
     * [CollectRow.key] 是收藏记录的编号（取消收藏要用的 id），没有编号就是空的——不再回落成标题
     * （2026-12-10，R7-01 同批：标题当编号去删收藏删不掉，两篇同标题的行还会被当成同一条）。
     */
    fun parseCollectList(json: String): List<CollectRow>? {
        return try {
            val obj = JSONObject(json)
            if (obj.has("success") && !obj.optBoolean("success")) return null
            val arr = obj.optJSONArray("list") ?: return null  // 未知信封（无 list 键）
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val title = o.optString("title").takeIf { it.isNotBlank() && it != "null" }
                    ?: o.optString("name").takeIf { it.isNotBlank() && it != "null" }
                    ?: return@mapNotNull null
                CollectRow(
                    key = o.optString("id").takeIf { it.isNotBlank() && it != "null" }
                        ?: o.optString("key").takeIf { it.isNotBlank() && it != "null" }
                        ?: "",
                    title = title,
                    link = o.optString("link").takeIf { it.startsWith("http") },
                    catName = o.optString("catName").takeIf { it.isNotBlank() && it != "null" },
                    pic = o.optString("pic").takeIf { it.startsWith("http") },
                    timeText = o.optString("createTimeStr").takeIf { it.isNotBlank() && it != "null" },
                )
            }
        } catch (e: Exception) { null }
    }

    /** R3/A4：私信历史行（LetterChatBean：mid/uid/name/head/title/content/dateline） */
    data class MessageRow(
        val mid: String,
        val uid: Long,
        val name: String,
        val head: String?,
        val title: String?,
        val content: String,
        val timeText: String?,
    )

    /**
     * 解析私信历史 JSON（S05 口径：null=失败/拒绝/未知信封）。行字段缺失容忍。
     * ⚠️ read-may-mutate：读取会话历史可能标记已读（契约披露；真探=不做，合成关闭）。
     */
    fun parseMessageList(json: String): List<MessageRow>? {
        return try {
            val obj = JSONObject(json)
            if (obj.has("success") && !obj.optBoolean("success")) return null
            val arr = obj.optJSONArray("list") ?: return null
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val content = o.optString("content")
                if (content.isBlank()) return@mapNotNull null
                MessageRow(
                    mid = o.optString("mid").ifBlank { o.optString("id") },
                    uid = o.optLong("uid", 0L),
                    name = o.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: "匿名",
                    head = o.optString("head").takeIf { it.startsWith("http") },
                    title = o.optString("title").takeIf { it.isNotBlank() && it != "null" },
                    content = content,
                    timeText = o.optString("dateline").takeIf { it.isNotBlank() && it != "null" },
                )
            }
        } catch (e: Exception) { null }
    }

    /**
     * 私信会话历史（userMessageList，GET uid+page；token 必需）——null=传输/解析失败。
     * ⚠️ read-may-mutate（可能标已读）：真探被用户令驳回，本方法保留生产接线、不安排调用。
     */
    suspend fun fetchMessageList(token: String, peerUid: Long, page: Int): PrivateResult<List<MessageRow>> =
        withContext(Dispatchers.IO) {
            if (token.isBlank() || peerUid <= 0) return@withContext PrivateResult.Failed
            val body = get("$USER_MESSAGE_LIST?uid=$peerUid&p=$page", token)
                ?: return@withContext PrivateResult.Failed
            if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
            val rows = parseMessageList(body) ?: return@withContext PrivateResult.Failed
            PrivateResult.Ok(rows)
        }

    /** R3/A4-4：通知历史行（SystemNotifyDbBean 子集） */
    data class NotifyRow(
        val id: String,
        val title: String,
        val content: String,
        val time: String?,
        val link: String?,
    )

    /** 解析通知历史（S05 口径）；行字段全 optional 容忍 */
    fun parseNotifyList(json: String): List<NotifyRow>? {
        return try {
            val obj = JSONObject(json)
            if (obj.has("success") && !obj.optBoolean("success")) return null
            val arr = obj.optJSONArray("list") ?: return null
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val title = o.optString("title").takeIf { it.isNotBlank() && it != "null" }
                    ?: return@mapNotNull null
                NotifyRow(
                    id = o.optString("id").ifBlank { o.optString("notifyId").ifBlank { title } },
                    title = title,
                    content = o.optString("content"),
                    time = o.optString("time").takeIf { it.isNotBlank() && it != "null" },
                    link = o.optString("link").takeIf { it.startsWith("http") },
                )
            }
        } catch (e: Exception) { null }
    }

    /**
     * X1-1/A1104-S08：通知分类 code（jadx ConversationFragment 实证：
     * at=@我的 / focus=关注 / applaud=点赞 / comment=评论——扩展域 R4 同源）。
     * 未知分类零请求不变（WP6 门控保留）。
     */
    enum class NotifyCategoryCode(val code: String, val label: String) {
        AT("at", "@我的"),
        FOCUS("focus", "关注"),
        APPLAUD("applaud", "点赞"),
        COMMENT("comment", "评论");

        companion object {
            fun fromCode(code: String): NotifyCategoryCode? = entries.firstOrNull { it.code == code }
        }
    }

    /**
     * 通知历史（notifyList v3，POST query p 分页；token 必需）——null=传输/解析失败。
     * ⚠️ read-may-mutate（列表读取可能触发已读上报，契约披露）：真探不做，接线保留。
     * WP6/S08：**分类 code 契约门控**——扩展 soak 实证（2026-11-03 messages.tsx）无 code=
     * 「通知编码不可为空」code0 拒；本客户端未知分类码→零请求（不发必败读）。
     * code=null=受限态（调用方呈说明）；已知分类码后按 code 请求。
     */
    suspend fun fetchNotifyList(token: String, page: Int, code: String? = null): PrivateResult<List<NotifyRow>> =
        withContext(Dispatchers.IO) {
            if (token.isBlank()) return@withContext PrivateResult.Failed
            // WP6/S08：未知分类码=零请求（不发必败读伪装成故障）
            if (code.isNullOrBlank()) return@withContext PrivateResult.Failed
            try {
                val conn = URL("$NOTIFY_LIST_V3?p=$page&code=${java.net.URLEncoder.encode(code, "UTF-8")}")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 12000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", magappxUa(token))
                val body = try {
                    conn.inputStream.bufferedReader().readText()
                } finally { conn.disconnect() }
                if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
                val rows = parseNotifyList(body) ?: return@withContext PrivateResult.Failed
                PrivateResult.Ok(rows)
            } catch (e: Exception) { PrivateResult.Failed }
        }

    /** 收藏列表（userCollectList，GET p 分页；token 必需）——null=传输/解析失败 */
    suspend fun fetchCollectList(token: String, page: Int): PrivateResult<List<CollectRow>> =
        withContext(Dispatchers.IO) {
            if (token.isBlank()) return@withContext PrivateResult.Failed
            val body = get("$MY_COLLECT_LIST?p=$page", token)
                ?: return@withContext PrivateResult.Failed
            if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
            val rows = parseCollectList(body) ?: return@withContext PrivateResult.Failed
            PrivateResult.Ok(rows)
        }


    private const val USER_HOME = "https://mag1.sdgun.net/mag/user/v5/user/userHome"

    /**
     * A0-7：userHome v5 的计数（2026-11-03 soak 实测键名：data.fans_count / follow_count / showTopicNumber）。
     * 纯函数，JVM 可测；拒绝（success=false，游客就是这样）或形状不对返回 null。
     */
    fun parseUserCounts(json: String): UserCounts? {
        return try {
            val obj = JSONObject(json)
            if (obj.has("success") && !obj.optBoolean("success", false)) return null
            val d = obj.optJSONObject("data") ?: return null
            UserCounts(
                threads = d.optLong("showTopicNumber", -1L).takeIf { it >= 0 },
                fans = d.optLong("fans_count", -1L).takeIf { it >= 0 },
                following = d.optLong("follow_count", -1L).takeIf { it >= 0 },
            )
        } catch (e: Exception) {
            null
        }
    }

    /** A0-7：取别人的主页计数；没登录（游客）直接 null，不发请求 */
    suspend fun fetchUserCounts(token: String, uid: Long): UserCounts? =
        withContext(Dispatchers.IO) {
            if (token.isBlank() || uid <= 0) return@withContext null
            get("$USER_HOME?uid=$uid", token)?.let { parseUserCounts(it) }
        }

    fun parseMessageGroups(json: String): List<MessageGroup>? {
        return try {
            val obj = JSONObject(json)
            if (obj.has("success") && !obj.optBoolean("success")) return null
            val arr = obj.optJSONArray("list") ?: return null
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                MessageGroup(
                    id = o.optString("id"),
                    name = o.optString("name") ?: "",
                    count = o.optInt("count", 0),
                    // R3：组行 uid（官 APK LetterChatActivity 入参形态；缺失=0 不可进真链）
                    uid = o.optLong("uid", o.optLong("to_user_id", 0L)),
                    head = listOf("head", "avatar", "user_head", "icon").firstNotNullOfOrNull { k ->
                        o.optString(k).takeIf { it.startsWith("http") }
                    },
                )
            }
        } catch (e: Exception) { null }
    }

    private fun get(url: String, token: String): String? {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 12000
            conn.readTimeout = 15000
            conn.setRequestProperty("User-Agent", magappxUa(token))
            try {
                conn.inputStream.bufferedReader().readText()
            } finally { conn.disconnect() }
        } catch (e: Exception) { null }
    }

    /** 带身份的请求头只有一处（SdApi.identityUa，批 F）：原来这里抄的是抓包里的一串常量，所有安装共用一个设备号 */
    private fun magappxUa(token: String): String =
        io.github.deserthouse.sdgun.core.network.SdApi.identityUa(token)

    /** A70-05：官方 getUserInfo 走 POST form（nextclient auth.ts 已验证路径）；GET 无 id 不可用 */
    private fun postForm(url: String, token: String, form: String): String? {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 12000
            conn.readTimeout = 15000
            conn.setRequestProperty("User-Agent", magappxUa(token))
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            try {
                conn.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
                conn.inputStream.bufferedReader().readText()
            } finally { conn.disconnect() }
        } catch (e: Exception) { null }
    }

    /**
     * 本人/他人资料（A70-05）：POST {id: userId}——userId 来自登录响应（SessionStore 持久化）。
     * userId<=0（旧会话残留无 id）→ Failed，UI 呈失败并引导重登，不冒充空资料。
     */
    suspend fun fetchMyInfo(token: String, userId: Long): PrivateResult<UserProfile> =
        withContext(Dispatchers.IO) {
            if (userId <= 0L) return@withContext PrivateResult.Failed
            val body = postForm(MY_INFO, token, "id=$userId")
                ?: return@withContext PrivateResult.Failed
            if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
            val p = parseUserInfo(body) ?: return@withContext PrivateResult.Failed
            PrivateResult.Ok(p)
        }

    suspend fun fetchVisitors(token: String): PrivateResult<List<PersonItem>> =
        withContext(Dispatchers.IO) {
            val body = get(MY_VISITOR, token) ?: return@withContext PrivateResult.Failed
            if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
            val rows = parsePeople(body) ?: return@withContext PrivateResult.Failed
            PrivateResult.Ok(rows)
        }

    suspend fun fetchViewUsers(token: String): PrivateResult<List<PersonItem>> =
        withContext(Dispatchers.IO) {
            val body = get(MY_VIEW_USER, token) ?: return@withContext PrivateResult.Failed
            if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
            val rows = parsePeople(body) ?: return@withContext PrivateResult.Failed
            PrivateResult.Ok(rows)
        }

    suspend fun fetchFollows(token: String): PrivateResult<List<PersonItem>> =
        withContext(Dispatchers.IO) {
            val body = get(MY_FOLLOW, token) ?: return@withContext PrivateResult.Failed
            if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
            val rows = parsePeople(body) ?: return@withContext PrivateResult.Failed
            PrivateResult.Ok(rows)
        }

    /** 批 6 ④：黑名单整份（成功信封带 list——空数组也是取到了；没有 list / success:false = Failed，不当成空） */
    suspend fun fetchBlacks(token: String, page: Int = 1, step: Int = BLACKS_STEP): PrivateResult<List<PersonItem>> =
        withContext(Dispatchers.IO) {
            if (token.isBlank()) return@withContext PrivateResult.Failed
            val body = get("$BLACKS?p=$page&step=$step", token) ?: return@withContext PrivateResult.Failed
            if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
            val rows = parsePeople(body) ?: return@withContext PrivateResult.Failed
            PrivateResult.Ok(rows)
        }

    suspend fun fetchMessageGroups(token: String): PrivateResult<List<MessageGroup>> =
        withContext(Dispatchers.IO) {
            val body = get(MESSAGE_GROUP, token) ?: return@withContext PrivateResult.Failed
            if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
            val rows = parseMessageGroups(body) ?: return@withContext PrivateResult.Failed
            PrivateResult.Ok(rows)
        }

    // ── Q5（A1-10）：用户搜索（userSearch GET name，DataPage 族 singlePage；
    // jadx SearchPeopleActivity param name——旧「用户搜索缺口」翻案：端点在册可用）──
    const val USER_SEARCH = "https://mag1.sdgun.net/mag/user/v1/User/userSearch"

    suspend fun searchUsers(token: String, name: String): List<PersonItem>? =
        withContext(Dispatchers.IO) {
            if (name.isBlank()) return@withContext emptyList<PersonItem>()
            try {
                val url = "$USER_SEARCH?name=" +
                    java.net.URLEncoder.encode(name, "UTF-8")
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 12000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", magappxUa(token))
                try {
                    parsePeople(conn.inputStream.bufferedReader().readText())
                } finally { conn.disconnect() }
            } catch (e: Exception) { null }
        }

    // ── A-11（批 A1b）：我的回复 / 改签名 / 改头像 ──

    /** 「我的回复」（jadx API.User.replyList；行形态 = 2026-12-05 只读探针实测） */
    const val MY_REPLIES = "https://mag1.sdgun.net/mag/user/v1/User/userReplyList"
    /** 批 6 ④：黑名单，整份取（官方 BlackListActivity 同款 p=1、step=1000；行 = user_id / name / head，parsePeople 认这三个键） */
    const val BLACKS = "https://mag1.sdgun.net/mag/user/v1/User/blacks"
    const val BLACKS_STEP = 1000
    const val UPDATE_USER = "https://mag1.sdgun.net/mag/user/v4/User/updateUser"
    const val CHANGE_HEAD = "https://mag1.sdgun.net/mag/user/v1/user/changUserHead"

    /**
     * 我的一条回复。[pid]=这条回复自己的楼层号（接口的 `id`，也是 link 里的 reply_id）；
     * [lead]=回复开头的 @某人（接口 `reply_info`），[text]=回复正文（`reply_content`）——这两个是纯文本，
     * 照原样用；[pics]=回复带的图；[excerpt]=所回帖子的摘要（接口 `content`，是 HTML 片段，这里已经去掉标签）；
     * [timeText]=接口给的「11-25」这类日期串。
     * （2026-12-05 只读探针实测 17 行：reply_info / reply_content 没有标签也没有实体；content 里只有 img 标签。）
     */
    data class MyReplyRow(
        val pid: Long,
        val tid: Long,
        val forumName: String?,
        val timeText: String?,
        val lead: String?,
        val text: String,
        val pics: List<String>,
        val excerpt: String?,
    )

    /**
     * 解析 userReplyList（S05 口径：null=失败 / 拒绝 / 未知信封，空列表=合法空）。
     * 没有 tid 的行丢掉（点了没处去）。
     */
    fun parseMyReplies(json: String): List<MyReplyRow>? {
        return try {
            val obj = JSONObject(json)
            val success = obj.opt("success")
            if (success !is Boolean || !success) return null
            val arr = obj.optJSONArray("list") ?: return null
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val tid = o.optString("tid").toLongOrNull() ?: return@mapNotNull null
                if (tid <= 0) return@mapNotNull null
                MyReplyRow(
                    pid = o.optString("id").toLongOrNull() ?: 0L,
                    tid = tid,
                    forumName = o.optString("forumname").takeIf { it.isNotBlank() && it != "null" },
                    timeText = o.optString("pubdate").takeIf { it.isNotBlank() && it != "null" },
                    lead = o.optString("reply_info").takeIf { it.isNotBlank() && it != "null" },
                    text = o.optString("reply_content"),
                    pics = o.optJSONArray("pic_arr")?.let { pa ->
                        (0 until pa.length()).mapNotNull { j ->
                            pa.optJSONObject(j)?.optString("tburl")?.takeIf { it.startsWith("http") }
                                ?: pa.optJSONObject(j)?.optString("url")?.takeIf { it.startsWith("http") }
                        }
                    } ?: emptyList(),
                    excerpt = o.optString("content").takeIf { it.isNotBlank() && it != "null" }
                        ?.let { plainExcerpt(it) }?.takeIf { it.isNotBlank() },
                )
            }
        } catch (e: Exception) { null }
    }

    /** 所回帖的摘要（HTML 片段）去掉标签：表情图写成「[表情]」，其余标签直接去掉，实体还原（顺序见 HtmlText） */
    fun plainExcerpt(html: String): String =
        HtmlText.decodeEntities(
            html.replace(Regex("<img[^>]*class=\"[^\"]*img-emoj[^\"]*\"[^>]*>"), "[表情]")
                .replace(Regex("<[^>]*>"), ""),
        ).trim()

    suspend fun fetchMyReplies(token: String, page: Int): PrivateResult<List<MyReplyRow>> =
        withContext(Dispatchers.IO) {
            if (token.isBlank()) return@withContext PrivateResult.Failed
            val body = get("$MY_REPLIES?type=1&p=$page&step=20", token)
                ?: return@withContext PrivateResult.Failed
            if (isAuthRejected(body)) return@withContext PrivateResult.AuthExpired
            val rows = parseMyReplies(body) ?: return@withContext PrivateResult.Failed
            PrivateResult.Ok(rows)
        }

    /**
     * 改签名的表单（纯函数，JVM 可测）：`params` = 加密后的 `{"sign": 文本}`、`user_id` = 自己的编号
     * （jadx SimpleEditActivity.toNet：updateUser 分支 + commonJsonStr 里的 user_id）。
     */
    fun updateSignForm(uid: Long, sign: String, encrypt: (String) -> String): Map<String, String> = mapOf(
        "params" to encrypt(JSONObject().put("sign", sign).toString()),
        "user_id" to uid.toString(),
    )

    /**
     * 改头像成功之后服务端给的：[head]=新头像地址，[effective]=马上生效。
     * audit 为 "1" 时官方客户端当场换成新头像（UserInformationActivity.uploadPic），其余情况留着旧头像等审核。
     */
    data class AvatarChange(val head: String?, val effective: Boolean)

    /** 改头像的应答（纯函数，JVM 可测）：data = 新头像地址；拒绝 / 未知信封 = null */
    fun parseAvatarChange(body: String?): AvatarChange? {
        if (body.isNullOrBlank()) return null
        return try {
            val obj = JSONObject(body)
            val success = obj.opt("success")
            if (success !is Boolean) return null
            if (!success) return null
            val d = obj.opt("data")
            val head = when (d) {
                is String -> d.takeIf { it.startsWith("http") }
                else -> d?.let { (it as? JSONObject)?.optString("head") ?: (it as? JSONObject)?.optString("url") }
                    ?.takeIf { x -> x.startsWith("http") }
            }
            AvatarChange(head, effective = "1" == obj.optString("audit"))
        } catch (e: Exception) { null }
    }

    /**
     * A-11：个人资料的写操作（改签名 / 改头像）。写面只做不测：真实实现按 jadx 契约写，验证止步合成矩阵。
     * 调试包的假服务按分支直接给结果（Confirmed / Rejected / Unknown），零触网。
     */
    interface ProfileWriter {
        suspend fun updateSign(token: String, uid: Long, sign: String): MutationResult
        suspend fun changeAvatar(token: String, uid: Long, image: ByteArray, mime: String): MutationResult
    }

    class HttpProfileWriter : ProfileWriter {
        override suspend fun updateSign(token: String, uid: Long, sign: String): MutationResult =
            withContext(Dispatchers.IO) {
                if (token.isBlank() || uid <= 0L) return@withContext MutationResult.Rejected(0, "请先登录")
                val form = updateSignForm(uid, sign) { io.github.deserthouse.sdgun.core.network.SdApi.encryptParams(it) }
                    .entries.joinToString("&") { (k, v) ->
                        java.net.URLEncoder.encode(k, "UTF-8") + "=" + java.net.URLEncoder.encode(v, "UTF-8")
                    }
                // 连不上 / 没应答 = Unknown（保稿，不自动重发）；有状态码就按状态码和信封判
                val raw = postFormRaw(UPDATE_USER, token, form) ?: return@withContext MutationResult.OutcomeUnknown
                verdict(raw.first, raw.second)
            }

        override suspend fun changeAvatar(token: String, uid: Long, image: ByteArray, mime: String): MutationResult =
            withContext(Dispatchers.IO) {
                if (token.isBlank() || uid <= 0L) return@withContext MutationResult.Rejected(0, "请先登录")
                val boundary = "sdgun" + java.util.UUID.randomUUID().toString().replace("-", "")
                val body = io.github.deserthouse.sdgun.feature.thread.UploadMultipart.build(
                    boundary, mapOf("user_id" to uid.toString()), "image", "avatar.jpg", image, mime,
                )
                try {
                    val conn = URL(CHANGE_HEAD).openConnection() as HttpURLConnection
                    conn.requestMethod = "POST"
                    conn.doOutput = true
                    conn.connectTimeout = 15000
                    conn.readTimeout = 30000
                    conn.setRequestProperty("User-Agent", magappxUa(token))
                    conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                    conn.setFixedLengthStreamingMode(body.size)
                    try {
                        conn.outputStream.use { it.write(body) }
                        val code = conn.responseCode
                        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                            ?.bufferedReader()?.readText()
                        verdict(code, text)
                    } finally { conn.disconnect() }
                } catch (e: Exception) {
                    MutationResult.OutcomeUnknown
                }
            }

        /** 表单 POST，返回状态码与应答体（4xx / 5xx 的体在 errorStream 里也读出来）；连不上 = null */
        private fun postFormRaw(url: String, token: String, form: String): Pair<Int, String?>? {
            return try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 12000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", magappxUa(token))
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                try {
                    conn.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                        ?.bufferedReader()?.readText()
                    code to text
                } finally { conn.disconnect() }
            } catch (e: Exception) { null }
        }

        /** 信封判定（A28-02 同口径）；成功时 payload 里带新头像地址 */
        private fun verdict(code: Int, text: String?): MutationResult =
            when (val v = io.github.deserthouse.sdgun.core.mutation.MutationResponseAdapter.judge(code, text)) {
                is io.github.deserthouse.sdgun.core.mutation.MutationVerdict.Confirmed ->
                    MutationResult.Confirmed(v.detail, v.payload)
                is io.github.deserthouse.sdgun.core.mutation.MutationVerdict.Rejected ->
                    MutationResult.Rejected(v.code, v.msg)
                io.github.deserthouse.sdgun.core.mutation.MutationVerdict.Unknown -> MutationResult.OutcomeUnknown
            }
    }

    /**
     * 调试包的假服务（合成关闭制，零触网）：confirm=成功（头像马上生效）/ audit=头像已提交、等审核 /
     * reject=服务端拒绝 / timeout=结果未知。其余未知分支按 confirm 处理。
     */
    class FakeProfileWriter(private val branch: String) : ProfileWriter {
        override suspend fun updateSign(token: String, uid: Long, sign: String): MutationResult {
            kotlinx.coroutines.delay(400)
            return when (branch) {
                "reject" -> MutationResult.Rejected(403, "假服务：权限不足（模拟）")
                "timeout" -> MutationResult.OutcomeUnknown
                else -> MutationResult.Confirmed("假服务受理", sign)
            }
        }

        override suspend fun changeAvatar(token: String, uid: Long, image: ByteArray, mime: String): MutationResult {
            kotlinx.coroutines.delay(400)
            return when (branch) {
                "reject" -> MutationResult.Rejected(413, "假服务：图片过大（模拟）")
                "timeout" -> MutationResult.OutcomeUnknown
                // 官方 UserInformationActivity.uploadPic 的两种成功形态：audit=1 当场生效，没有 audit 等审核
                "audit" -> MutationResult.Confirmed("假服务受理", "$FAKE_AVATAR_BODY}")
                else -> MutationResult.Confirmed("假服务受理", "$FAKE_AVATAR_BODY,\"audit\":\"1\"}")
            }
        }
    }

    private const val FAKE_AVATAR_BODY =
        "{\"success\":true,\"data\":\"https://bbs.sdgun.com.cn/data/attachment/common/d6/common_39_icon.jpg\""
}
