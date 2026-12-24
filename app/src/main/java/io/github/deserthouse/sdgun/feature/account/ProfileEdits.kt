package io.github.deserthouse.sdgun.feature.account

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.image.ImageResize
import io.github.deserthouse.sdgun.core.model.MutationResult
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * A-11（批 A1b）：「我的」页上的两处修改——签名、头像。
 * 请求本身在 [ProfileRepository.ProfileWriter]（真实 / 调试包假服务）；这里只管结果怎么落到页面上。
 */
sealed interface EditOutcome {
    data object Done : EditOutcome
    data class AvatarDone(val head: String?, val effective: Boolean) : EditOutcome
    data class Refused(val reason: String) : EditOutcome
    data object Unknown : EditOutcome
}

/** 写操作的结果 → 页面上的处理（纯函数，JVM 可测）。服务端说成了但应答形态不认识 = 结果未知 */
fun signOutcomeOf(r: MutationResult): EditOutcome = when (r) {
    is MutationResult.Confirmed -> EditOutcome.Done
    is MutationResult.Rejected -> EditOutcome.Refused(r.msg.ifBlank { "服务端拒绝（${r.code}）" })
    MutationResult.OutcomeUnknown -> EditOutcome.Unknown
}

fun avatarOutcomeOf(r: MutationResult): EditOutcome = when (r) {
    is MutationResult.Confirmed -> {
        val change = ProfileRepository.parseAvatarChange(r.payload)
        if (change == null) EditOutcome.Unknown
        else EditOutcome.AvatarDone(change.head, change.effective)
    }
    is MutationResult.Rejected -> EditOutcome.Refused(r.msg.ifBlank { "服务端拒绝（${r.code}）" })
    MutationResult.OutcomeUnknown -> EditOutcome.Unknown
}

/** 页面上给用户看的那一句（纯函数，JVM 可测）。结果未知时不自动重发——重新读资料，以读到的为准 */
fun signNotice(o: EditOutcome): String? = when (o) {
    EditOutcome.Done -> "签名已修改"
    is EditOutcome.Refused -> "签名没有改成：${o.reason}"
    EditOutcome.Unknown -> "没能确认签名是否已保存，已重新读取资料，以当前显示的为准"
    is EditOutcome.AvatarDone -> null
}

fun avatarNotice(o: EditOutcome): String? = when (o) {
    is EditOutcome.AvatarDone ->
        if (o.effective) "头像已更新" else "头像已提交，审核通过后才会显示"
    is EditOutcome.Refused -> "头像没有换成：${o.reason}"
    EditOutcome.Unknown -> "没能确认头像是否已更换，已重新读取资料，以当前显示的为准"
    EditOutcome.Done -> null
}

class ProfileEdits(private val writer: ProfileRepository.ProfileWriter) {
    suspend fun saveSign(token: String, uid: Long, sign: String): EditOutcome =
        signOutcomeOf(writer.updateSign(token, uid, sign))

    suspend fun changeAvatar(token: String, uid: Long, image: ByteArray, mime: String): EditOutcome =
        avatarOutcomeOf(writer.changeAvatar(token, uid, image, mime))
}

/** 签名的长度上限（防手滑；服务端自己的上限以它的拒绝理由为准） */
const val SIGN_MAX_CHARS = 200

/** 修改签名（官方 SimpleEditActivity 的口径：标题「修改签名」，空的不收） */
@Composable
fun SignEditDialog(
    initial: String,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("修改签名") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.length <= SIGN_MAX_CHARS) text = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                minLines = 2,
                maxLines = 4,
                isError = error != null,
                supportingText = { error?.let { Text(it) } },
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(text) },
                enabled = !busy && text.isNotBlank() && text != initial,
            ) { Text(if (busy) "提交中…" else "保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}

/** 换头像前的确认：先看裁出来是什么样，再决定传不传。
 *  批 V2（审查报告 §三十四 34.3 A8）：左边是现在的头像、右边是要换上去的那张，并排两张（各 72 dp），看得出换成什么样 */
@Composable
fun AvatarConfirmDialog(
    preview: ImageBitmap?,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    /** 现在的头像：地址与名字（取不到图时画名字首字）。不给就只画要换的那张 */
    currentUrl: String? = null,
    currentName: String? = null,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("更换头像") },
        text = {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val p = preview
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        io.github.deserthouse.sdgun.core.image.UserAvatar(
                            url = currentUrl, name = currentName ?: "当前头像", sizeDp = 72.dp, uid = 0L,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text("当前", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Icon(
                        androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (p != null) {
                            Image(
                                bitmap = p,
                                contentDescription = "新头像预览",
                                modifier = Modifier.size(72.dp).clip(CircleShape),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("更换后", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    "上传后，帖子里、回复里和私信里显示的头像都会换成这一张。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !busy && preview != null) {
                Text(if (busy) "上传中…" else "上传")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}

/**
 * 选头像用的系统相册。返回「去选」的函数；选完的图已经做成头像（见 [AvatarPrepare]），经 [onReady] 交给调用方确认。
 * 读不出来（文件损坏、不是图）经 [onError] 说明，不弹确认框。
 */
@Composable
fun rememberAvatarPicker(onReady: (ByteArray) -> Unit, onError: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val made = withContext(Dispatchers.Default) {
                AvatarPrepare.prepare { context.contentResolver.openInputStream(uri) }
            }
            if (made != null) onReady(made) else onError("这张图片读不出来，换一张试试")
        }
    }
    return {
        launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
}

/** 把一张图解码成头像预览（只给确认框用；解不出来就是没有预览） */
fun avatarPreview(jpeg: ByteArray): ImageBitmap? =
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.asImageBitmap()

/**
 * 把选中的图做成要上传的头像：按拍摄方向转正 → 取中间的正方形 → 最长边 512 → JPEG（缩图本体在 [ImageResize]）。
 * 官方客户端是先让用户拖裁剪框，再压成不超过 400 像素见方、质量 30 的 JPEG（PhotoUtil.onPhotoZoom(200, 200, 30)）；
 * 这里不做裁剪框，固定取中间一块——确认框里看到的就是要上传的那张。
 * [open] 每次给一个新的流（要读三遍：尺寸、拍摄方向、像素）。
 */
object AvatarPrepare {
    const val EDGE = 512
    const val MAX_BYTES = 300 * 1024

    fun prepare(open: () -> InputStream?): ByteArray? {
        val made = ImageResize.jpeg(open, maxEdge = EDGE, maxBytes = MAX_BYTES, square = true) ?: return null
        android.util.Log.i("SdAvatar", "prepared ${made.width}x${made.height} ${made.bytes.size} bytes")
        return made.bytes
    }
}
