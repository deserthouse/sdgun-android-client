package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.MutationResult
import io.github.deserthouse.sdgun.core.model.MutationState
import io.github.deserthouse.sdgun.core.mutation.HttpMutationGateway
import io.github.deserthouse.sdgun.core.mutation.MutationGateway
import io.github.deserthouse.sdgun.core.mutation.MutationKind
import io.github.deserthouse.sdgun.core.mutation.MutationRawResponse
import io.github.deserthouse.sdgun.core.mutation.MutationRequest
import io.github.deserthouse.sdgun.core.mutation.MutationTransport
import io.github.deserthouse.sdgun.core.network.SdApi
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.feature.account.PasswordFlow
import io.github.deserthouse.sdgun.feature.account.PasswordOwner
import io.github.deserthouse.sdgun.feature.thread.FollowState
import io.github.deserthouse.sdgun.feature.thread.FollowWrite
import io.github.deserthouse.sdgun.feature.thread.ThreadFollowLogic
import io.github.deserthouse.sdgun.feature.thread.ThreadFollowStore
import io.github.deserthouse.sdgun.feature.thread.opWriteStatus
import io.github.deserthouse.sdgun.core.model.WriteUiPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLDecoder

/**
 * 批 6 ②（审查报告 §四十二）：改密 / 帖子页关注 / 楼层置顶。
 * - 改密两步：两个请求的端点、方法、表单（经真网关发出去的那一串也看），密文 = SdApi.encryptPassword；判法与状态所有者的真值表；
 * - 关注：请求与个人页同一份；读 / 点 / 确认 / 驳回 / 未知 / 重读的真值表；按钮画不画的三条件；
 * - 置顶：is_stick 的读法；
 * - 接线：入口那一行、面板里的键盘控制器、路由的登出与核对不重发、主楼按钮、楼层标签、样本页。
 * 真端点上的三步没有试（写功能只对假服务测，用户在实际使用里测，AGENTS §二.1）。
 */
class Batch6PasswordFollowPinTest {

    private class RecordingTransport : MutationTransport {
        val posts = mutableListOf<Triple<String, String, String>>()
        override fun post(url: String, form: String, userAgent: String) =
            MutationRawResponse(200, """{"success":true,"msg":"ok"}""").also { posts.add(Triple(url, form, userAgent)) }
        override fun get(url: String, userAgent: String): MutationRawResponse = MutationRawResponse(200, "{}")
    }

    /** 假网关：按脚本回结果，记下收到的请求 */
    private class Gateway(private val script: MutableList<MutationResult>) : MutationGateway {
        val seen = mutableListOf<MutationRequest>()
        override suspend fun execute(request: MutationRequest): MutationResult {
            seen.add(request)
            return script.removeAt(0)
        }
    }

    private fun owner(script: MutableList<MutationState>, phone: String? = "13800001234", step: PasswordFlow.Step = PasswordFlow.Step.CODE): PasswordOwner {
        val o = PasswordOwner(
            CoroutineScope(Dispatchers.Unconfined),
            send = { request -> script.removeAt(0).also { seenReq.add(request) } },
            encrypt = { "ENC($it)" },
            initialStep = step,
        )
        if (phone != null) o.load { phone }
        return o
    }

    private val seenReq = mutableListOf<MutationRequest>()

    private fun src(rel: String) = File("src/main/java/io/github/deserthouse/sdgun/$rel").readText()

    // ── 改密：请求 ──

    @Test
    fun `P1 两个端点都是 POST 表单 参数名照官方`() {
        assertEquals("https://mag1.sdgun.net/mag/user/v1/User/changePswdPhoneCode", MutationKind.PASSWORD_CODE_REQUEST.url)
        assertEquals("https://mag1.sdgun.net/mag/user/v5/user/changePassword", MutationKind.PASSWORD_CHANGE.url)
        assertEquals("POST", MutationKind.PASSWORD_CODE_REQUEST.defaultMethod)
        assertEquals("POST", MutationKind.PASSWORD_CHANGE.defaultMethod)
        assertEquals(mapOf("country_code" to "86", "phone" to "13800001234"), PasswordFlow.codeParams("13800001234"))
        assertEquals(
            mapOf("phone" to "13800001234", "password" to "ENC(newpw)", "code" to "123456"),
            PasswordFlow.changeParams("13800001234", "newpw", "123456") { "ENC($it)" },
        )
    }

    @Test
    fun `P1b 经真网关发出去的两串：验证码请求带区号 86 改密请求的密码是 encryptPassword 的密文`() {
        val t = RecordingTransport()
        runBlocking {
            val code = MutationRequest(MutationKind.PASSWORD_CODE_REQUEST, PasswordFlow.codeParams("13800001234"), "tok")
            val change = MutationRequest(
                MutationKind.PASSWORD_CHANGE,
                PasswordFlow.changeParams("13800001234", "newpw", "123456", SdApi::encryptPassword), "tok",
            )
            HttpMutationGateway(t).execute(code)
            HttpMutationGateway(t).execute(change)
        }
        assertEquals(2, t.posts.size)
        assertEquals("https://mag1.sdgun.net/mag/user/v1/User/changePswdPhoneCode", t.posts[0].first)
        assertEquals("country_code=86&phone=13800001234", t.posts[0].second)
        assertEquals("https://mag1.sdgun.net/mag/user/v5/user/changePassword", t.posts[1].first)
        val parts = t.posts[1].second.split("&").associate { p -> p.substringBefore("=") to URLDecoder.decode(p.substringAfter("="), "UTF-8") }
        assertEquals(setOf("phone", "password", "code"), parts.keys)
        assertEquals("13800001234", parts["phone"])
        assertEquals("123456", parts["code"])
        // 密文 = 登录密码那一套（SdApi.encryptPassword）：RSA 每次加密的填充是随机的，两份密文不相等——核结构与长度：
        // 去掉换行是 Base64、解出来 128 字节（1024 位的密文）、每行不超过 76 字符、末尾补换行
        val pw = parts["password"]!!
        assertTrue(pw.endsWith("\n"))
        assertTrue(pw.lines().dropLast(1).all { it.length <= 76 })
        assertEquals(128, java.util.Base64.getDecoder().decode(pw.replace("\n", "")).size)
        val again = SdApi.encryptPassword("newpw")
        assertTrue(again.endsWith("\n") && again.lines().dropLast(1).all { it.length <= 76 })
        assertEquals(128, java.util.Base64.getDecoder().decode(again.replace("\n", "")).size)
        assertFalse("明文不上线", t.posts[1].second.contains("newpw"))
    }

    // ── 改密：判法 ──

    @Test
    fun `P2 手机号打码`() {
        assertEquals("138****5678", PasswordFlow.mask("13812345678"))
        assertEquals("****", PasswordFlow.mask("1234"))
        assertEquals("", PasswordFlow.mask(""))
        // 别的位数：留两头（各四分之一）、中间打星
        assertEquals("12****78", PasswordFlow.mask("12345678"))
    }

    @Test
    fun `P3 自己填的手机号只收数字 5 到 20 位`() {
        assertEquals("13800001234", PasswordFlow.normalizePhone("138 0000 1234"))
        assertEquals("12345", PasswordFlow.normalizePhone("12345"))
        assertNull(PasswordFlow.normalizePhone("1234"))
        assertNull(PasswordFlow.normalizePhone(""))
        assertNull(PasswordFlow.normalizePhone("一三八"))
    }

    @Test
    fun `P4 两步各拦着什么`() {
        assertNull(PasswordFlow.codeBlocker("13800001234", ""))
        assertNull(PasswordFlow.codeBlocker(null, "138 0000 1234"))
        assertEquals("请输入绑定的手机号", PasswordFlow.codeBlocker(null, ""))
        assertEquals("请输入绑定的手机号", PasswordFlow.codeBlocker(null, "abc"))
        assertNull(PasswordFlow.resetBlocker("123456", "pw", "pw"))
        assertEquals("验证码没填", PasswordFlow.resetBlocker("  ", "pw", "pw"))
        assertEquals("新密码没填", PasswordFlow.resetBlocker("123456", "", ""))
        assertEquals("两次输入的密码不一样", PasswordFlow.resetBlocker("123456", "a", "b"))
    }

    @Test
    fun `P5 第一步落定之后`() {
        val ok = PasswordFlow.afterCode(MutationState.Confirmed("ok"))
        assertEquals(PasswordFlow.Step.RESET, ok.step); assertEquals(PasswordFlow.CODE_SENT_TEXT, ok.text); assertFalse(ok.unknown)
        val no = PasswordFlow.afterCode(MutationState.Rejected("太频繁"))
        assertEquals(PasswordFlow.Step.CODE, no.step); assertEquals("验证码没有发出去：太频繁", no.text); assertTrue(no.error)
        val unk = PasswordFlow.afterCode(MutationState.OutcomeUnknown)
        assertEquals(PasswordFlow.Step.CODE, unk.step); assertTrue(unk.unknown); assertEquals(PasswordFlow.CODE_UNKNOWN_TEXT, unk.text)
        val gone = PasswordFlow.afterCode(MutationState.Draft)
        assertEquals(PasswordFlow.Step.CODE, gone.step); assertNull(gone.text); assertFalse(gone.unknown)
    }

    @Test
    fun `P6 第二步落定之后`() {
        val ok = PasswordFlow.afterReset(MutationState.Confirmed("ok"))
        assertTrue(ok.done); assertEquals(PasswordFlow.DONE_TEXT, ok.text)
        val no = PasswordFlow.afterReset(MutationState.Rejected("验证码错误"))
        assertFalse(no.done); assertTrue(no.error); assertEquals("没有改成：验证码错误", no.text)
        val unk = PasswordFlow.afterReset(MutationState.OutcomeUnknown)
        assertFalse(unk.done); assertTrue(unk.unknown); assertEquals(PasswordFlow.RESET_UNKNOWN_TEXT, unk.text)
        val gone = PasswordFlow.afterReset(MutationState.Draft)
        assertFalse(gone.done); assertNull(gone.text)
    }

    // ── 改密：状态所有者 ──

    @Test
    fun `P7 走一遍：发验证码 → 第二步 → 提交 → 改成了`() {
        val o = owner(mutableListOf(MutationState.Confirmed("ok"), MutationState.Confirmed("ok")))
        assertEquals("13800001234", o.phone())
        assertTrue(o.sendCode("tok"))
        assertEquals(MutationKind.PASSWORD_CODE_REQUEST, seenReq.last().kind)
        assertEquals(PasswordFlow.Step.RESET, o.step)
        assertEquals(PasswordFlow.CODE_SENT_TEXT, o.text)
        // 空着不能提交
        assertFalse(o.submit("tok"))
        o.code = "123456"; o.password = "newpw"; o.again = "newpw"
        assertTrue(o.submit("tok"))
        assertEquals(MutationKind.PASSWORD_CHANGE, seenReq.last().kind)
        assertEquals("ENC(newpw)", seenReq.last().params["password"])
        assertTrue(o.done)
        // 改成了之后不再发
        assertFalse(o.sendCode("tok")); assertFalse(o.submit("tok"))
    }

    @Test
    fun `P8 驳回留在第二步可以改了再交 结果未知锁住不给重发`() {
        val o = owner(mutableListOf(MutationState.Rejected("验证码错误"), MutationState.Confirmed("ok")), step = PasswordFlow.Step.RESET)
        o.code = "1"; o.password = "a"; o.again = "a"
        assertTrue(o.submit("tok"))
        assertFalse(o.done); assertTrue(o.textIsError); assertEquals("没有改成：验证码错误", o.text)
        assertTrue(o.submit("tok")); assertTrue(o.done)

        val u = owner(mutableListOf(MutationState.OutcomeUnknown), step = PasswordFlow.Step.RESET)
        u.code = "1"; u.password = "a"; u.again = "a"
        assertTrue(u.submit("tok"))
        assertTrue(u.changeUnknown); assertFalse(u.done)
        assertFalse("结果未知不重发", u.submit("tok"))
    }

    @Test
    fun `P9 第一步结果未知 两条出路都由用户点`() {
        val o = owner(mutableListOf(MutationState.OutcomeUnknown, MutationState.Confirmed("ok")))
        assertTrue(o.sendCode("tok"))
        assertTrue(o.codeUnknown); assertEquals(PasswordFlow.Step.CODE, o.step)
        assertEquals(PasswordFlow.CODE_UNKNOWN_TEXT, o.text)
        // 「我已收到验证码」→ 进第二步，那一句清掉
        o.gotCodeAnyway()
        assertFalse(o.codeUnknown); assertNull(o.text); assertEquals(PasswordFlow.Step.RESET, o.step)
        // 另一条路：「重新获取」= 再发一次（用户点了才发），未知的那一面收掉、按新的结果走
        val r = owner(mutableListOf(MutationState.OutcomeUnknown, MutationState.Confirmed("ok")))
        assertTrue(r.sendCode("tok"))
        assertTrue(r.codeUnknown)
        assertTrue(r.sendCode("tok"))
        assertFalse(r.codeUnknown); assertEquals(PasswordFlow.Step.RESET, r.step)
    }

    @Test
    fun `P10 没有手机号不发 自己填的才发`() {
        val o = owner(mutableListOf(MutationState.Confirmed("ok")), phone = null)
        assertNull(o.phone())
        assertFalse(o.sendCode("tok"))
        o.typedPhone = "138 0000 1234"
        assertTrue(o.sendCode("tok"))
        assertEquals("13800001234", seenReq.last().params["phone"])
    }

    @Test
    fun `P11 资料里的手机号 全数字才收`() {
        assertEquals("13800001234", ProfileRepository.phoneField(JSONObject("""{"phone":"13800001234"}""")))
        assertEquals("138", ProfileRepository.phoneField(JSONObject("""{"phone":138}""")))
        assertNull(ProfileRepository.phoneField(JSONObject("""{"phone":"138****1234"}""")))
        assertNull(ProfileRepository.phoneField(JSONObject("""{"phone":" "}""")))
        assertNull(ProfileRepository.phoneField(JSONObject("""{}""")))
        val p = ProfileRepository.parseUserInfo("""{"data":{"user_id":7,"name":"n","phone":"13800001234"}}""")
        assertEquals("13800001234", p!!.phone)
        assertNull(ProfileRepository.parseUserInfo("""{"data":{"user_id":7,"name":"n","phone":"138****1234"}}""")!!.phone)
    }

    // ── 关注 ──

    @Test
    fun `F1 请求与个人页同一份`() {
        val add = ThreadFollowLogic.request(55, following = false, token = "tok")!!
        val del = ThreadFollowLogic.request(55, following = true, token = "tok")!!
        assertEquals(MutationKind.FOLLOW_ADD, add.kind); assertEquals("GET", add.method)
        assertEquals(mapOf("user_id" to "55"), add.params)
        assertEquals(MutationKind.FOLLOW_REMOVE, del.kind); assertEquals("GET", del.method)
        assertEquals(mapOf("user_id" to "55", "remove_his" to "0"), del.params)
        assertNull(ThreadFollowLogic.request(0, false, "tok"))
        assertNull(ThreadFollowLogic.request(55, false, ""))
    }

    @Test
    fun `F2 一次写落定之后的样子`() {
        val ok = ThreadFollowLogic.after(false, MutationState.Confirmed("ok"))
        assertEquals(true, ok.following); assertEquals(FollowWrite.Idle, ok.write)
        val no = ThreadFollowLogic.after(false, MutationState.Rejected("假服务：权限不足"))
        assertEquals(false, no.following); assertEquals(FollowWrite.Rejected("假服务：权限不足"), no.write)
        val unk = ThreadFollowLogic.after(true, MutationState.OutcomeUnknown)
        assertEquals(true, unk.following); assertEquals(FollowWrite.Verify, unk.write)
        val gone = ThreadFollowLogic.after(true, MutationState.Draft)
        assertEquals(true, gone.following); assertEquals(FollowWrite.Idle, gone.write)
    }

    @Test
    fun `F3 点一下做什么 按钮上的字 状态行的那一句`() {
        assertEquals(ThreadFollowLogic.Tap.NONE, ThreadFollowLogic.tap(FollowWrite.Submitting))
        assertEquals(ThreadFollowLogic.Tap.VERIFY, ThreadFollowLogic.tap(FollowWrite.Verify))
        assertEquals(ThreadFollowLogic.Tap.TOGGLE, ThreadFollowLogic.tap(FollowWrite.Rejected("x")))
        assertEquals(ThreadFollowLogic.Tap.TOGGLE, ThreadFollowLogic.tap(FollowWrite.Idle))
        assertEquals("…", ThreadFollowLogic.label(FollowState(false), FollowWrite.Submitting))
        assertEquals("待核对", ThreadFollowLogic.label(FollowState(true), FollowWrite.Verify))
        assertEquals("取消关注", ThreadFollowLogic.label(FollowState(true), FollowWrite.Idle))
        assertEquals("关注", ThreadFollowLogic.label(FollowState(false), FollowWrite.Idle))
        assertEquals("关注失败，请再试一次：假服务：权限不足（模拟）", ThreadFollowLogic.statusText(FollowWrite.Rejected("假服务：权限不足（模拟）")))
        assertEquals("关注失败，请再试一次", ThreadFollowLogic.statusText(FollowWrite.Rejected("")))
        assertEquals("关注中…", ThreadFollowLogic.statusText(FollowWrite.Submitting))
        assertEquals("关注结果待核对", ThreadFollowLogic.statusText(FollowWrite.Verify))
        assertNull(ThreadFollowLogic.statusText(FollowWrite.Idle))
        assertEquals("收藏中… · 关注失败，请再试一次：x", opWriteStatus(WriteUiPhase.Idle, WriteUiPhase.Pending, "关注失败，请再试一次：x"))
        assertEquals("点赞中…", opWriteStatus(WriteUiPhase.Pending, WriteUiPhase.Idle, null))
    }

    @Test
    fun `F4 按钮画不画 三样都成立`() {
        assertFalse(ThreadFollowLogic.shouldRead(loggedIn = false, authorId = 5, myUid = 9))
        assertFalse(ThreadFollowLogic.shouldRead(loggedIn = true, authorId = 9, myUid = 9))
        assertFalse(ThreadFollowLogic.shouldRead(loggedIn = true, authorId = 0, myUid = 9))
        assertTrue(ThreadFollowLogic.shouldRead(loggedIn = true, authorId = 5, myUid = 9))
        assertFalse(ThreadFollowLogic.shows(true, 5, 9, null))
        assertTrue(ThreadFollowLogic.shows(true, 5, 9, FollowState(false)))
        assertFalse(ThreadFollowLogic.shows(false, 5, 9, FollowState(false)))
    }

    @Test
    fun `F5 store：读 点 确认 驳回 未知 重读`() {
        val g = Gateway(mutableListOf(MutationResult.Confirmed("ok"), MutationResult.Rejected(403, "no"), MutationResult.OutcomeUnknown, MutationResult.Confirmed("ok")))
        val s = ThreadFollowStore(CoroutineScope(Dispatchers.Unconfined), epochCap = { 7 }, epochCurrent = { true })
        assertFalse(s.known(5))
        assertNull(s.state(5))
        assertFalse("没读到不发", s.toggle(5, "tok", g))
        s.settleRead(5, false, forGen = 0)
        assertEquals(FollowState(false), s.state(5))
        assertTrue(s.toggle(5, "tok", g, rememberFake = true))
        assertEquals(FollowWrite.Idle, s.write(5)); assertEquals(FollowState(true), s.state(5))
        assertEquals(MutationKind.FOLLOW_ADD, g.seen.last().kind)
        assertEquals(true, s.fakeMemoryOf(5))
        // 取消：驳回 → 回到已关注、原因在
        assertTrue(s.toggle(5, "tok", g))
        assertEquals(MutationKind.FOLLOW_REMOVE, g.seen.last().kind)
        assertEquals(FollowState(true), s.state(5)); assertEquals(FollowWrite.Rejected("no"), s.write(5))
        // 再点：结果未知 → 待核对、锁住
        assertTrue(s.toggle(5, "tok", g))
        assertEquals(FollowWrite.Verify, s.write(5)); assertEquals(FollowState(true), s.state(5))
        assertFalse("待核对不响应点击", s.toggle(5, "tok", g))
        // 核对 = 重读：站方说没关注了 → 写清掉、以站方为准
        val forGen = s.gen
        s.settleRead(5, false, forGen)
        assertEquals(FollowWrite.Idle, s.write(5)); assertEquals(FollowState(false), s.state(5))
        // 在途的那一趟读回来的是旧数据：开跑之后才落定的写不被它冲掉
        assertTrue(s.toggle(5, "tok", g))  // 确认关注
        s.settleRead(5, false, forGen = 0)
        assertEquals("开跑之前记的代太老，不冲掉在它之后落定的", FollowState(true), s.state(5))
        s.reset()
        assertFalse(s.known(5)); assertNull(s.fakeMemoryOf(5))
    }

    // ── 置顶 ──

    @Test
    fun `P12 is_stick 的读法`() {
        val json = """{"list":[{"id":1,"floor":92,"is_stick":true},{"id":2,"floor":2,"is_stick":false},{"id":3,"floor":3,"is_stick":1},
            {"id":4,"floor":4,"is_stick":"1"},{"id":5,"floor":5},{"id":6,"floor":6,"is_stick":"x"}],"total_page":1}"""
        val page = ThreadRepository.parseFloors(json, 1)!!
        assertEquals(listOf(true, false, true, true, false, false), page.floors.map { it.pinned })
    }

    // ── 接线 ──

    private fun passwordEntryWired(securityPage: String): Boolean =
        "本客户端暂不支持" !in securityPage && "onOpenPassword: (() -> Unit)? = null" in securityPage && "security_password_row" in securityPage

    @Test
    fun `S1 安全与隐私页的入口那一行 老句子不在`() {
        assertTrue(passwordEntryWired(src("feature/account/SecurityPage.kt")))
        // 反例：老写法（只有那一句）是红的
        val old = "fun SecurityPage(onBack: () -> Unit) {\n    Text(\"修改账号密码需通过官方渠道（本客户端暂不支持）\")\n}"
        assertFalse(passwordEntryWired(old))
    }

    @Test
    fun `S2 面板里的键盘控制器在面板内容里读`() {
        val s = src("feature/account/PasswordChange.kt")
        assertEquals("只读一处", 1, Regex("LocalSoftwareKeyboardController.current").findAll(s).count())
        assertTrue(s.indexOf("LocalSoftwareKeyboardController.current") > s.indexOf("ModalBottomSheet("))
    }

    @Test
    fun `S3 路由：登出回我的页 加密用登录那一套 关注核对不重发`() {
        val s = src("MainActivity.kt")
        assertTrue("onOpenPassword = { openPassword() }" in s)
        // 改完登出之后回「我的」：弹栈到 profile，不在栈上才退回底栏那一套（navigateTab 会按页签恢复 我的→设置→安全与隐私 的栈，人又被放回这一页——
        // 2027-01-02 上机 av31 C9 抓到的）
        assertTrue("if (!navController.popBackStack(\"profile\", inclusive = false)) navigateTab(3)" in s)
        assertFalse("不直接 navigateTab", "signOut(); navigateTab(3)" in s)
        assertTrue("encrypt = { io.github.deserthouse.sdgun.core.network.SdApi.encryptPassword(it) }" in s)
        assertTrue("threadFollows.settleRead(followAuthorId, following, forGen)" in s)
        assertTrue("threadFollows.toggle(followAuthorId, mutToken, mutGateway" in s)
        assertTrue("threadFollows.fakeMemoryOf(followAuthorId) ?: false" in s)
        assertTrue("LaunchedEffect(joinSession) { threadFollows.reset() }" in s)
        // 对话框的「重新取一次」只重读，不重发
        val from = s.indexOf("ThreadFollowLogic.VERIFY_TITLE) }")
        val dialog = s.substring(from, s.indexOf("if (reportNote) {", from))
        assertTrue("followReadTick++" in dialog)
        assertFalse("doFollowToggle" in dialog)
    }

    @Test
    fun `S4 主楼作者行的按钮 楼层头的标签`() {
        val page = src("feature/thread/ThreadPage.kt")
        assertTrue("follow: FollowControl? = null," in page)
        assertTrue("ThreadFollowLogic.tap(follow.write)" in page)
        assertTrue("if (tap == ThreadFollowLogic.Tap.VERIFY) follow.onVerify() else follow.onToggle()" in page)
        assertEquals("OpHeader 的状态行带着关注那一句", 1, Regex("opWriteStatus\\(applaudPhase, collectPhase, follow\\?\\.let").findAll(page).count())
        // 样本的标记排在 op_header 前面：同一个节点上两个 testTag 外层的赢（2027-01-02 上机量的——反过来的写法四个样本的 resource-id 都是 op_header）
        assertTrue("Column(modifier.padding(16.dp).testTag(\"op_header\")) {" in page)
        assertFalse("op_header 不排在样本的标记后面", ".testTag(\"op_header\").then(modifier)" in page)
        val cards = src("feature/thread/ThreadCards.kt")
        assertTrue("if (floor.pinned) {" in cards && "\"置顶\"" in cards && "testTag(\"floor_pinned\")" in cards)
    }

    @Test
    fun `S5 改密的参数不进假服务的日志`() {
        val s = src("core/mutation/Mutation.kt")
        val body = s.substring(s.indexOf("fun traceFakeRequest"), s.indexOf("runCatching", s.indexOf("fun traceFakeRequest")))
        assertTrue("MutationKind.PASSWORD_CHANGE" in body && "MutationKind.PASSWORD_CODE_REQUEST" in body)
    }

    @Test
    fun `S6 样本页三组`() {
        val s = src("feature/debug/SamplePage.kt")
        for (tag in listOf("sample_floor_pinned", "sample_floor_plain", "sample_op_follow_", "sample_password_code", "sample_password_reset")) {
            assertTrue(tag, "\"$tag" in s)
        }
        assertTrue("FollowControl(true, io.github.deserthouse.sdgun.feature.thread.FollowWrite.Verify" in s)
    }
}
