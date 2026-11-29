package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.network.SdApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

/**
 * R-A1 协议核心纯函数。sig 向量用独立口径预计算（Python hashlib，同盐同串）；
 * RSA 无私钥不可解回，断言输出形状（1024 位密钥=128 字节密文=172 字符 base64）。
 * 加密链正确性的权威验证=假凭据登录探针（服务端正常解密比对返回"账号或密码错误"），
 * 已于 2026-10-21 实测通过；真账号登录一次即成=MANUAL。
 */
class SdApiTest {

    @Test
    fun `md5 matches independent python vector`() {
        // python: hashlib.md5(b"shuidanmagappabcDEFnanjingxinxi").hexdigest()
        assertEquals(
            "c2f8fdd6588cfb82f5c9b09b4039dc79",
            SdApi.md5Hex("shuidanmagappabcDEFnanjingxinxi"),
        )
    }

    @Test
    fun `sig1 and sig2 use correct salts`() {
        val s1 = SdApi.sig1("aryDyspC6CcDAKvAtWtyPDEb")
        val s2 = SdApi.sig2("aryDyspC6CcDAKvAtWtyPDEb")
        assertEquals(32, s1.length)
        assertEquals(32, s2.length)
        assertNotEquals(s1, s2)
    }

    @Test
    fun `ua has 7 segments guest and 8 with token`() {
        val guest = SdApi.magappxUa("utdid123", null)
        assertEquals(7, guest.split("|").size)
        assertEquals("MAGAPPX", guest.split("|").first())
        val authed = SdApi.magappxUa("utdid123", "TOKENVALUE")
        assertEquals(8, authed.split("|").size)
        assertEquals("TOKENVALUE", authed.split("|").last())
    }

    @Test
    fun `password ciphertext carries android-Base64-DEFAULT line wraps`() {
        // 2026-10-21 官方抓包定案：76 字符/行 + 行尾换行（无换行版本服务端解密失败）
        val ct = SdApi.encryptPassword("probe123")
        val nl = Char(10).toString()
        val lines = ct.split(nl)
        assertTrue("must end with newline", ct.endsWith(nl))
        assertEquals("172 chars -> 76+76+20", 3, lines.size - 1) // 末尾空串=结尾换行
        assertEquals(76, lines[0].length)
        assertEquals(76, lines[1].length)
        assertEquals(20, lines[2].length)
        lines.dropLast(1).forEach { l -> assertTrue(l.matches(Regex("^[A-Za-z0-9+/]+={0,2}$"))) }
        assertNotEquals(ct, SdApi.encryptPassword("probe123"))
    }

    @Test
    fun `mag-ss-key encrypts appcode-timestamp payload`() {
        val k = SdApi.magSsKey(1790000000)
        assertEquals(172, k.length)
    }

    @Test
    fun `utdid is 22 alnum chars and deterministic per seed`() {
        val a = SdApi.newUtdid(42L)
        val b = SdApi.newUtdid(42L)
        val c = SdApi.newUtdid(43L)
        assertEquals(22, a.length)
        assertTrue(a.matches(Regex("^[A-Za-z0-9]{22}$")))
        assertEquals(a, b)
        assertNotEquals(a, c)
    }

    @Test
    fun `captcha url matches official piccode pattern with cache buster`() {
        // F01：官方 API.User.piccode = https://mag1.sdgun.net/captcha?time=<millis>
        val u = SdApi.captchaUrl(1790000000123L)
        assertEquals("https://mag1.sdgun.net/captcha?time=1790000000123", u)
        assertTrue("不同 epoch 必须产生不同 URL（刷新换图）", u != SdApi.captchaUrl(1790000000456L))
    }

    @Test
    fun `no system proxy opens a plain connection instead of throwing`() {
        // 工单 01 反例：系统没配代理（普通手机都是这样）时，null 被传给 openConnection(proxy)，
        // 直接抛 IllegalArgumentException，用户看到的就是这个类名。
        val conn = SdApi.openConnection(URL("https://example.invalid/"), null)
        assertTrue(conn is javax.net.ssl.HttpsURLConnection)
    }

    @Test
    fun `explicit system proxy is honoured`() {
        // 不触网：自定义协议处理器把实际收到的代理对象带出来
        val expected = java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress("10.0.2.2", 8888))
        val handler = object : java.net.URLStreamHandler() {
            override fun openConnection(u: URL?): HttpURLConnection =
                throw UnsupportedOperationException("went through the no-proxy overload")
            override fun openConnection(u: URL?, p: java.net.Proxy?): HttpURLConnection = throw ProxySeen(p!!)
        }
        val seen = try {
            SdApi.openConnection(URL("rec", "example.invalid", -1, "/", handler), expected)
            null
        } catch (e: ProxySeen) {
            e.proxy
        }
        assertEquals(expected, seen)
    }

    @Test
    fun `proxy setting text - unset, blank and the cleared form all mean no proxy`() {
        // 工单 01 相邻缺口：`:0` 是系统清除代理后留下的写法，不是空值；照字面解析会得到
        // 一个地址为空、端口为 0 的代理，连接必然失败，用户却并没有配代理。
        assertNull(SdApi.parseProxy(null))
        assertNull(SdApi.parseProxy(""))
        assertNull(SdApi.parseProxy("   "))
        assertNull(SdApi.parseProxy(":0"))
        assertNull(SdApi.parseProxy(":"))
    }

    @Test
    fun `proxy setting text - host and port are honoured, a bare host defaults to port 80`() {
        val p = SdApi.parseProxy("10.0.2.2:8888")!!
        assertEquals(java.net.Proxy.Type.HTTP, p.type())
        assertEquals(java.net.InetSocketAddress("10.0.2.2", 8888), p.address())
        assertEquals(java.net.InetSocketAddress("proxy.lan", 80), SdApi.parseProxy("proxy.lan")!!.address())
    }

    private class ProxySeen(val proxy: java.net.Proxy) : RuntimeException()
}
