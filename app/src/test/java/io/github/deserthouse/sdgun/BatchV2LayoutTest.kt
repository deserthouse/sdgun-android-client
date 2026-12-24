package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.WriteUiPhase
import io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore
import io.github.deserthouse.sdgun.feature.feed.collapseConsume
import io.github.deserthouse.sdgun.feature.feed.focusShellTitle
import io.github.deserthouse.sdgun.feature.media.ImageProgress
import io.github.deserthouse.sdgun.feature.media.chromeAfterTap
import io.github.deserthouse.sdgun.feature.media.longImageProgress
import io.github.deserthouse.sdgun.feature.media.playerHeight
import io.github.deserthouse.sdgun.feature.media.videoAspect
import io.github.deserthouse.sdgun.feature.thread.opWriteStatus
import io.github.deserthouse.sdgun.feature.thread.overflowActions
import io.github.deserthouse.sdgun.compat.web.linkHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 批 V2-1 安卓重排（审查报告 §三十四 34.3）各条的判法：真值表。接线在不在由 BatchV2LayoutLockTest 钉。 */
class BatchV2LayoutTest {

    // ---------------------------------------------------------------- A2 页签行随滚动收起
    @Test
    fun `A2 往上先收到顶为止 往下先放到0为止 放开着往下走不吃 留给下拉刷新`() {
        assertEquals(0f, collapseConsume(0f, 0f, 85f), 0f)
        assertEquals(-50f, collapseConsume(0f, -50f, 85f), 0f)        // 放开着往上走 50：页签行吃 50
        assertEquals(-25f, collapseConsume(60f, -50f, 85f), 0f)       // 已收 60、只剩 25：只吃 25，余下的列表滚
        assertEquals(0f, collapseConsume(85f, -50f, 85f), 0f)         // 收尽了：不吃
        assertEquals(50f, collapseConsume(85f, 50f, 85f), 0f)         // 收尽时往下 50：放 50
        assertEquals(30f, collapseConsume(30f, 50f, 85f), 0f)         // 只收了 30：放 30 就全放开，余下的列表滚
        assertEquals(0f, collapseConsume(0f, 50f, 85f), 0f)           // 放开着往下走：不吃（下拉刷新才接得上）
        assertEquals(0f, collapseConsume(0f, -50f, 0f), 0f)           // 页签行还没量出来（高 0）：不吃
        // 状态越界时不放出负的吃量
        assertEquals(0f, collapseConsume(95f, -50f, 85f), 0f)
        assertEquals(0f, collapseConsume(-5f, 50f, 85f), 0f)
    }

    @Test
    fun `A2 顶栏标题 收尽时写页签名点分类名 只有一路的页签只写页签名`() {
        assertEquals("聚焦 · 今日新帖", focusShellTitle("聚焦", "今日新帖", singleRow = false))
        assertEquals("聚焦NERF · NERF讨论", focusShellTitle("聚焦NERF", "NERF讨论", singleRow = false))
        assertEquals("今日热议", focusShellTitle("今日热议", "今日热议", singleRow = true))
        assertEquals("本周最热", focusShellTitle("本周最热", null, singleRow = false))
        assertEquals("聚焦", focusShellTitle("聚焦", " ", singleRow = false))
    }

    // ---------------------------------------------------------------- A3 帖子页首屏
    @Test
    fun `A3 更多菜单里是分享与举报 作者行下面只在有事的时候写一行`() {
        assertEquals(listOf("分享", "举报"), overflowActions())
        // 平时、做完了：什么都不写
        assertNull(opWriteStatus(WriteUiPhase.Idle, WriteUiPhase.Idle))
        assertNull(opWriteStatus(WriteUiPhase.Done, WriteUiPhase.Done))
        // 进行中、失败、待核对：各写一句，赞在前后
        assertEquals("点赞中…", opWriteStatus(WriteUiPhase.Pending, WriteUiPhase.Idle))
        assertEquals("收藏中…", opWriteStatus(WriteUiPhase.Done, WriteUiPhase.Pending))
        assertEquals("点赞失败，请再试一次", opWriteStatus(WriteUiPhase.Failed, WriteUiPhase.Idle))
        assertEquals("收藏失败，请再试一次", opWriteStatus(WriteUiPhase.Idle, WriteUiPhase.Failed))
        assertEquals("点赞结果待核对", opWriteStatus(WriteUiPhase.Verify, WriteUiPhase.Idle))
        assertEquals("收藏结果待核对", opWriteStatus(WriteUiPhase.Done, WriteUiPhase.Verify))
    }

    // ---------------------------------------------------------------- A6 看图器
    @Test
    fun `A6 单击切换整组控件 读屏开着时不隐藏`() {
        assertEquals(false, chromeAfterTap(shown = true, touchExploration = false))
        assertEquals(true, chromeAfterTap(shown = false, touchExploration = false))
        assertEquals(true, chromeAfterTap(shown = true, touchExploration = true))
        assertEquals(false, chromeAfterTap(shown = false, touchExploration = true))
    }

    @Test
    fun `A6 长图才画进度标记 标出看到的是哪一段`() {
        // 不比可视区高出一半以上：不是长图，不画
        assertNull(longImageProgress(imageHeight = 2000f, viewHeight = 2000f, imageTop = 0f))
        assertNull(longImageProgress(imageHeight = 3000f, viewHeight = 2000f, imageTop = 0f))
        assertNull(longImageProgress(imageHeight = 0f, viewHeight = 2000f, imageTop = 0f))
        assertNull(longImageProgress(imageHeight = 4000f, viewHeight = 0f, imageTop = 0f))
        // 刚过线：顶上那一段
        assertEquals(ImageProgress(top = 0f, height = 2000f / 3001f), longImageProgress(3001f, 2000f, 0f))
        // 往下看了 1000：窗口占一半，从四分之一处开始
        assertEquals(ImageProgress(top = 0.25f, height = 0.5f), longImageProgress(4000f, 2000f, -1000f))
        // 看到底
        assertEquals(ImageProgress(top = 0.5f, height = 0.5f), longImageProgress(4000f, 2000f, -2000f))
        // 图顶在可视区下面（上面露空）、或者拖过了头：都夹在 0 ~ 1 − 窗口高
        assertEquals(ImageProgress(top = 0f, height = 0.5f), longImageProgress(4000f, 2000f, 300f))
        assertEquals(ImageProgress(top = 0.5f, height = 0.5f), longImageProgress(4000f, 2000f, -3500f))
    }

    // ---------------------------------------------------------------- A7 视频
    @Test
    fun `A7 按宽高比算高 横屏按比例 竖屏与超宽的夹在160到420 没拿到按240`() {
        assertEquals(411f / (16f / 9f), playerHeight(411f, 16f / 9f), 0.01f)
        assertEquals(411f, playerHeight(411f, 1f), 0.01f)
        assertEquals(420f, playerHeight(411f, 9f / 16f), 0f)          // 竖屏 730 → 420
        assertEquals(160f, playerHeight(411f, 2.6f), 0f)              // 超宽 158 → 160
        assertEquals(405f, playerHeight(720f, 16f / 9f), 0.01f)
        assertEquals(420f, playerHeight(720f, 9f / 16f), 0f)
        assertEquals(240f, playerHeight(411f, null), 0f)              // 没拿到
        assertEquals(240f, playerHeight(411f, 0f), 0f)
        assertEquals(240f, playerHeight(411f, Float.NaN), 0f)
    }

    @Test
    fun `A7 视频尺寸折成宽高比 转了九十度的宽高对调 像素不是正方形的按像素比`() {
        assertEquals(16f / 9f, videoAspect(1920, 1080, 0, 1f)!!, 0.001f)
        assertEquals(16f / 9f, videoAspect(1080, 1920, 90, 1f)!!, 0.001f)       // 竖着存的横屏视频
        assertEquals(16f / 9f, videoAspect(1080, 1920, 270, 1f)!!, 0.001f)
        assertEquals(9f / 16f, videoAspect(1080, 1920, 0, 1f)!!, 0.001f)
        assertEquals(2f * 640f / 480f, videoAspect(640, 480, 0, 2f)!!, 0.001f)   // 像素比 2
        assertEquals(640f / 480f, videoAspect(640, 480, 0, Float.NaN)!!, 0.001f)  // 像素比不成立：按 1
        assertNull(videoAspect(0, 1080, 0, 1f))                                  // 还没报尺寸
        assertNull(videoAspect(1920, 0, 0, 1f))
    }

    // ---------------------------------------------------------------- A8 小项
    @Test
    fun `A8 外链对话框写的主机名 带www 带端口 大写 不是http的 解析不出来的`() {
        assertEquals("www.example.com", linkHost("https://www.example.com/path?q=1"))
        assertEquals("example.com:8080", linkHost("http://example.com:8080/x"))
        assertEquals("example.com", linkHost("HTTPS://EXAMPLE.COM/X"))
        assertEquals("files.example.com", linkHost("ftp://files.example.com/pub/a.zip"))
        assertEquals("example.com", linkHost("example.com/a/b"))       // 没写协议
        assertEquals("[::1]:8443", linkHost("http://[::1]:8443/x"))
        assertNull(linkHost("mailto:a@b.example"))                    // 不是地址一类的协议，没有主机名
        assertNull(linkHost("not a url"))                              // 解析不出来
        assertNull(linkHost(""))
        assertNull(linkHost("   "))
    }

    @Test
    fun `A8 最近浏览撤销之后 列表与移除之前逐条相同`() {
        val before = listOf(
            ThreadHistoryStore.Entry(1, "甲", 300L),
            ThreadHistoryStore.Entry(2, "乙", 200L),
            ThreadHistoryStore.Entry(3, "丙", 100L),
        )
        for (victim in before) {
            val afterRemove = before.filter { it.tid != victim.tid }
            assertEquals(before, ThreadHistoryStore.restoreEntry(afterRemove, victim))
        }
        // 撤销的条目已经回来了（连点两下撤销）：不重复加
        assertEquals(before, ThreadHistoryStore.restoreEntry(before, before[1]))
        // 中间这 5 秒里又看了新的：按时间排回原位，新条目还在最上面
        val newer = listOf(ThreadHistoryStore.Entry(9, "新", 400L)) + before.filter { it.tid != 2L }
        assertEquals(listOf(newer[0], before[0], before[1], before[2]), ThreadHistoryStore.restoreEntry(newer, before[1]))
    }
}
