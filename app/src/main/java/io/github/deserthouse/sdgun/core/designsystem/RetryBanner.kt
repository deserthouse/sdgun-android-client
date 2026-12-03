package io.github.deserthouse.sdgun.core.designsystem

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 失败横幅：一句话说明什么失败了，右边「重试」按原意图再来一次。
 *
 * 刷新失败的横幅要浮在列表上方（[overlay] 的用法：`Modifier.align(Alignment.TopCenter)`），不要做成列表的第 0 项——
 * 列表按 key 记着「第一张卡是第一位」，横幅插进去之后会被顶到视口上方，下拉失败后什么都看不到（2026-12-03 av19 实测）。
 * 列表尾部的追加失败行不挪动任何条目，照旧放在列表里。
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
            TextButton(onClick = onRetry) { Text("重试") }
        }
    }
}
