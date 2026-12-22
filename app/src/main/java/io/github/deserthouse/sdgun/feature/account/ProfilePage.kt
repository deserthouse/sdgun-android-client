package io.github.deserthouse.sdgun.feature.account

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.core.image.UserAvatar
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import io.github.deserthouse.sdgun.feature.profile.PeopleKind

/**
 * 个人中心（G3 + U3-b 入口行）：getUserInfo 明文 dict 渲染；齿轮=设置、退出登录经 SessionManager（A70-03 闭环）。
 * A-11（批 A1b）：头像可换、签名可改、「我的回复」入口。
 */
@Composable
fun ProfilePage(
    state: UiState<ProfileRepository.UserProfile>,
    onBack: () -> Unit,
    onLogout: () -> Unit = {},
    /** A5-2：网页会话同步桥（手动触发，绝不自动；null=响应未携带不显示） */
    webSessionUrl: String? = null,
    onOpenWebSession: ((String) -> Unit)? = null,
    onOpenPeople: ((PeopleKind) -> Unit)? = null,
    onOpenCollect: () -> Unit = {},
    onOpenServices: () -> Unit = {},
    onOpenLocalHistory: () -> Unit = {},
    /** A-11：上一处修改（签名 / 头像）的结果说明，看明白点「知道了」收起；null=没有 */
    notice: String? = null,
    onOpenReplies: () -> Unit = {},
    onEditSign: () -> Unit = {},
    onChangeAvatar: () -> Unit = {},
    onDismissNotice: () -> Unit = {},
) {
    // A28-03 单一壳契约：顶栏归 TabShell（title="我的"+齿轮动作），页内不再持有
    Scaffold(
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // 资料块与入口行一起滚动：屏幕矮（横屏、分屏）时入口行不会被挤出屏幕
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                when (state) {
                    is UiState.InitialLoading -> Column(
                        Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) { Text("加载中…") }

                    is UiState.RetryableError -> Column(
                        Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) { Text(state.error) }

                    is UiState.Data<*> -> {
                        val p = state.value as ProfileRepository.UserProfile
                        Column(Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            // A0-1：本人头像用真图（此前「我的」页连头像都没有）；A-11：点头像换头像
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                UserAvatar(
                                    url = p.head, name = p.name, sizeDp = 56.dp, uid = p.userId,
                                    modifier = Modifier.clickable(onClick = onChangeAvatar),
                                )
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(p.name, style = MaterialTheme.typography.headlineSmall,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    TextButton(
                                        onClick = onChangeAvatar,
                                        contentPadding = PaddingValues(0.dp),
                                    ) { Text("更换头像", style = MaterialTheme.typography.labelMedium) }
                                }
                            }
                            p.groupName?.let { Text("用户组：$it", style = MaterialTheme.typography.bodyMedium) }
                            p.score?.let { Text("积分：$it", style = MaterialTheme.typography.bodyMedium) }
                            // A-11：签名——点这一行改（没有签名时写「未设置」）
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onEditSign)
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    if (p.sign.isNullOrBlank()) "签名：未设置" else "签名：${p.sign}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("修改", style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        // 上一处修改的结果说明（改签名 / 换头像之后）
                        notice?.let { text ->
                            NoticeCard(text, onDismissNotice)
                        }
                    }

                    // 2026-12-10（独立复审 R7-17）：登录过期原来落到下面的 else，资料区一片空白、没有任何提示。
                    // 「重新登录」清掉过期的登录，这一页随即换成登录表单
                    UiState.AuthRequired -> Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("登录已过期，请重新登录", style = MaterialTheme.typography.bodyMedium)
                        TextButton(
                            onClick = onLogout,
                            contentPadding = PaddingValues(0.dp),
                        ) { Text("重新登录", style = MaterialTheme.typography.labelLarge) }
                    }

                    else -> Text(
                        "资料没能显示，请稍后再试",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                    )
                }
                // U3-b 功能入口行（F18/19）：导航入口不依赖资料加载态（资料失败时仍可达）
                if (onOpenPeople != null) {
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    // A-11：我的回复（点一行进帖子并定位到那条回复）
                    ListItem(
                        headlineContent = { Text("我的回复") },
                        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenReplies),
                    )
                    // A31-S05 澄清：HISTORY 实为「访问过的用户」（myViewUser），本地帖历史另列
                    PeopleKind.entries.forEach { kind ->
                        ListItem(
                            headlineContent = {
                                Text(
                                    if (kind == PeopleKind.HISTORY) "访问过的用户" else kind.title,
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                                .clickable { onOpenPeople(kind) },
                        )
                    }
                    ListItem(
                        headlineContent = { Text("最近浏览") },   // 批 4R-c：与游客的入口、这一页的标题同一个名字（原「帖子历史」）
                        modifier = Modifier.fillMaxWidth()
                            .clickable(onClick = onOpenLocalHistory),
                    )
                    ListItem(
                        headlineContent = { Text("收藏") },
                        modifier = Modifier.fillMaxWidth()
                            .clickable(onClick = onOpenCollect),
                    )
                    // U3-c（F23~27）：H5 服务入口（配置驱动；商城外开/发现附近占位）
                    ListItem(
                        headlineContent = { Text("社区服务") },
                        modifier = Modifier.fillMaxWidth()
                            .clickable(onClick = onOpenServices),
                    )
                    // A5-2：网页会话同步（手动——用户显式点按才触发；桥 URL 一次性，
                    // 经 WebView 加载完成 Cookie 同步；不自动触发=红线）
                    if (webSessionUrl != null && onOpenWebSession != null) {
                        ListItem(
                            headlineContent = { Text("同步网页会话（发帖页免重复登录）") },
                            modifier = Modifier.fillMaxWidth()
                                .clickable(enabled = true) { onOpenWebSession.invoke(webSessionUrl) },
                        )
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
            }
            TextButton(
                onClick = onLogout,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                Text("退出登录（清除本机会话）")
            }
        }
    }
}

/** 一条结果说明：左边一句话，右边「知道了」 */
@Composable
private fun NoticeCard(text: String, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
        )
        TextButton(onClick = onDismiss) { Text("知道了") }
    }
}
