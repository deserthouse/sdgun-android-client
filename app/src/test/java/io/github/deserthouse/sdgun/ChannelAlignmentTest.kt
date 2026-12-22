package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.ChannelPage
import io.github.deserthouse.sdgun.data.repository.FeedApi
import io.github.deserthouse.sdgun.data.repository.FeedTarget
import io.github.deserthouse.sdgun.data.repository.NewsItem
import io.github.deserthouse.sdgun.data.repository.NewsRepository
import io.github.deserthouse.sdgun.feature.feed.FocusChannel
import io.github.deserthouse.sdgun.feature.feed.FocusRepository
import io.github.deserthouse.sdgun.feature.feed.FocusTab
import io.github.deserthouse.sdgun.feature.feed.FocusViewModel
import io.github.deserthouse.sdgun.feature.feed.nextFeedOnTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference

/**
 * 批 4（频道一比一对齐官方，审查报告 §二十五；安卓 2.7.0）：一级页签是官方首页的四个、九路信息流各归哪个页签、
 * 今日热议与本周最热走 v3 的接口、v3 的回包读得出来、第 2 页空了就是到头、取不到是可重试的失败、换一级页签回到哪一路。
 * 接口形态取自 2026-12-13 的游客实测（tests/review_tickoff_20261209/channel_facts_20261213.json，探针 tests/b4_channel_facts.py）。
 * 上机对应 av26（九路各四条硬性验收）与 av18 B1 / B1b（页签名拿活的接口对屏上）。
 */
class ChannelAlignmentTest {

    /**
     * 2026-12-13 23:04 v3「今日热议」第 1 页的第 1 条，原样（只去掉了红包、分享两块用不到的）：
     * type 是 6（不是论坛帖的 2），帖子编号只在 link 里；多出来的 comment_count、applaud_count、des、tags 都在。
     */
    private val v3Page = """{"success":true,"code":100,"msg":null,"cat_name":"今日热议","list":[{"id":4508357,"title":"美女发射器姐姐","pic_type":2,"pics_arr":[{"url":"http://picapp.sdgun.net/pic/20261213/1797092129019289886.jpg","tburl":"http://picapp.sdgun.net/pic/20261213/1797092129019289886.jpg","width":0,"height":0,"video_url":""},{"url":"http://picapp.sdgun.net/pic/20261213/1797092129029584353.jpg","tburl":"http://picapp.sdgun.net/pic/20261213/1797092129029584353.jpg","width":0,"height":0,"video_url":""},{"url":"http://picapp.sdgun.net/pic/20261213/1797092129079566746.jpg","tburl":"http://picapp.sdgun.net/pic/20261213/1797092129079566746.jpg","width":0,"height":0,"video_url":""}],"from":"团灭大神　1777阅读","label":"","link":"https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=4508357&circle_id=","publish_time":"1797092146","publish_time_str":"12分钟前","type":6,"user_id":"277324","user_name":"团灭大神","user":{"head":"http://bbs.sdgun.com.cn/uc_server/avatar.php?uid=277324&size=middle"},"source":"团灭大神","click":"1777阅读","type_value":"194","forum_name":"汽水冲浪区","comment_count":"75","applaud_count":"73","des":"","tags":[],"cover_type":"1","style_type":"info","is_applaud":false}]}"""

    // ── 结构 ──

    @Test
    fun `一级页签是官方首页的四个 次序一致`() {
        // index/v2/index/pages 的 index_fragment（2026-12-09、12-13 两遍取的相同）
        assertEquals(listOf("聚焦", "聚焦NERF", "今日热议", "本周最热"), FocusTab.entries.map { it.label })
    }

    @Test
    fun `九路信息流各归各的一级页签 带分类的才多于一路`() {
        val byTab = FocusChannel.entries.groupBy { it.tab }.mapValues { (_, feeds) -> feeds.map { it.catId } }
        assertEquals(
            mapOf(
                FocusTab.FOCUS to listOf(1, 2, 3, 4, 7),
                FocusTab.NERF to listOf(5, 6),
                FocusTab.HOT_TODAY to listOf(106),
                FocusTab.HOT_WEEK to listOf(79),
            ),
            byTab,
        )
        assertEquals(FocusChannel.WUYU, FocusTab.FOCUS.firstFeed)
        assertEquals(FocusChannel.NERF, FocusTab.NERF.firstFeed)
        assertEquals(FocusChannel.HOT_TODAY, FocusTab.HOT_TODAY.firstFeed)
        assertEquals(listOf(FocusChannel.HOT_WEEK), FocusChannel.HOT_WEEK.siblings)
        assertEquals(9, FocusChannel.entries.map { it.catId }.toSet().size)
        // 分类的页签名是 channelConfigById 里那几个（频道 6、9 的 cat_name），不是接口自己的长名字
        assertEquals(
            listOf("无余", "今日新帖", "玩具交易", "卫星", "引导入门", "NERF讨论", "NERF交易", "今日热议", "本周最热"),
            FocusChannel.entries.map { it.label },
        )
    }

    @Test
    fun `换一级页签回到这个页签上最后看的那一路 没看过从第一路开始`() {
        // 真值表（FocusRepository.kt 的 nextFeedOnTab）
        assertEquals(FocusChannel.NERF, nextFeedOnTab(FocusChannel.SATELLITE, FocusTab.NERF))
        assertEquals(FocusChannel.NERF_TRADE, nextFeedOnTab(FocusChannel.NERF_TRADE, FocusTab.NERF))
        assertEquals(FocusChannel.HOT_TODAY, nextFeedOnTab(null, FocusTab.HOT_TODAY))
        assertEquals(FocusChannel.SATELLITE, nextFeedOnTab(FocusChannel.SATELLITE, FocusTab.FOCUS))
        assertEquals(FocusChannel.WUYU, nextFeedOnTab(null, FocusTab.FOCUS))
    }

    // ── 接口 ──

    @Test
    fun `今日热议与本周最热走 v3 其余走 v2`() {
        assertEquals(FeedApi.V3, FocusChannel.HOT_TODAY.api)
        assertEquals(FeedApi.V3, FocusChannel.HOT_WEEK.api)
        assertEquals(
            listOf(1, 2, 3, 4, 7, 5, 6),
            FocusChannel.entries.filter { it.api == FeedApi.V2 }.map { it.catId },
        )
        val v3 = NewsRepository.pageUrls(106, 2, 2)
        assertEquals(listOf("${NewsRepository.ENDPOINT_V3}?cat_id=106&step=20&p=2", "${NewsRepository.ENDPOINT_V3}?cat_id=106&step=20&p=3"), v3)
        assertEquals("${NewsRepository.ENDPOINT_V3}?cat_id=79&step=20&p=1", NewsRepository.pageUrls(79, 1, 1).single())
        for (cat in listOf(1, 2, 3, 4, 5, 6, 7)) {
            assertEquals("cat $cat", "${NewsRepository.ENDPOINT}?cat_id=$cat&step=20&p=1", NewsRepository.pageUrls(cat, 1, 1).single())
        }
    }

    @Test
    fun `v3 的条目读得出来 多出来的键不碍事`() {
        val page = NewsRepository.parseChannelPage(v3Page)
        assertTrue("$page", page is ChannelPage.Ok)
        val item = (page as ChannelPage.Ok).items.single()
        assertEquals(4508357L, item.id)
        assertEquals("美女发射器姐姐", item.title)
        // type 是 6：不拿 type_value 当帖子编号（那是板块 194），帖子编号从 link 里来
        assertTrue("$item", item.target is FeedTarget.Thread)
        assertEquals(4508357L, (item.target as FeedTarget.Thread).tid)
        assertEquals(3, item.pics.size)
        assertEquals(3, item.picCount)
        assertEquals(277324L, item.authorId)
        assertEquals("团灭大神", item.authorName)
        assertEquals(75, item.comments)
        assertEquals("汽水冲浪区", item.source)
        assertEquals("12分钟前", item.timeText)
    }

    // ── 视图模型（Repository、StateFlow 都是真的，网络回应经 NewsRepository.fetchOverride 注入）──

    private class Harness(context: kotlin.coroutines.CoroutineContext) {
        val response = AtomicReference<String?>()
        val calls = ConcurrentLinkedQueue<String>()
        val scope = CoroutineScope(context + Job())
        val vm = FocusViewModel(FocusRepository(), scope)

        init {
            NewsRepository.fetchOverride = { url ->
                calls.add(url)
                response.get()
            }
        }

        /** 设定这一次的回应、触发一个动作、等它的协程跑完 */
        suspend fun perform(body: String?, action: () -> Unit) {
            val scopeJob = scope.coroutineContext[Job]!!
            response.set(body)
            action()
            withTimeout(5_000) {
                scopeJob.children.toList().forEach { it.join() }
            }
        }

        fun finish() {
            scope.cancel()
            NewsRepository.fetchOverride = null
        }
    }

    private fun probe(block: suspend Harness.() -> Unit) = runBlocking {
        val harness = Harness(coroutineContext)
        try {
            harness.block()
        } finally {
            harness.finish()
        }
    }

    private fun UiState<List<NewsItem>>.ids(): List<Long> = when (this) {
        is UiState.Data -> value.map(NewsItem::id)
        is UiState.Stale -> stale.map(NewsItem::id)
        else -> emptyList()
    }

    @Test
    fun `今日热议第 2 页是空的之后不再翻也不算失败`() = probe {
        val lane = FocusChannel.HOT_TODAY
        perform(v3Page) { vm.select(lane) }
        assertTrue(vm.hasMore(lane))
        assertEquals(listOf(4508357L), vm.state(lane).value.ids())
        // 2026-12-13 实测：v2 的分类 2、3、4、5、7 第 2 页就是空的——站方如此，是到头，不是失败
        perform("""{"success":true,"list":[]}""") { vm.loadMore(lane) }
        assertFalse(vm.hasMore(lane))
        assertNull(vm.status(lane).value.appendError)
        assertEquals(listOf(4508357L), vm.state(lane).value.ids())
        // 两页问的都是 v3 的接口
        assertTrue("$calls", calls.all { it.startsWith(NewsRepository.ENDPOINT_V3) })
        assertEquals(listOf("1", "2"), calls.map { it.substringAfterLast("p=") })
    }

    @Test
    fun `本周最热取不到的时候是可重试的失败不是空列表 暖刷新失败保住旧卡`() = probe {
        val lane = FocusChannel.HOT_WEEK
        perform(null) { vm.select(lane) }
        assertTrue(vm.state(lane).value is UiState.RetryableError)
        perform(v3Page) { vm.load(lane) }
        assertEquals(listOf(4508357L), vm.state(lane).value.ids())
        perform(null) { vm.load(lane) }
        val s = vm.state(lane).value
        assertTrue("$s", s is UiState.Stale)
        assertEquals(listOf(4508357L), s.ids())
    }

    @Test
    fun `九路各有各的列表和游标`() = probe {
        perform(v3Page) { vm.select(FocusChannel.HOT_TODAY) }
        assertEquals(listOf(4508357L), vm.state(FocusChannel.HOT_TODAY).value.ids())
        // 别的路还没取过：仍是初载态，不跟着变
        assertTrue(vm.state(FocusChannel.HOT_WEEK).value is UiState.InitialLoading)
        assertTrue(vm.state(FocusChannel.GUIDE).value is UiState.InitialLoading)
        assertEquals(9, vm.stateOf.size)
    }
}
