package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.feature.thread.CATEGORY_REQUIRED
import io.github.deserthouse.sdgun.feature.thread.HonestUnavailableUpload
import io.github.deserthouse.sdgun.feature.thread.UploadQueueOwner
import io.github.deserthouse.sdgun.feature.thread.UploadState
import io.github.deserthouse.sdgun.feature.thread.UploadTaskItem
import io.github.deserthouse.sdgun.feature.thread.publishBlockReason
import io.github.deserthouse.sdgun.feature.thread.publishLabel
import io.github.deserthouse.sdgun.feature.thread.publishTipsLine
import io.github.deserthouse.sdgun.feature.thread.replyStartsFull
import io.github.deserthouse.sdgun.feature.thread.replyTitle
import io.github.deserthouse.sdgun.feature.thread.uploadBlockedReason
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 批 V2-2 安卓全屏写帖（审查报告 §三十四 34.4 C1 ~ C8）：
 * 判法（C3 的原因与按钮上的字、C4 的说明行、C7 的全高与首行）在这里列真值表；接线（C1 壳、C2 三段、C5 面板的位置、C6 失败的行、
 * C8 预览）由源码锁钉。画得怎么样的部分另看设计样本页与合成板块上的上机检查（av27 的 C 组）。
 * 先在没改的源码上跑一遍红（2026-12-24），改完转绿。
 */
class BatchV2ComposeTest {

    private fun src(path: String) = File("src/main/java/io/github/deserthouse/sdgun/$path").readText().replace("\r\n", "\n")

    /** 从 [start] 起到 [end] 之前的一段；找不到回空串——断言跟着红 */
    private fun span(s: String, start: String, end: String): String {
        val a = s.indexOf(start)
        if (a < 0) return ""
        val b = s.indexOf(end, a)
        return if (b < 0) s.substring(a) else s.substring(a, b)
    }

    private fun has(s: String, pattern: String) = Regex(pattern).containsMatchIn(s)

    private fun sheet(): String =
        span(src("feature/thread/ThreadPostSheet.kt"), "    ModalBottomSheet(\n        onDismissRequest = onDismiss,", "/** 版块说明（批 V2 C4）")

    private fun floor(pid: Long, floor: Int, authorName: String?) =
        ThreadRepository.Floor(pid = pid, floor = floor, authorName = authorName, authorId = 1, avatarUrl = null,
            contentHtml = "", pics = emptyList(), createTime = null, applaudCount = null, isPublisher = false)

    // ---------------------------------------------------------------- C3 原因与按钮上的字

    private fun reason(
        authed: Boolean = true, title: String = "t", categoryMissing: Boolean = false, bodyEmpty: Boolean = false,
        uploadIssue: String? = null, circleIdReady: Boolean = true, resultUnconfirmed: Boolean = false,
    ) = publishBlockReason(authed, title, categoryMissing, bodyEmpty, uploadIssue, circleIdReady, resultUnconfirmed)

    @Test
    fun `C3 都满足的时候没有原因`() {
        assertNull(reason())
        assertNull(reason(title = " 标题 ", uploadIssue = null))
    }

    @Test
    fun `C3 每一条原因各是一句固定的话`() {
        assertEquals("登录后即可发布（当前输入已自动保存）", reason(authed = false))
        assertEquals("请填写标题", reason(title = "  "))
        assertEquals(CATEGORY_REQUIRED, reason(categoryMissing = true))
        assertEquals("请写点内容，或者加一张图", reason(bodyEmpty = true))
        assertEquals("有 1 个文件上传失败，请重试或移除后再发布", reason(uploadIssue = "有 1 个文件上传失败，请重试或移除后再发布"))
        assertEquals("板块参数还没到，稍等一下再发", reason(circleIdReady = false))
        assertEquals("上一次的结果还没核对——先回板块看看发出去了没有，再点「我已核对」", reason(resultUnconfirmed = true))
    }

    @Test
    fun `C3 按表单从上到下只报第一条`() {
        assertEquals("登录后即可发布（当前输入已自动保存）", publishBlockReason(false, "", true, true, "u", false, true))
        assertEquals("请填写标题", publishBlockReason(true, "", true, true, "u", false, true))
        assertEquals(CATEGORY_REQUIRED, publishBlockReason(true, "t", true, true, "u", false, true))
        assertEquals("请写点内容，或者加一张图", publishBlockReason(true, "t", false, true, "u", false, true))
        assertEquals("u", publishBlockReason(true, "t", false, false, "u", false, true))
        assertEquals("板块参数还没到，稍等一下再发", publishBlockReason(true, "t", false, false, null, false, true))
    }

    @Test
    fun `C3 按钮上的字 提交中 没登录 其余`() {
        assertEquals("发布中…", publishLabel(submitting = true, authed = true))
        assertEquals("需登录后发布", publishLabel(submitting = false, authed = false))
        assertEquals("发布", publishLabel(submitting = false, authed = true))
    }

    // ---------------------------------------------------------------- C4 版块说明

    @Test
    fun `C4 版块说明 折起是第一段 展开是全文 只有一个段落时不给展开`() {
        assertEquals("版块说明 · 第一段说明" to false, publishTipsLine("第一段说明", open = false))
        assertEquals("版块说明 · 第一段说明" to false, publishTipsLine("第一段说明", open = true))
        assertEquals("版块说明 · 第一段说明\n第二段说明" to true, publishTipsLine("第一段说明\n第二段说明", open = true))
        assertEquals("版块说明 · 第一段说明" to true, publishTipsLine("\n  第一段说明 \n\n第二段说明 ", open = false))
    }

    // ---------------------------------------------------------------- C7 回复面板

    @Test
    fun `C7 回复面板什么时候打开就是全高`() {
        assertFalse(replyStartsFull(1.0f, false, 0))
        assertTrue(replyStartsFull(1.3f, false, 0))       // 阅读字号 130%
        assertTrue(replyStartsFull(1.0f, true, 0))        // 横屏
        assertTrue(replyStartsFull(1.0f, false, 3))       // 附件 3 个
        assertFalse(replyStartsFull(1.29f, false, 2))
    }

    @Test
    fun `C7 回复面板首行 回复某一楼写人和楼号 没有目标只写回复`() {
        assertEquals("回复", replyTitle(emptyList(), null))
        assertEquals("回复 某人 · 第 7 楼", replyTitle(listOf(floor(pid = 55, floor = 7, authorName = "某人")), 55))
        assertEquals("回复 某人 · 第 1 楼", replyTitle(listOf(floor(pid = 55, floor = 1, authorName = "  ")), 55))   // 名字是空白：写「某人」
        assertEquals("回复楼层 #55", replyTitle(listOf(floor(pid = 1, floor = 1, authorName = "a")), 55))          // 这一楼不在已加载的楼层里
    }

    // ---------------------------------------------------------------- 源码锁：接线在不在

    @Test
    fun `C1 壳 全程展开 不要拖柄 内容撑满高度 顶上一行在状态栏下面`() {
        val f = src("feature/thread/ThreadPostSheet.kt")
        assertTrue(f.contains("rememberModalBottomSheetState(skipPartiallyExpanded = true)"))
        assertTrue(has(f, """ModalBottomSheet\(\s*onDismissRequest = onDismiss,\s*sheetState = sheetState,\s*dragHandle = null,"""))
        assertTrue(has(f, """\.fillMaxHeight\(\)\s*\.windowInsetsPadding\(WindowInsets\.safeDrawing\.only\(WindowInsetsSides\.Vertical\)\)"""))
        assertTrue(has(f, """IconButton\(onClick = onDismiss\) \{ Icon\(Icons\.Filled\.Close, contentDescription = "关闭"\) \}"""))
    }

    @Test
    fun `C2 三段 中间可滚动带权重 表情面板在它和底下那一条之间 底下那条不在滚动区里`() {
        val sheet = sheet()
        val form = sheet.indexOf(".weight(1f)")
        val panel = sheet.indexOf("if (showFaces && !preview) {")
        val bottom = sheet.indexOf("// 底下一条（C2 / C3）")
        assertTrue("中间那一段带权重（键盘弹出来时它变矮）", form > 0)
        assertTrue("表情面板在中间那一段之后、底下那一条之前", form < panel && panel < bottom)
        assertTrue("中间那一段自己滚", has(sheet, """\.weight\(1f\)\s*\.verticalScroll\(rememberScrollState\(\)\)"""))
        val bottomPart = sheet.substring(bottom)
        assertFalse("底下那一条不在滚动区里（里面没有 verticalScroll）", bottomPart.contains("verticalScroll"))
        assertTrue("工具条四样：@、表情、选图 n / 9、选视频",
            has(bottomPart, """Text\("选图 \${'$'}imageCount/\${'$'}\{UploadQueueOwner\.MAX_IMAGES\}"\)""") &&
                bottomPart.contains("""Text(if (showFaces) "收起表情" else "表情")""") && bottomPart.contains("""Text("选视频")"""))
    }

    @Test
    fun `C3 发布按钮只看原因 按钮上方写原因 游客的旁边有去登录 那句常驻的话只在结果待确认时出现`() {
        val f = src("feature/thread/ThreadPostSheet.kt")
        assertTrue(f.contains("enabled = reason == null && !submitting"))
        assertTrue(has(f, """onClick = \{ if \(reason == null && !submitting\) onSubmit\(title\.trim\(\), content\.text, selectedTypeId\) \}"""))
        assertTrue(has(f, """reason\?\.let \{\s*Text\([\s\S]{0,220}testTag\("publish_reason"\)"""))
        assertTrue(has(f, """if \(!authed\) \{\s*onLogin\?\.let \{ login ->\s*TextButton\(onClick = login\) \{ Text\("去登录"\) \}"""))
        assertTrue(has(f, """if \(mutationState is MutationState\.OutcomeUnknown\) \{\s*Text\(\s*"提交后如果没有拿到结果"""))
        assertTrue("按钮上的字出自 publishLabel", f.contains("Text(publishLabel(submitting, authed))"))
        assertTrue("点禁用的按钮那一块，把分类下面那一句滚进视野",
            has(f, """clickable\(\s*enabled = categoryMissing && !preview,[\s\S]{0,320}categoryNoteBring\.bringIntoView\(\)"""))
    }

    @Test
    fun `C4 版块说明折一行 第一次打开是展开的 按板块记在本机`() {
        val f = src("feature/thread/ThreadPostSheet.kt")
        assertTrue(f.contains("var tipsOpen by remember(boardName) { mutableStateOf(!PostTipsSeen.hasOpened(context, boardName)) }"))
        assertTrue(f.contains("LaunchedEffect(boardName) { PostTipsSeen.markOpened(context, boardName) }"))
        assertTrue(f.contains("PublishTipsCard(tips, open = tipsOpen, onToggle = { tipsOpen = !tipsOpen })"))
        val card = span(f, "internal fun PublishTipsCard(", "/** 预览：按发出去的样子")
        assertTrue("折起只有一行", has(card, """maxLines = if \(open\) Int\.MAX_VALUE else 1"""))
        assertTrue("只有一个段落时不给按钮", card.contains("if (toggleable) {"))
    }

    @Test
    fun `C5 开表情面板先收键盘 点标题框或正文框面板都收起 面板高度取键盘的高度`() {
        val f = src("feature/thread/ThreadPostSheet.kt")
        assertTrue(has(f, """showFaces = !showFaces\s*if \(showFaces\) \{\s*keyboard\?\.hide\(\)\s*focusManager\.clearFocus\(force = true\)"""))
        // 标题框、正文框各有一个交互源，两路汇到同一个收集：哪一个拿到焦点，面板都收起。头一版只接了正文框——面板开着的
        // 时候点标题框，键盘弹出来、面板没走，表单被挤成一条（2026-12-24 上机 av27 的 C5 抓到；这一条在改之前的源码上是红的）
        assertTrue(has(f, """merge\(titleInteraction\.interactions, contentInteraction\.interactions\)"""))
        assertTrue(has(f, """\.collect \{ if \(it is FocusInteraction\.Focus\) showFaces = false \}"""))
        val titleField = span(f, "OutlinedTextField(\n                        value = title,", "// 分类 chips")
        assertTrue("标题框接上交互源", has(titleField, """singleLine = true,\s*interactionSource = titleInteraction,"""))
        val bodyField = span(f, "OutlinedTextField(\n                        value = content,", "// 批 4R-b")
        assertTrue("正文框接上交互源", has(bodyField, """minLines = 4,\s*interactionSource = contentInteraction,"""))
        assertEquals("两个交互源各只接出去一处", 2, Regex("interactionSource = (title|content)Interaction").findAll(f).count())
        assertTrue(has(f, """if \(imeBottom > 0\) imeHeightPx\.intValue = imeBottom"""))
        assertTrue(has(f, """Box\(Modifier\.fillMaxWidth\(\)\.height\(panelHeight\)"""))
        // 键盘控制器与焦点管理器在面板的内容里读（ModalBottomSheet( 之后）、各只读一处：面板是单独的对话框窗口，
        // 在外面读到的是主窗口的，收不掉对话框里输入框的键盘（2026-12-24 上机 av27 的 C5 抓到；这条锁在改之前的源码上是红的）
        val r = src("feature/thread/ReplySheet.kt")
        assertTrue("写帖面板：键盘控制器在内容里读", f.indexOf("val keyboard = LocalSoftwareKeyboardController.current") > f.indexOf("    ModalBottomSheet("))
        assertTrue("写帖面板：焦点管理器在内容里读", f.indexOf("val focusManager = LocalFocusManager.current") > f.indexOf("    ModalBottomSheet("))
        assertTrue("回复面板：键盘控制器在内容里读", r.indexOf("val keyboard = LocalSoftwareKeyboardController.current") > r.indexOf("        ModalBottomSheet("))
        assertTrue("回复面板：焦点管理器在内容里读", r.indexOf("val focusManager = LocalFocusManager.current") > r.indexOf("        ModalBottomSheet("))
        assertEquals("键盘控制器各只读一处", 2, Regex("LocalSoftwareKeyboardController\\.current").findAll(f + r).count())
        assertEquals("焦点管理器各只读一处", 2, Regex("LocalFocusManager\\.current").findAll(f + r).count())
        val p = src("feature/thread/SmileyPanel.kt")
        assertTrue(p.contains("gridHeight: Dp = 216.dp"))
    }

    @Test
    fun `C6 失败的上传行 重试和移除是主要操作`() {
        val f = src("feature/thread/UploadTaskRow.kt")
        assertTrue(has(f, """if \(task\.state == UploadState\.FAILED\) \{\s*Button\(onClick = onRetry\) \{ Text\("重试"\) \}\s*OutlinedButton\(onClick = onRemove\) \{ Text\("移除"\) \}"""))
        assertTrue(has(f, """if \(task\.state == UploadState\.WAITING\) \{\s*TextButton\(onClick = onRetry\)"""))
    }

    @Test
    fun `C6 附件的发布门只有一份 队列所有者与表单给的是同一句话`() {
        // 2026-12-24 上机 av27 的 C6 抓到：队列所有者的 blockedReason 与两个表单用的 uploadBlockedReason 各写了一份，「失败」
        // 那一句的末尾差两个字（后再发布 / 后再发）。界面上写的是表单那一份，发布说明引的也是它。这一条在改之前的源码上是红的
        val owner = UploadQueueOwner(CoroutineScope(Dispatchers.Unconfined), mutableStateListOf(), HonestUnavailableUpload)
        val one = listOf(
            UploadTaskItem("1", "a", UploadState.RUNNING),
            UploadTaskItem("2", "b", UploadState.FAILED, message = "x"),
            UploadTaskItem("3", "c", UploadState.WAITING, uri = "content://c"),
            UploadTaskItem("4", "d", UploadState.UPLOADED, url = "u"),
            UploadTaskItem("5", "e", UploadState.UPLOADED, url = "u", aid = "a5"),
        )
        for (t in one) {
            owner.tasks.clear()
            owner.tasks.add(t)
            assertEquals("state ${t.state}: the owner and the sheets must give the same sentence", uploadBlockedReason(owner.tasks), owner.blockedReason())
        }
        assertEquals("有 1 个文件上传失败，请重试或移除后再发", uploadBlockedReason(listOf(one[1])))
        assertNull(uploadBlockedReason(listOf(one[4])))
    }

    @Test
    fun `C7 回复面板 半高是那一块的高度 全高是撑满 壳不动 有展开与收起 首行的字由路由给`() {
        val r = src("feature/thread/ReplySheet.kt")
        // 壳：全程展开、透明、不要拖柄——M3 的锚点按内容的尺寸算，内容长高时它会吸到「藏起来」，所以壳的尺寸不变
        assertTrue(r.contains("rememberModalBottomSheetState(skipPartiallyExpanded = true)"))
        assertTrue(has(r, """dragHandle = null,\s*containerColor = Color\.Transparent,\s*tonalElevation = 0\.dp,"""))
        assertFalse("不再靠 M3 的锚点或限内容的总高来切半高 / 全高", r.contains("confirmValueChange") || r.contains("partialMax"))
        // 看得见的那一块贴在底下，高度的上限随 full 变（状态切换的插值）；键盘或表情面板占着底下的时候上限到键盘上沿
        assertTrue(has(r, """\.align\(Alignment\.BottomCenter\)\s*\.fillMaxWidth\(\)\s*\.heightIn\(max = bodyMax\)"""))
        assertTrue(has(r, """val bodyMax by animateDpAsState\(\s*if \(full\) configuration\.screenHeightDp\.dp else halfMax,\s*animationSpec = io\.github\.deserthouse\.sdgun\.core\.designsystem\.sdStateSpec<androidx\.compose\.ui\.unit\.Dp>\(\),"""))
        assertTrue(has(r, """val halfMax = if \(imeDp > 0\.dp \|\| showFaces\) \{"""))
        assertTrue(has(r, """\.weight\(1f, fill = full\)"""))
        // 壳挡住了 M3 的压暗层：上头透明的那一片「点一下关面板」得自己接；不用 clickable（会把底下的节点并成一个）
        assertTrue(has(r, """\.pointerInput\(Unit\) \{ detectTapGestures \{ onDismiss\(\) \} \}"""))
        assertTrue(has(r, """\.pointerInput\(Unit\) \{ detectTapGestures \{ \} \},?"""))
        assertFalse("回复面板里不用 clickable 包整块", r.contains("Modifier.clickable") || r.contains(".clickable("))
        assertTrue(r.contains("""Text(if (full) "收起" else "展开")"""))
        assertTrue(r.contains("replyStartsFull("))
        assertTrue(has(r, """Text\(\s*targetLabel \?: "回复","""))
        val m = src("MainActivity.kt")
        assertTrue(m.contains("targetLabel = io.github.deserthouse.sdgun.feature.thread.replyTitle(replyFloors, target)"))
        assertFalse("不再写「引用楼层 #编号」", m.contains("引用楼层 #"))
    }

    @Test
    fun `C8 预览态没有输入框和工具条 底下有发布`() {
        val sheet = sheet()
        val form = sheet.indexOf(".weight(1f)")
        val bottom = sheet.indexOf("// 底下一条（C2 / C3）")
        val formPart = sheet.substring(form, bottom)
        val bottomPart = sheet.substring(bottom)
        assertTrue("表单里：预览之外才有输入框", has(formPart, """if \(preview\) \{[\s\S]{0,600}\} else \{[\s\S]{0,200}OutlinedTextField\("""))
        assertTrue("底下那一条：预览之外才有工具条", has(bottomPart, """if \(!preview\) \{[\s\S]{0,2400}Text\("选视频"\)"""))
        assertTrue(bottomPart.contains("Text(publishLabel(submitting, authed))"))
    }
}
