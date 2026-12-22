package io.github.deserthouse.sdgun

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 批 4R-c（审查报告 §二十八）：安卓侧的两条小项里，只有源码接得住的两处。
 * 阅读历史按身份隔离的判法在 ThreadHistoryStoreTest；这里钉「游客的『我的』页把『最近浏览』的入口接上了」
 * 和「帖子打开时记在当前身份名下」。每条先对着批 4R-c 之前的源码红。
 */
class Batch4rcWiringTest {

    private val main by lazy { File("src/main/java/io/github/deserthouse/sdgun/MainActivity.kt").readText() }

    @Test
    fun `游客的「我的」页把「最近浏览」的入口接上了`() {
        val at = main.indexOf("composable(\"profile\") {")
        assertTrue("找不到 profile 路由", at >= 0)
        val guest = main.indexOf("if (token.isBlank()) {", at)
        val next = main.indexOf("} else {", guest)
        assertTrue("profile 路由里没有游客分支", guest in at until next)
        val block = main.substring(guest, next)
        assertTrue("游客分支里的 LoginScreen 没有传 onOpenLocalHistory", block.contains("onOpenLocalHistory = "))
    }

    @Test
    fun `帖子打开时把阅读记录记在当前身份名下`() {
        assertTrue(Regex("""ThreadHistoryStore\.record\(\s*mutContext, prefs\.apiUserId\.value, op\.tid, op\.title,""").containsMatchIn(main))
    }

    @Test
    fun `历史页读的、删的都是当前身份名下的那一份`() {
        val at = main.indexOf("composable(\"profile/local_history\") {")
        assertTrue(at >= 0)
        val block = main.substring(at, main.indexOf("// ── Q5", at))
        assertTrue(block.contains("ThreadHistoryStore.load(ctx, historyUid)"))
        assertTrue(block.contains("ThreadHistoryStore.remove(ctx, historyUid, tid)"))
        assertTrue(block.contains("val historyUid by prefs.apiUserId.collectAsState()"))
    }
}
