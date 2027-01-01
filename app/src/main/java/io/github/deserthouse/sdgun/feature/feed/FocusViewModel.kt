package io.github.deserthouse.sdgun.feature.feed

import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.ChannelPage
import io.github.deserthouse.sdgun.data.repository.NewsItem
import io.github.deserthouse.sdgun.data.repository.NewsRepository
import io.github.deserthouse.sdgun.data.repository.failureLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 聚焦页 ViewModel（G2-A02）：每频道独立 UiState + 独立滚动位置。
 * 切频道保留各自状态；刷新失败保留旧内容（Stale）；总页数以服务端为准。
 * 单向数据流：UI 事件 → VM 方法 → Repository → StateFlow。
 *
 * A-18 / A-19（Codex 2026-12-01 审查 AND-01 / AND-02）：接口失败不再当成空页——
 * 冷启失败给可重试的错误页；刷新失败保留旧卡（连着失败也保留）；追加失败保住翻页游标，
 * 原因单独记在 [Status.appendError]，界面上由用户点「重试」再取同一页。
 */
class FocusViewModel(
    private val repo: FocusRepository,
    private val scope: CoroutineScope,
) {
    /** 频道的加载状态：下拉指示器、尾部那一行、还剩不剩下一页 */
    data class Status(
        val refreshing: Boolean = false,
        val appending: Boolean = false,
        /** 上一次追加失败的原因；null=没有失败的追加。追加失败不改变 [state]，列表和位置都不动 */
        val appendError: String? = null,
        val hasMore: Boolean = true,
        /**
         * 首页被整个换掉的次数（初次取到、刷新成功）；追加下一页不算。界面据此让停在最上面的列表从新的第一张卡看——
         * 不然原来那张卡还停在顶上，排到它前面的新卡被顶到屏幕上面（见 designsystem.NewFirstPageFromTop）
         */
        val firstPageGen: Int = 0,
    )

    /** 每频道独立状态（九路信息流，批 4 起；Map 开销可忽略） */
    private val channelStates = FocusChannel.entries.associateWith {
        MutableStateFlow<UiState<List<NewsItem>>>(UiState.InitialLoading)
    }
    private val channelStatus = FocusChannel.entries.associateWith { MutableStateFlow(Status()) }
    val stateOf: Map<FocusChannel, StateFlow<UiState<List<NewsItem>>>> = channelStates
        .mapValues { it.value }

    var currentChannel: FocusChannel = FocusChannel.WUYU
        private set

    private val nextPage = FocusChannel.entries.associateWith { AtomicInteger(1) }

    /**
     * 刷新与追加共用一把互斥锁（同一频道同时只有一个请求在途）。刻意不做成可观察状态：
     * 列表尾部的自动预取盯着「在不在加载」，失败后如果它看得见这把锁松开，会自己再发、停不下来。
     */
    private val busy = FocusChannel.entries.associateWith { AtomicBoolean(false) }

    fun state(channel: FocusChannel): StateFlow<UiState<List<NewsItem>>> = stateOf.getValue(channel)

    fun status(channel: FocusChannel): StateFlow<Status> = channelStatus.getValue(channel)

    fun select(channel: FocusChannel) {
        currentChannel = channel
        if (channelStates.getValue(channel).value is UiState.InitialLoading) {
            load(channel)
        }
    }

    /** 频道手里的列表（Data / Stale 都算；没有就是 null） */
    private fun itemsOf(channel: FocusChannel): List<NewsItem>? =
        when (val s = channelStates.getValue(channel).value) {
            is UiState.Data<*> -> {
                @Suppress("UNCHECKED_CAST")
                s.value as List<NewsItem>
            }
            is UiState.Stale<*> -> {
                @Suppress("UNCHECKED_CAST")
                s.stale as List<NewsItem>
            }
            else -> null
        }

    /** 换列表内容，状态的种类不变：一次成功的追加不该抹掉「刷新失败」的提示 */
    private fun setStateWith(channel: FocusChannel, list: List<NewsItem>) {
        val old = channelStates.getValue(channel).value
        channelStates.getValue(channel).value =
            if (old is UiState.Stale<*>) UiState.Stale(list, old.error) else UiState.Data(list)
    }

    private fun setStatus(channel: FocusChannel, transform: Status.() -> Status) {
        channelStatus.getValue(channel).value = channelStatus.getValue(channel).value.transform()
    }

    /**
     * 刷新（A24-04）：回第 1 页；成功后推进游标到 2。
     * 失败时**保留旧列表**（Stale，不管之前是 Data 还是已经 Stale）——没有旧数据才退 RetryableError。
     */
    fun load(channel: FocusChannel) {
        if (!busy.getValue(channel)!!.compareAndSet(false, true)) return
        // 调试包：每次刷新记一行——下拉刷新有没有触发，上机探针靠这一行数（正式包不记）。
        // JVM 单测（调试变体，DEBUG 也是 true）里没有 android.util.Log，不包一层就是「not mocked」（FocusFailureStatesTest、
        // ChannelAlignmentTest 走这条路径，2027-01-01 出 2.9.1 的包时 15 条红在这里）
        if (io.github.deserthouse.sdgun.BuildConfig.DEBUG) {
            runCatching { android.util.Log.d("SDFocus", "refresh $channel hadItems=${itemsOf(channel)?.size ?: 0}") }
        }
        setStatus(channel) { copy(refreshing = true) }
        scope.launch {
            val result = try {
                repo.loadChannel(channel.catId, 1)
            } catch (e: Exception) {
                ChannelPage.Malformed
            }
            val old = itemsOf(channel)
            when (result) {
                is ChannelPage.Ok -> {
                    if (result.items.isEmpty()) {
                        // 服务端确认这一页是空的（翻过末页实测就是 success:true + 空 list）
                        channelStates.getValue(channel).value = UiState.Empty("该频道暂无内容")
                    } else {
                        nextPage.getValue(channel)!!.set(2)
                        setStatus(channel) {
                            copy(appendError = null, hasMore = 2 <= MAX_PAGES, firstPageGen = firstPageGen + 1)
                        }
                        channelStates.getValue(channel).value = UiState.Data(result.items)
                    }
                }
                else -> {
                    channelStates.getValue(channel).value = if (old != null) {
                        UiState.Stale(old, "刷新失败（${result.failureLabel()}），显示的是之前的内容")
                    } else {
                        UiState.RetryableError("资讯加载失败（${result.failureLabel()}）")
                    }
                }
            }
            setStatus(channel) { copy(refreshing = false) }
            busy.getValue(channel)!!.set(false)
        }
    }

    /** 是否还有下一页可取 */
    fun hasMore(channel: FocusChannel): Boolean = channelStatus.getValue(channel).value.hasMore

    /** 追加在途标志（界面按钮态） */
    fun loadingMore(channel: FocusChannel): Boolean = channelStatus.getValue(channel).value.appending

    /**
     * 追加下一页。失败时列表、状态、游标都不动，只记下原因——再调一次取的还是同一页。
     * 合法空页（或整页都是已有的条目）才把游标推到末页。
     */
    fun loadMore(channel: FocusChannel) {
        val list = itemsOf(channel) ?: return
        val page = nextPage.getValue(channel)!!.get()
        if (page > MAX_PAGES) return
        if (!busy.getValue(channel)!!.compareAndSet(false, true)) return
        setStatus(channel) { copy(appending = true) }
        scope.launch {
            val result = try {
                repo.loadChannel(channel.catId, page)
            } catch (e: Exception) {
                ChannelPage.Malformed
            }
            if (result is ChannelPage.Ok) {
                val (merged, added) = NewsRepository.mergeById(list, result.items)
                val next = if (added) page + 1 else MAX_PAGES + 1
                nextPage.getValue(channel)!!.set(next)
                setStatus(channel) { copy(appendError = null, hasMore = next <= MAX_PAGES) }
                setStateWith(channel, merged)
            } else {
                setStatus(channel) { copy(appendError = "加载后面的内容失败（${result.failureLabel()}）") }
            }
            setStatus(channel) { copy(appending = false) }
            busy.getValue(channel)!!.set(false)
        }
    }

    companion object {
        /**
         * A1-11：聚焦频道流客户端显式页数上限（服务端 step 行为与官方上限契约
         * 未核对前的保守护栏；频道表亦为固定表[cat_id 1~5 已探针实测]——
         * 服务端配置驱动改造=待 find_index 类配置契约实采后再议）。
         */
        private const val MAX_PAGES = 10
    }
}
