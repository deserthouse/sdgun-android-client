package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.BoardListRepository
import io.github.deserthouse.sdgun.feature.community.BoardViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * R5 板块筛选 chips（U3-a 反例先行）：筛选变化=新代际重拉——旧包整弃、游标复位、同值 no-op。
 * 对照 android_code_review_2026-10-25.md R5：orders/threadTypes 已解析但 VM/UI 均未消费。
 */
class BoardFilterTest {

    private fun rowPage(page: Int, tids: List<Long>) = BoardListRepository.PageResult(
        tids.map { tid ->
            BoardListRepository.ThreadRow(
                tid = tid, title = "t$tid", authorName = null, authorId = null,
                avatarUrl = null, coverUrl = null, replyCount = null, viewCount = null,
                lastReplyTime = null, isTop = false, isDigest = false, applaudCount = null,
            )
        }, page, 2,
    )

    @Test
    fun `切筛选携带新order并丢弃旧包`() = runBlocking {
        val calls = mutableListOf<Pair<Int, String>>() // (page, order)
        val vm = BoardViewModel(
            this,
            fetchPage = { _, page, order, _ ->
                calls.add(page to order)
                if (order.isEmpty()) {          // 旧意图（默认序）：慢
                    delay(200)
                    rowPage(1, listOf(1))
                } else {                        // 新意图（最新序）：快
                    rowPage(1, listOf(2))
                }
            },
            fetchMeta = { null },
        )
        vm.start(1)
        delay(60)          // 让旧请求真实进入在途
        vm.setFilter(1, "lastpost", "")
        delay(400)
        val st = vm.listState as UiState.Data<BoardListRepository.PageResult>
        assertEquals("只显新筛选行", listOf(2L), st.value.rows.map { it.tid })
        assertEquals("新请求携带 order=lastpost", "lastpost", calls.last().second)
    }

    @Test
    fun `切筛选游标复位重拉第一页`() = runBlocking {
        val pages = mutableListOf<Int>()
        val vm = BoardViewModel(
            this,
            fetchPage = { _, page, _, _ ->
                pages.add(page)
                delay(50)
                if (page == 1) rowPage(1, listOf(1, 2)) else rowPage(2, listOf(3))
            },
            fetchMeta = { null },
        )
        vm.start(1)
        delay(150)
        vm.loadMore(1)
        delay(150)
        vm.setFilter(1, "hot", "")
        delay(200)
        assertEquals("筛选后必须重拉 p1", 1, pages.last())
        val st = vm.listState as UiState.Data<BoardListRepository.PageResult>
        assertEquals("行集合=新筛选首屏（无旧页残留）", listOf(1L, 2L), st.value.rows.map { it.tid })
    }

    @Test
    fun `start重置筛选到默认`() = runBlocking {
        val orders = mutableListOf<String>()
        val vm = BoardViewModel(
            this,
            fetchPage = { _, _, order, _ ->
                orders.add(order)
                delay(30)
                rowPage(1, listOf(1))
            },
            fetchMeta = { null },
        )
        vm.start(1)
        delay(100)
        vm.setFilter(1, "views", "")
        delay(100)
        vm.start(2)   // 换板块
        delay(150)
        assertEquals("换板块后筛选复位为默认", "", orders.last())
    }

    @Test
    fun `同筛选重复点击不重拉`() = runBlocking {
        var calls = 0
        val vm = BoardViewModel(
            this,
            fetchPage = { _, _, _, _ -> calls++; delay(30); rowPage(1, listOf(1)) },
            fetchMeta = { null },
        )
        vm.start(1)
        delay(100)
        vm.setFilter(1, "hot", "")
        delay(100)
        vm.setFilter(1, "hot", "")   // 重复点击同一 chip
        delay(100)
        assertEquals("同筛选重复设置=零新请求", 2, calls)  // start 1 次 + setFilter 1 次
    }

    @org.junit.Test
    fun `refresh 保旧行进 Refreshing 且成功换新首页`() = kotlinx.coroutines.runBlocking {
        var call = 0
        val vm = BoardViewModel(
            this,
            fetchPage = { _, page, _, _ ->
                call++
                if (page == 1 && call == 1) {
                    kotlinx.coroutines.delay(30)
                    rowPage(1, listOf(1, 2))
                } else rowPage(1, listOf(9))
            },
            fetchMeta = { null },
        )
        vm.start(1)
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertTrue(vm.listState is UiState.Data<*>)
        vm.refresh(1)
        org.junit.Assert.assertTrue(
            "refresh 应进 Refreshing 保旧行", vm.listState is UiState.Refreshing<*>)
        kotlinx.coroutines.delay(150)
        val st = vm.listState as UiState.Data<BoardListRepository.PageResult>
        org.junit.Assert.assertEquals(listOf(9L), st.value.rows.map { it.tid })
    }

    // ── R0-2（A31-S01）反例：刷新失败保旧行；Stale 态可重试分页 ──
    @org.junit.Test
    fun `refresh 失败保旧行进 Stale 且页元数据回滚`() = kotlinx.coroutines.runBlocking {
        var fail = false
        val vm = BoardViewModel(
            this,
            fetchPage = { _, page, _, _ ->
                if (fail) null else rowPage(page, listOf((page * 10).toLong(), (page * 10 + 1).toLong()))
            },
            fetchMeta = { null },
        )
        vm.start(1)
        kotlinx.coroutines.delay(150)
        vm.loadMore(1)
        kotlinx.coroutines.delay(150)
        val before = vm.listState as UiState.Data<BoardListRepository.PageResult>
        org.junit.Assert.assertEquals(4, before.value.rows.size)  // p1+p2 各 2 行
        fail = true
        vm.refresh(1)
        kotlinx.coroutines.delay(150)
        val st = vm.listState
        org.junit.Assert.assertTrue("刷新失败应进 Stale 保旧", st is UiState.Stale<*>)
        org.junit.Assert.assertEquals(
            "旧行完整保留", 4,
            (st as UiState.Stale<BoardListRepository.PageResult>).stale.rows.size)
    }

    // A-18 / A-21：追加失败不再把整个列表改成旧数据态——行、状态、页码都不动，只记下原因；重试取的还是那一页
    @org.junit.Test
    fun `追加失败保住行和游标 重试仍取第 2 页`() = kotlinx.coroutines.runBlocking {
        var p2Fails = true
        val calls = mutableListOf<Int>()
        val vm = BoardViewModel(
            this,
            fetchPage = { _, page, _, _ ->
                calls.add(page)
                if (page == 2 && p2Fails) null else rowPage(page, listOf((page * 10).toLong()))
            },
            fetchMeta = { null },
        )
        vm.start(1)
        kotlinx.coroutines.delay(150)
        vm.loadMore(1)  // p2 失败
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertTrue(vm.listState is UiState.Data<*>)
        org.junit.Assert.assertEquals(listOf(10L), (vm.listState as UiState.Data<BoardListRepository.PageResult>).value.rows.map { it.tid })
        org.junit.Assert.assertNotNull("要给出失败原因", vm.appendError)
        org.junit.Assert.assertFalse("在途标志落下", vm.paging)
        p2Fails = false
        vm.loadMore(1)  // 重试
        kotlinx.coroutines.delay(150)
        val st = vm.listState as UiState.Data<BoardListRepository.PageResult>
        org.junit.Assert.assertEquals("p1+p2 合并", listOf(10L, 20L), st.value.rows.map { it.tid })
        org.junit.Assert.assertNull(vm.appendError)
        org.junit.Assert.assertEquals(listOf(1, 2, 2), calls)
    }

    // A-22：返回板块页时数据还在，不重取
    @org.junit.Test
    fun `ensureStarted 取到过就不再重取 没取到才重取`() = kotlinx.coroutines.runBlocking {
        var calls = 0
        var fail = true
        val vm = BoardViewModel(
            this,
            fetchPage = { _, page, _, _ ->
                calls++
                if (fail) null else rowPage(page, listOf((page * 10).toLong(), (page * 10 + 1).toLong()))
            },
            fetchMeta = { null },
        )
        vm.ensureStarted(1)                 // 第一次：没取到
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertTrue(vm.listState is UiState.RetryableError)
        fail = false
        vm.ensureStarted(1)                 // 上次没取到：重取
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertEquals(2, calls)
        vm.loadMore(1)
        kotlinx.coroutines.delay(150)
        val rows = (vm.listState as UiState.Data<BoardListRepository.PageResult>).value.rows.map { it.tid }
        org.junit.Assert.assertEquals(4, rows.size)
        org.junit.Assert.assertEquals("start×2 + loadMore", 3, calls)
        vm.ensureStarted(1)                 // 已经在手里：什么都不做（从帖子 / 作者页返回）
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertEquals(3, calls)
        org.junit.Assert.assertEquals(rows, (vm.listState as UiState.Data<BoardListRepository.PageResult>).value.rows.map { it.tid })
    }

    // 2026-12-05 读装机证据发现：断网冷进板块 → 联网 → 点「重试」，列表出来了，可顶栏没有板块名、筛选条也没出来。
    // 板块元数据只在 start 里随首屏取过一次，那次首屏没取到就再也没取；refresh 只重取列表。
    @org.junit.Test
    fun `首屏没取到再重试取到列表 板块元数据也补上`() = kotlinx.coroutines.runBlocking {
        var online = false
        var metaCalls = 0
        val vm = BoardViewModel(
            this,
            fetchPage = { _, page, _, _ -> if (online) rowPage(page, listOf(10L, 11L)) else null },
            fetchMeta = {
                metaCalls++
                BoardListRepository.BoardMeta(
                    fid = 153, name = "卫星区", iconUrl = null, postToday = null,
                    threadCount = null, postCount = null,
                    orders = listOf("def" to "默认", "lastpost" to "最新"), threadTypes = emptyList(),
                )
            },
        )
        vm.start(153)                       // 断网：首屏没取到
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertTrue(vm.listState is UiState.RetryableError)
        org.junit.Assert.assertEquals("首屏没取到时不取元数据", 0, metaCalls)
        org.junit.Assert.assertNull(vm.meta)
        online = true
        vm.refresh(153)                     // 点「重试」
        kotlinx.coroutines.delay(150)
        val st = vm.listState as UiState.Data<BoardListRepository.PageResult>
        org.junit.Assert.assertEquals(listOf(10L, 11L), st.value.rows.map { it.tid })
        org.junit.Assert.assertEquals("重试取到列表后补取一次元数据", 1, metaCalls)
        org.junit.Assert.assertEquals("卫星区", vm.meta?.name)
        org.junit.Assert.assertEquals(listOf("默认", "最新"), vm.meta?.orders?.map { it.second })
        vm.refresh(153)                     // 元数据已经在手：下拉刷新不再重取
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertEquals(1, metaCalls)
    }

    // 2026-12-09（批 A2 收尾读证据截图）：首页被整个换掉时界面让停在最上面的列表回顶，依据是 firstPageGen。
    // 追加下一页、刷新失败保旧行、同值不重拉，都不算换首页
    @org.junit.Test
    fun `firstPageGen 只在首页整个换掉时加一`() = kotlinx.coroutines.runBlocking {
        var fail = false
        val vm = BoardViewModel(
            this,
            fetchPage = { _, page, _, _ -> if (page == 1 && fail) null else rowPage(page, listOf((page * 10).toLong())) },
            fetchMeta = { null },
        )
        org.junit.Assert.assertEquals(0, vm.firstPageGen)
        vm.start(1)
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertEquals("初次取到", 1, vm.firstPageGen)
        vm.loadMore(1)
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertEquals("追加下一页不算", 1, vm.firstPageGen)
        fail = true
        vm.refresh(1)
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertEquals("刷新失败保旧行不算", 1, vm.firstPageGen)
        fail = false
        vm.setFilter(1, "hot", "")
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertEquals("换排序后取到", 2, vm.firstPageGen)
        vm.setFilter(1, "hot", "")
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertEquals("同值不重拉", 2, vm.firstPageGen)
        vm.refresh(1)
        kotlinx.coroutines.delay(150)
        org.junit.Assert.assertEquals("刷新成功", 3, vm.firstPageGen)
    }
}
