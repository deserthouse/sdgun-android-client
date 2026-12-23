package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.BoardListRepository
import io.github.deserthouse.sdgun.data.repository.FeedTarget
import io.github.deserthouse.sdgun.data.repository.NewsRepository
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.feature.community.BoardViewModel
import io.github.deserthouse.sdgun.feature.community.SearchOwner
import io.github.deserthouse.sdgun.feature.thread.ContentBlock
import io.github.deserthouse.sdgun.feature.thread.ThreadViewModel
import io.github.deserthouse.sdgun.feature.thread.parseContentBlocks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 安卓 2.6.3（2026-12-12）的检查里**只用到 2.6.2 就有的接口**的那一部分。
 * 单独放一个文件是为了取红：把它和 ThreadContentTest 改过的那一条放到 2.6.2 的产品源码上跑，下面标「应红」的要红，
 * 证明检查会红、毛病在旧代码上属实；标「老行为」的是没改过的行为，两边都该绿。
 * 用到新接口的检查在 Release263Test（2.6.2 的源码上编译不过，不参加取红）。
 */
class Release263CompatTest {

    // ── 公共夹具 ──

    private fun floor(fl: Int, page: Int) = ThreadRepository.Floor(
        pid = fl.toLong(), floor = fl, authorName = null, authorId = null, avatarUrl = null,
        contentHtml = "", pics = emptyList(), createTime = null, applaudCount = null,
        isPublisher = false, page = page,
    )

    private fun op(tid: Long) = ThreadRepository.ThreadOP(
        tid = tid, pid = tid, fid = 9L, title = "t", contentHtml = "", authorName = null,
        authorId = 7L, avatarUrl = null, createTime = null, viewCount = null,
        replyCount = null, pics = emptyList(),
    )

    /** 倒序的第 [p] 页（每页 10 楼，共 5 页）：第 1 页是 50 ~ 41 楼，第 2 页 40 ~ 31，第 3 页 30 ~ 21 */
    private fun descPage(p: Int) = ThreadRepository.FloorsPage(
        (0 until 10).map { floor(50 - 10 * (p - 1) - it, p) }, p, 5,
    )

    private suspend fun await(vm: ThreadViewModel, ticks: Int = 400, cond: () -> Boolean) {
        var n = 0
        while (!cond() && n++ < ticks) delay(5)
    }

    private fun loaded(vm: ThreadViewModel): List<ThreadRepository.Floor> =
        (vm.floorsState as? UiState.Data<ThreadRepository.FloorsPage>)?.value?.floors ?: emptyList()

    private fun src(path: String) =
        java.io.File("src/main/java/io/github/deserthouse/sdgun/$path").readText()

    // ── R6-A03 倒序下跳楼，排序被改回正序（应红）──

    @Test
    fun `R6-A03 倒序下跳楼 排序不变 按倒序逐页取 定位到目标`() = runBlocking {
        val calls = mutableListOf<Triple<Int, Boolean, Long?>>()   // (页, 倒序, 作者过滤)
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, desc, aid ->
                calls.add(Triple(p, desc, aid))
                descPage(p)
            },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        await(vm) { vm.floorsState is UiState.Data<*> }
        vm.toggleOrder(1)
        assertTrue("前提：已经是倒序", vm.descending)
        calls.clear()
        vm.jumpTo(1, targetFloor = 25)           // 在倒序的第 3 页，没加载过
        await(vm) { vm.pendingLocate != null || vm.jumpState is ThreadViewModel.JumpState.NotFound }
        assertTrue("跳楼之后还是倒序（原来被悄悄改回正序；实际 descending=${vm.descending}）", vm.descending)
        assertEquals("第 1 页没有重取；从第 2 页取到第 3 页就停", listOf(2, 3), calls.map { it.first })
        assertTrue("每一次都是按倒序取的、不带只看楼主的作者过滤（实际 $calls）", calls.all { it.second && it.third == null })
        assertEquals("定位到 25 楼", 25L, vm.pendingLocate)
        assertEquals("列表还是倒序的 50 → 21，没有重复、没有混进正序的页",
            (50 downTo 21).map { it.toLong() }, loaded(vm).map { it.pid })
        assertEquals(ThreadViewModel.JumpState.Idle, vm.jumpState)
        assertEquals("才取到第 3 页，尾行还是「还有更多」", ThreadViewModel.Footer.More, vm.footer)
    }

    @Test
    fun `R6-A03 只看楼主加倒序下跳楼 只重置只看楼主 第 1 页重取 排序不动`() = runBlocking {
        val calls = mutableListOf<Triple<Int, Boolean, Long?>>()
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, desc, aid ->
                calls.add(Triple(p, desc, aid))
                descPage(p)
            },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        await(vm) { vm.floorsState is UiState.Data<*> }
        vm.toggleOrder(1)
        vm.togglePoster(1)
        assertTrue(vm.descending && vm.posterOnly)
        calls.clear()
        vm.jumpTo(1, targetFloor = 25)
        await(vm) { vm.pendingLocate != null || vm.jumpState is ThreadViewModel.JumpState.NotFound }
        assertFalse("只看楼主被重置（目标可能不是楼主的楼层）", vm.posterOnly)
        assertTrue("排序不动（实际 descending=${vm.descending}）", vm.descending)
        assertEquals("关掉只看楼主之后第 1 页重取（不带作者过滤），再取第 2、3 页", listOf(1, 2, 3), calls.map { it.first })
        assertTrue(calls.all { it.second && it.third == null })
        assertEquals(25L, vm.pendingLocate)
    }

    @Test
    fun `老行为 已加载的楼层里命中 就地定位 什么都不动`() = runBlocking {
        val calls = mutableListOf<Int>()
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, _, _ -> calls.add(p); descPage(p) },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        await(vm) { vm.floorsState is UiState.Data<*> }
        vm.toggleOrder(1)
        calls.clear()
        vm.jumpTo(1, targetFloor = 45)           // 倒序第 1 页里
        assertEquals(45L, vm.pendingLocate)
        assertTrue("就地定位不发请求", calls.isEmpty())
        assertTrue(vm.descending)
    }

    // ── R6-A04 搜索框清空后结果区还留着上一次的「未找到」（应红）──

    @Test
    fun `R6-A04 清空搜索框 结果区回到初始提示`() = runBlocking {
        val owner = SearchOwner(CoroutineScope(Dispatchers.Unconfined))
        owner.query = "zzz"
        owner.search(searchTopics = { emptyList() }, searchUsers = { emptyList() })
        assertEquals(UiState.Empty("未找到相关圈子"), owner.topics)
        owner.query = ""
        assertEquals("清空之后是初始提示，不是上一次的「未找到」", UiState.Empty("输入关键词搜索圈子"), owner.topics)
        owner.query = "zzz"
        owner.mode = 1
        owner.search(searchTopics = { emptyList() }, searchUsers = { emptyList() })
        assertEquals(UiState.Empty("未找到相关用户"), owner.users)
        owner.query = "   "
        assertEquals(UiState.Empty("输入关键词搜索用户"), owner.users)
    }

    @Test
    fun `R6-A04 在途的那一次搜索在清空之后不再落结果`() = runBlocking {
        val owner = SearchOwner(CoroutineScope(Dispatchers.Unconfined))
        val gate = CompletableDeferred<Unit>()
        owner.query = "slow"
        owner.search(searchTopics = { gate.await(); emptyList() }, searchUsers = { emptyList() })
        assertTrue("前提：圈子那一次在路上", owner.topics is UiState.InitialLoading)
        owner.query = ""
        gate.complete(Unit)
        delay(50)
        assertEquals("清空之后晚到的结果不落下来", UiState.Empty("输入关键词搜索圈子"), owner.topics)
    }

    // ── R7-13 外站的文件链接显示成「附件」（应红）──

    @Test
    fun `R7-13 只有论坛主机上的文件链接才是附件块`() {
        fun kind(href: String) =
            parseContentBlocks(5L, "<a href=\"$href\">x</a>").map { it::class.simpleName }
        assertEquals(listOf("Attachment"), kind("https://bbs.sdgun.com.cn/data/attachment/forum/kit.zip"))
        assertEquals(listOf("Attachment"), kind("https://app.sdgun.com.cn/files/kit.pdf"))
        assertEquals(listOf("Attachment"), kind("http://bbs.sdgun.com.cn:8080/a.docx"))
        assertEquals(listOf("Attachment"), kind("https://BBS.SDGUN.COM.CN/a.rar"))
        // 下面这些原来都画成「附件」：一点就交给系统下载器，不显示地址、不确认
        assertEquals("外站的 zip", listOf("Link"), kind("https://f.example/files/kit.zip"))
        assertEquals("外站的 apk", listOf("Link"), kind("https://f.example/官方更新包.apk"))
        assertEquals("论坛域名后面还挂着别的", listOf("Link"), kind("https://bbs.sdgun.com.cn.f.example/kit.zip"))
        assertEquals("用户信息那段伪装成论坛主机", listOf("Link"), kind("https://bbs.sdgun.com.cn@f.example/kit.zip"))
        assertEquals("路径里带着论坛主机", listOf("Link"), kind("https://f.example/bbs.sdgun.com.cn/kit.zip"))
        assertEquals("查询串里带着论坛主机", listOf("Link"), kind("https://f.example/kit.zip?ref=bbs.sdgun.com.cn"))
        assertEquals("反斜杠", listOf("Link"), kind("https://bbs.sdgun.com.cn\\@f.example/kit.zip"))
        assertEquals("图床这一族不是论坛主机", listOf("Link"), kind("http://picapp.sdgun.net/x.zip"))
        // 文字照旧留着，地址照旧是原地址
        val link = parseContentBlocks(6L, "<a href=\"https://f.example/kit.zip\">套件</a>").single() as ContentBlock.Link
        assertEquals("套件", link.text)
        assertEquals("https://f.example/kit.zip", link.url)
    }

    // ── R7-14 资讯链接靠子串判断「站内」（应红）──

    private fun feedTarget(link: String) =
        NewsRepository.parseItem(JSONObject().put("id", 1).put("link", link).put("type", 6))?.target

    @Test
    fun `R7-14 资讯链接按主机判站内 地址里带着站方域名的外站地址不算`() {
        assertTrue(feedTarget("https://example.com/page?ref=sdgun.net") is FeedTarget.External)
        assertTrue(feedTarget("https://example.com/sdgun.com.cn.html") is FeedTarget.External)
        assertTrue(feedTarget("https://sdgun.net.example.com/x") is FeedTarget.External)
        assertTrue(feedTarget("https://example.com/page?u=app.sdgun.com.cn") is FeedTarget.External)
        assertTrue(feedTarget("https://mag1.sdgun.net/mag/info/v2/channel/detail?id=1") is FeedTarget.Article)
        assertTrue(feedTarget("https://app.sdgun.com.cn/mag/circle/v1/other?x=1") is FeedTarget.Article)
        assertTrue(feedTarget("https://bbs.sdgun.com.cn/forum.php?mod=guide&view=hot") is FeedTarget.Article)
        // 帖页那两个形态在更前面就被接成原生帖页，两边一样
        assertTrue(feedTarget("https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=9") is FeedTarget.Thread)
        assertTrue(feedTarget("https://example.com/mag/circle/v1/forum/threadViewPage?tid=9") is FeedTarget.External)
    }

    // ── R8-14 板块页空态里的下拉刷新（应红）──

    private fun emptyPage(hint: String? = null) =
        BoardListRepository.PageResult(emptyList(), 1, 1, emptyHint = hint)

    private fun oneRow() = BoardListRepository.PageResult(
        listOf(BoardListRepository.ThreadRow(
            tid = 1, title = "t", authorName = null, authorId = null, avatarUrl = null, coverUrl = null,
            replyCount = null, viewCount = null, lastReplyTime = null, isTop = false, isDigest = false,
            applaudCount = null,
        )), 1, 1,
    )

    /** 板块页的取数函数：[gated] 为 true 的那一次请求卡在门后（中间态才看得到——取数不挂起的话，发出去就做完了），放行后回 [answer] */
    private class Gated(private val answer: () -> BoardListRepository.PageResult?) {
        var gated = false
        private var gate = CompletableDeferred<Unit>()

        val fetch: suspend (Long, Int, String, String) -> BoardListRepository.PageResult? = { _, _, _, _ ->
            if (gated) {
                gated = false
                gate.await()
            }
            answer()
        }

        fun open() {
            gate.complete(Unit)
            gate = CompletableDeferred()
        }
    }

    @Test
    fun `R8-14 空态里下拉刷新 是刷新中 不是骨架屏 取不到有重试 取到了换内容`() = runBlocking {
        var answer: BoardListRepository.PageResult? = emptyPage("这个分类最近没有帖子")
        val g = Gated { answer }
        val vm = BoardViewModel(CoroutineScope(Dispatchers.Unconfined), fetchPage = g.fetch, fetchMeta = { null })
        vm.start(1)
        delay(20)
        assertEquals(UiState.Empty("这个分类最近没有帖子"), vm.listState)
        answer = null
        g.gated = true
        vm.refresh(1)
        assertEquals("下拉的那一下之后是「刷新中」，带着原来那句话（原来回到骨架屏，而且空态那一支根本拉不动）",
            UiState.Refreshing(BoardListRepository.PageResult(emptyList(), 1, 1, emptyHint = "这个分类最近没有帖子")),
            vm.listState)
        g.open()
        delay(20)
        // 批 V1-b（审查报告 §二十八.4 第 2、9 条，2026-12-22）：刷新没取到，那一句话留着，上面加一条「刷新失败」带重试
        // （原来整页换成「板块加载失败」——重试还在，但「这个分类最近没有帖子」和「查看全部分类」都没了）
        val stale = vm.listState as UiState.Stale<BoardListRepository.PageResult>
        assertEquals("刷新没取到：还是空态那张脸的数据", BoardListRepository.PageResult(emptyList(), 1, 1, emptyHint = "这个分类最近没有帖子"), stale.stale)
        assertEquals("刷新失败，可重试", stale.error)
        answer = oneRow()
        vm.refresh(1)
        delay(20)
        assertEquals("空板块后来有了帖子，下拉就看到了", 1, (vm.listState as UiState.Data<BoardListRepository.PageResult>).value.rows.size)
    }

    @Test
    fun `老行为 失败页上的重试还是骨架屏 有行的时候下拉保留旧行`() = runBlocking {
        var answer: BoardListRepository.PageResult? = null
        val g = Gated { answer }
        val vm = BoardViewModel(CoroutineScope(Dispatchers.Unconfined), fetchPage = g.fetch, fetchMeta = { null })
        vm.start(1)
        delay(20)
        assertEquals(UiState.RetryableError("板块加载失败"), vm.listState)
        g.gated = true
        vm.refresh(1)
        assertEquals("失败页点重试：骨架屏", UiState.InitialLoading, vm.listState)
        g.open()
        delay(20)
        answer = oneRow()
        vm.refresh(1)
        delay(20)
        answer = null
        g.gated = true
        vm.refresh(1)
        assertTrue("有旧行的时候下拉：旧行留着（Refreshing）", vm.listState is UiState.Refreshing<*>)
        g.open()
        delay(20)
        assertTrue("没取到：旧行还在（Stale）", vm.listState is UiState.Stale<*>)
    }

    // ── 接线锁（读源码）：界面上的接线 JVM 测不到，只钉得住「谁接谁」（应红）──

    @Test
    fun `R7-21 接线锁 提交写操作的入口把被作废的那一下也交给界面`() {
        val act = src("MainActivity.kt")
        val body = act.substringAfter("fun submitMutation(").substringBefore("// A24-06：读态迁入 ThreadViewModel")
        assertTrue("submitMutation 里要用 submitRendering（原来只拿回调渲染，登录代际一变按钮停在「进行中」）",
            body.contains("MutationRunner.submitRendering("))
        assertFalse("submitMutation 里不再直接调 submit", body.contains("MutationRunner.submit("))
        assertTrue("点赞 / 收藏的回调要接住 Draft", act.contains("MutationState.Draft ->"))
    }

    @Test
    fun `R8-12 接线锁 我的回复 关注粉丝那一组 收藏三处的去登录接到了登录页`() {
        val act = src("MainActivity.kt")
        val wired = Regex("""onLogin = \{ navController\.navigate\("login"\) \}""").findAll(act).count()
        assertTrue("去登录的接线至少 5 处（发帖面板、用户主页、我的回复、关注 / 粉丝那一组、收藏）；实际 $wired", wired >= 5)
        val pages = src("feature/profile/PeoplePages.kt")
        assertTrue(pages.contains("""Text(if (onLogin != null) "去登录" else "返回去登录")"""))
        assertTrue(src("feature/profile/MyRepliesPage.kt").contains("""Center("登录后可查看我的回复", "去登录", onLogin)"""))
    }

    @Test
    fun `R8-14 与标题兜底的接线锁`() {
        val page = src("feature/community/BoardPage.kt")
        assertTrue("空态那一支包着下拉刷新", page.contains("is UiState.Empty -> BoardEmpty("))
        // 2026-12-12 上机抓到的：包着还不够——里面得是会滚动的控件，拖动才交得上来（下拉刷新是嵌套滚动）。
        // 第一版 BoardEmpty 里是一个不滚动的 Column，这条锁是绿的，屏上写「下拉可以刷新」、拉了没反应（av25 D2）
        val emptyBody = page.replace("\r\n", "\n").substringAfter("private fun BoardEmpty(").substringBefore("\n}\n")
        assertTrue("空态里那一句话装在会滚动的列表里", emptyBody.contains("LazyColumn("))
        assertTrue("顶栏的名字没有就写「板块」", page.contains("boardDisplayName(meta?.name)"))
        assertTrue("路由给的备用名字也过这一句", src("MainActivity.kt").contains("boardDisplayName("))
        assertTrue("视频面板的状态行左右留白", src("feature/media/VideoPlayerSheet.kt").contains(".padding(horizontal = 16.dp)"))
    }
}
