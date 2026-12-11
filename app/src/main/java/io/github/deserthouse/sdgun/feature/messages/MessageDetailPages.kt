package io.github.deserthouse.sdgun.feature.messages

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import io.github.deserthouse.sdgun.core.image.RemoteImage
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import io.github.deserthouse.sdgun.feature.thread.ContentBlock
import io.github.deserthouse.sdgun.feature.thread.RichText
import io.github.deserthouse.sdgun.feature.thread.groupInlineBlocks
import io.github.deserthouse.sdgun.feature.thread.parseContentBlocks
import io.github.deserthouse.sdgun.core.model.WriteUi
import io.github.deserthouse.sdgun.core.model.WriteUiPhase

/**
 * U3-b（F20/21）：消息会话详情+通知中心（合成先行）。
 * 会话详情读端点参数测绘标注「待用」（server_topology §5）——真实数据=凭据增量；
 * 发送=写面封存（诚实禁用，同 G4 发布诚实禁用先例）。
 * 通知中心形状按 G3 实测：userNotifyIndex=分类摘要对象、无 list。
 * 权限拒绝态：POST_NOTIFICATIONS 运行时权限被拒→横幅+系统设置入口（F21 路由项；2026-12-10 起只有调试包出这条横幅，见 NotificationPage）。
 */

/** 会话气泡（合成夹具同形）：me=true=自己发的（右侧）；[text] 是接口给的 HTML 片段（A-08 起按内容块渲染） */
data class ChatBubble(val text: String, val time: String, val me: Boolean, val id: String = "")

data class ConversationData(val bubbles: List<ChatBubble>)

private val HTML_HINT = Regex(
    "</?(?:br|p|img|a|div|span|strong|b|i|u|em|font|video|audio|table|blockquote|pre|code|ul|ol|li|h[1-6])" +
        "(?:\\s[^<>]*)?>",
    RegexOption.IGNORE_CASE,
)

/**
 * A-08：一条消息的内容 → 内容块（纯函数，JVM 可测）。官方私信按 HTML 渲染，内容里会有表情小图、换行、链接；
 * 但纯文本的消息（一个标签都没有）照原样当文字——用户写的「3<5」「a<b」不能被当成标签删掉。
 */
fun messageBlocks(id: Long, content: String): List<ContentBlock> {
    if (!HTML_HINT.containsMatchIn(content)) {
        if (content.isBlank()) return emptyList()
        return listOf(ContentBlock.Text("m${id}_t0", content.trim()))
    }
    return parseContentBlocks(id, content)
}

fun syntheticConversation(groupName: String): ConversationData = ConversationData(
    listOf(
        ChatBubble("（合成）你好，想请教一下 $groupName 里提到的装备", "10-21 09:12", me = false),
        ChatBubble("（合成）可以的，具体看帖子里的配置单", "10-21 12:30", me = true),
        // A-08：带表情小图、换行和实体字符的消息（官方私信内容是 HTML 片段）
        ChatBubble("（合成）好的，感谢！<img class=\"img-emoj\" src=\"https://mag1.sdgun.net/public/emotion/face_003.png\" alt=\" \" /><br>第二行 &amp; 结束",
            "10-21 12:31", me = false, id = "syn_3"),
    )
)

/** 通知分类摘要（userNotifyIndex 形状：分类对象无 list） */
data class NotifyCategory(val name: String, val summary: String, val route: String)

data class NotifyData(val categories: List<NotifyCategory>)

fun syntheticNotify(): NotifyData = NotifyData(
    listOf(
        NotifyCategory("回复我的", "（合成）3 条新回复，最新：你的帖子有新回复", "route:focus"),
        NotifyCategory("收到的赞", "（合成）5 个新赞", "route:focus"),
        NotifyCategory("系统通知", "（合成）社区公告：新版客户端内测", "route:focus"),
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationDetailPage(
    groupName: String,
    state: UiState<ConversationData>,
    onBack: () -> Unit,
    onRetry: () -> Unit = {},
    /** Q2：真链会话（peerUid>0 且登录）可发送；合成/旧缓存会话保持封存提示（诚实） */
    canSend: Boolean = false,
    sendState: WriteUi = WriteUi(),
    onSend: ((String) -> Unit)? = null,
    /** A3-2：会话分页（加载更多） */
    hasMore: Boolean = false,
    loadingMore: Boolean = false,
    onLoadMore: () -> Unit = {},
    /** A0-1：对方的用户编号——对方说的话旁边显示他的头像 */
    peerUid: Long = 0,
    /** 合成会话（调试包）：自己发的气泡后面标「（合成）」。真实会话不标 */
    synthetic: Boolean = false,
    /** A-08：消息里的链接点了走这里（站内进壳内浏览、站外给系统浏览器） */
    onOpenUrl: (String) -> Unit = {},
) {
    // A-08：消息里的图片点了进查看器（与帖子正文同一个查看器）
    var viewer by remember { mutableStateOf<io.github.deserthouse.sdgun.web.GalleryData?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(groupName, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
        bottomBar = {
            if (canSend && onSend != null) {
                // Q2：私信发送（userMessageSendMsg POST uid+content，jadx LetterChatActivity
                // 同构；新口径=合成关闭制，真实收发由登录态用户自然验证）。
                // Confirmed 清空输入；Rejected 保留输入显错；Unknown→Verify 调用方核对。
                var text by remember { mutableStateOf("") }
                LaunchedEffect(sendState) {
                    if (sendState.phase == WriteUiPhase.Done) text = ""
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            modifier = Modifier.weight(1f),
                            enabled = sendState.phase != WriteUiPhase.Pending,
                            placeholder = { Text("发消息…") },
                            singleLine = true,
                        )
                        TextButton(
                            onClick = { onSend?.invoke(text.trim()) },
                            enabled = text.isNotBlank() && sendState.phase != WriteUiPhase.Pending,
                        ) {
                            Text(if (sendState.phase == WriteUiPhase.Pending) "…" else "发送")
                        }
                    }
                    val hint = when (sendState.phase) {
                        WriteUiPhase.Failed -> sendState.reason ?: "发送失败"
                        WriteUiPhase.Verify -> "上次发送结果未知，待核对"
                        WriteUiPhase.Done -> "已发送"
                        else -> null
                    }
                    hint?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (sendState.phase == WriteUiPhase.Failed)
                                MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                // 封存提示（合成会话/无 uid/未登录=诚实不可发，不冒充可用）
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = "",
                        onValueChange = {},
                        modifier = Modifier.weight(1f),
                        enabled = false,
                        placeholder = { Text("该会话暂不可发送") },
                        singleLine = true,
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
                    )
                }
            }
        },
    ) { padding ->
        // A28-01 补充修正：八态完整消费（旧 nullable data/isLoading 把错误/空压成空白）
        when (state) {
            is UiState.InitialLoading -> Column(
                Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) { Text("加载中…", style = MaterialTheme.typography.bodyLarge) }

            is UiState.Empty -> Column(
                Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) { Text(state.message ?: "暂无消息", style = MaterialTheme.typography.bodyLarge) }

            is UiState.RetryableError -> Column(
                Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(state.error, style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = onRetry, modifier = Modifier.padding(top = 12.dp)) {
                    Text("重试")
                }
            }

            is UiState.Data<*> -> {
                val data = state.value as ConversationData
                LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(data.bubbles, key = { i, b -> "${b.id}_$i" }) { _, b ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = if (b.me) Arrangement.End else Arrangement.Start,
                    ) {
                        if (!b.me && peerUid > 0) {
                            io.github.deserthouse.sdgun.core.image.UserAvatar(
                                url = null, name = groupName, sizeDp = 32.dp, uid = peerUid,
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Surface(
                            color = if (b.me) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                // A-08：按内容块渲染（文字 / 行内表情图 / 链接 / 图片），不再直接显示 HTML 原文
                                MessageBody(b, onOpenUrl) { viewer = io.github.deserthouse.sdgun.web.GalleryData(listOf(it), 0) }
                                Text(
                                    b.time + if (b.me && synthetic) "（合成）" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            }

            else -> {}
        }
    }
    viewer?.let { g ->
        io.github.deserthouse.sdgun.feature.media.GalleryScreen(data = g, onClose = { viewer = null })
    }
}

/**
 * A-08（批 A1b）：一条消息的内容。接口给的是 HTML 片段——文字、表情小图（img-emoj）、换行、实体、链接、图；
 * 与帖子正文用同一套解析（见 [messageBlocks]）。文字和表情合成一段行内排，链接、图片、附件各自一行。
 */
@Composable
private fun MessageBody(bubble: ChatBubble, onOpenUrl: (String) -> Unit, onOpenImage: (String) -> Unit) {
    val blocks = remember(bubble.id, bubble.text) { messageBlocks(0L, bubble.text) }
    val groups = remember(blocks) { groupInlineBlocks(blocks) }
    if (groups.isEmpty()) {
        // 一个可显示的块都没有（比如只有一个取不到地址的 img）：把去掉标签的原文给出来，不留空气泡
        Text(ProfileRepository.plainExcerpt(bubble.text))
        return
    }
    val radius = RoundedCornerShape(8.dp)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        groups.forEach { part ->
            when (val head = part[0]) {
                is ContentBlock.Text, is ContentBlock.Emotion -> RichText(part)
                is ContentBlock.Link -> MessageLink(head, onOpenUrl)
                is ContentBlock.Image -> RemoteImage(
                    url = head.url,
                    modifier = Modifier.clip(radius).clickable { onOpenImage(head.url) },
                    shape = radius,
                    contentDescription = "消息图片",
                    maxEdge = 480,
                ) {
                    // 取到图之前先占一块，气泡不会在图到了之后突然变高
                    Box(Modifier.width(200.dp).height(140.dp).background(MaterialTheme.colorScheme.surfaceVariant))
                }
                is ContentBlock.Attachment -> TextButton(onClick = { onOpenUrl(head.url) }) {
                    Text("附件：${head.name}", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                is ContentBlock.Video -> TextButton(onClick = { onOpenUrl(head.url) }) {
                    Text("视频", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** 消息里的链接：带下划线，点了走页面的 onOpenUrl（站内进壳内浏览，不交给系统直接开浏览器） */
@Composable
private fun MessageLink(link: ContentBlock.Link, onOpenUrl: (String) -> Unit) {
    val color = LocalContentColor.current
    Text(
        text = buildAnnotatedString {
            withLink(
                LinkAnnotation.Clickable(
                    tag = "message_link",
                    styles = TextLinkStyles(
                        style = SpanStyle(color = color, textDecoration = TextDecoration.Underline),
                    ),
                ) { onOpenUrl(link.url) },
            ) { append(link.text.ifBlank { link.url }) }
        },
        style = MaterialTheme.typography.bodyMedium,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationPage(
    state: UiState<NotifyData>,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpenLink: ((String) -> Unit)? = null,
    /** X1-1：分类 chips（code=at/focus/applaud/comment，jadx 实证） */
    categories: List<Pair<String, String>> = emptyList(),
    selectedCategory: String? = null,
    onCategorySelect: ((String?) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    // 通知权限的横幅只在调试包里出（2026-12-10，独立复审 R7-27）：应用没有推送通道，也从不申请这个权限，
    // 正式包里那句「通知权限未开启，无法接收新消息提醒」是在为一个用不到的权限做引导（设置页自己写着收不到离线通知）。
    // 调试包有本地投递的验证通道（MainActivity 里的 debug 投递、av11 的 C 段），横幅留给它。
    val granted = androidx.core.content.ContextCompat.checkSelfPermission(
        ctx, Manifest.permission.POST_NOTIFICATIONS,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("通知中心") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (io.github.deserthouse.sdgun.BuildConfig.DEBUG && !granted) {
                // F21 权限拒绝态：可辨、可恢复（系统设置入口），不静默
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "通知权限未开启，无法接收新消息提醒",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        TextButton(onClick = {
                            ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .setData(Uri.parse("package:" + ctx.packageName)))
                        }) { Text("去系统设置开启") }
                    }
                }
            }
            // X1-1：分类 chips（code=at/focus/applaud/comment）
            if (categories.isNotEmpty() && onCategorySelect != null) {
                androidx.compose.foundation.lazy.LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(
                        listOf("" to "全部") + categories,
                        key = { "nc_${it.first}" },
                    ) { (code, label) ->
                        FilterChip(
                            selected = selectedCategory == (if (code == "") null else code),
                            onClick = { onCategorySelect(if (code == "") null else code) },
                            label = { Text(label) },
                        )
                    }
                }
            }
            // 列表留在这一列里（权限横幅、分类条之下，并且吃 Scaffold 的内边距）。2026-11-30 装机实测：
            // 此前列表落在了列外面、从屏幕顶端画起——头两行被顶栏盖住，看着像凭空少了两条
            when (state) {
                is UiState.InitialLoading -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) { Text("加载中…", style = MaterialTheme.typography.bodyLarge) }

                is UiState.Empty -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) { Text(state.message ?: "暂无通知", style = MaterialTheme.typography.bodyLarge) }

                is UiState.RetryableError -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(state.error, style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = onRetry, modifier = Modifier.padding(top = 12.dp)) {
                        Text("重试")
                    }
                }

                is UiState.AuthRequired -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) { Text("登录后可查看通知", style = MaterialTheme.typography.bodyLarge) }

                is UiState.Data<*> -> {
                    val d = state.value as NotifyData
                    // 2026-12-10（R7 的存疑 S9）：两条通知的标题和摘要可以一模一样（同一个人赞了两次、同一条系统通知），
                    // 原来的 key「标题 + 摘要」撞上即崩
                    val keys = io.github.deserthouse.sdgun.core.designsystem.rememberListKeys(d.categories) {
                        it.name + it.summary
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f),      // 占横幅和分类条以下的剩余高度
                        contentPadding = PaddingValues(vertical = 6.dp),
                    ) {
                        itemsIndexed(d.categories, key = { i, _ -> keys[i] }) { _, c ->
                            // R3/A4-4：link 非空=真链行可点外开（合成行 route 空串不可点）
                            ListItem(
                                headlineContent = { Text(c.name) },
                                supportingContent = { Text(c.summary) },
                                modifier = Modifier.fillMaxWidth()
                                    .then(
                                        if (c.route.isNotBlank()) Modifier.clickable { onOpenLink?.invoke(c.route) }
                                        else Modifier,
                                    ),
                            )
                        }
                    }
                }

                else -> {}
            }
        }
        }
    }
