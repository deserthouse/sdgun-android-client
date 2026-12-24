package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.designsystem.readingTypography
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.BoardListRepository
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.feature.account.ProfileEntry
import io.github.deserthouse.sdgun.feature.account.profileGroups
import io.github.deserthouse.sdgun.feature.community.BoardEmptyFace
import io.github.deserthouse.sdgun.feature.community.BoardViewModel
import io.github.deserthouse.sdgun.feature.community.boardEmptyFace
import io.github.deserthouse.sdgun.feature.community.chipRowTarget
import io.github.deserthouse.sdgun.feature.community.sortEntryLabel
import io.github.deserthouse.sdgun.feature.community.sortEntryValue
import io.github.deserthouse.sdgun.feature.community.webShellTitle
import io.github.deserthouse.sdgun.feature.feed.authorRowSpec
import io.github.deserthouse.sdgun.feature.h5.EntryTail
import io.github.deserthouse.sdgun.feature.h5.H5Catalog
import io.github.deserthouse.sdgun.feature.h5.H5Mode
import io.github.deserthouse.sdgun.feature.h5.entryTail
import io.github.deserthouse.sdgun.feature.media.ShareStep
import io.github.deserthouse.sdgun.feature.media.afterStaged
import io.github.deserthouse.sdgun.feature.media.savedNote
import io.github.deserthouse.sdgun.feature.messages.messageCountLabel
import io.github.deserthouse.sdgun.feature.profile.PeopleKind
import io.github.deserthouse.sdgun.feature.profile.replySecondLine
import io.github.deserthouse.sdgun.feature.profile.syntheticMyReplies
import io.github.deserthouse.sdgun.feature.settings.AboutCopy
import io.github.deserthouse.sdgun.feature.settings.snapTen
import io.github.deserthouse.sdgun.feature.thread.CATEGORY_REQUIRED
import io.github.deserthouse.sdgun.feature.thread.ThreadViewModel
import io.github.deserthouse.sdgun.feature.thread.bottomBarShowsApplaud
import io.github.deserthouse.sdgun.feature.thread.hasFloorSubline
import io.github.deserthouse.sdgun.feature.thread.imageLimitNote
import io.github.deserthouse.sdgun.feature.thread.jumpFloorHint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import androidx.compose.material3.Typography
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

/**
 * 批 V1-b（审查报告 §二十八.4 的九条，2026-12-22）：判法都是纯函数，这里逐条钉住，每条带上按原来的做法会不一样的断言。
 * 画不出来的部分（次序、热区、版式）另看上机检查的截图；随包的网页脚本与样式表只钉「那一句在不在」。
 */
class BatchV1bTest {

    private fun src(path: String) = File("src/main/java/io/github/deserthouse/sdgun/$path").readText().replace("\r\n", "\n")
    private fun asset(name: String) = File("src/main/assets/sdg/$name").readText()

    private fun floor(
        fl: Int,
        medalUrl: String? = null,
        certUrl: String? = null,
        groupIcoUrl: String? = null,
        ipLocation: String? = null,
    ) = ThreadRepository.Floor(
        pid = fl * 10L, floor = fl, authorName = null, authorId = null, avatarUrl = null,
        contentHtml = "", pics = emptyList(), createTime = null, applaudCount = null, isPublisher = false,
        medalUrl = medalUrl, certUrl = certUrl, groupIcoUrl = groupIcoUrl, ipLocation = ipLocation,
    )

    // ---------------------------------------------------------------- 第 9 条 排版与颜色

    @Test
    fun `第9条 阅读字号放大时行高跟着放大`() {
        val base = Typography()
        val t = readingTypography(base, 140)
        assertEquals(22.4f, t.bodyLarge.fontSize.value, 0.01f)
        assertTrue(t.bodyLarge.fontSize.isSp)
        assertEquals("正文的行高 = 24 × 1.4", 33.6f, t.bodyLarge.lineHeight.value, 0.01f)
        // 反例：2.7.0 及之前只放大字号、行高不动（22.4 / 24），两行字挤在一起
        assertNotEquals(24f, t.bodyLarge.lineHeight.value, 0.01f)
        val pairs = listOf(base.bodyMedium to t.bodyMedium, base.bodySmall to t.bodySmall,
            base.titleMedium to t.titleMedium, base.titleSmall to t.titleSmall)
        for ((b, s) in pairs) {
            assertEquals(1.4f, s.fontSize.value / b.fontSize.value, 0.001f)
            assertEquals("行高与字号的比不变", b.lineHeight.value / b.fontSize.value, s.lineHeight.value / s.fontSize.value, 0.001f)
        }
        assertEquals(base.bodyLarge.lineHeight.value / base.bodyLarge.fontSize.value,
            t.bodyLarge.lineHeight.value / t.bodyLarge.fontSize.value, 0.001f)
        // 滑杆的范围是 100 ~ 140：超出的按两端算；100 与原来一样
        assertEquals(readingTypography(base, 140).bodyLarge, readingTypography(base, 200).bodyLarge)
        assertEquals(readingTypography(base, 100).bodyLarge, readingTypography(base, 80).bodyLarge)
        assertEquals(base.bodySmall, readingTypography(base, 100).bodySmall)
    }

    // ---------------------------------------------------------------- 第 1 条 聚焦页

    @Test
    fun `第1条 来自某频道不是人名 不可点 头像照旧是作者入口`() {
        val anon = authorRowSpec(112954L, null, "卫星区")
        assertEquals("来自 卫星区", anon.who)
        assertFalse("出处文字不扮成人名", anon.nameIsEntry)
        assertFalse(anon.hasName)
        assertTrue("有作者编号，头像就是入口", anon.avatarIsEntry)
        val named = authorRowSpec(7L, "张三", "卫星区")
        assertEquals("张三", named.who)
        assertTrue(named.hasName && named.nameIsEntry && named.avatarIsEntry)
        // 反例：原来的写法是名字那几个字一律可点（出处也是）
        val noId = authorRowSpec(null, "李四", "水区")
        assertFalse(noId.nameIsEntry)
        assertFalse(noId.avatarIsEntry)
        assertFalse(authorRowSpec(0L, null, "水区").avatarIsEntry)
        assertEquals("来自 水区", authorRowSpec(null, "   ", "水区").who)
        assertFalse(authorRowSpec(null, "   ", "水区").nameIsEntry)
    }

    // ---------------------------------------------------------------- 第 2 条 版块页

    @Test
    fun `第2条 选中的分类不在视野里就滚到它前一项 整个在视野里就不动`() {
        val values = listOf("", "a", "b", "c")
        assertEquals(2, chipRowTarget(values, "c") { false })
        assertEquals(-1, chipRowTarget(values, "b") { true })
        assertEquals(0, chipRowTarget(values, "") { false })
        assertEquals(-1, chipRowTarget(values, "zzz") { false })
        // 反例：原来的做法是不滚（恒 -1）——选中的在屏幕外的时候要对得上
        assertTrue(chipRowTarget(values, "c") { i -> i < 2 } >= 0)
        // 被列表边裁掉一半的不算在视野里
        assertEquals(1, chipRowTarget(values, "b") { i -> i == 0 })
    }

    @Test
    fun `第2条 手里一行都没有时 上一次没取到按失败态 取到过空页才是暂无帖子`() {
        assertEquals(BoardEmptyFace.NO_POSTS, boardEmptyFace(null, rowsEmpty = true))
        assertEquals(BoardEmptyFace.FAILED, boardEmptyFace("刷新失败（网络未连接），显示的是之前的内容", rowsEmpty = true))
        // 反例：原来这一支不看有没有失败、一律写「暂无帖子」还转圈
        assertNotEquals(BoardEmptyFace.NO_POSTS, boardEmptyFace("x", rowsEmpty = true))
        // 手里还有行（2026-12-23 av19 F8 在调试包上抓到的回归）：刷新没取到照旧是列表 + 上面一条提示，不换脸——
        // 第一版只看有没有失败，断网下拉一次列表就被换成了「该板块暂无帖子」（2.7.0 里列表还在）
        assertEquals("有行 + 刷新失败 = 列表那张脸", BoardEmptyFace.NO_POSTS, boardEmptyFace("刷新失败，内容仍可浏览，可重试", rowsEmpty = false))
        assertEquals(BoardEmptyFace.NO_POSTS, boardEmptyFace(null, rowsEmpty = false))
        // 接线：页面上按「手里还有没有行」选脸，不再只看有没有失败
        val face = src("feature/community/BoardPage.kt")
        assertTrue(face.contains("when (boardEmptyFace(staleMessage, pr.rows.isEmpty())) {"))
        assertFalse("第一版的写法（只看有没有失败）", face.contains("when (boardEmptyFace(staleMessage)) {"))
    }

    @Test
    fun `第2条 空分类上刷新没取到 那一句话和出路都留着 上面一条提示带重试`() = runBlocking {
        var fail = false
        val vm = BoardViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchPage = { _, _, _, _ ->
                if (fail) null else BoardListRepository.PageResult(emptyList(), 1, 1, emptyHint = "这个分类最近没有帖子")
            },
            fetchMeta = { null },
        )
        vm.start(1)
        delay(20)
        assertEquals(UiState.Empty("这个分类最近没有帖子"), vm.listState)
        fail = true
        vm.refresh(1)
        delay(20)
        val stale = vm.listState
        assertTrue("空态上刷新失败：手里还是空态那张脸的数据（第一版包是整页换成「板块加载失败」）", stale is UiState.Stale<*>)
        stale as UiState.Stale<BoardListRepository.PageResult>
        assertEquals("这个分类最近没有帖子", stale.stale.emptyHint)
        assertEquals("刷新失败，可重试", stale.error)
        vm.refresh(1)                                   // 提示上的「重试」再失败一次：还在这张脸上
        delay(20)
        assertTrue(vm.listState is UiState.Stale<*>)
        fail = false
        vm.refresh(1)                                   // 网回来了
        delay(20)
        assertEquals(UiState.Empty("这个分类最近没有帖子"), vm.listState)
        val page = src("feature/community/BoardPage.kt")
        val failedFace = page.substringAfter("BoardEmptyFace.FAILED ->").substringBefore("BoardEmptyFace.NO_POSTS ->")
        assertTrue("失败态那张脸：低强调的提示带重试 + 空态（带「查看全部分类」）",
            failedFace.contains("PinnedStaleNote(") && failedFace.contains("BoardEmpty(") && failedFace.contains("onShowAll = showAll"))
        assertFalse("不再是一句「板块加载失败」占满一页", failedFace.contains("Text(staleMessage ?: \"\")"))
    }

    @Test
    fun `第2条 排序收成一个入口 入口上写当前顺序的名字 认不出的写默认`() {
        val options = listOf("" to "默认", "dateline" to "发帖时间", "reply" to "回复/查看")
        assertEquals("默认", sortEntryLabel(options, ""))
        assertEquals("发帖时间", sortEntryLabel(options, "dateline"))
        assertEquals("回复/查看", sortEntryLabel(options, "reply"))
        // 恢复出来的旧值 / 接口换了枚举：入口写默认，菜单里的勾落在默认上
        assertEquals("heating", "默认", sortEntryLabel(options, "heating"))
        assertEquals("", sortEntryValue(options, "heating"))
        assertEquals("dateline", sortEntryValue(options, "dateline"))
        // 接口没给「默认」这一项时前面补了一个
        assertEquals("默认", sortEntryLabel(listOf("" to "默认") + options.drop(1), ""))
        // 名字是空白的不写空白
        assertEquals("默认", sortEntryLabel(listOf("x" to " "), "x"))
        // 接线：排序是一排 chips 的那一行不在了；入口与它的菜单在；接口没给排序项时不画
        val page = src("feature/community/BoardPage.kt")
        assertFalse("排序不再是一排 chips（原来的做法）", page.contains("FilterChipRow(orders"))
        assertTrue("入口接在筛选条上", Regex("""SortEntry\(orders, currentOrder, enabled\) \{ onFilter\(it, currentTypeId\) \}""").containsMatchIn(page))
        assertTrue("点开是菜单", page.contains("DropdownMenu(expanded = open") && page.contains("DropdownMenuItem("))
        assertTrue("菜单里当前那一项带勾", page.contains("if (value == picked)"))
        assertTrue("接口没给排序项就不画（板块元数据没取到时，筛选条上不能有一个写「默认」的假入口）",
            page.contains("if (meta.orders.isNotEmpty()) {"))
        // 分类那一排照旧是 chips
        assertTrue(page.contains("FilterChipRow(listOf(\"\" to \"全部\") + meta.threadTypes, \"t\", currentTypeId, enabled)"))
    }

    // ---------------------------------------------------------------- 第 3 条 帖子页

    @Test
    fun `第3条 主楼没到的时候底栏不画赞`() {
        assertTrue(bottomBarShowsApplaud(UiState.Data(Unit)))
        for (s in listOf(UiState.InitialLoading, UiState.RetryableError("x"), UiState.Stale(Unit, "y"), UiState.AuthRequired,
                         UiState.Refreshing(Unit), UiState.Empty("z"))) {
            assertFalse("$s", bottomBarShowsApplaud(s))
        }
        // 接线：宽屏限宽在撑满之前（原来先 fillMaxSize 再 widthIn，宽屏上照样拉满）
        val page = src("feature/thread/ThreadPage.kt")
        assertTrue(page.contains(".widthIn(max = 720.dp)\n            .fillMaxSize()") ||
            page.contains(".widthIn(max = 720.dp)\r\n            .fillMaxSize()"))
        assertFalse(page.contains(".fillMaxSize()\n            .widthIn(max = 720.dp)"))
        // 宽屏上底栏的内容与正文同宽、居中（第一版包正文限宽了、底栏还通栏——2026-12-22 把密度调到 160 看出来的）
        // 批 V2 起底栏的画法在 ThreadTopBar.kt 里（ThreadBottomBar，样本页也画它）；限宽在撑满之前这一条不变
        assertTrue("底栏先限宽再撑满", Regex("""widthIn\(max = 720\.dp\)\s+\.fillMaxWidth\(\)\s+\.padding\(horizontal = 12\.dp, vertical = 8\.dp\)""")
            .containsMatchIn(src("feature/thread/ThreadTopBar.kt")))
        // 「引用回复」在引用块外面另起一行，不再嵌在整块跳转的热区里
        val cards = src("feature/thread/ThreadCards.kt")
        assertTrue(cards.contains("if (floor.quotedPid != null) {") && cards.contains("Text(\"引用回复\""))
    }

    @Test
    fun `第3条 楼层头的第二行 只在有徽章 认证 用户组图标 属地之一时才画`() {
        assertFalse(hasFloorSubline(floor(3)))
        assertFalse("空白的不算", hasFloorSubline(floor(3, ipLocation = "  ", medalUrl = "")))
        assertTrue(hasFloorSubline(floor(3, ipLocation = "广东")))
        assertTrue(hasFloorSubline(floor(3, medalUrl = "static/image/common/m.gif")))
        assertTrue(hasFloorSubline(floor(3, certUrl = "x.png")))
        assertTrue(hasFloorSubline(floor(3, groupIcoUrl = "y.png")))
    }

    @Test
    fun `第3条 跳楼不拿估算的楼数当上限 回复数只有 1 目标在第 2 页也扫得到`() = runBlocking {
        val page = { p: Int -> ThreadRepository.FloorsPage(listOf(
            ThreadRepository.Floor(pid = p * 10L + 1, floor = p, authorName = null, authorId = null, avatarUrl = null,
                contentHtml = "", pics = emptyList(), createTime = null, applaudCount = null, isPublisher = false),
            ThreadRepository.Floor(pid = p * 10L + 2, floor = p + 1, authorName = null, authorId = null, avatarUrl = null,
                contentHtml = "", pics = emptyList(), createTime = null, applaudCount = null, isPublisher = false),
        ), p, 2) }
        val vm = ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> ThreadRepository.ThreadOP(
                tid = t, pid = t, fid = 9L, title = "t", contentHtml = "", authorName = null, authorId = 7L,
                avatarUrl = null, createTime = null, viewCount = null, replyCount = "1", pics = emptyList()) },
            fetchFloors = { _, p, _, _ -> page(p) },
            jumpPollMs = 1,
        )
        vm.start(1, 0)
        var n = 0
        while (vm.floorsState !is UiState.Data<*> && n++ < 400) delay(5)
        assertTrue(vm.floorsState is UiState.Data<*>)
        assertEquals("估算说只有 2 楼", "本帖约 2 楼", jumpFloorHint("1"))
        vm.jumpTo(1, targetFloor = 3)                 // 3 楼在第 2 页：按估算它根本不该存在
        n = 0
        while (vm.jumpState is ThreadViewModel.JumpState.Searching && n++ < 400) delay(5)
        assertTrue("扫描的上限是服务端给的总页数（实际=${vm.jumpState}）", vm.pendingLocate == 22L)
    }

    // ---------------------------------------------------------------- 第 4 条 写帖

    @Test
    fun `第4条 图片选满了要写明 满了的「选图」不再可点`() {
        assertNull(imageLimitNote(0))
        assertNull(imageLimitNote(8))
        assertEquals("图片最多 9 张，已经选满了", imageLimitNote(9))
        assertEquals("图片最多 9 张，已经选满了", imageLimitNote(12))
        assertEquals("图片最多 3 张，已经选满了", imageLimitNote(3, 3))
        assertEquals("请先选一个分类", CATEGORY_REQUIRED)
        val sheet = src("feature/thread/ThreadPostSheet.kt")
        assertTrue("「选图」按钮看没满", sheet.contains("enabled = authed && imageLimitNote(imageCount) == null"))
        // 批 V2 起壳的内容一处让开状态栏与「导航栏 / 键盘里高的那个」（safeDrawing，不叠加）；上机 av27 的 C2 守着「键盘弹着时发布在键盘上方」
        assertTrue("键盘与导航栏的避让：一处 safeDrawing 的上下两边",
                   sheet.contains(".windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))"))
        assertTrue(sheet.contains("bringIntoViewRequester(categoryNoteBring)"))
        // 反例：原来是 enabled = authed，点了没反应也不说为什么
        assertFalse(sheet.contains("TextButton(onClick = onPickImages, enabled = authed)"))
    }

    // ---------------------------------------------------------------- 第 5 条 消息与「我的」

    @Test
    fun `第5条 消息的数字放到尾部 没有未读就不写`() {
        assertEquals("", messageCountLabel(0))
        assertEquals("1 条", messageCountLabel(1))
        assertEquals("12 条", messageCountLabel(12))
    }

    @Test
    fun `第5条 我的回复 第二行是所回帖在前 板块日期跟在后面`() {
        val rows = syntheticMyReplies(1)
        assertEquals("所回帖：（合成）所回帖子的摘要主楼正文开头[表情]后面还有字　卫星区（合成） · 11-25", replySecondLine(rows[0]))
        assertEquals("所回帖：纯文字摘要 &<>　水区（合成） · 12-01", replySecondLine(rows[1]))
        assertEquals("所回帖：（合成）第三条：只回了一张图　12-02", replySecondLine(rows[2]))
        assertEquals("交易区（合成）", replySecondLine(rows[3]))
        assertEquals("交易区（合成）", replySecondLine(rows[3]).trim())
        assertEquals("", replySecondLine(rows[0].copy(excerpt = null, forumName = null, timeText = null)))
        assertEquals("", replySecondLine(rows[0].copy(excerpt = "   ", forumName = " ", timeText = "")))
    }

    @Test
    fun `第5条 我的分三组 只有一个关注`() {
        for (web in listOf(false, true)) {
            val groups = profileGroups(web)
            assertEquals(listOf("活动", "关系", "账户"), groups.map { it.title })
            assertEquals(listOf("我的回复", "收藏", "最近浏览"), groups[0].entries.map { it.label })
            assertEquals(listOf("粉丝", "关注", "访客", "访问过的用户"), groups[1].entries.map { it.label })
            val follows = ProfileEntry.entries.filter { it.label == "关注" }
            assertEquals("两个「关注」入口并成一个", 1, follows.size)
            assertEquals(PeopleKind.FOLLOWING, follows.single().kind)
            assertEquals("账户", groups[2].title)
            assertEquals(if (web) listOf("社区服务", ProfileEntry.WEB_SESSION.label) else listOf("社区服务"), groups[2].entries.map { it.label })
            val labels = groups.flatMap { it.entries }.map { it.label }
            assertEquals("各组的条目不重", labels.size, labels.toSet().size)
        }
        // 反例：原来页面上「关注」「关注中」并存
        assertFalse(profileGroups(false).flatMap { it.entries }.any { it.label == "关注中" })
        // 入口的名字 = 它打开的那一页的标题（发布轮 2 核发布说明时发现：入口叫「关注」、页面标题写「关注中」；
        // 入口叫「访问过的用户」、页面标题写「浏览历史」）。反例：改之前的两个标题代入，这一条是红的
        for (e in ProfileEntry.entries) {
            e.kind?.let { assertEquals("入口「${e.label}」打开的页面标题", e.label, it.title) }
        }
        assertEquals(listOf("关注", "访问过的用户"), listOf(PeopleKind.FOLLOWING.title, PeopleKind.HISTORY.title))
    }

    // ---------------------------------------------------------------- 第 6 条 设置与登录

    @Test
    fun `第6条 松手取整到 10`() {
        assertEquals(listOf(100, 110, 110, 100, 140, 120, 0, 100, 110),
            listOf(104f, 105f, 114f, 99.6f, 140f, 123.4f, 0f, 100.4f, 109.96f).map { snapTen(it) })
    }

    @Test
    fun `第6条 关于页与设置页同一套文案 写的是不主动上传 主机清单齐`() {
        val all = AboutCopy.AI_STATEMENT + AboutCopy.ABOUT_APP + AboutCopy.DATA_NOTE
        assertTrue(AboutCopy.DATA_NOTE.startsWith("本应用没有自己的服务器，自己不收集、不主动上传任何数据"))
        assertFalse("原来设置页写「不上传任何数据」，同页又列着上传要经过的主机", AboutCopy.DATA_NOTE.contains("不上传任何数据"))
        for (h in listOf("app.sdgun.com.cn", "mag1.sdgun.net", "bbs.sdgun.com.cn", "picapp.sdgun.net", "sdgun.ymgames.com.cn",
                         "uc.qbox.me", "upload.qiniup.com", "api.github.com")) {
            assertTrue("缺主机 $h", AboutCopy.DATA_NOTE.contains(h))
        }
        assertTrue("商城是官方外链，应用自己不连", AboutCopy.DATA_NOTE.contains("vmall.hhg365.cn") && AboutCopy.DATA_NOTE.contains("不连接"))
        assertTrue(AboutCopy.AI_STATEMENT.contains("不含任何人类编写"))
        assertTrue(all.contains("AS IS") || all.contains("按现状提供"))
        // 全文只在关于页；设置页的「关于」卡放一句话的摘要，也从这一份取（第一版包把全文也搬到了设置卡上）
        val settings = src("feature/settings/SettingsScreen.kt")
        val about = src("feature/settings/AboutPage.kt")
        assertTrue(settings.contains("AboutCopy.ABOUT_BRIEF") && settings.contains("AboutCopy.DATA_BRIEF"))
        assertFalse("主机清单那一长段不在设置页", settings.contains("AboutCopy.DATA_NOTE") || settings.contains("app.sdgun.com.cn"))
        assertTrue(about.contains("AboutCopy.AI_STATEMENT") && about.contains("AboutCopy.DATA_NOTE") && about.contains("AboutCopy.ABOUT_APP"))
        assertFalse("关于页不再有单独的「数据源」卡（与「关于本应用」是同一件事）", about.contains("Text(\"数据源\""))
        assertTrue(AboutCopy.ABOUT_APP.contains("只在你主动操作时发出"))
        // 两个操作各叫各的名字；嵌入的登录面标题写用途
        assertTrue(settings.contains("\"清缓存\"") && settings.contains("\"清网页登录\""))
        val login = src("feature/account/LoginScreen.kt")
        assertTrue(login.contains("purpose ?: \"登录 SDGun 社区账号\""))
        val main = src("MainActivity.kt")
        assertTrue(main.contains("purpose = \"登录后查看消息\"") && main.contains("purpose = \"登录后管理个人资料\""))
    }

    // ---------------------------------------------------------------- 第 7 条 网页壳与跳转

    @Test
    fun `第7条 兼容壳的标题是页面类型的轻标记 认不出的照旧用网页标题`() {
        val b = "https://bbs.sdgun.com.cn/"
        assertEquals("用户主页 · 网页", webShellTitle(b + "home.php?mod=space&uid=112954&do=profile&mobile=2", "损耗员 的资料 - SDGun - 手机版"))
        assertEquals("用户主页 · 网页", webShellTitle(b + "home.php?mod=space&uid=1", "x"))
        assertEquals("私信 · 网页", webShellTitle(b + "home.php?mod=space&do=pm&mobile=2", "消息"))
        assertEquals("个人中心 · 网页", webShellTitle(b + "home.php?mod=space&do=profile", "我的"))
        assertEquals("帖子 · 网页", webShellTitle(b + "forum.php?mod=viewthread&tid=1505390&mobile=2", "某帖"))
        assertEquals("板块 · 网页", webShellTitle(b + "forum.php?mod=forumdisplay&fid=190&mobile=2", "卫星区"))
        assertEquals("论坛首页 · 网页", webShellTitle(b + "forum.php?forumlist=1&mobile=2", "SDGUN,wargame - 手机版"))
        assertEquals("论坛首页 · 网页", webShellTitle(b + "forum.php?mobile=2", "首页"))
        assertEquals("论坛导读 · 网页", webShellTitle(b + "forum.php?mod=guide&view=hot&mobile=2", "导读"))
        // 反例：第一版包把 forumlist=1（板块列表）写成了「论坛导读」，上机读图才看出来
        assertEquals("论坛首页 · 网页", webShellTitle(b + "forum.php?forumlist=1", "导读"))
        assertEquals("搜索 · 网页", webShellTitle(b + "search.php?mod=forum&mobile=2", "搜索"))
        assertEquals("登录 · 网页", webShellTitle(b + "member.php?mod=logging&action=login&mobile=2", "登录"))
        assertEquals("门户 · 网页", webShellTitle(b + "portal.php?mod=index&mobile=2", "门户"))
        assertEquals("论坛首页 · 网页", webShellTitle(b + "forum.php?mod=index&mobile=2", "首页"))
        assertEquals("SDGun 社区", webShellTitle(b, ""))
        assertEquals("认不出的页面用网页标题（剥掉模板长尾）", "FAQ", webShellTitle(b + "misc.php?mod=faq", "FAQ - SDGun - 手机版 - Powered by Discuz!"))
        assertEquals("SDGun 社区", webShellTitle(b + "misc.php?mod=faq", ""))
        // 反例：原来顶栏写网页自己的标题，和页面里那一行重复
        assertFalse(webShellTitle(b + "home.php?mod=space&uid=112954", "损耗员 的资料").contains("的资料"))
    }

    @Test
    fun `第7条 服务目录三类各有结尾`() {
        assertEquals(EntryTail.ENTER, entryTail(H5Mode.BRIDGED))
        assertEquals(EntryTail.EXTERNAL, entryTail(H5Mode.EXTERNAL))
        assertEquals(EntryTail.LOCKED, entryTail(H5Mode.PLACEHOLDER))
        assertEquals(3, EntryTail.entries.map { it.label }.toSet().size)
        assertEquals(setOf(EntryTail.ENTER, EntryTail.EXTERNAL, EntryTail.LOCKED), H5Catalog.entries.map { entryTail(it.mode) }.toSet())
    }

    @Test
    fun `第7条 随包的网页脚本 频道条挂在 header 的父级里 裂图按来源给占位 顶栏下的灰带收掉`() {
        val js = asset("inject.js")
        assertTrue("频道条挂在 header 的外层（原来挂在只有它自己那么高的 header 里面，吸不住）",
            js.contains("var head = hdr && hdr.parentElement;  if (head && head.parentElement) head.parentElement.insertBefore(bar, head.nextSibling);"))
        assertFalse(js.contains("if (hdr && hdr.parentElement) hdr.parentElement.insertBefore(bar, hdr.nextSibling);"))
        assertTrue(js.contains("window.SDG_IMG_KIND = function(im)"))
        assertTrue(js.contains("if (kind === 'smiley') { im.style.visibility = 'hidden'; return; }"))
        assertTrue(js.contains("im.src = kind === 'avatar' ? window.SDG_IMG_PH_PERSON : window.SDG_IMG_PH_PIC; };"))
        assertFalse("不再是一块灰底通用占位", js.contains("im.src = window.SDG_IMG_PH;"))
        assertTrue("重试时先定住画出来的尺寸", js.contains("one.style.width = one.width + 'px'; one.style.height = one.height + 'px';"))
        val hide = asset("hide.css")
        assertTrue(hide.contains("html body .header_xin, html body .header_search_big.bg_xin .header_xin { padding-bottom: 0 !important; margin-bottom: 0 !important; }"))
        // 频道条吸顶：站方模板的 html、body { height: 100% } 让 sticky 只在视口那么高的 body 盒子里起作用（2026-12-22 探针实测）
        val rules = asset("rules.css")
        assertTrue(rules.contains("html body:has(> #sdg-chips) { height: auto !important; min-height: 100%; }"))
        val dialog = src("compat/web/ExternalLinkDialog.kt")
        assertTrue(dialog.contains("TextButton(onClick = onDismiss) { Text(\"取消\") }"))
    }

    // ---------------------------------------------------------------- 第 8 条 看图与视频

    @Test
    fun `第8条 保存提示写明第几张 只有那一张时不带序号`() {
        val base = "已保存到相册的「SDGun」文件夹"
        assertEquals(base, savedNote(1, 1))
        assertEquals("$base（第 3 张，共 12 张）", savedNote(3, 12))
        assertEquals("序号不对就不带", base, savedNote(0, 5))
        assertEquals(base, savedNote(6, 5))
        assertTrue("脚本按这一句认", savedNote(3, 12).startsWith("已保存到相册"))
        assertEquals(ShareStep.OPEN_PANEL, afterStaged(true))
        assertEquals("查看器关了就不拉面板", ShareStep.DROP, afterStaged(false))
        val sheet = src("feature/media/VideoPlayerSheet.kt")
        assertTrue(sheet.contains(".heightIn(min = 32.dp)"))
        // 批 V2（A7）：失败时那一行是「详情」+ 实心的「重试播放」（错误码收进详情），重试按钮还是实心的
        assertTrue(sheet.contains("VideoPhase.FAILED -> androidx.compose.foundation.layout.Row(") &&
            sheet.contains("Button(onClick = { attempt++ }") && sheet.contains("Text(\"重试播放\")"))
        assertFalse(sheet.contains(".height(32.dp)"))
    }
}
