package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.MutationResult
import io.github.deserthouse.sdgun.core.model.MutationState
import io.github.deserthouse.sdgun.core.mutation.HttpMutationGateway
import io.github.deserthouse.sdgun.core.mutation.MutationGateway
import io.github.deserthouse.sdgun.core.mutation.MutationKind
import io.github.deserthouse.sdgun.core.mutation.MutationRawResponse
import io.github.deserthouse.sdgun.core.mutation.MutationRequest
import io.github.deserthouse.sdgun.core.mutation.MutationTransport
import io.github.deserthouse.sdgun.core.mutation.traceFakeRequest
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import io.github.deserthouse.sdgun.feature.profile.BlacklistLogic
import io.github.deserthouse.sdgun.feature.profile.BlacklistStore
import io.github.deserthouse.sdgun.feature.profile.BlockWrite
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * 批 6 ④（审查报告 §四十一 / §四十三）：拉黑与黑名单（安卓）。
 * - 请求：两个端点、POST、表单只有 black_id；经 HttpMutationGateway 发出去的那一串也看一眼；
 * - 名单：整份取的解析（list 空 / 没有 list / success:false）；按钮画不画的三个条件、字、点了做什么；黑名单页的四张脸；
 * - BlacklistStore 的真值表（假网关，零触网）：读 / 拉黑与解除的确认、驳回、结果未知、作废 / 重读以站方为准 / 换号清空 /
 *   假服务记得的那一份；
 * - 接线：主页的按钮、路由里的三个对话框用的是常量、安全与隐私页的入口、样本页的两组、假服务的留痕不排除这两个种类。
 * 真实端点上的拉黑 / 解除没有试（写功能只对假服务测，用户在实际使用里测，AGENTS §二.1）。
 */
class Batch6BlacklistTest {

    private fun row(uid: Long, name: String = "用户$uid") =
        ProfileRepository.PersonItem(uid, name, "sample://avatar/$uid", null)

    private class RecordingTransport : MutationTransport {
        var post: Triple<String, String, String>? = null
        var getCalls = 0
        override fun post(url: String, form: String, userAgent: String) =
            MutationRawResponse(200, """{"success":true,"msg":"用户已加入黑名单"}""").also { post = Triple(url, form, userAgent) }
        override fun get(url: String, userAgent: String): MutationRawResponse { getCalls++; return MutationRawResponse(200, "{}") }
    }

    private class Gateway(val result: suspend () -> MutationResult) : MutationGateway {
        var seen: MutationRequest? = null
        var calls = 0
        override suspend fun execute(request: MutationRequest): MutationResult {
            calls++; seen = request
            return result()
        }
    }

    /** 可挂起的读：[gate] 不为空时先等它 */
    private class Fetch : suspend (String) -> ProfileRepository.PrivateResult<List<ProfileRepository.PersonItem>> {
        var calls = 0
        var answer: ProfileRepository.PrivateResult<List<ProfileRepository.PersonItem>> =
            ProfileRepository.PrivateResult.Ok(emptyList())
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun invoke(token: String): ProfileRepository.PrivateResult<List<ProfileRepository.PersonItem>> {
            calls++
            gate?.await()
            return answer
        }
    }

    /** 同步跑完的 store：网关与读都不挂起的话，调用返回时结果已经落定 */
    private fun store(
        fetch: Fetch = Fetch(),
        current: () -> Boolean = { true },
    ) = BlacklistStore(
        CoroutineScope(Dispatchers.Unconfined), epochCap = { 7 }, epochCurrent = { current() }, fetch = fetch,
    )

    private fun src(rel: String) = File("src/main/java/io/github/deserthouse/sdgun/$rel").readText()

    // ── 请求 ──

    @Test
    fun `K1 拉黑与解除各一个端点 POST 表单只有 black_id`() {
        val add = BlacklistLogic.request(47, removing = false, token = "tok")!!
        val remove = BlacklistLogic.request(47, removing = true, token = "tok")!!
        assertEquals(MutationKind.BLOCK_ADD, add.kind)
        assertEquals(MutationKind.BLOCK_REMOVE, remove.kind)
        // 地址按名单页那一处的大小写（…/User/…）
        assertEquals("https://mag1.sdgun.net/mag/user/v1/User/blackAdd", add.kind.url)
        assertEquals("https://mag1.sdgun.net/mag/user/v1/User/blackDelete", remove.kind.url)
        assertEquals("POST", add.method); assertEquals("POST", remove.method)
        assertEquals(mapOf("black_id" to "47"), add.params)
        assertEquals(mapOf("black_id" to "47"), remove.params)
        assertEquals("tok", add.token)
        // 编号无效、没有令牌 = 不发
        assertNull(BlacklistLogic.request(0, false, "tok"))
        assertNull(BlacklistLogic.request(-1, true, "tok"))
        assertNull(BlacklistLogic.request(47, false, ""))
    }

    @Test
    fun `K1b 经真网关发出去的是 POST 地址对 表单只有 black_id 不是 GET`() {
        for (removing in listOf(false, true)) {
            val t = RecordingTransport()
            runBlocking { HttpMutationGateway(t).execute(BlacklistLogic.request(47, removing, "tok")!!) }
            val (url, form, _) = t.post!!
            assertEquals(
                if (removing) "https://mag1.sdgun.net/mag/user/v1/User/blackDelete"
                else "https://mag1.sdgun.net/mag/user/v1/User/blackAdd",
                url,
            )
            assertEquals("black_id=47", form)
            assertEquals("不是 GET", 0, t.getCalls)
        }
    }

    @Test
    fun `K1c 名单的行 parsePeople 认 user_id name head 空数组是取到了 没有 list 与 success false 是取不到`() {
        val json = """{"success":true,"list":[{"user_id":47,"name":"甲","head":"https://img/a.png","sex":1,"cert_pic_url":"","medal_pic_url":""},
            {"user_id":48,"name":"乙","head":""}]}"""
        val rows = ProfileRepository.parsePeople(json)!!
        assertEquals(listOf(47L, 48L), rows.map { it.userId })
        assertEquals("甲", rows[0].name); assertEquals("https://img/a.png", rows[0].head)
        assertNull("空串的头像 = 没有头像（firstHttp 只收 http 地址）", rows[1].head)
        assertEquals("空数组 = 取到了、名单是空的", emptyList<ProfileRepository.PersonItem>(), ProfileRepository.parsePeople("""{"success":true,"list":[]}"""))
        assertNull("没有 list = 取不到", ProfileRepository.parsePeople("""{"success":true}"""))
        assertNull("success:false = 取不到", ProfileRepository.parsePeople("""{"success":false,"code":1001,"msg":"登录信息已过期","list":[]}"""))
        assertNull("不是 JSON", ProfileRepository.parsePeople("<html>"))
        assertEquals("https://mag1.sdgun.net/mag/user/v1/User/blacks", ProfileRepository.BLACKS)
        assertEquals(1000, ProfileRepository.BLACKS_STEP)
    }

    // ── 真值表 ──

    @Test
    fun `K2 主页上按钮画不画 字 点了做什么`() {
        assertTrue(BlacklistLogic.showsButton(loggedIn = true, uid = 47, myUid = 1, loaded = true))
        assertFalse("游客不画", BlacklistLogic.showsButton(false, 47, 1, true))
        assertFalse("本人不画", BlacklistLogic.showsButton(true, 1, 1, true))
        assertFalse("名单没读到不画", BlacklistLogic.showsButton(true, 47, 1, false))
        assertFalse("没有编号不画", BlacklistLogic.showsButton(true, 0, 1, true))
        assertEquals("拉黑", BlacklistLogic.label(false, BlockWrite.Idle))
        assertEquals("已拉黑", BlacklistLogic.label(true, BlockWrite.Idle))
        assertEquals("…", BlacklistLogic.label(false, BlockWrite.Submitting))
        assertEquals("…", BlacklistLogic.label(true, BlockWrite.Submitting))
        assertEquals("待核对", BlacklistLogic.label(false, BlockWrite.Verify))
        assertEquals("拉黑", BlacklistLogic.label(false, BlockWrite.Rejected(false, "x")))
        assertEquals("已拉黑", BlacklistLogic.label(true, BlockWrite.Rejected(true, "x")))
        assertEquals(BlacklistLogic.Tap.CONFIRM_ADD, BlacklistLogic.tap(false, BlockWrite.Idle))
        assertEquals(BlacklistLogic.Tap.CONFIRM_ADD, BlacklistLogic.tap(false, BlockWrite.Rejected(false, "x")))
        assertEquals(BlacklistLogic.Tap.OPEN_LIST, BlacklistLogic.tap(true, BlockWrite.Idle))
        assertEquals(BlacklistLogic.Tap.VERIFY, BlacklistLogic.tap(false, BlockWrite.Verify))
        assertEquals(BlacklistLogic.Tap.VERIFY, BlacklistLogic.tap(true, BlockWrite.Verify))
        assertEquals(BlacklistLogic.Tap.NONE, BlacklistLogic.tap(true, BlockWrite.Submitting))
        assertEquals(BlacklistLogic.Tap.NONE, BlacklistLogic.tap(false, BlockWrite.Submitting))
    }

    @Test
    fun `K2b 名单页的行 四张脸 按钮下面那一行 对话里的原话`() {
        assertEquals("解除拉黑", BlacklistLogic.rowLabel(BlockWrite.Idle))
        assertEquals("…", BlacklistLogic.rowLabel(BlockWrite.Submitting))
        assertEquals("待核对", BlacklistLogic.rowLabel(BlockWrite.Verify))
        assertEquals(BlacklistLogic.RowTap.CONFIRM_REMOVE, BlacklistLogic.rowTap(BlockWrite.Idle))
        assertEquals(BlacklistLogic.RowTap.CONFIRM_REMOVE, BlacklistLogic.rowTap(BlockWrite.Rejected(true, "x")))
        assertEquals(BlacklistLogic.RowTap.VERIFY, BlacklistLogic.rowTap(BlockWrite.Verify))
        assertEquals(BlacklistLogic.RowTap.NONE, BlacklistLogic.rowTap(BlockWrite.Submitting))
        assertEquals(BlacklistLogic.Face.LOADING, BlacklistLogic.face(0, loading = true, failed = false, loaded = false))
        assertEquals(BlacklistLogic.Face.FAILED, BlacklistLogic.face(0, loading = false, failed = true, loaded = false))
        assertEquals("手里有名单、这一趟没取到：名单照旧", BlacklistLogic.Face.LIST, BlacklistLogic.face(2, loading = false, failed = true, loaded = true))
        assertEquals(BlacklistLogic.Face.LIST, BlacklistLogic.face(2, loading = true, failed = false, loaded = true))
        assertEquals(BlacklistLogic.Face.EMPTY, BlacklistLogic.face(0, loading = false, failed = false, loaded = true))
        // 驳回的那一句看是哪一下失败的，不看作画的是哪一页
        val noAdd = BlacklistLogic.userStatus(BlockWrite.Rejected(false, "权限不足"), null)!!
        assertTrue(noAdd.error); assertEquals("拉黑失败，请再试一次：权限不足", noAdd.text)
        assertEquals("拉黑失败，请再试一次", BlacklistLogic.userStatus(BlockWrite.Rejected(false, ""), null)!!.text)
        assertEquals("解除失败，请再试一次：权限不足", BlacklistLogic.rowStatus(BlockWrite.Rejected(true, "权限不足"))!!.text)
        assertEquals("拉黑结果待核对", BlacklistLogic.userStatus(BlockWrite.Verify, null)!!.text)
        assertEquals("解除结果待核对", BlacklistLogic.rowStatus(BlockWrite.Verify)!!.text)
        assertNull(BlacklistLogic.userStatus(BlockWrite.Submitting, "x"))
        assertNull(BlacklistLogic.rowStatus(BlockWrite.Idle))
        assertEquals(BlacklistLogic.ADDED_NOTICE, BlacklistLogic.userStatus(BlockWrite.Idle, BlacklistLogic.ADDED_NOTICE)!!.text)
        assertNull(BlacklistLogic.userStatus(BlockWrite.Idle, null))
        assertTrue(BlacklistLogic.verifyText(blocked = true).startsWith("上一次解除请求"))
        assertTrue(BlacklistLogic.verifyText(blocked = false).startsWith("上一次拉黑请求"))
        // 官方的原话（审查报告 41.1）
        assertEquals("提示", BlacklistLogic.ADD_TITLE)
        assertEquals("拉黑用户后，ta将不能和你聊天、不能评论你的主题、不能访问你的主页", BlacklistLogic.ADD_TEXT)
        assertEquals("继续拉黑", BlacklistLogic.ADD_CONFIRM)
        assertEquals("是否把该用户移除黑名单？", BlacklistLogic.REMOVE_TEXT)
        assertEquals("确定", BlacklistLogic.REMOVE_CONFIRM)
        assertEquals("取消", BlacklistLogic.CANCEL)
        assertEquals("用户已加入黑名单", BlacklistLogic.ADDED_NOTICE)
        assertEquals("还没有拉黑任何人", BlacklistLogic.EMPTY_TEXT)
    }

    @Test
    fun `K3 一次写的结果落定之后的样子`() {
        for (removing in listOf(false, true)) {
            val ok = BlacklistLogic.after(MutationState.Confirmed(), removing)
            assertEquals(BlockWrite.Idle, ok.write)
            assertEquals(if (removing) "已移出黑名单" else "用户已加入黑名单", ok.notice)
            val unknown = BlacklistLogic.after(MutationState.OutcomeUnknown, removing)
            assertEquals(BlockWrite.Verify, unknown.write); assertNull(unknown.notice)
            val no = BlacklistLogic.after(MutationState.Rejected("权限不足"), removing)
            assertEquals(BlockWrite.Rejected(removing, "权限不足"), no.write); assertNull(no.notice)
            val gone = BlacklistLogic.after(MutationState.Draft, removing)
            assertEquals(BlockWrite.Idle, gone.write); assertNull(gone.notice)
        }
        for (bad in listOf(MutationState.Submitting, MutationState.Validating)) {
            try { BlacklistLogic.after(bad, false); fail("在途不是结果") } catch (e: IllegalStateException) { }
        }
    }

    // ── store：读 ──

    @Test
    fun `K4 读到了之后谁在名单里都知道 没读到之前是未知 读到了不再重读`() {
        val f = Fetch().also { it.answer = ProfileRepository.PrivateResult.Ok(listOf(row(47))) }
        val s = store(f)
        assertNull("没读 = 未知", s.blocked(47))
        assertFalse(s.loaded)
        s.ensureLoaded("tok")
        assertTrue(s.loaded); assertFalse(s.failed); assertFalse(s.loading)
        assertEquals(true, s.blocked(47))
        assertEquals(false, s.blocked(48))
        assertEquals(1, f.calls)
        // 在途的那一趟不重发、读到了不再重读
        s.ensureLoaded("tok"); assertEquals(1, f.calls)
        assertEquals(listOf(47L), s.rows().map { it.userId })
        assertNull("没取到之前提示不写", s.noticeFor(47))
    }

    @Test
    fun `K4b 没取到只记一笔失败 手里有的照旧 再进来会再试 游客没有令牌不读`() {
        val f = Fetch()
        val s = store(f)
        f.answer = ProfileRepository.PrivateResult.Failed
        s.ensureLoaded("tok")
        assertFalse(s.loaded); assertTrue(s.failed); assertNull(s.blocked(47))
        assertEquals("没取到：再进来会再试", 1, f.calls)
        s.ensureLoaded("tok")
        assertEquals(2, f.calls)
        // 读到过一次之后有一趟没取到：名单照旧、记一笔失败
        f.answer = ProfileRepository.PrivateResult.Ok(listOf(row(47), row(48)))
        s.ensureLoaded("tok")
        assertTrue(s.loaded); assertFalse(s.failed)
        f.answer = ProfileRepository.PrivateResult.AuthExpired
        s.load("tok")
        assertTrue(s.failed); assertEquals(true, s.blocked(47)); assertEquals(2, s.rows().size)
        // 没有令牌（游客）不读
        val calls = f.calls
        s.load(""); s.ensureLoaded("")
        assertEquals(calls, f.calls)
    }

    @Test
    fun `K4c 在途的那一趟 ensureLoaded 不重发`() {
        val f = Fetch().also { it.gate = CompletableDeferred() }
        val s = store(f)
        s.ensureLoaded("tok")
        assertTrue(s.loading); assertNull(s.blocked(47))
        s.ensureLoaded("tok")
        assertEquals(1, f.calls)
        f.answer = ProfileRepository.PrivateResult.Ok(listOf(row(47)))
        f.gate!!.complete(Unit)
        assertFalse(s.loading); assertEquals(true, s.blocked(47))
    }

    // ── store：写 ──

    @Test
    fun `K5 拉黑 名单读到了 点了先换样子 发 BLOCK_ADD 确认后名单里有这个人 那一句写在那个人的头上`() {
        val g = Gateway { MutationResult.Confirmed("用户已加入黑名单") }
        val s = store()
        s.ensureLoaded("tok")
        assertTrue(s.add(row(47), "tok", g))
        assertEquals(MutationKind.BLOCK_ADD, g.seen!!.kind)
        assertEquals(mapOf("black_id" to "47"), g.seen!!.params)
        assertEquals("tok", g.seen!!.token)
        assertEquals(BlockWrite.Idle, s.write(47))
        assertEquals(true, s.blocked(47))
        assertEquals(listOf(47L), s.rows().map { it.userId })
        assertEquals("用户47", s.rows()[0].name)
        assertEquals("用户已加入黑名单", s.noticeFor(47))
        assertNull("只写在那个人的头上", s.noticeFor(48))
        assertNull("拉黑的那一句不写在名单页顶上", s.removalNotice())
    }

    @Test
    fun `K5b 拉黑在途的样子 再点不发 名单没读到不发的`() {
        val gate = CompletableDeferred<MutationResult>()
        val g = Gateway { gate.await() }
        val s = store()
        assertFalse("名单没读到：不画也不发", s.add(row(47), "tok", g))
        assertEquals(0, g.calls)
        s.ensureLoaded("tok")
        assertTrue(s.add(row(47), "tok", g))
        assertEquals("先换样子", true, s.blocked(47))
        assertEquals(BlockWrite.Submitting, s.write(47))
        assertEquals("…", BlacklistLogic.label(true, s.write(47)))
        assertEquals(BlacklistLogic.Tap.NONE, BlacklistLogic.tap(true, s.write(47)))
        assertFalse("在途再点不发", s.add(row(47), "tok", g))
        assertFalse("在名单里了：解除得去名单页", s.add(row(47), "tok", g))
        assertEquals(1, g.calls)
        gate.complete(MutationResult.Confirmed("ok"))
        assertEquals(BlockWrite.Idle, s.write(47)); assertEquals(true, s.blocked(47))
        // 没有令牌、编号无效 = 不发（请求拼不出来）
        assertFalse(s.add(row(0), "tok", g)); assertFalse(s.add(row(47), "", g))
        assertEquals(1, g.calls)
    }

    @Test
    fun `K6 拉黑被驳回 撤回乐观的样子 写理由 再点一次是重发`() {
        val g = Gateway { MutationResult.Rejected(403, "权限不足") }
        val s = store()
        s.ensureLoaded("tok")
        assertTrue(s.add(row(47), "tok", g))
        assertEquals(false, s.blocked(47))
        assertEquals(BlockWrite.Rejected(removing = false, reason = "权限不足"), s.write(47))
        assertEquals("拉黑", BlacklistLogic.label(false, s.write(47)))
        assertEquals("拉黑失败，请再试一次：权限不足", BlacklistLogic.userStatus(s.write(47), s.noticeFor(47))!!.text)
        assertEquals(listOf<Long>(), s.rows().map { it.userId })
        assertEquals(BlacklistLogic.Tap.CONFIRM_ADD, BlacklistLogic.tap(false, s.write(47)))
        assertTrue("再点一次是重发（这个网关还是驳回，红字照旧）", s.add(row(47), "tok", g))
        assertEquals(2, g.calls)
        assertEquals(BlockWrite.Rejected(false, "权限不足"), s.write(47))
        assertNull("驳回不留那一句", s.noticeFor(47))
    }

    @Test
    fun `K7 拉黑结果未知 回到原来的样子 锁住 核对靠重读 不重发`() {
        val f = Fetch().also { it.answer = ProfileRepository.PrivateResult.Ok(listOf(row(48))) }
        val g = Gateway { MutationResult.OutcomeUnknown }
        val s = store(f)
        s.ensureLoaded("tok")
        assertTrue(s.add(row(47), "tok", g))
        assertEquals(false, s.blocked(47))
        assertEquals(BlockWrite.Verify, s.write(47))
        assertEquals("待核对", BlacklistLogic.label(false, s.write(47)))
        assertEquals(BlacklistLogic.Tap.VERIFY, BlacklistLogic.tap(false, s.write(47)))
        assertFalse("待核对：点了不直接发", s.add(row(47), "tok", g))
        assertEquals(1, g.calls)
        // 核对 = 重读名单（这里站方其实做成了）：以站方为准，锁解开；没有重发
        f.answer = ProfileRepository.PrivateResult.Ok(listOf(row(47), row(48)))
        s.load("tok")
        assertEquals(true, s.blocked(47)); assertEquals(BlockWrite.Idle, s.write(47))
        assertEquals(2, f.calls); assertEquals(1, g.calls)
        assertEquals(listOf(47L, 48L), s.rows().map { it.userId })
    }

    @Test
    fun `K8 解除 名单里的人才发 发 BLOCK_DELETE 确认后这一行没了 那一句写在名单页顶上`() {
        val g = Gateway { MutationResult.Confirmed("ok") }
        val s = store()
        s.ensureLoaded("tok")
        assertFalse("不在名单里：解除不了", s.remove(47, "tok", g))
        assertEquals(0, g.calls)
        assertTrue(s.add(row(47), "tok", g))
        assertTrue(s.remove(47, "tok", g))
        assertEquals(MutationKind.BLOCK_REMOVE, g.seen!!.kind)
        assertEquals(mapOf("black_id" to "47"), g.seen!!.params)
        assertEquals(false, s.blocked(47))
        assertEquals(listOf<Long>(), s.rows().map { it.userId })
        assertEquals(BlockWrite.Idle, s.write(47))
        assertEquals("已移出黑名单", s.removalNotice())
        assertNull("解除的那一句不写在主页上", s.noticeFor(47))
    }

    @Test
    fun `K9 解除被驳回 行回来 写理由 解除结果未知 行回来锁住 核对靠重读`() {
        val f = Fetch().also { it.answer = ProfileRepository.PrivateResult.Ok(listOf(row(47))) }
        val no = Gateway { MutationResult.Rejected(403, "权限不足") }
        val s = store(f)
        s.ensureLoaded("tok")
        assertTrue(s.remove(47, "tok", no))
        assertEquals(true, s.blocked(47)); assertEquals(listOf(47L), s.rows().map { it.userId })
        assertEquals(BlockWrite.Rejected(removing = true, reason = "权限不足"), s.write(47))
        assertEquals("解除拉黑", BlacklistLogic.rowLabel(s.write(47)))
        assertEquals("解除失败，请再试一次：权限不足", BlacklistLogic.rowStatus(s.write(47))!!.text)
        assertEquals(BlacklistLogic.RowTap.CONFIRM_REMOVE, BlacklistLogic.rowTap(s.write(47)))
        // 结果未知
        val unknown = Gateway { MutationResult.OutcomeUnknown }
        assertTrue(s.remove(47, "tok", unknown))
        assertEquals(true, s.blocked(47))
        assertEquals(BlockWrite.Verify, s.write(47))
        assertEquals("待核对", BlacklistLogic.rowLabel(s.write(47)))
        assertEquals("解除结果待核对", BlacklistLogic.rowStatus(s.write(47))!!.text)
        assertEquals(BlacklistLogic.RowTap.VERIFY, BlacklistLogic.rowTap(s.write(47)))
        assertFalse(s.remove(47, "tok", unknown))
        // 核对 = 重读：站方其实解除了
        f.answer = ProfileRepository.PrivateResult.Ok(emptyList())
        s.load("tok")
        assertEquals(false, s.blocked(47)); assertEquals(BlockWrite.Idle, s.write(47))
        assertEquals(listOf<Long>(), s.rows().map { it.userId })
        assertEquals(1, unknown.calls)
    }

    @Test
    fun `K10 登录代际变了的结果丢弃 本地什么都不留`() {
        var current = true
        val gate = CompletableDeferred<MutationResult>()
        val g = Gateway { gate.await() }
        val f = Fetch().also { it.answer = ProfileRepository.PrivateResult.Ok(emptyList()) }
        val s = store(f) { current }
        s.ensureLoaded("tok")
        assertTrue(s.add(row(47), "tok", g))
        assertEquals(true, s.blocked(47))
        current = false
        gate.complete(MutationResult.Confirmed("ok"))
        assertEquals("作废：乐观的那一下撤掉", false, s.blocked(47))
        assertEquals(BlockWrite.Idle, s.write(47)); assertNull(s.noticeFor(47))
        assertEquals(listOf<Long>(), s.rows().map { it.userId })
    }

    @Test
    fun `K11 重读回来以站方为准 只认这一趟开跑之前落定的 在途的留着 开跑之后落定的也留着`() {
        // 拉黑确认了 → 重读（站方那一份里有这个人）→ 覆盖撤掉、人还在
        val g = Gateway { MutationResult.Confirmed("ok") }
        val f = Fetch().also { it.answer = ProfileRepository.PrivateResult.Ok(emptyList()) }
        val s = store(f)
        s.ensureLoaded("tok")
        s.add(row(47), "tok", g)
        f.answer = ProfileRepository.PrivateResult.Ok(listOf(row(47)))
        s.load("tok")
        assertEquals(true, s.blocked(47)); assertEquals(listOf(47L), s.rows().map { it.userId })
        // 驳回留下的相位：重读之后也撤掉
        val no = Gateway { MutationResult.Rejected(403, "x") }
        s.add(row(48), "tok", no)
        assertEquals(BlockWrite.Rejected(false, "x"), s.write(48))
        s.load("tok")
        assertEquals(BlockWrite.Idle, s.write(48))
        // 读在途时拉黑确认了、读回来的是旧数据（没有这个人）：这一趟开跑之前落定的不算，这一下是开跑之后落定的 → 留着
        f.gate = CompletableDeferred()
        f.answer = ProfileRepository.PrivateResult.Ok(emptyList())
        s.load("tok")
        assertTrue(s.loading)
        s.add(row(49), "tok", g)
        assertEquals(true, s.blocked(49))
        f.gate!!.complete(Unit); f.gate = null
        assertEquals("读回来的是旧数据：确认了的那一下不被冲掉", true, s.blocked(49))
        assertEquals(BlockWrite.Idle, s.write(49))
        assertEquals(listOf(49L), s.rows().map { it.userId })
        // 再读一次（开跑在落定之后）：以站方为准
        s.load("tok")
        assertEquals(false, s.blocked(49)); assertEquals(listOf<Long>(), s.rows().map { it.userId })
    }

    @Test
    fun `K12 读在途时的那一下写 写在读完之后才落定 以写的为准`() {
        val gate = CompletableDeferred<MutationResult>()
        val g = Gateway { gate.await() }
        val f = Fetch().also { it.answer = ProfileRepository.PrivateResult.Ok(listOf(row(47))) }
        val s = store(f)
        s.ensureLoaded("tok")
        assertTrue(s.remove(47, "tok", g))
        // 解除在途时重读回来（站方还有这个人）：在途的留着
        s.load("tok")
        assertEquals(false, s.blocked(47)); assertEquals(BlockWrite.Submitting, s.write(47))
        assertEquals(listOf<Long>(), s.rows().map { it.userId })
        gate.complete(MutationResult.Confirmed("ok"))
        assertEquals(BlockWrite.Idle, s.write(47)); assertEquals(false, s.blocked(47))
        assertEquals("已移出黑名单", s.removalNotice())
    }

    @Test
    fun `K13 换号 登出 清空`() {
        val g = Gateway { MutationResult.Confirmed("ok") }
        val s = store()
        s.ensureLoaded("tok")
        s.add(row(47), "tok", g)
        s.remove(47, "tok", g)
        assertEquals("已移出黑名单", s.removalNotice())
        s.reset()
        assertFalse(s.loaded); assertFalse(s.loading); assertFalse(s.failed)
        assertNull(s.blocked(47)); assertEquals(listOf<Long>(), s.rows())
        assertEquals(BlockWrite.Idle, s.write(47)); assertNull(s.removalNotice()); assertNull(s.noticeFor(47))
        assertEquals(emptyList<ProfileRepository.PersonItem>(), s.fakeMemorySnapshot())
    }

    @Test
    fun `K14 假服务记得的那一份 确认才算做成 驳回与结果未知都不算 合成会话读它不碰真接口`() {
        val ok = Gateway { MutationResult.Confirmed("ok") }
        val no = Gateway { MutationResult.Rejected(403, "x") }
        val unknown = Gateway { MutationResult.OutcomeUnknown }
        val f = Fetch().also { it.answer = ProfileRepository.PrivateResult.Ok(listOf(row(99))) }
        val s = store(f)
        s.ensureLoaded("tok", synthetic = true)
        assertEquals("合成会话读的是假服务记得的那一份（一开始是空的）", emptyList<Long>(), s.rows().map { it.userId })
        assertEquals(0, f.calls)
        assertTrue(s.add(row(47), "tok", ok, rememberFake = true))
        assertTrue(s.add(row(48), "tok", no, rememberFake = true))
        assertTrue(s.add(row(49), "tok", unknown, rememberFake = true))
        assertEquals(listOf(row(47)), s.fakeMemorySnapshot())
        s.load("tok", synthetic = true)
        assertEquals(listOf(47L), s.rows().map { it.userId })
        assertTrue(s.remove(47, "tok", ok, rememberFake = true))
        assertEquals(listOf<ProfileRepository.PersonItem>(), s.fakeMemorySnapshot())
        assertTrue(s.add(row(50), "tok", ok, rememberFake = false))
        assertEquals("不记的那一下不进假服务的名单", listOf<ProfileRepository.PersonItem>(), s.fakeMemorySnapshot())
        assertEquals("合成会话不碰真接口", 0, f.calls)
        // 不记的那一下之后合成会话重读：以假服务的名单为准（本地那一下撤掉）
        s.load("tok", synthetic = true)
        assertEquals(listOf<Long>(), s.rows().map { it.userId })
    }

    // ── 接线（源码锁）──

    @Test
    fun `K15 主页 安全与隐私页 黑名单页 路由 样本页`() {
        val main = src("MainActivity.kt")
        assertEquals("store 只有导航图之外的一份", 1, Regex("BlacklistStore\\(").findAll(main).count())
        assertEquals(1, Regex("LaunchedEffect\\(joinSession\\) \\{ blacklist\\.reset\\(\\) \\}").findAll(main).count())
        assertEquals("黑名单页的路由", 1, Regex("composable\\(\"blacklist\"\\)").findAll(main).count())
        assertTrue("主页：按钮交给页面画", main.contains("block = if (blockShown) io.github.deserthouse.sdgun.feature.profile.BlockControl("))
        assertTrue("主页：名单第一次用到时取一次", main.contains("blacklist.ensureLoaded(userToken, blockSynthetic)"))
        assertTrue("主页：画不画的条件走逻辑", main.contains("BlacklistLogic.showsButton("))
        assertTrue("主页：点了走逻辑", main.contains("BlacklistLogic.tap("))
        for (d in listOf("BlockAddDialog(", "BlockRemoveDialog(")) {
            assertEquals("$d 在路由里用了", 1, Regex(Regex.escape("io.github.deserthouse.sdgun.feature.profile.$d")).findAll(main).count())
        }
        assertEquals("待核对的对话框主页与名单页各一处", 2, Regex(Regex.escape("io.github.deserthouse.sdgun.feature.profile.BlockVerifyDialog(")).findAll(main).count())
        assertTrue("黑名单页：每次进来重取", main.contains("LaunchedEffect(blToken, blProfileFake, blMutationFake) { blReload() }"))
        assertTrue("黑名单页：核对 = 重读", main.contains("onReread = { blVerify = null; blReload() }"))
        assertTrue("主页：核对 = 重读", main.contains("onReread = { blockVerify = false; blacklist.load(userToken, blockSynthetic) }"))
        assertTrue("安全与隐私页的入口", main.contains("onOpenBlacklist = { navController.navigate(\"blacklist\") }"))
        assertTrue("黑名单页上的名字点进用户主页", main.contains("onOpenUser = { id -> navController.navigate(\"user/\$id\") }"))
        assertTrue("写经导航图级的网关", main.contains("blacklist.remove(row.userId, blToken, mutGateway"))

        val people = src("feature/profile/PeoplePages.kt")
        assertTrue("主页的参数", people.contains("block: BlockControl? = null,"))
        assertEquals("主页的按钮只有一处画", 1, Regex("UserBlockButtons\\(").findAll(people).count())
        assertTrue("在关注那一项里", people.indexOf("item(key = \"follow\")") < people.indexOf("UserBlockButtons("))

        val sec = src("feature/account/SecurityPage.kt")
        assertTrue(sec.contains("onOpenBlacklist: (() -> Unit)? = null,"))
        assertEquals(1, Regex("security_blacklist_row").findAll(sec).count())
        assertTrue("入口在改密那一行的后面", sec.indexOf("security_password_row") < sec.indexOf("security_blacklist_row"))

        val sample = src("feature/debug/SamplePage.kt")
        assertTrue("主页头部的五种（标记是 sample_user_block_ 加序号）", sample.contains("\"sample_user_block_\$index\""))
        assertTrue(sample.contains("\"sample_blacklist_row_0\""))
        assertTrue(sample.contains("sample_blacklist_empty"))

        val page = src("feature/profile/Blacklist.kt")
        for (tag in listOf("user_block_button", "user_block_status", "blacklist_row_", "blacklist_remove_", "blacklist_row_status",
                           "blacklist_notice", "blacklist_stale", "block_add_confirm", "block_add_cancel",
                           "block_remove_confirm", "block_remove_cancel", "block_verify_confirm", "block_verify_cancel")) {
            assertTrue("页面上有 $tag", page.contains("\"$tag"))
        }
        // 对话里的原话只在逻辑里写一处（两处对话框、两页都取常量）；「确定」「取消」是通用词，别的对话框也在用，不数
        val all = listOf("feature/profile/Blacklist.kt", "MainActivity.kt", "feature/profile/PeoplePages.kt",
                         "feature/account/SecurityPage.kt", "feature/debug/SamplePage.kt").joinToString("\n") { src(it) }
        for (sentence in listOf(BlacklistLogic.ADD_TEXT, BlacklistLogic.REMOVE_TEXT, BlacklistLogic.ADD_CONFIRM,
                                 BlacklistLogic.EMPTY_TEXT, BlacklistLogic.FAILED_TEXT)) {
            assertEquals("「$sentence」只写一处", 1, Regex(Regex.escape("\"$sentence\"")).findAll(all).count())
        }
        // 老的那一处结果待确认的对话框（个人页的关注）照旧在，不是被改掉的
        assertEquals(1, Regex("上次关注请求超时，结果未知").findAll(main).count())
    }

    @Test
    fun `K16 端点与假服务的留痕`() {
        assertEquals("POST", MutationKind.BLOCK_ADD.defaultMethod)
        assertEquals("POST", MutationKind.BLOCK_REMOVE.defaultMethod)
        val mutation = src("core/mutation/Mutation.kt")
        // 留痕排除的只有改密的两个种类（参数里有手机号、验证码、密码的密文）；拉黑的两个不排除
        assertTrue(mutation.contains("if (request.kind == MutationKind.PASSWORD_CODE_REQUEST || request.kind == MutationKind.PASSWORD_CHANGE) return"))
        assertEquals("只排除两个种类", 2, Regex("request\\.kind == MutationKind\\.\\w+").findAll(mutation).count())
        // traceFakeRequest 对拉黑的请求走到写日志那一步（JVM 里 android.util.Log 不在，包着 runCatching，不抛）
        traceFakeRequest(MutationRequest(MutationKind.BLOCK_ADD, mapOf("black_id" to "47"), "tok"))
        val repo = src("data/repository/ProfileRepository.kt")
        assertTrue(repo.contains("get(\"\$BLACKS?p=\$page&step=\$step\", token)"))
        assertTrue(repo.contains("const val BLACKS = \"https://mag1.sdgun.net/mag/user/v1/User/blacks\""))
    }
}
