package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.feature.thread.ThreadViewModel
import io.github.deserthouse.sdgun.feature.thread.UploadKind
import io.github.deserthouse.sdgun.feature.thread.UploadState
import io.github.deserthouse.sdgun.feature.thread.UploadTaskItem
import io.github.deserthouse.sdgun.feature.thread.headItems
import io.github.deserthouse.sdgun.feature.thread.pageLabel
import io.github.deserthouse.sdgun.feature.thread.replyEntryEnabled
import io.github.deserthouse.sdgun.feature.thread.replyValidationKey
import io.github.deserthouse.sdgun.feature.thread.visibleFloorPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 批 A2 组二（帖子页，docs/official_gap_audit_2026-11-30.md §十五）：⑦ 主楼没到时「回复」不可点、⑥ 回复面板的本地校验提示会清、
 * A-17 底部评论条与页码（每一楼记下自己的页；翻到第 n 页）。
 */
class A2ThreadPageTest {

    private fun floor(pid: Long, page: Int) = ThreadRepository.Floor(
        pid = pid, floor = pid.toInt(), authorName = null, authorId = null, avatarUrl = null,
        contentHtml = "", pics = emptyList(), createTime = null, applaudCount = null,
        isPublisher = false, page = page,
    )

    /** 第 p 页有两条（p*10+1、p*10+2），每条记着自己所在的页 */
    private fun page(p: Int, total: Int) = ThreadRepository.FloorsPage(
        listOf(floor(p * 10L + 1, p), floor(p * 10L + 2, p)), p, total,
    )

    private fun op(tid: Long) = ThreadRepository.ThreadOP(
        tid = tid, pid = tid, fid = 9L, title = "t", contentHtml = "", authorName = null,
        authorId = 7L, avatarUrl = null, createTime = null, viewCount = null,
        replyCount = null, pics = emptyList(),
    )

    /** 等到条件成立或超时。条件放最后一个参数：调用处用尾随 lambda（放前面的话会绑到 ticks 上） */
    private suspend fun await(ticks: Int = 400, cond: () -> Boolean) {
        var n = 0
        while (!cond() && n++ < ticks) delay(5)
    }

    // ── ⑦ ──

    @Test
    fun `reply entry waits for the first post when logged in, and never does for a guest`() {
        // 登录态：主楼加载中、失败时不可点（此前没有 enabled 条件——对一篇看不见的帖子也能回复）
        assertFalse(replyEntryEnabled(isLoggedIn = true, opState = UiState.InitialLoading))
        assertFalse(replyEntryEnabled(isLoggedIn = true, opState = UiState.RetryableError("主楼加载失败")))
        assertTrue(replyEntryEnabled(isLoggedIn = true, opState = UiState.Data(op(1))))
        // 游客的「登录后回复」只是去登录页，与主楼到没到无关
        assertTrue(replyEntryEnabled(isLoggedIn = false, opState = UiState.InitialLoading))
        assertTrue(replyEntryEnabled(isLoggedIn = false, opState = UiState.RetryableError("主楼加载失败")))
        assertTrue(replyEntryEnabled(isLoggedIn = false, opState = UiState.Data(op(1))))
    }

    // ── A-17 页码 ──

    @Test
    fun `page label is shown only when there is more than one page`() {
        assertEquals("", pageLabel(1, 1))
        assertEquals("", pageLabel(3, 1))
        assertEquals("1/22", pageLabel(1, 22))
        assertEquals("22/22", pageLabel(22, 22))
        // 越界的当前页收进范围里，不显示「23/22」或「0/22」
        assertEquals("22/22", pageLabel(40, 22))
        assertEquals("1/22", pageLabel(0, 22))
    }

    @Test
    fun `the page shown is the page of the topmost visible floor`() {
        val floors = listOf(floor(1, 1), floor(2, 1), floor(3, 2), floor(4, 3))
        // 列表前面是主楼头、主楼内容块、控制行；索引落在它们上（含负数）= 第 1 页
        assertEquals(1, visibleFloorPage(-5, floors))
        assertEquals(1, visibleFloorPage(0, floors))
        assertEquals(1, visibleFloorPage(1, floors))
        assertEquals(2, visibleFloorPage(2, floors))
        assertEquals(3, visibleFloorPage(3, floors))
        // 索引超出楼层（楼层还在路上）：按最后一楼算，不崩
        assertEquals(3, visibleFloorPage(9, floors))
        assertEquals(1, visibleFloorPage(3, emptyList()))
    }

    @Test
    fun `楼层从主楼内容的列表项数之后开始，不是从块数之后`() {
        // 主楼正文：文字 + 行内表情 + 文字（渲染时三块合成一项）+ 一张独立的图（自己一项）
        val html = """说一句<img src="https://mag1.sdgun.net/public/emotion/face_084.png">再说<img src="http://bbs.sdgun.net/data/attachment/forum/a.jpg">"""
        val blocks = io.github.deserthouse.sdgun.feature.thread.parseContentBlocks(2L, html)
        assertEquals(listOf("Text", "Emotion", "Text", "Image"), blocks.map { it::class.simpleName })
        // 列表：主楼头 + 段落一项 + 图片一项 + 控制行 = 4 项，之后才是第 1 楼
        val head = headItems(io.github.deserthouse.sdgun.feature.thread.groupInlineBlocks(blocks).size, stale = false)
        assertEquals(4, head)
        // 2026-12-08 上机抓到的反例：此前按块数算（1 + 4 + 1 = 6），下标比实际靠后两项——
        // 帖 4430255 翻到第 3 页停在了第 105 楼，那一页的第一楼是 104；跳楼 / 深链定位用的是同一个式子。
        // 页码：第 idx 楼在列表最上面（列表下标 = 项数 + idx）时是它自己的页；按旧的项数算，第 2 页的两楼都成了第 1 页
        val floors = listOf(floor(11, 1), floor(12, 1), floor(21, 2), floor(22, 2))
        assertEquals(listOf(1, 1, 2, 2), floors.indices.map { visibleFloorPage(head + it - head, floors) })
        val oldHead = 1 + blocks.size + 1
        assertEquals(listOf(1, 1, 1, 1), floors.indices.map { visibleFloorPage(head + it - oldHead, floors) })
        // 楼层是旧数据时，列表在楼层前面多一条横幅
        assertEquals(5, headItems(3, stale = false))
        assertEquals(6, headItems(3, stale = true))
    }

    @Test
    fun `every floor remembers the page it came from`() {
        val json = """{"list":[{"id":31,"floor":2,"content":"a"},{"id":32,"floor":3,"content":"b"}],"total_page":7}"""
        val fp = ThreadRepository.parseFloors(json, page = 3)!!
        assertEquals(listOf(3, 3), fp.floors.map { it.page })
        // 默认值给既有的构造点（JVM 测试里手搓的楼层）留着
        assertEquals(1, floor(9, 1).page)
    }

    @Test
    fun `jump to a page that is already loaded only locates`() = runBlocking {
        var fetches = 0
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, _, _ -> fetches++; page(p, 5) },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        await { vm.floorsState is UiState.Data<*> }
        vm.loadMore(1)
        await { vm.floorPage == 2 }
        val before = fetches
        vm.jumpToPage(1, 1)
        assertEquals(before, fetches)
        assertEquals("停在目标页的第一楼", 11L, vm.pendingLocate)
        assertTrue(vm.jumpState is ThreadViewModel.JumpState.Idle)
    }

    @Test
    fun `jump to a later page loads every page up to it with the current order and filter`() = runBlocking {
        val asked = mutableListOf<Triple<Int, Boolean, Long?>>()
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, desc, author -> asked.add(Triple(p, desc, author)); page(p, 6) },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        await { vm.floorsState is UiState.Data<*> }
        vm.toggleOrder(1)
        await { vm.floorsState is UiState.Data<*> && vm.floorPage == 1 }
        vm.togglePoster(1)
        await { vm.floorsState is UiState.Data<*> }
        asked.clear()
        vm.jumpToPage(1, 4)
        await { vm.jumpState is ThreadViewModel.JumpState.Idle && vm.pendingLocate != null }
        // 从第 2 页逐页加载到第 4 页：保持用户选的倒序与只看楼主，不另起一套
        assertEquals(listOf(2, 3, 4), asked.map { it.first })
        assertTrue(asked.all { it.second })
        assertTrue(asked.all { it.third == 7L })
        assertEquals(4, vm.floorPage)
        assertEquals(41L, vm.pendingLocate)
        // 加载完尾行照旧：还有第 5、6 页
        assertTrue(vm.footer is ThreadViewModel.Footer.More)
    }

    @Test
    fun `jump beyond the last page does nothing`() = runBlocking {
        var fetches = 0
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, _, _ -> fetches++; page(p, 3) },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        await { vm.floorsState is UiState.Data<*> }
        val before = fetches
        vm.jumpToPage(1, 9)
        delay(30)
        assertEquals(before, fetches)
        assertNull(vm.pendingLocate)
        assertTrue(vm.jumpState is ThreadViewModel.JumpState.Idle)
    }

    @Test
    fun `a page that cannot be loaded stops the scan, retries the same page, and says which one`() = runBlocking {
        val asked = mutableListOf<Int>()
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, _, _ -> asked.add(p); if (p == 3) null else page(p, 6) },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        await { vm.floorsState is UiState.Data<*> }
        asked.clear()   // 只记翻页的请求（首屏那一页不算）
        vm.jumpToPage(1, 5)
        await { vm.jumpState is ThreadViewModel.JumpState.PageFailed }
        // 第 2 页到了，第 3 页同页试了三次都不行，第 4、5 页没有再去要
        assertEquals(listOf(2, 3, 3, 3), asked)
        assertEquals(2, vm.floorPage)
        assertEquals(ThreadViewModel.JumpState.PageFailed(3), vm.jumpState)
        // 停在最后加载到的那一页；尾行给出重试入口
        assertEquals(21L, vm.pendingLocate)
        assertTrue(vm.footer is ThreadViewModel.Footer.Failed)
        assertEquals(3, (vm.footer as ThreadViewModel.Footer.Failed).page)
    }

    @Test
    fun `load more is ignored while the scan is running and works again afterwards`() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val asked = mutableListOf<Int>()
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, _, _ -> asked.add(p); if (p == 2) gate.await() else Unit; page(p, 5) },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        await { vm.floorsState is UiState.Data<*> }
        asked.clear()   // 只记翻页的请求（首屏那一页不算）
        vm.jumpToPage(1, 3)
        await { asked.isNotEmpty() }
        assertTrue(vm.jumpState is ThreadViewModel.JumpState.Searching)
        vm.loadMore(1)   // 扫描途中滚到底：不该再叠一个请求
        delay(20)
        assertEquals(listOf(2), asked)
        gate.complete(Unit)
        await { vm.jumpState is ThreadViewModel.JumpState.Idle && vm.pendingLocate != null }
        assertEquals(listOf(2, 3), asked)
        vm.loadMore(1)
        await { vm.floorPage == 4 }
        assertEquals(4, vm.floorPage)
    }

    @Test
    fun `switching order during the scan drops the scan`() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, _, _ -> if (p == 2) gate.await() else Unit; page(p, 5) },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        await { vm.floorsState is UiState.Data<*> }
        vm.jumpToPage(1, 4)
        delay(20)
        vm.toggleOrder(1)   // 用户改了排序：楼层换代，扫描的迟到结果整包作废
        gate.complete(Unit)
        delay(40)
        assertEquals(1, vm.floorPage)
        assertNull(vm.pendingLocate)
        assertTrue("被换掉的扫描不能把界面留在「正在定位」", vm.jumpState is ThreadViewModel.JumpState.Idle)
    }

    @Test
    fun `switching order during a floor-jump scan clears the searching state too`() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, _, _ -> if (p == 2) gate.await() else Unit; page(p, 5) },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        await { vm.floorsState is UiState.Data<*> }
        vm.jumpTo(1, targetPid = 99L)   // 没加载过的楼：逐页扫描
        await { vm.jumpState is ThreadViewModel.JumpState.Searching }
        vm.toggleOrder(1)
        gate.complete(Unit)
        delay(40)
        assertEquals(1, vm.floorPage)
        assertNull(vm.pendingLocate)
        assertTrue("此前会一直停在「正在定位」", vm.jumpState is ThreadViewModel.JumpState.Idle)
    }

    // ── ⑥ ──

    private fun task(id: String, state: UploadState, message: String? = null) = UploadTaskItem(
        uuid = id, name = "$id.png", state = state, message = message, uri = "content://x/$id",
    )

    @Test
    fun `the validation key follows the text and the task states, not progress messages`() {
        val failed = listOf(task("a", UploadState.FAILED))
        val base = replyValidationKey("hello", failed)
        assertEquals("同样的输入签名不变", base, replyValidationKey("hello", listOf(task("a", UploadState.FAILED))))
        // 进度之类的文字变了（同一任务、同一状态）不算
        val running = listOf(task("a", UploadState.RUNNING, message = "30%"))
        assertEquals(replyValidationKey("hello", running), replyValidationKey("hello", listOf(task("a", UploadState.RUNNING, message = "90%"))))
        assertTrue("改了文字", base != replyValidationKey("hello!", failed))
        assertTrue("重试任务（状态变了）", base != replyValidationKey("hello", running))
        assertTrue("移除任务", base != replyValidationKey("hello", emptyList()))
    }
}
