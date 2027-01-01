package io.github.deserthouse.sdgun.core.network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * magapp 协议客户端核心（R-A1，2026-10-21 测绘定案见 docs/api_survey_2026-10-21.md）。
 *
 * 认证模型（jadx 源码级复现）：
 *  - token 携带 = MAGAPPX UA 串第 8 段（不进参数、不进独立头）；无 token=7 段。
 *  - sig1=md5(app_code+"magapp"+utdid+app_sign_secret)、sig2=md5(...+"nanjinglinyan")
 *    （服务端宽松不校验，仍按源码忠实构造）。
 *  - mag-ss-key = Base64(RSA_PKCS1v15("{app_code},{unix秒}"))，每请求现算。
 *  - 登录密码 = Base64(RSA_PKCS1v15(明文))。加密链已假凭据探针验证（服务端正常解密比对）。
 *  - code=1001 token 失效（调用方清会话）；1009 图形验证码（登录 UI 弹 security_code 输入）。
 *
 * 纯函数全部 JVM 可测；网络函数挂起、IO 线程执行。
 */
object SdApi {

    // jadx 硬编码常量（net.duohuo.magappx.API / MagRsaEncryptUtil / res strings）
    const val APP_CODE = "shuidan"
    const val APP_SIGN_SECRET = "nanjingxinxi"
    const val MAG_VERSION = "Android-6.4.0-2.90-30042"
    private const val SIG2_SALT = "nanjinglinyan"
    private val RSA_PUBKEY_B64 = ("MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQC7qPCn9w81CW7I9dbc+0YReFNEkiP/"
        + "x7nTs5lAw+hLXmLsxNZtE/2kFN2XK3jcFOw6TSq/EbGhC9CD51q6n1B4AyfId+aGgB52ejR"
        + "UrxvK+JOEWJrzXCbIOZg0QLfai+tFkmTi5jK91mQpX2di6xhiMk18gwnBmmNQQrSlEr1YgwIDAQAB")

    const val LOGIN_URL = "https://mag1.sdgun.net/mag/user/v1/user/login"

    /** F01 官方验证码图源（jadx API.User.piccode 同源）：时间戳防缓存，GET 无需会话 */
    const val CAPTCHA_BASE = "https://mag1.sdgun.net/captcha?time="
    fun captchaUrl(epoch: Long): String = "$CAPTCHA_BASE$epoch"
    private const val WEB_UA = ("Mozilla/5.0 (Linux; Android 16; Pixel 8) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36")

    // ---- 纯函数（JVM 测试覆盖） ----

    fun md5Hex(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun sig1(utdid: String) = md5Hex("$APP_CODE" + "magapp" + "$utdid" + APP_SIGN_SECRET)
    fun sig2(utdid: String) = md5Hex("$APP_CODE" + "magapp" + "$utdid" + SIG2_SALT)

    /** MAGAPPX UA 串：有 token 8 段 / 无 token 7 段（token 永远是最后一段） */
    fun magappxUa(utdid: String, token: String?): String {
        val segs = mutableListOf(
            "MAGAPPX", "6.4.0-2.90-30042", "Android 16 google Pixel 8",
            APP_CODE, utdid, sig1(utdid), sig2(utdid),
        )
        if (!token.isNullOrBlank()) segs.add(token)
        return segs.joinToString("|")
    }

    fun userAgent(utdid: String, token: String?): String = "$WEB_UA ${magappxUa(utdid, token)}"

    /**
     * 论坛这一族接口带身份时用的请求头（批 F，2027-01-01；独立复审 R1-02 / R2-13）：短的浏览器 UA 加 MAGAPPX 串。
     * 纯函数，[utdid] 由调用方给——生产上一律是本机的（[identityUa] 带令牌的那个重载）。
     * 此前这样的串有六处各自抄了一份抓包里的常量：第 5 段（设备号）和它后面的两段签名都是同一串，所有安装报给站方的
     * 都是同一台设备。站方现在不按设备去重；真按了，用这个客户端的人会一起挨限。
     */
    fun identityUa(utdid: String, token: String?): String =
        "Mozilla/5.0 (Linux; Android 16; Pixel 8) ${magappxUa(utdid, token)}"

    /** 带身份的请求头，设备号取本机的（[utdid]）。没有登录令牌时是 7 段 */
    fun identityUa(token: String?): String = identityUa(utdid(), token)

    /** 没登录时读接口用的普通浏览器 UA */
    const val PLAIN_WEB_UA = "Mozilla/5.0 (Linux; Android 16; Pixel 8)"

    /**
     * 读接口的请求头（批 F，独立复审 R1-03）：登录了就带身份，站方才按这个账号回答——登录限定的板块才给列表和帖子、
     * 帖子和楼层里才带「这个人赞过没有」（is_applaud）；没登录是普通的浏览器 UA。纯函数。
     */
    fun readUa(utdid: String, token: String?): String =
        if (token.isNullOrBlank()) PLAIN_WEB_UA else identityUa(utdid, token)

    /** 同上，设备号取本机的 */
    fun readUa(token: String?): String =
        if (token.isNullOrBlank()) PLAIN_WEB_UA else identityUa(token)

    /** 站方说登录信息过期：success:false 且 code 1001（「登录信息已过期请重新登录」，2027-01-01 带一个失效的令牌量的）。
     *  别的回答、不是 JSON 的正文都算不是。纯函数 */
    fun loginExpired(body: String): Boolean = try {
        val o = JSONObject(body)
        !o.optBoolean("success", true) && o.optInt("code") == 1001
    } catch (e: Exception) {
        false
    }

    /**
     * 按游客取到的正文里把 is_applaud 摘掉（纯函数）：游客的回答里主楼和每一行都写着 is_applaud=false（2027-01-01 量的）——
     * 那是「不是你」，不是「你没赞过」。不摘的话下游会当站方说了「没赞过」，把本机记下来的赞过的那几楼抹掉。
     * 不是 JSON 对象的正文原样返回
     */
    fun withoutApplaud(body: String): String = try {
        val o = JSONObject(body)
        o.optJSONObject("data")?.remove("is_applaud")
        o.optJSONArray("list")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.remove("is_applaud")
        }
        o.toString()
    } catch (e: Exception) {
        body
    }

    /**
     * 读接口的一次 GET（批 F）：登录了带身份（[readUa]），游客是普通的浏览器 UA。带着的令牌已经过期——站方回
     * code 1001——就按游客再取一次：原来读接口从不带令牌，过期了照样读得动，不能因为带了身份反而什么都读不了
     * （调试包的合成会话用的是假令牌，读接口也靠这一步）。按游客取到的正文经 [withoutApplaud]。站方回别的（拒绝、空页、
     * 形态不对）照原样交给调用方分型；游客那一次也没取到，就把 1001 那份正文交回去。网络不通返回 null
     */
    fun readBody(url: String, connectTimeoutMs: Int = 12_000, readTimeoutMs: Int = 15_000): String? {
        val token = io.github.deserthouse.sdgun.core.session.SessionManager.tokenOrNull()
        if (token.isNullOrBlank()) {
            return fetchBody(url, PLAIN_WEB_UA, connectTimeoutMs, readTimeoutMs)?.let(::withoutApplaud)
        }
        val withIdentity = fetchBody(url, identityUa(token), connectTimeoutMs, readTimeoutMs) ?: return null
        if (!loginExpired(withIdentity)) return withIdentity
        runCatching { android.util.Log.d("SdApi", "read: the site says the login expired (1001) - fetched again as a guest") }
        return fetchBody(url, PLAIN_WEB_UA, connectTimeoutMs, readTimeoutMs)?.let(::withoutApplaud) ?: withIdentity
    }

    private fun fetchBody(url: String, ua: String, connectTimeoutMs: Int, readTimeoutMs: Int): String? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.setRequestProperty("User-Agent", ua)
        try {
            conn.inputStream.bufferedReader().readText()
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        null
    }

    private const val DEVICE_PREFS = "sd_device"
    private const val KEY_UTDID = "utdid"

    @Volatile
    private var utdidCache: String? = null

    /**
     * 本机的设备身份（22 位字母数字）：这个安装第一次用到时现生成、存进应用自己的偏好文件，之后不变。
     * 此前只有登录那一处读过 `AppPrefs.utdid`，而它恒为空串（`getString` 缺键回的是空串不是 null，后面那句生成永远走不到）；
     * 其余带身份的请求头里抄的是抓包里的那一串（见 [identityUa]）。[appContext] 没有设置（JVM 单测）时回空串。
     */
    fun utdid(): String {
        utdidCache?.let { return it }
        return synchronized(this) {
            utdidCache ?: run {
                val sp = (appContext ?: return "").getSharedPreferences(DEVICE_PREFS, android.content.Context.MODE_PRIVATE)
                val kept = sp.getString(KEY_UTDID, "").orEmpty()
                if (kept.length == 22 && kept.all { it.isLetterOrDigit() }) kept
                else newUtdid(System.nanoTime() xor java.security.SecureRandom().nextLong())
                    .also { sp.edit().putString(KEY_UTDID, it).apply() }
            }.also { utdidCache = it }
        }
    }

    private fun rsaDoFinal(plain: ByteArray): ByteArray {
        val key = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(java.util.Base64.getDecoder().decode(RSA_PUBKEY_B64)))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.doFinal(plain)
    }

    /**
     * 登录密码密文（与官方 App 逐字节同构）。
     * ★2026-10-21 官方抓包定案：MagRsaEncryptUtil 用 android.util.Base64.DEFAULT——
     * 密文 base64 每 76 字符换行、结尾补 \n；无换行版本服务端解密失败并回
     * "账号或密码错误"（真账号实测根因，非账号体系问题）。纯函数复刻 DEFAULT 语义。
     */
    fun encryptPassword(plain: String): String {
        val b64 = java.util.Base64.getEncoder().encodeToString(
            rsaDoFinal(plain.toByteArray(Charsets.UTF_8)),
        )
        return b64.chunked(76).joinToString("\n", postfix = "\n")
    }

    /** mag-ss-key 请求头值：Base64(RSA_PKCS1v15("{app_code},{unix秒}"))——官方为无换行单行 */
    fun magSsKey(nowSec: Long = System.currentTimeMillis() / 1000): String =
        java.util.Base64.getEncoder().encodeToString(
            rsaDoFinal("$APP_CODE,$nowSec".toByteArray(Charsets.UTF_8)),
        )

    /**
     * 分段加密（纯函数，JVM 可测）：明文按 117 字节一段（1024 位 RSA 的 PKCS1 明文上限），逐段加密后首尾相接。
     * jadx `StrUtil.encryptData` 同构。[encrypt] 注入（真实 = RSA；测试 = 记录分段的假加密）。
     */
    fun rsaBlocks(plain: ByteArray, encrypt: (ByteArray) -> ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < plain.size) {
            val n = minOf(RSA_BLOCK, plain.size - i)
            out.write(encrypt(plain.copyOfRange(i, i + n)))
            i += n
        }
        return out.toByteArray()
    }

    const val RSA_BLOCK = 117

    /**
     * 写接口的 `params`（A-11 改签名用；jadx `MagRsaEncryptUtil.encrypt` 同构）：
     * 明文分段 RSA 加密后拼起来，再按 Base64.DEFAULT 编码——每 76 字符换行、结尾补换行，与登录密码同一个口径。
     */
    fun encryptParams(plain: String): String {
        if (plain.isEmpty()) return ""       // 官方对空明文也是空串（分段循环一次都不进）
        val b64 = java.util.Base64.getEncoder().encodeToString(
            rsaBlocks(plain.toByteArray(Charsets.UTF_8), ::rsaDoFinal),
        )
        return b64.chunked(76).joinToString("\n", postfix = "\n")
    }

    /** utdid 首次生成（22 位字母数字，客户端本地身份；服务端不校验真实性） */
    fun newUtdid(seed: Long): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        var x = seed xor -0x61c8864680b583ebL // Knuth 乘法逆打散
        return buildString {
            repeat(22) {
                append(alphabet[((x ushr 16) and 0x3F).toInt().coerceIn(0, alphabet.length - 1)])
                x = x * 6364136223846793005L + 1442695040888963407L
            }
        }
    }

    // ---- 网络层 ----

    class ApiResponse(val success: Boolean, val code: Int, val msg: String?, val raw: JSONObject?)

    /**
     * AVD 调试环境代理：guest 的 settings global http_proxy 只对浏览器/OkHttp 生效，
     * HttpURLConnection 直连走 qemu slirip——本机 qemu 对外 socket 随机损坏（协议笔记
     * 红线，relay_proxy 存在的原因），登录等 POST 会被截断成通用错误。读系统代理设置
     * 显式走它；真机无 global proxy → 返回 null 走直连（真机不受影响）。
     */
    /** 宿主 Application context（MainActivity onCreate 注入，读系统代理设置用） */
    @Volatile
    internal var appContext: android.content.Context? = null

    private fun avdProxy(): java.net.Proxy? = runCatching {
        val resolver = appContext?.contentResolver ?: return null
        parseProxy(android.provider.Settings.Global.getString(resolver, "http_proxy"))
    }.getOrNull()

    /**
     * 系统代理设置的文本 → 代理对象（纯函数，JVM 可测）。没有设置、空白、`:0` 都等于「没有代理」。
     * `:0` 是系统表示「代理已清除」的写法：它不是空值，照字面解析会得到一个地址为空、
     * 端口为 0 的代理，连接必然失败——用户明明没有代理却看到「网络异常」
     * （工单 01 上机复查时发现的相邻缺口）。
     */
    internal fun parseProxy(setting: String?): java.net.Proxy? {
        val host = setting?.trim().orEmpty()
        if (host.isEmpty()) return null
        val (h, p) = host.split(":").let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 80) }
        if (h.isBlank() || p <= 0) return null
        return java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress(h, p))
    }

    /**
     * 连接对象的单独出口（不触网，JVM 可测）。
     * 系统配了 HTTP 代理就走带代理的重载；没配（普通手机都是这样）必须用无参重载——
     * 把 null 传给 openConnection(proxy) 会直接抛 IllegalArgumentException（工单 01：
     * 2.3.0 用户无代理登录即崩）。App 里其余请求都用无参重载，只有这一处曾漏掉。
     */
    internal fun openConnection(url: URL, proxy: java.net.Proxy?): HttpURLConnection =
        (if (proxy != null) url.openConnection(proxy) else url.openConnection()) as HttpURLConnection

    private fun request(
        url: String,
        method: String,
        form: Map<String, String>? = null,
        utdid: String,
        token: String?,
    ): ApiResponse = withApiHeaders(utdid, token) { ua, ssKey ->
        val conn = openConnection(URL(url), avdProxy()).apply {
            requestMethod = method
            connectTimeout = 12000
            readTimeout = 15000
            setRequestProperty("User-Agent", ua)
            setRequestProperty("mag-version", MAG_VERSION)
            setRequestProperty("pt", "1")
            setRequestProperty("mag-ss-key", ssKey)
            if (form != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                // R-A1 真凭据定案：form 必须完整 URL 编码（URLEncoder：空格/换行/+/=
                // 全部转义）——此前手工拼接只替换空格，中文账号与密文裸发即废
                val encoded = form.entries.joinToString("&") {
                    java.net.URLEncoder.encode(it.key, "UTF-8") + "=" +
                        java.net.URLEncoder.encode(it.value, "UTF-8")
                }
                outputStream.use { it.write(encoded.toByteArray(Charsets.UTF_8)) }
            }
        }
        try {
            val body = conn.inputStream.bufferedReader().readText()
            val obj = runCatching { JSONObject(body) }.getOrNull()
            ApiResponse(
                success = obj?.optBoolean("success") ?: false,
                code = obj?.optInt("code", obj?.opt("code") as? Int ?: 0) ?: 0,
                msg = obj?.optString("msg")?.takeIf { it != "null" },
                raw = obj,
            )
        } finally {
            conn.disconnect()
        }
    }

    private inline fun <T> withApiHeaders(utdid: String, token: String?, block: (ua: String, ssKey: String) -> T): T =
        block(userAgent(utdid, token), magSsKey())

    /** 登录结果：token / 需要验证码（1009）/ 凭据错误（含限速提示原文） */
    sealed class LoginResult {
        data class Ok(val token: String, val userId: Long, val userName: String?) : LoginResult()
        data class CaptchaRequired(val msg: String?) : LoginResult()
        data class Failed(val msg: String) : LoginResult()
        data class NetworkError(val throwable: Throwable) : LoginResult()
    }

    suspend fun login(
        account: String,
        password: String,
        utdid: String,
        securityCode: String = "",
    ): LoginResult =
        withContext(Dispatchers.IO) {
            try {
                val form = buildMap {
                    put("account", account)
                    put("password", encryptPassword(password))
                    if (securityCode.isNotBlank()) put("security_code", securityCode)
                }
                val r = request(LOGIN_URL, "POST", form = form, utdid = utdid, token = null)
                val raw = r.raw ?: return@withContext LoginResult.Failed(r.msg ?: "响应异常")
                when {
                    r.success -> {
                        val data = raw.optJSONObject("data") ?: raw
                        // token 字段名以实测为准（采集脚本待真账号定名）；主选 "token"，
                        // 兜底扫描长度>=20 的字符串值（登录响应里唯一的超长串即会话凭证）
                        val token = data.optString("token").ifBlank {
                            data.keys().asSequence()
                                .mapNotNull { k -> data.opt(k) as? String }
                                .firstOrNull { it.length >= 20 } ?: ""
                        }
                        if (token.isBlank()) {
                            LoginResult.Failed("登录成功但未解析到 token（data 键：${data.keys().asSequence().take(8).joinToString()}）")
                        } else {
                            LoginResult.Ok(
                                token = token,
                                userId = data.optLong("user_id", data.optLong("uid", 0L)),
                                userName = data.optString("username").takeIf { it.isNotBlank() && it != "null" },
                            )
                        }
                    }
                    r.code == 1009 -> LoginResult.CaptchaRequired(r.msg)
                    else -> LoginResult.Failed(r.msg ?: "登录失败（code=${r.code}）")
                }
            } catch (t: Throwable) {
                LoginResult.NetworkError(t)
            }
        }
}
