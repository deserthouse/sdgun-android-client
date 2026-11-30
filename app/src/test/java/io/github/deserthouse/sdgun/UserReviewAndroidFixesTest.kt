package io.github.deserthouse.sdgun

import androidx.media3.common.Player
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.feature.community.FabScrollGuard
import io.github.deserthouse.sdgun.feature.community.SearchOwner
import io.github.deserthouse.sdgun.feature.media.VideoPhase
import io.github.deserthouse.sdgun.feature.media.videoErrorText
import io.github.deserthouse.sdgun.feature.media.videoPhase
import io.github.deserthouse.sdgun.feature.media.videoStatusText
import io.github.deserthouse.sdgun.feature.profile.COLLECT_EMPTY_TEXT
import io.github.deserthouse.sdgun.feature.profile.CollectItem
import io.github.deserthouse.sdgun.feature.profile.PeopleKind
import io.github.deserthouse.sdgun.feature.profile.collectFirstPageState
import io.github.deserthouse.sdgun.feature.profile.selfPeopleRoute
import io.github.deserthouse.sdgun.feature.thread.ContentBlock
import io.github.deserthouse.sdgun.feature.thread.imageFailReason
import io.github.deserthouse.sdgun.feature.thread.imageUrls
import io.github.deserthouse.sdgun.feature.thread.originalImageUrl
import io.github.deserthouse.sdgun.feature.thread.parseContentBlocks
import io.github.deserthouse.sdgun.feature.thread.resolveImageUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

/**
 * 用户视角验收 Android 修复批（2026-11-25 账本 AD03 ~ AD08）里纯逻辑部分的回归。
 * 上机才能验的部分（点击、返回、播放、滚动）见 tests/av*.py。
 */
class UserReviewAndroidFixesTest {

    // ---------------- A-4（AD04）：图片地址升级为 HTTPS ----------------

    @Test
    fun `老帖的明文图片在站点域名上升级为 HTTPS，路径参数端口都保留`() {
        assertEquals(
            "https://bbs.sdgun.com.cn/data/attachment/forum/202101/02/abc.jpg?imageView2/2/w/600",
            resolveImageUrl("http://bbs.sdgun.com.cn/data/attachment/forum/202101/02/abc.jpg?imageView2/2/w/600"),
        )
        assertEquals("https://img.sdgun.com.cn:8080/x.png", resolveImageUrl("http://img.sdgun.com.cn:8080/x.png"))
        assertEquals("https://BBS.SDGUN.COM.CN/x.png", resolveImageUrl("http://BBS.SDGUN.COM.CN/x.png"))
    }

    @Test
    fun `别的 hosts 的明文地址原样返回，不替没验证过的主机做主`() {
        assertEquals("http://sdgun.ymgames.com.cn/a.jpg", resolveImageUrl("http://sdgun.ymgames.com.cn/a.jpg"))
        // picapp.sdgun.net 原先也在这里（不升级）：2026-11-30 抽样实测它的 https 通，已加进已验证清单——见 ImageUrlsTest
        assertEquals("http://img.example.com/a.jpg", resolveImageUrl("http://img.example.com/a.jpg"))
        assertEquals("http://evil.example/x.jpg", resolveImageUrl("http://evil.example/x.jpg"))
        // 只是后缀里带着 sdgun 字样，不是站点域名
        assertEquals("http://notsdgun.com.cn/x.jpg", resolveImageUrl("http://notsdgun.com.cn/x.jpg"))
        assertEquals("http://sdgun.com.cn.evil.example/x.jpg", resolveImageUrl("http://sdgun.com.cn.evil.example/x.jpg"))
    }

    @Test
    fun `不是明文 http 的地址原样返回`() {
        assertEquals("https://bbs.sdgun.com.cn/a.jpg", resolveImageUrl("https://bbs.sdgun.com.cn/a.jpg"))
        assertEquals("//bbs.sdgun.com.cn/a.jpg", resolveImageUrl("//bbs.sdgun.com.cn/a.jpg"))
        assertEquals("", resolveImageUrl(""))
    }

    @Test
    fun `正文解析出的图片块用的是升级后的地址`() {
        val html = "<img src=\"http://bbs.sdgun.com.cn/old/1.png\">" +
            "<img data-original=\"http://bbs.sdgun.com.cn/old/2.png\" src=\"http://bbs.sdgun.com.cn/old/2_thumb.png\">" +
            "<img src=\"http://other.example/3.png\">"
        val urls = imageUrls(parseContentBlocks(135639L, html))
        assertEquals(
            listOf("https://bbs.sdgun.com.cn/old/1.png", "https://bbs.sdgun.com.cn/old/2.png", "http://other.example/3.png"),
            urls,
        )
    }

    // ---------------- A-4（AD05）：查看器看原图 ----------------

    @Test
    fun `去掉压缩参数就是原图，别的查询参数保留`() {
        assertEquals("https://picapp.sdgun.net/pic/a.jpg", originalImageUrl("https://picapp.sdgun.net/pic/a.jpg?imageView2/3/w/600/q/75"))
        assertEquals(
            "https://picapp.sdgun.net/pic/a.jpg?v=3&sign=1",
            originalImageUrl("https://picapp.sdgun.net/pic/a.jpg?v=3&imageView2/2/w/240&sign=1"),
        )
        assertEquals("https://picapp.sdgun.net/pic/a.jpg?v=3", originalImageUrl("https://picapp.sdgun.net/pic/a.jpg?v=3"))
        assertEquals("https://picapp.sdgun.net/pic/a.jpg", originalImageUrl("https://picapp.sdgun.net/pic/a.jpg"))
    }

    // ---------------- A-4：图片取不到时说清楚原因 ----------------

    @Test
    fun `图片失败原因说成人话`() {
        assertEquals("连接图床超时", imageFailReason(SocketTimeoutException("timeout")))
        assertEquals("找不到图床", imageFailReason(UnknownHostException("img.example")))
        assertEquals(
            "这张图是不安全的明文地址，系统已拦截",
            imageFailReason(IOException("Cleartext HTTP traffic to img.example not permitted")),
        )
        assertEquals("安全连接失败", imageFailReason(SSLHandshakeException("cert")))
        assertEquals("网络错误，可重试", imageFailReason(IOException("Connection reset")))
    }

    // ---------------- A-3（AD03）：本人入口与收藏空态 ----------------

    @Test
    fun `本人的粉丝关注路由带上当前登录身份的用户编号`() {
        assertEquals("profile/people/FANS?uid=123456", selfPeopleRoute(PeopleKind.FANS, 123456L))
        assertEquals("profile/people/FOLLOWING?uid=123456", selfPeopleRoute(PeopleKind.FOLLOWING, 123456L))
    }

    @Test
    fun `收藏第一页就是空的给空态卡，有行才是有数据`() {
        val empty = collectFirstPageState(emptyList())
        assertTrue(empty is UiState.Empty)
        assertEquals(COLLECT_EMPTY_TEXT, (empty as UiState.Empty).message)
        val one = listOf(CollectItem(1L, "标题", "收藏于 2026-10-21"))
        val data = collectFirstPageState(one)
        assertTrue(data is UiState.Data)
        assertEquals(one, (data as UiState.Data<*>).value.let { (it as io.github.deserthouse.sdgun.feature.profile.CollectPageData).items })
    }

    // ---------------- A-6（AD07）：播放状态 ----------------

    @Test
    fun `播放器的原始状态翻成给用户看的阶段`() {
        assertEquals(VideoPhase.PREPARING, videoPhase(Player.STATE_IDLE, playWhenReady = true, failed = false))
        assertEquals(VideoPhase.BUFFERING, videoPhase(Player.STATE_BUFFERING, playWhenReady = true, failed = false))
        assertEquals(VideoPhase.PLAYING, videoPhase(Player.STATE_READY, playWhenReady = true, failed = false))
        assertEquals(VideoPhase.PAUSED, videoPhase(Player.STATE_READY, playWhenReady = false, failed = false))
        assertEquals(VideoPhase.PAUSED, videoPhase(Player.STATE_BUFFERING, playWhenReady = false, failed = false))
        assertEquals(VideoPhase.ENDED, videoPhase(Player.STATE_ENDED, playWhenReady = true, failed = false))
        // 出错以后播放器回到 IDLE——要以「失败」为准，不能显示成「正在准备」
        assertEquals(VideoPhase.FAILED, videoPhase(Player.STATE_IDLE, playWhenReady = true, failed = true))
    }

    @Test
    fun `播完和出错不再是同一句播放中`() {
        assertEquals("已播完", videoStatusText(VideoPhase.ENDED))
        assertEquals("播放失败：视频文件不存在、已损坏或格式不支持",
            videoStatusText(VideoPhase.FAILED, "ERROR_CODE_IO_FILE_NOT_FOUND", "Source error"))
        assertEquals("播放失败：网络连接失败，请检查网络后重试",
            videoStatusText(VideoPhase.FAILED, "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", null))
        assertEquals("播放失败：无法播放这个视频", videoStatusText(VideoPhase.FAILED, null, null))
        assertEquals("播放中", videoStatusText(VideoPhase.PLAYING))
    }

    @Test
    fun `出错原因说成人话`() {
        assertTrue(videoErrorText("ERROR_CODE_PARSING_CONTAINER_MALFORMED", null).contains("损坏"))
        assertTrue(videoErrorText("ERROR_CODE_IO_UNSPECIFIED", "Unable to connect").contains("网络"))
        assertTrue(videoErrorText(null, "Read timed out").contains("网络"))
    }

    // ---------------- A-7（AD08）：搜索提交 ----------------

    @Test
    fun `空词不提交，有词才提交`() {
        // 三种提交方式（输入法搜索键 / 回车 / 按钮）最后都走 owner.search——空词在入口就挡掉
        val owner = SearchOwner(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined))
        var calls = 0
        val topics: suspend (String) -> List<io.github.deserthouse.sdgun.data.repository.BoardListRepository.TopicSearchRow>? = {
            calls++; emptyList()
        }
        val users: suspend (String) -> List<io.github.deserthouse.sdgun.data.repository.ProfileRepository.PersonItem>? = { emptyList() }
        owner.query = "   "
        owner.search(topics, users)
        assertEquals(0, calls)
        owner.query = "  弓  "
        owner.search(topics, users)
        assertEquals(1, calls)
        assertTrue(owner.topics is UiState.Empty)
    }

    // ---------------- A-8（AD09）：板块页的发帖按钮随滚动收起 / 回来 ----------------

    @Test
    fun `往下翻过一截按钮收起，继续往下保持收起，往回翻一截回来`() {
        val g = FabScrollGuard()
        g.onScroll(0, 0, true)
        assertFalse(g.hidden)
        g.onScroll(0, 200, true)
        g.onScroll(0, 400, true)
        g.onScroll(1, 100, true)       // 跨到下一行：刻度照旧变大
        assertTrue(g.hidden)
        g.onScroll(1, 500, true)
        g.onScroll(2, 300, true)
        assertTrue(g.hidden)
        g.onScroll(2, 100, true)
        g.onScroll(1, 600, true)
        assertFalse(g.hidden)
    }

    @Test
    fun `小于余量的来回抖动不改变状态`() {
        val g = FabScrollGuard()
        g.onScroll(0, 0, true)
        g.onScroll(0, 200, true)
        g.onScroll(0, 600, true)
        assertTrue(g.hidden)
        g.onScroll(0, 570, true)
        g.onScroll(0, 630, true)
        assertTrue(g.hidden)
    }

    @Test
    fun `滚停之后再滚，从新的位置量起`() {
        val g = FabScrollGuard()
        g.onScroll(0, 0, true)
        g.onScroll(0, 300, true)
        assertTrue(g.hidden)
        g.onScroll(0, 300, false)      // 停
        g.onScroll(0, 280, true)       // 再滚 20 px：不到余量，仍收起
        assertTrue(g.hidden)
        g.onScroll(0, 230, true)       // 累计往回 50 px：回来
        assertFalse(g.hidden)
    }

    @Test
    fun `列表回到最顶上时按钮一定在`() {
        val g = FabScrollGuard()
        g.onScroll(0, 0, true)
        g.onScroll(3, 400, true)
        assertTrue(g.hidden)
        g.onScroll(0, 0, true)
        assertFalse(g.hidden)
        g.onScroll(0, 0, false)
        assertFalse(g.hidden)
    }
}
