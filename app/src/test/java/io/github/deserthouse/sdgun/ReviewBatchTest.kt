package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.image.avatarLetter
import io.github.deserthouse.sdgun.core.model.MutationResult
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.BoardListRepository
import io.github.deserthouse.sdgun.data.repository.DraftStore
import io.github.deserthouse.sdgun.data.repository.HtmlText
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import io.github.deserthouse.sdgun.feature.account.PrivacySettings
import io.github.deserthouse.sdgun.feature.community.BoardViewModel
import io.github.deserthouse.sdgun.feature.community.SearchOwner
import io.github.deserthouse.sdgun.feature.community.topBarResetNeeded
import io.github.deserthouse.sdgun.feature.thread.ContentBlock
import io.github.deserthouse.sdgun.feature.thread.cleanText
import io.github.deserthouse.sdgun.feature.thread.imageBox
import io.github.deserthouse.sdgun.feature.thread.parseContentBlocks
import io.github.deserthouse.sdgun.feature.thread.parseTallFixture
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-10 独立复审（tests/independent_review_20261210）里安卓 2.6.2 这一批的 JVM 反例。
 * 每条先对着 2.6.1 的代码红，再修绿；上机的反例在 tests/av24_review_batch.py。
 */
class ReviewBatchTest {

    // ── R1-01：板块列表把「响应不是预期的 JSON」当成合法空页 ──

    private fun threadJson(tid: Int) =
        """{"tid":$tid,"title":"帖子 $tid","user_id":7,"user_name":"甲","reply_count":"3","click":"20"}"""

    @Test
    fun `R1-01 正常的一页 解析出行 翻页依据是本页有行`() {
        val p = BoardListRepository.parsePage("""{"success":true,"code":0,"list":[${threadJson(1)},${threadJson(2)}]}""", 1)
        assertNotNull(p)
        assertEquals(listOf(1L, 2L), p!!.rows.map { it.tid })
        assertEquals(2, p.totalPages)
        assertFalse(p.authRequired)
        assertNull(p.errorMsg)
    }

    @Test
    fun `R1-01 翻过头的空页是合法空页 不是失败`() {
        // 2026-12-10 实测 fid=198&p=49：success=true，list 是空数组
        val p = BoardListRepository.parsePage("""{"success":true,"code":0,"list":[],"toplist":[]}""", 49)
        assertNotNull("到头之后的页不是失败", p)
        assertEquals(0, p!!.rows.size)
        assertEquals(49, p.totalPages)
    }

    @Test
    fun `R1-01 网关页和拦截页不是空板块`() {
        assertNull("HTML", BoardListRepository.parsePage("<html><body>gateway error</body></html>", 1))
        assertNull("纯文本", BoardListRepository.parsePage("403 Forbidden", 1))
        assertNull("JSON 数组", BoardListRepository.parsePage("[1,2]", 1))
        assertNull("空串", BoardListRepository.parsePage("", 1))
    }

    @Test
    fun `R1-01 成功却没有 list 数组 不是空板块`() {
        assertNull("没有 list", BoardListRepository.parsePage("""{"success":true}""", 1))
        assertNull("空对象", BoardListRepository.parsePage("{}", 1))
        assertNull("list 是 null", BoardListRepository.parsePage("""{"success":true,"list":null}""", 1))
        assertNull("list 不是数组", BoardListRepository.parsePage("""{"success":true,"list":"x"}""", 1))
        assertNull("换了键名", BoardListRepository.parsePage("""{"success":true,"threads":[]}""", 1))
    }

    @Test
    fun `R1-01 list 里有东西却一行都认不出来 按没取到报`() {
        // 字段改名（tid → id）：原来解析出 0 行，界面写「该板块暂无帖子」
        assertNull(
            BoardListRepository.parsePage("""{"success":true,"list":[{"id":1,"subject":"x"},{"id":2,"subject":"y"}]}""", 1),
        )
    }

    @Test
    fun `R1-01 站方拒绝按消息分型`() {
        val denied = BoardListRepository.parsePage("""{"success":false,"msg":"尚未登录","code":1}""", 1)
        assertNotNull(denied)
        assertTrue(denied!!.authRequired)
        assertEquals("尚未登录", denied.errorMsg)

        val missing = BoardListRepository.parsePage("""{"success":false,"msg":"论坛板块不存在999999","code":1}""", 1)
        assertNotNull(missing)
        assertFalse(missing!!.authRequired)
        assertEquals("论坛板块不存在999999", missing.errorMsg)

        val noMsg = BoardListRepository.parsePage("""{"success":false}""", 1)
        assertEquals("服务端拒绝访问", noMsg!!.errorMsg)
    }

    @Test
    fun `R1-01 parseRows 对形态不对仍回空列表 老调用方不变`() {
        assertEquals(emptyList<BoardListRepository.ThreadRow>(), BoardListRepository.parseRows("<html>"))
        assertEquals(1, BoardListRepository.parseRows("""{"list":[${threadJson(1)}]}""").size)
    }

    private fun rowPage(page: Int, tids: List<Long>) = BoardListRepository.PageResult(
        tids.map { tid ->
            BoardListRepository.ThreadRow(
                tid = tid, title = "t$tid", authorName = null, authorId = null,
                avatarUrl = null, coverUrl = null, replyCount = null, viewCount = null,
                lastReplyTime = null, isTop = false, isDigest = false, applaudCount = null,
            )
        }, page, 3,
    )

    // 已知问题 1（§十九 19.4）：后面某一页被站方拒绝时列表无声到头
    @Test
    fun `后面某一页被站方拒绝 尾部出失败行 行和游标不动 重试取的还是那一页`() = runBlocking {
        var p2Rejected = true
        val calls = mutableListOf<Int>()
        val vm = BoardViewModel(
            this,
            fetchPage = { _, page, _, _ ->
                calls.add(page)
                when {
                    page == 2 && p2Rejected -> BoardListRepository.PageResult(
                        rows = emptyList(), page = 2, totalPages = 2, authRequired = true, errorMsg = "尚未登录",
                    )
                    else -> rowPage(page, listOf((page * 10).toLong()))
                }
            },
            fetchMeta = { null },
        )
        vm.start(1)
        delay(150)
        vm.loadMore(1)
        delay(150)
        val st = vm.listState as UiState.Data<BoardListRepository.PageResult>
        assertEquals("已有的行不动", listOf(10L), st.value.rows.map { it.tid })
        assertEquals("写站方给的原因", "下一页没有取到：尚未登录", vm.appendError)
        assertFalse(vm.paging)
        p2Rejected = false
        vm.loadMore(1)
        delay(150)
        assertEquals(listOf(10L, 20L), (vm.listState as UiState.Data<BoardListRepository.PageResult>).value.rows.map { it.tid })
        assertNull(vm.appendError)
        assertEquals(listOf(1, 2, 2), calls)
    }

    @Test
    fun `第一页形态不对 按失败呈现 不写暂无帖子`() = runBlocking {
        val vm = BoardViewModel(this, fetchPage = { _, _, _, _ -> null }, fetchMeta = { null })
        vm.start(1)
        delay(150)
        val st = vm.listState
        assertTrue("失败带重试，不是空态", st is UiState.RetryableError)
        assertFalse(st is UiState.Empty)
    }

    // ── 故障注入（上机脚本 av24 用；这里验注入的东西走的是同一条解析、用完就清）──

    @Test
    fun `注入的 HTML 错误页按没取到报 用完就清`() = runBlocking {
        BoardListRepository.fault = BoardListRepository.Fault("malformed", 1)
        assertNull(BoardListRepository.fetchPage(153, 1))
        assertNull(BoardListRepository.fault)
    }

    @Test
    fun `注入的被拒绝页带站方的原因`() = runBlocking {
        BoardListRepository.fault = BoardListRepository.Fault("rejected", 1)
        val pr = BoardListRepository.fetchPage(153, 1)!!
        assertTrue(pr.authRequired)
        assertEquals("尚未登录", pr.errorMsg)
        assertNull(BoardListRepository.fault)
    }

    // ── R7-01：收藏列表的键 ──

    @Test
    fun `R7-01 收藏记录的编号没有就是空的 不回落成标题`() {
        val rows = ProfileRepository.parseCollectList(
            """{"success":true,"list":[
                {"id":101,"title":"同一篇","link":"https://bbs/x"},
                {"title":"同一篇","link":"https://bbs/x"},
                {"key":202,"name":"只有名字","createTimeStr":"2026-12-10"}
            ]}""",
        )!!
        assertEquals(listOf("101", "", "202"), rows.map { it.key })
        assertEquals(listOf("同一篇", "同一篇", "只有名字"), rows.map { it.title })
        assertEquals("2026-12-10", rows[2].timeText)
    }

    @Test
    fun `R7-01 同标题的两条收藏 各自是独立的一行`() {
        val keys = io.github.deserthouse.sdgun.core.designsystem.ListKeys.of(
            listOf("12" to "教程", "13" to "教程", "" to "教程", "" to "教程"),
        ) { it.first.ifBlank { it.second } }
        assertEquals(listOf("12", "13", "教程", "教程#3"), keys)
    }

    // ── R2-01 的顺手项：投稿草稿的分隔符写成转义，值不变 ──

    @Test
    fun `R2-01 投稿草稿写进去再读出来 标题和正文都是原来的`() {
        assertEquals("测试" to "你好", io.github.deserthouse.sdgun.data.repository.DraftStore.decodePost(
            io.github.deserthouse.sdgun.data.repository.DraftStore.encodePost("测试", "你好")))
        assertEquals("" to "", io.github.deserthouse.sdgun.data.repository.DraftStore.decodePost(""))
        assertEquals("" to "", io.github.deserthouse.sdgun.data.repository.DraftStore.decodePost("没有分隔符的旧值"))
        // 标题看着像分隔符、正文里带反斜杠，都不影响
        assertEquals("\\u0001" to "正文\\n", io.github.deserthouse.sdgun.data.repository.DraftStore.decodePost(
            io.github.deserthouse.sdgun.data.repository.DraftStore.encodePost("\\u0001", "正文\\n")))
    }

    @Test
    fun `R2-01 存下来的那一串和旧版本一样 旧草稿读得回`() {
        // 旧版本写的是「标题 + 原始 U+0001 + 正文」
        assertEquals("标题" + "\u0001" + "正文",
            io.github.deserthouse.sdgun.data.repository.DraftStore.encodePost("标题", "正文"))
        assertEquals("标题" to "正文",
            io.github.deserthouse.sdgun.data.repository.DraftStore.decodePost("标题" + "\u0001" + "正文"))
    }

    // ── R7-04：用户资料里的三个隐私字段 ──

    @Test
    fun `R7-04 用户资料里的隐私设置字段 解析成三项的值 认不出的是 null`() {
        val p = ProfileRepository.parseUserInfo(
            """{"data":{"user_id":42,"name":"甲","hide_active":1,"hide_distance":-1,"privacy":3}}""",
        )!!
        assertEquals(true, p.hideActive)
        assertEquals(false, p.hideDistance)
        assertEquals(3, p.homePrivacy)
        val shown = PrivacySettings(p.hideActive, p.hideDistance, p.homePrivacy)
        assertEquals(false, shown.homeVisibleToAll)
        assertEquals("仅粉丝", shown.homeLevelText)

        val odd = ProfileRepository.parseUserInfo(
            """{"data":{"user_id":42,"name":"甲","hide_active":"0","privacy":99}}""",
        )!!
        assertNull("0 不是官方的 1 / -1", odd.hideActive)
        assertNull("没有这个字段", odd.hideDistance)
        assertEquals(99, odd.homePrivacy)
        assertNull("认不出的分级", PrivacySettings(odd.hideActive, odd.hideDistance, odd.homePrivacy).homeVisibleToAll)

        val none = ProfileRepository.parseUserInfo("""{"data":{"user_id":42,"name":"甲"}}""")!!
        assertNull(none.hideActive)
        assertNull(none.homePrivacy)
    }

    @Test
    fun `R7-04 主页谁能看 没设置过和所有人可见都算开 别的档算关`() {
        for (level in listOf(1, -1)) {
            assertEquals("分级 $level", true, PrivacySettings(null, null, level).homeVisibleToAll)
        }
        for (level in listOf(2, 3, 4, 5)) {
            assertEquals("分级 $level", false, PrivacySettings(null, null, level).homeVisibleToAll)
        }
        assertNull(PrivacySettings(null, null, null).homeVisibleToAll)
        assertNull(PrivacySettings(null, null, 77).homeVisibleToAll)
        assertEquals("所有人", PrivacySettings.levelText(-1))
        assertEquals("仅互相关注的人", PrivacySettings.levelText(5))
        assertNull(PrivacySettings.levelText(0))
    }

    // ── R7-03 / R7-18：安全与隐私页的状态 ──

    private val confirmed: suspend (Int, Int) -> MutationResult = { _, _ -> MutationResult.Confirmed("ok") }
    private val homeConfirmed: suspend (Int) -> MutationResult = { MutationResult.Confirmed("ok") }
    private val fromServer = PrivacySettings(hideActive = true, hideDistance = false, homePrivacy = PrivacySettings.HOME_FANS)

    @Test
    fun `R7-04 进页面先读 读到什么就是什么`() = runBlocking {
        var reads = 0
        val owner = io.github.deserthouse.sdgun.feature.account.PrivacyOwner(
            CoroutineScope(Dispatchers.Unconfined), confirmed, homeConfirmed,
            loadSettings = { reads++; fromServer },
        )
        assertNull("还没读，不能有值", owner.settings)
        owner.load()
        assertEquals(1, reads)
        assertFalse(owner.loading)
        assertFalse(owner.loadFailed)
        assertEquals(fromServer, owner.settings)
    }

    @Test
    fun `R7-04 读不到就是读不到 不拿写死的初值冒充`() = runBlocking {
        val owner = io.github.deserthouse.sdgun.feature.account.PrivacyOwner(
            CoroutineScope(Dispatchers.Unconfined), confirmed, homeConfirmed, loadSettings = { null },
        )
        owner.load()
        assertTrue(owner.loadFailed)
        assertFalse(owner.loading)
        assertNull(owner.settings)
    }

    @Test
    fun `R7-03 站方拒绝了 值不动 留下原因`() = runBlocking {
        val owner = io.github.deserthouse.sdgun.feature.account.PrivacyOwner(
            CoroutineScope(Dispatchers.Unconfined),
            setPrivacy = { _, _ -> MutationResult.Rejected(403, "权限不足") },
            setHomeVisible = homeConfirmed, loadSettings = { fromServer },
        )
        owner.load()
        owner.toggle(2, true)
        assertEquals("没确认就不改", fromServer, owner.settings)
        assertEquals("权限不足", owner.error)
        assertNull(owner.pendingType)
    }

    @Test
    fun `R7-03 确认了才改 三项各改各的`() = runBlocking {
        val sent = mutableListOf<Pair<Int, Int>>()
        var homeSent = 0
        val owner = io.github.deserthouse.sdgun.feature.account.PrivacyOwner(
            CoroutineScope(Dispatchers.Unconfined),
            setPrivacy = { type, privacy -> sent.add(type to privacy); MutationResult.Confirmed("ok") },
            setHomeVisible = { homeSent = it; MutationResult.Confirmed("ok") },
            loadSettings = { fromServer },
        )
        owner.load()
        owner.toggle(1, false)
        assertEquals(1 to -1, sent.single())
        assertEquals(false, owner.settings!!.hideActive)
        assertEquals("别的两项不动", false, owner.settings!!.hideDistance)
        assertEquals(3, owner.settings!!.homePrivacy)
        owner.toggle(3, true)
        assertEquals("主页可见 = 所有人那一档", PrivacySettings.HOME_ALL, homeSent)
        assertEquals(true, owner.settings!!.homeVisibleToAll)
        owner.toggle(3, false)
        assertEquals("主页不可见 = 仅自己那一档（官方的分级里没有 -1）", PrivacySettings.HOME_SELF, homeSent)
        assertEquals(false, owner.settings!!.homeVisibleToAll)
        assertNull(owner.error)
    }

    @Test
    fun `R7-03 结果未知 再读一次 以站方现在的为准`() = runBlocking {
        var reads = 0
        val owner = io.github.deserthouse.sdgun.feature.account.PrivacyOwner(
            CoroutineScope(Dispatchers.Unconfined),
            setPrivacy = { _, _ -> MutationResult.OutcomeUnknown },
            setHomeVisible = homeConfirmed,
            // 第二次读（出事之后的那一次）：站方其实已经改了
            loadSettings = { reads++; if (reads == 1) fromServer else fromServer.copy(hideActive = false) },
        )
        owner.load()
        owner.toggle(1, false)
        assertEquals("按重新读到的显示", 2, reads)
        assertEquals(false, owner.settings!!.hideActive)
        assertTrue(owner.error!!.contains("没有明确答复"))
    }

    @Test
    fun `R7-18 提交在协程里 立刻返回 同一时间只提交一项`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var writes = 0
        val owner = io.github.deserthouse.sdgun.feature.account.PrivacyOwner(
            CoroutineScope(Dispatchers.Unconfined),
            setPrivacy = { _, _ -> writes++; gate.await(); MutationResult.Confirmed("ok") },
            setHomeVisible = homeConfirmed, loadSettings = { fromServer },
        )
        owner.load()
        owner.toggle(1, false)
        assertEquals("函数立刻返回，请求还在路上", 1, writes)
        assertEquals(1, owner.pendingType)
        assertFalse("路上的那一下先按要去的方向显示", owner.pendingOn)
        assertEquals("值还没改", true, owner.settings!!.hideActive)
        owner.toggle(2, true)
        owner.toggle(1, true)
        assertEquals("在提交时再点，不发请求", 1, writes)
        gate.complete(Unit)
        assertNull(owner.pendingType)
        assertEquals(false, owner.settings!!.hideActive)
        owner.toggle(2, true)
        assertEquals("上一件完了可以提交下一件", 2, writes)
    }

    @Test
    fun `R7-03 假服务 确认的改记下来 拒绝和结果未知不改`() = runBlocking {
        var branch = "confirm"
        val fake = io.github.deserthouse.sdgun.feature.account.FakePrivacyService({ branch })
        fake.setPrivacy(1, -1)
        assertEquals(false, fake.load()!!.hideActive)
        branch = "reject"
        assertTrue(fake.setPrivacy(2, 1) is MutationResult.Rejected)
        assertEquals(false, fake.load()!!.hideDistance)
        branch = "timeout"
        assertTrue(fake.setHomeVisible(1) is MutationResult.OutcomeUnknown)
        assertEquals(PrivacySettings.HOME_FANS, fake.load()!!.homePrivacy)
    }

    // ── R7-05：游客草稿转给刚登录的账号 ──

    @Test
    fun `R7-05 游客的草稿转给刚登录的账号 账号自己写过的不被盖 空的不搬`() {
        val all = mapOf(
            "draft_guest_post_153" to "标题\u0001正文",
            "draft_guest_88_99" to "回复草稿",
            "draft_guest_77_root" to "",
            "draft_u5_post_153" to "账号自己的标题\u0001账号自己的正文",
            "draft_u9_post_153" to "别人的",
        )
        val plan = DraftStore.adoptGuestDraftsPlan(all, 5)
        assertEquals("回复草稿", plan["draft_u5_88_99"])
        assertTrue("游客那份删掉", plan.containsKey("draft_guest_88_99") && plan["draft_guest_88_99"] == null)
        assertFalse("账号自己写过的不动", plan.containsKey("draft_u5_post_153"))
        assertFalse("空的不搬", plan.containsKey("draft_u5_77_root") || plan.containsKey("draft_u5_77_root"))
        assertEquals("只做这两处改动", 2, plan.size)
        assertEquals(emptyMap<String, String?>(), DraftStore.adoptGuestDraftsPlan(all, 0))
    }

    // ── 已知第 4 项 + R1-07 / R2-20 / R7-28：HTML 实体 ──

    @Test
    fun `实体还原 amp 最后解 十六进制也认 认不出的原样留着`() {
        val d = HtmlText::decodeEntities
        assertEquals("a < b & \"c\" 'd'", d("a &lt; b &amp; &quot;c&quot; &#39;d&#39;"))
        assertEquals("'", d("&#x27;"))
        assertEquals("中", d("&#x4E2D;"))
        assertEquals("a b", d("a&nbsp;b"))
        assertEquals("字面的 &lt; 不能变成小于号", "&lt;", d("&amp;lt;"))
        assertEquals("字面的 &nbsp;", "&nbsp;", d("&amp;nbsp;"))
        assertEquals("&#zz;", d("&#zz;"))
        assertEquals("x", HtmlText.plain("<b>x</b>"))
    }

    @Test
    fun `已知4 引用块的内容和正文走同一套清洗 实体还原 换行留着`() {
        // 2.6.1 的 av23_t1_jump_last.png：引用块里是「14.5寸m4a1&nbsp;&nbsp;j9」，同一句在正文里是空格
        val quoted = "就来个标准的14.5寸m4a1&nbsp;&nbsp;j9和忽必烈k1之后这个赛道就没有人了"
        assertEquals("就来个标准的14.5寸m4a1  j9和忽必烈k1之后这个赛道就没有人了", cleanText(quoted))
        assertEquals("正文和引用块一样",
            (parseContentBlocks(1, quoted).single() as ContentBlock.Text).text,
            cleanText(quoted))
        assertEquals("一行字\n\n一行字", cleanText("一行字<br><br />一行字"))
        assertEquals("第一行\n第二行", cleanText("第一行<br>第二行"))
        assertEquals("", cleanText("<img src=\"https://x/y.png\">"))
    }

    @Test
    fun `R1-07 板块列表的标题还原实体`() {
        val rows = BoardListRepository.parseRows(
            """{"list":[{"tid":5,"title":"a &amp; b &quot;c&quot; &#x27;d&#39; <img src=x>"}]}""",
        )
        assertEquals("a & b \"c\" 'd'", rows.single().title)
    }

    @Test
    fun `R1-07 R7-28 我的回复的摘要 双重转义的不漏成字面实体`() {
        assertEquals("&nbsp; 字面", ProfileRepository.plainExcerpt("&amp;nbsp; 字面"))
        assertEquals("[表情] 你好 &lt; 嗯", ProfileRepository.plainExcerpt(
            "<img class=\"img-emoj a\"> 你好 &amp;lt; 嗯"))
        assertEquals("'", ProfileRepository.plainExcerpt("&#x27;"))
    }

    // ── 已知第 7 项：头像圆标的首字 ──

    @Test
    fun `已知7 头像圆标取第一个不是标点的字`() {
        assertEquals("合", avatarLetter("（合成）卫星区"))
        assertEquals("a", avatarLetter("  alice"))
        assertEquals("小", avatarLetter("「小」明"))
        assertEquals("7", avatarLetter("731"))
        assertEquals("?", avatarLetter(null))
        assertEquals("?", avatarLetter("   "))
        assertEquals("全是括号就是问号", "?", avatarLetter("（）"))
        assertEquals("😄", avatarLetter("（😄）"))
    }

    // ── R2-07：正文超长图 ──

    @Test
    fun `R2-07 比框长的长图裁着画 别的图照原比例 框外不画`() {
        val (box, cropped) = imageBox(0.1f)            // 1:10 的长截图
        assertEquals(1f / 3f, box, 1e-6f)
        assertTrue("比框长的图要裁", cropped)
        assertFalse("刚好 3:1 不用裁", imageBox(1f / 3f).second)
        assertEquals(0.5f, imageBox(0.5f).first, 1e-6f)
        assertFalse(imageBox(0.5f).second)
        assertEquals(3f, imageBox(6f).first, 1e-6f)    // 全景图：框是 3:1，上下留白，不裁
        assertFalse(imageBox(6f).second)
        // 页面上用的是它：长图从顶上起按框裁（原来按宽度铺满、上下居中，长图在框里只剩中间一段），并且裁到框内
        val cards = src("feature/thread/ThreadCards.kt")
        assertTrue(cards.contains("contentScale = if (cropped && !old) ContentScale.Crop else ContentScale.FillWidth"))
        assertTrue(cards.contains("alignment = if (cropped && !old) Alignment.TopCenter else Alignment.Center"))
        assertTrue(cards.contains(".aspectRatio(boxRatio)"))
        assertTrue(cards.contains(".clipToBounds()"))
        assertFalse("图片上原来那句按图的比例钳框的写法不在了（钳框只在 imageBox 里，长图走裁）",
            cards.contains(".aspectRatio((bmp.width.toFloat() / bmp.height.toFloat()).coerceIn"))
        // 老画法只留给调试包当反例（故障注入 tallimage / fill）：release 里走不到
        assertTrue(cards.contains("val old = cropped && io.github.deserthouse.sdgun.BuildConfig.DEBUG && TallImageFixture.legacy"))
    }

    @Test
    fun `R2-07 长图夹具 有名额才换 名额用完就停 关掉清零`() {
        io.github.deserthouse.sdgun.feature.thread.TallImageFixture.set(2)
        assertTrue(io.github.deserthouse.sdgun.feature.thread.TallImageFixture.claim())
        assertTrue(io.github.deserthouse.sdgun.feature.thread.TallImageFixture.claim())
        assertFalse("名额用完：之后照常去网上取", io.github.deserthouse.sdgun.feature.thread.TallImageFixture.claim())
        io.github.deserthouse.sdgun.feature.thread.TallImageFixture.set(-3)
        assertEquals(0, io.github.deserthouse.sdgun.feature.thread.TallImageFixture.left)
        assertFalse(io.github.deserthouse.sdgun.feature.thread.TallImageFixture.claim())
        io.github.deserthouse.sdgun.feature.thread.TallImageFixture.set(1)
        assertEquals(1, io.github.deserthouse.sdgun.feature.thread.TallImageFixture.left)
        assertFalse("不要求对照就是新画法", io.github.deserthouse.sdgun.feature.thread.TallImageFixture.legacy)
        io.github.deserthouse.sdgun.feature.thread.TallImageFixture.set(1, legacyDraw = true)
        assertTrue("对照开着：按老画法画", io.github.deserthouse.sdgun.feature.thread.TallImageFixture.legacy)
        io.github.deserthouse.sdgun.feature.thread.TallImageFixture.set(0)
        assertEquals("off 清零", 0, io.github.deserthouse.sdgun.feature.thread.TallImageFixture.left)
        assertFalse("off 也把对照关掉", io.github.deserthouse.sdgun.feature.thread.TallImageFixture.legacy)
    }

    @Test
    fun `R2-07 长图夹具落盘的那一串读回来`() {
        assertEquals(3 to false, parseTallFixture("tall 3".split(' ')))
        assertEquals(1 to true, parseTallFixture("fill tall 1".split(' ')))
        assertEquals("名额用完了、对照还开着", 0 to true, parseTallFixture("fill".split(' ')))
        assertEquals(0 to false, parseTallFixture(emptyList()))
        assertEquals("数字认不出就当 0，不抛", 0 to false, parseTallFixture("tall x".split(' ')))
        assertEquals("负数也当 0", 0 to false, parseTallFixture("tall -2".split(' ')))
    }

    // ── 接线锁（读源码）：这几条错在「谁接谁」，界面上的接线 JVM 测不到 ──

    private fun src(path: String) =
        java.io.File("src/main/java/io/github/deserthouse/sdgun/$path").readText()

    @Test
    fun `R2-03 尾行的重试接的是同页重试 不是全量重拉`() {
        val page = src("feature/thread/ThreadPage.kt")
        assertTrue(page.contains("FooterTailRow(footer = footer, onRetry = onRetryFooter, onLoadMore = onLoadMore)"))
        assertFalse("尾行不再接 onRetryFloors", page.contains("FooterTailRow(footer = footer, onRetry = onRetryFloors"))
        assertTrue(src("MainActivity.kt").contains("onRetryFooter = { tvm.retryFooter(tid) }"))
    }

    @Test
    fun `R2-02 网页的两个浮层在根部画 兼容壳和 H5 容器都不再各画一份`() {
        assertTrue(src("MainActivity.kt").contains("io.github.deserthouse.sdgun.feature.h5.WebOverlayHosts(state)"))
        assertFalse(src("feature/community/HomeScreen.kt").contains("ExternalLinkDialog(url = url"))
        assertFalse(src("feature/h5/H5Pages.kt").contains("GalleryScreen("))
        assertTrue("离开 H5 容器时清掉", src("feature/h5/H5Pages.kt").contains("ClearWebOverlaysOnExit(state)"))
    }

    @Test
    fun `R7-02 R8-01 安全与隐私的入口不在调试块里 页面里没有 runBlocking`() {
        val settings = src("feature/settings/SettingsScreen.kt")
        val debugCard = settings.substringAfter("if (BuildConfig.DEBUG) {").substringBefore("SettingsCard(title = \"存储\")")
        assertFalse("入口不包在「开发者」卡里", debugCard.contains("Text(\"安全与隐私\""))
        assertTrue("入口在「账户」卡里", settings.substringAfter("SettingsCard(title = \"账户\")").contains("Text(\"安全与隐私\""))
        assertFalse("请求不在主线程上阻塞", src("feature/account/SecurityPage.kt").contains("runBlocking"))
    }

    @Test
    fun `R7-05 登录成功回到来源页 游客草稿转给新账号`() {
        val root = src("MainActivity.kt")
        assertTrue(root.contains("onLoggedIn = { navController.popBackStack() }"))
        assertFalse("不再跳「我的账号」页", root.contains("navigate(\"account\")"))
        assertTrue(src("feature/account/LoginScreen.kt").contains("adoptGuestDrafts(r.userId)"))
        assertTrue("面板开没开随返回栈保存", root.contains("rememberSaveable(fid) {"))
    }

    @Test
    fun `R7-27 通知权限的横幅只在调试包出`() {
        val page = src("feature/messages/MessageDetailPages.kt")
        assertTrue(page.contains("BuildConfig.DEBUG && !granted"))
        assertFalse(page.contains("if (!granted) {"))
    }

    @Test
    fun `已知第 2 项 顶栏只在筛选真的变了时才摆回展开的位置 从帖子返回那一次不摆`() {
        // 页面重新进入组合时 LaunchedEffect 照跑（从帖子 / 作者页返回）：没有这道判法，返回后顶栏被展开、列表被顶下去
        // 168 像素（2026-12-11 调试包整套回归，av19 F1）。第一版只记「见过一次」，返回时同样是「见过一次」，照样复位
        // （条件写反了，上机 F1 仍然红）——所以这里对判法本身列真值表，不只锁源码里有没有哪一句
        fun entry(order: String, type: String, seen: Boolean, seenOrder: String, seenType: String) =
            topBarResetNeeded(seen, seenOrder, seenType, order, type)
        assertFalse("第一次进入组合不摆（顶栏本来就展开）", entry("", "", seen = false, seenOrder = "", seenType = ""))
        assertFalse("从帖子 / 作者页回来：筛选没变，不摆", entry("", "", seen = true, seenOrder = "", seenType = ""))
        assertFalse("换了分类之后进帖再回来：还是不摆", entry("dateline", "17", seen = true, seenOrder = "dateline", seenType = "17"))
        assertTrue("换了排序要摆", entry("dateline", "", seen = true, seenOrder = "", seenType = ""))
        assertTrue("换了分类要摆", entry("", "17", seen = true, seenOrder = "", seenType = ""))
        assertTrue("从默认排序换过去要摆，空串是合法的筛选值", entry("", "", seen = true, seenOrder = "dateline", seenType = ""))
        assertTrue("只换排序、分类不动也要摆", entry("reply", "17", seen = true, seenOrder = "dateline", seenType = "17"))

        // 照 LaunchedEffect 里的次序走一遍：进页面 → 进帖返回 → 换排序 → 进帖返回 → 换分类 → 再回来
        var seen = false
        var so = ""
        var st = ""
        fun effect(order: String, type: String): Boolean {
            val reset = topBarResetNeeded(seen, so, st, order, type)
            seen = true
            so = order
            st = type
            return reset
        }
        val walk = listOf(effect("", ""), effect("", ""), effect("dateline", ""), effect("dateline", ""),
                          effect("dateline", "17"), effect("dateline", "17"))
        assertEquals(listOf(false, false, true, false, true, false), walk)

        // 反例：第一版的判法「见过就摆」走同一条路，第 2 步（返回）会给真
        var seenOld = false
        val oldRule = mutableListOf<Boolean>()
        repeat(walk.size) { oldRule += seenOld.also { seenOld = true } }
        assertEquals(listOf(false, true, true, true, true, true), oldRule)

        // 接线：三个记下来的值都随返回栈保存，且不拿筛选值当 key（拿筛选值当 key 的话换了筛选它们回到初值，换筛选就不摆了）
        val page = src("feature/community/BoardPage.kt")
        val effectBody = page.substringAfter("LaunchedEffect(currentOrder, currentTypeId) {").substringBefore("// 列表的滚动状态")
        assertTrue("复位之前先过判法", effectBody.indexOf("topBarResetNeeded(") in 0 until effectBody.indexOf("scrollBehavior.state.heightOffset = 0f"))
        assertTrue("复位写在判法的里面", "if (reset) {" in effectBody)
        for (name in listOf("filterSeen", "seenOrder", "seenType")) {
            assertTrue("$name 随返回栈保存", page.contains("val $name = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("))
            assertFalse("$name 不拿筛选值当 key", page.contains("val $name = androidx.compose.runtime.saveable.rememberSaveable(currentOrder"))
        }
    }

    // ── R8-06：搜索页两个页签共用一个任务槽 ──

    @Test
    fun `R8-06 圈子搜索在路上时去用户页签搜 圈子的那次不被取消`() = runBlocking {
        val owner = SearchOwner(CoroutineScope(Dispatchers.Unconfined))
        val gate = CompletableDeferred<Unit>()
        owner.mode = 0
        owner.query = "甲"
        owner.search({ _ -> gate.await(); listOf(BoardListRepository.TopicSearchRow("圈子结果", null, null)) }, { _ -> emptyList() })
        assertTrue(owner.topics is UiState.InitialLoading)
        owner.mode = 1
        owner.query = "乙"
        owner.search({ _ -> emptyList() }, { _ -> listOf(ProfileRepository.PersonItem(5, "用户结果", null, null)) })
        val users = owner.users
        assertTrue("用户页签照常出结果", users is UiState.Data<*> && (users.value as List<*>).size == 1)
        gate.complete(Unit)
        delay(100)
        assertTrue("切回圈子页签不该一直「搜索中…」", owner.topics is UiState.Data<*>)
    }

    @Test
    fun `R8-06 同一个页签里晚到的结果照样丢弃`() = runBlocking {
        val owner = SearchOwner(CoroutineScope(Dispatchers.Unconfined))
        val gate = CompletableDeferred<Unit>()
        owner.mode = 1
        owner.query = "甲"
        owner.search({ _ -> emptyList() }, { _ -> gate.await(); listOf(ProfileRepository.PersonItem(1, "甲的结果", null, null)) })
        owner.query = "乙"
        owner.search({ _ -> emptyList() }, { _ -> listOf(ProfileRepository.PersonItem(2, "乙的结果", null, null)) })
        gate.complete(Unit)
        delay(100)
        val st = owner.users
        assertTrue(st is UiState.Data<*> && (st.value as List<ProfileRepository.PersonItem>).single().userId == 2L)
    }
}
