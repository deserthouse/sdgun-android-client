package io.github.deserthouse.sdgun.feature.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.zIndex
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.core.designsystem.B1PullToRefresh
import io.github.deserthouse.sdgun.data.repository.NewsItem
import io.github.deserthouse.sdgun.feature.thread.sampleSize
import kotlinx.coroutines.flow.StateFlow

/**
 * 聚焦页（G2-A02）：频道条+内容流。
 * UiState 八态全覆盖；切频道保留各自状态（频道状态由上层 Map 持有）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusPage(
    state: StateFlow<UiState<List<NewsItem>>>,
    channels: List<FocusChannel>,
    currentChannel: FocusChannel,
    onChannelSelect: (FocusChannel) -> Unit,
    onOpenTarget: (io.github.deserthouse.sdgun.data.repository.FeedTarget?) -> Unit,
    onRetry: () -> Unit,
    hasMore: Boolean,
    loadingMore: Boolean,
    onLoadMore: () -> Unit,
    /** A0-6：点卡片上的作者头像或名字，进这位作者的资料页 */
    onOpenAuthor: (Long) -> Unit = {},
    /** A-5（AD06）：各频道的滚动位置，由调用方在导航图之外持有（进帖子再返回时原样接上）；不给则页面自持 */
    listStates: Map<FocusChannel, LazyListState>? = null,
    /** A-19：下拉指示器（刷新在途）；旧数据态同样能下拉 */
    refreshing: Boolean = false,
    /** A-18：上一次追加失败的原因；有值时列表尾部出「重试」行，自动预取停住 */
    appendError: String? = null,
    modifier: Modifier = Modifier,
) {
    // A24-04/R2：每频道独立滚动位置——keyed 子组合件承载（频道切换即切换组合节点，
    // 各节点自有 rememberLazyListState；避免条件性 remember 的组合位错挂）
    key(currentChannel) {
        FocusFeed(
            state = state, currentChannel = currentChannel, channels = channels,
            onChannelSelect = onChannelSelect, onOpenTarget = onOpenTarget, onRetry = onRetry,
            hasMore = hasMore, loadingMore = loadingMore, onLoadMore = onLoadMore,
            onOpenAuthor = onOpenAuthor,
            listState = listStates?.get(currentChannel),
            refreshing = refreshing, appendError = appendError,
            modifier = modifier,
        )
    }
}

@Composable
private fun FocusFeed(
    state: StateFlow<UiState<List<NewsItem>>>,
    currentChannel: FocusChannel,
    channels: List<FocusChannel>,
    onChannelSelect: (FocusChannel) -> Unit,
    onOpenTarget: (io.github.deserthouse.sdgun.data.repository.FeedTarget?) -> Unit,
    onRetry: () -> Unit,
    hasMore: Boolean,
    loadingMore: Boolean,
    onLoadMore: () -> Unit,
    onOpenAuthor: (Long) -> Unit = {},
    listState: LazyListState? = null,
    refreshing: Boolean = false,
    appendError: String? = null,
    modifier: Modifier = Modifier,
) {
    // 调用方没给（预览 / 旧调用点）时自持一个
    val listState = listState ?: rememberLazyListState()
    val ui by state.collectAsState()
    // A28-03 单一壳（审查补漏）：频道条不再借 topBar 槽（与 TabShell 顶栏构成结构双槽）；
    // status inset 由 TabShell 顶栏（M3 TopAppBar 默认 windowInsets）承担——A6 装机验证布局
    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
        // WP9/V01 修正：TabShell 已交付完整 padding——内层 Scaffold 默认
        // contentWindowInsets 再计一次 system bar = 根页顶部 ~60dp 空白（实拍实锤）
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
    ) { padding ->
        // B0-1（V1 修复）：Scaffold content 是 Box——旧写法 Column(频道条) 与 when(内容)
        // 是兄弟节点互相叠放，fillMaxSize 的内容层把频道条盖死。改单列纵排。
        Column(Modifier.padding(padding).fillMaxSize()) {
            // R0-4（A31-S08）：inset 所有权归 TabShell（content 消费完整 padding）——
            // B0-1 的逐页 statusBarsPadding 属掩盖性修复，撤除防双倍留白
            ChannelBar(channels, currentChannel, onChannelSelect)
        when (val s = ui) {
            is UiState.InitialLoading -> io.github.deserthouse.sdgun.core.designsystem.SkeletonList(
                rows = 5, withMedia = true, modifier = Modifier.fillMaxSize())

            is UiState.Empty -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(s.message ?: "暂无内容", style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = onRetry) { Text("重试") }
            }

            is UiState.RetryableError -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(s.error, style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = onRetry) { Text("重试") }
            }

            is UiState.AuthRequired -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) { Text("需要登录", style = MaterialTheme.typography.bodyLarge) }

            is UiState.PermissionDenied -> Text(
                s.message, modifier = Modifier.padding(16.dp),
            )

            // A-19：正常、旧数据、刷新中三种走同一个分支——旧数据态也能下拉重试；
            // 分成三个分支的话状态一换列表就被重建，「刷新失败」的横幅也撤掉了下拉
            is UiState.Data<*>, is UiState.Stale<*>, is UiState.Refreshing<*> -> {
                @Suppress("UNCHECKED_CAST")
                val items = when (s) {
                    is UiState.Data<*> -> s.value as List<NewsItem>
                    is UiState.Stale<*> -> s.stale as List<NewsItem>
                    else -> (s as UiState.Refreshing<List<NewsItem>>).stale
                }
                // 刷新失败的横幅浮在列表上方，不做列表的第 0 项（原因见 RetryBanner）；重试在途时先让位给下拉指示器
                val staleMessage = (s as? UiState.Stale<*>)?.error?.takeIf { !refreshing }
                Box {
                    B1PullToRefresh(refreshing = refreshing, onRefresh = onRetry) {
                        FeedList(
                            items = items,
                            appendError = appendError,
                            onOpenTarget = onOpenTarget,
                            padding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                            hasMore = hasMore, loadingMore = loadingMore, onLoadMore = onLoadMore,
                            onOpenAuthor = onOpenAuthor, listState = listState,
                        )
                    }
                    if (staleMessage != null) {
                        io.github.deserthouse.sdgun.core.designsystem.RetryBanner(
                            staleMessage, onRetry = onRetry,
                            modifier = Modifier.align(Alignment.TopCenter).zIndex(1f),
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun FeedList(
    items: List<NewsItem>,
    onOpenTarget: (io.github.deserthouse.sdgun.data.repository.FeedTarget?) -> Unit,
    padding: androidx.compose.foundation.layout.PaddingValues,
    hasMore: Boolean,
    loadingMore: Boolean,
    onLoadMore: () -> Unit,
    onOpenAuthor: (Long) -> Unit = {},
    appendError: String? = null,
    listState: androidx.compose.foundation.lazy.LazyListState,
) {
    // B1-4：尾部预取（倒数 3 项进视口即自动加载）——「加载更多」钮降级为状态指示。
    // A-18：追加失败后自动预取停住，失败的页只由用户点「重试」再取
    io.github.deserthouse.sdgun.core.designsystem.InfiniteScrollHandler(
        listState = listState, isLoadingMore = loadingMore,
        hasMore = hasMore && appendError == null,
        onLoadMore = onLoadMore,
    )
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(items, key = { it.id }) { item ->
            FeedCard(item, enabled = item.target != null, onOpenAuthor = onOpenAuthor) {
                item.target?.let(onOpenTarget)
            }
        }
        if (appendError != null) {
            item(key = "append_error") {
                io.github.deserthouse.sdgun.core.designsystem.RetryBanner(appendError, onRetry = onLoadMore)
            }
        } else if (hasMore) {
            item(key = "load_more") {
                // B1-4：自动预取后仅余加载指示（点击保留兜底）
                TextButton(
                    onClick = onLoadMore,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (loadingMore) "加载中…" else "加载更多")
                }
            }
        }
    }
}

@Composable
private fun FeedCard(
    item: NewsItem,
    enabled: Boolean = true,
    onOpenAuthor: (Long) -> Unit = {},
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            // R3：封面渲染（走统一的小图加载器：地址规范化 + 缓存，A0-4；取不到时留底色框）
            item.coverUrl?.let { url ->
                FocusCover(url = url)
                Spacer(Modifier.height(6.dp))
            }
            Text(item.title, style = MaterialTheme.typography.titleSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.summary.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(item.summary, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(6.dp))
            // A0-6：作者行——头像与名字可点进资料页（四个板块频道的条目只有作者编号、没有作者名，写成「来自 某频道」）
            Row(verticalAlignment = Alignment.CenterVertically) {
                val uid = item.authorId ?: 0L
                val who = item.authorName ?: "来自 ${item.source}"
                io.github.deserthouse.sdgun.core.image.UserAvatar(
                    url = item.authorAvatar, name = who, sizeDp = 22.dp, uid = uid,
                    modifier = Modifier.clickable(enabled = uid > 0) { onOpenAuthor(uid) },
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    who,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(enabled = uid > 0) { onOpenAuthor(uid) },
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    listOfNotNull(
                        item.source.takeIf { item.authorName != null && it.isNotBlank() },
                        item.timeText,
                        item.comments?.let { "$it 评论" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** R3：聚焦封面——封面上限 16:9 裁切（N5/V01），加载期固定占位盒防行高跳变；地址规范化与缓存在 core.image。 */
@Composable
private fun FocusCover(url: String) {
    val shape = MaterialTheme.shapes.medium
    io.github.deserthouse.sdgun.core.image.RemoteImage(
        url = url,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .aspectRatio(16f / 9f)
            .background(MaterialTheme.colorScheme.surfaceVariant, shape),
        shape = shape,
        contentDescription = "封面",
        maxEdge = 1080,
        retryLabel = true,
    ) {}
}

@Composable
private fun ChannelBar(
    channels: List<FocusChannel>,
    current: FocusChannel,
    onSelect: (FocusChannel) -> Unit,
) {
    androidx.compose.foundation.lazy.LazyRow(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(channels, key = { it.catId }) { ch ->
            FilterChip(
                selected = ch == current,
                onClick = { onSelect(ch) },
                label = { Text(ch.label) },
            )
        }
    }
}
