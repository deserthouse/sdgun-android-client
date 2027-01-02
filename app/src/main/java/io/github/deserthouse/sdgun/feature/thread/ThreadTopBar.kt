package io.github.deserthouse.sdgun.feature.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ModeEdit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.model.WriteUiPhase

/** 顶栏「更多」菜单里的项（批 V2，审查报告 §三十四 34.3 A3）：分享、举报从主楼作者行挪到这里。纯函数，JVM 可测 */
internal fun overflowActions(): List<String> = listOf("分享", "举报")

/**
 * 主楼作者行下面那一行（纯函数，JVM 可测）：赞与收藏平时什么都不写（赞只在底栏那一份，收藏在顶栏的图标上）；
 * 进行中、失败、待核对才写一句——这几样原先写在作者行里的那两个按钮的字上，按钮挪走之后由这一行接着说。
 * [follow] = 关注的那一句（批 6 ②，ThreadFollow.statusText 给的；平时 null）
 */
internal fun opWriteStatus(applaud: WriteUiPhase, collect: WriteUiPhase, follow: String? = null): String? {
    val a = when (applaud) {
        WriteUiPhase.Pending -> "点赞中…"
        WriteUiPhase.Failed -> "点赞失败，请再试一次"
        WriteUiPhase.Verify -> "点赞结果待核对"
        else -> null
    }
    val c = when (collect) {
        WriteUiPhase.Pending -> "收藏中…"
        WriteUiPhase.Failed -> "收藏失败，请再试一次"
        WriteUiPhase.Verify -> "收藏结果待核对"
        else -> null
    }
    return listOfNotNull(a, c, follow).joinToString(" · ").ifEmpty { null }
}

/** 收藏图标：已收藏是实心的星，没收藏是空心的（纯函数，JVM 可测） */
internal fun collectIcon(isCollected: Boolean): ImageVector =
    if (isCollected) Icons.Filled.Star else Icons.Outlined.StarBorder

/**
 * 帖子页的顶栏（批 V2，审查报告 §三十四 34.3 A3）：返回 + 版块名 + 收藏 + 更多（分享、举报收在菜单里）。
 * 主楼滚出去之后标题换成帖子标题（A-8：同一个标题不在两处同时出现）。
 * 版块名单行、长了中间省略。收藏能不能点由页面给（进行中、已收藏的不能点——取消收藏在收藏页，这一页没有那条链）。
 * [insets] 给样本页用（嵌在另一个顶栏下面时给 0）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThreadTopBar(
    boardTitle: String,
    threadTitle: String?,
    opHeaderGone: Boolean,
    isCollected: Boolean,
    collectEnabled: Boolean,
    onBack: () -> Unit,
    onCollect: () -> Unit,
    onShare: () -> Unit,
    onReport: () -> Unit,
    insets: WindowInsets = TopAppBarDefaults.windowInsets,
) {
    var moreOpen by remember { mutableStateOf(false) }
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        },
        title = {
            Text(
                if (opHeaderGone && !threadTitle.isNullOrBlank()) threadTitle else boardTitle,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        },
        actions = {
            IconButton(onClick = onCollect, enabled = collectEnabled, modifier = Modifier.testTag("thread_collect")) {
                Icon(
                    collectIcon(isCollected),
                    contentDescription = "收藏",
                    tint = if (isCollected) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                )
            }
            Box {
                IconButton(onClick = { moreOpen = true }, modifier = Modifier.testTag("thread_more")) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "更多")
                }
                DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                    overflowActions().forEach { label ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                moreOpen = false
                                if (label == "分享") onShare() else onReport()
                            },
                        )
                    }
                }
            }
        },
        windowInsets = insets,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    )
}

/** 底栏里页码那一块的最小宽度（「12/345」这种最常见的页码放得下）；楼层没到之前先占着它 */
internal val PAGE_SLOT_DP = 64.dp

/**
 * 帖子页的底栏（批 V2 起与页面分开，样本页也画它）：「写评论…」条 + 页码「n/N」+ 赞。
 * 赞只在这里有一份、始终指向主楼（批 V2，审查报告 §三十四 34.3 A3；原先主楼作者行里还有一份）。
 * [pageText] 为空且 [pagePending] 时页码的位置先留出来——页码要等楼层的第 1 页到了才知道，
 * 原来在楼层的第 1 页到之前底栏是「写评论 + 赞」，多页的帖子一有页码，写评论那一条就窄一截、跳一下。
 */
@Composable
internal fun ThreadBottomBar(
    loggedIn: Boolean,
    replyEnabled: Boolean,
    onReply: () -> Unit,
    pageText: String?,
    pagePending: Boolean,
    visiblePage: Int,
    totalPages: Int,
    descending: Boolean,
    onPage: () -> Unit,
    showApplaud: Boolean,
    applauded: Boolean,
    applaudEnabled: Boolean,
    onApplaud: () -> Unit,
    modifier: Modifier = Modifier,
    navigationBarInset: Boolean = true,
) {
    // 宽屏上这一条的内容与正文同宽（720，居中），底色照旧通栏（批 V1-b 上机看页面：正文限宽之后底栏还通栏，
    // 「登录后回复」比正文长出一大截）。先 widthIn 再 fillMaxWidth，与正文那一列同一个次序
    Box(
        modifier
            .fillMaxWidth()
            .let { m -> if (navigationBarInset) m.navigationBarsPadding() else m }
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
                label = if (loggedIn) "写评论…" else "登录后回复",
                enabled = replyEnabled,
                onClick = onReply,
                modifier = Modifier.weight(1f),
            )
            when {
                pageText != null -> TextButton(
                    onClick = onPage,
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
                    Text(pageText, style = MaterialTheme.typography.labelLarge)
                }
                pagePending -> Spacer(Modifier.width(PAGE_SLOT_DP))
            }
            // A3-3/X3-2：底部赞钮（高频拇指区；Pending 禁点）
            if (showApplaud) {
                OutlinedButton(onClick = onApplaud, enabled = applaudEnabled) {
                    Text(if (applauded) "已赞" else "赞")
                }
            }
        }
    }
}

/** A-17：底部「写评论…」——看着像输入框的按钮（官方的形态）。不可点时整体变淡 */
@Composable
internal fun CommentEntry(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 胶囊（批 V2，审查报告 §三十四 34.2 表 1）：高 44 的一半就是它，原来写的是字面的 22 dp
    val shape = androidx.compose.foundation.shape.CircleShape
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
