package io.github.deserthouse.sdgun.feature.feed

import androidx.compose.animation.core.animate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.core.designsystem.B1PullToRefresh
import io.github.deserthouse.sdgun.core.designsystem.SdShape
import io.github.deserthouse.sdgun.data.repository.NewsItem
import io.github.deserthouse.sdgun.feature.thread.sampleSize
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/**
 * 聚焦页（G2-A02）：页签 + 内容流。
 * UiState 八态全覆盖；切频道保留各自状态（频道状态由上层 Map 持有）。
 * 批 4（2026-12-13，频道一比一对齐官方）：上面一行是一级页签（官方首页的四个，[tabs]）；带分类的页签在它下面再一行
 * 分类页签（[channels] 里属于当前一级页签的那些），单列表的页签（今日热议、本周最热）没有第二行。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusPage(
    state: StateFlow<UiState<List<NewsItem>>>,
    channels: List<FocusChannel>,
    currentChannel: FocusChannel,
    onChannelSelect: (FocusChannel) -> Unit,
    /** 一级页签、当前的一级页签、点它的回调。不给就只有 [currentChannel] 所在的那一个页签（预览 / 旧调用点） */
    tabs: List<FocusTab> = listOf(currentChannel.tab),
    currentTab: FocusTab = currentChannel.tab,
    onTabSelect: (FocusTab) -> Unit = {},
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
    /** 批 V2（A2）：页签行收尽了没有（收尽时顶栏标题换成页签名 · 分类名，见 [focusShellTitle]）。函数类型参数不放末尾 */
    onCollapsedChange: (Boolean) -> Unit = {},
    /** 批 F（2027-01-01）：各频道「页签行收尽了没有 + 量到过的高度」，与 [listStates] 一样由调用方在导航图之外持有；不给则页面自持 */
    foldStates: Map<FocusChannel, FocusFoldState>? = null,
    /** 批 5（2027-01-01，审查报告 §三十八）：这个页签的官方模块（轮播、常用工具、横幅、公告），画在页签行下面、信息流上面，跟信息流一起滚；没有就不画 */
    modules: List<FocusModule> = emptyList(),
    /** 板块速览（批 5）：一行板块 chips，在官方模块的下面 */
    quickBoards: List<QuickBoard> = emptyList(),
    /** 模块里的链接怎么走要看登没登录（needlogin 的先去登录面）；[onOpenModuleLink] 收到的是那一项的名字与原始地址，分流由调用方做 */
    loggedIn: Boolean = false,
    onOpenModuleLink: (name: String, link: String) -> Unit = { _, _ -> },
    onOpenQuickBoard: (QuickBoard) -> Unit = {},
    /** 「全部工具」面板的清单从哪取（不给 = 面板里一直是「加载失败」） */
    loadAllTools: suspend () -> List<ModuleTool>? = { null },
    /** 这个页签的模块落定了没有（到了、空了、取不到都算）：没落定之前卡到了也先画骨架（批 5，见 [waitForModules]） */
    modulesSettled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    // A24-04/R2：每频道独立滚动位置——keyed 子组合件承载（频道切换即切换组合节点，
    // 各节点自有 rememberLazyListState；避免条件性 remember 的组合位错挂）
    key(currentChannel) {
        FocusFeed(
            state = state, currentChannel = currentChannel, channels = channels,
            onChannelSelect = onChannelSelect, onOpenTarget = onOpenTarget, onRetry = onRetry,
            tabs = tabs, currentTab = currentTab, onTabSelect = onTabSelect,
            hasMore = hasMore, loadingMore = loadingMore, onLoadMore = onLoadMore,
            onOpenAuthor = onOpenAuthor,
            listState = listStates?.get(currentChannel),
            refreshing = refreshing, appendError = appendError,
            firstPageGen = firstPageGen,
            onCollapsedChange = onCollapsedChange,
            fold = foldStates?.get(currentChannel),
            modules = modules, quickBoards = quickBoards,
            loggedIn = loggedIn, onOpenModuleLink = onOpenModuleLink, onOpenQuickBoard = onOpenQuickBoard,
            loadAllTools = loadAllTools, modulesSettled = modulesSettled,
            modifier = modifier,
        )
    }
}

/**
 * 页签行收尽了没有，和上一次量到的页签行全高（批 F，2027-01-01）。
 * 与各频道的滚动位置（LazyListState）放在同一处、由调用方在导航图之外持有：从帖子 / 作者页回来时列表接着原来的位置，
 * 页签行也接着原来的收放——两者留一个不留另一个，回来时内容会整体挪一个页签区的高度。
 * 批 V2 的详规（审查报告 34.3 A2）写的是「收起的状态不存、从子页回来时是放开的」，写的时候没算到这一层。
 * [headerPx] 是为了回来那一帧就对：页签行的高度要量了才知道，按上一次量到的高度先摆，第一帧就是收着的，不闪。
 */
class FocusFoldState {
    var folded by androidx.compose.runtime.mutableStateOf(false)
    var headerPx by androidx.compose.runtime.mutableIntStateOf(0)

    companion object {
        /** 进程重建之后跟着列表位置一起恢复 */
        val Saver = androidx.compose.runtime.saveable.listSaver<FocusFoldState, Any>(
            save = { listOf(it.folded, it.headerPx) },
            restore = { FocusFoldState().apply { folded = it[0] as Boolean; headerPx = it[1] as Int } },
        )
    }
}

@Composable
private fun FocusFeed(
    state: StateFlow<UiState<List<NewsItem>>>,
    currentChannel: FocusChannel,
    channels: List<FocusChannel>,
    onChannelSelect: (FocusChannel) -> Unit,
    tabs: List<FocusTab>,
    currentTab: FocusTab,
    onTabSelect: (FocusTab) -> Unit,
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
    onCollapsedChange: (Boolean) -> Unit = {},
    fold: FocusFoldState? = null,
    modules: List<FocusModule> = emptyList(),
    quickBoards: List<QuickBoard> = emptyList(),
    loggedIn: Boolean = false,
    onOpenModuleLink: (name: String, link: String) -> Unit = { _, _ -> },
    onOpenQuickBoard: (QuickBoard) -> Unit = {},
    loadAllTools: suspend () -> List<ModuleTool>? = { null },
    modulesSettled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    // 调用方没给（预览 / 旧调用点）时自持一个
    val listState = listState ?: rememberLazyListState()
    // 下拉刷新成功时首页整个换了：列表原来停在最上面就从新的第一张卡看（追加下一页不动阅读位置）
    io.github.deserthouse.sdgun.core.designsystem.NewFirstPageFromTop(listState, firstPageGen)
    // 批 5：「全部工具」面板开没开（面板是单独的窗口，画在这一页的里面）
    var toolsSheetOpen by remember(currentChannel) { mutableStateOf(false) }
    val ui by state.collectAsState()
    // 批 5（2027-01-02）：卡片等模块落定，最多 MODULE_WAIT_MS——模块是列表最上面的表头项，先出卡、后出模块会把整列推下去
    // （浏览器的首页同一条规矩，pages.tsx）。只卡第一次：模块落定之后一直是真的；没有模块的页签一开始就是真的
    var moduleWaitOver by remember(currentTab) { mutableStateOf(false) }
    LaunchedEffect(currentTab, modulesSettled) {
        if (!modulesSettled) {
            kotlinx.coroutines.delay(MODULE_WAIT_MS)
            moduleWaitOver = true
        }
    }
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
        // 批 V2（A2，审查报告 §三十四 34.3）：页签行随滚动收起、跟手。收了多少记在这里。
        // 批 F（2027-01-01）：收尽了没有跟着这个频道的滚动位置走（[fold]，导航图之外持有）——从子页回来、换回看过的页签时
        // 原样接上；原来只记在 remember 里，回来就放开，列表的位置却留着，内容整体下移一个页签区。
        // 第一帧按上一次量到的高度摆（fold.headerPx），量到真高度之后改用真的。没有 [fold]（预览 / 旧调用点）就只在本页里记
        val density = LocalDensity.current
        var headerFull by remember { mutableIntStateOf(fold?.headerPx ?: 0) }
        var collapsed by remember { mutableIntStateOf(if (fold?.folded == true) fold.headerPx else 0) }
        val settleSpec = io.github.deserthouse.sdgun.core.designsystem.sdStateSpec<Float>()
        val connection = remember(settleSpec) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    // 列表（与它里面的下拉刷新）拿到之前先过这里：手指往上走先收、往下走先放，页签行吃不完的才轮到列表
                    val eaten = collapseConsume(collapsed.toFloat(), available.y, headerFull.toFloat())
                    if (eaten != 0f) collapsed = (collapsed - eaten).roundToInt().coerceIn(0, headerFull)
                    return Offset(0f, eaten)
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    // 抬手时收了一半：落到近的那一头（系统动画关了就直接到位）
                    if (collapsed > 0 && collapsed < headerFull) {
                        val target = if (collapsed * 2 >= headerFull) headerFull else 0
                        animate(collapsed.toFloat(), target.toFloat(), animationSpec = settleSpec) { value, _ -> collapsed = value.roundToInt() }
                    }
                    return Velocity.Zero
                }
            }
        }
        val headerDp = with(density) { (headerFull - collapsed).coerceAtLeast(0).toDp() }
        LaunchedEffect(collapsed, headerFull) {
            val gone = headerFull > 0 && collapsed >= headerFull
            onCollapsedChange(gone)
            fold?.folded = gone
        }
        DisposableEffect(Unit) { onDispose { onCollapsedChange(false) } }
        Column(Modifier.padding(padding).fillMaxSize().nestedScroll(connection)) {
            // R0-4（A31-S08）：inset 所有权归 TabShell（content 消费完整 padding）——
            // B0-1 的逐页 statusBarsPadding 属掩盖性修复，撤除防双倍留白
            // 批 4：一级页签（官方首页的四个）在上；带分类的页签在它下面再一行，单列表的页签没有第二行
            val feeds = channels.filter { it.tab == currentChannel.tab }
            // 页签行的高度随收起量变：里面的内容照原样量（不受限），多出来的那截裁在下面
            Box(Modifier.fillMaxWidth().height(headerDp).clipToBounds()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .wrapContentHeight(unbounded = true, align = Alignment.Top)
                        .onSizeChanged {
                            headerFull = it.height
                            // 批 F：量到的真高度记下来（下一次回来那一帧按它摆）；记着收尽的，按真高度收着
                            if (fold != null) {
                                fold.headerPx = it.height
                                if (fold.folded) collapsed = it.height
                            }
                        },
                ) {
                    ChannelBar(
                        labels = tabs.map { it.label }, selectedIdx = tabs.indexOf(currentTab),
                        emphasized = true, tag = "focus_tab", onSelect = { i -> tabs.getOrNull(i)?.let(onTabSelect) },
                    )
                    if (feeds.size > 1) {
                        ChannelBar(
                            labels = feeds.map { it.label }, selectedIdx = feeds.indexOf(currentChannel),
                            emphasized = false, tag = "focus_feed", onSelect = { i -> feeds.getOrNull(i)?.let(onChannelSelect) },
                        )
                    }
                }
            }
        when (val s = ui) {
            is UiState.InitialLoading -> io.github.deserthouse.sdgun.core.designsystem.SkeletonList(
                rows = 5, withMedia = true, modifier = Modifier.fillMaxSize())

            // 整面的状态走同一张脸（批 V2，审查报告 §三十四 34.2 表 2）。文字与原先一字不差——上机脚本按这些字认页面
            is UiState.Empty -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                io.github.deserthouse.sdgun.core.designsystem.StateFace(
                    io.github.deserthouse.sdgun.core.designsystem.StateKind.EMPTY,
                    s.message ?: "暂无内容",
                    actionLabel = "重试", onAction = onRetry,
                )
            }

            is UiState.RetryableError -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                io.github.deserthouse.sdgun.core.designsystem.StateFace(
                    io.github.deserthouse.sdgun.core.designsystem.StateKind.FAILED,
                    s.error,
                    actionLabel = "重试", onAction = onRetry,
                )
            }

            is UiState.AuthRequired -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                io.github.deserthouse.sdgun.core.designsystem.StateFace(io.github.deserthouse.sdgun.core.designsystem.StateKind.AUTH_REQUIRED, "需要登录")
            }

            is UiState.PermissionDenied -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                io.github.deserthouse.sdgun.core.designsystem.StateFace(io.github.deserthouse.sdgun.core.designsystem.StateKind.NO_PERMISSION, s.message)
            }

            // A-19：正常、旧数据、刷新中三种走同一个分支——旧数据态也能下拉重试；
            // 分成三个分支的话状态一换列表就被重建，「刷新失败」的横幅也撤掉了下拉
            is UiState.Data<*>, is UiState.Stale<*>, is UiState.Refreshing<*> -> {
                @Suppress("UNCHECKED_CAST")
                val items = when (s) {
                    is UiState.Data<*> -> s.value as List<NewsItem>
                    is UiState.Stale<*> -> s.stale as List<NewsItem>
                    else -> (s as UiState.Refreshing<List<NewsItem>>).stale
                }
                if (waitForModules(modulesSettled, moduleWaitOver)) {
                    // 批 5：卡到了、模块还没落定——骨架接着画（模块到了卡与模块一起出，不被推走）
                    io.github.deserthouse.sdgun.core.designsystem.SkeletonList(
                        rows = 5, withMedia = true, modifier = Modifier.fillMaxSize())
                } else {
                    // 刷新失败的提示占列表上方的一行（出现时列表整体下移，不盖住第一张卡）；重试在途时先让位给下拉指示器。
                    // 旧卡还在，所以是低强调的一条（批 V1-b 第 9 条），不用红底
                    val staleMessage = (s as? UiState.Stale<*>)?.error?.takeIf { !refreshing }
                    Column(Modifier.fillMaxSize()) {
                        // 刷新失败后的「重试」和下拉刷新一样：也把空着的图重新取
                        io.github.deserthouse.sdgun.core.designsystem.PinnedStaleNote(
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
                            modules = modules, quickBoards = quickBoards,
                            loggedIn = loggedIn, onOpenModuleLink = onOpenModuleLink,
                            onOpenQuickBoard = onOpenQuickBoard,
                            onOpenAllTools = { toolsSheetOpen = true },
                        )
                    }
                }
                }
            }
        }
        }
    }
    if (toolsSheetOpen) {
        FocusToolsSheet(
            load = loadAllTools, loggedIn = loggedIn, onOpenLink = onOpenModuleLink,
            onDismiss = { toolsSheetOpen = false },
        )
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
    modules: List<FocusModule> = emptyList(),
    quickBoards: List<QuickBoard> = emptyList(),
    loggedIn: Boolean = false,
    onOpenModuleLink: (name: String, link: String) -> Unit = { _, _ -> },
    onOpenQuickBoard: (QuickBoard) -> Unit = {},
    onOpenAllTools: () -> Unit = {},
) {
    // B1-4：尾部预取（倒数 3 项进视口即自动加载）——「加载更多」钮降级为状态指示。
    // A-18：追加失败后自动预取停住，失败的页只由用户点「重试」再取
    io.github.deserthouse.sdgun.core.designsystem.InfiniteScrollHandler(
        listState = listState, isLoadingMore = loadingMore,
        hasMore = hasMore && appendError == null,
        onLoadMore = onLoadMore,
    )
    // 批 5：表头项（官方模块 + 板块速览）的项数变了——变多了、而列表原来停在最上面的，回到最上面把它们露出来（见 [revealHeaders]）
    val headerCount = modules.size + if (quickBoards.isNotEmpty()) 1 else 0
    var headerCountSeen by remember(listState) { mutableIntStateOf(headerCount) }
    LaunchedEffect(headerCount) {
        val before = headerCountSeen
        headerCountSeen = headerCount
        // 第一张可见的项按 key 认（LazyListItemInfo.key）：这一帧的布局还没量进去时它就是上一次量的那一张——两种时序下答案一样
        val firstKey = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key
        if (revealHeaders(before, headerCount, firstKey, listState.firstVisibleItemScrollOffset, items.firstOrNull()?.id)) {
            listState.scrollToItem(0)
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(padding),
        // 批 V1-b（审查报告 §二十八.4 第 1 条）：卡片之间从 6 dp 放宽到 10 dp——6 dp 时相邻两张卡几乎贴着，分不出是两张
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 批 5（审查报告 §三十八 38.2）：官方模块与板块速览是列表的表头项——跟信息流一起滚，次序照站点的配置，key 用配置里的次序
        modules.forEach { module ->
            item(key = "module_${module.order}", contentType = "focus_module") {
                FocusModuleItem(module, loggedIn, onOpenModuleLink, onOpenAllTools)
            }
        }
        if (quickBoards.isNotEmpty()) {
            item(key = "quick_boards", contentType = "focus_module") {
                FocusQuickBoards(quickBoards, onOpen = onOpenQuickBoard)
            }
        }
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

/**
 * 三图卡第 3 张上的「+N」：从罩着的这一格起还有几张（含这一格底下压着的那张）。这一格是半透明的，底下的图照画，
 * 看得出它也是其中一张，所以算在「还有」里：7 张的卡片第 3 格写「+5」。没有多出来的返回空串。
 * 2026-12-10（独立复审 R5a-02）：注释原来写「还有几张没显示」，和算式 −2 对不上；按这里的口径统一，实现不变。
 */
internal fun moreLabel(picCount: Int): String = if (picCount > 3) "+${picCount - 2}" else ""

/**
 * 表头项（批 5 的官方模块、板块速览）到了之后要不要回到最上面（纯函数，JVM 可测）。
 * LazyColumn 按 key 保持位置：模块插在原来第一张卡的上面时，卡还钉在原处、模块留在屏幕上面——刷新之后模块多了、
 * 或者模块的接口比 [MODULE_WAIT_MS] 还慢（卡等够了先出），不回到最上面就看不见它们。只在「表头变多了、而第一张可见的就是第一张卡、顶上一点没裁」时回：
 * 那正是「原来停在最上面」（表头来了以后卡还是第一个可见项）；往下翻过的——第一张可见的是别的卡、或者第一张卡被裁了一截——不动。
 * （2027-01-02 之前冷启动也是这条路：卡先出、模块后到再回上去，整列被推下去——现在卡等模块落定，见 [waitForModules]。）
 */
internal fun revealHeaders(headerBefore: Int, headerAfter: Int, firstKey: Any?, firstOffset: Int, firstCardKey: Any?): Boolean =
    headerAfter > headerBefore && firstOffset == 0 && firstKey != null && firstKey == firstCardKey

/** 卡片最多等模块多久（毫秒）：模块的接口卡住时卡照常先出（与浏览器首页的 INITIAL_BUDGET_MS 同一个数） */
internal const val MODULE_WAIT_MS = 1500L

/**
 * 卡到了、模块还没落定：骨架接着画（模块到了卡与模块一起出，卡不被推走）——纯函数，JVM 列真值表。
 * [waitOver] = 这一等用完了 [MODULE_WAIT_MS]。
 */
internal fun waitForModules(modulesSettled: Boolean, waitOver: Boolean): Boolean = !modulesSettled && !waitOver

/**
 * 页签行随滚动收起的吃法（纯函数，JVM 可测；批 V2，审查报告 §三十四 34.3 A2）。
 * [collapsed] 已收了多少（像素）、[delta] 这一帧要滚的量（负 = 手指往上走，内容往上）、[max] 页签行的全高。
 * 返回这一帧被页签行吃掉的量，正负同 [delta]：手指往上走先收、收到顶为止；往下走先放、放到 0 为止；
 * 放开着往下走不吃（留给下拉刷新）；页签行还没量出来（高 0）不吃。余下的才轮到列表。
 */
internal fun collapseConsume(collapsed: Float, delta: Float, max: Float): Float = when {
    max <= 0f -> 0f
    delta < 0f -> -minOf(-delta, (max - collapsed).coerceAtLeast(0f))
    delta > 0f -> minOf(delta, collapsed.coerceAtLeast(0f))
    else -> 0f
}

/**
 * 顶栏标题（纯函数，JVM 可测）：页签行收尽时位置由它接着说——「页签名 · 分类名」；
 * 只有一路的页签（没有分类那一行）、或者分类名与页签名相同的，只写页签名
 */
internal fun focusShellTitle(tab: String, feed: String?, singleRow: Boolean): String {
    val f = feed?.trim().orEmpty()
    return if (singleRow || f.isEmpty() || f == tab) tab else "$tab · $f"
}

/**
 * 聚焦卡片。批 A2 / A-15 起按图片数选版式（见 [feedCardLayout]）：官方的卡片是「标题 + 三张并排的图 + 作者」，
 * 一屏看得到三四张；此前每张卡都是整幅 16:9 封面加两行摘要，一屏只有一张半。带图的卡不再放摘要。
 */
@Composable
internal fun FeedCard(
    item: NewsItem,
    enabled: Boolean = true,
    onOpenAuthor: (Long) -> Unit = {},
    onClick: () -> Unit,
) {
    // 批 V2（A1，审查报告 §三十四 34.3）：卡片做薄——卡底是页面底色、一圈 1 dp 的细边，不要实心卡的那一层容器色与高度
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        shape = MaterialTheme.shapes.small,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp)) {
            when (feedCardLayout(item.pics.size)) {
                FeedCardLayout.THREE -> {
                    CardTitle(item)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        item.pics.forEachIndexed { i, url ->
                            key(url) {
                                // 一排图片格只在外侧裁 12 dp 的角，格与格相邻处是 4 dp（SdShape.tile）
                                val tileShape = SdShape.tile(i, item.pics.size)
                                val tile = Modifier
                                    .weight(1f)
                                    .aspectRatio(4f / 3f)
                                if (i == 2) {
                                    // 整格按格子的轮廓裁：「+N」那一层的方角不再露在图片圆角的外面（2026-12-24 读样本页的截图看到的）
                                    Box(tile.clip(tileShape)) {
                                        CardImage(url, Modifier.fillMaxSize(), shape = tileShape, maxEdge = 360, description = "")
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
                                    CardImage(url, tile, shape = tileShape, maxEdge = 360, description = if (i == 0) "封面" else "")
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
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

/** 作者行的三样（纯函数，JVM 可测；批 V1-b，审查报告 §二十八.4 第 1 条）：头像是不是作者入口、名字位置写什么、那几个字是不是作者入口 */
internal data class AuthorRowSpec(
    /** 头像能点进作者资料页：有作者编号就能 */
    val avatarIsEntry: Boolean,
    /** 名字位置的字：有昵称写昵称；只有作者编号的条目写「来自 某频道」 */
    val who: String,
    /** 名字那几个字能不能点：只有它真是昵称的时候才能——「来自 某频道」是出处，不是人 */
    val nameIsEntry: Boolean,
    /** 名字是昵称（不是出处） */
    val hasName: Boolean,
)

/**
 * 四个板块频道的条目只有作者编号、没有昵称。此前「来自 某频道」这几个字也做成可点的，点了进的是作者资料页——
 * 出处文字假扮了人名。现在：头像照旧是作者入口（有编号就能点），「来自 某频道」只说明出处、不可点。
 * 缺作者编号时头像也不可点；昵称后面照旧跟出处、时间和评论数。
 */
internal fun authorRowSpec(authorId: Long?, authorName: String?, source: String): AuthorRowSpec {
    val name = authorName?.trim().orEmpty()
    return if (name.isNotEmpty()) {
        AuthorRowSpec(avatarIsEntry = (authorId ?: 0L) > 0, who = name, nameIsEntry = (authorId ?: 0L) > 0, hasName = true)
    } else {
        AuthorRowSpec(avatarIsEntry = (authorId ?: 0L) > 0, who = "来自 $source", nameIsEntry = false, hasName = false)
    }
}

/** 作者行：头像与昵称是作者入口（A0-6）；出处文字不可点（批 V1-b） */
@Composable
private fun AuthorRow(item: NewsItem, onOpenAuthor: (Long) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val uid = item.authorId ?: 0L
        val spec = authorRowSpec(item.authorId, item.authorName, item.source)
        io.github.deserthouse.sdgun.core.image.UserAvatar(
            url = item.authorAvatar, name = if (spec.hasName) spec.who else "作者", sizeDp = 22.dp, uid = uid,
            modifier = Modifier.clickable(enabled = spec.avatarIsEntry) { onOpenAuthor(uid) },
        )
        Spacer(Modifier.width(6.dp))
        Text(
            spec.who,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .let { m -> if (spec.nameIsEntry) m.clickable { onOpenAuthor(uid) } else m },
        )
        Spacer(Modifier.width(8.dp))
        Text(
            listOfNotNull(
                item.source.takeIf { spec.hasName && it.isNotBlank() },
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
private fun CardImage(url: String, modifier: Modifier, maxEdge: Int, description: String, shape: Shape = MaterialTheme.shapes.small) {
    io.github.deserthouse.sdgun.core.image.RemoteImage(
        url = url,
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant, shape),
        shape = shape,
        contentDescription = description,
        maxEdge = maxEdge,
    ) {}
}

/**
 * 页签行。批 4（2026-12-13）起两处用它：一级页签（官方首页的四个，[emphasized]）和它下面的分类页签
 * （聚焦的五个、聚焦NERF 的两个）。
 * 站点给这些分类起的就是「页签名」，官方客户端也是当页签画的（`tests/va7/off_L0.png`）。2026-12-09 之前这里是五个
 * FilterChip：名字是自己起的两个字，一排放得下；换成站点的名字之后一排放不下，第五个被屏幕边裁掉半个字
 * （读 `av18_b1b_channel_names.png` 发现的）。没有直接用 M3 的 TabRow：它把页签平分屏宽，扣掉页签自己的留白放不下四个字的
 * 「今日新帖」。这里页签按名字的宽度排；放不下的时候（窄屏、大字号）这一行能左右滑，选中的页签自己滑进屏里。
 * 两行挨着，靠 [emphasized] 分主次：一级页签字大一号、选中时加粗、线粗一点。
 * 每个页签带一个 testTag（`<tag>_<序号>`，界面树里是 resource-id）：上机检查按它认「这一行里有几个页签」。
 */
@Composable
private fun ChannelBar(
    labels: List<String>,
    selectedIdx: Int,
    emphasized: Boolean,
    tag: String,
    onSelect: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
        ) {
            labels.forEachIndexed { i, label ->
                ChannelTab(
                    label, selected = i == selectedIdx, emphasized = emphasized,
                    tag = "${tag}_$i", onClick = { onSelect(i) },
                )
            }
        }
        HorizontalDivider(
            Modifier.fillMaxWidth(),
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

/**
 * 一个页签：名字左右各留 10 dp；一级页签高 51 dp（名字一行 + 上下各 12 dp + 3 dp 的线），分类页签矮一些。
 * 选中的那条线是主题色，没选中时透明。
 * 批 V1-b（审查报告 §二十八.4 第 1 条）：分类页签选中的样子换成浅色的胶囊、不画线——原来两行各有一条同样颜色的线
 * * （一级一条 3 dp、分类一条 2 dp），屏上同时亮着两条，分不出哪一条说的是「现在在哪一页」。
 * 高度 32 dp（原来 30 dp：上下各 8 + 一行 20 + 线 2），上机检查按节点现读矩形，不写死。
 */
@Composable
private fun ChannelTab(
    label: String,
    selected: Boolean,
    emphasized: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val bring = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) {
        // 这一行要滑才看得全的时候，选中的页签自己滑进屏里（页签还没挂上的时候它会抛，忽略）
        if (selected) runCatching { bring.bringIntoView() }
    }
    val colors = MaterialTheme.colorScheme
    if (!emphasized) {
            androidx.compose.foundation.layout.Box(
                Modifier
                    .padding(horizontal = 4.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (selected) colors.secondaryContainer else Color.Transparent)
                    .bringIntoViewRequester(bring)
                    .testTag(tag)
                    .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
            Text(
                label,
                color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
        }
        return
    }
    Column(
        Modifier
            .width(IntrinsicSize.Max)
            .bringIntoViewRequester(bring)
            .testTag(tag)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(Modifier.padding(horizontal = 10.dp, vertical = if (emphasized) 12.dp else 8.dp)) {
            Text(
                label,
                color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                style = if (emphasized) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge,
                fontWeight = if (emphasized && selected) FontWeight.SemiBold else null,
                maxLines = 1,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (emphasized) 3.dp else 2.dp)
                .background(if (selected) colors.primary else Color.Transparent),
        )
    }
}
