package io.github.deserthouse.sdgun.feature.community

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.BoardListRepository

/**
 * 顶栏要不要摆回展开的位置（纯函数，JVM 可测）：只有筛选真的变了才要。
 * 页面第一次进入组合不要——顶栏本来就是展开的；从返回栈回来也不要——收起状态和列表位置都由 rememberSaveable
 * 恢复了，复位会把列表顶下去一个顶栏的高度（av19 F1）。[seenOrder] / [seenType] 是上一次进这段时的筛选值，
 * [seen] 为 false 表示还没有上一次。空串是合法的筛选值（默认排序 / 全部分类），所以「有没有上一次」另记一个布尔。
 */
internal fun topBarResetNeeded(seen: Boolean, seenOrder: String, seenType: String, order: String, type: String): Boolean =
    seen && (seenOrder != order || seenType != type)

/**
 * 板块页顶栏写的名字（纯函数，JVM 可测）。没有名字就写「板块」。
 * 2026-12-12：断网、或者首页还没取到的时候，从不带名字的链接（`shuidan://forumThreadList?fid=…`）进板块页，顶栏只有返回箭头——
 * 路由给的备用名字是空串，不是 null，下面那句「没有名字就写『板块』」走不到（av19 F4、av20 G3、av24 F1a 三张截图里都是）
 */
internal fun boardDisplayName(name: String?): String = name?.takeIf { it.isNotBlank() } ?: "板块"

/**
 * 板块页（G2-A04）：forumView 七排序+forumDetail 元数据/筛选 chips+置顶区隔。
 * UiState 覆盖初始/加载/数据/空/失败；排序切换先取消旧请求再重置游标。
 * R5（U3-a）：orders/threadTypes chips 接 VM（筛选变化=新代际重拉）；meta 在手即常驻显示
 * （筛选切换的 InitialLoading 期间 chips 不消失，防行高跳变）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardPage(
    state: UiState<BoardListRepository.PageResult>,
    meta: BoardListRepository.BoardMeta?,
    onOpenThread: (Long, String) -> Unit,
    onBack: () -> Unit = {},
    onLoadMore: (() -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    isLoadingMore: Boolean = false,
    currentOrder: String = "",
    currentTypeId: String = "",
    onFilterChange: ((String, String) -> Unit)? = null,
    onPostThread: (() -> Unit)? = null,
    /** A0-6：点行里的头像或作者名，进这位作者的资料页 */
    onOpenAuthor: (Long) -> Unit = {},
    /** A-21：首屏没取到时的「重试」 */
    onRetry: (() -> Unit)? = null,
    /** A-21：上一次追加失败的原因；有值时列表尾部出「重试」行，自动预取停住 */
    appendError: String? = null,
    /** 首页被整个换掉的次数（BoardViewModel.firstPageGen）：停在最上面时，换了首页就从新的第一行看 */
    firstPageGen: Int = 0,
    /**
     * 批 6 ①（审查报告 §三十九 39.2）：加入 / 退出的按钮，在页头（顶栏的动作位——安卓的「发帖」是右下角的浮动按钮，
     * 不在顶栏）。null = 不画（拿不到板块树里的编号时）。驳回的理由写在筛选条上面一行。
     */
    join: JoinControl? = null,
    modifier: Modifier = Modifier,
) {
    // B1-2：顶栏随滚动收起（enterAlways）——列表回顶不遮挡（M3 列表页范式）
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    // 换排序 / 点分类之后列表回到第一行（列表状态跟着筛选走），顶栏不会自己回来：它只认手势，程序把列表放回顶上
    // 不算往上滑，要往上捋一点才出来（2026-12-10，2.6.2 已知第 2 项）。筛选真的变了才把它摆回展开的位置。
    // 这一段在页面重新进入组合时也会跑（从帖子 / 作者页返回：顶栏的收起状态和列表位置都由 rememberSaveable 恢复），
    // 那一次不能算换筛选——2026-12-11 调试包整套回归抓到：无条件复位的话，返回后顶栏被展开、列表被顶下去一个顶栏的
    // 高度（168 像素），「从帖子返回后位置不变」不成立。判法见 topBarResetNeeded：记下上一次的筛选值，比得出「变了」才算。
    // 第一版只记了「见过一次」，返回时读到的同样是「见过一次」，照样复位（条件写反了，上机 F1 仍然红才看出来）
    val filterSeen = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val seenOrder = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(currentOrder) }
    val seenType = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(currentTypeId) }
    LaunchedEffect(currentOrder, currentTypeId) {
        val reset = topBarResetNeeded(filterSeen.value, seenOrder.value, seenType.value, currentOrder, currentTypeId)
        filterSeen.value = true
        seenOrder.value = currentOrder
        seenType.value = currentTypeId
        if (reset) {
            scrollBehavior.state.heightOffset = 0f
            scrollBehavior.state.contentOffset = 0f
        }
    }
    // 列表的滚动状态放在页面这一层：数据态 / 刷新态 / 旧数据态是三个分支，放在列表组件自己里面的话
    // 一换分支就丢，位置回到顶上
    // 批 A2 收尾：状态跟排序 / 类型走——换排序是另一份列表，要从头看。不这样的话 Compose 的列表按「原来第一行的编号」
    // 认位置：新顺序里排到它前面的行被顶到屏幕上面（只露出一条边），那一行不在新首页里时又按原下标打开（跳到中间）。
    // 从帖子返回时排序没变，位置照旧由 rememberSaveable 恢复（A-22）
    val listState = androidx.compose.runtime.saveable.rememberSaveable(
        currentOrder, currentTypeId, saver = LazyListState.Saver,
    ) { LazyListState() }
    // A-8（账本 AD09）：发帖按钮一直压在右下角那一行上（缩略图和大半行元数据），大字号下更明显。
    // 改成往下翻时收起、往回翻时回来（M3 对加长浮动按钮的做法）；列表底部的 120 dp 留白照旧，
    // 最后一行总能滚到按钮之外。A-22：收起状态随返回栈保存——列表位置保住了，按钮的状态也要对得上
    val fabGuard = remember { FabScrollGuard() }
    // 收起状态也跟排序 / 类型走：换了排序列表回到最上面，按钮跟着回来
    var fabHidden by androidx.compose.runtime.saveable.rememberSaveable(currentOrder, currentTypeId) { mutableStateOf(false) }
    // 只有真的在滚动时才更新收起状态。从帖子返回时守卫是新建的（它不知道之前收起了），列表位置一恢复就会
    // 读出来一次「没在滚动」的位置——拿它去写状态的话，保存下来的「已收起」会被冲掉，按钮重新出现（2026-12-04 实测）
    LaunchedEffect(listState) {
        snapshotFlow {
            Triple(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, listState.isScrollInProgress)
        }.collect { (index, offset, scrolling) ->
            fabGuard.onScroll(index, offset, scrolling)
            if (scrolling) fabHidden = fabGuard.hidden
        }
    }
    // 刷新成功、重新进页面时首页整个换了：列表原来停在最上面就从新的第一行看
    io.github.deserthouse.sdgun.core.designsystem.NewFirstPageFromTop(listState, firstPageGen)
    // 发帖按钮只在列表有内容（或确实没有帖子）的几种状态下显示：加载中、取失败、需要登录的页面上留着它没有意义
    // （断网冷进板块时失败页上一直有一个「发帖」——读失败态的截图时看到的）
    val listHasContent = state is UiState.Data<*> || state is UiState.Empty ||
        state is UiState.Stale<*> || state is UiState.Refreshing<*>
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        boardDisplayName(meta?.name),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                // WP2-A/V02：投稿动作唯一化（FAB 保留，顶栏入口退役）；批 6 ①：顶栏的动作位给加入 / 退出
                actions = {
                    if (join != null) {
                        JoinButton(join.joined, join.write, join.onToggle, join.onVerify)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
        floatingActionButton = {
            if (onPostThread != null) {
                AnimatedVisibility(
                    visible = !fabHidden && listHasContent,
                    // 批 V2（审查报告 §三十四 34.2 表 4）：进出的规格经 SdMotion——系统动画关了直接切到终态
                    enter = scaleIn(io.github.deserthouse.sdgun.core.designsystem.sdStateSpec()) + fadeIn(io.github.deserthouse.sdgun.core.designsystem.sdStateSpec()),
                    exit = scaleOut(io.github.deserthouse.sdgun.core.designsystem.sdStateSpec()) + fadeOut(io.github.deserthouse.sdgun.core.designsystem.sdStateSpec()),
                ) {
                    androidx.compose.material3.ExtendedFloatingActionButton(
                        onClick = onPostThread,
                        // 读屏的名字取自图标的说明，不取文字（加长浮动按钮把文字槽的语义清掉了）——
                        // 图标的说明原来写的是 null，读屏用户听到的是一个没有名字的按钮（2026-12-10，已知第 3 项）
                        icon = { Icon(Icons.Filled.Edit, contentDescription = "发帖") },
                        text = { Text("发帖") },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // 批 6 ①：加入 / 退出被驳回的那一句（顶栏里放不下），写在筛选条上面
            (join?.write as? JoinWrite.Rejected)?.let { rejected ->
                Text(
                    BoardJoinLogic.failText(rejected),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            val m = meta
            if (m != null && (m.orders.isNotEmpty() || m.threadTypes.isNotEmpty())) {
                BoardFilterBar(
                    meta = m,
                    currentOrder = currentOrder,
                    currentTypeId = currentTypeId,
                    enabled = onFilterChange != null,
                    onFilter = { o, t -> onFilterChange?.invoke(o, t) },
                )
            }
            // 批 V1-b（审查报告 §二十八.4 第 2 条）：选了一个最近没有帖子的分类，空态里给一个主操作「查看全部分类」——
            // 原来只有一句「这个分类最近没有帖子」，出路是自己回到分类那一排再点「全部」。空态上刷新没取到的那张脸也用它
            val showAll: (() -> Unit)? = if (onFilterChange != null && currentTypeId.isNotEmpty()) {
                { onFilterChange.invoke(currentOrder, "") }
            } else {
                null
            }
            when (state) {
                is UiState.InitialLoading -> io.github.deserthouse.sdgun.core.designsystem.SkeletonList(
                    rows = 6, modifier = Modifier.fillMaxSize())

                // 2026-12-12（独立复审 R8-14）：空态也包着下拉刷新。原来这一支只有一句话——空板块后来来了新帖、
                // 想再要一次，只能退出去重进（全页唯一没有出路的分支）
                is UiState.Empty -> BoardEmpty(
                    message = state.message ?: "该板块暂无帖子",
                    onRefresh = onRefresh,
                    onShowAll = showAll,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )

                is UiState.RetryableError -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(state.error, style = MaterialTheme.typography.bodyLarge)
                    // A-21：断网冷进时这里原来只有一句话（Codex 2026-12-01 实测），出了这个页再没有别的出路
                    if (onRetry != null) {
                        TextButton(onClick = onRetry) { Text("重试") }
                    }
                }

                is UiState.AuthRequired -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("该板块需要登录后查看", style = MaterialTheme.typography.bodyLarge)
                }

                // A-21：旧数据态和正常态走同一个分支——刷新失败后也能下拉；横幅带「重试」
                is UiState.Stale<*>, is UiState.Data<*>, is UiState.Refreshing<*> -> {
                    @Suppress("UNCHECKED_CAST")
                    val pr = when (state) {
                        is UiState.Data<*> -> state.value as BoardListRepository.PageResult
                        is UiState.Refreshing<*> -> state.stale as BoardListRepository.PageResult
                        else -> (state as UiState.Stale<*>).stale as BoardListRepository.PageResult
                    }
                    // 刷新失败的提示占列表上方的一行（出现时列表整体下移，不盖住第一行）；横幅带「重试」
                    val staleMessage = (state as? UiState.Stale<*>)?.error
                    when (boardEmptyFace(staleMessage, pr.rows.isEmpty())) {
                        // 批 V1-b（审查报告 §二十八.4 第 2、9 条）：手里一行都没有、上一次刷新又没取到——那一句话和
                        // 「查看全部分类」留着，上面是一条低强调的「刷新失败」+「重试」。原来这一支照旧写「暂无帖子 /
                        // 这个分类最近没有帖子」还转着圈；第一版包上则是整页换成「板块加载失败」（2026-12-22 上机看页面读出来的）
                        BoardEmptyFace.FAILED -> Column(Modifier.fillMaxSize()) {
                            io.github.deserthouse.sdgun.core.designsystem.PinnedStaleNote(
                                staleMessage,
                                onRetry = {
                                    io.github.deserthouse.sdgun.core.image.SdImages.resetFailures()
                                    onRefresh?.invoke()
                                },
                            )
                            BoardEmpty(
                                message = pr.emptyHint ?: "该板块暂无帖子",
                                onRefresh = onRefresh,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                onShowAll = showAll,
                            )
                        }
                        BoardEmptyFace.NO_POSTS ->
                            if (pr.rows.isEmpty()) {
                                // 空态里下拉的那一下（BoardViewModel.refresh 从空态进来）：那一句话还在，转着圈等
                                BoardEmpty(
                                    message = pr.emptyHint ?: "该板块暂无帖子",
                                    onRefresh = null,
                                    refreshing = true,
                                    modifier = Modifier.fillMaxWidth().weight(1f),
                                )
                            } else {
                                Column(Modifier.fillMaxSize()) {
                                    // 刷新失败后的「重试」和下拉刷新一样：也把空着的图（封面、头像）重新取。旧行还在，提示是低强调的一条（批 V1-b 第 9 条）
                                    io.github.deserthouse.sdgun.core.designsystem.PinnedStaleNote(
                                        staleMessage,
                                        onRetry = {
                                            io.github.deserthouse.sdgun.core.image.SdImages.resetFailures()
                                            onRefresh?.invoke()
                                        },
                                    )
                                    io.github.deserthouse.sdgun.core.designsystem.B1PullToRefresh(
                                        refreshing = state is UiState.Refreshing<*>,
                                        onRefresh = { onRefresh?.invoke() },
                                        modifier = Modifier.fillMaxWidth().weight(1f),
                                    ) {
                                        BoardRowsList(
                                            pr, onOpenThread, onLoadMore, listState, onOpenAuthor,
                                            isLoadingMore = isLoadingMore,
                                            appendError = appendError,
                                        )
                                    }
                                }
                            }
                    }
                }


                else -> {}
            }
        }
    }
}

/** 板块页「手里一行都没有」的时候屏上写哪一种：上一次刷新没取到 = 失败态（空态那张脸，上面加一条低强调的「刷新失败」带重试）；取到过空页 = 暂无帖子。
 * 纯函数，JVM 可测。[rowsEmpty]：手里还有没有行——**有行的时候照旧是列表 + 上面一条提示**，不是这张脸。
 * 2026-12-23 av19 F8 抓到：第一版只看有没有失败，手里有行时断网刷新一次，列表也被换成了「该板块暂无帖子」（2.7.0 里列表还在） */
internal enum class BoardEmptyFace { NO_POSTS, FAILED }

internal fun boardEmptyFace(staleError: String?, rowsEmpty: Boolean): BoardEmptyFace =
    if (staleError != null && rowsEmpty) BoardEmptyFace.FAILED else BoardEmptyFace.NO_POSTS

/**
 * 板块页的空态：一句话，包着下拉刷新（2026-12-12，独立复审 R8-14）。[onRefresh] 为 null 是「正在等那一页」——
 * 空态里下拉之后（BoardViewModel.refresh 从空态进来）那一句话还留在原处，下面写「正在刷新…」。
 * [onShowAll]（批 V1-b）：选了分类才是空的，给一个「查看全部分类」的主操作；null = 没有这个按钮
 *
 * 这一句话装在一个列表里，不是随手放的：下拉刷新走的是嵌套滚动，要里面会滚动的控件把拖动交上来。
 * 第一版这里是一个不滚动的 Column——屏上写着「下拉可以刷新」，拉了却没有反应（JVM 的接线锁是绿的；
 * 2026-12-12 上机检查 av25 D2 抓到：拉两下一次请求都没发，点了排序才把注入的故障用掉）。
 */
@Composable
private fun BoardEmpty(
    message: String,
    onRefresh: (() -> Unit)?,
    modifier: Modifier = Modifier,
    refreshing: Boolean = false,
    onShowAll: (() -> Unit)? = null,
) {
    io.github.deserthouse.sdgun.core.designsystem.B1PullToRefresh(
        refreshing = refreshing,
        onRefresh = { onRefresh?.invoke() },
        modifier = modifier,
    ) {
        LazyColumn(Modifier.fillMaxSize()) {
            item(key = "empty") {
                Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            message,
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        onShowAll?.let { show ->
                            Button(onClick = show, modifier = Modifier.padding(top = 12.dp)) { Text("查看全部分类") }
                        }
                        if (onRefresh != null) {
                            Text(
                                if (refreshing) "正在刷新…" else "下拉可以刷新",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** R5 筛选条：排序一个入口 + 类型一行（类型含"全部"空选）；组内单选，同值点击 no-op（VM 层拦截）。
 *  批 V1-b（审查报告 §二十八.4 第 2 条）：选中的那一个带勾（原来两排的选中态只是同一种底色，分不清选没选上）；
 *  选中的那一个不在视野里就滚过去——从帖子返回、页面重建时每一排原来都回到最左边，选中的分类留在屏幕外。
 *  排序收成一个入口 [SortEntry]（与浏览器端同一个做法）：原来是一排排序标签，和分类那一排上下两条横滑的标签，
 *  分不清哪一排说的是什么 */
@Composable
private fun BoardFilterBar(
    meta: BoardListRepository.BoardMeta,
    currentOrder: String,
    currentTypeId: String,
    enabled: Boolean,
    onFilter: (String, String) -> Unit,
) {
    if (meta.orders.isNotEmpty()) {
        // 服务端 orders 可能不含空值默认项，前置补齐
        val orders = if (meta.orders.any { it.first.isEmpty() }) meta.orders
        else listOf("" to "默认") + meta.orders
        SortEntry(orders, currentOrder, enabled) { onFilter(it, currentTypeId) }
    }
    if (meta.threadTypes.isNotEmpty()) {
        FilterChipRow(listOf("" to "全部") + meta.threadTypes, "t", currentTypeId, enabled) { onFilter(currentOrder, it) }
    }
}

/** 排序入口上那一句的前缀（「排序　」），后面跟当前顺序的名字；上机脚本按这个前缀认这个按钮 */
internal const val SORT_ENTRY_PREFIX = "排序　"

/** 排序入口上写当前顺序的名字（纯函数，JVM 可测）：当前顺序在接口给的排序项里就写它的名字；
 *  不在（恢复出来的旧值、接口换了枚举）写「默认」 */
internal fun sortEntryLabel(options: List<Pair<String, String>>, current: String): String =
    options.firstOrNull { it.first == current }?.second?.takeIf { it.isNotBlank() } ?: "默认"

/** 排序入口的菜单里带勾的那一项的值（纯函数，JVM 可测）：同 [sortEntryLabel]，认不出的当前顺序落在默认（空串）上 */
internal fun sortEntryValue(options: List<Pair<String, String>>, current: String): String =
    if (options.any { it.first == current }) current else ""

/**
 * 排序的入口（批 V1-b，审查报告 §二十八.4 第 2 条）：一个按钮「排序　<当前顺序的名字> ▾」，点开是各项的菜单，当前那一项带勾。
 * 与浏览器端同一个做法（「排序　最新回复 ▾」）。换了顺序从第 1 页重新取、顶栏摆回展开的位置（[topBarResetNeeded] 照旧）
 */
@Composable
private fun SortEntry(
    options: List<Pair<String, String>>,
    current: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val label = sortEntryLabel(options, current)
    val picked = sortEntryValue(options, current)
    Box {
        TextButton(
            onClick = { open = true },
            enabled = enabled,
            contentPadding = PaddingValues(start = 12.dp, end = 4.dp),
        ) {
            Text(
                buildAnnotatedString {
                    append(SORT_ENTRY_PREFIX)
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)) { append(label) }
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (value, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        open = false
                        onSelect(value)
                    },
                    trailingIcon = if (value == picked) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

/** 一排可横滑的分类标签。纯函数 [chipRowTarget] 决定要不要滚、滚到哪 */
@Composable
private fun FilterChipRow(
    options: List<Pair<String, String>>,
    keyPrefix: String,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // 页面重建（含从帖子返回）时会重新跑一遍：选中的那一个被屏幕边裁掉一半的不算在视野里（AGENTS §三.20）
    androidx.compose.runtime.LaunchedEffect(options, selected) {
        val target = chipRowTarget(options.map { it.first }, selected) { i ->
            val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }
            val viewport = listState.layoutInfo.viewportStartOffset..listState.layoutInfo.viewportEndOffset
            info != null && info.offset >= viewport.first && info.offset + info.size <= viewport.last
        }
        if (target >= 0) listState.animateScrollToItem(target)
    }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(options, key = { "${keyPrefix}_${it.first}" }) { (value, label) ->
            val on = selected == value
            FilterChip(
                selected = on,
                onClick = { onSelect(value) },
                enabled = enabled,
                label = { Text(label) },
                leadingIcon = if (on) {
                    {
                        Icon(
                            androidx.compose.material.icons.Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                        )
                    }
                } else {
                    null
                },
            )
        }
    }
}

/**
 * 这一排要滚到哪一项（下标；-1 = 不用滚）：选中的那一个整个在视野里就不动；不在就滚到它的前一项（选中的落在第二格，
 * 前面留一格让人看得出还能往回滑）。选中的是第一项时滚回最左边。纯函数，JVM 可测
 * [wholeInView]：第 i 项是不是整个在视野里
 */
internal fun chipRowTarget(values: List<String>, selected: String, wholeInView: (Int) -> Boolean): Int {
    val idx = values.indexOf(selected)
    if (idx < 0 || wholeInView(idx)) return -1
    return maxOf(0, idx - 1)
}

/** B1-4：板块行 LazyColumn+尾部预取（替换 Column+verticalScroll+MoreRow 手动挡） */
@Composable
private fun BoardRowsList(
    pr: BoardListRepository.PageResult,
    onOpenThread: (Long, String) -> Unit,
    onLoadMore: (() -> Unit)?,
    listState: LazyListState,
    onOpenAuthor: (Long) -> Unit = {},
    isLoadingMore: Boolean = false,
    appendError: String? = null,
) {
    val morePages = onLoadMore != null && pr.page < pr.totalPages
    io.github.deserthouse.sdgun.core.designsystem.InfiniteScrollHandler(
        listState = listState,
        isLoadingMore = isLoadingMore,
        // A-21：追加失败后自动预取停住，失败的页只由用户点「重试」再取
        hasMore = morePages && appendError == null,
        onLoadMore = { onLoadMore?.invoke() },
    )
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        // WP2-A/V02：底栏余量防 FAB 遮末行
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            top = 6.dp, bottom = 120.dp),
    ) {
        items(pr.rows, key = { it.tid }) { row ->
            ThreadRowItem(row, onOpenAuthor) { onOpenThread(row.tid, row.title) }
        }
        if (appendError != null) {
            item(key = "append_error") {
                io.github.deserthouse.sdgun.core.designsystem.RetryBanner(appendError, onRetry = { onLoadMore?.invoke() })
            }
        } else if (morePages) {
            item(key = "load_more") {
                TextButton(
                    onClick = onLoadMore,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) { Text(if (isLoadingMore) "加载中…" else "加载更多") }
            }
        }
    }
}

@Composable
private fun ThreadRowItem(
    row: BoardListRepository.ThreadRow,
    onOpenAuthor: (Long) -> Unit = {},
    onClick: () -> Unit,
) {
    val authorId = row.authorId ?: 0L
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        onClick = onClick,
    ) {
        Column(Modifier.padding(12.dp)) {
            // WP2-A：chips 独立（置顶/精华不拼标题）
            if (row.isTop || row.isDigest) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (row.isTop) RowBadge("置顶", MaterialTheme.colorScheme.error)
                    if (row.isDigest) RowBadge("精华", MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(4.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 头像 36dp：真图（A-01），没有才退回首字；点头像进作者资料页（A0-6）
                io.github.deserthouse.sdgun.core.image.UserAvatar(
                    url = row.avatarUrl, name = row.authorName ?: row.title, sizeDp = 36.dp, uid = authorId,
                    modifier = Modifier.clickable(enabled = authorId > 0) { onOpenAuthor(authorId) },
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        row.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // 摘要：仅有值才显示（0-2 行；不捏造、不 subject 回退）
                    row.summary?.let {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                // 右列封面 88×60（首图；多图角标；无图不留洞）
                row.coverUrl?.let { url ->
                    Spacer(Modifier.width(10.dp))
                    Box {
                        RowCover(url = url)
                        if (row.picCount > 1) {
                            androidx.compose.material3.Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp),
                            ) {
                                Text(
                                    "${row.picCount}图",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            // meta 独立一行（阅读语义去重：N 阅读）。批 V2（A4，审查报告 §三十四 34.3）：作者占剩余宽度、其余整段放不下才挪到下一行（ThreadMetaLine）
            ThreadMetaLine(
                authorName = row.authorName,
                authorId = authorId,
                onOpenAuthor = onOpenAuthor,
                replyCount = row.replyCount,
                viewCount = row.viewCount,
                lastReplyTime = row.lastReplyTime,
            )
        }
    }
}

/** WP2-A：行内小徽章（置顶/精华） */
@Composable
private fun RowBadge(text: String, color: androidx.compose.ui.graphics.Color) {
    androidx.compose.material3.Surface(
        shape = MaterialTheme.shapes.small,
        color = color.copy(alpha = 0.14f),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** WP2-A：有界行封面（88×60）。走统一的小图加载器（地址规范化 + 缓存，A-01）；取不到时留空框。 */
@Composable
private fun RowCover(url: String) {
    val shape = MaterialTheme.shapes.small
    io.github.deserthouse.sdgun.core.image.RemoteImage(
        url = url,
        modifier = Modifier
            .width(88.dp)
            .height(60.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, shape),
        shape = shape,
        contentDescription = "缩略图",
        maxEdge = 256,
    ) {}
}
