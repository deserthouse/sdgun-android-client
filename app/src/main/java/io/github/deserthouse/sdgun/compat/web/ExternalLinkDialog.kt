package io.github.deserthouse.sdgun.compat.web

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 站外链接里的主机名（纯函数，JVM 可测；批 V2，审查报告 §三十四 34.3 A8）：对话框里先写它——一行加粗的字，比整条链接好认「去的是哪」。
 * 带端口的连端口一起写；没写协议的按 http 解析；大写的换成小写。解析不出来、或者解析出来不像主机名的回空（对话框就不写这一行）。
 */
internal fun linkHost(url: String): String? {
    val t = url.trim()
    if (t.isEmpty()) return null
    // 没写协议的按 http 解析；写了协议的（mailto:、tel:、market://）原样解析——补上 http:// 会把 mailto:a@b 解析成「主机 b」
    val hasScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(t)
    val parsed = runCatching { java.net.URI(if (hasScheme) t else "http://$t") }.getOrNull() ?: return null
    val host = parsed.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    val looksLikeHost = (host.startsWith("[") && host.endsWith("]")) || Regex("[a-z0-9._\\-]+").matches(host)
    if (!looksLikeHost) return null
    return if (parsed.port > 0) "$host:${parsed.port}" else host
}

/** 站外链接处理：浏览器打开 / 复制链接 / 取消（不自动跳转，用户决策）。
 *  批 V1-b（审查报告 §二十八.4 第 7 条）：加一个明写的「取消」——原来只有点对话框外面才能不去，两个按钮都是「去」
 *  批 V2（审查报告 §三十四 34.3 A8）：先写主机名，下面是整条链接（最多两行）；没有能打开它的应用时对话框不关，写一句说明，「复制链接」留着 */
@Composable
fun ExternalLinkDialog(
    url: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var cannotOpen by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("外部链接") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                linkHost(url)?.let {
                    Text(it, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                }
                Text(
                    url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (cannotOpen) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "没有能打开这个链接的应用",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    onDismiss()
                } catch (e: ActivityNotFoundException) {
                    cannotOpen = true
                } catch (e: SecurityException) {
                    cannotOpen = true
                }
            }) { Text("浏览器打开") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("link", url)))
                    }
                    onDismiss()
                }) { Text("复制链接") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}
