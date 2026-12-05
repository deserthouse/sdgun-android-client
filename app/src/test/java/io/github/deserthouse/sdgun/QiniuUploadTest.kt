package io.github.deserthouse.sdgun

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.deserthouse.sdgun.feature.thread.HttpCall
import io.github.deserthouse.sdgun.feature.thread.HttpSender
import io.github.deserthouse.sdgun.feature.thread.QiniuProtocol
import io.github.deserthouse.sdgun.feature.thread.QiniuUploader
import io.github.deserthouse.sdgun.feature.thread.UrlConnectionHttpSender
import io.github.deserthouse.sdgun.feature.thread.UploadBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.Base64
import java.util.Random
import java.util.zip.CRC32

/**
 * A-12：七牛上传链。协议的纯函数直接测；整条链用本机起的假站点回放——真实的 HttpURLConnection 打到 127.0.0.1，
 * 逐项断言请求的顺序、地址、头和体（照官方 APK 里的七牛 SDK 复刻的那一套）。
 * 真实的上传不用真实账号测（写面只做不测）。
 */
class QiniuUploadTest {

    // ---------------- 纯函数 ----------------

    private val ak = "A".repeat(40)
    private val sign = "s".repeat(28)

    /** 实测形态：三段 AK:签名:策略；策略有 callbackBody / callbackUrl / deadline / mimeLimit / scope */
    private fun policyBody(scope: String = "shuidan", deadline: Long = 4_102_444_800L) = JSONObject()
        .put("callbackUrl", "http://mag1.sdgun.net/core/attachment/attachment/qiNiuCallback")
        .put("callbackBody", "{\"key\": \"$(key)\"}")
        .put("mimeLimit", "!application/json;application/octet-stream")
        .put("scope", scope)
        .put("deadline", deadline)
        .toString()

    private fun b64url(s: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))

    private val token = "$ak:$sign:${b64url(policyBody())}"

    @Test
    fun `上传令牌：三段，第一段是 AK，第三段解出来是策略，scope 冒号前是空间名`() {
        val t = QiniuProtocol.parseTokenResponse("""{"success":true,"code":100,"msg":null,"data":"$token"}""")!!
        assertEquals(ak, t.accessKey)
        assertEquals("shuidan", t.bucket)
        assertEquals(4_102_444_800L, t.deadline)
        assertEquals(token, t.raw)
        assertEquals("shuidan", QiniuProtocol.decodePolicy(token)!!.getString("scope"))
        // 只限定某一个 key 的 scope：空间名取冒号前
        assertEquals("shuidan", QiniuProtocol.parseToken("$ak:$sign:${b64url(policyBody(scope = "shuidan:pic/1.jpg"))}")!!.bucket)
    }

    @Test
    fun `上传令牌：拒绝、没有 data、不是三段、策略缺 deadline 或 scope、不是 JSON，都解不出来`() {
        assertNull(QiniuProtocol.parseTokenResponse("""{"success":false,"code":1001,"msg":"请先登录"}"""))
        assertNull(QiniuProtocol.parseTokenResponse("""{"success":true}"""))
        assertNull(QiniuProtocol.parseTokenResponse("""{"success":"true","data":"$token"}"""))     // success 不是布尔
        assertNull(QiniuProtocol.parseTokenResponse("<html>网关页</html>"))
        assertNull(QiniuProtocol.parseTokenResponse(null))
        assertNull(QiniuProtocol.parseToken("$ak:$sign"))
        assertNull(QiniuProtocol.parseToken("$ak:$sign:not-base64!!"))
        assertNull(QiniuProtocol.parseToken("$ak:$sign:${b64url("""{"scope":"shuidan"}""")}"))          // 没有 deadline
        assertNull(QiniuProtocol.parseToken("$ak:$sign:${b64url("""{"deadline":100}""")}"))           // 没有 scope
        assertNull(QiniuProtocol.parseToken(":$sign:${b64url(policyBody())}"))                          // 没有 AK
        assertTrue(QiniuProtocol.tokenUsable(QiniuProtocol.parseToken(token)!!, 4_102_444_700_000L))
        // 过期前 60 秒之内不再用
        assertFalse(QiniuProtocol.tokenUsable(QiniuProtocol.parseToken(token)!!, 4_102_444_760_000L))
    }

    @Test
    fun `区域查询的应答 → 上传域名；新格式、两种旧格式都认，不带协议的按需补`() {
        // 2026-12-05 只读探针实测的形状
        val real = """{"hosts":[{"region":"z0","up":{"domains":["upload.qiniup.com","up.qiniup.com"],"old":["upload.qbox.me","up.qbox.me"]},
            "uc":{"domains":["uc.qbox.me"]},"io":{"domains":["iovip.qbox.me"]}}],"ttl":86400}"""
        assertEquals("https://upload.qiniup.com", QiniuProtocol.upHost(real, https = true))
        assertEquals("http://upload.qiniup.com", QiniuProtocol.upHost(real, https = false))
        assertEquals("https://up.qbox.me", QiniuProtocol.upHost("""{"hosts":[{"up":{"old":["up.qbox.me"]}}]}""", true))
        assertEquals("https://upload.qbox.me", QiniuProtocol.upHost(
            """{"hosts":[{"up":{"https":{"main":["upload.qbox.me"],"backup":["up.qbox.me"]}}}]}""", true))
        // 域名不带协议：一律按 https 用（实测这个空间支持 https）
        assertEquals("https://upload.qiniup.com", QiniuProtocol.upHost("""{"hosts":[{"up":{"http":"upload.qiniup.com/"}}]}""", https = true))
        assertEquals("https://upload.qiniup.com", QiniuProtocol.withScheme("https://upload.qiniup.com/", true))
        assertEquals("http://127.0.0.1:8080", QiniuProtocol.withScheme("127.0.0.1:8080", false))
        assertNull(QiniuProtocol.upHost("""{"hosts":[]}""", true))
        assertNull(QiniuProtocol.upHost("""{"hosts":[{"up":{}}]}""", true))
        assertNull(QiniuProtocol.upHost("<html>", true))
        assertNull(QiniuProtocol.upHost(null, true))
    }

    @Test
    fun `对象名：前缀 + yyyyMMdd + 毫秒 + 两个 0-999 的随机数 + 扩展名；URL-safe Base64 无填充`() {
        val shanghai = java.time.ZoneId.of("Asia/Shanghai")
        // 1760000000000 毫秒 = 2025-10-09 17:46:40（北京时间）
        assertEquals("20251009", QiniuProtocol.dayPath(1_760_000_000_000L, shanghai))
        assertEquals("pic/20251009/17600000000007_42.jpg", QiniuProtocol.key("pic/", 1_760_000_000_000L, 7, 42, ".jpg", shanghai))
        assertEquals("video/20251009/1760000000000999_0.mp4", QiniuProtocol.key("video/", 1_760_000_000_000L, 999, 0, ".mp4", shanghai))
        assertEquals("pic/20251009/1760000000000999_0.jpg", QiniuProtocol.key("pic/", 1_760_000_000_000L, 5000, -3, ".jpg", shanghai))
        // 标准 Base64 里的 + 和 / 换成 - 和 _，且没有填充（三个字面值都是用 Python 的 base64 算出来核过的）
        assertEquals("6ZKA5q--", QiniuProtocol.urlSafeBase64("钀毾"))      // 标准写法 6ZKA5q++
        assertEquals("Pz8_", QiniuProtocol.urlSafeBase64("???"))           // 标准写法 Pz8/
        assertEquals("YStiL2M", QiniuProtocol.urlSafeBase64("a+b/c"))       // 标准写法 YStiL2M=
        // 与「标准编码再替换符号、去掉填充」的独立算法逐字一致
        for (sample in listOf("image/jpeg", "pic/20251009/x_1.jpg", "视频 封面.jpg", "a?b&c=d")) {
            val std = Base64.getEncoder().encodeToString(sample.toByteArray(Charsets.UTF_8))
            assertEquals(std.replace('+', '-').replace('/', '_').trimEnd('='), QiniuProtocol.urlSafeBase64(sample))
        }
        assertEquals("a\\\\b\\\"c", QiniuProtocol.formEscape("a\\b\"c"))
    }

    @Test
    fun `分片：地址、分块、应答里的 ctx 要与发出的块的 crc32 对得上`() {
        assertEquals("https://h/mkblk/4194304", QiniuProtocol.mkblkUrl("https://h", 4_194_304))
        assertEquals("https://h/bput/CTX/4194304", QiniuProtocol.bputUrl("https://h", "CTX", 4_194_304L))
        assertEquals(
            "https://h/mkfile/1234/mimeType/${b64url("video/mp4")}/key/${b64url("video/x.mp4")}/fname/${b64url("x.mp4")}",
            QiniuProtocol.mkfileUrl("https://h", 1234, "video/mp4", "video/x.mp4", "x.mp4"),
        )
        val bytes = ByteArray(1000) { it.toByte() }
        val chunk = bytes.copyOfRange(0, 400)
        val crc = CRC32().apply { update(chunk) }.value
        assertEquals("c1", QiniuProtocol.parseCtx("""{"ctx":"c1","crc32":$crc,"offset":400}""", chunk))
        assertNull(QiniuProtocol.parseCtx("""{"ctx":"c1","crc32":${crc + 1}}""", chunk))      // 校验不符
        assertNull(QiniuProtocol.parseCtx("""{"crc32":$crc}""", chunk))                         // 没有 ctx
        assertNull(QiniuProtocol.parseCtx("""{"ctx":"","crc32":$crc}""", chunk))
        assertNull(QiniuProtocol.parseCtx("<html>", chunk))
    }

    @Test
    fun `应答解析：上传回调里的尺寸、换编号的 aid 和地址、视频的两个编号、七牛的失败原因`() {
        assertEquals(QiniuProtocol.UploadMeta(300, 200, 12345L), QiniuProtocol.parseUploadMeta("""{"data":{"w":300,"h":200,"size":12345}}"""))
        assertEquals(QiniuProtocol.UploadMeta(300, 200, 12345L), QiniuProtocol.parseUploadMeta("""{"key":"k","w":300,"h":200,"size":12345}"""))
        assertEquals(QiniuProtocol.UploadMeta(null, null, null), QiniuProtocol.parseUploadMeta("""{"data":{}}"""))
        assertEquals(QiniuProtocol.UploadMeta(null, null, null), QiniuProtocol.parseUploadMeta("not json"))
        assertEquals(QiniuProtocol.UploadMeta(null, null, null), QiniuProtocol.parseUploadMeta(null))
        assertEquals(QiniuProtocol.UploadMeta(null, 200, null), QiniuProtocol.parseUploadMeta("""{"data":{"w":0,"h":200}}"""))

        assertEquals(QiniuProtocol.PicSaved("9988", "https://picapp.sdgun.net/pic/x.jpg"), QiniuProtocol.parsePicSaved(
            """{"success":true,"data":{"aid":"9988","url":"https://picapp.sdgun.net/pic/x.jpg"}}"""))
        assertEquals(QiniuProtocol.PicSaved("9988", null), QiniuProtocol.parsePicSaved("""{"success":true,"data":"9988"}"""))
        assertEquals(QiniuProtocol.PicSaved("9988", null), QiniuProtocol.parsePicSaved("""{"success":true,"aid":9988}"""))
        assertNull(QiniuProtocol.parsePicSaved("""{"success":false,"code":1001,"msg":"请先登录"}"""))
        assertNull(QiniuProtocol.parsePicSaved("""{"success":true,"data":{"url":"https://x/y.jpg"}}"""))
        assertNull(QiniuProtocol.parsePicSaved("""{"success":true,"data":{"aid":"null"}}"""))

        assertEquals(QiniuProtocol.VideoSaved("v1", "p1"), QiniuProtocol.parseVideoSaved(
            """{"success":true,"video_aid":"v1","pic_aid":"p1","video_url":"https://x/v.mp4"}"""))
        assertEquals(QiniuProtocol.VideoSaved("v1", "p1"), QiniuProtocol.parseVideoSaved("""{"data":{"video_aid":"v1","pic_aid":"p1"}}"""))
        assertNull(QiniuProtocol.parseVideoSaved("""{"video_aid":"v1"}"""))
        assertNull(QiniuProtocol.parseVideoSaved("""{"success":false,"video_aid":"v1","pic_aid":"p1"}"""))

        assertEquals("上传凭证无效或已过期，请重试", QiniuProtocol.uploadFailReason(401, null))
        assertEquals("七牛拒绝了这次上传（文件类型或大小不允许）：mime type is rejected", QiniuProtocol.uploadFailReason(403, """{"error":"mime type is rejected"}"""))
        assertEquals("文件太大了", QiniuProtocol.uploadFailReason(413, null))
        assertEquals("连不上上传服务器", QiniuProtocol.uploadFailReason(0, null))
        assertEquals("上传失败（HTTP 502）", QiniuProtocol.uploadFailReason(502, "<html>bad gateway</html>"))
    }

    // ---------------- 整条链：本机假站点回放 ----------------

    /** 收到的请求（顺序、方法、路径、头、体） */
    private class Seen(val method: String, val path: String, val query: String, val headers: Map<String, String>, val body: ByteArray)

    /** 本机的假站点：令牌 / 区域 / 表单上传 / 分片 / 换编号，各自记下收到的请求并按脚本应答 */
    private class FakeSite(val token: String) {
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port: Int get() = server.address.port
        val seen = ArrayList<Seen>()
        val uploadedChunks = ArrayList<ByteArray>()

        /** 脚本化的失败：路径的正则 → (状态码, 应答体)。用过一次就删 */
        val failures = HashMap<Regex, Pair<Int, String>>()

        /** 上传回调里要不要带尺寸；null = 带真实值 */
        var callbackMeta: JSONObject? = JSONObject().put("w", 300).put("h", 200).put("size", 9876)

        init {
            server.createContext("/") { ex -> handle(ex) }
        }

        fun start() = server.start()
        fun stop() = server.stop(0)

        fun calls(): List<String> = seen.map { "${it.method} ${it.path.substringBefore('?')}" }

        private fun reply(ex: HttpExchange, code: Int, body: String) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        private fun handle(ex: HttpExchange) {
            val body = ex.requestBody.use { it.readBytes() }
            val headers = ex.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString(",") }
            val path = ex.requestURI.rawPath
            seen += Seen(ex.requestMethod, path, ex.requestURI.rawQuery ?: "", headers, body)
            try {
                for ((pattern, fail) in failures.toList()) {
                    if (pattern.containsMatchIn(path)) {
                        failures.remove(pattern)
                        return reply(ex, fail.first, fail.second)
                    }
                }
                when {
                    path.endsWith("/getQiNiuToken") -> {
                        check(ex.requestMethod == "GET" && body.isEmpty()) { "取令牌应当是 GET 且没有体" }
                        reply(ex, 200, """{"success":true,"code":100,"msg":null,"data":"$token"}""")
                    }
                    path == "/v4/query" -> {
                        val q = ex.requestURI.rawQuery ?: ""
                        check(q.startsWith("ak=") && q.contains("&bucket=shuidan")) { "区域查询要带 ak 与 bucket：$q" }
                        reply(ex, 200, """{"hosts":[{"region":"z0","up":{"domains":["127.0.0.1:$port"]}}],"ttl":86400}""")
                    }
                    path == "/" -> {
                        // 表单上传：把文件部分原样记下来，回调应答带尺寸
                        val part = Multipart.parse(body)
                        uploadedChunks += part.file
                        reply(ex, 200, JSONObject().put("data", callbackMeta ?: JSONObject()).toString())
                    }
                    path.startsWith("/mkblk/") -> {
                        uploadedChunks += body
                        val crc = CRC32().apply { update(body) }.value
                        reply(ex, 200, """{"ctx":"ctx${uploadedChunks.size}","crc32":$crc,"offset":0}""")
                    }
                    path.startsWith("/mkfile/") -> reply(ex, 200, """{"data":{"w":0,"h":0,"size":0}}""")
                    path.endsWith("/uploadQiNiuPicNew") || path.endsWith("/uploadQiNiuVideoNew") ->
                        reply(ex, 200, """{"success":true,"data":{"aid":"9988","url":"https://picapp.sdgun.net/pic/a.jpg",
                            "video_aid":"v1","pic_aid":"p1"}}""")
                    else -> reply(ex, 404, """{"error":"no such path"}""")
                }
            } catch (e: Exception) {
                reply(ex, 500, """{"error":"${e.message}"}""")
            }
        }
    }

    /** 测试里解析 multipart 体：字段名 → 值；文件部分的头与字节 */
    private class Multipart(val fields: Map<String, String>, val fileHeaders: String, val file: ByteArray) {
        companion object {
            fun parse(body: ByteArray): Multipart {
                val boundary = "werghnvt54wef654rjuhgb56trtg34tweuyrgf"
                val crlf = "\r\n"
                // 一个字节当一个字符读：字符位置就是字节位置，文件字节是什么都无所谓
                val text = String(body, Charsets.ISO_8859_1)
                val fields = HashMap<String, String>()
                for (m in Regex(
                    "--$boundary$crlf" + "Content-Disposition: form-data; name=\"([^\"]+)\"$crlf$crlf(.*?)$crlf",
                    RegexOption.DOT_MATCHES_ALL,
                ).findAll(text)) {
                    fields[m.groupValues[1]] = m.groupValues[2]
                }
                val fileHead = text.indexOf("--$boundary$crlf" + "Content-Disposition: form-data; name=\"file\"")
                val headerEnd = text.indexOf("$crlf$crlf", fileHead) + 4
                val fileHeaders = text.substring(fileHead + boundary.length + 4, headerEnd - 4)
                val end = body.size - "$crlf--$boundary--$crlf".length
                return Multipart(fields, fileHeaders, body.copyOfRange(headerEnd, end))
            }
        }
    }

    private val nowMs = 1_760_000_000_000L
    private lateinit var site: FakeSite

    @Before
    fun startSite() {
        site = FakeSite(token)
        site.start()
    }

    @After
    fun stopSite() = site.stop()

    private fun uploader(
        putThreshold: Int = QiniuProtocol.PUT_THRESHOLD,
        blockSize: Int = QiniuProtocol.BLOCK_SIZE,
    ) = QiniuUploader(
        http = UrlConnectionHttpSender(),
        tokenUrl = "http://127.0.0.1:${site.port}/core/attachment/attachment/getQiNiuToken",
        picSaveUrl = "http://127.0.0.1:${site.port}/core/attachment/attachment/uploadQiNiuPicNew",
        videoSaveUrl = "http://127.0.0.1:${site.port}/core/attachment/Attachment/uploadQiNiuVideoNew",
        ucQueryUrl = "http://127.0.0.1:${site.port}/v4/query",
        https = false,
        putThreshold = putThreshold,
        blockSize = blockSize,
        now = { nowMs },
        random = Random(7),
    )

    private val appToken = "app-session-token-000000000000"
    private val image = ByteArray(9) { (it * 11).toByte() }

    private fun formOf(seen: Seen): Map<String, String> = String(seen.body, Charsets.UTF_8).split("&")
        .associate { val (k, v) = it.split("=", limit = 2); URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8") }

    @Test
    fun `整条链：取令牌 → 查区域 → 表单上传 → 换编号；请求的顺序、地址、头、体逐项断言`() {
        val progress = ArrayList<Int>()
        val r = uploader().uploadPictureBlocking(appToken, image, "image/jpeg", ".jpg", 30, 20, { progress += it })

        assertEquals(QiniuUploader.Result.Pic("9988", "https://picapp.sdgun.net/pic/a.jpg", 300, 200), r)
        assertEquals(
            listOf(
                "GET /core/attachment/attachment/getQiNiuToken",
                "GET /v4/query",
                "POST /",
                "POST /core/attachment/attachment/uploadQiNiuPicNew",
            ),
            site.calls(),
        )

        // ① 取令牌：登录令牌在 UA 的最后一段，不带体
        val tokenCall = site.seen[0]
        assertTrue(tokenCall.headers["user-agent"]!!.endsWith("|$appToken"))

        // ② 区域查询带 AK 与空间名
        assertEquals("ak=$ak&bucket=shuidan", site.seen[1].query)

        // ③ 表单上传：与七牛 SDK 的表单体一字不差
        val rnd = Random(7)
        val key = QiniuProtocol.key("pic/", nowMs, rnd.nextInt(1000), rnd.nextInt(1000), ".jpg")
        val upload = site.seen[2]
        assertEquals("multipart/form-data; boundary=werghnvt54wef654rjuhgb56trtg34tweuyrgf", upload.headers["content-type"])
        assertEquals("UpToken $token", upload.headers["authorization"])
        val part = Multipart.parse(upload.body)
        assertEquals(mapOf("key" to key, "token" to token), part.fields)
        assertEquals(
            "Content-Disposition: form-data; name=\"file\"; filename=\"${key.substringAfterLast('/')}\"\n" +
                "Content-Type:image/jpeg",
            part.fileHeaders,
        )
        assertTrue(part.file.contentEquals(image))
        assertEquals(progress.lastOrNull(), 100)

        // ④ 换编号：key 是七牛上那个，尺寸用回调里的（本地解码的是 30×20），时间戳是秒
        val save = site.seen[3]
        assertEquals(
            mapOf("key" to key, "width" to "300", "height" to "200", "size" to "9876", "time_stamp" to "1760000000"),
            formOf(save),
        )
        assertTrue(save.headers["user-agent"]!!.endsWith("|$appToken"))
        assertEquals("application/x-www-form-urlencoded", save.headers["content-type"])
    }

    @Test
    fun `回调里没有尺寸就用本地解码的宽高和文件大小；两张图在两分钟内共用一份令牌和一个上传域名`() {
        site.callbackMeta = null
        val u = uploader()
        val first = u.uploadPictureBlocking(appToken, image, "image/png", ".png", 64, 48)
        val second = u.uploadPictureBlocking(appToken, image, "image/png", ".png", 64, 48)
        assertEquals(QiniuUploader.Result.Pic("9988", "https://picapp.sdgun.net/pic/a.jpg", 64, 48), first)
        assertEquals(first, second)
        // 令牌只取了一次、区域只查了一次；两次上传、两次换编号
        assertEquals(
            listOf("GET /core/attachment/attachment/getQiNiuToken", "GET /v4/query", "POST /", "POST /core/attachment/attachment/uploadQiNiuPicNew",
                "POST /", "POST /core/attachment/attachment/uploadQiNiuPicNew"),
            site.calls(),
        )
        val save = formOf(site.seen[3])
        assertEquals(mapOf("width" to "64", "height" to "48", "size" to "9"), save.filterKeys { it != "key" && it != "time_stamp" })
        // 两张图在七牛上的对象名不同
        assertTrue(formOf(site.seen[3])["key"] != formOf(site.seen[5])["key"])
        // 动图原样上传（不做转码）：MIME 是 image/gif、对象名以 .gif 结尾
        site.seen.clear()
        u.uploadPictureBlocking(appToken, image, "image/gif", ".gif", 64, 48)
        assertTrue(formOf(site.seen[1])["key"]!!.endsWith(".gif"))
        assertTrue(String(site.seen[0].body, Charsets.ISO_8859_1).contains("Content-Type:image/gif"))
    }

    @Test
    fun `超过阈值走分片：每块一次 mkblk（应答的 crc32 要对得上），最后 mkfile 把各块的 ctx 用逗号连起来`() {
        val bytes = ByteArray(1000) { (it * 7).toByte() }
        val progress = ArrayList<Int>()
        val r = uploader(putThreshold = 999, blockSize = 400)
            .uploadPictureBlocking(appToken, bytes, "image/jpeg", ".jpg", 10, 10, { progress += it })
        assertTrue(r is QiniuUploader.Result.Pic)

        val calls = site.calls()
        assertEquals(
            listOf(
                "GET /core/attachment/attachment/getQiNiuToken",
                "GET /v4/query",
                "POST /mkblk/400", "POST /mkblk/400", "POST /mkblk/400",
                "POST /mkfile/1000/mimeType/${b64url("image/jpeg")}/key/${b64url(formOf(site.seen[6])["key"]!!)}/fname/${b64url(formOf(site.seen[6])["key"]!!.substringAfterLast('/'))}",
                "POST /core/attachment/attachment/uploadQiNiuPicNew",
            ),
            calls,
        )
        // 三块：400、400、200，拼起来就是原文件；每块都带令牌
        assertEquals(listOf(400, 400, 200), site.uploadedChunks.map { it.size })
        assertTrue(site.uploadedChunks.fold(ByteArrayOutputStream()) { acc, c -> acc.write(c); acc }.toByteArray().contentEquals(bytes))
        for (i in 2..4) {
            assertEquals("UpToken $token", site.seen[i].headers["authorization"])
            assertEquals("application/octet-stream", site.seen[i].headers["content-type"])
        }
        assertEquals("ctx1,ctx2,ctx3", String(site.seen[5].body, Charsets.UTF_8))
        // 进度：块传完最多报到 99（mkfile 完成前不报 100）
        assertEquals(listOf(40, 80, 99), progress)
        // 换编号时的尺寸：分片应答里没有尺寸，用本地的
        assertEquals("10", formOf(site.seen[6])["width"])
    }

    @Test
    fun `视频：先传视频，再传封面图，最后用两个 key 换 video_aid 和 pic_aid`() {
        val r = uploader().uploadVideoBlocking(appToken, ByteArray(500) { 1 }, ByteArray(60) { 2 }, 320, 180)
        assertEquals(QiniuUploader.Result.Video("v1", "p1"), r)
        val calls = site.calls()
        assertEquals("GET /core/attachment/attachment/getQiNiuToken", calls[0])
        assertEquals("GET /v4/query", calls[1])
        assertEquals(listOf("POST /", "POST /", "POST /core/attachment/Attachment/uploadQiNiuVideoNew"), calls.drop(2))
        val videoPart = Multipart.parse(site.seen[2].body)
        val thumbPart = Multipart.parse(site.seen[3].body)
        assertTrue(videoPart.fields["key"]!!.startsWith("video/20251009/") && videoPart.fields["key"]!!.endsWith(".mp4"))
        assertTrue(String(site.seen[2].body, Charsets.ISO_8859_1).contains("Content-Type:video/mp4"))
        assertTrue(thumbPart.fields["key"]!!.startsWith("pic/") && thumbPart.fields["key"]!!.endsWith(".jpg"))
        assertEquals(
            mapOf("video_key" to videoPart.fields["key"], "pic_key" to thumbPart.fields["key"],
                "pic_width" to "300", "pic_height" to "200", "pic_size" to "9876"),
            formOf(site.seen[4]),
        )
    }

    @Test
    fun `视频按流分片上传：流只打开一次、边读边传，各块拼起来就是原文件，mkfile 带的是总长`() {
        // 2026-12-05 复查：原来整段 readBytes 再切成一堆块，一段 200 MB 的视频峰值要占 400 MB 内存
        val data = ByteArray(5000) { (it * 13).toByte() }
        var opened = 0
        val body = io.github.deserthouse.sdgun.feature.thread.UploadBody(data.size.toLong()) {
            opened += 1
            object : java.io.InputStream() {
                var pos = 0
                override fun read(): Int = if (pos < data.size) data[pos++].toInt() and 0xFF else -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos >= data.size) return -1
                    val n = minOf(len, data.size - pos)
                    System.arraycopy(data, pos, b, off, n)
                    pos += n
                    return n
                }
            }
        }
        val progress = ArrayList<Int>()
        val r = uploader(putThreshold = 999, blockSize = 400)
            .uploadVideoBlocking(appToken, body, ByteArray(60) { 2 }, 320, 180, { progress += it })
        assertEquals(QiniuUploader.Result.Video("v1", "p1"), r)
        assertEquals(1, opened)
        val blocks = site.uploadedChunks.dropLast(1)        // 最后一个是封面图（表单上传）
        assertEquals(List(12) { 400 } + 200, blocks.map { it.size })
        assertTrue(blocks.fold(ByteArrayOutputStream()) { acc, c -> acc.write(c); acc }.toByteArray().contentEquals(data))
        assertTrue(site.seen.any { it.path.startsWith("/mkfile/5000/mimeType/") })
        assertEquals(listOf(8, 16, 24, 32, 40, 48, 56, 64, 72, 80, 88, 96, 99), progress)
    }

    @Test
    fun `每一步的失败都给出原因，不往下走`() {
        // 取令牌：网络层拒绝（登录过期）
        site.failures[Regex("/getQiNiuToken$")] = 401 to """{"error":"unauthorized"}"""
        assertEquals(QiniuUploader.Result.Fail("登录已过期，请重新登录后再试"), uploader().uploadPictureBlocking(appToken, image, "image/jpeg", ".jpg", 1, 1))
        // 取令牌：业务层拒绝，带上服务器给的理由
        site.seen.clear()
        site.failures[Regex("/getQiNiuToken$")] = 200 to """{"success":false,"code":1001,"msg":"请先登录"}"""
        val rejected = uploader().uploadPictureBlocking(appToken, image, "image/jpeg", ".jpg", 1, 1) as QiniuUploader.Result.Fail
        assertTrue(rejected.msg, rejected.msg.contains("请先登录"))
        // 取令牌：应答不认识
        site.failures[Regex("/getQiNiuToken$")] = 200 to "<html>网关页</html>"
        assertEquals(QiniuUploader.Result.Fail("取上传凭证失败：应答无法识别"), uploader().uploadPictureBlocking(appToken, image, "image/jpeg", ".jpg", 1, 1))
        // 没有登录令牌：一个请求都不发
        site.seen.clear()
        assertEquals(QiniuUploader.Result.Fail("请先登录"), uploader().uploadPictureBlocking("", image, "image/jpeg", ".jpg", 1, 1))
        assertEquals(emptyList<String>(), site.calls())

        // 七牛拒绝（类型不允许）：带上七牛给的原因
        site.seen.clear()
        site.failures[Regex("^/$")] = 403 to """{"error":"mime type is rejected by bucket mimeLimit"}"""
        val qiniu = uploader().uploadPictureBlocking(appToken, image, "image/jpeg", ".jpg", 1, 1) as QiniuUploader.Result.Fail
        assertTrue(qiniu.msg, qiniu.msg.startsWith("七牛拒绝了这次上传") && qiniu.msg.contains("mime type is rejected"))
        assertEquals(3, site.seen.size)                                   // 到上传这一步就停了，没有去换编号

        // 七牛说文件太大
        site.seen.clear()
        site.failures[Regex("^/mkblk/")] = 413 to """{"error":"too large"}"""
        assertEquals(QiniuUploader.Result.Fail("文件太大了"),
            uploader(putThreshold = 4, blockSize = 4).uploadPictureBlocking(appToken, ByteArray(9), "video/mp4", ".mp4", 1, 1))
        assertEquals(3, site.seen.size)

        // 分块的校验不符：当作中断，不继续
        site.seen.clear()
        site.failures[Regex("^/mkblk/")] = 200 to """{"ctx":"cx","crc32":1}"""
        val mismatch = uploader(putThreshold = 4, blockSize = 4)
            .uploadPictureBlocking(appToken, ByteArray(9), "video/mp4", ".mp4", 1, 1) as QiniuUploader.Result.Fail
        assertTrue(mismatch.msg, mismatch.msg.contains("校验不符"))
        assertEquals(3, site.seen.size)                                   // 没有 mkfile

        // 换编号：业务层拒绝、HTTP 非 2xx、应答不是认识的形态
        for ((fail, expect) in listOf(
            (200 to """{"success":false,"code":500,"msg":"附件不存在"}""") to "服务器拒绝了这次上传：附件不存在",
            (500 to """{"success":false}""") to "服务器没接受这次上传（HTTP 500）",
            (200 to """{"success":true,"data":{}}""") to "服务器没有返回附件编号（应答无法识别）",
        )) {
            site.seen.clear()
            site.failures[Regex("/uploadQiNiuPicNew$")] = fail
            assertEquals(QiniuUploader.Result.Fail(expect), uploader().uploadPictureBlocking(appToken, image, "image/jpeg", ".jpg", 1, 1))
            assertEquals(4, site.seen.size)                           // 走到了换编号这一步才失败
        }
    }

    @Test
    fun `区域查询失败或解不出来：退到 z0 的上传域名，上传照常走完`() {
        site.failures[Regex("/v4/query")] = 500 to """{"error":"boom"}"""
        val sender = RecordingSender(site)                  // 不真连外网：把发往备用域名的请求也交给本机假站点
        val u = QiniuUploader(
            sender,
            tokenUrl = "http://127.0.0.1:${site.port}/core/attachment/attachment/getQiNiuToken",
            picSaveUrl = "http://127.0.0.1:${site.port}/core/attachment/attachment/uploadQiNiuPicNew",
            ucQueryUrl = "http://127.0.0.1:${site.port}/v4/query",
            fallbackHost = "https://upload.qiniup.com",
            now = { nowMs },
        )
        assertEquals(QiniuUploader.Result.Pic("9988", "https://picapp.sdgun.net/pic/a.jpg", 300, 200),
            u.uploadPictureBlocking(appToken, image, "image/jpeg", ".jpg", 1, 1))
        assertEquals("https://upload.qiniup.com/", sender.redirected.single())
        assertEquals(4, site.seen.size)
    }

    /** 把所有请求原样转给本机假站点，只记下原始地址（用来断言「退到了备用域名」） */
    private class RecordingSender(private val site: FakeSite) : HttpSender {
        val redirected = ArrayList<String>()
        override fun send(call: HttpCall): io.github.deserthouse.sdgun.feature.thread.HttpReply {
            if (!call.url.startsWith("http://127.0.0.1")) {
                redirected += call.url
                val path = java.net.URI(call.url).rawPath.ifEmpty { "/" }
                return UrlConnectionHttpSender().send(call.copy(url = "http://127.0.0.1:${site.port}$path"))
            }
            return UrlConnectionHttpSender().send(call)
        }
    }
}
