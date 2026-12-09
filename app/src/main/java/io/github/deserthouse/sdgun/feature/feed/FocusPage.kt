package io.github.deserthouse.sdgun.feature.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
    /** 首页被整个换掉的次数（FocusViewModel.Status.firstPageGen）：停在最上面时，换了首页就从新的第一张卡看 */
    firstPageGen: Int = 0,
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
            firstPageGen = firstPageGen,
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
    firstPageGen: Int = 0,
    modifier: Modifier = Modifier,
) {
    // 调用方没给（预览 / 旧调用点）时自持一个
    val listState = listState ?: rememberLazyListState()
    // 下拉刷新成功时首页整个换了：列表原来停在最上面就从新的第一张卡看（追加下一页不动阅读位置）
    io.github.deserthouse.sdgun.core.designsystem.NewFirstPageFromTop(listState, firstPageGen)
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
                // 刷新失败的提示占列表上方的一行（出现时列表整体下移，不盖住第一张卡）；重试在途时先让位给下拉指示器
                val staleMessage = (s as? UiState.Stale<*>)?.error?.takeIf { !refreshing }
                Column(Modifier.fillMaxSize()) {
                    // 刷新失败后的「重试」和下拉刷新一样：也把空着的图重新取
                    io.github.deserthouse.sdgun.core.designsystem.PinnedRetryBanner(
                        staleMessage,
                        onRetry = {
                            io.github.deserthouse.sdgun.core.image.SdImages.resetFailures()
                            onRetry()
                        },
                    )
                    B1PullToRefresh(
                        refreshing = refreshing, onRefresh = onRetry,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    ) {
                        FeedList(
                            items = items,
                            appendError = appendError,
                            onOpenTarget = onOpenTarget,
                            padding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                            hasMore = hasMore, loadingMore = loadingMore, onLoadMore = onLoadMore,
                            onOpenAuthor = onOpenAuthor, listState = listState,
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

/** 批 A2 / A-15：聚焦卡片的三种版式，按能用的图片数自动选 */
internal enum class FeedCardLayout { THREE, SINGLE, TEXT }

/** 3 张及以上三图并排；1 ~ 2 张右侧一张缩略图；没有图是文字卡（标题 + 摘要 + 作者行） */
internal fun feedCardLayout(picCount: Int): FeedCardLayout = when {
    picCount >= 3 -> FeedCardLayout.THREE
    picCount >= 1 -> FeedCardLayout.SINGLE
    else -> FeedCardLayout.TEXT
}

/** 三图卡第 3 张上的「+N」：还有几张没显示。没有多出来的返回空串 */
internal fun moreLabel(picCount: Int): String = if (picCount > 3) "+${picCount - 2}" else ""

/**
 * 聚焦卡片。批 A2 / A-15 起按图片数选版式（见 [feedCardLayout]）：官方的卡片是「标题 + 三张并排的图 + 作者」，
 * 一屏看得到三四张；此前每张卡都是整幅 16:9 封面加两行摘要，一屏只有一张半。带图的卡不再放摘要。
 */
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
            when (feedCardLayout(item.pics.size)) {
                FeedCardLayout.THREE -> {
                    CardTitle(item)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        item.pics.forEachIndexed { i, url ->
                            key(url) {
                                val tile = Modifier
                                    .weight(1f)
                                    .aspectRatio(4f / 3f)
                                if (i == 2) {
                                    Box(tile) {
                                        CardImage(url, Modifier.fillMaxSize(), maxEdge = 360, description = "")
                                        val more = moreLabel(item.picCount)
                                        if (more.isNotEmpty()) {
                                            Box(
                                                Modifier
                                                    .matchParentSize()
                                                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    more,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = androidx.compose.ui.graphics.Color.White,
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    // 读屏只读一次「封面」：第二、三张的说明留空（取到图之后界面树里是空说明的图片节点；占位框没有语义）
                                    CardImage(url, tile, maxEdge = 360, description = if (i == 0) "封面" else "")
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    AuthorRow(item, onOpenAuthor)
                }

                FeedCardLayout.SINGLE -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        CardTitle(item)
                        Spacer(Modifier.height(6.dp))
                        AuthorRow(item, onOpenAuthor)
                    }
                    Spacer(Modifier.width(10.dp))
                    CardImage(
                        item.pics.first(),
                        Modifier.width(104.dp).aspectRatio(4f / 3f),
                        maxEdge = 320,
                        description = "封面",
                    )
                }

                FeedCardLayout.TEXT -> {
                    CardTitle(item)
                    if (item.summary.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            item.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    AuthorRow(item, onOpenAuthor)
                }
            }
        }
    }
}

@Composable
private fun CardTitle(item: NewsItem) {
    Text(
        item.title,
        style = MaterialTheme.typography.titleSmall,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A0-6：作者行——头像与名字可点进资料页（四个板块频道的条目只有作者编号、没有作者名，写成「来自 某频道」） */
@Composable
private fun AuthorRow(item: NewsItem, onOpenAuthor: (Long) -> Unit) {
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

/**
 * 卡片上的一张图（批 A2 / A-15）：地址规范化与缓存在 core.image。取到之前是同尺寸的底色框，行高不跳变。
 * 取不到时自动重试，不摆「点击重试」——卡片本身可点，再叠一层重试会误触。
 */
@Composable
private fun CardImage(url: String, modifier: Modifier, maxEdge: Int, description: String) {
    val shape = MaterialTheme.shapes.small
    io.github.deserthouse.sdgun.core.image.RemoteImage(
        url = url,
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant, shape),
        shape = shape,
        contentDescription = description,
        maxEdge = maxEdge,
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
