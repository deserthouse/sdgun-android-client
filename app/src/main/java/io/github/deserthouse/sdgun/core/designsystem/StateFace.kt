package io.github.deserthouse.sdgun.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material.icons.outlined.Construction
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * 整面的状态（批 V2，审查报告 §三十四 34.2 表 2）：一个中性的图标 + 一句话；有下一步才给一个动作。
 * 不描红、不用强调色——红底留给「列表里的一条失败」（[RetryBanner]），整面的失败也是中性的。
 *
 * 页面只说「哪一种 + 什么话 + 有没有下一步」，长相在这里定：
 * - 空：图标 + 一句话；有动作也是文字按钮（没有东西失败了，不该摆一个实心按钮）；
 * - 失败：图标 + 原因 + 实心的「重试」；原始错误码收在「详情」里，点开才看；
 * - 要登录：图标 + 一句话 + 实心的下一步（页面给得了登录入口时）；
 * - 无权限、未开放：图标 + 一句话，不给动作。
 * 等待（骨架）不在这里：骨架的形状跟各页的成稿走。
 */
enum class StateKind { EMPTY, FAILED, AUTH_REQUIRED, NO_PERMISSION, UNSUPPORTED }

/** 这一种状态的动作该是实心的还是文字的（纯函数，JVM 可测） */
enum class StateActionStyle { NONE, TEXT, FILLED }

fun stateActionStyle(kind: StateKind, hasAction: Boolean): StateActionStyle = when {
    !hasAction -> StateActionStyle.NONE
    kind == StateKind.FAILED || kind == StateKind.AUTH_REQUIRED -> StateActionStyle.FILLED
    else -> StateActionStyle.TEXT
}

/** 这一种状态的图标（纯函数，JVM 可测；图标对象在 JVM 里建得出来） */
fun stateIcon(kind: StateKind): ImageVector = when (kind) {
    StateKind.EMPTY -> Icons.Outlined.Inbox
    StateKind.FAILED -> Icons.Filled.CloudOff
    StateKind.AUTH_REQUIRED -> Icons.Filled.PersonOutline
    StateKind.NO_PERMISSION -> Icons.Filled.Lock
    StateKind.UNSUPPORTED -> Icons.Outlined.Construction
}

@Composable
fun StateFace(
    kind: StateKind,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    /** 失败的原始错误（诊断用）。收在「详情」里，不跟原因挤在一行 */
    detail: String? = null,
) {
    val showDetail = detail != null && detail.isNotBlank() && detail != message
    var detailOpen by remember { mutableStateOf(false) }
    val action = if (actionLabel != null && onAction != null) actionLabel to onAction else null
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Icon(
            stateIcon(kind),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        if (action != null) {
            Spacer(Modifier.height(8.dp))
            when (stateActionStyle(kind, hasAction = true)) {
                StateActionStyle.FILLED -> Button(onClick = action.second) { Text(action.first) }
                else -> TextButton(onClick = action.second) { Text(action.first) }
            }
        }
        if (showDetail) {
            if (detailOpen) {
                Text(
                    detail!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            TextButton(onClick = { detailOpen = !detailOpen }) { Text(if (detailOpen) "收起详情" else "详情") }
        }
    }
}
