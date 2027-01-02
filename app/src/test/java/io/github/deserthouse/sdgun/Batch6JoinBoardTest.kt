package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.MutationResult
import io.github.deserthouse.sdgun.core.model.MutationState
import io.github.deserthouse.sdgun.core.mutation.HttpMutationGateway
import io.github.deserthouse.sdgun.core.mutation.MutationGateway
import io.github.deserthouse.sdgun.core.mutation.MutationKind
import io.github.deserthouse.sdgun.core.mutation.MutationRawResponse
import io.github.deserthouse.sdgun.core.mutation.MutationRequest
import io.github.deserthouse.sdgun.core.mutation.MutationTransport
import io.github.deserthouse.sdgun.data.repository.BoardRepository
import io.github.deserthouse.sdgun.feature.community.BoardJoinLogic
import io.github.deserthouse.sdgun.feature.community.BoardJoinStore
import io.github.deserthouse.sdgun.feature.community.JoinWrite
import io.github.deserthouse.sdgun.feature.community.syntheticMyBoards
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * 批 6 ①（审查报告 §三十九 39.3 安卓一栏）：加入 / 退出板块。
 * - 请求：端点、方法、表单参数名与值（circle_id = 板块树节点的 id，不是 fid）；经 HttpMutationGateway 发出去的那一串也看一眼；
 * - 乐观 + 驳回回滚 + 结果未知锁住 + 不重发：BoardJoinStore 的真值表（假网关，零触网）；
 * - 重取回来以站方为准（reconcile 的代）；「我的板块」多一个 / 少一个、行上的标记跟着变（纯函数）；
 * - 接线：社区页 / 板块页两处的按钮、游客去登录页、样本页的面板接上说明。
 * 真实端点上的加入 / 退出没有试（写功能只对假服务测，用户在实际使用里测，AGENTS §二.1）。
 */
class Batch6JoinBoardTest {

    private fun board(fid: Long, circleId: Long, name: String, joined: Boolean = false) = BoardRepository.Board(
        circleId = circleId, fid = fid, name = name, iconUrl = null, description = null, postToday = null, isJoined = joined,
    )

    /** 「卫星区」fid=153、id=162 是实测的（A-12）；「NERF讨论」「玩具交易区」的编号是样本（玩具交易区在夹具里不带板块编号、靠圈子编号在树里找） */
    private val weixin = board(153, 162, "卫星区")
    private val nerf = board(47, 205, "NERF讨论")
    private val toy = board(160, 185, "玩具交易区")
    private val groups = listOf(BoardRepository.Group(1, "组一", listOf(weixin, nerf)), BoardRepository.Group(2, "组二", listOf(toy)))
    private val rows = listOf(weixin.copy(isJoined = true))

    private class RecordingTransport : MutationTransport {
        var post: Triple<String, String, String>? = null
        var getCalls = 0
        override fun post(url: String, form: String, userAgent: String) = MutationRawResponse(200, """{"success":true,"msg":"ok"}""").also { post = Triple(url, form, userAgent) }
        override fun get(url: String, userAgent: String): MutationRawResponse { getCalls++; return MutationRawResponse(200, "{}") }
    }

    private class Gateway(val result: suspend () -> MutationResult?) : MutationGateway {
        var seen: MutationRequest? = null
        var calls = 0
        override suspend fun execute(request: MutationRequest): MutationResult {
            calls++; seen = request
            return result() ?: throw IllegalStateException("no result")
        }
    }

    /** 同步跑完的 store：网关不挂起的话，toggle 返回时结果已经落定 */
    private fun store(gateway: MutationGateway, current: () -> Boolean = { true }) = BoardJoinStore(
        CoroutineScope(Dispatchers.Unconfined), epochCap = { 7 }, epochCurrent = { current() },
    ).also { it.tree = groups; it.rows = rows }

    private fun src(rel: String) = File("src/main/java/io/github/deserthouse/sdgun/$rel").readText()

    // ── 请求 ──

    @Test
    fun `J1 加入与退出各一个端点 POST 表单 circle_id 是树节点的编号不是 fid`() {
        val join = BoardJoinLogic.request(true, 162, "tok")!!
        val leave = BoardJoinLogic.request(false, 162, "tok")!!
        assertEquals(MutationKind.BOARD_JOIN, join.kind)
        assertEquals("https://mag1.sdgun.net/mag/circle/v1/show/circleAttention", join.kind.url)
        assertEquals(MutationKind.BOARD_LEAVE, leave.kind)
        // 官方就是这个拼写
        assertEquals("https://mag1.sdgun.net/mag/circle/v1/show/circleCancleAttention", leave.kind.url)
        assertEquals("POST", join.method); assertEquals("POST", leave.method)
        assertEquals(mapOf("circle_id" to "162"), join.params)
        assertEquals(mapOf("circle_id" to "162"), leave.params)
        assertEquals("tok", join.token)
        // 编号从树里按 fid 取：「卫星区」fid=153 对应 id=162——发出去的是 162，不是 153
        assertEquals(162L, BoardRepository.circleIdFor(groups, 153))
        val byFid = BoardJoinLogic.request(true, BoardRepository.circleIdFor(groups, 153)!!, "tok")!!
        assertEquals("162", byFid.params["circle_id"])
        assertFalse("153".contentEquals(byFid.params["circle_id"]))
    }

    @Test
    fun `J1b 拿不到编号就不发 树里没有板块编号的板块加入不了`() {
        assertNull(BoardJoinLogic.request(true, 0, "tok"))
        assertNull(BoardJoinLogic.request(true, -5, "tok"))
        assertNull(BoardRepository.circleIdFor(groups, 999))
        // 板块编号 0（夹具里玩具交易区那一行故意不带的那个）：按 0 找不到
        assertNull(BoardRepository.circleIdFor(groups, 0))
    }

    @Test
    fun `J1c 经真网关发出去的是 POST 地址对 表单只有 circle_id`() {
        val t = RecordingTransport()
        runBlocking {
            HttpMutationGateway(t).execute(BoardJoinLogic.request(false, 162, "tok")!!)
        }
        val (url, form, _) = t.post!!
        assertEquals("https://mag1.sdgun.net/mag/circle/v1/show/circleCancleAttention", url)
        assertEquals("circle_id=162", form)
        assertEquals("不是 GET", 0, t.getCalls)
    }

    // ── 真值表 ──

    @Test
    fun `J2 一次写的结果落定之后的样子`() {
        // 确认：乐观的样子留着（等重取回来以站方为准），要重取
        for (target in listOf(true, false)) {
            val ok = BoardJoinLogic.after(target, MutationState.Confirmed(null))
            assertEquals(target, ok.override); assertEquals(JoinWrite.Idle, ok.write); assertTrue(ok.refetch)
            // 结果未知：乐观的样子留着、锁住、不重取、不重发
            val unknown = BoardJoinLogic.after(target, MutationState.OutcomeUnknown)
            assertEquals(target, unknown.override); assertEquals(JoinWrite.Verify(target), unknown.write); assertFalse(unknown.refetch)
            // 驳回：撤掉、写理由、不重取
            val no = BoardJoinLogic.after(target, MutationState.Rejected("权限不足"))
            assertNull(no.override); assertEquals(JoinWrite.Rejected(target, "权限不足"), no.write); assertFalse(no.refetch)
            // 登录代际变了：什么都不留
            val gone = BoardJoinLogic.after(target, MutationState.Draft)
            assertNull(gone.override); assertEquals(JoinWrite.Idle, gone.write); assertFalse(gone.refetch)
        }
        for (bad in listOf(MutationState.Submitting, MutationState.Validating)) {
            try { BoardJoinLogic.after(true, bad); fail("在途不是结果") } catch (e: IllegalStateException) { }
        }
    }

    @Test
    fun `J3 按钮上的字与点了做什么`() {
        assertEquals("+ 加入", BoardJoinLogic.label(false, JoinWrite.Idle))
        assertEquals("已加入", BoardJoinLogic.label(true, JoinWrite.Idle))
        assertEquals("…", BoardJoinLogic.label(true, JoinWrite.Submitting))
        assertEquals("…", BoardJoinLogic.label(false, JoinWrite.Submitting))
        assertEquals("待核对", BoardJoinLogic.label(true, JoinWrite.Verify(true)))
        // 驳回之后按站方的状态写
        assertEquals("+ 加入", BoardJoinLogic.label(false, JoinWrite.Rejected(true, "x")))
        assertEquals("已加入", BoardJoinLogic.label(true, JoinWrite.Rejected(false, "x")))
        assertEquals(BoardJoinLogic.Tap.TOGGLE, BoardJoinLogic.tap(JoinWrite.Idle))
        assertEquals(BoardJoinLogic.Tap.TOGGLE, BoardJoinLogic.tap(JoinWrite.Rejected(true, "x")))
        assertEquals(BoardJoinLogic.Tap.NONE, BoardJoinLogic.tap(JoinWrite.Submitting))
        assertEquals(BoardJoinLogic.Tap.VERIFY, BoardJoinLogic.tap(JoinWrite.Verify(false)))
        assertEquals("没加入成：权限不足", BoardJoinLogic.failText(JoinWrite.Rejected(true, "权限不足")))
        assertEquals("没退出成：权限不足", BoardJoinLogic.failText(JoinWrite.Rejected(false, "权限不足")))
        assertTrue(BoardJoinLogic.verifyText(JoinWrite.Verify(true)).startsWith("上次加入请求"))
        assertTrue(BoardJoinLogic.verifyText(JoinWrite.Verify(false)).startsWith("上次退出请求"))
        assertTrue(BoardJoinLogic.displayJoined(serverJoined = false, override = true))
        assertFalse(BoardJoinLogic.displayJoined(serverJoined = true, override = false))
        assertTrue(BoardJoinLogic.displayJoined(serverJoined = true, override = null))
    }

    // ── store ──

    @Test
    fun `J4 加入 没加入的板块点了 先换样子 发 BOARD_JOIN 确认后要重取`() {
        val g = Gateway { MutationResult.Confirmed("ok") }
        val s = store(g)
        assertFalse(s.displayJoined(47))
        assertTrue(s.toggle(47, "tok", g))
        assertEquals(MutationKind.BOARD_JOIN, g.seen!!.kind)
        assertEquals(mapOf("circle_id" to "205"), g.seen!!.params)
        assertEquals("tok", g.seen!!.token)
        assertEquals(JoinWrite.Idle, s.write(47))
        assertTrue(s.displayJoined(47))
        assertEquals("确认之后「我的板块」要重取", 1, s.refreshTick)
        // 页首多一个（树里的那一行）、行上标已加入
        val ov = s.overridesSnapshot()
        assertTrue(47L in BoardRepository.effectiveJoinedFids(rows, groups, ov))
        val mine = BoardRepository.myBoardsWith(rows, groups, ov)
        assertEquals(listOf("卫星区", "NERF讨论"), mine.map { it.name })
    }

    @Test
    fun `J5 退出 已加入的板块点了 发 BOARD_LEAVE 确认后页首少一个`() {
        val g = Gateway { MutationResult.Confirmed("ok") }
        val s = store(g)
        assertTrue(s.displayJoined(153))
        assertTrue(s.toggle(153, "tok", g))
        assertEquals(MutationKind.BOARD_LEAVE, g.seen!!.kind)
        assertEquals(mapOf("circle_id" to "162"), g.seen!!.params)
        assertFalse(s.displayJoined(153))
        assertEquals(1, s.refreshTick)
        assertFalse(153L in BoardRepository.effectiveJoinedFids(rows, groups, s.overridesSnapshot()))
        assertEquals(emptyList<BoardRepository.Board>(), BoardRepository.myBoardsWith(rows, groups, s.overridesSnapshot()))
    }

    @Test
    fun `J6 驳回 撤回乐观的样子 写理由 不重取 再点一次是重发同一个方向`() {
        val g = Gateway { MutationResult.Rejected(403, "权限不足") }
        val s = store(g)
        assertTrue(s.toggle(47, "tok", g))
        assertEquals(JoinWrite.Rejected(true, "权限不足"), s.write(47))
        assertFalse("撤回了", s.displayJoined(47))
        assertNull(s.overrideOf(47))
        assertEquals(0, s.refreshTick)
        assertTrue("驳回之后再点 = 再发一次加入", s.toggle(47, "tok", g))
        assertEquals(MutationKind.BOARD_JOIN, g.seen!!.kind)
        assertEquals(2, g.calls)
    }

    @Test
    fun `J18 加入确认了 重取还没回来 这时退出被驳回 仍显示已加入`() {
        // 批 6 ② 做帖子页关注时看出来的：驳回撤掉覆盖会退回站方上次读到的旧样子（重取没回来 / 没取到时它还是旧的）
        val g = Gateway { MutationResult.Confirmed("ok") }
        val s = store(g)
        assertFalse(s.displayJoined(47))
        assertTrue(s.toggle(47, "tok", g))                 // 加入，确认了
        assertTrue(s.displayJoined(47))                    // 重取还没回来：靠覆盖显示
        assertTrue(s.toggle(47, "tok", Gateway { MutationResult.Rejected(403, "权限不足") }))  // 退出，驳回
        assertEquals(JoinWrite.Rejected(false, "权限不足"), s.write(47))
        assertTrue("点之前的样子是已加入——留着", s.displayJoined(47))
        assertEquals(true, s.overrideOf(47))
    }

    @Test
    fun `J7 结果未知 乐观的样子留着 锁住 不重发 不重取 核对靠重取`() {
        val g = Gateway { MutationResult.OutcomeUnknown }
        val s = store(g)
        assertTrue(s.toggle(47, "tok", g))
        assertEquals(JoinWrite.Verify(true), s.write(47))
        assertTrue("乐观的样子留着", s.displayJoined(47))
        assertEquals(0, s.refreshTick)
        assertEquals(BoardJoinLogic.Tap.VERIFY, BoardJoinLogic.tap(s.write(47)))
        assertFalse("锁住：再点不发", s.toggle(47, "tok", g))
        assertEquals(1, g.calls)
        // 别的板块不受影响：已加入的卫星区点了是退出，落进同一张表
        assertTrue(s.toggle(153, "tok", g))
        assertEquals(JoinWrite.Verify(false), s.write(153))
        assertEquals(2, g.calls)
        // 核对 = 重取一次：站方回的行里只有卫星区 → 以站方为准，两把锁都解开、样子跟着站方
        s.reconcile(rows, s.gen)
        assertEquals(JoinWrite.Idle, s.write(47)); assertEquals(JoinWrite.Idle, s.write(153))
        assertFalse(s.displayJoined(47)); assertTrue(s.displayJoined(153))
        assertEquals("不重发", 2, g.calls)
        // 解开之后可以再点
        assertTrue(s.toggle(47, "tok", g))
        assertEquals(3, g.calls)
    }

    @Test
    fun `J8 在途 再点不发 树里没有的板块不发 拿不到编号不发`() {
        val pending = CompletableDeferred<MutationResult>()
        val g = Gateway { pending.await() }
        val s = store(g)
        assertTrue(s.toggle(47, "tok", g))
        assertEquals(JoinWrite.Submitting, s.write(47))
        assertEquals(BoardJoinLogic.Tap.NONE, BoardJoinLogic.tap(s.write(47)))
        assertFalse("在途：再点不发", s.toggle(47, "tok", g))
        assertEquals(1, g.calls)
        // 树里没有的板块（编号 0、编号 999）：拿不到编号，不发、不改样子
        assertFalse(s.toggle(0, "tok", g))
        assertFalse(s.toggle(999, "tok", g))
        assertEquals(1, g.calls)
        assertEquals(JoinWrite.Idle, s.write(0)); assertEquals(JoinWrite.Idle, s.write(999))
        // 落定之后才能再点
        pending.complete(MutationResult.Confirmed("ok"))
        assertEquals(JoinWrite.Idle, s.write(47))
        assertTrue(s.toggle(47, "tok", g))
        assertEquals(2, g.calls)
    }

    @Test
    fun `J9 重取回来以站方为准 只认这一趟开跑之前落定的`() {
        val g = Gateway { MutationResult.Confirmed("ok") }
        val s = store(g)
        val beforeJoin = s.gen
        assertTrue(s.toggle(47, "tok", g))
        assertTrue(s.displayJoined(47))
        // 这一趟在写之前就开跑了（取回来的是旧数据）：不能把刚确认的覆盖冲掉
        s.reconcile(rows, beforeJoin)
        assertTrue(s.displayJoined(47))
        assertEquals("待确认的覆盖还在", mapOf(47L to true), s.overridesSnapshot())
        // 写之后开跑的那一趟回来了（站方的行里还没有它——站方最终会有的，这里只验「以站方为准」）：撤掉
        s.reconcile(rows, s.gen)
        assertFalse(s.displayJoined(47))
        assertEquals(emptyMap<Long, Boolean>(), s.overridesSnapshot())
        // 没取到（null）什么都不动
        assertTrue(s.toggle(153, "tok", g))
        s.reconcile(null, s.gen)
        assertFalse(s.displayJoined(153))
    }

    @Test
    fun `J10 登录代际变了的结果丢弃 本地什么都不留`() {
        var current = true
        val g = Gateway { MutationResult.Confirmed("ok") }
        val s = store(g) { current }
        current = false
        assertTrue(s.toggle(47, "tok", g))
        assertEquals(JoinWrite.Idle, s.write(47))
        assertNull(s.overrideOf(47))
        assertFalse(s.displayJoined(47))
        assertEquals(0, s.refreshTick)
    }

    @Test
    fun `J11 换号 登出 清空并重取`() {
        val g = Gateway { MutationResult.Confirmed("ok") }
        val s = store(g)
        s.settleRows(null)
        assertTrue("取不到也算落定", s.rowsSettled)
        assertTrue(s.toggle(47, "tok", g))
        val tick = s.refreshTick
        s.reset()
        assertEquals(emptyMap<Long, Boolean>(), s.overridesSnapshot())
        assertEquals(JoinWrite.Idle, s.write(47))
        assertNull(s.rows)
        assertFalse("换号之后「我的板块」要重取：回到没落定", s.rowsSettled)
        assertEquals(tick + 1, s.refreshTick)
    }

    @Test
    fun `J12 已加入集合与页首那一组叠上本地的覆盖 纯函数`() {
        val base = BoardRepository.joinedFids(rows, groups)
        assertEquals(setOf(153L), base)
        assertEquals(setOf(153L), BoardRepository.effectiveJoinedFids(rows, groups, emptyMap()))
        assertEquals(setOf(153L, 47L), BoardRepository.effectiveJoinedFids(rows, groups, mapOf(47L to true)))
        assertEquals(emptySet<Long>(), BoardRepository.effectiveJoinedFids(rows, groups, mapOf(153L to false)))
        // 页首：以行（卫 星区）为准，加入 NERF 多一个（树里的那一行），退掉卫星区就空
        val mine = BoardRepository.myBoardsWith(rows, groups, mapOf(47L to true))
        assertEquals(listOf(153L, 47L), mine.map { it.fid })
        assertEquals("树里的图标地址是全的（样本里没有地址，至少要是树里的那一行）", groups[0].boards[1], mine[1])
        assertEquals(emptyList<BoardRepository.Board>(), BoardRepository.myBoardsWith(rows, groups, mapOf(153L to false)))
        // 没有行（空表）时原来退到树里标了已加入的板块：退掉的不留
        val flagged = groups.map { grp -> grp.copy(boards = grp.boards.map { if (it.fid == 47L) it.copy(isJoined = true) else it }) }
        assertEquals(listOf(47L), BoardRepository.myBoardsWith(emptyList(), flagged, emptyMap()).map { it.fid })
        assertEquals(emptyList<BoardRepository.Board>(), BoardRepository.myBoardsWith(emptyList(), flagged, mapOf(47L to false)))
    }

    @Test
    fun `J12b 合成会话的夹具叠上本地的加入 退出`() {
        // 夹具两行：卫星区（带板块编号）、玩具交易区（不带板块编号，按圈子编号在树里找）
        assertEquals(listOf("卫星区", "玩具交易区"), syntheticMyBoards(emptyMap(), groups).map { it.name })
        assertEquals(listOf("卫星区", "玩具交易区", "NERF讨论"), syntheticMyBoards(mapOf(47L to true), groups).map { it.name })
        assertEquals(listOf("玩具交易区"), syntheticMyBoards(mapOf(153L to false), groups).map { it.name })
        // 没有树：夹具里带板块编号的那一行照旧在；不带的那一行找不到、本地加入的也没有名字——都不列
        assertEquals(listOf("卫星区"), syntheticMyBoards(mapOf(47L to true), emptyList()).map { it.name })
    }

    // ── 接线（源码锁：钉的是调用了什么，条件对不对在上面各条的真值表里）──

    @Test
    fun `J13 两个路由都读同一份 store 重取回来都 reconcile 换号清空`() {
        val main = src("MainActivity.kt")
        assertEquals("store 只有一份", 1, Regex("BoardJoinStore\\(").findAll(main).count())
        assertTrue(main.contains("LaunchedEffect(joinSession) { joinStore.reset() }"))
        assertEquals("两个路由各一趟", 2, Regex("joinStore\\.reconcile\\(rows, forGen\\)").findAll(main).count())
        assertEquals(2, Regex("val forGen = joinStore\\.gen").findAll(main).count())
        assertTrue("两个路由的取都以 refreshTick 为键", main.contains("LaunchedEffect(myToken, profileFake, treeTick, joinStore.refreshTick) {"))
        assertTrue(main.contains("LaunchedEffect(fid, postToken, joinProfileFake, joinStore.refreshTick) {"))
        assertTrue(main.contains("myBoards = joinStore.rows,"))
        assertTrue(main.contains("join = joinStore,"))
        assertTrue(main.contains("onJoinToggle = { fid -> joinToggle(fid) },"))
        assertTrue(main.contains("onJoinVerify = { fid -> joinVerifyFid = fid },"))
        assertTrue("板块页的按钮：游客照画，拿不到编号不画", main.contains("join = if (postToken.isBlank() || joinCircleId != null) {"))
        assertTrue(main.contains("joined = joinStore.displayJoined(fid),"))
        // 合成会话的「我的板块」只从假服务记得的那一份叠出来，不叠在途的覆盖上（重取回来要以「站方」为准，
        // 叠了在途的覆盖就是拿自己当真值——结果未知的那一把锁解不开）
        assertEquals(2, Regex("""syntheticMyBoards\(joinStore\.fakeMemorySnapshot\(\), joinStore\.tree\)""").findAll(main).count())
        // 页首那一组要在列表的第一次组合里（2027-01-02 av30 在合成会话里抓到：行晚到、那一组被插到视口上方）：
        // 登录了而「我的板块」没落定 = 骨架；两个路由落定都走 settleRows
        assertTrue(main.contains("myBoardsPending = myToken.isNotBlank() && !joinStore.rowsSettled,"))
        assertEquals(2, Regex("""joinStore\.settleRows\(rows\)""").findAll(main).count())
        assertEquals("行不再直接赋值", 0, Regex("""joinStore\.rows = """).findAll(main).count())
        val community = src("feature/community/CommunityPage.kt")
        assertTrue(community.contains("else -> if (myBoardsPending) {"))
        val pendingBranch = community.substringAfter("else -> if (myBoardsPending) {").substringBefore("} else {")
        assertTrue("没落定时画的是骨架", pendingBranch.contains("SkeletonList("))
    }

    @Test
    fun `J14 游客点了去登录页不发请求 登录了才交给 store`() {
        val main = src("MainActivity.kt")
        val body = main.substringAfter("fun joinToggle(fid: Long) {").substringBefore("\n    }")
        assertTrue(body.contains("if (t.isBlank()) {"))
        assertTrue(body.contains("navController.navigate(\"login\")"))
        assertEquals("发请求只有这一处", 1, Regex("joinStore\\.toggle\\(").findAll(main).count())
        assertTrue(body.contains("joinStore.toggle(fid, t, mutGateway"))
        // 假服务模式才让 store 记（真实站点不用那一份）
        assertTrue(main.contains("""val joinFake = { BuildConfig.DEBUG && prefs.mutationFake.value != "off" }"""))
        assertTrue(main.contains("rememberFake = joinFake()"))
        // 先拦游客、后发请求：判空在发之前（反例：先发再去登录的写法里两句的次序是反的）
        assertTrue(body.indexOf("isBlank()") < body.indexOf("joinStore.toggle("))
        val wrong = "val t = prefs.apiToken.value\n        joinStore.toggle(fid, t, mutGateway)\n        if (t.isBlank()) { navController.navigate(\"login\"); return }"
        assertFalse(wrong.indexOf("isBlank()") < wrong.indexOf("joinStore.toggle("))
    }

    @Test
    fun `J15 两处按钮画的是同一个控件 驳回的理由各有地方写`() {
        val community = src("feature/community/CommunityPage.kt")
        assertTrue(community.contains("JoinButton(join.joined, join.write, join.onToggle, join.onVerify)"))
        assertTrue(community.contains("BoardJoinLogic.failText(rejected)"))
        val board = src("feature/community/BoardPage.kt")
        assertTrue("板块页：顶栏的动作位", board.contains("actions = {") && board.contains("JoinButton(join.joined, join.write, join.onToggle, join.onVerify)"))
        assertTrue(board.contains("BoardJoinLogic.failText(rejected)"))
        // 函数类型参数不在参数表的末尾（trailing lambda 是 onClick）
        val rowParams = community.substringAfter("internal fun BoardRowContent(").substringBefore(") {")
        assertTrue(rowParams.indexOf("join: JoinControl? = null") < rowParams.lastIndexOf("onClick"))
        val pageParams = community.substringAfter("fun CommunityPage(").substringBefore(") {")
        assertTrue(pageParams.indexOf("onJoinVerify") < pageParams.lastIndexOf("modifier"))
        // 原来的样子留着（样本页不传 join）：已加入的行写「已加入」，不用强调色
        assertTrue(community.contains("""} else if (joined) {"""))
        assertTrue(Regex("""Text\("已加入",\s*style = MaterialTheme\.typography\.\w+,\s*(?://[^\n]*\n\s*)?color = MaterialTheme\.colorScheme\.onSurfaceVariant""").containsMatchIn(community))
        // 待核对的对话框：核对 = 重取，没有「重发」
        val dialog = community.substringAfter("fun JoinVerifyDialog(").substringBefore("\n}\n")
        assertTrue(dialog.contains("onRefetch()"))
        assertFalse(dialog.contains("重发"))
    }

    @Test
    fun `J16 端点登记与样本页的面板`() {
        val mutation = src("core/mutation/Mutation.kt")
        assertTrue(mutation.contains("""BOARD_JOIN("https://mag1.sdgun.net/mag/circle/v1/show/circleAttention")"""))
        assertTrue(mutation.contains("""BOARD_LEAVE("https://mag1.sdgun.net/mag/circle/v1/show/circleCancleAttention")"""))
        assertEquals("POST", MutationKind.BOARD_JOIN.defaultMethod)
        assertEquals("POST", MutationKind.BOARD_LEAVE.defaultMethod)
        val sample = src("feature/debug/SamplePage.kt")
        val sheet = sample.substringAfter("FocusToolsSheet(").substringBefore("onDismiss")
        assertTrue("面板里官方独有的那一项出说明", sheet.contains("ModuleLinks.classify(link, false, name)") && sheet.contains("moduleNoteName = target.name"))
        assertTrue(sample.contains("FocusModuleNote(moduleNoteName!!) { moduleNoteName = null }"))
    }

    @Test
    fun `J17 假服务记得的那一份 确认才算做成 驳回与结果未知都不算`() {
        val ok = Gateway { MutationResult.Confirmed("ok") }
        val s = store(ok)
        assertTrue(s.toggle(47, "tok", ok, rememberFake = true))
        assertEquals(mapOf(47L to true), s.fakeMemorySnapshot())
        assertTrue(s.toggle(153, "tok", ok, rememberFake = true))
        assertEquals(mapOf(47L to true, 153L to false), s.fakeMemorySnapshot())
        // 确认之后重取回来：夹具叠着这一份，行里对得上（卫星区退出、NERF 加入）
        val rows = syntheticMyBoards(s.fakeMemorySnapshot() + s.overridesSnapshot(), groups)
        assertEquals(listOf("玩具交易区", "NERF讨论"), rows.map { it.name })
        // 驳回 / 结果未知：没做成
        val no = Gateway { MutationResult.Rejected(403, "x") }
        val s2 = store(no)
        s2.toggle(160, "tok", no, rememberFake = true)
        assertEquals(mapOf(160L to false), s2.fakeMemorySnapshot())
        val un = Gateway { MutationResult.OutcomeUnknown }
        val s3 = store(un)
        s3.toggle(47, "tok", un, rememberFake = true)
        assertEquals(mapOf(47L to false), s3.fakeMemorySnapshot())
        // 没让它记的那些不动它（真实站点不用这一份）
        val s4 = store(ok)
        s4.toggle(47, "tok", ok)
        assertEquals(emptyMap<Long, Boolean>(), s4.fakeMemorySnapshot())
    }
}
