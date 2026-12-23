package io.github.deserthouse.sdgun.feature.thread

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ModeEdit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.model.WriteUi
import io.github.deserthouse.sdgun.core.model.WriteUiPhase
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.feature.media.GalleryScreen
import io.github.deserthouse.sdgun.web.GalleryData

/**
 * 批 A2 ⑦：底部回复入口现在能不能点。登录态要等主楼到了——对一篇自己看不见的帖子不该能回复
 * （此前没有这个条件：主楼加载中、失败的页面上「回复」照旧可点）。游客的「登录后回复」只是去登录页，与主楼到没到无关。
 */
internal fun replyEntryEnabled(isLoggedIn: Boolean, opState: UiState<*>): Boolean =
    !isLoggedIn || opState is UiState.Data<*>

/** 底栏里页码那一块的最小宽度（「12/345」这种最常见的页码放得下）；楼层没到之前先占着它 */
private val PAGE_SLOT_DP = 64.dp

/** 批 A2 A-17：底部页码的文字。只有一页就没有页码（空串）；越界的当前页收进范围里。
 *  2026-12-12（R6-AS2）：倒序时前面带「倒序」——页码是「当前排序下列表的第几页」，倒序的第 1 页就是最新的楼层，
 *  不带字样的话屏上停在最后一楼、底栏写着「1/9」，容易被读成「楼层所在的页」 */
internal fun pageLabel(page: Int, total: Int, descending: Boolean = false): String =
    if (total <= 1) "" else (if (descending) "倒序 " else "") + "${page.coerceIn(1, total)}/$total"

/**
 * 底栏的「赞」画不画（纯函数，JVM 可测；批 V1-b）：主楼到了才画。加载中、失败、要登录、没有权限时都不画。
 */
internal fun bottomBarShowsApplaud(opState: UiState<*>): Boolean = opState is UiState.Data<*>

/**
 * 「跳楼」对话框输入框下面的那一句（纯函数，JVM 可测；2026-12-12，独立复审 R6-A05）：标签里原来写死「如 3385」，
 * 帖子没有那么多楼时像是在说这个数。主楼带回复数时写「本帖约 N 楼」（回复数 + 1；站方屏蔽过楼层的会偏，所以写「约」），
 * 没有回复数、或者认不出数字时是空串（对话框里不放这一句）。
 */
internal fun jumpFloorHint(replyCount: String?): String {
    val n = replyCount?.trim()?.toIntOrNull() ?: return ""
    return if (n > 0) "本帖约 ${n + 1} 楼" else ""
}

/**
 * 批 A2 A-17：屏幕最上面可见的楼层在第几页。[floorIndex] 是它在楼层里的下标（列表开头的主楼头、主楼内容块、控制行不算）；
 * 落在它们上面（下标 ≤ 0）是第 1 页；下标超出楼层（后面的页还在路上）按最后一楼算。
 */
internal fun visibleFloorPage(floorIndex: Int, floors: List<ThreadRepository.Floor>): Int {
    if (floorIndex <= 0) return 1
    return floors.getOrNull(floorIndex)?.page ?: floors.lastOrNull()?.page ?: 1
}

/**
 * 列表里排在楼层前面的项数：主楼头一项 + 主楼内容 [contentItems] 项（连续的文字 / 表情合成一项，见 [groupInlineBlocks]）
 * + 控制行；楼层是旧数据时（[stale]）前面还多一条横幅。定位与页码都按它换算楼层在列表里的下标。
 *
 * 2026-12-08 上机抓到：此前按主楼内容的**块数**算——正文带行内表情时，文字和表情在列表里合成了一项，下标却还按几块算，
 * 比实际靠后。帖 4430255 翻到第 3 页停在了第 105 楼（那一页的第一楼是 104）；跳楼 / 深链定位用的是同一个式子，
 * 从 A0 起就偏，一直没露出来是因为样本帖的主楼里没有行内表情。
 */
internal fun headItems(contentItems: Int, stale: Boolean): Int = 1 + contentItems + 1 + if (stale) 1 else 0

/**
 * 帖子页（G2-A05 / A70-04 重排）：单 LazyColumn——主楼头+主楼内容块+楼层控制+楼层块+分页。
 * G0-C01a 契约：主楼不在 commentList；title 唯一源=threadView。
 * 图片块点击开原生查看器（复用 GalleryScreen，页内自持状态）；
 * 分页入口不随只看楼主隐藏（服务端按 authorid 过滤后 total_page 仍权威）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadPage(
    onOpenUrl: (String) -> Unit = {},
    /** A1-3：附件块下载（DownloadManager+WebView Cookie） */
    onDownloadAttachment: (String, String) -> Unit = { _, _ -> },
    onLocateQuote: (Long) -> Unit = {},
    onReplyToQuote: (Long) -> Unit = {},
    /** WP5/S06：尾行状态机（FooterTailRow 唯一渲染） */
    footer: ThreadViewModel.Footer = ThreadViewModel.Footer.Loading,
    /** A3-3/X3-2：底部赞钮参数 */
    opPid: Long = 0L,
    opApplauded: Boolean = false,
    opApplaudState: WriteUi = WriteUi(),
    onShare: (String) -> Unit = {},
    /** R2/F17：举报（jadx ReportComp 同构 H5 通道：userReportView?type=14&type_value=base64(contentId)） */
    onReport: (contentId: String) -> Unit = {},
    opState: UiState<ThreadRepository.ThreadOP>,
    floorsState: UiState<ThreadRepository.FloorsPage>,
    descending: Boolean,
    posterOnly: Boolean,
    onToggleOrder: () -> Unit,
    onTogglePoster: () -> Unit,
    onLoadMore: () -> Unit,
    onRetryFloors: () -> Unit,
    /**
     * 尾行「第 N 页加载失败」的重试：只重取失败的那一页，已加载的楼层和滚动位置都留着
     * （ThreadViewModel.retryFooter）。不给就退回 [onRetryFloors]（全量重拉）。
     * 2026-12-10（独立复审 R2-03）：原来尾行的重试钮接的就是 [onRetryFloors]——点一下几十页全没了，列表回到顶上。
     */
    onRetryFooter: () -> Unit = onRetryFloors,
    /** 主楼取不到时的「重试」（A-21 同类，2026-12-03 一键套件里碰到：原来只有「返回」，得退出去重新进） */
    onRetryOp: () -> Unit = {},
    /** Q1 跳楼：输入楼层号直达（VM 统一裁决：已加载即时定位/未加载跨页扫描） */
    jumpState: ThreadViewModel.JumpState = ThreadViewModel.JumpState.Idle,
    onJumpToFloor: (Int) -> Unit = {},
    /** A-17：总页数（底部页码「n/N」的 N；只有一页时不显示页码） */
    totalPages: Int = 1,
    /** A-17：点页码 → 翻到第 n 页（VM 按当前的排序 / 只看楼主逐页加载到那一页，停到那一页的第一楼） */
    onJumpToPage: (Int) -> Unit = {},
    /** Q1：VM 已命中待滚动的 pid（引用点击/深链 pid/跳楼命中共用一条通路） */
    locateRequest: Long? = null,
    onLocateHandled: () -> Unit = {},
    onBack: () -> Unit,
    // G4 写操作（路由层持有状态与提交；本页只渲染+回调）
    isLoggedIn: Boolean,
    applaudStates: Map<Long, WriteUi>,
    applaudedIds: Set<Long>,
    onApplaud: (Long) -> Unit,
    verifyDialogFor: Long?,
    onVerifyAck: (Long) -> Unit,
    onVerifyDismiss: () -> Unit,
    isCollected: Boolean,
    collectState: WriteUi,
    onCollect: () -> Unit,
    onReply: () -> Unit,
    /** A-2（AD02）：点楼主或楼层作者的头像、名字，进这位作者的资料页 */
    onOpenUser: (Long) -> Unit = {},
    /** A-07：点主楼头的板块名，进这个帖子所在的板块 */
    onOpenBoard: (fid: Long, name: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    // 图片查看器自持（A70-04）：任何内容图点击即开，关闭/Back 都回原位。
    // A-4（AD05）：查看器看的是原图——去掉地址里的压缩参数；正文里的小图照旧用压缩版（省流量）
    var viewer by remember { mutableStateOf<GalleryData?>(null) }
    val openViewer: (List<String>, Int) -> Unit = { urls, i ->
        viewer = GalleryData(urls.map(::originalImageUrl), i)
    }
    viewer?.let { g ->
        GalleryScreen(data = g, onClose = { viewer = null })
    }
    // 楼层列表的滚动状态提到页面顶层：顶栏要看「主楼卡滚出去了没有」（A-8），和内容共用同一个状态。
    // A-2（AD02）：从作者资料页返回时帖子页会被重新组合——滚动状态随返回栈保存（Navigation 的 SavedState），
    // 回来还在离开时那几楼（此前回到顶部；2026-11-30 装机实测）
    val floorsListState = androidx.compose.runtime.saveable.rememberSaveable(
        saver = androidx.compose.foundation.lazy.LazyListState.Saver,
    ) { androidx.compose.foundation.lazy.LazyListState() }
    // A-2（AD02）续：带恢复位置的那次首布局，要等楼层也到了再摆列表。
    // 页面是分两步到的（主楼先到、楼层后到）：主楼到了那一帧列表里只有主楼和一行「楼层加载中」，恢复出来的位置下面
    // 内容不够填满屏幕，列表会自动往回退到顶上；等楼层到了，位置已经被冲掉了（2026-11-30 装机跟踪：
    // 恢复 (2, 536) → 首布局后 (0, 134)）。全新打开（位置在顶上）时照旧先出主楼，不受影响
    var waitForFloors by remember { mutableStateOf(floorsListState.firstVisibleItemIndex > 0) }
    androidx.compose.runtime.LaunchedEffect(floorsState) {
        if (floorsState !is UiState.InitialLoading) waitForFloors = false
    }

    // 主楼内容块只解析一次（页面主体的 Data 分支和底部页码都要用它：列表开头是 主楼头 + 主楼内容块 + 控制行）
    val opData = (opState as? UiState.Data<ThreadRepository.ThreadOP>)?.value
    val opBlocks = remember(opData?.pid, opData?.contentHtml) {
        opData?.let { parseContentBlocks(it.pid, it.contentHtml) } ?: emptyList()
    }
    // 主楼内容在列表里的项（连续的文字 / 表情合成一项）。定位与页码按项数换算楼层下标，不按块数（见 [headItems]）
    val opGroups = remember(opBlocks) { groupInlineBlocks(opBlocks) }
    val head = headItems(opGroups.size, floorsState is UiState.Stale<*>)
    // A-17：页码「n/N」——n 是屏幕最上面可见楼层所在的页（主楼可见时是 1）
    val loadedFloors = (floorsState as? UiState.Data<ThreadRepository.FloorsPage>)?.value?.floors ?: emptyList()
    val visiblePage = visibleFloorPage(floorsListState.firstVisibleItemIndex - head, loadedFloors)
    var showPageDialog by remember { mutableStateOf(false) }
    if (showPageDialog) {
        var pageInput by remember { mutableStateOf("") }
        val n = pageInput.toIntOrNull()
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showPageDialog = false },
            title = { Text("翻到第几页") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = pageInput,
                    onValueChange = { v -> pageInput = v.filter { it.isDigit() }.take(4) },
                    label = { Text("页码（1 ~ $totalPages）") },
                    // 倒序时页码是从最新一页数起的（2026-12-12，R6-AS2），对话框里说明一句
                    supportingText = if (descending) ({
                        Text("倒序：第 1 页是最新楼层")
                    }) else null,
                    singleLine = true,
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        showPageDialog = false
                        if (n != null) onJumpToPage(n)
                    },
                    enabled = n != null && n in 1..totalPages,
                ) { Text("前往") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showPageDialog = false }) { Text("取消") }
            },
        )
    }

    // A24-02：结果未知核对对话框——显式确认后才允许重发
    verifyDialogFor?.let { pid ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = onVerifyDismiss,
            confirmButton = {
                TextButton(onClick = { onVerifyAck(pid) }) { Text("仍要重发") }
            },
            dismissButton = {
                TextButton(onClick = onVerifyDismiss) { Text("取消") }
            },
            title = { Text("点赞结果待确认") },
            text = {
                Text("此前一次点赞未收到服务端确认（超时或断网）。请回到列表核对该楼层是否已显示点赞，再决定是否重发。")
            },
        )
    }

    Scaffold(
        modifier = modifier,
        bottomBar = {
            // A-17：三段——「写评论…」条 + 页码「n/N」+ 赞。G4 回复入口：登录态点开编辑器，游客引导登录（路由层跳转）；
            // ⑦：主楼没到（加载中、失败）时登录态不可点
            // 宽屏上这一条的内容与正文同宽（720，居中），底色照旧通栏（批 V1-b 上机看页面：正文限宽之后底栏还通栏，
            // 「登录后回复」比正文长出一大截）。先 widthIn 再 fillMaxWidth，与正文那一列同一个次序
            Box(
                Modifier.fillMaxWidth()
                    .navigationBarsPadding()
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.widthIn(max = 720.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CommentEntry(
                        label = if (isLoggedIn) "写评论…" else "登录后回复",
                        enabled = replyEntryEnabled(isLoggedIn, opState),
                        onClick = onReply,
                        modifier = Modifier.weight(1f),
                    )
                    when {
                        totalPages > 1 -> {
                            val label = pageLabel(visiblePage, totalPages, descending)
                            TextButton(
                                onClick = { showPageDialog = true },
                                modifier = Modifier
                                    .widthIn(min = PAGE_SLOT_DP)
                                    .semantics {
                                        contentDescription = if (descending) {
                                            "翻页（倒序），当前第 $visiblePage 页，共 $totalPages 页"
                                        } else {
                                            "翻页，当前第 $visiblePage 页，共 $totalPages 页"
                                        }
                                    },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                            ) {
                                Text(label, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        // 页码的位置先留出来（2026-12-10，已知第 6 项）：页码要等楼层的第 1 页到了才知道。原来在楼层的第 1 页
                        // 到之前底栏是「写评论 + 赞」，多页的帖子一有页码，写评论那一条就窄一截、跳一下。
                        // 楼层还没到之前先占着同样宽的一块；只有一页的帖子这块在列表出现的同时收掉，看不出跳
                        floorsState is UiState.InitialLoading || floorsState is UiState.Refreshing<*> ->
                            Spacer(Modifier.width(PAGE_SLOT_DP))
                    }
                    // A3-3/X3-2：底部赞钮（高频拇指区；Pending 禁点）。
                    // 批 V1-b（审查报告 §二十八.4 第 3 条）：主楼没到（加载中、失败）时收起——灰着的「赞」什么也赞不了，失败页上只该有重试
                    if (bottomBarShowsApplaud(opState)) {
                        OutlinedButton(
                            onClick = { onApplaud(opPid) },
                            enabled = opPid > 0 && opApplaudState.phase != WriteUiPhase.Pending,
                        ) {
                            Text(if (opApplauded) "已赞" else "赞")
                        }
                    }
                }
            }
        },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    val t = (opState as? UiState.Data<ThreadRepository.ThreadOP>)?.value?.title
                    // A-8（AD09）：主楼卡上已经有标题；它滚出屏幕之后顶栏才接手显示，同一个标题不会同时出现两次
                    val opHeaderGone = floorsListState.firstVisibleItemIndex > 0
                    Text(
                        if (opHeaderGone && !t.isNullOrBlank()) t else "帖子",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        when (opState) {
            is UiState.InitialLoading, is UiState.Refreshing<*> -> Column(
                Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) { CircularProgressIndicator() }

            is UiState.RetryableError -> Column(
                Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(opState.error, style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = onRetryOp) { Text("重试") }
                TextButton(onClick = onBack) { Text("返回") }
            }

            is UiState.Data<*> -> {
                val op = (opState as UiState.Data<ThreadRepository.ThreadOP>).value
                // 块解析在组合上下文完成（LazyListScope 内不能调 remember）；opGroups / head 在页面顶层算好，底部页码用同一个项数
                val opGroup = remember(opBlocks) { imageUrls(opBlocks) }
                if (waitForFloors) {
                    // 带恢复位置的首布局：等楼层到了再摆列表（原因见上）
                    Column(
                        Modifier.fillMaxSize().padding(padding),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) { CircularProgressIndicator() }
                } else {
                // U4 补真实现（A-R3）：宽屏内容宽度约束（U2 声明兑现）——720dp 居中防单列拉伸
                Row(
                    Modifier.fillMaxSize().padding(padding),
                    horizontalArrangement = Arrangement.Center,
                ) {
                // Q1 跳楼对话框 + 定位命中滚动（引用点击/深链 pid/楼层号输入共用一条通路；滚动状态在页面顶层）
                var showJumpDialog by androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(false)
                }
                var jumpInput by androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf("")
                }
                androidx.compose.runtime.LaunchedEffect(locateRequest, floorsState, jumpState) {
                    val target = locateRequest ?: return@LaunchedEffect
                    val fs = floorsState
                    val list = when (fs) {
                        is UiState.Data<*> -> (fs.value as? ThreadRepository.FloorsPage)?.floors
                        else -> null
                    } ?: return@LaunchedEffect
                    val idx = list.indexOfFirst { it.pid == target }
                    if (idx >= 0) {
                        // 项序：op_head(1) + 主楼内容项 + controls(1) + 楼层（主楼内容几项见 [headItems]）
                        floorsListState.animateScrollToItem(head + idx)
                        onLocateHandled()
                    }
                }
                if (showJumpDialog) {
                    val jumpHint = jumpFloorHint(opData?.replyCount)
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { showJumpDialog = false; jumpInput = "" },
                        title = { Text("跳转到楼层") },
                        text = {
                            androidx.compose.material3.OutlinedTextField(
                                value = jumpInput,
                                onValueChange = { v -> jumpInput = v.filter { it.isDigit() }.take(6) },
                                // 标签里不写示例数字（2026-12-12，R6-A05）：主楼带回复数时在下面写本帖大约有多少楼
                                label = { Text("楼层号") },
                                supportingText = if (jumpHint.isEmpty()) null else ({
                                    Text(jumpHint)
                                }),
                                singleLine = true,
                            )
                        },
                        confirmButton = {
                            val n = jumpInput.toIntOrNull()
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    showJumpDialog = false
                                    if (n != null && n > 0) onJumpToFloor(n)
                                    jumpInput = ""
                                },
                                enabled = n != null && n > 0,
                            ) { Text("跳转") }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(
                                onClick = { showJumpDialog = false; jumpInput = "" },
                            ) { Text("取消") }
                        },
                    )
                }
    LazyColumn(
        state = floorsListState,
        modifier = Modifier
            // 先限宽再撑满（批 V1-b，审查报告 §二十八.4 第 3 条）：原来的次序是先 fillMaxSize 再 widthIn(max = 720)——
            // 撑满先把最小宽度定成了父布局的宽度，限宽落在它后面，宽屏（840 dp 以上）上正文照样拉满。
            // 居中的父布局给这一列的约束是松的，先 widthIn 把上限收到 720，再 fillMaxSize 在这个上限里撑满
            .widthIn(max = 720.dp)
            .fillMaxSize(),
    ) {
                    item(key = "op_head") {
                        // WP9/V03（A1104-V03）：独占分享/举报行删除——动作已并入 OpHeader
                        // 作者行图标组（分享/举报各一份），标题层级单一化
                        OpHeader(
                            op,
                            applauded = op.pid in applaudedIds,
                            applaudState = applaudStates[op.pid] ?: WriteUi(),
                            isCollected = isCollected,
                            collectState = collectState,
                            onApplaud = { onApplaud(op.pid) },
                            onCollect = onCollect,
                            onShare = {
                                val link = " https://bbs.sdgun.com.cn/forum.php?mod=viewthread&tid=${op.tid}&mobile=2"
                                onShare(op.title + link)
                            },
                            onReport = { onReport(op.pid.toString()) },
                            onOpenUser = onOpenUser,
                            onOpenBoard = onOpenBoard,
                        )
                    }
                    // A0-5：文字与表情合成段落行内排，其余块各自渲染
                    items(opGroups, key = { it.first().key }) { part ->
                        if (part[0] is ContentBlock.Text || part[0] is ContentBlock.Emotion) {
                            RichParagraph(part)
                        } else {
                            BlockView(part[0], opGroup, openViewer, onOpenUrl, onDownloadAttachment)
                        }
                    }
                    item(key = "controls") {
                        FloorControls(
                            descending = descending, posterOnly = posterOnly,
                            onToggleOrder = onToggleOrder, onTogglePoster = onTogglePoster,
                            onJump = { showJumpDialog = true },
                            jumpStatus = jumpState,
                        )
                    }
                    floorsItems(floorsState, applaudStates, applaudedIds, onApplaud, onRetryFloors, onRetryFooter, onLoadMore, openViewer, onOpenUrl, onDownloadAttachment, onLocateQuote, onReplyToQuote, footer, onOpenUser)
                }
                }
                }

            }

            else -> {}
        }
    }
}

/** WP5/S06：唯一分页尾行（More/Loading/Failed 重试/End 四态；取代旧双注册 key="more"） */
@Composable
private fun FooterTailRow(
    footer: ThreadViewModel.Footer,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
) {
    when (val f = footer) {
        ThreadViewModel.Footer.More -> TextButton(
            onClick = onLoadMore,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("加载更多楼层") }

        ThreadViewModel.Footer.Loading -> Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.Center,
        ) { CircularProgressIndicator(Modifier.height(22.dp), strokeWidth = 2.dp) }

        is ThreadViewModel.Footer.Failed -> Column(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("第 ${f.page} 页加载失败", style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) {
                Text("重试")
            }
        }

        ThreadViewModel.Footer.End -> {}

        else -> {}
    }
}

/** 排序/只看楼主控制行（A70-04：常驻，不随筛选消失）；Q1：跳楼入口+扫描/未找到状态行。 */
@Composable
private fun FloorControls(
    descending: Boolean,
    posterOnly: Boolean,
    onToggleOrder: () -> Unit,
    onTogglePoster: () -> Unit,
    onJump: () -> Unit = {},
    jumpStatus: ThreadViewModel.JumpState = ThreadViewModel.JumpState.Idle,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onToggleOrder) {
                Text(if (descending) "正序" else "倒序")
            }
            TextButton(onClick = onTogglePoster) {
                Text(if (posterOnly) "全部楼层" else "只看楼主")
            }
            TextButton(onClick = onJump) {
                Text("跳楼")
            }
        }
        when (val js = jumpStatus) {
            is ThreadViewModel.JumpState.Searching -> Text(
                "正在定位… 第 ${js.page}/${js.total} 页",
                Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            is ThreadViewModel.JumpState.NotFound -> Text(
                "未找到目标楼层（可能已删除或超出扫描范围）",
                Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
            is ThreadViewModel.JumpState.PageFailed -> Text(
                "第 ${js.page} 页没加载出来（同页已试过 3 次）",
                Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
            ThreadViewModel.JumpState.Idle -> {}
        }
    }
}

/** A-17：底部「写评论…」——看着像输入框的按钮（官方的形态）。不可点时整体变淡 */
@Composable
private fun CommentEntry(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(22.dp)
    val faded = if (enabled) 1f else 0.45f
    Row(
        modifier
            .height(44.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = faded), shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp)
            .semantics { role = Role.Button },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.ModeEdit,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = faded),
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = faded),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 楼层流（LazyListScope 扩展）：Data/Stale 两态都产出独立楼层项；Stale 先给横幅。 */
private fun LazyListScope.floorsItems(
    floorsState: UiState<ThreadRepository.FloorsPage>,
    applaudStates: Map<Long, WriteUi>,
    applaudedIds: Set<Long>,
    onApplaud: (Long) -> Unit,
    onRetryFloors: () -> Unit,
    onRetryFooter: () -> Unit = onRetryFloors,
    onLoadMore: () -> Unit,
    onOpenImage: (List<String>, Int) -> Unit,
    onOpenUrl: (String) -> Unit = {},
    onDownloadAttachment: (String, String) -> Unit = { _, _ -> },
    onLocateQuote: (Long) -> Unit = {},
    onReplyToQuote: (Long) -> Unit = {},
    footer: ThreadViewModel.Footer = ThreadViewModel.Footer.Loading,
    onOpenUser: (Long) -> Unit = {},
) {
    when (val fs = floorsState) {
        is UiState.InitialLoading -> item(key = "floors_loading") {
            Row(Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() }
        }

        is UiState.Empty -> item(key = "floors_empty") {
            Text("暂无楼层", Modifier.fillMaxWidth().padding(16.dp),
                style = MaterialTheme.typography.bodyMedium)
        }

        is UiState.RetryableError -> item(key = "floors_retry") {
            // R1 主修：失败不再静默空白——文案+重试钮（审计 R1）
            Column(Modifier.fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("楼层加载失败", style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = onRetryFloors) { Text("重试") }
            }
        }

        is UiState.Stale<ThreadRepository.FloorsPage> -> {
            item(key = "floors_stale") {
                // 旧楼层还在、只是刷新没成功：低强调的一条（批 V1-b 第 9 条），不占红底
                io.github.deserthouse.sdgun.core.designsystem.StaleNote(
                    fs.error,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            floorEntries(fs.stale, applaudStates, applaudedIds, onApplaud, onOpenImage, onOpenUrl, onDownloadAttachment, onLocateQuote, onReplyToQuote, onOpenUser)
        }

        is UiState.Data<ThreadRepository.FloorsPage> -> {
            floorEntries(fs.value, applaudStates, applaudedIds, onApplaud, onOpenImage, onOpenUrl, onDownloadAttachment, onLocateQuote, onReplyToQuote, onOpenUser)
            // WP5/S06：单一尾行（Footer 状态机唯一消费点——旧双注册 key="more" 崩溃路径根除）
            item(key = "more") {
                FooterTailRow(footer = footer, onRetry = onRetryFooter, onLoadMore = onLoadMore)
            }
        }

        else -> {}
    }
}

private fun LazyListScope.floorEntries(
    fp: ThreadRepository.FloorsPage,
    applaudStates: Map<Long, WriteUi>,
    applaudedIds: Set<Long>,
    onApplaud: (Long) -> Unit,
    onOpenImage: (List<String>, Int) -> Unit,
    onOpenUrl: (String) -> Unit = {},
    onDownloadAttachment: (String, String) -> Unit = { _, _ -> },
    onLocateQuote: (Long) -> Unit = {},
    onReplyToQuote: (Long) -> Unit = {},
    onOpenUser: (Long) -> Unit = {},
) {
    items(fp.floors, key = { "f_${it.pid}" }) { floor ->
        FloorCard(floor, applaudStates[floor.pid] ?: WriteUi(), floor.pid in applaudedIds, onApplaud, onOpenImage, onOpenUrl, onDownloadAttachment, onLocateQuote, onReplyToQuote, onOpenUser)
    }
}


@Composable
private fun OpHeader(
    op: ThreadRepository.ThreadOP,
    applauded: Boolean,
    applaudState: WriteUi,
    isCollected: Boolean,
    collectState: WriteUi,
    onApplaud: () -> Unit,
    onCollect: () -> Unit,
    onShare: () -> Unit = {},
    onReport: () -> Unit = {},
    onOpenUser: (Long) -> Unit = {},
    onOpenBoard: (fid: Long, name: String) -> Unit = { _, _ -> },
) {
    Column(Modifier.padding(16.dp)) {
        Text(op.title, style = MaterialTheme.typography.titleLarge)
        // A-07：标题下面是所在板块的名字，点一下进板块（官方在这一行放「板块名 + 阅读数」）；
        // 没有板块名的帖子（被删 / 数据不全）不留空行
        op.forumName?.takeIf { it.isNotBlank() && op.fid > 0 }?.let { name ->
            Text(
                name,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clickable { onOpenBoard(op.fid, name) },
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            // A-2（AD02）：楼主的头像和名字都能点，进资料页；没有作者编号的（匿名）不可点
            val uid = op.authorId ?: 0L
            AvatarPlaceholder(
                op.avatarUrl, op.authorName, 36.dp, uid,
                modifier = Modifier.clickable(enabled = uid > 0) { onOpenUser(uid) },
            )
            Spacer(Modifier.width(8.dp))
            // A-8（AD09）：文字列占满图标以外的全部宽度（此前右半边留给了一个空的占位，大字号下元数据被挤成好几行）
            Column(Modifier.weight(1f)) {
                Text(
                    op.authorName ?: "匿名",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(enabled = uid > 0) { onOpenUser(uid) },
                )
                Text(
                    listOfNotNull(
                        // B0-4（V4 根因更正）：createTime 为裸 unix 秒（截图 1793284436 实证），
                        // 格式化后上屏——非 uid 泄漏
                        op.createTime?.let {
                            io.github.deserthouse.sdgun.data.repository.BoardListRepository
                                .relativeTime(it)
                        },
                        op.viewCount?.let { "查看 $it" },
                        op.replyCount?.let { "回复 $it" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // N5/V02：分享/举报小图标钮并入作者行（不再独占一行）
            IconButton(onClick = onShare, modifier = Modifier.size(32.dp)) {
                Icon(
                    androidx.compose.material.icons.Icons.Filled.Share,
                    contentDescription = "分享",
                    modifier = Modifier.size(16.dp),
                )
            }
            IconButton(onClick = onReport, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Outlined.Flag,  // V02/Q2 修正：Flag 是扩展属性，全限定名不可解析（该行 V02 引入后从未真正编译——幻绿窗口实证）
                    contentDescription = "举报",
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // S03 禁重复 + Q2 toggle：Done 不再是终态（已赞再点=取消，路由层
            // WriteOps.decideApplaud 分流）——仅 Pending 在途禁点
            TextButton(
                onClick = onApplaud,
                enabled = applaudState.phase != WriteUiPhase.Pending,
            ) {
                Text(
                    when (applaudState.phase) {
                        WriteUiPhase.Pending -> "点赞中…"
                        WriteUiPhase.Done -> if (applauded) "已点赞 · 取消" else "点赞"
                        WriteUiPhase.Failed -> "点赞失败"
                        WriteUiPhase.Verify -> "点赞待核对"
                        WriteUiPhase.Idle -> if (applauded) "已点赞" else "点赞"
                    }
                )
            }
            TextButton(
                onClick = onCollect,
                enabled = collectState.phase !in setOf(WriteUiPhase.Pending, WriteUiPhase.Done) &&
                    !(collectState.phase == WriteUiPhase.Idle && isCollected),
            ) {
                Text(
                    when (collectState.phase) {
                        WriteUiPhase.Pending -> "收藏中…"
                        WriteUiPhase.Done -> "已收藏"
                        WriteUiPhase.Failed -> "收藏失败"
                        WriteUiPhase.Verify -> "收藏待核对"
                        WriteUiPhase.Idle -> if (isCollected) "已收藏" else "收藏"
                    }
                )
            }
        }
        HorizontalDivider(Modifier.padding(top = 12.dp),
            color = MaterialTheme.colorScheme.outlineVariant)
    }
}
