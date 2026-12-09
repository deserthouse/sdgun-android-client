package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.designsystem.PageKeySeen
import io.github.deserthouse.sdgun.core.designsystem.restorePageKey
import io.github.deserthouse.sdgun.core.designsystem.savePageKey
import io.github.deserthouse.sdgun.core.designsystem.showNewFirstPageFromTop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-09（批 A2 收尾，逐张读第六轮证据截图时发现）：首页被整个换掉之后，列表还停在原来那一行。
 * Compose 的列表按「原来第一项的编号」认位置——刷新成功、重新进页面、换排序之后，新顺序里排到它前面的项
 * 被顶到屏幕上面看不见，只露出一条边。上机反例在 av09（换排序、停在最上面时刷新、离开再进）。
 */
class ListPositionTest {

    @Test
    fun `首页换了且列表停在第 0 项 回到最上面`() {
        assertTrue(showNewFirstPageFromTop(seenReady = true, seenKey = 3, pageKey = 4, firstVisibleIndex = 0))
    }

    @Test
    fun `刚组合进来的那一次不动 从帖子返回时位置交给恢复`() {
        assertFalse(showNewFirstPageFromTop(seenReady = false, seenKey = null, pageKey = 0, firstVisibleIndex = 0))
    }

    @Test
    fun `首页没换不动 追加下一页 刷新失败保旧行`() {
        assertFalse(showNewFirstPageFromTop(seenReady = true, seenKey = 3, pageKey = 3, firstVisibleIndex = 0))
    }

    @Test
    fun `停在第 0 项之外不动 保住阅读位置`() {
        for (index in listOf(1, 5, 40)) {
            assertFalse("第 $index 项", showNewFirstPageFromTop(true, 3, 4, index))
        }
    }

    @Test
    fun `保存和还原是一对 来回路上的类型不变`() {
        assertEquals(listOf("0", ""), savePageKey(PageKeySeen()))
        assertEquals(listOf("1", "12"), savePageKey(PageKeySeen(12, true)))
        val seen = restorePageKey(listOf("1", "12"))!!
        assertTrue(seen.ready)
        assertEquals(12, seen.key)
        val back = restorePageKey(listOf("0", "12"))!!
        assertFalse(back.ready)
        assertEquals(12, back.key)
        val text = restorePageKey(listOf("1", "热门"))!!
        assertTrue(text.ready)
        assertEquals("热门", text.key)
        assertNull(restorePageKey(null))
        assertNull("别的东西存的，不抛", restorePageKey("坏数据"))
    }

    @Test
    fun `Saver 的还原走同一个函数`() {
        // save 那一半要 SaverScope 当接收方，JVM 里点不到；存→还原整条路在 av09 的「离开再进」上走一遍
        val back = PageKeySeen.Saver.restore(arrayListOf("1", "7"))!!
        assertTrue(back.ready)
        assertEquals(7, back.key)
        val fresh = PageKeySeen.Saver.restore(arrayListOf("0", ""))!!
        assertFalse(fresh.ready)
        assertNull(fresh.key)
        assertNull("存不了的东西还原成 null，不抛", PageKeySeen.Saver.restore("坏数据"))
    }
}
