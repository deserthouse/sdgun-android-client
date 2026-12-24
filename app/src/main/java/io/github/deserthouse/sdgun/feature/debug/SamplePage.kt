package io.github.deserthouse.sdgun.feature.debug

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.designsystem.PinnedStaleNote
import io.github.deserthouse.sdgun.core.designsystem.RetryBanner
import io.github.deserthouse.sdgun.core.designsystem.SdShape
import io.github.deserthouse.sdgun.core.designsystem.SdShapes
import io.github.deserthouse.sdgun.core.designsystem.SkeletonList
import io.github.deserthouse.sdgun.core.designsystem.StateFace
import io.github.deserthouse.sdgun.core.designsystem.StateKind
import io.github.deserthouse.sdgun.core.image.SampleImages
import io.github.deserthouse.sdgun.data.repository.NewsItem
import io.github.deserthouse.sdgun.feature.community.ThreadMetaLine
import io.github.deserthouse.sdgun.feature.feed.FeedCard

/**
 * 设计样本页（批 V2 的 T0，审查报告 §三十四 34.7）——**只有调试包进得来**（路由在 MainActivity 里按 `BuildConfig.DEBUG` 注册，
 * 入口在设置页的「开发者」卡）。
 *
 * 用假数据把设计系统与这一批改到的样式各画一份，图是本地的色块（地址以 `sample://` 开头，见 [SampleImages]），不出网。
 * 来由：界面改完要有人读图，而读论坛真实内容的截图会触发内容安全拦截——读图验收只读这一页和合成数据的截图。
 * 每个样本带一个 testTag（界面树里的 resource-id 是 `sample_<名字>`），上机脚本按它量矩形。
 * 各批往这里加样本：V2-0 令牌与整面的状态、聚焦卡片；V2-1 社区目录、帖子行、帖子页首屏、看图器；V2-2 全屏写帖。
 */
@Composable
fun SamplePage(modifier: Modifier = Modifier) {
    // 看图器的样本：点按钮才开（它是一个盖满的对话框）
    var galleryOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    // 外链对话框（-1 = 没开）、最近浏览的样本页开没开、它的三条假记录与刚移除的那一条
    var linkSample by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    var historyOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var historyEntries by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(SampleData.history)
    }
    var historyRemoved by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.Entry?>(null)
    }
    var historyTick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "h_tokens") { SampleHeading("形状与颜色", "heading_tokens") }
        item(key = "shapes") { ShapeSwatches() }
        item(key = "colours") { ColourSwatches() }

        item(key = "h_state") { SampleHeading("整面的状态", "heading_states") }
        item(key = "face_empty") {
            Sample("空", "face_empty") {
                StateFace(StateKind.EMPTY, "这个分类最近没有帖子", actionLabel = "重试", onAction = {})
            }
        }
        item(key = "face_failed") {
            Sample("失败", "face_failed") {
                StateFace(
                    StateKind.FAILED, "网络连接失败，请检查网络后重试",
                    actionLabel = "重试", onAction = {},
                    detail = "java.net.UnknownHostException: Unable to resolve host \"mag1.sdgun.net\"",
                )
            }
        }
        item(key = "face_auth") {
            Sample("要登录", "face_auth") {
                StateFace(StateKind.AUTH_REQUIRED, "需要登录", actionLabel = "去登录", onAction = {})
            }
        }
        item(key = "face_denied") {
            Sample("无权限", "face_denied") { StateFace(StateKind.NO_PERMISSION, "当前账号无权限") }
        }
        item(key = "face_unsupported") {
            Sample("未开放", "face_unsupported") { StateFace(StateKind.UNSUPPORTED, "此功能尚未开放") }
        }
        item(key = "notes") {
            Sample("手里有内容的提示", "notes") {
                Column(Modifier.padding(12.dp)) {
                    // 一直在显示的一条：[PinnedStaleNote] 的出现 / 收起是状态切换的动效
                    PinnedStaleNote("刷新失败，正在显示上次的内容", onRetry = {})
                    RetryBanner("下一页没有加载出来", onRetry = {})
                }
            }
        }
        item(key = "skeleton") {
            Sample("等待（骨架）", "skeleton") { SkeletonList(rows = 2, withMedia = true) }
        }

        item(key = "h_cards") { SampleHeading("聚焦卡片", "heading_cards") }
        item(key = "card_three") { Sample("三张图", "card_three") { FeedCard(SampleData.three, enabled = true, onClick = {}) } }
        item(key = "card_more") { Sample("三张图、还有没显示的", "card_more") { FeedCard(SampleData.more, enabled = true, onClick = {}) } }
        item(key = "card_single") { Sample("一张图", "card_single") { FeedCard(SampleData.single, enabled = true, onClick = {}) } }
        item(key = "card_text") { Sample("纯文字", "card_text") { FeedCard(SampleData.text, enabled = true, onClick = {}) } }

        // ── 批 V2-1（审查报告 §三十四 34.3）的样本 ──
        item(key = "h_meta") { SampleHeading("帖子行的说明行", "heading_meta") }
        item(key = "meta_long") {
            Sample("作者名长：它省略，回复数 / 阅读 / 时间都在", "meta_long") {
                ThreadMetaLine(
                    authorName = "这是一个特别特别长的作者名字用来挤后面几段的", authorId = 0, onOpenAuthor = {},
                    replyCount = "128", viewCount = "3.4万阅读", lastReplyTime = "2026-12-23 08:12",
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        item(key = "meta_short") {
            Sample("作者名短", "meta_short") {
                ThreadMetaLine("某人", 0, {}, "3", "12 阅读", "5 分钟前", Modifier.padding(12.dp))
            }
        }

        item(key = "h_group") { SampleHeading("社区目录连组", "heading_group") }
        item(key = "group") {
            Sample("同一组的三行：组内行距 2、连组的轮廓", "group") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
                    val names = listOf("卫星区", "玩具交易区", "NERF讨论")
                    names.forEachIndexed { index, name ->
                        io.github.deserthouse.sdgun.feature.community.BoardRowContent(
                            name = name,
                            secondLine = "今日 ${12 - index * 3} · 主题 ${400 - index * 80}",
                            iconUrl = "sample://board/$index",
                            joined = index == 1,
                            connected = true,
                            shape = SdShape.connected(index, names.size),
                            modifier = Modifier
                                .padding(bottom = if (index == names.lastIndex) 0.dp else 2.dp)
                                .testTag("sample_group_$index"),
                        ) {}
                    }
                }
            }
        }

        item(key = "h_thread") { SampleHeading("帖子页首屏", "heading_thread") }
        item(key = "thread_top") {
            Sample("顶栏（主楼还在屏上）：版块名 · 收藏 · 更多", "thread_top") {
                io.github.deserthouse.sdgun.feature.thread.ThreadTopBar(
                    boardTitle = "卫星区", threadTitle = SampleData.threadOp.title, opHeaderGone = false,
                    isCollected = false, collectEnabled = true,
                    onBack = {}, onCollect = {}, onShare = {}, onReport = {},
                    insets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                )
            }
        }
        item(key = "thread_top_gone") {
            Sample("顶栏（主楼滚出去了）：帖子标题；已收藏", "thread_top_gone") {
                io.github.deserthouse.sdgun.feature.thread.ThreadTopBar(
                    boardTitle = "卫星区", threadTitle = SampleData.threadOp.title, opHeaderGone = true,
                    isCollected = true, collectEnabled = false,
                    onBack = {}, onCollect = {}, onShare = {}, onReport = {},
                    insets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                )
            }
        }
        item(key = "thread_op") {
            Sample("主楼头：作者行里没有赞、分享、举报", "thread_op") {
                io.github.deserthouse.sdgun.feature.thread.OpHeader(
                    SampleData.threadOp, applaudPhase = io.github.deserthouse.sdgun.core.model.WriteUiPhase.Idle,
                    collectPhase = io.github.deserthouse.sdgun.core.model.WriteUiPhase.Idle,
                )
            }
        }
        item(key = "thread_op_status") {
            Sample("主楼头：进行中 / 失败的时候作者行下面写一行", "thread_op_status") {
                io.github.deserthouse.sdgun.feature.thread.OpHeader(
                    SampleData.threadOp, applaudPhase = io.github.deserthouse.sdgun.core.model.WriteUiPhase.Pending,
                    collectPhase = io.github.deserthouse.sdgun.core.model.WriteUiPhase.Failed,
                )
            }
        }
        item(key = "thread_bottom") {
            Sample("底栏：赞只有这一份", "thread_bottom") {
                io.github.deserthouse.sdgun.feature.thread.ThreadBottomBar(
                    loggedIn = true, replyEnabled = true, onReply = {},
                    pageText = "2/9", pagePending = false, visiblePage = 2, totalPages = 9, descending = false, onPage = {},
                    showApplaud = true, applauded = false, applaudEnabled = true, onApplaud = {},
                    navigationBarInset = false,
                )
            }
        }

        item(key = "h_gallery") { SampleHeading("看图器", "heading_gallery") }
        item(key = "gallery_open") {
            Sample("单击切换控件组；长图右缘有进度标记（滑动或缩放时出现）", "gallery_open") {
                androidx.compose.material3.Button(
                    onClick = { galleryOpen = true },
                    modifier = Modifier.padding(12.dp).testTag("sample_gallery_open"),
                ) { Text("打开看图器（假图库，不出网）") }
            }
        }

        item(key = "gallery_mark") {
            Sample("长图右缘的进度标记（放大之后的样子：亮的一段是正在看的）", "gallery_mark") {
                // 衬底用黑的：标记是给看图器的黑底画的（白的轨道、白的亮段），浅色底上看不见
                Row(
                    Modifier.fillMaxWidth().height(132.dp).background(Color.Black, MaterialTheme.shapes.small).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.weight(1f).height(108.dp)
                            .background(Color(0xFF30343C), MaterialTheme.shapes.extraSmall),
                    )
                    Spacer(Modifier.width(10.dp))
                    io.github.deserthouse.sdgun.feature.media.LongImageMark(
                        io.github.deserthouse.sdgun.feature.media.ImageProgress(top = 0.25f, height = 0.5f),
                        Modifier.testTag("sample_gallery_mark_bar"),
                    )
                }
            }
        }

        item(key = "h_link") { SampleHeading("外链对话框", "heading_link") }
        item(key = "link_open") {
            Sample("先写主机名、下面是整条链接；没有能打开它的应用时对话框不关、写一句说明", "link_open") {
                Column(Modifier.padding(12.dp)) {
                    androidx.compose.material3.Button(
                        onClick = { linkSample = 0 }, modifier = Modifier.testTag("sample_link_open"),
                    ) { Text("打开外链对话框（样本，不出网）") }
                    androidx.compose.material3.Button(
                        onClick = { linkSample = 1 }, modifier = Modifier.testTag("sample_link_unopen"),
                    ) { Text("没有应用能打开的那一种") }
                }
            }
        }

        item(key = "h_history") { SampleHeading("最近浏览的移除与撤销", "heading_history") }
        item(key = "history_open") {
            Sample("移除一条：底部「已移除 · 撤销」停 5 秒；撤销把那一条按原来的时间写回去", "history_open") {
                androidx.compose.material3.Button(
                    onClick = { historyOpen = true }, modifier = Modifier.padding(12.dp).testTag("sample_history_open"),
                ) { Text("打开「最近浏览」（样本，三条假记录）") }
            }
        }

        // ── 批 V2-2（审查报告 §三十四 34.4 C4）的样本 ──
        item(key = "h_tips") { SampleHeading("版块说明：折成一行、展开", "heading_tips") }
        item(key = "tips") {
            Sample("折起的那块只有第一段、「展开」看全文；展开的那块三段都在、「收起」", "tips") {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    io.github.deserthouse.sdgun.feature.thread.PublishTipsCard(
                        SampleData.TIPS_LONG, open = false, onToggle = {}, modifier = Modifier.testTag("sample_tips_closed"),
                    )
                    io.github.deserthouse.sdgun.feature.thread.PublishTipsCard(
                        SampleData.TIPS_LONG, open = true, onToggle = {}, modifier = Modifier.testTag("sample_tips_open"),
                    )
                }
            }
        }
    }
    if (galleryOpen) {
        io.github.deserthouse.sdgun.feature.media.GalleryScreen(
            data = io.github.deserthouse.sdgun.web.GalleryData(listOf("sample://gallery/tall", "sample://gallery/1", "sample://gallery/2"), 0),
            onClose = { galleryOpen = false },
        )
    }
    // 批 V2-1 的 A8：外链对话框（不出网——「浏览器打开」点的是一个没有应用认的地址）与最近浏览的移除 / 撤销（假记录）
    if (linkSample >= 0) {
        io.github.deserthouse.sdgun.compat.web.ExternalLinkDialog(
            url = if (linkSample == 0) SampleData.LINK_SAMPLE else SampleData.LINK_UNOPENABLE,
            onDismiss = { linkSample = -1 },
        )
    }
    if (historyOpen) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { historyOpen = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            io.github.deserthouse.sdgun.feature.profile.LocalHistoryPage(
                entries = historyEntries,
                onBack = { historyOpen = false },
                onOpenThread = {},
                onRemove = { tid ->
                    historyRemoved = historyEntries.firstOrNull { it.tid == tid }
                    historyEntries = historyEntries.filter { it.tid != tid }
                    historyTick++
                },
                onUndoRemove = {
                    historyRemoved?.let { historyEntries = io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.restoreEntry(historyEntries, it) }
                    historyRemoved = null
                },
                undoTick = historyTick,
            )
        }
    }
}

/** 假数据（纯函数）：标题有短有长，作者一个有名字、一个只有出处 */
internal object SampleData {
    private fun item(id: Long, title: String, summary: String, pics: List<String>, picCount: Int = pics.size, name: String? = "示例作者") = NewsItem(
        id = id, title = title, summary = summary, coverUrl = pics.firstOrNull(), source = "示例频道",
        timeText = "12 分钟前", comments = 7, link = "",
        authorId = 1, authorName = name, authorAvatar = if (name != null) "sample://avatar/1" else null,
        pics = pics, picCount = picCount,
    )

    val three = item(
        1, "三张图的条目：标题短", "", listOf("sample://tile/1", "sample://tile/2", "sample://tile/3"),
    )
    val more = item(
        2, "三张图、还有四张没显示的条目：标题写到第二行，再看它省略的样子", "",
        listOf("sample://tile/4", "sample://tile/5", "sample://tile/6"), picCount = 7,
    )
    val single = item(
        3, "一张图的条目：标题长的时候在这里折成两行，右边的图照旧是那一张缩略图", "摘要只在没有图的条目上显示，所以这里是空的",
        listOf("sample://tile/7"),
    )
    val text = item(
        4, "没有图的条目：标题下面是两行摘要", "这是摘要的第一行。摘要最多两行，写满了就在这里省略，后面的字不再显示。再补一句让它超过两行。",
        emptyList(), name = null,
    )

    /** 帖子页首屏的主楼（批 V2-1 的 A3） */
    val threadOp = io.github.deserthouse.sdgun.data.repository.ThreadRepository.ThreadOP(
        tid = 4430255, pid = 4430255, fid = 153,
        title = "主楼滚出去之后顶栏写这个很长很长的帖子标题，长了在中间省略",
        contentHtml = "", authorName = "示例作者", authorId = 0, avatarUrl = "sample://avatar/1",
        createTime = "1793284436", viewCount = "128", replyCount = "36", pics = emptyList(), forumName = "卫星区",
    )

    /** 外链对话框的两个样本：一个普通的地址；一个没有应用认的协议——点「浏览器打开」走的是「打不开」那条路，不出网 */
    const val LINK_SAMPLE = "https://www.example.com/some/long/path/to/a/page?query=1&another=2&more=3"
    const val LINK_UNOPENABLE = "sdgun-sample://www.example.com/nothing"

    /** 版块说明的样本（批 V2-2 的 C4）：三段，折起只露第一段 */
    const val TIPS_LONG = "第一段说明：本版只收成品，发之前请先读置顶的索引。\n第二段说明：半成品、求购、转让都请到对应的板块去发。\n第三段说明：标题写清楚型号和状态，正文里把事情说清楚。"

    /** 最近浏览的三条假记录（A8 的移除与撤销）：次序按时间，新的在上 */
    val history = listOf(
        io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.Entry(9003, "样本三：最新看过的一帖", 1793284400L),
        io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.Entry(9002, "样本二：中间看过的那一帖", 1793284300L),
        io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.Entry(9001, "样本一：最早看过的那一帖", 1793284200L),
    )
}

@Composable
private fun SampleHeading(text: String, tag: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 8.dp).testTag("sample_" + tag),
    )
}

/** 一个样本：上面一行小字说明，下面是样本本身（一圈细边框，看得出边界） */
@Composable
private fun Sample(caption: String, tag: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("sample_" + tag)) {
        Text(
            caption,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
        )
        Box(
            Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
        ) { content() }
    }
}

/** 形状角色（表 1）：M3 的五档、小图、连组的三行、一排图片格。testTag 只能用小写字母、数字、下划线（报成 resource-id）。
 *  十三个 44 dp 放不进一排（屏宽 411 dp），折成两三行——上机脚本竖着翻一遍要见得到每一个 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShapeSwatches() {
    val shapes: List<Triple<String, String, Shape>> = listOf(
        Triple("shape_thumb", "小图 6", SdShape.thumb),
        Triple("shape_extra_small", "extraSmall 8", SdShapes.extraSmall),
        Triple("shape_small", "卡片 12", SdShapes.small),
        Triple("shape_medium", "medium 16", SdShapes.medium),
        Triple("shape_large", "large 20", SdShapes.large),
        Triple("shape_extra_large", "面板 28", SdShapes.extraLarge),
        Triple("shape_group_first", "连组 首行", SdShape.connected(0, 3)),
        Triple("shape_group_middle", "连组 中间", SdShape.connected(1, 3)),
        Triple("shape_group_last", "连组 末行", SdShape.connected(2, 3)),
        Triple("shape_tile_left", "图片格 左", SdShape.tile(0, 3)),
        Triple("shape_tile_middle", "图片格 中", SdShape.tile(1, 3)),
        Triple("shape_tile_right", "图片格 右", SdShape.tile(2, 3)),
        Triple("shape_pill", "胶囊", CircleShape),
    )
    FlowRow(
        Modifier.fillMaxWidth().testTag("sample_shape_swatches"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        shapes.forEach { (tag, name, shape) ->
            Box(
                Modifier.size(44.dp).clip(shape)
                    .background(SampleImages.colorFor("sample://swatch/" + tag))
                    .border(1.dp, MaterialTheme.colorScheme.outline, shape)
                    .testTag(tag)
                    .semantics { contentDescription = "形状 " + name },
            )
        }
    }
}

/** 颜色角色（表 2）：主操作、选中、几层底色、失败与它的字 */
@Composable
private fun ColourSwatches() {
    val c = MaterialTheme.colorScheme
    val swatches: List<Triple<String, String, Color>> = listOf(
        Triple("colour_primary", "primary", c.primary),
        Triple("colour_on_primary", "onPrimary", c.onPrimary),
        Triple("colour_secondary_container", "选中 secondaryContainer", c.secondaryContainer),
        Triple("colour_on_secondary_container", "选中的字", c.onSecondaryContainer),
        Triple("colour_surface", "页面 surface", c.surface),
        Triple("colour_surface_container_high", "surfaceContainerHigh", c.surfaceContainerHigh),
        Triple("colour_surface_variant", "surfaceVariant", c.surfaceVariant),
        Triple("colour_on_surface", "正文 onSurface", c.onSurface),
        Triple("colour_on_surface_variant", "次要文字", c.onSurfaceVariant),
        Triple("colour_outline", "outline", c.outline),
        Triple("colour_outline_variant", "细边 outlineVariant", c.outlineVariant),
        Triple("colour_error_container", "失败 errorContainer", c.errorContainer),
        Triple("colour_on_error_container", "失败里的字", c.onErrorContainer),
    )
    Row(Modifier.fillMaxWidth().testTag("sample_colour_swatches"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        swatches.forEach { (tag, name, colour) ->
            Box(
                Modifier.weight(1f).height(32.dp).clip(MaterialTheme.shapes.extraSmall)
                    .background(colour)
                    .border(1.dp, c.outlineVariant, MaterialTheme.shapes.extraSmall)
                    .testTag(tag)
                    .semantics { contentDescription = "颜色 " + name },
            )
        }
    }
}
