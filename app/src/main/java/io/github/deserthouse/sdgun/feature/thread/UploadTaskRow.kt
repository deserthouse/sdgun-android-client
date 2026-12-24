package io.github.deserthouse.sdgun.feature.thread

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 上传任务的一行（发帖与回复共用）：左边缩略图叠状态（转圈 / 失败标记），中间名字与进度或失败原因，右边重试 / 移除。
 */
@Composable
fun UploadTaskRow(task: UploadTaskItem, onRetry: () -> Unit, onRemove: () -> Unit) {
    ListItem(
        leadingContent = {
            if (task.uri != null) {
                Box {
                    LocalThumb(uri = task.uri, video = task.kind == UploadKind.VIDEO, size = 48.dp)
                    if (task.state == UploadState.RUNNING) {
                        CircularProgressIndicator(
                            Modifier.size(20.dp).align(Alignment.Center), strokeWidth = 2.dp,
                        )
                    }
                    if (task.state == UploadState.FAILED) {
                        Text(
                            "!", color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.align(Alignment.Center),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            } else {
                when (task.state) {
                    UploadState.RUNNING -> CircularProgressIndicator(Modifier.size(18.dp))
                    UploadState.FAILED -> Text("!", color = MaterialTheme.colorScheme.error)
                    UploadState.WAITING -> Text("·")
                    UploadState.UPLOADED -> Text("✓", color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        headlineContent = {
            // 视频带文件名时前面标「视频：」；名字本身就叫「视频」（问不到显示名时的兜底）不再重复
            val label = if (task.kind == UploadKind.VIDEO && task.name != "视频") "视频：${task.name}" else task.name
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = { task.message?.let { Text(it) } },
        trailingContent = {
            // 批 V2（审查报告 §三十四 34.4 C6）：失败的行上「重试」「移除」是主要操作（实心 / 描边）；其余状态照旧是文字钮
            Row {
                if (task.state == UploadState.FAILED) {
                    Button(onClick = onRetry) { Text("重试") }
                    OutlinedButton(onClick = onRemove) { Text("移除") }
                } else {
                    if (task.state == UploadState.WAITING) {
                        TextButton(onClick = onRetry) { Text("重试") }
                    }
                    TextButton(onClick = onRemove) { Text("移除") }
                }
            }
        },
    )
}

/** 附件的发布门（两个表单共用；与队列所有者的判据一致） */
fun uploadBlockedReason(tasks: List<UploadTaskItem>): String? {
    val waiting = tasks.count { it.state == UploadState.WAITING }
    val running = tasks.count { it.state == UploadState.RUNNING }
    val failed = tasks.count { it.state == UploadState.FAILED }
    val incomplete = tasks.count { it.state == UploadState.UPLOADED && !it.usable }
    return when {
        running > 0 -> "有 $running 个文件上传进行中，请等待或移除"
        failed > 0 -> "有 $failed 个文件上传失败，请重试或移除后再发"
        waiting > 0 -> "有 $waiting 个文件还没开始上传，请稍候或移除"
        incomplete > 0 -> "有 $incomplete 个文件没拿到附件编号，请移除后重新选择"
        else -> null
    }
}
