package io.github.deserthouse.sdgun.feature.feed

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.deserthouse.sdgun.core.designsystem.SdShapes
import io.github.deserthouse.sdgun.core.image.RemoteImage
import kotlinx.coroutines.delay

/**
 * 聚焦页官方模块的那几句字与两个节拍（批 5，审查报告 §三十八 38.2）。只写在这一处：界面、JVM 锁、上机检查（av29）共用。
 * 「常用工具」是给人看的名字——配置里那一项的 name 是「常用工具（右方+号扩展）」，那是后台的说明（38.4 第 4 条）。
 */
internal object FocusModuleText {
    const val TOOLS_TITLE = "常用工具"
    const val TOOLS_ALL = "全部"
    const val TOOLS_SHEET_TITLE = "全部工具"
    const val TOOLS_LOADING = "加载中…"
    const val TOOLS_FAILED = "工具列表加载失败"
    const val RETRY = "重试"
    const val AD_TAG = "广告"
    const val NOTICE_LABEL = "公告"
    /** 官方客户端独有的功能在格里写的一句（读屏读出来；格是灰的） */
    const val APP_ONLY_HINT = "仅官方 App"
    const val APP_ONLY_NOTE_TITLE = "这里打不开"
    const val NOTE_OK = "知道了"
    const val CAROUSEL_PERIOD_MS = 3_000L
    const val NOTICE_PERIOD_MS = 3_000L

    /** 点了官方客户端独有的功能：说明一句（[name] 是那一项的名字） */
    fun appOnlyNote(name: String): String {
        val who = name.trim()
        return (if (who.isEmpty()) "这一项" else "「$who」") + "是官方客户端里的功能，这个客户端里做不了。"
    }
}

/** 官方客户端独有的功能那一格格子淡到多少 */
private const val APP_ONLY_ALPHA = 0.45f

/** 轮播槽位、横幅的宽度是整行（屏宽减 24 dp），取图按它要 */
private const val FULL_WIDTH_EDGE = 520

/** 轮播图上写不写「广告」（纯函数，JVM 可测）：链接不在站方的主机上就写。看的是登录之后它会去哪——needlogin 不改变「是不是站外」 */
internal fun carouselIsAd(link: String): Boolean = ModuleLinks.classify(link, loggedIn = true) is ModuleLink.External

/** 下一页是哪一页（纯函数，JVM 可测）：到末页回第一页 */
internal fun nextCarouselPage(current: Int, count: Int): Int = if (count <= 1) 0 else (current + 1) % count

/** 一个模块画成列表里的一项（次序、留白由列表给） */
@Composable
internal fun FocusModuleItem(
    module: FocusModule,
    loggedIn: Boolean,
    onOpenLink: (name: String, link: String) -> Unit,
    onOpenAllTools: () -> Unit,
) {
    when (module) {
        is FocusModule.Carousel -> FocusCarousel(module, onOpenLink)
        is FocusModule.Tools -> FocusTools(module, loggedIn, onOpenLink, onOpenAllTools)
        is FocusModule.Banner -> FocusBanner(module) { onOpenLink("", module.link) }
        is FocusModule.Notice -> FocusNotice(module) { item -> onOpenLink("", item.link) }
    }
}

/**
 * 图片轮播：横向翻页，高宽比是槽位的（[FocusModule.Carousel.ratio]），图在槽位里等比放下、不裁。
 * 多于一张每 3 秒翻一页（官方的节奏）；手指按着不翻，页面不在前台不翻（回来重新计时）。
 * 右下角小圆点；链接不在站内的那张右上角写「广告」——站方自营的推广也标出来，不拦、不过滤（38.4 第 3 条）。
 */
@Composable
internal fun FocusCarousel(module: FocusModule.Carousel, onOpenLink: (name: String, link: String) -> Unit, modifier: Modifier = Modifier) {
    val pages = module.items
    val pager = rememberPagerState(pageCount = { pages.size })
    var pressed by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(pages.size, pressed, lifecycleOwner) {
        if (pages.size <= 1 || pressed) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(FocusModuleText.CAROUSEL_PERIOD_MS)
                pager.animateScrollToPage(nextCarouselPage(pager.currentPage, pages.size))
            }
        }
    }
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            // 手指按着的时候不翻页：在轮播的外框上盯指针——翻页的手势被里面的 Pager 消费了，外框在主通道里照样收得到事件
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    while (awaitPointerEvent().changes.any { it.pressed }) {
                        // 等所有手指都抬起来
                    }
                    pressed = false
                }
            },
    ) {
        HorizontalPager(
            state = pager,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(module.ratio)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .testTag("focus_carousel"),
            // 相邻的一页先组合出来，图才来得及先取
            beyondViewportPageCount = 1,
        ) { page ->
            val item = pages[page]
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag("focus_carousel_page_$page")
                    .clickable { onOpenLink(item.title, item.link) },
            ) {
                RemoteImage(
                    url = item.pic,
                    modifier = Modifier.fillMaxSize(),
                    shape = RectangleShape,
                    contentDescription = item.title.ifBlank { null },
                    maxEdge = FULL_WIDTH_EDGE,
                    contentScale = ContentScale.Fit,
                ) {}
                if (carouselIsAd(item.link)) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                            .testTag("focus_carousel_ad"),
                    ) {
                        Text(FocusModuleText.AD_TAG, style = MaterialTheme.typography.labelSmall, color = Color.White)
                    }
                }
            }
        }
        if (pages.size > 1) {
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 6.dp)
                    .testTag("focus_carousel_dots"),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                repeat(pages.size) { i ->
                    val on = pager.currentPage == i
                    Box(
                        Modifier
                            .size(if (on) 6.dp else 5.dp)
                            .clip(CircleShape)
                            .background(if (on) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.7f))
                            .testTag("focus_carousel_dot_$i"),
                    )
                }
            }
        }
    }
}

/**
 * 常用工具：标题「常用工具」+ 一排五个格（站点的四个 +「全部」），一圈 1 dp 的细边、不另起容器色（批 V2 的令牌）。
 * 官方客户端独有的功能那一格格子是灰的、照样能点（点了给一句说明——38.4 第 5 条：不列的话用户不知道有这项）。
 */
@Composable
internal fun FocusTools(
    module: FocusModule.Tools,
    loggedIn: Boolean,
    onOpenLink: (name: String, link: String) -> Unit,
    onOpenAllTools: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.shapes.small
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .testTag("focus_tools"),
    ) {
        Text(
            FocusModuleText.TOOLS_TITLE,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 12.dp, top = 10.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) {
            module.tools.take(TOOLS_IN_ROW).forEachIndexed { i, tool ->
                ToolCell(
                    title = tool.title, pic = tool.pic,
                    appOnly = ModuleLinks.classify(tool.link, loggedIn, tool.title) is ModuleLink.AppOnly,
                    tag = "focus_tool_$i", modifier = Modifier.weight(1f),
                ) { onOpenLink(tool.title, tool.link) }
            }
            ToolCell(
                title = FocusModuleText.TOOLS_ALL, pic = null, appOnly = false,
                tag = "focus_tool_all", modifier = Modifier.weight(1f), onClick = onOpenAllTools,
            )
        }
    }
}

/** 常用工具一排列几个（接口名就是「取四个」）；多出来的不列，面板里都有 */
private const val TOOLS_IN_ROW = 4

/** 一个工具格：40 dp 的图 + 名字一行。官方客户端独有的功能淡着画，读屏多读一句 */
@Composable
private fun ToolCell(title: String, pic: String?, appOnly: Boolean, tag: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .heightIn(min = 84.dp)
            .alpha(if (appOnly) APP_ONLY_ALPHA else 1f)
            .clip(MaterialTheme.shapes.small)
            .clickable { onClick() }
            .testTag(tag)
            .let { m -> if (appOnly) m.semantics { contentDescription = "$title，${FocusModuleText.APP_ONLY_HINT}" } else m }
            .padding(horizontal = 2.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(SdShapes.extraSmall)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (pic != null) {
                RemoteImage(pic, Modifier.fillMaxSize(), RectangleShape, contentDescription = null, maxEdge = 128) {}
            } else {
                Text("+", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 「全部工具」面板的清单：在取 / 取不到 / 取到了 */
internal sealed interface ToolsSheetState {
    data object Loading : ToolsSheetState
    data object Failed : ToolsSheetState
    data class Ready(val tools: List<ModuleTool>) : ToolsSheetState
}

/**
 * 「全部工具」底部面板：四列列出站点的全部工具（「全部工具」自己那一项不列，解析时就摘掉了）。
 * 清单在开面板时才取（[load] 回 null = 取不到，面板里写一句、可重试），由调用方缓存。
 * 点一格先收面板再走链接：接着要弹的对话框、要进的页面都排在面板后面。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FocusToolsSheet(
    load: suspend () -> List<ModuleTool>?,
    loggedIn: Boolean,
    onOpenLink: (name: String, link: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    val state by produceState<ToolsSheetState>(ToolsSheetState.Loading, attempt) {
        value = runCatching { load() }.getOrNull()?.let { ToolsSheetState.Ready(it) } ?: ToolsSheetState.Failed
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("focus_tools_sheet")) {
            Text(
                FocusModuleText.TOOLS_SHEET_TITLE,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            when (val s = state) {
                ToolsSheetState.Loading -> Text(
                    FocusModuleText.TOOLS_LOADING,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("focus_tools_loading"),
                )

                ToolsSheetState.Failed -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        FocusModuleText.TOOLS_FAILED,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f).testTag("focus_tools_failed"),
                    )
                    TextButton(onClick = { attempt++ }, modifier = Modifier.testTag("focus_tools_retry")) {
                        Text(FocusModuleText.RETRY)
                    }
                }

                is ToolsSheetState.Ready -> LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).testTag("focus_tools_grid"),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    itemsIndexed(s.tools, key = { i, t -> "${t.title}:$i" }) { i, tool ->
                        ToolCell(
                            title = tool.title, pic = tool.pic,
                            appOnly = ModuleLinks.classify(tool.link, loggedIn, tool.title) is ModuleLink.AppOnly,
                            tag = "focus_tools_all_$i",
                        ) {
                            onDismiss()
                            onOpenLink(tool.title, tool.link)
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 横幅：一条图，高按 style（眼下 "5" → 5:1），不写后台的名字；点图走它的 link */
@Composable
internal fun FocusBanner(module: FocusModule.Banner, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    RemoteImage(
        url = module.pic,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .aspectRatio(module.ratio)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onOpen() }
            .testTag("focus_banner"),
        shape = RectangleShape,
        contentDescription = "横幅",
        maxEdge = FULL_WIDTH_EDGE,
        contentScale = ContentScale.Fit,
    ) {}
}

/**
 * 公告：一行——左边站方的小图 +「公告」+ 标题，点了进那条公告的帖子；几条轮着每 3 秒上滚一次（页面不在前台不滚）。
 * 小图取不到时那一位是空的，「公告」两个字照样在。
 */
@Composable
internal fun FocusNotice(module: FocusModule.Notice, modifier: Modifier = Modifier, onOpen: (NoticeItem) -> Unit) {
    var index by remember(module.items) { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(module.items.size, lifecycleOwner) {
        if (module.items.size <= 1) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(FocusModuleText.NOTICE_PERIOD_MS)
                index = (index + 1) % module.items.size
            }
        }
    }
    val item = module.items[index.coerceIn(0, module.items.lastIndex)]
    val shape = MaterialTheme.shapes.small
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(40.dp)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable { onOpen(item) }
            .testTag("focus_notice")
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        module.icon?.let { icon ->
            RemoteImage(
                url = icon,
                modifier = Modifier.width(32.dp).height(16.dp),
                shape = RectangleShape,
                contentDescription = null,
                maxEdge = 128,
            ) {}
            Spacer(Modifier.width(6.dp))
        }
        Text(
            FocusModuleText.NOTICE_LABEL,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(end = 8.dp),
        )
        AnimatedContent(
            targetState = index,
            transitionSpec = {
                (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut())
            },
            label = "notice",
        ) { i ->
            Text(
                module.items[i.coerceIn(0, module.items.lastIndex)].title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("focus_notice_title"),
            )
        }
    }
}

/**
 * 板块速览：一行板块 chips，能左右滑。最近进过的板块（最新的在前），一个都没进过时是主力讨论板块的七个——
 * 哪些由 [quickBoards] 定（纯函数），这里只画。
 */
@Composable
internal fun FocusQuickBoards(boards: List<QuickBoard>, modifier: Modifier = Modifier, onOpen: (QuickBoard) -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp)
            .testTag("focus_quick_boards"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        boards.forEachIndexed { i, board ->
            Box(
                Modifier
                    .clip(CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    .clickable { onOpen(board) }
                    .testTag("focus_quick_board_$i")
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(board.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

/** 点了官方客户端独有的功能：一句说明，[FocusModuleText.NOTE_OK] 收起 */
@Composable
internal fun FocusModuleNote(name: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(FocusModuleText.APP_ONLY_NOTE_TITLE) },
        text = { Text(FocusModuleText.appOnlyNote(name)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(FocusModuleText.NOTE_OK) } },
    )
}
