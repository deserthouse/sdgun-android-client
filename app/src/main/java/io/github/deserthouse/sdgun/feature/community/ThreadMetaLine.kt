package io.github.deserthouse.sdgun.feature.community

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 帖子行的说明行（批 V2，审查报告 §三十四 34.3 A4）：作者 · 回复数 · 阅读量 · 最后回复时间。
 * 作者一段占剩余宽度、单行省略（点它进这位作者的资料页）；回复数一段固定不折；阅读量与时间跟在后面，
 * 整段放得下就同一行，放不下整段挪到下一行。此前四段平排、没有权重：作者名长的时候它先把宽度占满，后面三段被挤成 0 宽。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThreadMetaLine(
    authorName: String?,
    authorId: Long,
    onOpenAuthor: (Long) -> Unit,
    replyCount: String?,
    viewCount: String?,
    lastReplyTime: String?,
    modifier: Modifier = Modifier,
) {
    val meta = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.labelSmall
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        authorName?.let {
            Text(
                it,
                style = style,
                color = meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = authorId > 0) { onOpenAuthor(authorId) },
            )
        }
        replyCount?.let {
            Text("回复 $it", style = style, color = meta, maxLines = 1, softWrap = false)
        }
        viewCount?.let {
            // 服务端 click 字段可能已含「阅读」后缀（如「3.4万阅读」）——避免重复
            Text(if (it.contains("阅读")) it else "$it 阅读", style = style, color = meta, maxLines = 1, softWrap = false)
        }
        lastReplyTime?.let {
            Text(it, style = style, color = meta, maxLines = 1, softWrap = false)
        }
    }
}
