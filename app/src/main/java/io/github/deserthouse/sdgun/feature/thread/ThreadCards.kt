package io.github.deserthouse.sdgun.feature.thread

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import io.github.deserthouse.sdgun.core.model.MutationState
import io.github.deserthouse.sdgun.core.model.WriteUi
import io.github.deserthouse.sdgun.core.model.WriteUiPhase
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 头像：有真图画真图，没有画首字母圆标（A-01：此前这里只有首字母、根本不取头像；规则与加载在 core.image）。
 * modifier 给调用方加点击等语义。
 */
@Composable
fun AvatarPlaceholder(url: String?, name: String?, sizeDp: Dp, uid: Long = 0, modifier: Modifier = Modifier) =
    io.github.deserthouse.sdgun.core.image.UserAvatar(url, name, sizeDp, uid, modifier)

/**
 * A-8（AD09）：把一个子项的宽度上限压到所在行剩余宽度的 [fraction]（配合 maxLines=1 + 省略号）。
 * 行里不带 weight 的子项是按顺序量的：名字一长，后面的「楼主」、楼层号就被挤出屏幕；
 * 压住名字的上限后，其余各项保得住，楼层号始终在行尾。
 */
private fun Modifier.capWidth(fraction: Float): Modifier = this.then(
    Modifier.layout { measurable, constraints ->
        val capped = constraints.copy(maxWidth = (constraints.maxWidth * fraction).toInt().coerceAtLeast(0))
        val p = measurable.measure(capped)
        layout(p.width, p.height) { p.placeRelative(0, 0) }
    },
)

/** 内容块渲染（A70-04 + AF29-04）：文本/图片/视频/附件/链接；
 * 视频与附件真实可点击（onOpenUrl 外开），链接文本可点。 */
@Composable
fun BlockView(
    block: ContentBlock,
    group: List<String>,
    onOpenImage: (List<String>, Int) -> Unit,
    onOpenUrl: (String) -> Unit = {},
    /** A1-3：附件下载（DownloadManager+WebView Cookie；默认空实现保旧调用点） */
    onDownloadAttachment: (String, String) -> Unit = { _, _ -> },
) {
    when (block) {
        is ContentBlock.Text -> Text(
            block.text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )

        // 单独出现的表情块（正常渲染路径里它和前后文字合成了一个段落，见 RichParagraph）
        is ContentBlock.Emotion -> RichParagraph(listOf(block))

        is ContentBlock.Image -> PostImage(block.url) {
            onOpenImage(group, group.indexOf(block.url).coerceAtLeast(0))
        }

        is ContentBlock.Video -> {
            // A3-5/X5-3：视频内嵌播放（Media3）
            var showVideo by androidx.compose.runtime.remember(block.url) {
                androidx.compose.runtime.mutableStateOf(false) }
            if (showVideo) {
                io.github.deserthouse.sdgun.feature.media.VideoPlayerSheet(
                    url = block.url,
                    onDismiss = { showVideo = false },
                )
            }
            TextButton(
                onClick = { showVideo = true },
            modifier = Modifier.padding(horizontal = 12.dp),
        ) {
            Icon(
                androidx.compose.material.icons.Icons.Filled.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text("视频", style = MaterialTheme.typography.labelLarge)
        }
        }  // close Video block wrapper

        is ContentBlock.Attachment -> Row(
            Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A1-3：附件=文件语义，主钮=系统下载器（带 WebView Cookie 供站方附件鉴权）；
            // 「打开」次钮保留浏览器路径（无 Cookie 场景兜底）
            TextButton(onClick = { onDownloadAttachment(block.url, block.name) }) {
                Icon(
                    androidx.compose.material.icons.Icons.Filled.AttachFile,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "附件：${block.name}",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = { onOpenUrl(block.url) }) {
                Text("打开", style = MaterialTheme.typography.labelSmall)
            }
        }

        is ContentBlock.Link -> TextButton(
            onClick = { onOpenUrl(block.url) },
            modifier = Modifier.padding(horizontal = 12.dp),
        ) {
            Text(
                block.text.ifBlank { block.url },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 帖子图片：无图片库依赖的独立解码（Bitmap）；失败给语义占位框（A70-06 图标语义化同源）。
 * 解码协程绑 LaunchedEffect(url)——离开组合即取消（A70-04 离开零迟到写入）。
 */
/**
 * A-2：帖子图片的进程内缓存（按地址）。从资料页返回时帖子页重新组合，图片若重新解码，占位框（3:1）会先撑一下、
 * 再换成真比例——上方的块一变高，恢复出来的滚动位置就对不上。命中缓存时第一次组合就是真尺寸。
 * 上限 32 MB（解码时长边不超过 2048，一张通常 3 ~ 6 MB）。
 */
private object PostImageCache {
    private val cache = object : android.util.LruCache<String, android.graphics.Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int = value.byteCount
    }

    fun get(url: String): android.graphics.Bitmap? = cache.get(url)

    fun put(url: String, bmp: android.graphics.Bitmap) {
        cache.put(url, bmp)
    }

    fun evictAll() = cache.evictAll()
}

/** 批 A2 / A-13：「清除缓存」时清空帖子图片的内存缓存（只丢引用、不 recycle） */
internal fun clearPostImageCache() = PostImageCache.evictAll()

@Composable
fun PostImage(url: String, onClick: () -> Unit) {
    var bitmap by remember(url) { mutableStateOf(PostImageCache.get(url)) }
    var failed by remember(url) { mutableStateOf(false) }
    // A-4（AD04）：失败时说清楚原因（HTTP 状态码 / 明文被拦 / 超时……），不再只有一句「加载失败」
    var failReason by remember(url) { mutableStateOf("") }
    // B0-3（V3）：失败可重试——attempt 进 key 触发重载（A-R2「坏图可重试占位」兑现）
    var attempt by remember(url) { mutableIntStateOf(0) }

    LaunchedEffect(url, attempt) {
        if (bitmap != null) return@LaunchedEffect          // 缓存里有：不重新取
        val (decoded, reason) = withContext(Dispatchers.IO) {
            try {
                // 跳转自己跟（站点会把一部分 https 图片地址 302 到明文，内置的跟法会被应用自己拦掉；见 SdImages.openImageConnection）
                val conn = io.github.deserthouse.sdgun.core.image.SdImages.openImageConnection(url, 10000, 15000, null)
                try {
                    val code = conn.responseCode
                    if (code >= 400) {
                        null to "图床返回 $code（图片可能已被删除）"
                    } else {
                        // A24-05：两段有界解码——先读字节+bounds，按采样率降解码内存
                        val bytes = conn.inputStream.use { it.readBytes() }
                        val bounds = android.graphics.BitmapFactory.Options().apply {
                            inJustDecodeBounds = true
                        }
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        val sample = sampleSize(bounds.outWidth, bounds.outHeight, 2048)
                        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) to null
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                android.util.Log.w("PostImage", "fetch fail: $url -> ${e.javaClass.simpleName}: ${e.message}")
                null to imageFailReason(e)
            }
        }
        bitmap = decoded
        failReason = reason ?: ""
        if (decoded == null) failed = true else PostImageCache.put(url, decoded)
    }

    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        val placeholder = Modifier
            .fillMaxWidth()
            .aspectRatio(3f)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
        when {
            bmp != null -> Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "帖子图片",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    // A24-05 修正：Compose aspectRatio=宽/高（此前传高/宽=比例反转）
                    .aspectRatio((bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(1f / 3f, 3f))
                    .clickable(onClick = onClick),
            )
            failed -> Box(placeholder, contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "图片加载失败",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (failReason.isNotEmpty()) {
                        Text(
                            failReason,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                    }
                    TextButton(onClick = {
                        failed = false
                        attempt++
                    }) { Text("重试") }
                }
            }
            else -> Box(placeholder, contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        }
    }
}

/** A-4（AD04）：图片取不到时给用户看得懂的原因。纯函数，JVM 可测。 */
fun imageFailReason(e: Throwable): String {
    val msg = e.message.orEmpty()
    return when {
        e is java.net.SocketTimeoutException -> "连接图床超时"
        e is java.net.UnknownHostException -> "找不到图床"
        // 系统的明文限制（Android 9+ 默认禁止 http）：没验证过支持 HTTPS 的主机仍是明文地址，会被这样拦下
        msg.contains("CLEARTEXT", ignoreCase = true) || msg.contains("Cleartext", ignoreCase = true) ->
            "这张图是不安全的明文地址，系统已拦截"
        e is javax.net.ssl.SSLException -> "安全连接失败"
        msg.contains("403", ignoreCase = true) -> "图床拒绝访问（403）"
        msg.contains("404", ignoreCase = true) -> "图片可能已被删除（404）"
        else -> "网络错误，可重试"
    }
}

/** A24-05：按最长边目标值的采样率计算（纯函数，JVM 可测）——始终 ≥1。 */
fun sampleSize(width: Int, height: Int, maxEdge: Int): Int {
    val longest = maxOf(width, height)
    if (longest <= 0 || maxEdge <= 0) return 1
    var sample = 1
    while (longest / (sample * 2) >= maxEdge) sample *= 2
    return sample
}

/** 行内表情的编号：按块的 key（同一段里每个表情各不相同），地址按它交给画图的那一层 */
private fun emotionSlot(p: ContentBlock.Emotion): String = "emotion:${p.key}"

/**
 * A0-5：一个段落——文字按原样，表情嵌在它出现的位置上，大小跟着正文字号走（1.4 倍行高方块，裁切显示）。
 * 表情图走统一的小图加载器；取不到时留同尺寸的空白，不把文字挤乱。
 * 帖子里的段落带页边距；[RichText] 是不带边距的那一层（A-08 的私信气泡也用它）。
 * 文字里给表情占位的替身写「[表情]」——读屏读的是它，不是图片地址（2026-12-05 上机：界面树里念的是一串地址）。
 */
@Composable
fun RichParagraph(part: List<ContentBlock>, modifier: Modifier = Modifier) =
    RichText(part, modifier.padding(horizontal = 16.dp, vertical = 4.dp))

@Composable
fun RichText(
    part: List<ContentBlock>,
    modifier: Modifier = Modifier,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium,
) {
    val emotions = part.filterIsInstance<ContentBlock.Emotion>()
    val annotated = remember(part) {
        buildAnnotatedString {
            part.forEach { p ->
                when (p) {
                    is ContentBlock.Text -> append(p.text)
                    is ContentBlock.Emotion -> appendInlineContent(emotionSlot(p), "[表情]")
                    else -> {}
                }
            }
        }
    }
    // 表情的大小跟着正文字号走（占位的宽高要用文字单位；画图时再换成 dp）
    val sizeEm: androidx.compose.ui.unit.TextUnit = style.fontSize * 1.4f
    val sizeDp = with(androidx.compose.ui.platform.LocalDensity.current) { sizeEm.toDp() }
    Text(
        text = annotated,
        style = style,
        modifier = modifier,
        inlineContent = emotions.associate { p ->
            emotionSlot(p) to androidx.compose.foundation.text.InlineTextContent(
                androidx.compose.ui.text.Placeholder(sizeEm, sizeEm, androidx.compose.ui.text.PlaceholderVerticalAlign.TextCenter),
            ) {
                io.github.deserthouse.sdgun.core.image.RemoteImage(
                    url = p.url,
                    modifier = Modifier.size(sizeDp),
                    shape = androidx.compose.ui.graphics.RectangleShape,
                    contentDescription = "表情",
                    maxEdge = 128,
                ) {}
            }
        },
    )
}

/** 楼层卡（A70-04 块化）：楼层号+作者+内容块（图文交错）+时间/赞（G4 点赞按钮化）。 */
@Composable
fun FloorCard(
    floor: ThreadRepository.Floor,
    applaudState: WriteUi,
    applauded: Boolean,
    onApplaud: (Long) -> Unit,
    onOpenImage: (List<String>, Int) -> Unit,
    onOpenUrl: (String) -> Unit = {},
    onDownloadAttachment: (String, String) -> Unit = { _, _ -> },
    onLocateQuote: (Long) -> Unit = {},
    onReplyToQuote: (Long) -> Unit = {},
    /** A-2（AD02）：点头像或名字，进这位作者的资料页（带作者编号） */
    onOpenUser: (Long) -> Unit = {},
) {
    val blocks = remember(floor.pid, floor.contentHtml) {
        parseContentBlocks(floor.pid, floor.contentHtml)
    }
    val group = remember(blocks) { imageUrls(blocks) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // A-2（AD02）：头像和名字都能点，进作者的资料页；没有作者编号的（匿名）不可点
            val uid = floor.authorId ?: 0L
            AvatarPlaceholder(
                floor.avatarUrl, floor.authorName, 28.dp, uid,
                modifier = Modifier.clickable(enabled = uid > 0) { onOpenUser(uid) },
            )
            Spacer(Modifier.width(6.dp))
            Text(
                floor.authorName ?: "匿名",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                // A-8（AD09）：名字过长时省略，不换行、不把后面的项挤走（最多占剩余宽度的六成）
                modifier = Modifier
                    .capWidth(0.6f)
                    .clickable(enabled = uid > 0) { onOpenUser(uid) },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // X1-2（A1104-F09）：勋章/认证/用户组小图标+IP 属地（supplemental_surface）
            floor.medalUrl?.let { FloorBadgeIcon(it, "勋章") }
            floor.certUrl?.let { FloorBadgeIcon(it, "认证") }
            floor.groupIcoUrl?.let { FloorBadgeIcon(it, "用户组") }
            floor.ipLocation?.let {
                Text(
                    "IP属地 $it",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (floor.isPublisher) {
                Spacer(Modifier.width(6.dp))
                Text(
                    "楼主",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                "${floor.floor} 楼",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        // R6+S07：引用块整块点击=定位被引楼层；「引用回复」显式小钮=写表单动作（两语义分离）
        floor.quoteAuthor?.let { qa ->
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(8.dp)
                    .let { m ->
                        if (floor.quotedPid != null) m.clickable { onLocateQuote(floor.quotedPid) } else m
                    },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(qa, style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f))
                    if (floor.quotedPid != null) {
                        TextButton(
                            onClick = { onReplyToQuote(floor.quotedPid) },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(24.dp),
                        ) {
                            Text("引用回复", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                floor.quoteText?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        // A0-5：文字与表情合成段落行内排，其余块各自渲染
        groupInlineBlocks(blocks).forEach { part ->
            if (part[0] is ContentBlock.Text || part[0] is ContentBlock.Emotion) {
                RichParagraph(part)
            } else {
                BlockView(part[0], group, onOpenImage, onOpenUrl, onDownloadAttachment)
            }
        }
        Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            floor.createTime?.let {
                Text(
                    io.github.deserthouse.sdgun.data.repository.BoardListRepository
                        .relativeTime(it),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.weight(1f))
            // G4 点赞：乐观 +1（失败/待确认回退由路由层管理 applaudedIds）
            val count = floor.applaudCount?.let { if (applauded) it + 1 else it }
            // R5（SdEmphasizedSpring 消费）：点赞翻转触发 scale 弹跳（M3E expressive）
            val applaudScale by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (applauded) 1f else 0.92f,
                animationSpec = io.github.deserthouse.sdgun.core.designsystem.SdEmphasizedSpring,
                label = "applaudScale",
            )
            TextButton(
                onClick = { onApplaud(floor.pid) },
                // Q2 toggle：已赞（Done）再点=取消赞——仅 Pending 在途禁点（S03 禁重复）；
                // 路由层按 applaudedIds 归属分流 Add/Cancel（WriteOps.decideApplaud）
                enabled = applaudState.phase != WriteUiPhase.Pending,
                modifier = Modifier.scale(applaudScale),
            ) {
                Text(
                    when (applaudState.phase) {
                        WriteUiPhase.Pending -> "…"
                        WriteUiPhase.Done -> if (applauded) "已赞 ${count ?: ""} · 取消".trim() else "赞 ${count ?: ""}".trim()
                        WriteUiPhase.Failed -> "赞失败"
                        WriteUiPhase.Verify -> "待核对"
                        WriteUiPhase.Idle -> "赞 ${count ?: ""}".trim()
                    },
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        HorizontalDivider(
            Modifier.padding(top = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

/** X1-2：楼层元信息小图标（有界解码，14dp 高，失败静默） */
@Composable
fun FloorBadgeIcon(url: String, desc: String) {
    var bitmap by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<android.graphics.Bitmap?>(null)
    }
    androidx.compose.runtime.LaunchedEffect(url) {
        bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 12000
                try {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                null
            }
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        androidx.compose.foundation.Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = desc,
            modifier = Modifier.height(14.dp),
        )
    }
}
