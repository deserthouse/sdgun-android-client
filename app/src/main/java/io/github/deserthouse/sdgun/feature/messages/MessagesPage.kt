package io.github.deserthouse.sdgun.feature.messages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.data.repository.ProfileRepository

/** 消息页的会话列表（批 4 收尾，审查报告 §二十七 F06）：页面凭 null 画错误面，凭空列表画「暂无消息」 */
internal fun messageGroupsFor(
    state: io.github.deserthouse.sdgun.core.model.UiState<List<ProfileRepository.MessageGroup>>,
): List<ProfileRepository.MessageGroup>? =
    when (state) {
        is io.github.deserthouse.sdgun.core.model.UiState.Data<*> ->
            @Suppress("UNCHECKED_CAST") (state.value as? List<ProfileRepository.MessageGroup>) ?: emptyList()
        is io.github.deserthouse.sdgun.core.model.UiState.Empty -> emptyList()
        // 失败 / 要登录 / 还在加载：null——页面凭它画错误面（A28-06）。此前一律给空列表，加载失败被画成「暂无消息」
        else -> null
    }

/** 会话行尾的数量那一行字（纯函数，JVM 可测；批 V1-b）：只写数量；0 不写 */
internal fun messageCountLabel(count: Int): String = if (count > 0) "$count 条" else ""

/** 消息中心（G3 + U3-b）：组列表→会话详情入口 + 通知中心入口。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessagesPage(
    groups: List<ProfileRepository.MessageGroup>?,
    isLoading: Boolean,
    onOpenGroup: (ProfileRepository.MessageGroup) -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    /** WP6/S07：失败/鉴权态恢复动作（null=不显失败面） */
    onRetry: (() -> Unit)? = null,
    onGoLogin: (() -> Unit)? = null,
    errorText: String? = null,
    modifier: Modifier = Modifier,
) {
    // A28-03 单一壳契约：顶栏归 TabShell（title="消息"），页内不再持有 TopAppBar
    Scaffold(
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        if (isLoading) {
            Column(Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
        } else if (groups == null) {
            // A28-06：fetch 失败不再吞成"暂无消息"；WP6/S07：给重试/重登动作
            Column(Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Text(errorText ?: "消息加载失败", style = MaterialTheme.typography.bodyLarge)
                if (errorText == "登录后可查看消息") {
                    onGoLogin?.let { login ->
                        Button(onClick = login, modifier = Modifier.padding(top = 12.dp)) {
                            Text("去登录")
                        }
                    }
                } else {
                    onRetry?.let { retry ->
                        TextButton(onClick = retry, modifier = Modifier.padding(top = 12.dp)) {
                            Text("重试")
                        }
                    }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(vertical = 6.dp)) {
                // F21 通知中心入口（置顶）——userNotifyIndex 分类摘要页
                item(key = "notifications") {
                    ListItem(
                        headlineContent = { Text("通知中心") },
                        supportingContent = { Text("回复/赞/系统通知分类摘要") },
                        modifier = Modifier.clickableRow { onOpenNotifications() },
                    )
                }
                if (groups.isEmpty()) {
                    item(key = "empty") {
                        Column(Modifier.fillMaxWidth().padding(top = 120.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("暂无消息", style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                } else {
                    items(groups, key = { it.id }) { g ->
                        ListItem(
                            // A0-1：会话列表有对方的头像（此前只有名字）
                            leadingContent = {
                                io.github.deserthouse.sdgun.core.image.UserAvatar(
                                    url = g.head, name = g.name, sizeDp = 40.dp, uid = g.uid,
                                )
                            },
                            // 批 V1-b（审查报告 §二十八.4 第 5 条）：名字加粗、放不下时省略；数量挪到行尾、只写一次——
                            // 此前数量贴在名字后面是一枚红色的徽章，下一行又写一遍「N 条」。接口里 count 是未读数还是总数
                            // 没有证实过（B1-6「真实未读位=凭据门挂账」），所以不再把它染成未读的红，名字也不按它变粗细
                            headlineContent = {
                                Text(
                                    g.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = {
                                if (g.count > 0) {
                                    Text(
                                        messageCountLabel(g.count),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                            modifier = Modifier.clickableRow { onOpenGroup(g) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.clickableRow(onClick: () -> Unit): Modifier =
    this.clickable(onClick = onClick)
