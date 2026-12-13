package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.MutationResult
import io.github.deserthouse.sdgun.core.model.MutationState
import io.github.deserthouse.sdgun.core.mutation.MutationGateway
import io.github.deserthouse.sdgun.core.mutation.MutationKind
import io.github.deserthouse.sdgun.core.mutation.MutationRequest
import io.github.deserthouse.sdgun.core.mutation.MutationRunner
import io.github.deserthouse.sdgun.core.session.AesGcmCipher
import io.github.deserthouse.sdgun.core.session.SecretCipher
import io.github.deserthouse.sdgun.core.session.SessionKv
import io.github.deserthouse.sdgun.core.session.SessionStorage
import io.github.deserthouse.sdgun.feature.community.boardDisplayName
import io.github.deserthouse.sdgun.feature.h5.h5AllowedHere
import io.github.deserthouse.sdgun.feature.media.GalleryExport
import io.github.deserthouse.sdgun.feature.thread.jumpFloorHint
import io.github.deserthouse.sdgun.feature.thread.jumpNeedsRestart
import io.github.deserthouse.sdgun.feature.thread.pageLabel
import io.github.deserthouse.sdgun.web.UrlRules
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * 安卓 2.6.3（2026-12-12）里用到**这一版新加的接口**的检查：新函数的真值表、会话落盘、换名字存图、写操作被作废那一下。
 * 这个文件在 2.6.2 的源码上编译不过，不参加取红；对应的毛病本身由 Release263CompatTest 和上机检查在旧包上红过。
 */
class Release263Test {

    // ── 跳楼 / 页码 / 文案 ──

    @Test
    fun `jumpNeedsRestart 真值表 只看楼主开着 或 第 1 页没取到 才重取`() {
        // (只看楼主, 第 1 页没取到) → 要不要从头重取
        val table = listOf(false, true).flatMap { p -> listOf(false, true).map { f -> jumpNeedsRestart(p, f) } }
        assertEquals(listOf(false, true, true, true), table)
    }

    @Test
    fun `页码 倒序时前面带字样 只有一页时没有页码`() {
        assertEquals("1/22", pageLabel(1, 22))
        assertEquals("22/22", pageLabel(40, 22, descending = false))
        assertEquals("倒序 1/22", pageLabel(1, 22, descending = true))
        assertEquals("倒序 22/22", pageLabel(22, 22, true))
        assertEquals("", pageLabel(1, 1, descending = true))
    }

    @Test
    fun `跳楼对话框下面那一句 有回复数才写 不写示例数字`() {
        assertEquals("本帖约 3385 楼", jumpFloorHint("3384"))
        assertEquals("本帖约 2 楼", jumpFloorHint(" 1 "))
        for (none in listOf(null, "", "abc", "0", "-3", " ")) assertEquals("「$none」认不出楼数：不放这一句", "", jumpFloorHint(none))
    }

    @Test
    fun `板块页顶栏的名字 空串和空白也写「板块」`() {
        assertEquals("卫星区", boardDisplayName("卫星区"))
        assertEquals("板块", boardDisplayName(""))
        assertEquals("板块", boardDisplayName("   "))
        assertEquals("板块", boardDisplayName(null))
    }

    // ── 按主机名判「是不是站方」 ──

    @Test
    fun `urlHost 真值表 认不出的一律回 null`() {
        fun host(u: String) = UrlRules.urlHost(u)
        assertEquals("bbs.sdgun.com.cn", host("https://bbs.sdgun.com.cn/data/attachment/forum/kit.zip?x=1#f"))
        assertEquals("app.sdgun.com.cn", host("https://app.sdgun.com.cn"))
        assertEquals("mag1.sdgun.net", host("HTTPS://MAG1.SDGUN.NET:443/a"))
        assertEquals("bbs.sdgun.com.cn", host("http://bbs.sdgun.com.cn:8080/a.docx"))
        assertEquals("bbs.sdgun.com.cn", host("https://bbs.sdgun.com.cn:/a"))
        assertEquals("[::1]", host("https://[::1]/x"))
        assertEquals("[fe80:1::2]", host("https://[fe80:1::2]:443/x"))
        // 下面全部回 null：各个解析器对它们各有各的理解，不去猜
        for (bad in listOf(
            "https://bbs.sdgun.com.cn@f.example/kit.zip",            // 用户信息那段
            "https://user:pw@bbs.sdgun.com.cn/kit.zip",
            "https://bbs.sdgun.com.cn\\@f.example/kit.zip",          // 反斜杠
            "https://bbs.sdgun.com.cn./kit.zip",                     // 末尾带点
            "https://bbs.sdgun.com.cn:abc/kit.zip",                  // 端口不是数字
            "https://bbs.sdgun.com.cn%2Ff.example/kit.zip",          // 百分号编码
            "https:// bbs.sdgun.com.cn/kit.zip",                     // 空白
            " https://bbs.sdgun.com.cn/kit.zip",
            "https:///kit.zip",
            "//bbs.sdgun.com.cn/kit.zip",                            // 没有协议
            "https://[fe80::1/x",
            "https://" + "a".repeat(300) + ".com/x",
        )) assertNull(bad, host(bad))
    }

    @Test
    fun `站方主机与论坛主机`() {
        for (u in listOf("https://mag1.sdgun.net/x", "https://picapp.sdgun.net/a.jpg", "https://app.sdgun.com.cn/x",
            "https://bbs.sdgun.com.cn/x", "https://sdgun.net", "https://sdgun.com.cn/x")) {
            assertTrue(u, UrlRules.isSiteHost(u))
        }
        for (u in listOf("https://example.com/page?ref=sdgun.net", "https://sdgun.net.example.com/x",
            "https://f.example/sdgun.com.cn", "https://bbs.sdgun.com.cn@f.example/x", "https://bbs.sdgun.com.cn.evil/x",
            "https://example.com/x", "https://sdgun.net.evil/x")) {
            assertFalse(u, UrlRules.isSiteHost(u))
        }
        for (u in listOf("https://bbs.sdgun.com.cn/x", "https://app.sdgun.com.cn/x", "https://sdgun.com.cn/x")) {
            assertTrue(u, UrlRules.isForumHost(u))
        }
        for (u in listOf("https://picapp.sdgun.net/x.zip", "https://mag1.sdgun.net/x", "https://example.com/x")) {
            assertFalse(u, UrlRules.isForumHost(u))
        }
    }

    @Test
    fun `H5 容器只接站方主机的地址`() {
        assertTrue(h5AllowedHere("https://bbs.sdgun.com.cn/forum.php?forumlist=1&mobile=2"))
        assertTrue(h5AllowedHere("https://bbs.sdgun.com.cn/space-uid-1.html?mobile=2"))
        assertTrue(h5AllowedHere("https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=1"))
        assertFalse(h5AllowedHere("https://example.com/page?ref=sdgun.net"))
        assertFalse(h5AllowedHere("https://sdgun.net.example.com/x"))
        assertFalse(h5AllowedHere("https://vmall.hhg365.cn/"))
        assertFalse(h5AllowedHere("not a url"))
    }

    // ── 会话落盘 ──

    private class MemKv : SessionKv {
        val map = LinkedHashMap<String, Any>()
        override fun getString(key: String): String? = map[key] as? String
        override fun getLong(key: String): Long? = map[key] as? Long
        override fun commit(puts: Map<String, Any>, removes: Set<String>) {
            puts.forEach { (k, v) -> map[k] = v }
            removes.forEach { map.remove(it) }
        }
    }

    private fun aesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val keyA = aesKey()
    private val keyB = aesKey()

    private fun open(kv: MemKv, key: SecretKey? = keyA, cipher: SecretCipher = AesGcmCipher { key }) =
        SessionStorage(kv, cipher).load()

    private val s = SessionStorage.Stored("tok-1234567890", "account-1", 7L)

    @Test
    fun `会话存下来的是包起来的一份 文件里没有明文 读得回原样`() {
        val kv = MemKv()
        SessionStorage(kv, AesGcmCipher { keyA }).save(s)
        val box = kv.map[SessionStorage.BOX] as String
        assertTrue(box.length > 40)
        assertFalse("明文令牌不在文件里", kv.map.values.any { it.toString().contains(s.token) || it.toString().contains(s.account) })
        assertFalse(kv.map.containsKey(SessionStorage.LEGACY_TOKEN))
        assertEquals(s, open(kv))
        val plain = AesGcmCipher { keyA }.open(box)!!.let { JSONObject(it) }
        assertEquals("包起来的那一份里面是一份 JSON，三个字段（键的先后不保证）", setOf("t", "a", "u"),
            plain.keys().asSequence().toSet())
        assertEquals("换一个会话再读，前面的不在了", SessionStorage.Stored("t2", "a2", 9L),
            open(kv.also { SessionStorage(it, AesGcmCipher { keyA }).save(SessionStorage.Stored("t2", "a2", 9L)) }))
    }

    @Test
    fun `升级 2_6_2 及以前留下的明文 读得到 当场迁走 明文删掉`() {
        val kv = MemKv()
        kv.map[SessionStorage.LEGACY_TOKEN] = s.token
        kv.map[SessionStorage.LEGACY_ACCOUNT] = s.account
        kv.map[SessionStorage.LEGACY_USER_ID] = s.userId
        assertEquals("第一次启动读到的是原来的会话", s, open(kv))
        assertTrue("迁走了：有包起来的一份", kv.map.containsKey(SessionStorage.BOX))
        assertFalse("明文删了", kv.map.containsKey(SessionStorage.LEGACY_TOKEN))
        assertFalse(kv.map.containsKey(SessionStorage.LEGACY_ACCOUNT))
        assertFalse(kv.map.containsKey(SessionStorage.LEGACY_USER_ID))
        assertFalse(kv.map.values.any { it.toString().contains(s.token) })
        assertEquals("再启动一次，读的还是它", s, open(kv))
    }

    @Test
    fun `解不开 换了设备或密钥库里的密钥没了 当没登录 解不开的那份删掉`() {
        val kv = MemKv()
        SessionStorage(kv, AesGcmCipher { keyA }).save(s)
        assertNull(open(kv, key = keyB))
        assertFalse("解不开的那份删了，不每次启动都去试", kv.map.containsKey(SessionStorage.BOX))
    }

    @Test
    fun `包不了的时候退回明文 键名和类型与 2_6_2 一样 读的时候两种形态都认`() {
        val broken = object : SecretCipher {
            override fun seal(plain: String): String? = null
            override fun open(boxed: String): String? = null
        }
        val kv = MemKv()
        SessionStorage(kv, broken).save(s)
        assertEquals(s.token, kv.map[SessionStorage.LEGACY_TOKEN])
        assertEquals(s.account, kv.map[SessionStorage.LEGACY_ACCOUNT])
        assertEquals("用户编号还是 long（2.6.2 那边按 long 读）", 7L, kv.map[SessionStorage.LEGACY_USER_ID])
        assertFalse(kv.map.containsKey(SessionStorage.BOX))
        assertEquals(s, open(kv, cipher = broken))
    }

    @Test
    fun `明文在 包不了 就不动它 不留半个状态`() {
        val broken = object : SecretCipher {
            override fun seal(plain: String): String? = null
            override fun open(boxed: String): String? = null
        }
        val kv = MemKv()
        kv.map[SessionStorage.LEGACY_TOKEN] = s.token
        assertEquals(s.copy(account = "", userId = 0L), open(kv, cipher = broken))
        assertFalse(kv.map.containsKey(SessionStorage.BOX))
        assertEquals("明文原样留着", s.token, kv.map[SessionStorage.LEGACY_TOKEN])
    }

    @Test
    fun `坏掉的一份 不当成会话 后面有明文就用明文`() {
        for (junk in listOf("", "   ", "%%%not-base64%%%", Base64.getEncoder().encodeToString(ByteArray(8)),
            Base64.getEncoder().encodeToString(ByteArray(20)), Base64.getEncoder().encodeToString(ByteArray(40)))) {
            val kv = MemKv()
            kv.map[SessionStorage.BOX] = junk
            assertNull("「$junk」", open(kv))
            assertFalse(kv.map.containsKey(SessionStorage.BOX))
            kv.map[SessionStorage.BOX] = junk
            kv.map[SessionStorage.LEGACY_TOKEN] = "legacy"
            assertEquals(SessionStorage.Stored("legacy", "", 0L), open(kv))
        }
    }

    @Test
    fun `包起来的一份里面没有令牌 也当没登录 退出两种形态一起清`() {
        val kv = MemKv()
        SessionStorage(kv, AesGcmCipher { keyA }).save(SessionStorage.Stored("", "a", 1L))
        assertNull(open(kv))
        assertFalse(kv.map.containsKey(SessionStorage.BOX))
        kv.map[SessionStorage.LEGACY_TOKEN] = "   "
        assertNull("空白的明文令牌不算登录", open(kv))
        SessionStorage(kv, AesGcmCipher { keyA }).save(s)
        SessionStorage(kv, AesGcmCipher { keyA }).clear()
        assertTrue(kv.map.isEmpty())
    }

    @Test
    fun `AES-GCM 这一层 同一段明文包两次不一样 动过一个字节就解不开 没有密钥什么都不做`() {
        val c = AesGcmCipher { keyA }
        val a = c.seal("hello 会话")!!
        val b = c.seal("hello 会话")!!
        assertFalse("IV 每次都是新的", a == b)
        assertEquals("hello 会话", c.open(a))
        val bytes = Base64.getDecoder().decode(a)
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        assertNull("认证标签对不上", c.open(Base64.getEncoder().encodeToString(bytes)))
        assertNull(c.open(Base64.getEncoder().encodeToString(ByteArray(12))))
        val none = AesGcmCipher { null }
        assertNull(none.seal("x"))
        assertNull(none.open(a))
        // 另一把密钥解不开上面那一份
        assertNull(AesGcmCipher { keyB }.open(a))
        assertEquals("这一层只管包与拆，里面的内容原样回去", "hello 会话", c.open(a))
    }

    // ── 写操作被登录代际作废的那一下 ──

    private fun req() = MutationRequest(MutationKind.APPLAUD, mapOf("content_id" to "1"), "token")

    private class Gw(private val answer: () -> MutationResult) : MutationGateway {
        override suspend fun execute(request: MutationRequest): MutationResult = answer()
    }

    @Test
    fun `submitRendering 被作废的那一下也交给界面`() = runBlocking {
        var current = 7
        val seen = mutableListOf<MutationState>()
        // 请求在途时登录代际变了（退出登录 / 换号）：网关回来之前代际已经推进
        MutationRunner.submitRendering(req(), Gw { current = 8; MutationResult.Confirmed("ok") }, 7, { it == current }) { seen.add(it) }
        assertEquals(listOf<MutationState>(MutationState.Submitting, MutationState.Draft), seen)
    }

    @Test
    fun `submitRendering 正常路径不多交一次`() = runBlocking {
        // 网关回的 Confirmed：原始体在 value、附带的定位信息在 payload；界面这一侧拿到的是 MutationState.Confirmed(payload)
        val cases: List<Pair<MutationResult, MutationState>> = listOf(
            MutationResult.Confirmed("ok") to MutationState.Confirmed(),
            MutationResult.Confirmed("ok", "p1") to MutationState.Confirmed("p1"),
            MutationResult.Rejected(403, "权限不足") to MutationState.Rejected("权限不足"),
            MutationResult.OutcomeUnknown to MutationState.OutcomeUnknown,
        )
        for ((answer, want) in cases) {
            val seen = mutableListOf<MutationState>()
            MutationRunner.submitRendering(req(), Gw { answer }, 7, { true }) { seen.add(it) }
            assertEquals(listOf<MutationState>(MutationState.Submitting, want), seen)
        }
    }

    @Test
    fun `反例 只拿回调渲染的旧接法 被作废的那一次收不到终态`() = runBlocking {
        val seen = mutableListOf<MutationState>()
        val final = MutationRunner.submit(req(), Gw { MutationResult.Confirmed("ok") }, 7, { false }) { seen.add(it) }
        assertEquals(MutationState.Draft, final)
        assertEquals("旧接法：回调里只来过「进行中」，返回值没人接——按钮就一直停在那儿",
            listOf<MutationState>(MutationState.Submitting), seen)
    }

    // ── 同一张图存满 32 份之后 ──

    private class Sink(
        private val taken: Set<String> = emptySet(),
        private val alwaysFail: Boolean = false,
        private val noInsert: Boolean = false,
    ) : GalleryExport.MediaSink {
        val names = LinkedHashMap<Any, String>()
        val discarded = mutableListOf<String>()
        var published = 0
        override fun insert(name: String, mime: String): Any? {
            if (noInsert) return null
            return Any().also { names[it] = name }
        }

        override fun publish(token: Any, bytes: ByteArray) {
            if (alwaysFail || (names[token] ?: "") in taken) throw IllegalStateException("Failed to build unique file")
            published++
        }

        override fun discard(token: Any) {
            discarded.add(names[token] ?: "?")
            names.remove(token)
        }
    }

    @Test
    fun `retryName 真值表`() {
        val now = 1_769_000_000_000L
        assertEquals("a.jpg", GalleryExport.retryName("a.jpg", 0, now))
        assertEquals("a.jpg", GalleryExport.retryName("a.jpg", -1, now))
        val stamp = java.text.SimpleDateFormat("MMdd_HHmmss", java.util.Locale.US).format(java.util.Date(now))
        assertEquals("a_${stamp}.jpg", GalleryExport.retryName("a.jpg", 1, now))
        assertEquals("a_${stamp}_2.jpg", GalleryExport.retryName("a.jpg", 2, now))
        assertEquals("a_${stamp}_3.jpg", GalleryExport.retryName("a.jpg", 3, now))
        assertEquals("noext_${stamp}", GalleryExport.retryName("noext", 1, now))
        assertEquals("老名字（1）_${stamp}.zip", GalleryExport.retryName("老名字（1）.zip", 1, now))
        assertEquals(".hidden_${stamp}", GalleryExport.retryName(".hidden", 1, now))
    }

    @Test
    fun `名字被占满 32 份 换一个带时间的名字就存进去了 没发出去的那一行删掉`() {
        val taken = (0 until 32).map { if (it == 0) "a.jpg" else "a ($it).jpg" }.toSet()
        val sink = Sink(taken)
        val token = GalleryExport.saveWithRetry(sink, byteArrayOf(1), "a.jpg", "image/jpeg", 1_769_000_000_000L)
        assertNotNull(token)
        val name = sink.names.values.single()
        assertTrue(name, Regex("^a_\\d{4}_\\d{6}\\.jpg$").matches(name))
        assertFalse(name in taken)
        assertEquals("第一回没发出去的那一行删了", listOf("a.jpg"), sink.discarded)
        assertEquals(1, sink.published)
    }

    @Test
    fun `名字没被占 就用原名 只试一回`() {
        val sink = Sink()
        assertNotNull(GalleryExport.saveWithRetry(sink, byteArrayOf(1), "a.jpg", "image/jpeg", 1L))
        assertEquals(listOf("a.jpg"), sink.names.values.toList())
        assertTrue(sink.discarded.isEmpty())
    }

    @Test
    fun `几个名字都发不出去 回 null 每一行都删了`() {
        val sink = Sink(alwaysFail = true)
        assertNull(GalleryExport.saveWithRetry(sink, byteArrayOf(1), "a.jpg", "image/jpeg", 1L))
        assertEquals(3, sink.discarded.size)
        assertTrue(sink.names.isEmpty())
        assertEquals(0, sink.published)
    }

    @Test
    fun `登记不上不重试`() {
        val sink = Sink(noInsert = true)
        assertNull(GalleryExport.saveWithRetry(sink, byteArrayOf(1), "a.jpg", "image/jpeg", 1L))
        assertEquals(0, sink.published)
        assertTrue(sink.discarded.isEmpty())
    }
}
