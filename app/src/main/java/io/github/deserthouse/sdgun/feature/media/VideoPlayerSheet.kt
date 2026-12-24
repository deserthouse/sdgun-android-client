package io.github.deserthouse.sdgun.feature.media

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/**
 * A3-5/X5-3：视频内嵌播放器（Media3 progressive 流）。
 * 协议守卫：仅 http/https；生命周期安全（离页 release）。
 * A-6（AD07）：订阅播放状态——准备中 / 缓冲 / 播放 / 暂停 / 播完 / 失败各有提示；失败可重试，播完可重播；
 * 关闭弹层时释放播放器和监听（离页声音即停）。此前不管出错还是播完都写着「视频播放中」。
 */

/** A-6：播放器处于哪个阶段（给界面那一行提示用） */
enum class VideoPhase { PREPARING, BUFFERING, PLAYING, PAUSED, ENDED, FAILED }

/**
 * A-6：播放器原始状态 → 阶段。纯函数，JVM 可测。
 * @param playbackState Player.STATE_*（IDLE / BUFFERING / READY / ENDED）
 * @param failed 是否已经收到播放错误（IDLE 可能是还没开始，也可能是出错了）
 */
fun videoPhase(playbackState: Int, playWhenReady: Boolean, failed: Boolean): VideoPhase = when {
    failed -> VideoPhase.FAILED
    playbackState == Player.STATE_ENDED -> VideoPhase.ENDED
    playbackState == Player.STATE_BUFFERING -> if (playWhenReady) VideoPhase.BUFFERING else VideoPhase.PAUSED
    playbackState == Player.STATE_READY -> if (playWhenReady) VideoPhase.PLAYING else VideoPhase.PAUSED
    else -> VideoPhase.PREPARING
}

/** A-6：出错原因说成人话。纯函数，JVM 可测。 */
fun videoErrorText(errorCodeName: String?, message: String?): String {
    val name = errorCodeName.orEmpty().uppercase()
    val msg = message.orEmpty()
    val networkTrouble = name.contains("NETWORK") || name.contains("TIMEOUT") || name.contains("CONNECTION") ||
        msg.contains("timeout", ignoreCase = true) || msg.contains("timed out", ignoreCase = true) ||
        msg.contains("SocketTimeoutException", ignoreCase = true) ||
        msg.contains("Unable to connect", ignoreCase = true) || msg.contains("UnknownHost", ignoreCase = true)
    return when {
        name.contains("FILE_NOT_FOUND") || name.contains("UNRECOGNIZED") || name.contains("PARSING") ||
            name.contains("MALFORMED") || name.contains("UNSUPPORTED") || name.contains("IO_BAD_HTTP") ||
            msg.contains("UnrecognizedInputFormatException", ignoreCase = true) ->
            "视频文件不存在、已损坏或格式不支持"
        networkTrouble -> "网络连接失败，请检查网络后重试"
        else -> "无法播放这个视频"
    }
}

/** A-6：界面那一行提示。纯函数，JVM 可测。 */
fun videoStatusText(phase: VideoPhase, errorCodeName: String? = null, message: String? = null): String = when (phase) {
    VideoPhase.PREPARING -> "正在准备…"
    VideoPhase.BUFFERING -> "缓冲中…"
    VideoPhase.PLAYING -> "播放中"
    VideoPhase.PAUSED -> "已暂停"
    VideoPhase.ENDED -> "已播完"
    VideoPhase.FAILED -> "播放失败：${videoErrorText(errorCodeName, message)}"
}

/** 播放器的高：没拿到视频的宽高比、或者比值不成立（0、负、NaN）时用这个 */
const val VIDEO_HEIGHT_DEFAULT_DP = 240f
const val VIDEO_HEIGHT_MIN_DP = 160f
const val VIDEO_HEIGHT_MAX_DP = 420f

/**
 * 播放器的高（纯函数，JVM 可测；批 V2，审查报告 §三十四 34.3 A7）：拿到视频的宽高比之后按宽算高，限在 160 ~ 420 dp；
 * 没拿到之前 240（原来写死 240——竖屏的视频只占中间一条，超宽的上下留一大块黑）。
 * [aspect] 是宽 ∶ 高（16 ∶ 9 是 16f / 9f）。
 */
fun playerHeight(widthDp: Float, aspect: Float?): Float {
    if (aspect == null || aspect.isNaN() || aspect <= 0f || widthDp <= 0f) return VIDEO_HEIGHT_DEFAULT_DP
    return (widthDp / aspect).coerceIn(VIDEO_HEIGHT_MIN_DP, VIDEO_HEIGHT_MAX_DP)
}

/**
 * 播放器报的视频尺寸 → 宽高比（纯函数，JVM 可测）：转了 90° / 270° 的宽高对调，像素不是正方形的按像素比折算。
 * 宽高任一为 0（还没报尺寸）回空
 */
fun videoAspect(width: Int, height: Int, rotationDegrees: Int, pixelWidthHeightRatio: Float): Float? {
    if (width <= 0 || height <= 0) return null
    val swapped = rotationDegrees == 90 || rotationDegrees == 270
    val ratio = if (pixelWidthHeightRatio.isNaN() || pixelWidthHeightRatio <= 0f) 1f else pixelWidthHeightRatio
    val w = (if (swapped) height else width) * ratio
    val h = (if (swapped) width else height).toFloat()
    return (w / h).takeIf { it > 0f && !it.isNaN() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoPlayerSheet(
    url: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    var phase by remember { mutableStateOf(VideoPhase.PREPARING) }
    var errorCodeName by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    // 出过错这件事要记成状态：播放器报错之后还会紧跟一个「回到空闲」的状态回调，
    // 那个回调若按「没出过错」去算，会把「播放失败」又写回「正在准备」（2026-11-30 断网装机实测）
    var hadError by remember { mutableStateOf(false) }
    // 重试 / 重播：换一次 attempt，重新装载同一个地址
    var attempt by remember { mutableIntStateOf(0) }
    // 批 V2（A7）：视频的宽高比（宽 ∶ 高），播放器报了视频尺寸才有；按它算高
    var aspect by remember { mutableStateOf<Float?>(null) }
    // 出错的原始错误码与信息收在「详情」里（状态行只写人话）
    var detailOpen by remember { mutableStateOf(false) }

    fun syncState() {
        phase = videoPhase(player.playbackState, player.playWhenReady, hadError)
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) { syncState() }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { syncState() }
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                aspect = videoAspect(videoSize.width, videoSize.height, videoSize.unappliedRotationDegrees, videoSize.pixelWidthHeightRatio)
            }
            override fun onPlayerError(error: PlaybackException) {
                errorCodeName = error.errorCodeName
                errorMessage = error.message
                hadError = true
                phase = VideoPhase.FAILED
            }
        }
        player.addListener(listener)
        onDispose {
            // 关闭弹层或离开页面：先摘监听再释放，声音随即停止
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player, attempt) {
        if (attempt > 0) {
            errorCodeName = null
            errorMessage = null
            hadError = false
            phase = VideoPhase.PREPARING
        }
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        player.playWhenReady = true
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        // 宽屏上面板不满屏（M3 限制了面板的最大宽度）：按面板实际的宽算高
        androidx.compose.foundation.layout.BoxWithConstraints {
        val playerHeightDp = playerHeight(maxWidth.value, aspect)
        androidx.compose.foundation.layout.Column {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        useController = true
                        // A-6：错误只在下面那一行提示一次，播放器自己不再叠一层（media3 1.4.1：把错误信息提供者置空）
                        setErrorMessageProvider(null)
                    }
                },
                modifier = Modifier.fillMaxWidth().height(playerHeightDp.dp),
            )
            // 左右各留 16 dp、文字在这一行里竖直居中（2026-12-12：原来贴着屏幕左边，读 2.6.2 的证据截图时看到的）。
            // 批 V1-b（审查报告 §二十八.4 第 8 条）：高度从「固定 32 dp」改成「至少 32 dp」——阅读字号放大到 140% 时
            // 这一行字比 32 dp 高，固定的框会把上下裁掉
            Text(
                videoStatusText(phase, errorCodeName, errorMessage),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 32.dp)
                    .padding(horizontal = 16.dp)
                    .padding(vertical = 4.dp)
                    .wrapContentHeight(Alignment.CenterVertically),
            )
            when (phase) {
                // 批 V1-b：失败时只留一个主要动作——实心的「重试播放」。原来是和「重播」同款的小字「重试」，
                // 和上面的失败原因挤在一起，分不出哪一个是该点的
                VideoPhase.FAILED -> androidx.compose.foundation.layout.Row(
                    Modifier.fillMaxWidth().padding(end = 12.dp, bottom = 8.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
                ) {
                    // 批 V2（A7）：错误码与原始信息收在「详情」里，点开才看
                    androidx.compose.material3.TextButton(onClick = { detailOpen = !detailOpen }) {
                        Text(if (detailOpen) "收起详情" else "详情")
                    }
                    Button(onClick = { attempt++ }, modifier = Modifier.padding(start = 4.dp)) { Text("重试播放") }
                }
                VideoPhase.ENDED -> TextButton(
                    onClick = { attempt++ },
                    modifier = Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 8.dp),
                ) { Text("重播") }
                else -> {}
            }
            if (detailOpen && phase == VideoPhase.FAILED) {
                Text(
                    listOfNotNull(errorCodeName, errorMessage).joinToString("\n"),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
                )
            }
        }
        }
    }
}
