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

    fun syncState() {
        phase = videoPhase(player.playbackState, player.playWhenReady, hadError)
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) { syncState() }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { syncState() }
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
                modifier = Modifier.fillMaxWidth().height(240.dp),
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
                VideoPhase.FAILED -> Button(
                    onClick = { attempt++ },
                    modifier = Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 8.dp),
                ) { Text("重试播放") }
                VideoPhase.ENDED -> TextButton(
                    onClick = { attempt++ },
                    modifier = Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 8.dp),
                ) { Text("重播") }
                else -> {}
            }
        }
    }
}
