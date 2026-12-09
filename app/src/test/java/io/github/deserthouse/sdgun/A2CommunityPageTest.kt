package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.data.repository.BoardBrief
import io.github.deserthouse.sdgun.data.repository.BoardDetailStore
import io.github.deserthouse.sdgun.data.repository.BoardListRepository
import io.github.deserthouse.sdgun.data.repository.BoardRepository
import io.github.deserthouse.sdgun.feature.community.boardSecondLine
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 批 A2 组六（社区页的「我的板块」与简介 / 统计，docs/official_gap_audit_2026-11-30.md §十五 A-16）的纯逻辑：
 * 板块详情里的简介、板块行第二行的文字、已加入集合、页首那一组的来源、逐个板块取详情的缓存与并发合并。
 * 真实账号下的行形态没有重新探（2026-12-08 登录被站方拒绝，没有重试）；这里按 2026-10-21 的采样与接口测绘写。
 */
private fun detail(des: String? = null, today: String? = null, threads: String? = null) =
    BoardBrief(des, today, threads)

class A2CommunityPageTest {

    private fun board(fid: Long, circleId: Long = fid * 10, name: String = "板块$fid", desc: String? = null,
                      joined: Boolean = false) = BoardRepository.Board(
        circleId = circleId, fid = fid, name = name, iconUrl = null, description = desc, postToday = null, isJoined = joined,
    )

    private fun groups(vararg boards: BoardRepository.Board) =
        listOf(BoardRepository.Group(1, "组一", boards.take(2)), BoardRepository.Group(2, "组二", boards.drop(2)))

    // ── 解析 ──

    @Test
    fun `the board description is read from the detail answer`() {
        val meta = BoardListRepository.parseBoardMeta(
            """{"success":true,"data":{"fid":39,"name":"站务公告","des":"本板块仅管理员可发帖","post_today":"54","thread":"66","post":"61899"}}""",
        )!!
        assertEquals("本板块仅管理员可发帖", meta.description)
        assertEquals("54", meta.postToday)
        assertEquals("66", meta.threadCount)
        // 没有简介、不是对象：都不崩
        assertNull(BoardListRepository.parseBoardMeta("""{"success":true,"data":{"fid":1,"name":"a"}}""")!!.description)
        assertNull(BoardListRepository.parseBoardMeta("""{"success":true,"data":{"fid":1,"name":"a","des":"   "}}""")!!.description)
    }

    @Test
    fun `the detail answer becomes the brief, and a bad answer means not fetched`() {
        val b = BoardDetailStore.parseBrief(
            """{"success":true,"data":{"fid":153,"name":"卫星区","des":"","post_today":"371","thread":"8556","post":"663648"}}""",
        )!!
        assertNull(b.description)
        assertEquals("371", b.postToday)
        assertEquals("8556", b.threadCount)
        // 没取到 = null（与「取到了但没有简介」分开）：服务端回失败、不是 JSON、HTML 错误页、没有 data
        assertNull(BoardDetailStore.parseBrief("""{"success":false,"code":1001,"msg":"尚未登录"}"""))
        assertNull(BoardDetailStore.parseBrief("<html>503</html>"))
        assertNull(BoardDetailStore.parseBrief(""))
        assertNull(BoardDetailStore.parseBrief("""{"success":true}"""))
        assertNull(BoardDetailStore.parseBrief("[]"))
        // 「我的板块」接口同口径
        assertNull(BoardRepository.parseMyCirclesResult("""{"success":false,"code":1001,"msg":"token 失效"}"""))
        assertNull(BoardRepository.parseMyCirclesResult("<html>"))
        // 合法的空表还是空表（游客实测就是这一种）
        assertEquals(emptyList<BoardRepository.Board>(), BoardRepository.parseMyCirclesResult("""{"success":true,"code":100,"list":[]}"""))
    }

    // ── 板块行第二行 ──

    @Test
    fun `the second line shows the description, or today and threads when there is none`() {
        assertEquals("本板块仅管理员可发帖", boardSecondLine(board(39), detail("本板块仅管理员可发帖", "54", "66")))
        assertEquals("今日 371 · 主题 8556", boardSecondLine(board(153), detail(today = "371", threads = "8556")))
        // 详情还没到：用树里的（游客的树这两项都是空的 → 空行，不编数字）
        assertEquals("", boardSecondLine(board(153), null))
        assertEquals("树里的简介", boardSecondLine(board(153, desc = "树里的简介"), null))
        // 详情到了、里面没有简介，而树里有：显示树里的简介
        assertEquals("树里的简介", boardSecondLine(board(153, desc = "树里的简介"), detail(today = "3")))
        // 只有其中一项
        assertEquals("主题 12", boardSecondLine(board(1), detail(threads = "12")))
        assertEquals("今日 0", boardSecondLine(board(1), detail(today = "0")))
        assertEquals("", boardSecondLine(board(1), detail("  ", "", "")))
    }

    // ── 已加入集合与页首那一组 ──

    @Test
    fun `joined boards are the ones marked in the tree plus the ones in my list`() {
        val a = board(153, joined = true)
        val b = board(176)
        val c = board(54)
        val g = groups(a, b, c)
        // 只有树里标了的
        assertEquals(setOf(153L), BoardRepository.joinedFids(null, g))
        // 「我的板块」里还有 b（行里带着板块编号）
        assertEquals(setOf(153L, 176L), BoardRepository.joinedFids(listOf(b.copy(isJoined = true)), g))
        // 游客（没取）与登录了但一个都没加入（空表）是两回事，这里都只算树里的
        assertEquals(setOf(153L), BoardRepository.joinedFids(emptyList(), g))
    }

    @Test
    fun `each row of my list is matched to a board it can open`() {
        val inTree = board(153, 162)
        val other = board(176, 185)
        val g = groups(inTree, other)
        val rows = listOf(
            // 行里带板块编号
            inTree.copy(isJoined = true),
            // 行里没带板块编号，只有圈子编号：按圈子编号在树里找
            BoardRepository.Board(circleId = 185, fid = 0, name = other.name, iconUrl = null, description = null, postToday = null, isJoined = true),
            // 对不上的行：丢掉
            BoardRepository.Board(circleId = 999, fid = 0, name = "无名", iconUrl = null, description = null, postToday = null, isJoined = true),
            // 重复的板块只留一个
            inTree.copy(isJoined = true),
        )
        val out = BoardRepository.resolveMyBoards(rows, g)
        assertEquals(listOf(153L, 176L), out.map { it.fid })
        // 对上树的那一块用的是树里的图标地址
        assertEquals(inTree.iconUrl, out[0].iconUrl)
    }

    @Test
    fun `the strip shows my list, and falls back to the boards marked in the tree`() {
        val a = board(153, joined = true)
        val b = board(176)
        val c = board(54, joined = true)
        val g = groups(a, b, c)
        // 接口取不到（null）：退到树里标着已加入的
        assertEquals(listOf(153L, 54L), BoardRepository.stripBoards(null, g).map { it.fid })
        // 接口回空表：也退到树里的（否则页首写「还没有加入」，下面的行却标着「已加入」）
        assertEquals(listOf(153L, 54L), BoardRepository.stripBoards(emptyList(), g).map { it.fid })
        // 接口有行：以行为准
        assertEquals(listOf(176L), BoardRepository.stripBoards(listOf(b.copy(isJoined = true)), g).map { it.fid })
        // 都没有：空表（页面写「还没有加入的板块」）
        assertTrue(BoardRepository.stripBoards(emptyList(), groups(board(1), board(2))).isEmpty())
    }

    // ── 逐个板块取详情：缓存、并发合并、失败后再试 ──

    /** 等条件成立（最多 5 秒）。取数跑在自己的 IO 线程上，测试线程这边用轮询等它，不靠固定延时 */
    private suspend fun awaitCond(cond: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!cond() && System.currentTimeMillis() - t0 < 5000) delay(10)
    }

    /** 每个板块一道闸：取数的协程停在闸上，测试决定什么时候放行 */
    private class Gates {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        private val gates = java.util.Collections.synchronizedMap(HashMap<Long, CompletableDeferred<Unit>>())
        val fetch: suspend (Long) -> BoardBrief? = { f ->
            calls.incrementAndGet()
            gates.getOrPut(f) { CompletableDeferred() }.await()
            detail("简介$f")
        }
        fun open(f: Long) = gates.getValue(f).complete(Unit)
    }

    @Test
    fun `callers for the same board share one request`() = runBlocking {
        val g = Gates()
        val store = BoardDetailStore()
        val a = async(start = CoroutineStart.UNDISPATCHED) { store.get(153, fetch = g.fetch) }
        val b = async(start = CoroutineStart.UNDISPATCHED) { store.get(153, fetch = g.fetch) }
        awaitCond { g.calls.get() == 1 }          // 在途的取数发出去了
        assertEquals(1, g.calls.get())            // 两个调用方，一个请求
        // 第三个调用方：等的还是同一个在途的，不再发
        val c = async(start = CoroutineStart.UNDISPATCHED) { store.get(153, fetch = g.fetch) }
        delay(300)
        assertEquals(1, g.calls.get())
        g.open(153)
        assertEquals(detail("简介153"), a.await())
        assertEquals(detail("简介153"), b.await())
        assertEquals(detail("简介153"), c.await())
        // 到手之后十分钟内：直接用缓存
        assertEquals(detail("简介153"), store.get(153, fetch = g.fetch))
        assertEquals(1, g.calls.get())
    }

    @Test
    fun `different boards are fetched on their own - one does not wait for another`() = runBlocking {
        val g = Gates()
        val store = BoardDetailStore()
        val a = async(start = CoroutineStart.UNDISPATCHED) { store.get(153, fetch = g.fetch) }
        val b = async(start = CoroutineStart.UNDISPATCHED) { store.get(176, fetch = g.fetch) }
        awaitCond { g.calls.get() == 2 }
        g.open(176)
        assertEquals(detail("简介176"), b.await())   // 153 还堵着，176 照样回来
        g.open(153)
        assertEquals(detail("简介153"), a.await())
    }

    @Test
    fun `a board is not asked again within ten minutes, and is asked again after`() = runBlocking {
        var now = 1_000_000L
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val store = BoardDetailStore()
        val fetch: suspend (Long) -> BoardBrief? = { calls.incrementAndGet(); detail("简介") }
        assertEquals(detail("简介"), store.get(153, { now }, fetch))
        now += 9 * 60_000L
        assertEquals(detail("简介"), store.get(153, { now }, fetch))
        assertEquals(1, calls.get())
        now += 60_000L + 1
        assertEquals(detail("简介"), store.get(153, { now }, fetch))
        assertEquals(2, calls.get())
    }

    @Test
    fun `a failed board is tried once more right away`() = runBlocking {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val store = BoardDetailStore()
        val out = store.get(153) { if (calls.incrementAndGet() == 1) null else detail("第二次到了") }
        assertEquals(detail("第二次到了"), out)
        assertEquals(2, calls.get())
    }

    @Test
    fun `a board that fails twice is not asked again for a minute, then tried again`() = runBlocking {
        var now = 1_000_000L
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val store = BoardDetailStore()
        val fetch: suspend (Long) -> BoardBrief? = { calls.incrementAndGet(); null }
        assertNull(store.get(153, { now }, fetch))
        assertEquals(2, calls.get())
        // 一分钟内（来回滚动，同一行重新组合）不再发
        now += 59_000L
        assertNull(store.get(153, { now }, fetch))
        assertEquals(2, calls.get())
        // 过了一分钟：再试（同样最多两次）
        now += 2_000L
        assertNull(store.get(153, { now }, fetch))
        assertEquals(4, calls.get())
    }

    @Test
    fun `a caller that goes away does not cancel the request another caller is waiting for`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val store = BoardDetailStore()
        val fetch: suspend (Long) -> BoardBrief? = { calls.incrementAndGet(); gate.await(); detail("简介") }
        val a = async(start = CoroutineStart.UNDISPATCHED) { store.get(153, fetch = fetch) }
        val b = async(start = CoroutineStart.UNDISPATCHED) { store.get(153, fetch = fetch) }
        awaitCond { calls.get() == 1 }
        a.cancel()
        delay(100)
        gate.complete(Unit)
        assertEquals(detail("简介"), b.await())
        assertEquals(1, calls.get())
    }
}
