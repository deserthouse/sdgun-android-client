package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.image.SdImages
import io.github.deserthouse.sdgun.core.model.PageVmStore
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.ChannelPage
import io.github.deserthouse.sdgun.data.repository.NewsItem
import io.github.deserthouse.sdgun.data.repository.NewsRepository
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.feature.feed.FocusChannel
import io.github.deserthouse.sdgun.feature.feed.FocusRepository
import io.github.deserthouse.sdgun.feature.feed.FocusViewModel
import io.github.deserthouse.sdgun.feature.thread.ThreadViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference

/**
 * 批 A1a（Codex 2026-12-01 审查 AND-01 / AND-02）：聚焦把服务失败当成空列表。
 * Codex 当时的四个探针在这里改成修复后应有的结果；网络回应是合成的，经 NewsRepository.fetchOverride 注入，
 * Repository、ViewModel、StateFlow 都是真的。接口形态取自 2026-12-03 实测：
 * 翻过末页 = `{"success":true,"list":[]}`；业务失败 = `{"success":false,"code":0,"msg":"…"}`。
 */
class FocusFailureStatesTest {
    private val lane = FocusChannel.TODAY_NEW

    /** 一页合法内容：编号 [ids]，每条都是论坛帖（type=2），作者编号 7 */
    private fun page(vararg ids: Long): String = """{"success":true,"cat_name":"晒照","list":[""" +
        ids.joinToString(",") {
            """{"id":$it,"title":"t$it","type":2,"type_value":"4475248","user_id":7,""" +
                """"link":"/mag/circle/v1/forum/threadViewPage?tid=4475248"}"""
        } + "]}"
    private val businessFailure = """{"success":false,"code":502,"msg":"temporarily unavailable"}"""
    private val realBusinessFailure = """{"success":false,"code":0,"msg":"cat_id不可为空"}"""
    private val legitEmpty = """{"success":true,"list":[]}"""

    private class Harness(context: kotlin.coroutines.CoroutineContext) {
        val response = AtomicReference<String?>()
        val calls = ConcurrentLinkedQueue<String>()
        val scope = CoroutineScope(context + Job())
        val vm = FocusViewModel(FocusRepository(), scope)

        init {
            NewsRepository.fetchOverride = { url ->
                calls.add(url)
                response.get()
            }
        }

        /** 设定这一次的回应、触发一个动作、等它的协程跑完 */
        suspend fun perform(body: String?, action: () -> Unit) {
            val scopeJob = scope.coroutineContext[Job]!!
            response.set(body)
            action()
            withTimeout(5_000) {
                scopeJob.children.toList().forEach { it.join() }
            }
        }

        fun requestedPages(): List<String> = calls.map { it.substringAfterLast("p=") }

        fun finish() {
            scope.cancel()
            NewsRepository.fetchOverride = null
        }
    }

    private fun probe(block: suspend Harness.() -> Unit) = runBlocking {
        val harness = Harness(coroutineContext)
        try {
            harness.block()
        } finally {
            harness.finish()
        }
    }

    private fun UiState<List<NewsItem>>.ids(): List<Long> = when (this) {
        is UiState.Data -> value.map(NewsItem::id)
        is UiState.Stale -> stale.map(NewsItem::id)
        else -> emptyList()
    }

    // ── AND-01：冷启动碰到失败 ──

    @Test
    fun `冷启动业务失败给可重试的错误页而不是暂无内容`() = probe {
        for (body in listOf(businessFailure, realBusinessFailure)) {
            perform(body) { vm.select(lane) }
            val s = vm.state(lane).value
            assertTrue("$body", s is UiState.RetryableError)
            assertFalse("不能说成暂无内容", s is UiState.Empty)
        }
    }

    @Test
    fun `冷启动碰到 HTML 错误页或缺 list 的回应也按失败处理`() = probe {
        for (body in listOf("<html>upstream error</html>", """{"success":true}""", "", "[1,2]")) {
            perform(body) { vm.select(lane) }
            assertTrue("$body", vm.state(lane).value is UiState.RetryableError)
        }
    }

    @Test
    fun `冷启动传输失败后重试取到第 1 页`() = probe {
        perform(null) { vm.select(lane) }
        assertTrue(vm.state(lane).value is UiState.RetryableError)
        perform(page(71)) { vm.load(lane) }
        assertEquals(listOf(71L), vm.state(lane).value.ids())
        assertEquals(listOf("1", "1"), requestedPages())
    }

    @Test
    fun `合法空页仍是空态`() = probe {
        perform(legitEmpty) { vm.select(lane) }
        assertEquals(UiState.Empty("该频道暂无内容"), vm.state(lane).value)
    }

    // ── AND-01：暖刷新与追加 ──

    @Test
    fun `暖刷新碰到业务失败或非法回应时原有卡片还在`() = probe {
        for (failureBody in listOf(businessFailure, "<html>upstream error</html>", """{"success":true}""")) {
            perform(page(71)) { vm.load(lane) }
            assertEquals(listOf(71L), vm.state(lane).value.ids())
            perform(failureBody) { vm.load(lane) }
            val s = vm.state(lane).value
            assertTrue("$failureBody 应进旧数据态", s is UiState.Stale)
            assertEquals(listOf(71L), s.ids())
        }
    }

    @Test
    fun `追加碰到业务失败不当成末页 游标不动 重试仍取第 2 页`() = probe {
        perform(page(71)) { vm.load(lane) }
        assertTrue(vm.hasMore(lane))
        perform(businessFailure) { vm.loadMore(lane) }
        assertEquals(listOf(71L), vm.state(lane).value.ids())
        assertTrue("没到末页", vm.hasMore(lane))
        assertNotNull("尾部要给出失败原因", vm.status(lane).value.appendError)
        assertFalse("追加在途标志要落下来", vm.status(lane).value.appending)
        perform(page(81, 82)) { vm.loadMore(lane) }
        assertEquals(listOf(71L, 81L, 82L), vm.state(lane).value.ids())
        assertNull(vm.status(lane).value.appendError)
        assertEquals(listOf("1", "2", "2"), requestedPages())
    }

    @Test
    fun `追加拿到合法空页才把游标推到末页`() = probe {
        perform(page(71)) { vm.load(lane) }
        perform(legitEmpty) { vm.loadMore(lane) }
        assertEquals(listOf(71L), vm.state(lane).value.ids())
        assertFalse(vm.hasMore(lane))
        val before = calls.size
        vm.loadMore(lane)
        assertEquals(before, calls.size)
    }

    // ── AND-02：连续刷新失败 ──

    @Test
    fun `有两页内容时连续两次刷新失败 卡片和状态都保留`() = probe {
        perform(page(71, 72)) { vm.load(lane) }
        perform(page(81, 82)) { vm.loadMore(lane) }
        val loaded = listOf(71L, 72L, 81L, 82L)
        perform(null) { vm.load(lane) }
        assertEquals(loaded, vm.state(lane).value.ids())
        perform(null) { vm.load(lane) }
        val s = vm.state(lane).value
        assertTrue("第二次失败后仍是旧数据态，不是整页错误", s is UiState.Stale)
        assertEquals(loaded, s.ids())
        assertEquals(listOf("1", "2", "1", "1"), requestedPages())
        // 恢复后：原意的首页刷新能重试
        perform(page(91)) { vm.load(lane) }
        assertEquals(listOf(91L), vm.state(lane).value.ids())
        assertEquals("1", requestedPages().last())
    }

    @Test
    fun `旧数据态里追加成功后 刷新失败的提示不被抹掉`() = probe {
        perform(page(71)) { vm.load(lane) }
        perform(null) { vm.load(lane) }
        assertTrue(vm.state(lane).value is UiState.Stale)
        perform(page(81)) { vm.loadMore(lane) }
        val s = vm.state(lane).value
        assertTrue(s is UiState.Stale)
        assertEquals(listOf(71L, 81L), s.ids())
    }

    @Test
    fun `追加失败后刷新成功 清掉追加失败的提示 游标回到第 2 页`() = probe {
        perform(page(71)) { vm.load(lane) }
        perform(businessFailure) { vm.loadMore(lane) }
        assertNotNull(vm.status(lane).value.appendError)
        perform(page(91, 92)) { vm.load(lane) }
        assertEquals(listOf(91L, 92L), vm.state(lane).value.ids())
        assertNull(vm.status(lane).value.appendError)
        perform(page(93)) { vm.loadMore(lane) }
        assertEquals(listOf(91L, 92L, 93L), vm.state(lane).value.ids())
        assertEquals("2", requestedPages().last())
    }

    // 2026-12-09（批 A2 收尾读证据截图）：首页被整个换掉时界面让停在最上面的列表从新的第一张卡看，
    // 依据是 Status.firstPageGen。追加下一页、刷新失败保旧卡都不算换首页
    @Test
    fun `firstPageGen 初次取到与刷新成功各加一 追加与失败不加`() = probe {
        assertEquals(0, vm.status(lane).value.firstPageGen)
        perform(page(71, 72)) { vm.load(lane) }
        assertEquals("初次取到", 1, vm.status(lane).value.firstPageGen)
        perform(page(81)) { vm.loadMore(lane) }
        assertEquals(listOf(71L, 72L, 81L), vm.state(lane).value.ids())
        assertEquals("追加下一页不算", 1, vm.status(lane).value.firstPageGen)
        perform(businessFailure) { vm.load(lane) }
        assertTrue(vm.state(lane).value is UiState.Stale)
        assertEquals("刷新失败保旧卡不算", 1, vm.status(lane).value.firstPageGen)
        perform(page(91, 92)) { vm.load(lane) }
        assertEquals("刷新成功", 2, vm.status(lane).value.firstPageGen)
        perform(legitEmpty) { vm.load(lane) }
        assertTrue(vm.state(lane).value is UiState.Empty)
        assertEquals("合法空页不是换首页（列表不显示）", 2, vm.status(lane).value.firstPageGen)
    }

    @Test
    fun `刷新在途时指示器亮着 此时不能再发 结束后落下`() = probe {
        perform(page(71)) { vm.load(lane) }
        val gate = CountDownLatch(1)
        NewsRepository.fetchOverride = { url ->
            calls.add(url)
            gate.await()
            page(91)
        }
        vm.load(lane)                               // 发出刷新：请求卡在闸门后面
        assertTrue("发出后指示器应立即亮", vm.status(lane).value.refreshing)
        vm.load(lane)                               // 在途时再发一次：不发请求
        gate.countDown()
        withTimeout(5_000) { scope.coroutineContext[Job]!!.children.toList().forEach { it.join() } }
        assertFalse(vm.status(lane).value.refreshing)
        assertEquals(listOf(91L), vm.state(lane).value.ids())
        assertEquals("总共两次请求", 2, calls.size)
    }

    // ── Repository：四种结果分得开 ──

    @Test
    fun `parseChannelPage 把业务失败 非法回应 合法空页 成功页分开`() {
        assertTrue(NewsRepository.parseChannelPage(businessFailure) is ChannelPage.Business)
        val real = NewsRepository.parseChannelPage(realBusinessFailure) as ChannelPage.Business
        assertEquals(0, real.code)
        assertEquals("cat_id不可为空", real.message)
        assertEquals(ChannelPage.Malformed, NewsRepository.parseChannelPage("<html>upstream error</html>"))
        assertEquals(ChannelPage.Malformed, NewsRepository.parseChannelPage("""{"success":true}"""))
        assertEquals(ChannelPage.Malformed, NewsRepository.parseChannelPage(""))
        assertEquals(ChannelPage.Malformed, NewsRepository.parseChannelPage("[1,2]"))
        assertEquals(ChannelPage.Malformed, NewsRepository.parseChannelPage("""{"success":true,"list":"x"}"""))
        assertEquals(ChannelPage.Malformed, NewsRepository.parseChannelPage("""{"success":true,"list":[{"title":"没有编号"}]}"""))
        assertEquals(ChannelPage.Ok(emptyList()), NewsRepository.parseChannelPage(legitEmpty))
        val ok = NewsRepository.parseChannelPage(page(71, 72)) as ChannelPage.Ok
        assertEquals(listOf(71L, 72L), ok.items.map(NewsItem::id))
    }

    @Test
    fun `服务端说有内容却一条都解析不出来按返回内容异常处理`() {
        assertEquals(ChannelPage.Malformed, NewsRepository.parseChannelPage("""{"success":true,"list":[{"id":5,"title":"没有链接"}]}"""))
        assertEquals(ChannelPage.Malformed, NewsRepository.parseChannelPage("""{"success":true,"list":[{"title":"没有编号","link":"https://x/1"}]}"""))
    }

    @Test
    fun `fetchPage 把没回应归为传输失败`() {
        NewsRepository.fetchOverride = { null }
        try {
            runBlocking {
                assertEquals(ChannelPage.Transport, NewsRepository.fetchPage(1, 1))
            }
        } finally {
            NewsRepository.fetchOverride = null
        }
    }

    // ── debug 构建的故障注入：三种故障各自生效（「没回应」不能落到真请求上——2026-12-03 av19 首轮抓到过） ──

    @Test
    fun `故障注入的三种故障各自生效`() {
        val originalLog = NewsRepository.log
        NewsRepository.log = { }                       // android.util.Log 在 JVM 里不可用
        NewsRepository.fetchOverride = null
        try {
            runBlocking {
                NewsRepository.setFault("transport", 1)
                assertEquals(ChannelPage.Transport, NewsRepository.fetchPage(1, 1))
                NewsRepository.setFault("business", 1)
                assertTrue(NewsRepository.fetchPage(1, 1) is ChannelPage.Business)
                NewsRepository.setFault("malformed", 1)
                assertEquals(ChannelPage.Malformed, NewsRepository.fetchPage(1, 1))
            }
        } finally {
            NewsRepository.setFault("off", 0)
            NewsRepository.log = originalLog
        }
    }

    // ── A-22：页面 ViewModel 的持有者 ──

    @Test
    fun `PageVmStore 同一页返回同一个 超出上限时淘汰最久没打开的`() {
        val store = PageVmStore<Long, Any>(2)
        val a = Any()
        val b = Any()
        val c = Any()
        assertSame(a, store.getOrCreate(1) { a })
        assertSame("已在手里：不新建", a, store.getOrCreate(1) { Any() })
        store.getOrCreate(2) { b }
        store.getOrCreate(1) { Any() }                      // 再打开 1：它成了最近用过的
        store.getOrCreate(3) { c }                          // 超出上限，淘汰的是 2
        assertEquals(2, store.size())
        assertSame(a, store.getOrCreate(1) { Any() })
        assertSame(c, store.getOrCreate(3) { Any() })
        assertEquals("2 应已被淘汰", "new", store.getOrCreate(2) { "new" })
    }

    // ── A-23：图片重试间隔（纯函数） ──

    @Test
    fun `图片失败后的自动重试间隔逐次拉长 用完即止 隔一分钟重新开始`() {
        val backoff = SdImages.BACKOFF_MS
        val reset = SdImages.FAILED_RESET_MS
        assertEquals(0L, SdImages.retryDelayMs(0, 0))
        assertEquals(backoff[0], SdImages.retryDelayMs(1, 0))
        assertEquals(500L, SdImages.retryDelayMs(1, backoff[0] - 500))
        assertEquals("已经等够了：马上取", 0L, SdImages.retryDelayMs(1, backoff[0] + 10))
        assertEquals(backoff[1], SdImages.retryDelayMs(2, 0))
        assertEquals("自动重试用完", -1L, SdImages.retryDelayMs(backoff.size + 1, 0))
        assertEquals(-1L, SdImages.retryDelayMs(backoff.size + 1, reset - 1))
        assertEquals("隔了一分钟：从头来", 0L, SdImages.retryDelayMs(backoff.size + 1, reset))
    }

    @Test
    fun `取图的失败记录：自动重试用完就不再取；下拉刷新把记录清掉，马上重取`() {
        val url = "https://picapp.sdgun.net/pic/a.jpg"
        repeat(SdImages.BACKOFF_MS.size + 1) { SdImages.noteResult(url, 360, ok = false, now = 1_000L * (it + 1)) }
        assertEquals("自动重试用完：不再自动取（卡片上也不摆「点击重试」）", -1L, SdImages.retryWait(url, 360, now = 10_000L))
        val epoch = SdImages.retryEpoch.longValue
        SdImages.resetFailures()
        assertEquals("刷新之后：马上取", 0L, SdImages.retryWait(url, 360, now = 10_000L))
        assertEquals("屏上的图组件是看批次号知道要重取的：清一次记录换一个号", epoch + 1, SdImages.retryEpoch.longValue)
        // 失败一次要等第一个间隔；取到了记录就清掉
        SdImages.noteResult(url, 360, ok = false, now = 900L)
        assertEquals(SdImages.BACKOFF_MS[0] - 100, SdImages.retryWait(url, 360, now = 1_000L))
        SdImages.noteResult(url, 360, ok = true, now = 1_100L)
        assertEquals(0L, SdImages.retryWait(url, 360, now = 1_101L))
        assertEquals("没取过的地址不用等", 0L, SdImages.retryWait("https://bbs.sdgun.com.cn/b.png", 256, now = 1_101L))
        SdImages.resetFailures()
    }

    // ---------------- 帖子页主楼失败后原地重试（2026-12-03，一键套件里碰到：失败页只有「返回」） ----------------

    @Test
    fun `帖子主楼取不到是可重试错误；「重试」做的还是 start，取到后进数据态`() = runBlocking {
        var fail = true
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { tid, _ ->
                if (fail) null else ThreadRepository.ThreadOP(tid, 1, 0, "t", "", null, null, null, null, null, null, emptyList())
            },
            fetchFloors = { _, _, _, _ -> null },
        )
        vm.start(1, 0)
        assertTrue(vm.opState is UiState.RetryableError)
        fail = false
        vm.start(1, 0)
        withTimeout(2000) { while (vm.opState !is UiState.Data<*>) delay(2) }
        assertTrue((vm.opState as UiState.Data<*>).value is ThreadRepository.ThreadOP)
    }
}
