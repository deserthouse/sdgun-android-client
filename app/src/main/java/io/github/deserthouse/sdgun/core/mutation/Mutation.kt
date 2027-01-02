package io.github.deserthouse.sdgun.core.mutation

import io.github.deserthouse.sdgun.core.model.MutationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 写操作种类（G4，端点=tests/probe_out_login/write_catalog_static.json 静态编目）。
 */
enum class MutationKind(val url: String) {
    /**
     * 回帖：POST 表单 tid / reply_id（引用的楼层，没有就空）/ circle_id（帖子所在板块的 fid）/ content（纯文字，
     * 表情是 {:名字:}）/ image（图片附件编号逗号串；带视频时 video=视频编号、image=封面编号）/ users（@ 了人才带）。
     * 2026-12-05 按 jadx CommonCommentActivity → FroumFriendsDataView 复核；没有 auth。
     */
    REPLY("https://mag1.sdgun.net/mag/circle/v1/Forum/replyAdd"),

    /** 点赞：POST 表单 content_id（楼层 pid 或主楼 pid） */
    APPLAUD("https://mag1.sdgun.net/mag/circle/v1/Forum/contentAddApplaud"),

    /** 收藏：POST 表单 title/url/content_type/id/content_id（参数序=静态编目；真实字段验收=用户 MANUAL） */
    COLLECT("https://mag1.sdgun.net/mag/user/v1/User/userCollectAdd"),

    /**
     * 发帖：POST 表单 title / content（内容块的 JSON 数组，见 PostContent）/ fid / circle_id（板块树节点的 id，
     * 不是 fid，也不在 threadAddColumnInfoV2 的响应里）；选了分类才带 type_id，@ 了人才带 users（jadx ThreadPostActivity.toPost 同构）；
     * 编辑态另带 tid+modthreadkey（→editContent 端点，本版不做编辑 UI——modthreadkey 取值链未实测）；
     * auth=同盾参数本站未配（partner_key 为空时不带），真实提交验收=用户 MANUAL。
     */
    THREAD_POST("https://mag1.sdgun.net/mag/circle/v1/Forum/threadAdd"),

    /**
     * 投票（R2/P1 新口径：合成关闭即关闭）：jadx VoteListDataView 实证
     * GET addVote?content_id&option_id（非 POST）——HttpGateway 需 GET 分支；
     * option_id 来源=vote 列表解析（选项数据源=content 域，端点形态待真帖样本）。
     */
    VOTE("https://mag1.sdgun.net/mag/circle/v1/show/addVote"),

    /**
     * Q2 取消赞（toggle 后半）：POST 表单 content_id。
     * jadx FroumDataView.addApplaud 实锤：isApplaud ? contentCancelApplaud : contentAddApplaud，
     * toggle 语义（同一按钮按当前态切换端点），content_id=楼层 pid（与 Add 同键）。
     */
    APPLAUD_CANCEL("https://mag1.sdgun.net/mag/circle/v1/Forum/contentCancelApplaud"),

    /**
     * Q2 取消收藏：GET query id（=收藏记录 id，userCollectList 行 id 键）。
     * jadx OperationHelper.collectDelete 实锤：url.param("id").get(task)。
     */
    COLLECT_DELETE("https://mag1.sdgun.net/mag/circle/v1/collect/collectDelete"),

    /**
     * Q2 关注：GET query user_id（jadx UserHomeFragment.attentionToNet：
     * SocializeConstants.TENCENT_UID="user_id"——扩展侧旧记"uid"不精确，以 jadx 为准）。
     */
    FOLLOW_ADD("https://mag1.sdgun.net/mag/user/v1/UserRelation/fansAdd"),

    /**
     * Q2 取消关注：GET query user_id + remove_his（0=保留关系记录 / 1=连历史一并移除；
     * 官方 UI 默认 0——jadx UserHomeFragment :947）。
     */
    FOLLOW_REMOVE("https://mag1.sdgun.net/mag/user/v1/UserRelation/removeRelation"),

    /**
     * Q2 私信发送：POST 表单 uid + content。
     * jadx LetterChatActivity.sendMessage 实锤（成功后 500ms 刷新列表——本端也走重拉）。
     */
    MESSAGE_SEND("https://mag1.sdgun.net/mag/user/v1/UserNotify/userMessageSendMsg"),

    /**
     * 批 6 ①（审查报告 §三十九）：加入板块。POST 表单 circle_id = 板块树节点的 id（与发帖时的 circle_id 同一个编号，
     * **不是**板块编号 fid；jadx JoinCircleDataView.java:85 `param("circle_id", getData().getId())`）。官方点了之后只看成功与否。
     */
    BOARD_JOIN("https://mag1.sdgun.net/mag/circle/v1/show/circleAttention"),

    /** 批 6 ①：退出板块。POST 表单 circle_id；地址官方就是这个拼写（circleCancleAttention） */
    BOARD_LEAVE("https://mag1.sdgun.net/mag/circle/v1/show/circleCancleAttention"),

    /**
     * 批 6 ②（审查报告 §四十二）：改密第一步——给绑定的手机号发短信验证码。POST 表单 country_code / phone
     * （jadx ChangePasswordActivity.codeGet :388 ~ :394；区号取站点配置，配置里只有中国 86）。
     */
    PASSWORD_CODE_REQUEST("https://mag1.sdgun.net/mag/user/v1/User/changePswdPhoneCode"),

    /**
     * 批 6 ②：改密第二步。POST 表单 phone / password（= SdApi.encryptPassword(新密码)，与登录密码同一套）/ code
     * （jadx ChangePasswordActivity :202 ~ :205）。成功之后官方即登出（:209 ~ :224），本端同口径。
     */
    PASSWORD_CHANGE("https://mag1.sdgun.net/mag/user/v5/user/changePassword"),

    /**
     * 批 6 ④（审查报告 §四十一 / §四十三）：拉黑。POST 表单 black_id（jadx UserHomeActivity 的「拉黑」→ UserBlackListDataView；
     * 地址按名单页那一处的大小写 `…/User/blackAdd`——聊天面板里那一处写成小写 user，API 表里两条都有）。
     */
    BLOCK_ADD("https://mag1.sdgun.net/mag/user/v1/User/blackAdd"),

    /** 批 6 ④：解除拉黑。POST 表单 black_id（jadx BlackListActivity 的「解除拉黑」） */
    BLOCK_REMOVE("https://mag1.sdgun.net/mag/user/v1/User/blackDelete"),

    // ── 编目区（端点形态已勘定、功能未接线）──
    // 编辑帖：POST Forum/editContent {tid, modthreadkey, title, content, fid, circle_id[, users, vest_id,
    //   classified_id, type_id]}（jadx ThreadPostActivity.toPost 编辑分支同构）；
    // 编辑详情回填：GET Forum/editThreadDetail {content_id, modthreadkey}。
    // **modthreadkey 官方 App 内不可达**（仅 UrlScheme 外部注入 EditThreadPost intent；threadView 40
    // 字段无此键、全 App 无赋值点）→ 编辑 UI 无键可用，如实挂起（2026-11-02 Q2 勘定）。
    // 删除帖：API.java 无 delThread/delComment 端点（F 域编辑删除族=编目缺口维持）。
    ;

    /** 请求方法默认值单一事实源（Q2：GET 类端点收敛至此，MutationRequest 默认取本值） */
    val defaultMethod: String
        get() = when (this) {
            VOTE, COLLECT_DELETE, FOLLOW_ADD, FOLLOW_REMOVE -> "GET"
            else -> "POST"
        }
}

/**
 * 一次写操作的请求（表单参数键值对；值经 URLEncoder 编码）。
 */
data class MutationRequest(
    val kind: MutationKind,
    val params: Map<String, String>,
    val token: String,
    /** 方法默认取 kind.defaultMethod（Q2 单一事实源；历史显式传参仍被尊重） */
    val method: String = kind.defaultMethod,
)

/** 传输层原始应答（A24-01：状态与体分离交付，判定与传输解耦可测）。 */
data class MutationRawResponse(val httpCode: Int, val body: String?, val transportError: Exception? = null)

/**
 * 传输层抽象：真实实现=HttpURLConnection；测试注入合成应答（零触网）。
 * 注意：默认 get() 借 post 通道仅为编译兼容——**生产传输必须覆写 get() 为真 GET**
 * （Q2 前的默认实现把 GET 变体发成空体 POST，VOTE 未真探故未暴露；Q2 引入三个
 * 真 GET 端点[取消收藏/关注/取关]后按实线语义修正）。
 */
fun interface MutationTransport {
    fun post(url: String, form: String, userAgent: String): MutationRawResponse

    /** R2/Q2：GET 变体（VOTE/取消收藏/关注族；query 串由调用方拼好） */
    fun get(url: String, userAgent: String): MutationRawResponse = post(url, "", userAgent)
}

/** 写操作判定结果：Confirmed 仅出自已验证的成功信封；未知形态一律 Unknown（保稿，A24-01）。 */
sealed class MutationVerdict {
    /** payload=原始响应体（Q3：THREAD_POST 成功定位用） */
    data class Confirmed(val detail: String, val payload: String? = null) : MutationVerdict()
    data class Rejected(val code: Int, val msg: String) : MutationVerdict()
    object Unknown : MutationVerdict()
}

/**
 * 响应判定（A24-01 / A28-02 修正）：先按 HTTP 状态分流，再做严格类型信封验证；
 * **无 success 字段/非 JSON/空体/HTML 网关页/success 非布尔类型 = Unknown**——绝不因
 * "2xx 且没看到拒绝"而判成功；**非 2xx 一律不得 Confirmed**（403/500 即使携带
 * success:true 载荷也是服务端矛盾形态，按传输层拒绝处理）。
 * 信封模式依据：全站读端点统一 `{success:bool, code, msg}`（circleTree/forumView 等实测）；
 * replyAdd 真实成功形态无权威文档，未知即保守，MANUAL 回传报文后收紧判据（只加规则不改行为）。
 */
object MutationResponseAdapter {

    fun judge(httpCode: Int, body: String?): MutationVerdict {
        if (httpCode !in 200..299) {
            // A28-02：非成功状态码绝不 Confirmed；body 若携带业务拒绝信封则透出其 msg
            val obj = body?.let { b -> runCatching { org.json.JSONObject(b) }.getOrNull() }
            val msg = obj?.optString("msg")?.takeIf { it.isNotBlank() }
            return MutationVerdict.Rejected(httpCode, msg ?: "HTTP $httpCode")
        }
        val obj = body?.let { b ->
            runCatching { org.json.JSONObject(b) }.getOrNull()
        } // HTML/空体/截断 → null
        if (obj == null || !obj.has("success")) return MutationVerdict.Unknown
        // A28-02：严格布尔类型——org.json.optBoolean 会把字符串 "true" parseBoolean，
        // 服务端若返回字符串形态属未知信封，保守 Unknown（保稿）
        val successRaw = obj.opt("success")
        if (successRaw !is Boolean) return MutationVerdict.Unknown
        val msg = obj.optString("msg").takeIf { it.isNotBlank() }
        return when (successRaw) {
            true -> MutationVerdict.Confirmed(msg ?: "已受理", body)
            false -> MutationVerdict.Rejected(obj.optInt("code", httpCode), msg ?: "服务端拒绝")
        }
    }
}

/**
 * 写操作传输网关（G4 契约落地）：
 * - [HttpMutationGateway] 真端点（正式；可注入传输层供 JVM 反例）
 * - [FakeMutationGateway] 离线假服务（debug 装机验证：Confirmed/Rejected/超时三分支脚本化，
 *   绝不触网——真实写入=用户本人 MANUAL，红线）
 */
interface MutationGateway {
    suspend fun execute(request: MutationRequest): MutationResult
}

/** 真端点网关：POST 表单 + MAGAPPX UA（token 第 8 段，与读面同源）。 */
class HttpMutationGateway(private val transport: MutationTransport = HttpURLConnectionTransport()) :
    MutationGateway {

    override suspend fun execute(request: MutationRequest): MutationResult =
        withContext(Dispatchers.IO) {
            val body = request.params.entries.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }
            val raw = try {
                if (request.method == "GET") {
                    val qs = request.params.entries.joinToString("&") { (k, v) ->
                        "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
                    }
                    transport.get(request.kind.url + "?" + qs, magappxUa(request.token))
                } else {
                    transport.post(request.kind.url, body, magappxUa(request.token))
                }
            } catch (e: Exception) {
                MutationRawResponse(0, null, e)
            }
            when (raw.transportError) {
                null -> when (val v = MutationResponseAdapter.judge(raw.httpCode, raw.body)) {
                    is MutationVerdict.Confirmed -> MutationResult.Confirmed(v.detail, v.payload)
                    is MutationVerdict.Rejected -> MutationResult.Rejected(v.code, v.msg)
                    MutationVerdict.Unknown -> MutationResult.OutcomeUnknown
                }
                else -> MutationResult.OutcomeUnknown
            }
        }

    /** 带身份的请求头只有一处（SdApi.identityUa，批 F，独立复审 R2-13）：原来抄的是抓包里的一串常量，与 ProfileRepository 那份还差着写法 */
    private fun magappxUa(token: String): String =
        io.github.deserthouse.sdgun.core.network.SdApi.identityUa(token)
}

/** 真实传输：HttpURLConnection（A24-01 修正：先按状态码选流，再解析）。 */
class HttpURLConnectionTransport : MutationTransport {

    override fun post(url: String, form: String, userAgent: String): MutationRawResponse {
        var code = 0
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 10000
            conn.readTimeout = 12000
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            try {
                conn.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
                code = conn.responseCode
                // A24-01：4xx/5xx 的可读体在 errorStream——先按状态选流再读
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.readText()
                MutationRawResponse(code, text, null)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            MutationRawResponse(0, null, e)
        }
    }

    /** Q2：真 GET（取消收藏/关注族/VOTE）——不再借 POST 通道发空体。 */
    override fun get(url: String, userAgent: String): MutationRawResponse {
        var code = 0
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 10000
            conn.readTimeout = 12000
            conn.setRequestProperty("User-Agent", userAgent)
            try {
                code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.readText()
                MutationRawResponse(code, text, null)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            MutationRawResponse(0, null, e)
        }
    }
}

/** 离线假服务（debug 装机验证）：分支脚本化，零网络。 */
class FakeMutationGateway(private val branch: String) : MutationGateway {

    override suspend fun execute(request: MutationRequest): MutationResult =
        withContext(Dispatchers.IO) {
            traceFakeRequest(request)
            Thread.sleep(400) // 模拟 RTT，让 Submitting 态可见
            when (branch) {
                "reject" -> MutationResult.Rejected(403, "假服务：权限不足（模拟）")
                "timeout" -> MutationResult.OutcomeUnknown
                else -> MutationResult.Confirmed("假服务受理：${request.kind.name}")
            }
        }
}

/**
 * 假服务收到的请求留一行痕（logcat，标签 SdMutation）：装机走查据此核对页面上发出去的参数——
 * circle_id 取的是不是板块树、正文是不是内容块、附件编号对不对得上。只在调试包的假服务模式下写，
 * 不带令牌。JVM 单测里 android.util.Log 不可用，包一层 runCatching。
 * 改密的两个种类不写（批 6 ②）：参数里有手机号、验证码和密码的密文——哪怕只是调试包，这些也不进日志；
 * 要核那两串表单，JVM 里经记录传输看（Batch6PasswordFollowPinTest）。
 */
fun traceFakeRequest(request: MutationRequest) {
    if (request.kind == MutationKind.PASSWORD_CODE_REQUEST || request.kind == MutationKind.PASSWORD_CHANGE) return
    runCatching {
        android.util.Log.d("SdMutation", "fake ${request.kind}: ${request.params}")
    }
}
