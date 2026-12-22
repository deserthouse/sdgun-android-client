package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.BoardListRepository
import io.github.deserthouse.sdgun.data.repository.BoardRepository
import io.github.deserthouse.sdgun.feature.community.BoardViewModel
import io.github.deserthouse.sdgun.feature.feed.FocusChannel
import io.github.deserthouse.sdgun.feature.feed.FocusTab
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 对照官方清单打勾打出来的三条缺陷（审查报告 §十七，2026-12-09）：
 * D1 聚焦页的频道名是自己起的；D2 板块页选了分类不筛（站方 forumView 不按 typeid 筛，要在客户端过滤）；
 * D3「搜索圈子」页签搜不到板块。上机对应 av18 B1b / B10 与 av09 H。
 */
class TickoffFixesTest {

    private fun row(tid: Long, typeId: String? = null) = BoardListRepository.ThreadRow(
        tid = tid, title = "t$tid", authorName = null, authorId = null, avatarUrl = null, coverUrl = null,
        replyCount = null, viewCount = null, lastReplyTime = null, isTop = false, isDigest = false, applaudCount = null,
        typeId = typeId,
    )

    // ── D1 ──

    @Test
    fun `聚焦页分类的页签名是站点给这些分类起的`() {
        // 站点在官方客户端里的页签名（channelConfigById：频道 6 / 9 的 cat_name）；上机由 av18 B1b 拿接口对屏上。
        // 批 4（2026-12-13，频道一比一对齐官方）起：「聚焦」的第五个分类是引导入门，NERF讨论与 NERF交易归「聚焦NERF」——
        // 整张结构在 ChannelAlignmentTest
        assertEquals(
            listOf("无余", "今日新帖", "玩具交易", "卫星", "引导入门"),
            FocusChannel.entries.filter { it.tab == FocusTab.FOCUS }.map { it.label },
        )
        assertEquals(listOf(1, 2, 3, 4, 7), FocusChannel.entries.filter { it.tab == FocusTab.FOCUS }.map { it.catId })
        assertEquals(FocusChannel.NERF, FocusChannel.byCatId(5))
        assertEquals(FocusChannel.WUYU, FocusChannel.byCatId(999))
    }

    // ── D2：解析 ──

    @Test
    fun `列表行带上分类编号`() {
        val rows = BoardListRepository.parseRows(
            """{"success":true,"list":[{"tid":1,"title":"[求助] 甲","typeid":"182"},
                {"tid":2,"title":"乙","typeid":0},{"tid":3,"title":"丙","typeid":"null"},{"tid":4,"title":"丁"}]}""",
        )
        assertEquals(listOf("182", "0", null, null), rows.map { it.typeId })
    }

    @Test
    fun `列表地址不再带 typeid`() {
        assertEquals(
            "https://app.sdgun.com.cn/mag/circle/v1/forum/forumView?fid=190&p=2&order=lastpost",
            BoardListRepository.listUrl(190, 2, "lastpost"),
        )
    }

    // ── D2：过滤 ──

    @Test
    fun `选了分类之后只留这个分类的帖子，游标停在看到的最后一页`() {
        val p1 = listOf(row(1, "182"), row(2, "127"), row(3, "182"), row(4, "131"))
        val p2 = listOf(row(5, "127"), row(6, "182"), row(7, "182"))
        val out = BoardListRepository.filterTyped("182", 1, listOf(p1, p2))
        assertEquals(listOf(1L, 3L, 6L, 7L), out.rows.map { it.tid })
        assertEquals("看到第 2 页", 2, out.page)
        assertEquals("没到头：还能往后翻", 3, out.totalPages)
    }

    @Test
    fun `凑够一批就不再往后看`() {
        val many = (1..BoardListRepository.FILTER_TARGET).map { row(it.toLong(), "182") }
        val out = BoardListRepository.filterTyped("182", 3, listOf(many + row(99, "127"), listOf(row(500, "182"))))
        assertEquals(BoardListRepository.FILTER_TARGET, out.rows.size)
        assertEquals(3, out.page)
        assertEquals(4, out.totalPages)
    }

    @Test
    fun `看到空页就是列表到头`() {
        val out = BoardListRepository.filterTyped("182", 4, listOf(listOf(row(1, "182"), row(2, "127")), emptyList()))
        assertEquals(listOf(1L), out.rows.map { it.tid })
        assertEquals(4, out.page)
        assertEquals("到头了：没有再往后的页", 4, out.totalPages)
    }

    @Test
    fun `一条都没凑到：写分类的空态提示，没到头时还能往后翻`() {
        val out = BoardListRepository.filterTyped("182", 1, listOf(listOf(row(1, "127")), listOf(row(2, "131"))))
        assertTrue(out.rows.isEmpty())
        assertEquals(BoardListRepository.FILTER_EMPTY_TEXT, out.emptyHint)
        assertEquals(2, out.page)
        assertEquals(3, out.totalPages)
        // 反例：不选分类的原始页没有这句提示
        assertNull(BoardListRepository.PageResult(emptyList<BoardListRepository.ThreadRow>(), 1, 2).emptyHint)
    }

    @Test
    fun `第一页就是空的：到头、页码不小于 1`() {
        val out = BoardListRepository.filterTyped("182", 1, listOf(emptyList()))
        assertTrue(out.rows.isEmpty())
        assertEquals(1, out.page)
        assertEquals(1, out.totalPages)
    }

    // ── D2：连看几页（typedPage，取数的函数是注入的）──

    private fun rawPage(page: Int, vararg rows: BoardListRepository.ThreadRow) = BoardListRepository.PageResult(rows.toList(), page, page + 1)

    private suspend fun typed(pages: Map<Int, BoardListRepository.PageResult?>, typeId: String = "182", page: Int = 1):
        Pair<BoardListRepository.PageResult?, List<Int>> {
        val asked = mutableListOf<Int>()
        val out = BoardListRepository.typedPage(typeId, page) { p -> asked.add(p); pages[p] }
        return out to asked
    }

    @Test
    fun `没选分类：只取这一页，原样返回`() = runBlocking {
        val (out, asked) = typed(mapOf(1 to rawPage(1, row(1, "182"), row(2, "127")), 2 to rawPage(2, row(3, "182"))), typeId = "")
        assertEquals(listOf(1L, 2L), out?.rows?.map { it.tid })
        assertEquals("不往后看", listOf(1), asked)
    }

    @Test
    fun `第一页就凑够了：不往后看`() = runBlocking {
        val many = (1..BoardListRepository.FILTER_TARGET).map { row(it.toLong(), "182") }
        val (out, asked) = typed(mapOf(1 to rawPage(1, row(900, "127"), *many.toTypedArray()), 2 to rawPage(2, row(3, "182"))))
        assertEquals(BoardListRepository.FILTER_TARGET, out?.rows?.size)
        assertEquals(listOf(1), asked)
        assertEquals(1, out?.page)
        assertEquals(2, out?.totalPages)
    }

    @Test
    fun `第一页不够、第二页凑够：两页里这个分类的都在，不往后多要，游标停在第二页`() = runBlocking {
        val rest = (2..BoardListRepository.FILTER_TARGET).map { row(it.toLong() + 100, "182") }   // 19 条，加上第一页那一条正好凑够
        val (out, asked) = typed(mapOf(
            1 to rawPage(1, row(1, "182"), row(2, "127")),
            2 to rawPage(2, *rest.toTypedArray(), row(4, "127")),
            3 to rawPage(3, row(5, "182")),
        ))
        assertEquals(listOf(1L) + rest.map { it.tid }, out?.rows?.map { it.tid })
        assertEquals("凑够就停，第三页不去要", listOf(1, 2), asked)
        assertEquals(2, out?.page)
        assertEquals(3, out?.totalPages)
    }

    @Test
    fun `第一页没有这个分类、第二页有：两页合成一批，游标停在第二页`() = runBlocking {
        val many = (1..BoardListRepository.FILTER_TARGET).map { row(it.toLong() + 100, "182") }
        val (out, asked) = typed(mapOf(1 to rawPage(1, row(1, "127")), 2 to rawPage(2, *many.toTypedArray(), row(4, "127"))))
        assertEquals(many.map { it.tid }, out?.rows?.map { it.tid })
        assertEquals(listOf(1, 2), asked)
        assertEquals(2, out?.page)
        assertEquals(3, out?.totalPages)
    }

    @Test
    fun `一直没凑够：一页页往后要，要到最后也凑不够就把看到过的这些都给出去`() = runBlocking {
        // 每页只有一条是这个分类的：看满上限那么多页才停（中间的页都在）
        val pages = (1..BoardListRepository.FILTER_MAX_PAGES + 3).associateWith { p ->
            rawPage(p, row(p.toLong(), "182"), row((1000 + p).toLong(), "127"))
        }
        val (out, asked) = typed(pages)
        assertEquals(BoardListRepository.FILTER_MAX_PAGES, out?.rows?.size)
        assertEquals((1..BoardListRepository.FILTER_MAX_PAGES).toList(), asked)
        assertEquals("游标停在最后看到的一页，原始列表没到头", BoardListRepository.FILTER_MAX_PAGES + 1, out?.totalPages)
    }

    @Test
    fun `后面的页取不到、一条都没凑到：算这一页没取到（不是「这个分类最近没有帖子」）`() = runBlocking {
        val (out, asked) = typed(mapOf(1 to rawPage(1, row(1, "127")), 2 to null))
        assertNull(out)
        assertEquals(listOf(1, 2), asked)
    }

    @Test
    fun `后面的页被站方拒绝、一条都没凑到：也算这一页没取到`() = runBlocking {
        val refused = BoardListRepository.PageResult(emptyList(), 2, 2, errorMsg = "请求过于频繁")
        val (out, _) = typed(mapOf(1 to rawPage(1, row(1, "127")), 2 to refused))
        assertNull(out)
    }

    @Test
    fun `后面的页取不到、前面已经凑到了：前面的照用，取不到的那页下次再取`() = runBlocking {
        val (out, asked) = typed(mapOf(1 to rawPage(1, row(1, "182"), row(2, "127")), 2 to null))
        assertEquals(listOf(1L), out?.rows?.map { it.tid })
        assertEquals(1, out?.page)
        assertEquals("没到头：下一次从第 2 页接着要", 2, out?.totalPages)
        assertEquals(listOf(1, 2), asked)
    }

    @Test
    fun `看到空页就停：不再往后要`() = runBlocking {
        val (out, asked) = typed(mapOf(1 to rawPage(1, row(1, "182")), 2 to BoardListRepository.PageResult(emptyList(), 2, 2), 3 to rawPage(3, row(9, "182"))))
        assertEquals(listOf(1L), out?.rows?.map { it.tid })
        assertEquals("到头了", 1, out?.totalPages)
        assertEquals(listOf(1, 2), asked)
    }

    @Test
    fun `一直没有凑够也只看满上限那么多页`() = runBlocking {
        val pages = (1..BoardListRepository.FILTER_MAX_PAGES + 2).associateWith { rawPage(it, row(it.toLong(), "127")) }
        val (out, asked) = typed(pages, page = 3)
        assertTrue(out!!.rows.isEmpty())
        assertEquals((3 until 3 + BoardListRepository.FILTER_MAX_PAGES).toList(), asked)
        assertEquals("游标挪到最后看到的一页", 3 + BoardListRepository.FILTER_MAX_PAGES - 1, out.page)
        assertEquals("原始列表没到头：还能再要", 3 + BoardListRepository.FILTER_MAX_PAGES, out.totalPages)
    }

    @Test
    fun `第一页被站方拒绝或是空的：原样返回，不往后看`() = runBlocking {
        val refused = BoardListRepository.PageResult(emptyList(), 1, 1, errorMsg = "尚未登录", authRequired = true)
        assertEquals(refused, typed(mapOf(1 to refused, 2 to rawPage(2, row(1, "182")))).first)
        val empty = BoardListRepository.PageResult(emptyList(), 1, 1)
        assertEquals(empty, typed(mapOf(1 to empty, 2 to rawPage(2, row(1, "182")))).first)
        assertEquals(listOf(1), typed(mapOf(1 to empty)).second)
    }

    // ── D2：状态机 ──

    @Test
    fun `选了分类之后一条都没有：空态写分类的提示`() = runBlocking {
        val vm = BoardViewModel(
            this,
            fetchPage = { _, page, _, _ -> BoardListRepository.PageResult(emptyList(), page, page, emptyHint = BoardListRepository.FILTER_EMPTY_TEXT) },
            fetchMeta = { null },
        )
        vm.start(190)
        delay(100)
        vm.setFilter(190, "", "182")
        delay(100)
        val st = vm.listState as UiState.Empty
        assertEquals(BoardListRepository.FILTER_EMPTY_TEXT, st.message)
    }

    @Test
    fun `不选分类、板块没有帖子：还是那句「该板块暂无帖子」`() = runBlocking {
        val vm = BoardViewModel(this, fetchPage = { _, page, _, _ -> BoardListRepository.PageResult(emptyList(), page, page) }, fetchMeta = { null })
        vm.start(59)
        delay(100)
        assertEquals("该板块暂无帖子", (vm.listState as UiState.Empty).message)
    }

    @Test
    fun `往后翻的时候连看的几页里没有这个分类、列表还没到头：游标往前挪，行不动，还能再要`() = runBlocking {
        val asked = mutableListOf<Int>()
        var filtered = false
        val vm = BoardViewModel(
            this,
            fetchPage = { _, page, _, _ ->
                asked.add(page)
                when {
                    !filtered && page == 1 -> BoardListRepository.PageResult(listOf(row(1, "182"), row(2, "182")), 1, 2)
                    page == 2 -> BoardListRepository.PageResult(emptyList(), 5, 6, emptyHint = BoardListRepository.FILTER_EMPTY_TEXT)
                    else -> BoardListRepository.PageResult(listOf(row(9, "182")), page, page + 1).also { filtered = true }
                }
            },
            fetchMeta = { null },
        )
        vm.start(190)
        delay(100)
        vm.setFilter(190, "", "182")
        delay(100)
        vm.loadMore(190)
        delay(100)
        val st = vm.listState as UiState.Data<BoardListRepository.PageResult>
        assertEquals("行不动", listOf(1L, 2L), st.value.rows.map { it.tid })
        assertEquals("游标挪到看到的最后一页", 5, st.value.page)
        assertEquals(6, st.value.totalPages)
        vm.loadMore(190)
        delay(100)
        assertEquals("下一次从它后面接着要", listOf(1, 1, 2, 6), asked)
    }

    @Test
    fun `往后翻碰到空页（列表到头）：按原来的办法收尾`() = runBlocking {
        val vm = BoardViewModel(
            this,
            fetchPage = { _, page, _, _ ->
                if (page == 1) BoardListRepository.PageResult(listOf(row(1, "182")), 1, 2)
                else BoardListRepository.PageResult(emptyList(), page - 1, page - 1, emptyHint = BoardListRepository.FILTER_EMPTY_TEXT)
            },
            fetchMeta = { null },
        )
        vm.start(190)
        delay(100)
        vm.loadMore(190)
        delay(100)
        val st = vm.listState as UiState.Data<BoardListRepository.PageResult>
        assertEquals(listOf(1L), st.value.rows.map { it.tid })
        assertEquals(1, st.value.page)
        assertEquals(1, st.value.totalPages)
    }

    // ── D3 ──

    private fun group(name: String, vararg boards: Pair<String, Long>) = BoardRepository.Group(
        1, name, boards.map { (n, fid) -> BoardRepository.Board(fid, fid, n, null, null, null, false) },
    )

    @Test
    fun `按板块名找板块：不分大小写、按树里的顺序、带上分组名`() {
        val tree = listOf(
            group("玩具讨论", "无余" to 54L, "Test01" to 59L, "卫星区" to 153L),
            group("旧时代的墓碑", "test02" to 56L, "矛盾解决区" to 109L),
        )
        val hits = BoardListRepository.searchBoardsByName(tree, "TEST")
        assertEquals(listOf("玩具讨论" to "Test01", "旧时代的墓碑" to "test02"), hits.map { it.first to it.second.name })
        assertEquals(listOf(59L, 56L), hits.map { it.second.fid })
        val r = BoardListRepository.boardSearchRow(hits[0].first, hits[0].second)
        assertEquals("Test01", r.name)
        assertEquals("shuidan://forumThreadList?fid=59", r.link)
        assertEquals("玩具讨论", r.hint)
    }

    @Test
    fun `按板块名找板块：空词不找、找不到是空表、同一个板块只留一个、有条数上限`() {
        val tree = listOf(group("甲", "卫星区" to 153L, "卫星区" to 153L), group("乙", "卫星测试" to 1L, "小卫星" to 2L, "卫星" to 3L))
        assertTrue(BoardListRepository.searchBoardsByName(tree, "   ").isEmpty())
        assertTrue(BoardListRepository.searchBoardsByName(tree, "NERF").isEmpty())
        assertEquals(listOf(153L, 1L, 2L, 3L), BoardListRepository.searchBoardsByName(tree, "卫星").map { it.second.fid })
        assertEquals(2, BoardListRepository.searchBoardsByName(tree, "卫星", limit = 2).size)
    }
}
