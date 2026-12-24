package io.github.deserthouse.sdgun

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.designsystem.SdMotion
import io.github.deserthouse.sdgun.core.designsystem.SdShape
import io.github.deserthouse.sdgun.core.designsystem.StateActionStyle
import io.github.deserthouse.sdgun.core.designsystem.StateKind
import io.github.deserthouse.sdgun.core.designsystem.stateActionStyle
import io.github.deserthouse.sdgun.core.designsystem.stateIcon
import io.github.deserthouse.sdgun.core.image.SampleImages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 批 V2-0（审查报告 §三十四 34.2 的四张表与 T0，2026-12-24）：判法都是纯函数，这里逐条钉住；
 * 钉接线的几条（哪一页走哪一张脸、哪一处动效经哪一种规格）自带反例——拿写错的写法过一遍同一个判法要是红的。
 * 画得怎么样的部分（颜色、圆角看着对不对）另看设计样本页的截图与上机检查。
 */
class BatchV2TokensTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun src(path: String) = File("src/main/java/io/github/deserthouse/sdgun/$path").readText().replace("\r\n", "\n")

    // ---------------------------------------------------------------- 表 1 形状角色

    @Test
    fun `表1 连组的一行 首尾是外角 相邻处是小角 只有一行时四个角都是外角`() {
        val outer = 20.dp
        val inner = 4.dp
        assertEquals(RoundedCornerShape(outer), SdShape.connected(0, 1))
        assertEquals(
            RoundedCornerShape(topStart = outer, topEnd = outer, bottomEnd = inner, bottomStart = inner),
            SdShape.connected(0, 3),
        )
        assertEquals(RoundedCornerShape(inner), SdShape.connected(1, 3))
        assertEquals(
            RoundedCornerShape(topStart = inner, topEnd = inner, bottomEnd = outer, bottomStart = outer),
            SdShape.connected(2, 3),
        )
        // 越界按两头算；组里没有行按一行算
        assertEquals(SdShape.connected(0, 3), SdShape.connected(-1, 3))
        assertEquals(SdShape.connected(2, 3), SdShape.connected(9, 3))
        assertEquals(RoundedCornerShape(outer), SdShape.connected(0, 0))
        // 反例：每行都按外角裁（原来每行一张卡时就是四角一样大）
        assertNotEquals(RoundedCornerShape(outer), SdShape.connected(0, 3))
        assertNotEquals(SdShape.connected(0, 3), SdShape.connected(2, 3))
    }

    @Test
    fun `表1 一排图片格 首格的左边 末格的右边是外角 中间是内角`() {
        val outer = 12.dp
        val inner = 4.dp
        assertEquals(RoundedCornerShape(outer), SdShape.tile(0, 1))
        assertEquals(
            RoundedCornerShape(topStart = outer, topEnd = inner, bottomEnd = inner, bottomStart = outer),
            SdShape.tile(0, 3),
        )
        assertEquals(RoundedCornerShape(inner), SdShape.tile(1, 3))
        assertEquals(
            RoundedCornerShape(topStart = inner, topEnd = outer, bottomEnd = outer, bottomStart = inner),
            SdShape.tile(2, 3),
        )
        assertEquals(SdShape.tile(2, 3), SdShape.tile(5, 3))
        assertEquals(RoundedCornerShape(outer), SdShape.tile(0, 0))
        // 反例：每一格都按外角裁（V2 之前聚焦卡片的每一格都是 12 dp）
        assertNotEquals(RoundedCornerShape(outer), SdShape.tile(1, 3))
        assertEquals("内容里的小图：6 dp", RoundedCornerShape(6.dp), SdShape.thumb)
    }

    // ---------------------------------------------------------------- 表 4 动效

    @Test
    fun `表4 状态切换是200毫秒的插值 系统动画关了直接到位`() {
        val on: AnimationSpec<Float> = SdMotion.state(true)
        assertTrue(on is TweenSpec<*>)
        assertEquals(200, (on as TweenSpec<Float>).durationMillis)
        val off: AnimationSpec<Float> = SdMotion.state(false)
        assertTrue(off is SnapSpec<*>)
        assertFalse(SdMotion.isInterpolating(off))
        assertEquals(0, (off as SnapSpec<Float>).delay)
        // 反例：关了还是插值
        assertTrue(SdMotion.isInterpolating(on))
    }

    @Test
    fun `表4 用户直接触发的反馈才用带一点回弹的弹簧 关了也直接到位`() {
        val bounce = SdMotion.userTriggered<Float>(true)
        assertTrue(bounce is SpringSpec<*>)
        assertEquals(Spring.DampingRatioLowBouncy, (bounce as SpringSpec<Float>).dampingRatio, 0.001f)
        assertEquals(Spring.StiffnessMediumLow, bounce.stiffness, 0.001f)
        val off = SdMotion.userTriggered<Float>(false)
        assertTrue(off is SnapSpec<*>)
        // 反例：状态切换不该用弹簧、弹簧不该用 tween 的规格
        assertFalse(SdMotion.state<Float>(true) is SpringSpec<*>)
        assertFalse(SdMotion.userTriggered<Float>(true) is TweenSpec<*>)
    }

    @Test
    fun `表4 四处动效都经SdMotion取规格`() {
        val theme = src("core/designsystem/Theme.kt")
        // 反例：原来的 SdEmphasizedSpring 是一个不看系统设置的常量
        assertFalse(theme.contains("SdEmphasizedSpring"))
        assertTrue(src("feature/thread/ThreadCards.kt").contains("SdMotion.userTriggered("))
        assertTrue(src("core/designsystem/Skeleton.kt").contains("if (!animationsEnabled()) return alpha(0.55f)"))
        // AnimatedVisibility 的每一处：进 / 出都经 sdState（钉接线；同一份判法拿没有经规格的写法过一遍要是红的）
        val sites = animatedVisibilitySites(File("src/main/java/io/github/deserthouse/sdgun"))
        // 批 V2-1 起多一处：看图器的控件组（GalleryScreen.kt，A6）
        assertEquals(listOf("BoardPage.kt", "GalleryScreen.kt", "HomeScreen.kt", "RetryBanner.kt"), sites.map { it.first }.sorted())
        sites.forEach { (name, tail) ->
            assertTrue("$name 的进 / 出没有经 SdMotion", tail.contains("sdState"))
        }
        val bad = tmp.newFolder("bad")
        File(bad, "Bad.kt").writeText("AnimatedVisibility(visible = x) { Y() }\n")
        val badSites = animatedVisibilitySites(bad)
        assertEquals(1, badSites.size)
        assertFalse("没有经规格的写法，判法要认得出来", badSites.single().second.contains("sdState"))
    }

    private fun animatedVisibilitySites(root: File): List<Pair<String, String>> =
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            val text = f.readText().replace("\r\n", "\n")
            Regex("AnimatedVisibility\\(").findAll(text).map { m ->
                f.name to text.substring(m.range.last + 1, minOf(text.length, m.range.last + 1 + 400)).substringBefore(')')
            }
        }.toList()

    // ---------------------------------------------------------------- 表 2 颜色角色

    @Test
    fun `表2 整面的状态 有下一步才给动作 失败与要登录是实心的 其余是文字的`() {
        assertEquals(StateActionStyle.NONE, stateActionStyle(StateKind.FAILED, hasAction = false))
        assertEquals(StateActionStyle.FILLED, stateActionStyle(StateKind.FAILED, hasAction = true))
        assertEquals(StateActionStyle.FILLED, stateActionStyle(StateKind.AUTH_REQUIRED, hasAction = true))
        assertEquals(StateActionStyle.TEXT, stateActionStyle(StateKind.EMPTY, hasAction = true))
        // 无权限、未开放：页面就算给了动作也画成文字的，不抢成一屏的主操作
        assertEquals(StateActionStyle.TEXT, stateActionStyle(StateKind.NO_PERMISSION, hasAction = true))
        assertEquals(StateActionStyle.TEXT, stateActionStyle(StateKind.UNSUPPORTED, hasAction = true))
    }

    @Test
    fun `表2 五种状态各有各的图标`() {
        val icons = StateKind.entries.map { stateIcon(it) }
        assertEquals(StateKind.entries.size, icons.size)
        assertEquals(icons.size, icons.distinct().size)
    }

    @Test
    fun `表2 聚焦页与社区页的整面状态走StateFace 文字一字不改`() {
        val focus = src("feature/feed/FocusPage.kt")
        assertEquals(4, Regex("StateFace\\(").findAll(focus).count())
        assertTrue(focus.contains("s.message ?: \"暂无内容\","))
        assertTrue(focus.contains("StateKind.AUTH_REQUIRED, \"需要登录\")"))
        // 反例：原来是自己摆的一行字
        assertFalse(focus.contains("Text(\"需要登录\""))
        assertTrue(focus.contains("""actionLabel = "重试", onAction = onRetry,"""))
        val community = src("feature/community/CommunityPage.kt")
        assertEquals(1, Regex("StateFace\\(").findAll(community).count())
        assertTrue("等待是骨架", community.contains("SkeletonList("))
        assertFalse(community.contains("Text(\"加载中…\""))
        assertTrue(community.contains("""actionLabel = "重试", onAction = onRetry,"""))
        // 路由给了重试；函数类型参数不在参数表的末尾
        val main = src("MainActivity.kt")
        assertTrue(main.contains("onRetry = { treeTick++ },"))
        val params = community.substringAfter("fun CommunityPage(").substringBefore(") {")
        assertTrue(params.indexOf("onRetry") < params.lastIndexOf("modifier"))
    }

    @Test
    fun `表2 分组标题与状态标签不用强调色`() {
        // 钉接线：每处的 colour 写的是什么。同一份判法拿强调色的写法过一遍要是红的
        fun colourOf(text: String, call: String): String {
            val m = Regex(Regex.escape(call) + """\s*,?\s*style = MaterialTheme\.typography\.\w+,\s*(?:fontWeight = [\w.]+,\s*)?(?://[^\n]*\n\s*)?color = (MaterialTheme\.colorScheme\.\w+)""")
                .find(text) ?: error("not found: $call")
            return m.groupValues[1]
        }
        val community = src("feature/community/CommunityPage.kt")
        assertEquals("MaterialTheme.colorScheme.onSurface", colourOf(community, "Text(\n        text,"))
        assertEquals("MaterialTheme.colorScheme.onSurfaceVariant", colourOf(community, "Text(\"已加入\""))
        assertEquals("MaterialTheme.colorScheme.onSurface", colourOf(src("feature/settings/SettingsScreen.kt"), "Text(\n                title,"))
        assertEquals(
            "MaterialTheme.colorScheme.onSurfaceVariant",
            colourOf(src("feature/account/ProfilePage.kt"), "Text(\n                            group.title,"),
        )
        // 反例：强调色的写法
        val old = "Text(\n        text,\n        style = MaterialTheme.typography.titleMedium,\n        fontWeight = FontWeight.SemiBold,\n        color = MaterialTheme.colorScheme.primary,"
        assertEquals("MaterialTheme.colorScheme.primary", colourOf(old, "Text(\n        text,"))
    }

    // ---------------------------------------------------------------- 表 1 收尾：Theme.kt 之外没有字面的圆角

    @Test
    fun `Theme之外不再有字面的圆角`() {
        val hits = literalCornerShapes(File("src/main/java/io/github/deserthouse/sdgun"))
        assertTrue("字面的圆角: $hits", hits.isEmpty())
        // 同一份判法拿 2.8.0 的写法（板块图标上字面的 10 dp）过一遍是红的
        val old = tmp.newFolder("old")
        File(old, "CommunityPage.kt").writeText("val shape = RoundedCornerShape(10.dp)\n")
        assertEquals(1, literalCornerShapes(old).size)
    }

    private fun literalCornerShapes(root: File): List<String> =
        root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != "Theme.kt" && it.name != "Shapes.kt" }
            .flatMap { f -> f.readLines().filter { Regex("RoundedCornerShape\\s*\\(").containsMatchIn(it) }.map { "${f.name}: ${it.trim()}" } }
            .toList()

    // ---------------------------------------------------------------- T0 设计样本页

    @Test
    fun `T0 样本页只在调试包有 本地的色块不出网 用的是聚焦页同一张卡`() {
        val main = src("MainActivity.kt")
        assertTrue(Regex("""if \(BuildConfig\.DEBUG\) \{\s*composable\("sample"\)""").containsMatchIn(main))
        assertTrue(main.contains("""onOpenSample = if (BuildConfig.DEBUG) ({ navController.navigate("sample") }) else null,"""))
        assertFalse("正式包不该拿到入口", main.contains("onOpenSample = {"))
        assertTrue(src("feature/settings/SettingsScreen.kt").contains("if (onOpenSample != null) {"))
        assertTrue(src("core/image/SdImages.kt").contains("if (SampleImages.isSample(url)) {"))
        val focus = src("feature/feed/FocusPage.kt")
        assertTrue(Regex("(?m)^internal fun FeedCard\\(").containsMatchIn(focus))
        assertFalse(Regex("(?m)^private fun FeedCard\\(").containsMatchIn(focus))
        assertTrue(src("feature/debug/SamplePage.kt").contains("FeedCard(SampleData.three, enabled = true, onClick = {})"))
    }

    @Test
    fun `T0 本地色块的颜色按地址定 同一个地址永远是同一块`() {
        assertEquals(SampleImages.colorFor("sample://tile/1"), SampleImages.colorFor("sample://tile/1"))
        assertEquals("最后一段是数字：按数字", SampleImages.colorFor("sample://tile/1"), SampleImages.colorFor("sample://other/9"))
        assertNotEquals(SampleImages.colorFor("sample://tile/1"), SampleImages.colorFor("sample://tile/2"))
        assertNotEquals(SampleImages.colorFor("sample://tile/1"), SampleImages.colorFor("sample://tile/3"))
        // 最后一段不是数字：按整段的散列，稳定
        assertEquals(SampleImages.colorFor("sample://swatch/shape_pill"), SampleImages.colorFor("sample://swatch/shape_pill"))
        assertNotEquals("数字与散列不该撞在一起", SampleImages.colorFor("sample://swatch/shape_pill"), SampleImages.colorFor("sample://swatch/0"))
        var thrown = false
        try { SampleImages.colorFor("https://example.com/a.png") } catch (e: IllegalArgumentException) { thrown = true }
        assertTrue(thrown)
    }

    @Test
    fun `T0 样本的头像也是本地的色块 不按用户编号去换真头像`() {
        // 2026-12-24 读样本页的截图读出来的：样本卡片的作者编号是 1，avatarUrlFor 认不出 sample:// 的地址，
        // 照样去论坛的头像接口换了一张真图——样本页「不出网」的约定被破了
        assertEquals("sample://avatar/1", io.github.deserthouse.sdgun.core.image.avatarUrlFor("sample://avatar/1", 1))
        assertNull(io.github.deserthouse.sdgun.core.image.avatarUrlFor(null, 0))
    }
}
