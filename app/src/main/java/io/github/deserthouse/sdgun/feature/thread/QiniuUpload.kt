package io.github.deserthouse.sdgun.feature.thread

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Random
import java.util.zip.CRC32

/**
 * 七牛上传链（批 A1b / A-12）。本站官方 APK 的资源里 forumCloudStorage=qiniu，发帖的图不走 uploadPicNew
 * （那是「本地存储」模式的契约），而是官方 QiNiuUploader 的三步：
 *  ① `GET getQiNiuToken` 拿上传令牌；
 *  ② 把文件传到七牛——不超过 4 MB 用表单上传，更大走分片 v1（mkblk → mkfile）；
 *  ③ `POST uploadQiNiuPicNew`（视频是 `uploadQiNiuVideoNew`）拿七牛上的 key 换附件编号 aid。
 * 请求的格式照官方 APK 里带的七牛 SDK（8.x）逐项复刻。协议部分是纯函数（JVM 可测）；
 * 网络部分经 [HttpSender] 发出，测试把它指向本机假服务，回放「取令牌 → 上传 → 换编号」整条链。
 * 真实的上传与发帖不用真实账号测（写面只做不测）；这条链在真机上的第一次是用户自己发帖的时候。
 */

data class HttpCall(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
    /** 大请求的上传进度（0..100）；GET 和小请求不报 */
    val onProgress: ((Int) -> Unit)? = null,
    val connectTimeoutMs: Int = 15_000,
    val readTimeoutMs: Int = 60_000,
)

data class HttpReply(val code: Int, val body: ByteArray?, val url: String = "") {
    val ok: Boolean get() = code in 200..299
    val text: String? get() = body?.toString(Charsets.UTF_8)
}

fun interface HttpSender {
    /** 发一个请求。状态码原样返回（4xx / 5xx 的应答体也读出来）；连不上抛 IOException */
    fun send(call: HttpCall): HttpReply
}

/** 真实传输：HttpURLConnection（不指定代理，走系统设置——模拟器上就是中继代理） */
class UrlConnectionHttpSender : HttpSender {
    override fun send(call: HttpCall): HttpReply {
        val conn = URL(call.url).openConnection() as HttpURLConnection
        conn.requestMethod = call.method
        conn.connectTimeout = call.connectTimeoutMs
        conn.readTimeout = call.readTimeoutMs
        for ((k, v) in call.headers) conn.setRequestProperty(k, v)
        val body = call.body
        try {
            if (body != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { out ->
                    var i = 0
                    var last = -1
                    while (i < body.size) {
                        val n = minOf(64 * 1024, body.size - i)
                        out.write(body, i, n)
                        i += n
                        val pct = i * 100 / body.size
                        if (pct != last) {
                            last = pct
                            call.onProgress?.invoke(pct)
                        }
                    }
                }
            }
            val code = conn.responseCode
            val bytes = (if (code in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes() }
            return HttpReply(code, bytes, call.url)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * 要上传的内容：总长 + 每次给一个新的流。小文件用 [of]（已在内存里的字节）；
 * 视频用流式的——分片上传一块读一块，内存里只有当前这一块（2026-12-05 复查：原来整段 readBytes 再切成一堆块，
 * 一段 200 MB 的视频峰值要占 400 MB 内存，手机上直接崩）。
 */
class UploadBody(val length: Long, private val openStream: () -> java.io.InputStream) {
    /** 每次给一个新的流 */
    fun open(): java.io.InputStream = openStream()

    /** 整段读进内存（只在不超过表单上传阈值时用） */
    fun readAll(): ByteArray = openStream().use { it.readBytes() }

    companion object {
        fun of(bytes: ByteArray): UploadBody = UploadBody(bytes.size.toLong()) { bytes.inputStream() }
    }
}

/** 上传过程中任何一步的失败，带上给用户看的原因 */
class QiniuException(message: String) : IOException(message)

object QiniuProtocol {
    const val PUT_THRESHOLD = 4 * 1024 * 1024
    const val BLOCK_SIZE = 4 * 1024 * 1024

    /** 七牛 SDK 写死的表单边界 */
    const val FORM_BOUNDARY = "werghnvt54wef654rjuhgb56trtg34tweuyrgf"

    const val API_BASE = "https://mag1.sdgun.net"
    const val TOKEN_URL = "$API_BASE/core/attachment/attachment/getQiNiuToken"
    const val PIC_SAVE_URL = "$API_BASE/core/attachment/attachment/uploadQiNiuPicNew"
    const val VIDEO_SAVE_URL = "$API_BASE/core/attachment/Attachment/uploadQiNiuVideoNew"

    /** 区域查询（七牛的公开接口，但要有合法的 AK 才应答）；查不到时用 z0 的上传域名 */
    const val UC_QUERY_URL = "https://uc.qbox.me/v4/query"
    const val FALLBACK_UP_HOST = "https://upload.qiniup.com"

    /** 上传令牌：[raw] 原样放进请求；[accessKey] / [bucket] 用来查区域；[deadline] 是过期时刻（秒） */
    data class UploadToken(val raw: String, val accessKey: String, val bucket: String, val deadline: Long)

    /** 上传完成后七牛回调应答里的图片信息（缺哪项哪项就是 null） */
    data class UploadMeta(val width: Int?, val height: Int?, val size: Long?) {
        companion object {
            val EMPTY = UploadMeta(null, null, null)
        }
    }

    data class PicSaved(val aid: String, val url: String?)
    data class VideoSaved(val videoAid: String, val picAid: String)

    /** getQiNiuToken 的应答：`{"success":true,"data":"AK:签名:编码后的策略"}`。拒绝 / 不是认识的形态 = null */
    fun parseTokenResponse(body: String?): UploadToken? {
        val obj = runCatching { JSONObject(body ?: return null) }.getOrNull() ?: return null
        if (obj.opt("success") != true) return null
        return parseToken(obj.opt("data") as? String)
    }

    /**
     * 令牌本体（SDK UpToken.parse 同构）：三段——AK、签名、URL-safe Base64 的策略；
     * 策略里 `scope` 冒号前是空间名，`deadline` 必须有。（2026-12-05 只读探针实测：三段长度 40 / 28 / 612，
     * 策略键 callbackBody、callbackHost、callbackUrl、deadline、mimeLimit、scope；mimeLimit 是以 ! 开头的黑名单。）
     */
    fun parseToken(token: String?): UploadToken? {
        val parts = token?.split(":") ?: return null
        if (parts.size != 3 || parts[0].isEmpty()) return null
        val policy = decodePolicy(token) ?: return null
        val scope = policy.optString("scope")
        if (scope.isEmpty()) return null
        val deadline = policy.optLong("deadline", 0L)
        if (deadline <= 0L) return null
        return UploadToken(token, parts[0], scope.substringBefore(':'), deadline)
    }

    fun decodePolicy(token: String): JSONObject? {
        val mid = token.split(":").getOrNull(2) ?: return null
        return try {
            JSONObject(String(Base64.getUrlDecoder().decode(mid), Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    /** 某一时刻令牌是否还能用：过期前 60 秒就不再用 */
    fun tokenUsable(token: UploadToken, nowMs: Long): Boolean =
        token.accessKey.isNotEmpty() && token.bucket.isNotEmpty() && token.deadline - nowMs / 1000 > 60

    /**
     * 区域查询应答 → 上传域名。新格式 `hosts[0].up.domains[]`（实测 z0：upload.qiniup.com、up.qiniup.com），
     * 旧格式 `hosts[0].up.old[]` 或 `up.https.main[]` 也认；域名不带协议时按 [https] 补。解不出来返回 null。
     */
    fun upHost(zoneBody: String?, https: Boolean): String? {
        val up = runCatching { JSONObject(zoneBody ?: return null) }
            .getOrNull()?.optJSONArray("hosts")?.optJSONObject(0)?.optJSONObject("up") ?: return null
        val domain = hostOf(up, "domains") ?: hostOf(up, "old")
            ?: hostOf(up, "https") ?: hostOf(up, "http")
        return domain?.let { withScheme(it, https) }
    }

    /** up 下面的一个键：字符串数组（domains / old）、带 main / backup 的对象（旧格式）、或单个字符串 */
    private fun hostOf(up: JSONObject, key: String): String? = when (val v = up.opt(key)) {
        is JSONArray -> firstString(v)
        is JSONObject -> firstString(v.optJSONArray("main")) ?: firstString(v.optJSONArray("backup"))
        is String -> v.takeIf { it.isNotBlank() }
        else -> null
    }

    private fun firstString(arr: JSONArray?): String? =
        (0 until (arr?.length() ?: 0)).mapNotNull { arr?.optString(it) }.firstOrNull { it.isNotBlank() }

    fun withScheme(host: String, https: Boolean): String {
        val h = host.trim()
        return when {
            h.startsWith("http://", true) || h.startsWith("https://", true) -> h
            else -> (if (https) "https://" else "http://") + h
        }.trimEnd('/')
    }

    /** 七牛的 URL-safe Base64（无填充） */
    fun urlSafeBase64(s: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))

    private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd")

    /** 令牌里的日期目录：设备时区的 yyyyMMdd（官方 SimpleDateFormat("yyyyMMdd")） */
    fun dayPath(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(nowMs).atZone(zone).format(DAY)

    /**
     * 七牛上的对象名（官方 QiNiuUploader.onUpload 同构）：`<prefix><yyyyMMdd>/<毫秒><0-999>_<0-999><扩展名>`。
     * 图片前缀 `pic/`、视频 `video/`；视频封面也是 `pic/`，扩展名 .jpg。
     */
    fun key(prefix: String, nowMs: Long, r1: Int, r2: Int, ext: String, zone: ZoneId = ZoneId.systemDefault()): String =
        "$prefix${dayPath(nowMs, zone)}/$nowMs${r1.coerceIn(0, 999)}_${r2.coerceIn(0, 999)}$ext"

    /** 文件名里的反斜杠和引号转义（SDK Utils.formEscape） */
    fun formEscape(name: String): String = name.replace("\\", "\\\\").replace("\"", "\\\"")

    /**
     * 表单上传的请求体（SDK RequestTransaction.uploadFormData 同构）：字段 `key`、`token`，最后是文件部分 `file`。
     * 文件部分的头与 SDK 一字不差——文件名那一行后面是单个换行、`Content-Type:` 后面没有空格。
     */
    fun formBody(boundary: String, key: String, token: String, fileName: String, mime: String, file: ByteArray): ByteArray {
        val head = StringBuilder()
        for ((k, v) in listOf("key" to key, "token" to token)) {
            head.append("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"").append(k).append("\"\r\n\r\n")
                .append(v).append("\r\n")
        }
        head.append("--").append(boundary).append("\r\n")
            .append("Content-Disposition: form-data; name=\"file\"; filename=\"").append(formEscape(fileName)).append("\"\n")
            .append("Content-Type:").append(mime).append("\r\n\r\n")
        return head.toString().toByteArray(Charsets.UTF_8) + file +
            "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
    }

    fun formHeaders(boundary: String, token: String): Map<String, String> = mapOf(
        "Content-Type" to "multipart/form-data; boundary=$boundary",
        "Authorization" to "UpToken $token",
    )

    fun blockHeaders(token: String): Map<String, String> = mapOf(
        "Authorization" to "UpToken $token",
        "Content-Type" to "application/octet-stream",
    )

    /** 分片上传 v1 的三个地址（SDK 同构；地址里的参数都是 URL-safe Base64） */
    fun mkblkUrl(host: String, blockSize: Int): String = "$host/mkblk/$blockSize"

    fun bputUrl(host: String, ctx: String, offset: Long): String = "$host/bput/$ctx/$offset"

    fun mkfileUrl(host: String, fileSize: Long, mime: String, key: String, fileName: String): String =
        "$host/mkfile/$fileSize/mimeType/${urlSafeBase64(mime)}/key/${urlSafeBase64(key)}" +
            "/fname/${urlSafeBase64(fileName)}"

    fun crc32(bytes: ByteArray): Long = CRC32().apply { update(bytes) }.value

    /** mkblk / bput 的应答：`{"ctx":"…","crc32":…}`；缺 ctx、或 crc32 与发出的块不符 = null（SDK 的判据） */
    fun parseCtx(body: String?, sentChunk: ByteArray): String? {
        val obj = runCatching { JSONObject(body ?: return null) }.getOrNull() ?: return null
        val ctx = obj.optString("ctx").takeIf { it.isNotEmpty() } ?: return null
        return if (obj.optLong("crc32", -1L) == crc32(sentChunk)) ctx else null
    }

    /**
     * 上传完成的应答是七牛回调业务服务器的结果。官方客户端读的是 `data` 里的 w / h / size；
     * 没有包一层的（顶层直接就是回调体）也认。
     */
    fun parseUploadMeta(body: String?): UploadMeta {
        val obj = runCatching { JSONObject(body ?: return UploadMeta.EMPTY) }.getOrNull()
        ?: return UploadMeta.EMPTY
        val inner = obj.optJSONObject("data") ?: obj
        return UploadMeta(
            width = inner.optInt("w").takeIf { it > 0 },
            height = inner.optInt("h").takeIf { it > 0 },
            size = inner.optLong("size").takeIf { it > 0 },
        )
    }

    /** uploadQiNiuPicNew 的应答：`{"success":true,"data":{"aid":"…","url":"…"}}` */
    fun parsePicSaved(body: String?): PicSaved? {
        val obj = runCatching { JSONObject(body ?: return null) }.getOrNull() ?: return null
        if (obj.opt("success") != true) return null
        val data = obj.optJSONObject("data")
        // 常规形态 data 是对象 {aid, url}；data 直接就是编号字符串、或 aid 在顶层的也认
        val aid = (data?.optString("aid")
            ?: (obj.opt("data") as? String)
            ?: obj.optString("aid")).takeIf { it.isNotBlank() && it != "null" }
        return aid?.let { PicSaved(it, data?.optString("url")?.takeIf { u -> u.startsWith("http") }) }
    }

    /** uploadQiNiuVideoNew 的应答：顶层的 video_aid / pic_aid（包在 data 里的也认） */
    fun parseVideoSaved(body: String?): VideoSaved? {
        val obj = runCatching { JSONObject(body ?: return null) }.getOrNull() ?: return null
        if (obj.has("success") && obj.opt("success") != true) return null
        val data = obj.optJSONObject("data")
        fun pick(k: String) = (obj.optString(k).takeIf { it.isNotBlank() && it != "null" }
            ?: data?.optString(k)?.takeIf { it.isNotBlank() && it != "null" })
        val video = pick("video_aid") ?: return null
        val pic = pick("pic_aid") ?: return null
        return VideoSaved(video, pic)
    }

    /** 七牛那边的失败原因（给用户看的）。业务服务器拒绝的理由在应答体的 error 里，能读到就带上 */
    fun uploadFailReason(code: Int, body: String?): String {
        val detail = runCatching { JSONObject(body ?: "") }.getOrNull()?.optString("error")
            ?.takeIf { it.isNotBlank() }
        return when (code) {
            401 -> "上传凭证无效或已过期，请重试"
            403 -> "七牛拒绝了这次上传（文件类型或大小不允许）" + (detail?.let { "：$it" } ?: "")
            413 -> "文件太大了"
            0 -> "连不上上传服务器"
            else -> "上传失败（HTTP $code）" + (detail?.let { "：$it" } ?: "")
        }
    }
}

/**
 * 三步上传。一次实例复用同一份令牌（两分钟内）与同一个上传域名（进程内）。
 * 所有网络都在 [HttpSender] 里；函数本身是阻塞的，suspend 包装放在 IO 线程。
 */
class QiniuUploader(
    private val http: HttpSender,
    private val tokenUrl: String = QiniuProtocol.TOKEN_URL,
    private val picSaveUrl: String = QiniuProtocol.PIC_SAVE_URL,
    private val videoSaveUrl: String = QiniuProtocol.VIDEO_SAVE_URL,
    private val ucQueryUrl: String = QiniuProtocol.UC_QUERY_URL,
    private val fallbackHost: String = QiniuProtocol.FALLBACK_UP_HOST,
    private val https: Boolean = true,
    private val putThreshold: Int = QiniuProtocol.PUT_THRESHOLD,
    private val blockSize: Int = QiniuProtocol.BLOCK_SIZE,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val random: Random = Random(),
) {
    sealed class Result {
        data class Pic(val aid: String, val url: String?, val width: Int, val height: Int) : Result()
        data class Video(val videoAid: String, val picAid: String) : Result()
        data class Fail(val msg: String) : Result()
    }

    @Volatile
    private var cachedToken: Pair<QiniuProtocol.UploadToken, Long>? = null
    @Volatile
    private var cachedHost: String? = null

    suspend fun uploadPicture(
        appToken: String, bytes: ByteArray, mime: String, ext: String,
        width: Int, height: Int, onProgress: (Int) -> Unit = {},
    ): Result = withContext(Dispatchers.IO) {
        uploadPictureBlocking(appToken, bytes, mime, ext, width, height, onProgress)
    }

    suspend fun uploadVideo(
        appToken: String, video: ByteArray, thumb: ByteArray, thumbWidth: Int, thumbHeight: Int,
        onProgress: (Int) -> Unit = {},
    ): Result = withContext(Dispatchers.IO) {
        uploadVideoBlocking(appToken, video, thumb, thumbWidth, thumbHeight, onProgress)
    }

    /**
     * 传一张图并换附件编号。[width] / [height] 是本地解码得到的宽高，七牛回调里没带尺寸时用它们。
     * [ext] 带点（`.jpg` / `.png` / `.gif`）。
     */
    fun uploadPictureBlocking(
        appToken: String, bytes: ByteArray, mime: String, ext: String,
        width: Int, height: Int, onProgress: (Int) -> Unit = {},
    ): Result {
        return try {
            val token = uploadToken(appToken)
            val at = now()
            val key = QiniuProtocol.key("pic/", at, random.nextInt(1000), random.nextInt(1000), ext)
            val meta = put(token, key, mime, fileName(key), UploadBody.of(bytes), onProgress)
            val saved = apiForm(appToken, picSaveUrl, mapOf(
                "key" to key,
                "width" to (meta.width ?: width).toString(),
                "height" to (meta.height ?: height).toString(),
                "size" to (meta.size ?: bytes.size).toString(),
                "time_stamp" to (at / 1000).toString(),
            ))
            val body = QiniuProtocol.parsePicSaved(saved.text)
                ?: throw QiniuException(saveFailMessage(saved))
            Result.Pic(body.aid, body.url, meta.width ?: width, meta.height ?: height)
        } catch (e: QiniuException) {
            Result.Fail(e.message ?: "上传失败")
        } catch (e: IOException) {
            Result.Fail("上传失败：网络中断，请重试")
        }
    }

    /** 传一段视频：先传视频本身，再传封面图，最后用两个 key 换 video_aid / pic_aid。[video] 是流式的（整段不进内存） */
    fun uploadVideoBlocking(
        appToken: String, video: UploadBody, thumb: ByteArray, thumbWidth: Int, thumbHeight: Int,
        onProgress: (Int) -> Unit = {},
    ): Result {
        return try {
            val token = uploadToken(appToken)
            val at = now()
            val videoKey = QiniuProtocol.key("video/", at, random.nextInt(1000), random.nextInt(1000), ".mp4")
            put(token, videoKey, "video/mp4", fileName(videoKey), video, onProgress)
            val thumbKey = QiniuProtocol.key("pic/", at + 1, random.nextInt(1000), random.nextInt(1000), ".jpg")
            val thumbMeta = put(token, thumbKey, "image/jpeg", fileName(thumbKey), UploadBody.of(thumb), {})
            val saved = apiForm(appToken, videoSaveUrl, mapOf(
                "video_key" to videoKey,
                "pic_key" to thumbKey,
                "pic_width" to (thumbMeta.width ?: thumbWidth).toString(),
                "pic_height" to (thumbMeta.height ?: thumbHeight).toString(),
                "pic_size" to (thumbMeta.size ?: thumb.size).toString(),
            ))
            val body = QiniuProtocol.parseVideoSaved(saved.text)
                ?: throw QiniuException(saveFailMessage(saved))
            Result.Video(body.videoAid, body.picAid)
        } catch (e: QiniuException) {
            Result.Fail(e.message ?: "上传失败")
        } catch (e: IOException) {
            Result.Fail("上传失败：网络中断，请重试")
        }
    }

    /** 视频已经在内存里的时候用这个（封面之类的小文件）；大文件请走 [UploadBody] 的流式入口 */
    fun uploadVideoBlocking(
        appToken: String, video: ByteArray, thumb: ByteArray, thumbWidth: Int, thumbHeight: Int,
        onProgress: (Int) -> Unit = {},
    ): Result = uploadVideoBlocking(appToken, UploadBody.of(video), thumb, thumbWidth, thumbHeight, onProgress)

    /** 「换编号」那一步失败时给用户看的原因：登录过期、服务器给的拒绝理由、应答不是认识的形态 */
    private fun saveFailMessage(reply: HttpReply): String {
        val obj = runCatching { JSONObject(reply.text ?: "") }.getOrNull()
        val serverMsg = obj?.optString("msg")?.takeIf { it.isNotBlank() && it != "null" }
        if (!reply.ok) {
            return when {
                reply.code == 401 -> "登录已过期，请重新登录后再试"
                serverMsg != null -> "服务器拒绝了这次上传：$serverMsg"
                else -> "服务器没接受这次上传（HTTP ${reply.code}）"
            }
        }
        return when {
            obj?.optInt("code") == 1001 -> "登录已过期，请重新登录后再试"
            serverMsg != null -> "服务器拒绝了这次上传：$serverMsg"
            else -> "服务器没有返回附件编号（应答无法识别）"
        }
    }

    private fun uploadToken(appToken: String): QiniuProtocol.UploadToken {
        cachedToken?.let { (t, at) -> if (now() - at < TOKEN_REUSE_MS && QiniuProtocol.tokenUsable(t, now())) return t }
        if (appToken.isBlank()) throw QiniuException("请先登录")
        val reply = try {
            http.send(HttpCall("GET", tokenUrl, headers = mapOf("User-Agent" to appUa(appToken)), readTimeoutMs = 20_000))
        } catch (e: QiniuException) {
            throw e
        } catch (e: IOException) {
            throw QiniuException("取上传凭证失败：网络中断，请重试")
        }
        if (!reply.ok) {
            if (reply.code == 401) throw QiniuException("登录已过期，请重新登录后再试")
            throw QiniuException("取上传凭证失败（HTTP ${reply.code}）")
        }
        val parsed = QiniuProtocol.parseTokenResponse(reply.text)
        if (parsed == null) {
            val rejected = runCatching { JSONObject(reply.text ?: "") }.getOrNull()?.optString("msg")
                ?.takeIf { it.isNotBlank() && it != "null" }
            throw QiniuException(rejected?.let { "取上传凭证失败：$it" } ?: "取上传凭证失败：应答无法识别")
        }
        cachedToken = parsed to now()
        return parsed
    }

    private fun uploadHost(token: QiniuProtocol.UploadToken): String {
        cachedHost?.let { return it }
        val host = try {
            val url = ucQueryUrl + "?ak=" + URLEncoder.encode(token.accessKey, "UTF-8") +
                "&bucket=" + URLEncoder.encode(token.bucket, "UTF-8")
            val reply = http.send(HttpCall("GET", url, readTimeoutMs = 8_000))
            if (reply.ok) QiniuProtocol.upHost(reply.text, https) else null
        } catch (e: IOException) {
            null
        } ?: fallbackHost
        cachedHost = host
        return host
    }

    /** 把文件放到七牛上：不超过 [putThreshold] 表单上传，否则分片；返回回调里的图片信息 */
    private fun put(
        token: QiniuProtocol.UploadToken, key: String, mime: String, fileName: String,
        body: UploadBody, onProgress: (Int) -> Unit,
    ): QiniuProtocol.UploadMeta {
        if (body.length <= 0L) throw QiniuException("文件是空的")
        val host = uploadHost(token)
        val reply = try {
            if (body.length <= putThreshold) {
                formPut(host, key, token.raw, fileName, mime, body.readAll(), onProgress)
            } else {
                resumablePut(host, key, token.raw, fileName, mime, body, onProgress)
            }
        } catch (e: QiniuException) {
            throw e                                 // 自己抛的原因（如块校验不符）原样往上，不改写成网络中断
        } catch (e: IOException) {
            throw QiniuException("上传失败：网络中断，请重试")
        }
        if (!reply.ok) throw QiniuException(QiniuProtocol.uploadFailReason(reply.code, reply.text))
        return QiniuProtocol.parseUploadMeta(reply.text)
    }

    private fun formPut(
        host: String, key: String, token: String, fileName: String, mime: String,
        bytes: ByteArray, onProgress: (Int) -> Unit,
    ): HttpReply {
        val body = QiniuProtocol.formBody(QiniuProtocol.FORM_BOUNDARY, key, token, fileName, mime, bytes)
        return http.send(
            HttpCall(
                "POST", "$host/",
                headers = QiniuProtocol.formHeaders(QiniuProtocol.FORM_BOUNDARY, token),
                body = body, onProgress = onProgress,
            ),
        )
    }

    /**
     * 分片上传 v1：每块一次 mkblk（应答里的 crc32 要与发出的块一致），最后 mkfile 把各块的 ctx 用逗号连起来。
     * 一块一块从流里读，内存里只有当前这一块（缓冲区复用，只有不满的最后一块拷一次）。
     */
    private fun resumablePut(
        host: String, key: String, token: String, fileName: String, mime: String,
        body: UploadBody, onProgress: (Int) -> Unit,
    ): HttpReply {
        val headers = QiniuProtocol.blockHeaders(token)
        val ctxs = ArrayList<String>()
        var sent = 0L
        body.open().use { input ->
            val buffer = ByteArray(blockSize)
            while (true) {
                val n = readFully(input, buffer)
                if (n <= 0) break
                val block = if (n == buffer.size) buffer else buffer.copyOf(n)
                val reply = http.send(HttpCall("POST", QiniuProtocol.mkblkUrl(host, blockSize), headers = headers, body = block))
                if (!reply.ok) return reply
                val ctx = QiniuProtocol.parseCtx(reply.text, block)
                    ?: throw QiniuException("上传中断：七牛返回的块校验不符，请重试")
                ctxs += ctx
                sent += n
                onProgress((sent * 100 / body.length).toInt().coerceIn(0, 99))
            }
        }
        val url = QiniuProtocol.mkfileUrl(host, body.length, mime, key, fileName)
        return http.send(HttpCall("POST", url, headers = headers, body = ctxs.joinToString(",").toByteArray(Charsets.UTF_8)))
    }

    /** 尽量把 buf 读满；返回读到的字节数（到文件尾了可能不满，0 = 已经读完了） */
    private fun readFully(input: java.io.InputStream, buf: ByteArray): Int {
        var got = 0
        while (got < buf.size) {
            val n = input.read(buf, got, buf.size - got)
            if (n < 0) break
            got += n
        }
        return got
    }

    private fun apiForm(appToken: String, url: String, form: Map<String, String>): HttpReply {
        val body = form.entries.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
        }.toByteArray(Charsets.UTF_8)
        return http.send(
            HttpCall(
                "POST", url,
                headers = mapOf(
                    "User-Agent" to appUa(appToken),
                    "Content-Type" to "application/x-www-form-urlencoded",
                ),
                body = body,
            ),
        )
    }

    private fun fileName(key: String): String = key.substringAfterLast('/')

    /** 与读面、写面同一个 UA（MAGAPPX 第 8 段是登录令牌） */
    private fun appUa(token: String): String =
        "Mozilla/5.0 (Linux; Android 16; Pixel 8) MAGAPPX|6.4.0-2.90-30042|Android 16 google Pixel 8|shuidan|" +
            "koPx4DY3tw7hrg5nKpSmc3|88af41c4c24832860d97d44e436f8842|174e1e66702c31aa7e949f5ab30db60e|$token"

    companion object {
        /** 令牌复用窗口：官方是 2 分钟内不重取（令牌本身有 1 小时） */
        const val TOKEN_REUSE_MS = 2 * 60_000L

        /** 现成的实例（真实网络） */
        fun real(): QiniuUploader = QiniuUploader(UrlConnectionHttpSender())
    }
}
