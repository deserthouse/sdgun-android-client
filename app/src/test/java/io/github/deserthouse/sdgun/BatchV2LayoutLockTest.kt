package io.github.deserthouse.sdgun


import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 批 V2-1 安卓重排（审查报告 §三十四 34.3 A1 ~ A8）的源码锁：每条钉「接线在不在」，判法本身在 BatchV2LayoutTest 里列真值表。
 * 只读源码，不起 Compose。先在没改的源码上跑一遍红（2026-12-24），改完转绿。
 */
class BatchV2LayoutLockTest {

    private fun src(path: String) = File("src/main/java/io/github/deserthouse/sdgun/$path").readText().replace("\r\n", "\n")

    /** 从 [start] 起到下一个顶层声明为止（[end] 之前的最后一段），找不到就回空串——断言跟着红 */
    private fun span(s: String, start: String, end: String): String {
        val a = s.indexOf(start)
        if (a < 0) return ""
        val b = s.indexOf(end, a)
        return if (b < 0) s.substring(a) else s.substring(a, b)
    }

    private fun has(s: String, pattern: String) = Regex(pattern).containsMatchIn(s)

    @Test
    fun `A1 聚焦卡片是页面底色加一圈细边 三图格按位置裁角 罩在第三格上的那层跟着裁`() {
        val f = src("feature/feed/FocusPage.kt")
        val body = span(f, "internal fun FeedCard(", "private fun CardTitle(")
        assertTrue("FeedCard 有一圈 1 dp 的 outlineVariant 细边", has(body, """border = BorderStroke\(1\.dp, MaterialTheme\.colorScheme\.outlineVariant"""))
        assertTrue("卡底是页面底色（surface），不是实心卡的容器色", body.contains("containerColor = MaterialTheme.colorScheme.surface"))
        assertTrue("实心卡默认的那一点高度去掉", has(body, """cardElevation\(defaultElevation = 0\.dp\)"""))
        assertTrue("三图格按位置裁角：外角 12、内角 4", body.contains("SdShape.tile(i, item.pics.size)"))
        assertTrue("第三格（连同 +N 那一层）整个按格子裁", body.contains(".clip(tileShape)"))
        assertTrue("标题到图 6、图到出处行 6", body.contains("Spacer(Modifier.height(6.dp))"))
    }

    @Test
    fun `A2 页签行随滚动收起 先收后滚 先放后滚 收尽时顶栏写页签名`() {
        val f = src("feature/feed/FocusPage.kt")
        assertTrue(has(f, """internal fun collapseConsume\(collapsed: Float, delta: Float, max: Float\): Float"""))
        assertTrue(has(f, """internal fun focusShellTitle\(tab: String, feed: String\?, singleRow: Boolean\): String"""))
        val feed = span(f, "private fun FocusFeed(", "private fun FeedList(")
        assertTrue("页签行吃嵌套滚动", feed.contains(".nestedScroll("))
        assertTrue("页签行的高度随收起量变、内容裁在里面", has(feed, """\.height\(headerDp\)[\s\S]{0,200}clipToBounds\(\)"""))
        assertTrue("收尽与否报给外面（顶栏标题跟着换）", feed.contains("onCollapsedChange"))
        val m = src("MainActivity.kt")
        assertTrue("聚焦页的顶栏标题按收起状态换", has(m, """title = if \(focusCollapsed\) focusShellTitle\(""") && m.contains("onCollapsedChange = { focusCollapsed = it }"))
    }

    @Test
    fun `A3 帖子页顶栏是版块名加收藏与更多 主楼作者行里不再有赞分享举报`() {
        val t = src("feature/thread/ThreadPage.kt")
        val header = span(t, "internal fun OpHeader(", "\n}\n")
        for (gone in listOf("onApplaud", "onShare", "onReport", "onCollect")) {
            assertTrue("OpHeader 不再收 $gone", !header.contains("$gone: "))
        }
        assertTrue("主楼标题 24 / 32", header.contains("MaterialTheme.typography.headlineSmall"))
        val top = span(src("feature/thread/ThreadTopBar.kt"), "internal fun ThreadTopBar(", "\n}\n")
        assertTrue("顶栏有收藏图标", top.contains("contentDescription = \"收藏\""))
        assertTrue("顶栏有「更多」", top.contains("contentDescription = \"更多\"") && top.contains("DropdownMenu"))
        assertTrue("「更多」里是分享与举报（清单的定法在真值表那一头）",
            top.contains("overflowActions().forEach") && src("feature/thread/ThreadTopBar.kt").contains("""internal fun overflowActions(): List<String> = listOf("分享", "举报")"""))
        assertTrue("顶栏平时写版块名，主楼滚出去之后写帖子标题", has(top, """if \(opHeaderGone && !threadTitle\.isNullOrBlank\(\)\) threadTitle else boardTitle"""))
        assertTrue("版块名长了中间省略", top.contains("TextOverflow.MiddleEllipsis"))
    }

    @Test
    fun `A4 帖子行的说明行作者占剩余宽度 其余整段放不下才挪到下一行`() {
        val f = src("feature/community/ThreadMetaLine.kt")
        assertTrue("容器是 FlowRow", f.contains("FlowRow("))
        assertTrue("作者一段带权重", has(f, """modifier = Modifier\s*\.weight\(1f\)""") && f.contains("maxLines = 1"))
        val b = src("feature/community/BoardPage.kt")
        assertTrue("板块页的行用同一个说明行", b.contains("ThreadMetaLine("))
    }

    @Test
    fun `A5 社区目录单列时同一组连成一组 图标40 分组标题18`() {
        val c = src("feature/community/CommunityPage.kt")
        assertTrue(has(c, """SdShape\.connected\(index, group\.boards\.size\)"""))
        assertTrue("组内行距 2、组间 20（最后一行的下面）", c.contains("if (index == group.boards.lastIndex) 20.dp else 2.dp"))
        assertTrue("分组标题 18 / 24", c.contains("MaterialTheme.typography.groupTitle"))
        assertTrue("板块图标 40 dp", c.contains(".size(40.dp)"))
    }

    @Test
    fun `A6 看图器单击切换整组控件 读屏开着时不隐藏 长图右缘有进度标记`() {
        val g = src("feature/media/GalleryScreen.kt")
        assertTrue(has(g, """internal fun chromeAfterTap\(shown: Boolean, touchExploration: Boolean\): Boolean"""))
        assertTrue(has(g, """internal fun longImageProgress\("""))
        assertTrue("单击识别得出来（抬手时判）", g.contains("onTap(") || g.contains("wasTap"))
        assertTrue("读屏开着时读到触摸探索", g.contains("isTouchExplorationEnabled"))
    }

    @Test
    fun `A7 视频按宽高比算高 限在160到420 错误码收进详情`() {
        val v = src("feature/media/VideoPlayerSheet.kt")
        assertTrue(has(v, """fun playerHeight\(widthDp: Float, aspect: Float\?\): Float"""))
        assertTrue("拿到视频的宽高比", v.contains("onVideoSizeChanged"))
        assertTrue("错误码与原始信息收进「详情」", v.contains("\"详情\""))
    }

    @Test
    fun `A8 外链对话框先写主机名 打不开时不关框 最近浏览移除可撤销 换头像并排两张`() {
        val d = src("compat/web/ExternalLinkDialog.kt")
        assertTrue(has(d, """internal fun linkHost\(url: String\): String\?"""))
        assertTrue(d.contains("没有能打开这个链接的应用"))
        val h = src("data/repository/ThreadHistoryStore.kt")
        assertTrue("撤销把原条目按原来的时间写回去", has(h, """fun restoreEntry\("""))
        assertTrue(src("feature/profile/PeoplePages.kt").contains("\"撤销\""))
        assertTrue(src("MainActivity.kt").contains("onUndoRemove"))
        val a = src("feature/account/ProfileEdits.kt")
        assertTrue("换头像的确认框并排两张（当前 → 更换后）", a.contains("currentUrl: String?") && a.contains("\"当前\"") && a.contains("\"更换后\""))
    }
}
