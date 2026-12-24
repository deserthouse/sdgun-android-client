package io.github.deserthouse.sdgun.core.designsystem

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 失败提示：一句话说明什么失败了，右边「重试」按原意图再来一次。红底——留给「什么都没有、只剩重试」的那一种失败。
 *
 * 列表尾部的追加失败行照旧放在列表里（不挪动任何条目）；旧内容还在、只是刷新没成功的提示用 [StaleNote]（低强调），
 * 放在列表上方时用 [PinnedStaleNote]。
 * 两种都不要做成列表的第 0 项：列表按 key 记着「第一张卡是第一位」，提示插进去之后会被顶到视口上方，
 * 下拉失败后什么都看不到（2026-12-03 av19 实测）。
 * 批 V1-b（审查报告 §二十八.4 第 9 条）：「重试」的字色改成红底上的配色——原来用文字按钮的默认色（主题色），
 * 浅色下是红字落在浅红的底上。
 */
@Composable
fun RetryBanner(text: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.errorContainer,
        shadowElevation = 4.dp,
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f).padding(vertical = 10.dp),
            )
            TextButton(
                onClick = onRetry,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
            ) { Text("重试") }
        }
    }
}

/**
 * 旧内容还在、只是刷新没成功的提示（批 V1-b，审查报告 §二十八.4 第 9 条）：低强调——中性的底、次要文字色，不占红底。
 * 红底留给 [RetryBanner] 那一种「什么都没有」的失败。[onRetry] 为 null 时只写那一句（列表里的行用）。
 */
@Composable
fun StaleNote(text: String, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = if (onRetry != null) 4.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.CloudOff,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            )
            if (onRetry != null) {
                TextButton(onClick = onRetry) { Text("重试") }
            }
        }
    }
}

/**
 * 刷新失败的提示，放在列表上方、占一行高度：出现时列表整体下移，不盖住第一张卡 / 第一行。
 * （2026-12-05 之前它是浮在列表上的横幅，会盖住首卡封面的上沿——读失败态的截图时看到的。）
 * [message] 为 null 时不显示；收起的动画期间文字还在（记着上一条提示，不会先空一下再消失）。
 */
@Composable
fun PinnedStaleNote(message: String?, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    var last by remember { mutableStateOf("") }
    if (message != null) last = message
    androidx.compose.animation.AnimatedVisibility(
        visible = message != null, modifier = modifier,
        enter = sdStateEnter(), exit = sdStateExit(),
    ) {
        StaleNote(last, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), onRetry)
    }
}
