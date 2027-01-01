package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.feature.thread.ThreadViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 批 F 里「在没改的源码上先跑红」的那一组：只读源码的锁（接线在不在），和只用旧接口就写得出来的两条行为用例（E1、E2）。
 * 这一组不引用本批新加的接口，所以能在批 F 之前的源码上编译、跑——那时它条条是红的（2027-01-01 在 HEAD 导出的一份上跑过，
 * 记录在审查报告 §三十七）。行为类的其余用例在 [BatchFTest]。
 */
class BatchFOldSourceRedTest {

    private fun src(path: String) = File("src/main/java/io/github/deserthouse/sdgun/$path").readText().replace("\r\n", "\n")

    private fun span(s: String, start: String, end: String): String {
        val a = s.indexOf(start)
        if (a < 0) return ""
        val b = s.indexOf(end, a)
        return if (b < 0) s.substring(a) else s.substring(a, b)
    }

    private fun has(s: String, pattern: String) = Regex(pattern).containsMatchIn(s)

    private fun floor(pid: Long, fl: Int, page: Int = 1) = ThreadRepository.Floor(
        pid = pid, floor = fl, authorName = null, authorId = null, avatarUrl = null,
        contentHtml = "", pics = emptyList(), createTime = null, applaudCount = null,
        isPublisher = false, page = page,
    )

    private fun page(p: Int, total: Int) = ThreadRepository.FloorsPage(
        listOf(floor(p * 10L + 1, p, p), floor(p * 10L + 2, p + 1, p)), p, total,
    )

    private fun op(tid: Long) = ThreadRepository.ThreadOP(
        tid = tid, pid = tid, fid = 9L, title = "t", contentHtml = "", authorName = null,
        authorId = 7L, avatarUrl = null, createTime = null, viewCount = null,
        replyCount = null, pics = emptyList(),
    )

    // ══ E 跳楼等首屏（独立复审 R2-09）——只用旧接口 ──

    @Test
    fun `E1 跳楼 首屏比十秒还慢才到 第1页上的那一楼照样找到 不报未找到`() = runBlocking {
        // 老代码等首屏最多 200 轮（生产是 200 × 50 毫秒 = 10 秒）；这里一轮 1 毫秒，首屏 3.5 秒后才到——
        // 老代码等不到就报「未找到」且不再改口；新代码等到首屏到了，在第 1 页上找到这一楼
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, _, _ -> if (p == 1) { delay(3500); page(1, 3) } else page(p, 3) },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        vm.jumpTo(1, targetPid = 11L)   // 这一楼在第 1 页上；此刻首屏还没到
        var n = 0
        while (vm.jumpState is ThreadViewModel.JumpState.Searching && n++ < 2000) delay(5)
        delay(30)
        assertTrue("找到并定位（实际 jumpState=${vm.jumpState}）", vm.pendingLocate == 11L)
        assertTrue(vm.jumpState is ThreadViewModel.JumpState.Idle)
    }

    @Test
    fun `E2 跳楼 第1页没取到 报的是没加载出来 不是未找到`() = runBlocking {
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, _, _ -> if (p == 1) null else page(p, 3) },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        vm.jumpTo(1, targetPid = 11L)
        var n = 0
        while (vm.jumpState is ThreadViewModel.JumpState.Searching && n++ < 2000) delay(5)
        assertTrue("首屏失败要说成没加载出来（实际 ${vm.jumpState}）", vm.jumpState is ThreadViewModel.JumpState.PageFailed)
        assertFalse(vm.jumpState is ThreadViewModel.JumpState.NotFound)
    }

    // ══ 源码锁 ──

    @Test
    fun `B 源码锁 回复成功之后调的是 afterReply 不是 retryFloors`() {
        val m = src("MainActivity.kt")
        val send = span(m, "onSend = { text, imageAids, video ->", "onDismiss = { replyOpen = false }")
        assertTrue("发送那一段里是 afterReply", send.contains("tvm.afterReply(tid)"))
        assertFalse("发送那一段里不再有 retryFloors", send.contains("retryFloors("))
    }

    @Test
    fun `G 源码锁 板块列表 板块元数据 帖子与楼层的请求按登录状态带头 登录后回到那一页重取`() {
        val b = src("data/repository/BoardListRepository.kt")
        assertEquals2("板块列表与板块元数据各走一次 readBody", 2, Regex("""SdApi\.readBody\(""").findAll(b).count())
        val t = src("data/repository/ThreadRepository.kt")
        assertTrue("帖子与楼层走同一个 get", has(t, """private fun get\(url: String\): String\? = try \{[\s\S]{0,400}SdApi\.readBody\(url\)"""))
        val v = src("feature/community/BoardViewModel.kt")
        assertTrue(has(v, """fun ensureStarted\(fid: Long\) \{[\s\S]{0,200}lockedOut && signedIn\(\)"""))
        // 带身份的代价要兜住：令牌过期了（1001）按游客再取一次，读接口不能因为带了身份反而读不了
        val a = src("core/network/SdApi.kt")
        assertTrue(has(a, """val withIdentity = fetchBody\(url, identityUa\(token\), connectTimeoutMs, readTimeoutMs\) \?: return null\s*if \(!loginExpired\(withIdentity\)\) return withIdentity"""))
        assertTrue(has(a, """return fetchBody\(url, PLAIN_WEB_UA, connectTimeoutMs, readTimeoutMs\)\?\.let\(::withoutApplaud\) \?: withIdentity"""))
        assertTrue("游客取到的（没登录的那一支）也摘 is_applaud", has(a, """if \(token\.isNullOrBlank\(\)\) \{\s*return fetchBody\(url, PLAIN_WEB_UA, connectTimeoutMs, readTimeoutMs\)\?\.let\(::withoutApplaud\)"""))
    }

    private fun assertEquals2(msg: String, expected: Int, actual: Int) =
        org.junit.Assert.assertEquals(msg, expected, actual)

    @Test
    fun `H2 源码锁 抓包里抄来的设备号与签名不再出现在源码里 六处都走 SdApi_identityUa`() {
        val files = listOf("data/repository/BoardRepository.kt", "data/repository/BoardListRepository.kt",
            "data/repository/ThreadRepository.kt", "data/repository/ProfileRepository.kt",
            "core/mutation/Mutation.kt", "feature/thread/QiniuUpload.kt")
        for (f in files) {
            val s = src(f)
            assertFalse("$f 里还有抄来的设备号", s.contains("koPx4DY3tw7hrg5nKpSmc3"))
            assertFalse("$f 里还有抄来的签名", s.contains("88af41c4c24832860d97d44e436f8842"))
            assertTrue("$f 走 SdApi.identityUa", s.contains("SdApi.identityUa("))
        }
        val p = src("data/repository/AppPrefs.kt")
        assertTrue("utdid 只有一个来源", p.contains("val utdid: String get() = io.github.deserthouse.sdgun.core.network.SdApi.utdid()"))
        assertFalse("缺键回空串那一句死代码里的生成不在了", p.contains("SdApi.newUtdid("))
    }

    @Test
    fun `C 源码锁 帖子页每拿到一批对一遍 确认成功才写 收藏页取到行就记`() {
        val m = src("MainActivity.kt")
        val thread = span(m, "composable(\"thread/", "composable(\"messages\")")
        assertTrue("帖子页对一批数据调一次 reconcile", has(thread, """WriteMemory\.reconcile\(\s*applaudedIds\.value, items, remembered, inFlight\)"""))
        assertTrue("收藏的初值取自记下来的", has(thread, """var collected by remember\(tid, draftOwner\) \{\s*mutableStateOf\(io\.github\.deserthouse\.sdgun\.core\.model\.WriteMemories\.get\(\)\.isCollected\(draftOwner, tid\)\)"""))
        assertEquals2("点赞确认成功、被驳回、取消赞确认：三处写记下来的", 3, Regex("""setApplauded\(draftOwner, pid, (true|false)\)""").findAll(thread).count())
        assertEquals2("收藏确认成功写一处", 1, Regex("""setCollected\(draftOwner, tid, true\)""").findAll(thread).count())
        assertTrue("楼层上点赞按钮的字走 likeLabel（读回的已赞也写「已赞」）",
            src("feature/thread/ThreadCards.kt").contains("likeLabel(applaudState.phase, applauded, count)"))
        val collect = span(m, "composable(\"profile/collect\")", "composable(\"messages/conversation")
        assertEquals2("收藏页取到行就记（首页与下一页各一处）", 2, Regex("""rememberCollects\((rows|fetched)\)""").findAll(collect).count())
        assertTrue("取消收藏确认了去掉", has(collect, """setCollected\(collectOwner, item\.tid, false\)"""))
        assertTrue("onCreate 接上偏好文件", m.contains("WriteMemories.init(applicationContext)"))
    }

    @Test
    fun `D 源码锁 举报不再跳出应用 改成应用里的一句说明 文字只有一处`() {
        val m = src("MainActivity.kt")
        assertFalse("站方那个已经不存在的举报页不再打开", m.contains("userReportView"))
        assertTrue(m.contains("onReport = { reportNote = true }"))
        assertTrue(has(m, """Text\(io\.github\.deserthouse\.sdgun\.feature\.thread\.REPORT_NOTE_TEXT\)"""))
        val r = File("src/main/java/io/github/deserthouse/sdgun/feature/thread/ReportNote.kt")
        assertTrue("ReportNote.kt 在", r.exists())
        val rt = if (r.exists()) r.readText().replace("\r\n", "\n") else ""
        assertTrue(rt.contains("""internal const val REPORT_NOTE_TEXT ="""))
        assertTrue(rt.contains("REPORT_NOTE_OK = \"知道了\""))
        // 界面上入口还在
        assertTrue(src("feature/thread/ThreadTopBar.kt").contains("listOf(\"分享\", \"举报\")"))
    }

    @Test
    fun `I 源码锁 渲染进程退出应用不关 换实例接着用`() {
        val w = src("web/ForumWebView.kt")
        assertTrue(has(w, """override fun onRenderProcessGone\(view: WebView, detail: android\.webkit\.RenderProcessGoneDetail\): Boolean \{[\s\S]{0,300}state\.onRendererGone\?\.invoke\(\)[\s\S]{0,60}return true"""))
        assertTrue(w.contains("var webView by mutableStateOf<WebView?>(null)"))
        val m = src("MainActivity.kt")
        assertTrue(has(m, """state\.onRendererGone = \{[\s\S]{0,700}webView = createForumWebView\(this, state, startUrl = null\)[\s\S]{0,80}state\.webView = webView"""))
        assertTrue("组合里读 state.webView", m.contains("state.webView?.let { AppRoot(prefs, state, it) }"))
        assertTrue("字号的键里有 webView", m.contains("LaunchedEffect(textZoom, webView)"))
        for ((f, anchor) in listOf("feature/community/HomeScreen.kt" to "onRetry = { webView.reload() }",
            "feature/h5/H5Pages.kt" to "LaunchedEffect(url) { webView.loadUrl(url) }")) {
            val s = src(f)
            assertTrue("$f 里挂载网页的地方按 webView 分键", has(s, """key\(webView\) \{\s*AndroidView\("""))
            assertTrue(f, s.contains(anchor))
        }
    }

    @Test
    fun `K 源码锁 大图缩略图先看正文长度 到线就改取向图床要缩好的那一份 正文一个字节没读`() {
        val s = src("core/image/SdImages.kt")
        val f = span(s, "private fun fetchInner(url: String, maxEdge: Int)", "private val RESIZABLE_IMAGE_HOSTS")
        assertTrue("打开第一个连接之后、读正文之前按正文长度改取",
            has(f, """val alt = if \(conn\.responseCode >= 400\) null else resizedUrlForLargeImage\(url, conn\.contentLengthLong, maxEdge\)"""))
        assertTrue("到线：断开、换缩过的地址重开；缩过的那一份取不到就退回原地址",
            has(f, """conn\.disconnect\(\)\s*val small = runCatching \{\s*readAndDecode\(openImageConnection\(alt, 8000, 12000, UA\), alt, maxEdge, resized = true\)\s*\}\.getOrNull\(\)\s*small \?: readAndDecode\(openImageConnection\(url, 8000, 12000, UA\), url, maxEdge, resized = false\)"""))
        assertTrue("读正文只在一处（换了地址之后仍按原来的边长解码）", Regex("""inputStream\.use""").findAll(f).count() == 1)
        assertTrue("缩图参数的写法只有一处", Regex("imageView2/0/w/\\${'$'}n/h/\\${'$'}n").findAll(s).count() == 1)
        assertTrue("只对两个图床、缩略图一档", has(s, """RESIZABLE_IMAGE_HOSTS = setOf\("picapp\.sdgun\.net", "sdgun\.ymgames\.com\.cn"\)""") && s.contains("maxEdge > RESIZE_MAX_EDGE"))
    }

    @Test
    fun `A 源码锁 页签行收没收跟着频道的滚动位置一起放在导航图之外`() {
        val f = src("feature/feed/FocusPage.kt")
        val feed = span(f, "private fun FocusFeed(", "private fun FeedList(")
        assertTrue("收了多少的初值取自记着的收放与高度", has(feed, """mutableIntStateOf\(if \(fold\?\.folded == true\) fold\.headerPx else 0\)"""))
        assertTrue("第一帧按上一次量到的高度摆", feed.contains("mutableIntStateOf(fold?.headerPx ?: 0)"))
        assertTrue("收尽与否同步到记着的", has(feed, """onCollapsedChange\(gone\)\s*fold\?\.folded = gone"""))
        assertTrue("量到的高度记下来", has(feed, """fold\.headerPx = it\.height\s*if \(fold\.folded\) collapsed = it\.height"""))
        assertTrue("类型里有 FocusFoldState", f.contains("class FocusFoldState"))
        val m = src("MainActivity.kt")
        assertTrue(m.contains("foldStates = focusFoldStates"))
        assertTrue("顶栏标题的初值取自记着的收放", has(m, """var focusCollapsed by remember\(channel\) \{\s*mutableStateOf\(focusFoldStates\[channel\]\?\.folded == true\)"""))
        assertTrue(has(m, """rememberSaveable\(saver = io\.github\.deserthouse\.sdgun\.feature\.feed\.FocusFoldState\.Saver\)"""))
    }
}
