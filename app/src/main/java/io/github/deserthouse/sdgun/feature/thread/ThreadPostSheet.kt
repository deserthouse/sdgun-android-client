package io.github.deserthouse.sdgun.feature.thread

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.image.ResizedImage
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.core.model.MutationState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * 发帖表单（threadAdd）与附件上传队列（批 A1b / A-12 重做上传链）。
 *
 * 发出去的 content 是「内容块」的 JSON（见 [PostContent]），图片、视频靠附件编号引用；
 * 附件编号由七牛三步上传换来（见 [QiniuUploader]）。真实上传与发帖不用真实账号测（写面只做不测），
 * 装机走查走调试包的假传输（[FakeUploadTransport]）。
 */

data class ThreadPostForm(
    val title: String,
    val content: String,
    val fid: Long,
    val circleId: Long,
    /** 分类 id（threadAddColumnInfoV2 的 types；null=未选 / 板块没有分类） */
    val typeId: Int? = null,
    /** @ 到的用户编号（官方 users 参数；只带真的 @ 了的人） */
    val userIds: List<Long> = emptyList(),
) {
    fun validate(): String? = when {
        title.isBlank() -> "请填写标题"
        content.isBlank() -> "请填写正文"
        fid <= 0 -> "缺少板块参数"
        circleId <= 0 -> "缺少板块参数"
        else -> null
    }

    /** THREAD_POST 表单（官方 toPost 同构：title/content/fid/circle_id，选了分类才带 type_id，@ 了人才带 users） */
    fun toParams(): Map<String, String> {
        val m = mutableMapOf(
            "title" to title.trim(),
            "content" to content,
            "fid" to fid.toString(),
            "circle_id" to circleId.toString(),
        )
        if (typeId != null) m["type_id"] = typeId.toString()
        if (userIds.any { it > 0 }) m["users"] = PostContent.usersParam(userIds)
        return m
    }
}

/** 上传任务：图片或视频 */
enum class UploadKind { IMAGE, VIDEO }

data class UploadTaskItem(
    val uuid: String,
    val name: String,
    val state: UploadState,
    val message: String? = null,
    val url: String? = null,
    /** 内容 Uri（真实传输读取字节用；合成任务为 null） */
    val uri: String? = null,
    /** A-12：图片还是视频 */
    val kind: UploadKind = UploadKind.IMAGE,
    /** A-12：换到的附件编号——发帖正文里引用的就是它（视频任务是 video_aid） */
    val aid: String? = null,
    /** A-12：视频的封面附件编号 pic_aid */
    val thumbAid: String? = null,
) {
    /** 上传完成、编号齐全，可以放进正文 */
    val usable: Boolean
        get() = state == UploadState.UPLOADED && !aid.isNullOrBlank() &&
            (kind == UploadKind.IMAGE || !thumbAid.isNullOrBlank())
}

enum class UploadState { WAITING, RUNNING, UPLOADED, FAILED }

/** 上传结果：成功必须带附件编号（正文靠它引用图片）；[url] 是服务端给的图片地址，视频可以没有 */
sealed class UploadOutcome {
    data class Ok(val url: String? = null, val aid: String? = null, val thumbAid: String? = null) : UploadOutcome()
    data class Fail(val msg: String) : UploadOutcome()
}

/** 传输后端：真实实现=[HttpUploadTransport]（七牛三步），合成走查注入 [FakeUploadTransport]。 */
fun interface UploadTransport {
    suspend fun upload(task: UploadTaskItem, onProgress: (Int) -> Unit): UploadOutcome
}

/** 游客 / 没带登录令牌：诚实失败，不假称可用 */
val HonestUnavailableUpload: UploadTransport = UploadTransport { _, _ ->
    UploadOutcome.Fail("传输后端未就绪（游客态不可上传）")
}

/**
 * 调试包的假传输（零触网）：成功时给一个合成的附件编号，发帖正文里引用的就是它——装机走查能看到完整的块格式。
 * 失败分支给固定的原因，走查「失败 → 重试 / 移除」。
 */
class FakeUploadTransport(private val ok: Boolean = true, private val url: String = "fake://img") : UploadTransport {
    override suspend fun upload(task: UploadTaskItem, onProgress: (Int) -> Unit): UploadOutcome {
        kotlinx.coroutines.delay(150)      // 一点模拟耗时：装机走查能看到「上传中」的状态
        return when {
            !ok -> UploadOutcome.Fail("（合成）上传失败")
            task.kind == UploadKind.VIDEO ->
                UploadOutcome.Ok(url = null, aid = "fake-video-${task.uuid}", thumbAid = "fake-cover-${task.uuid}")
            else -> UploadOutcome.Ok(url = url, aid = "fake-aid-${task.uuid}")
        }
    }
}

/**
 * 用哪个传输（纯函数，JVM 可测）。调试包的假服务模式优先于登录态：合成会话的令牌不能拿去打真实的上传链——
 * 发帖走假网关而上传走真七牛的话，文件会真的传上去，帖子却是假的（2026-12-05 上机前审路由接线时发现：
 * [FakeUploadTransport] 定义了却没接进任何路由）。其次登录=真实上传；游客=诚实不可用。
 * [fail] 只在假服务模式下有意义：让假传输失败——批 A2 ⑥ 的上机验证用它走一遍「上传失败 → 移掉任务 → 提示消失」
 * （假服务模式 = uploadfail 时由路由传入）。
 */
fun uploadTransportFor(
    fakeMode: Boolean,
    authed: Boolean,
    fail: Boolean = false,
    real: () -> UploadTransport,
): UploadTransport = when {
    fakeMode -> FakeUploadTransport(ok = !fail)
    authed -> real()
    else -> HonestUnavailableUpload
}

/**
 * 调试包假服务模式下的栏目夹具（threadAddColumnInfoV2 要登录令牌，合成会话的令牌打不通）：
 * 两个分类且必选，走查「不选分类不能发」；视频规则照本站实测的那一份。circle_id 不在这里，仍取真实的板块树（游客可读）。
 */
val SYNTHETIC_POST_INFO = io.github.deserthouse.sdgun.data.repository.ThreadRepository.PostColumnInfo(
    types = listOf(9001 to "（合成）评测", 9002 to "（合成）求购"),
    typeRequire = true,
    publishTips = "（合成）本版只收成品，请勿发布半成品。",
    video = io.github.deserthouse.sdgun.data.repository.ThreadRepository.VideoRule(open = true, maxSeconds = 15, maxMb = 5),
)

object UploadMultipart {

    /**
     * multipart/form-data 体构造（纯函数，JVM 可测）。改头像（changUserHead）在用：
     * 字段、文件部分的字段名 / 文件名 / MIME 由调用方给。
     */
    fun build(
        boundary: String,
        fields: Map<String, String>,
        fileField: String,
        fileName: String,
        fileBytes: ByteArray,
        fileMime: String,
    ): ByteArray {
        val head = StringBuilder()
        for ((k, v) in fields) {
            head.append("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"").append(k).append("\"\r\n\r\n")
                .append(v).append("\r\n")
        }
        head.append("--").append(boundary).append("\r\n")
            .append("Content-Disposition: form-data; name=\"").append(fileField)
            .append("\"; filename=\"").append(fileName).append("\"\r\n")
            .append("Content-Type: ").append(fileMime).append("\r\n\r\n")
        val headBytes = head.toString().toByteArray(Charsets.UTF_8)
        val tail = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        return headBytes + fileBytes + tail
    }

    /** 按文件名猜 MIME（仅图片族；其余 octet-stream） */
    fun mimeOf(name: String): String = when {
        name.endsWith(".png", true) -> "image/png"
        name.endsWith(".gif", true) -> "image/gif"
        name.endsWith(".webp", true) -> "image/webp"
        name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "image/jpeg"
        else -> "application/octet-stream"
    }
}

/**
 * 真实上传传输：七牛三步（取令牌 → 上传 → 换附件编号，见 [QiniuUploader]）。
 * 图片先压成最长边 1920 的 JPEG（动图不超过 4 MB 的原样上传，保留动画）；视频取一帧做封面，按流分片上传（不整段进内存）。
 * token 是登录令牌（MAGAPPX UA 的第 8 段）；[videoRule] 是站方对视频的限制（threadAddColumnInfoV2 的 video_config）。
 */
class HttpUploadTransport(
    private val context: Context,
    private val token: String,
    private val uploader: QiniuUploader = QiniuUploader.real(),
    private val videoRule: ThreadRepository.VideoRule? = null,
) : UploadTransport {

    override suspend fun upload(task: UploadTaskItem, onProgress: (Int) -> Unit): UploadOutcome {
        if (task.uri.isNullOrBlank()) return UploadOutcome.Fail("任务缺少本地文件引用")
        return withContext(Dispatchers.IO) {
            when (task.kind) {
                UploadKind.IMAGE -> uploadImage(task.uri, onProgress)
                UploadKind.VIDEO -> uploadVideo(task.uri, onProgress)
            }
        }
    }

    private fun open(uri: String) = { context.contentResolver.openInputStream(Uri.parse(uri)) }

    private fun uploadImage(uri: String, onProgress: (Int) -> Unit): UploadOutcome {
        val head = open(uri)()?.use { s -> ByteArray(6).also { buf -> s.read(buf) } }
            ?: return UploadOutcome.Fail("读取本地文件失败")
        val gif = head.size >= 4 && head[0] == 'G'.code.toByte() && head[1] == 'I'.code.toByte() &&
            head[2] == 'F'.code.toByte() && head[3] == '8'.code.toByte()
        val image: ResizedImage
        val mime: String
        val ext: String
        if (gif) {
            // 动图原样上传，保留动画；超过表单上传的上限就不要了（转码会丢动画）
            val raw = open(uri)()?.use { it.readBytes() } ?: return UploadOutcome.Fail("读取本地文件失败")
            if (raw.size > QiniuProtocol.PUT_THRESHOLD) return UploadOutcome.Fail("动图超过 4MB，请换一张或先压缩")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            raw.inputStream().use { BitmapFactory.decodeStream(it, null, bounds) }
            image = ResizedImage(raw, bounds.outWidth, bounds.outHeight)
            mime = "image/gif"
            ext = ".gif"
        } else {
            image = io.github.deserthouse.sdgun.core.image.ImageResize.jpeg(
                open(uri), maxEdge = POST_IMAGE_EDGE, maxBytes = POST_IMAGE_MAX_BYTES,
            ) ?: return UploadOutcome.Fail("这张图读不出来，可能不是图片文件")
            mime = "image/jpeg"
            ext = ".jpg"
        }
        return when (val r = uploader.uploadPictureBlocking(
            token, image.bytes, mime, ext, image.width, image.height, onProgress,
        )) {
            is QiniuUploader.Result.Pic -> UploadOutcome.Ok(url = r.url, aid = r.aid)
            is QiniuUploader.Result.Fail -> UploadOutcome.Fail(r.msg)
            is QiniuUploader.Result.Video -> UploadOutcome.Fail("应答异常，请重试")
        }
    }

    private fun uploadVideo(uri: String, onProgress: (Int) -> Unit): UploadOutcome {
        val body = videoBody(uri) ?: return UploadOutcome.Fail("读取本地视频失败")
        if (body.length > MAX_VIDEO_BYTES) return UploadOutcome.Fail("视频超过 ${MAX_VIDEO_BYTES / 1024 / 1024}MB，请先压缩")
        // 站方的限制在上传之前就说明白，别让人白等一场上传（时长取不到就只看大小）
        videoRuleIssue(videoRule, body.length, durationSeconds(uri))?.let { return UploadOutcome.Fail(it) }
        val cover = VideoThumb.frame(context, uri) ?: return UploadOutcome.Fail("读不出这段视频，请换一段")
        return when (val r = uploader.uploadVideoBlocking(
            token, body, cover.bytes, cover.width, cover.height, onProgress,
        )) {
            is QiniuUploader.Result.Video -> UploadOutcome.Ok(url = null, aid = r.videoAid, thumbAid = r.picAid)
            is QiniuUploader.Result.Fail -> UploadOutcome.Fail(r.msg)
            is QiniuUploader.Result.Pic -> UploadOutcome.Fail("应答异常，请重试")
        }
    }

    /** 视频按流上传：长度先问文件描述符，再问提供方的大小列；都问不到（个别相册）才退回整段读 */
    private fun videoBody(uri: String): UploadBody? {
        val u = Uri.parse(uri)
        fun ask(query: () -> Long?): Long = runCatching(query).getOrNull() ?: -1L
        val fromDescriptor = ask { context.contentResolver.openAssetFileDescriptor(u, "r")?.use { it.length } }
        val length = if (fromDescriptor > 0L) fromDescriptor else ask {
            context.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
        }
        if (length > 0L) {
            return UploadBody(length) {
                context.contentResolver.openInputStream(u) ?: throw java.io.IOException("视频打不开了")
            }
        }
        // 问不到长度：最多只读到兜底上限再多一字（超过就按超限处理，不把更大的文件整个读进内存）
        val cap = MAX_VIDEO_BYTES + 1
        val sink = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        open(uri)()?.use { s ->
            while (total < cap) {
                val n = s.read(buf, 0, minOf(buf.size.toLong(), cap - total).toInt())
                if (n < 0) break
                sink.write(buf, 0, n)
                total += n
            }
        } ?: return null
        return UploadBody.of(sink.toByteArray())
    }

    private fun durationSeconds(uri: String): Int? = try {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(uri))
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toIntOrNull()?.let { (it + 999) / 1000 }
        } finally {
            runCatching { retriever.release() }
        }
    } catch (e: Exception) {
        null
    }

    companion object {
        /** 发帖图片压到最长边 1920（与官方客户端发帖前压缩的量级一致），并在 4 MB 以内走表单上传 */
        const val POST_IMAGE_EDGE = 1920
        const val POST_IMAGE_MAX_BYTES = 4 * 1024 * 1024 - 64 * 1024
        /** 站方没给 video_config 时的兜底上限 */
        const val MAX_VIDEO_BYTES = 200L * 1024 * 1024
    }
}

/**
 * 视频过不过站方的限制（threadAddColumnInfoV2 的 video_config）；过不了给出原因，过了返回 null。
 * 官方客户端是先裁剪、压缩再按这条规则把关；这里不压缩，所以超了就直说，让人先在别处弄小。
 * 规则是 null（站方没说）或某项上限是 0 = 不拦。时长不足 1 秒按 1 秒算。
 */
fun videoRuleIssue(
    rule: ThreadRepository.VideoRule?,
    sizeBytes: Long,
    durationSec: Int?,
): String? {
    rule ?: return null
    val mb = String.format(java.util.Locale.US, "%.1f MB", sizeBytes / 1048576.0)
    return when {
        !rule.open -> "这个账号不能发视频"
        rule.maxSeconds > 0 && durationSec != null && durationSec > rule.maxSeconds ->
            "视频最长 ${rule.maxSeconds} 秒（这段 $durationSec 秒），先裁短再发"
        rule.maxMb > 0 && sizeBytes >= rule.maxMb * 1_048_576L ->
            "视频要小于 ${rule.maxMb} MB（这段 $mb）；这个客户端不压缩视频，请先在别处压小"
        else -> null
    }
}

/** 视频封面：取第一帧附近的画面，长边不超过 maxEdge */
object VideoThumb {
    fun frameBitmap(context: Context, uri: String, maxEdge: Int = 720): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(uri))
            val frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            val scale = minOf(1f, maxEdge.toFloat() / maxOf(frame.width, frame.height))
            if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    frame, (frame.width * scale).toInt().coerceAtLeast(1),
                    (frame.height * scale).toInt().coerceAtLeast(1), true,
                )
            } else frame
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** 上传用的封面：JPEG（质量 80） */
    fun frame(context: Context, uri: String, maxEdge: Int = 720): ResizedImage? {
        val small = frameBitmap(context, uri, maxEdge) ?: return null
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return ResizedImage(out.toByteArray(), small.width, small.height)
    }
}

/** 调试包自测（广播 SELFTEST，kind=thumb）：封面取不取得到、多大。返回写进 logcat 的那一行 */
fun videoThumbSelfTest(context: Context, uri: String, edge: Int): String = try {
    val cover = VideoThumb.frame(context, uri, edge)
    if (cover == null) "selftest thumb fail: null" else "selftest thumb ok ${cover.width}x${cover.height} ${cover.bytes.size} bytes"
} catch (e: Exception) {
    "selftest thumb fail: $e"
}

/**
 * 选中的文件在上传列表里叫什么：先问相册要显示名（IMG_20261205_103000.jpg 之类），问不到就叫「图片 2」「视频」。
 * 不能拿地址的最后一段当名字——相册给的是 …/media/122，列表里会出现一个没头没尾的「122」（2026-12-05 上机看到）。
 */
fun pickedName(context: Context, uri: Uri, kind: UploadKind, index: Int): String {
    val shown = runCatching {
        context.contentResolver.query(
            uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null,
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()?.trim().orEmpty()
    return shown.ifEmpty { if (kind == UploadKind.VIDEO) "视频" else "图片 $index" }
}

/** 附件队列状态机（组合外可测的纯推进逻辑） */
object UploadQueueLogic {

    /**
     * 跑一个任务：等待/失败 → RUNNING → 按传输结果收尾。
     * 成功必须带附件编号（正文靠它引用图片；视频还要封面的编号）——缺了按失败处理，不假称成功。
     * 传输抛出来的异常一律收成失败：进程重建后恢复的任务，它手里的相册地址可能已经没有读取授权
     * （FileNotFoundException / SecurityException），不接住的话每次启动都会再抛一次、应用反复崩。
     */
    suspend fun runTask(
        task: UploadTaskItem,
        transport: UploadTransport,
        update: (UploadTaskItem) -> Unit,
        /** 进度百分比（未传=静默） */
        onProgress: (Int) -> Unit = {},
    ) {
        if (task.state == UploadState.RUNNING || task.state == UploadState.UPLOADED) return
        update(task.copy(state = UploadState.RUNNING, message = null))
        val outcome = try {
            transport.upload(task) { pct -> onProgress(pct) }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            UploadOutcome.Fail(transportCrashMessage(e))
        } catch (e: OutOfMemoryError) {
            UploadOutcome.Fail("内存不够，处理不了这么大的文件，请换一个小一些的")
        }
        update(
            when (outcome) {
                is UploadOutcome.Ok -> when {
                    outcome.aid.isNullOrBlank() ->
                        task.copy(state = UploadState.FAILED, message = "上传响应缺少附件编号")
                    task.kind == UploadKind.VIDEO && outcome.thumbAid.isNullOrBlank() ->
                        task.copy(state = UploadState.FAILED, message = "上传响应缺少封面编号")
                    else -> task.copy(
                        state = UploadState.UPLOADED, message = null, url = outcome.url,
                        aid = outcome.aid, thumbAid = outcome.thumbAid,
                    )
                }
                is UploadOutcome.Fail -> task.copy(state = UploadState.FAILED, message = outcome.msg)
            },
        )
    }

    /** 传输抛异常时给用户看的原因（纯函数，JVM 可测） */
    fun transportCrashMessage(e: Throwable): String = when (e) {
        is SecurityException, is java.io.FileNotFoundException ->
            "读不到这个文件了（可能已在相册里删除），请移除后重新选择"
        else -> "上传出错：${e.javaClass.simpleName}"
    }

    /** 已上传、编号齐全的图片的附件编号（按加入的顺序） */
    fun imageAids(tasks: List<UploadTaskItem>): List<String> =
        tasks.filter { it.kind == UploadKind.IMAGE && it.usable }.mapNotNull { it.aid }

    /** 已上传、编号齐全的视频：(video_aid, pic_aid) */
    fun videos(tasks: List<UploadTaskItem>): List<Pair<String, String>> =
        tasks.filter { it.kind == UploadKind.VIDEO && it.usable }
            .mapNotNull { t -> t.aid?.let { v -> t.thumbAid?.let { p -> v to p } } }
}

/** 任务恢复 Saver（进程 / 配置重建后 URI、进度态、已换到的编号都保留；RUNNING→WAITING 待补启） */
val UploadTasksSaver: androidx.compose.runtime.saveable.Saver<
    androidx.compose.runtime.snapshots.SnapshotStateList<UploadTaskItem>, List<List<String>>> =
    androidx.compose.runtime.saveable.Saver(
        save = { list ->
            list.map {
                listOf(it.uuid, it.name, it.state.name,
                    it.message ?: "\u0000", it.url ?: "\u0000", it.uri ?: "\u0000",
                    it.kind.name, it.aid ?: "\u0000", it.thumbAid ?: "\u0000")
            }
        },
        restore = { rows ->
            val restored = androidx.compose.runtime.mutableStateListOf<UploadTaskItem>()
            restored.apply {
                rows.forEach { r ->
                    // 旧版本存下来的行只有 6 列（没有 kind / aid）：按图片、没有编号处理——回来重新上传
                    val kindName = r.getOrNull(6)
                    add(
                        UploadTaskItem(
                            uuid = r[0], name = r[1],
                            state = if (r[2] == "RUNNING") UploadState.WAITING
                            else if (kindName == null && r[2] == "UPLOADED") UploadState.WAITING
                            else UploadState.valueOf(r[2]),
                            message = r[3].takeIf { it != "\u0000" },
                            url = r[4].takeIf { it != "\u0000" },
                            uri = r[5].takeIf { it != "\u0000" },
                            kind = kindName?.let { runCatching { UploadKind.valueOf(it) }.getOrNull() }
                                ?: UploadKind.IMAGE,
                            aid = r.getOrNull(7)?.takeIf { it != "\u0000" },
                            thumbAid = r.getOrNull(8)?.takeIf { it != "\u0000" },
                        ),
                    )
                }
            }
        },
    )

/**
 * 上传队列所有者——选完即上传（jobs 按 uuid 管理：取消 / 重试幂等）。
 * transport 注入（合成关闭制：调试包的假传输全链零触网）。
 */
class UploadQueueOwner(
    private val scope: kotlinx.coroutines.CoroutineScope,
    val tasks: androidx.compose.runtime.snapshots.SnapshotStateList<UploadTaskItem>,
    private val transport: UploadTransport,
) {
    private val jobs = mutableMapOf<String, kotlinx.coroutines.Job>()

    /** 选图入口：入列即启动（幂等：同 uuid 不重入）。同一个队列里视频最多一段 */
    fun enqueue(task: UploadTaskItem) {
        if (tasks.any { it.uuid == task.uuid }) return
        if (task.kind == UploadKind.VIDEO && tasks.any { it.kind == UploadKind.VIDEO }) return
        if (task.kind == UploadKind.IMAGE && tasks.count { it.kind == UploadKind.IMAGE } >= MAX_IMAGES) return
        tasks.add(task)
        retry(task.uuid)
    }

    /** FAILED 重试 / WAITING 手动补启（RUNNING/UPLOADED 且编号齐全的幂等跳过） */
    fun retry(uuid: String) {
        val t = tasks.firstOrNull { it.uuid == uuid } ?: return
        if (t.state == UploadState.RUNNING || t.usable) return
        jobs[uuid]?.cancel()
        jobs[uuid] = scope.launch {
            UploadQueueLogic.runTask(
                t.copy(state = UploadState.WAITING),
                transport,
                { upd -> val idx = tasks.indexOfFirst { it.uuid == upd.uuid }; if (idx >= 0) tasks[idx] = upd },
                { pct -> updateMessage(uuid, "$pct%") },
            )
            jobs.remove(uuid)
        }
    }

    /** 队列里还有没上传完的任务时把它们启动起来（页面重建后恢复的任务） */
    fun startPending() {
        tasks.filter { it.state == UploadState.WAITING || it.state == UploadState.FAILED }.forEach { retry(it.uuid) }
    }

    /** 移除（在途先取消——离开面板 / 删除资源零迟到回填） */
    fun remove(uuid: String) {
        jobs[uuid]?.cancel()
        jobs.remove(uuid)
        tasks.removeAll { it.uuid == uuid }
    }

    fun cancelAll() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
    }

    private fun updateMessage(uuid: String, msg: String) {
        val idx = tasks.indexOfFirst { it.uuid == uuid }
        if (idx >= 0) tasks[idx] = tasks[idx].copy(message = msg)
    }

    /** 发布门：非空阻塞原因（null=可发布）——等待 / 在途 / 失败 / 编号不全的都拦 */
    fun blockedReason(): String? {
        val waiting = tasks.count { it.state == UploadState.WAITING }
        val running = tasks.count { it.state == UploadState.RUNNING }
        val failed = tasks.count { it.state == UploadState.FAILED }
        val incomplete = tasks.count { it.state == UploadState.UPLOADED && !it.usable }
        return when {
            running > 0 -> "有 $running 个文件上传进行中，请等待或移除"
            failed > 0 -> "有 $failed 个文件上传失败，请重试或移除后再发布"
            waiting > 0 -> "有 $waiting 个文件还没开始上传，请稍候或移除"
            incomplete > 0 -> "有 $incomplete 个文件没拿到附件编号，请移除后重新选择"
            else -> null
        }
    }

    companion object {
        /** 一帖最多带几张图（官方选图入口的上限） */
        const val MAX_IMAGES = 9
    }
}

/** 选图入口怎么开：null = 没有名额，不开 */
sealed interface ImagePickPlan {
    /** 单选（走单选契约） */
    data object Single : ImagePickPlan

    /** 多选，最多 [max] 张 */
    data class Many(val max: Int) : ImagePickPlan
}

/** 还剩 free 个名额时怎么开选图（批 4 收尾，审查报告 §二十七 F05） */
internal fun imagePickPlan(free: Int): ImagePickPlan? = when {
    // 只剩一个名额：走单选——系统相册多选契约（PickMultipleVisualMedia）要求「最多几张」大于 1，传 1 在 createIntent 里
    // 抛 IllegalArgumentException（2026-12-14 Codex 审查的 picker.log：已选 8 张再点「选图」必崩）
    free <= 0 -> null
    free == 1 -> ImagePickPlan.Single
    else -> ImagePickPlan.Many(free)
}

/** 图片选满了时「选图」旁边写的那一句（批 V1-b，审查报告 §二十八.4 第 4 条）；没满 = 不写。纯函数，JVM 可测 */
internal fun imageLimitNote(imageCount: Int, max: Int = UploadQueueOwner.MAX_IMAGES): String? =
    if (imageCount >= max) "图片最多 $max 张，已经选满了" else null

/** 版块要求必选分类、没选就点发布时的提示（贴在分类下面） */
internal const val CATEGORY_REQUIRED = "请先选一个分类"

/**
 * 发帖底部表单。提交链路：validate → onSubmit(form)（调用方接 MutationRunner）。
 * A-12：正文里可以插表情代码（预览时显示成图），可以选图、选视频；预览按发出去的样子渲染。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadPostSheet(
    boardName: String,
    authed: Boolean,
    submitting: Boolean,
    mutationState: MutationState,
    initialTitle: String = "",
    initialContent: String = "",
    onDraftChange: ((String, String) -> Unit)? = null,
    onDismiss: () -> Unit,
    /** typeId 参数贯通（threadAdd type_id） */
    onSubmit: (title: String, content: String, typeId: Int?) -> Unit,
    /** 分类 chips（threadAddColumnInfoV2 的 types；空=板块没有分类不显示） */
    postTypes: List<Pair<Int, String>> = emptyList(),
    /** 这个板块必须选分类（threadAddColumnInfoV2 的 type_require） */
    typeRequire: Boolean = false,
    /** 板块的发帖说明（threadAddColumnInfoV2 的 publish_tips_text）；null=没有可显示的 */
    publishTips: String? = null,
    /** 这个账号能不能发视频（threadAddColumnInfoV2 的 video_config.is_open）；没说 = 能 */
    videoOpen: Boolean = true,
    /** circle_id 就绪门——false 时禁发布（它取自板块树，fid ≠ circle_id） */
    circleIdReady: Boolean = true,
    /** 板块参数拉取失败提示 + 重试 */
    columnInfoError: String? = null,
    onRetryColumnInfo: () -> Unit = {},
    onPickImages: () -> Unit = {},
    /** 选视频（A-12） */
    onPickVideo: () -> Unit = {},
    onRetryUpload: (UploadTaskItem) -> Unit = {},
    onRemoveUpload: (UploadTaskItem) -> Unit = {},
    onLogin: (() -> Unit)? = null,
    /** @ 选择器入口 */
    onShowUserPicker: (() -> Unit)? = null,
    pendingMentions: List<Pair<Long, String>> = emptyList(),
    /** @ 选了人之后要插进正文的那一下（官方的 @ 选择器会把「@名字 」写进输入框）；表单消费后经 onMentionConsumed 清掉 */
    insertMention: Pair<Long, String>? = null,
    onMentionConsumed: () -> Unit = {},
    uploadTasks: List<UploadTaskItem> = emptyList(),
) {
    var title by remember { mutableStateOf(initialTitle) }
    // 正文用 TextFieldValue：插表情时要知道光标在哪
    var content by remember { mutableStateOf(TextFieldValue(initialContent)) }
    val localError = remember { mutableStateOf<String?>(null) }
    var selectedTypeId by remember(postTypes) { mutableStateOf<Int?>(null) }
    var preview by remember { mutableStateOf(false) }
    var showFaces by rememberSaveable { mutableStateOf(false) }
    // Unknown 核对门——首次 Unknown 禁直发重试，显式核对后放行一次
    var unknownAcked by remember { mutableStateOf(false) }
    if (mutationState !is MutationState.OutcomeUnknown) unknownAcked = false
    // 本地校验提示只在点「发布」的那一刻成立：标题、正文、分类或上传列表一变就清掉
    // （选完分类，上一条「请先选一个分类」还留在底下，像是没选上）
    androidx.compose.runtime.LaunchedEffect(
        title, content.text, selectedTypeId, uploadTasks.map { it.uuid to it.state },
    ) {
        localError.value = null
    }
    // 批 V1-b：必选分类的提示一出现就滚进视野（它贴在分类下面，发布按钮在表单最底下，点到的时候分类多半已经滚出屏了）
    val categoryNoteBring = remember { BringIntoViewRequester() }
    val categoryMissing = localError.value == CATEGORY_REQUIRED && postTypes.isNotEmpty()
    androidx.compose.runtime.LaunchedEffect(categoryMissing) {
        if (categoryMissing) {
            try { categoryNoteBring.bringIntoView() } catch (_: kotlinx.coroutines.CancellationException) {}
        }
    }

    fun pushDraft() { onDraftChange?.invoke(title, content.text) }
    androidx.compose.runtime.LaunchedEffect(insertMention) {
        val m = insertMention ?: return@LaunchedEffect
        content = insertAtCursor(content, "@${m.second} ")
        pushDraft()
        onMentionConsumed()
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
                // 装机取证修正：增高后的表单，发布钮会被压进手势条区——导航栏避让 + 底部余量。
                // 批 V1-b（审查报告 §二十八.4 第 4 条）：再加键盘避让，跟在导航栏避让后面——键盘弹出来的时候表单的可滚区
                // 缩到键盘上方，工具行和发布按钮滚得到、点得着（原来键盘盖住下面一截）
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 标题行：左「发帖到「…」」，右「预览 / 返回编辑」（批 V1-b 挪到这一行，与回复面板同款）。
            // 预览按发出去的样子渲染——表情成图、图片成缩略图。批 V1-b（审查报告 §二十八.4 第 4 条）：预览时只画预览——
            // 原来标题框、分类、工具行、@ 名单、表情面板、上传行照旧画着，预览夹在中间像一张插进去的卡片。
            // 现在这些都归到编辑态；切到预览时表情面板收起
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "发帖到「$boardName」",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { preview = !preview; showFaces = false }) {
                    Text(if (preview) "返回编辑" else "预览")
                }
            }
            if (!authed) {
                // 游客给可执行下一步——登录 CTA（表单内容已自动保存，登录回来恢复）
                Column {
                    Text(
                        "登录后即可发布（当前输入已自动保存）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    onLogin?.let { login ->
                        TextButton(onClick = login) { Text("去登录") }
                    }
                }
            }
            publishTips?.let { tips ->
                Text(
                    "版块说明：$tips",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                )
            }
            if (preview) {
                PostPreview(
                    title = title,
                    typeName = selectedTypeId?.let { id -> postTypes.firstOrNull { it.first == id }?.second ?: "$id" },
                    text = content.text,
                    tasks = uploadTasks,
                )
            } else {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it; onDraftChange?.invoke(title, content.text) },
                    label = { Text("标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                // 分类 chips
                if (postTypes.isNotEmpty()) {
                    Text(if (typeRequire) "分类（必选）" else "分类", style = MaterialTheme.typography.titleSmall)
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(
                            (if (typeRequire) emptyList() else listOf(-1 to "不选")) + postTypes,
                            key = { "pt_${it.first}" },
                        ) { (id, name) ->
                            FilterChip(
                                selected = selectedTypeId == if (id == -1) null else id,
                                onClick = { selectedTypeId = if (id == -1) null else id },
                                label = { Text(name) },
                            )
                        }
                    }
                    // 批 V1-b：必选分类的提示贴在分类下面，并把它滚进视野——原来和别的错误一起排在最底下，
                    // 中间隔着正文、工具行和发布按钮，看不出是在说哪一项
                    if (categoryMissing) {
                        Text(
                            CATEGORY_REQUIRED,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.bringIntoViewRequester(categoryNoteBring),
                        )
                    }
                }
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it; onDraftChange?.invoke(title, content.text) },
                    label = { Text("正文") },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 工具行：@、表情、选图、选视频
            if (!preview) {
                val imageCount = uploadTasks.count { it.kind == UploadKind.IMAGE }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (onShowUserPicker != null) {
                        TextButton(onClick = { onShowUserPicker() }) {
                            Text("@", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    TextButton(onClick = { showFaces = !showFaces }) {
                        Text(if (showFaces) "收起表情" else "表情")
                    }
                    Spacer(Modifier.weight(1f))
                    // 批 V1-b：图片选满了，「选图」不再可点，下面写明（原来点了没反应，也不说为什么）
                    TextButton(onClick = onPickImages, enabled = authed && imageLimitNote(imageCount) == null) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Text("选图")
                    }
                    if (videoOpen) {
                        TextButton(onClick = onPickVideo, enabled = authed) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Text("选视频")
                        }
                    }
                }
                imageLimitNote(imageCount)?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // 批 4R-b（审查报告 §二十七 F03）：名单跟正文走——正文里的「@名字」删掉了，这里就不再列他
                PostContent.liveMentions(content.text, pendingMentions).forEach { (_, name) ->
                    Text(
                        "@$name",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (showFaces) {
                    SmileyPanel(onPick = { name ->
                        content = insertAtCursor(content, Smilies.code(name))
                        pushDraft()
                    })
                }

                // 图片与视频：任务态（等待 / 进度 / 已上传 / 失败可重试可移除）。预览里附件是缩略图，不画任务行
                if (uploadTasks.isNotEmpty()) {
                    Text("图片与视频", style = MaterialTheme.typography.titleSmall)
                }
                uploadTasks.forEach { t ->
                    UploadTaskRow(t, onRetry = { onRetryUpload(t) }, onRemove = { onRemoveUpload(t) })
                }
            }

            // 分类那一条贴在分类下面（编辑态）；预览里没有分类那一行，它回到这里
            localError.value?.takeIf { it != CATEGORY_REQUIRED || preview }?.let {
                Text(it, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            columnInfoError?.let {
                Column {
                    Text(it, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onRetryColumnInfo) { Text("重试获取板块参数") }
                }
            }
            when (val st = mutationState) {
                is MutationState.Rejected -> Text(
                    "发布被拒：${st.reason}",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                MutationState.OutcomeUnknown -> Column {
                    Text(
                        "结果待确认（超时未获应答）——不自动重发，请先核对是否已发布成功",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (!unknownAcked) {
                        TextButton(onClick = { unknownAcked = true }) {
                            Text("我已核对，未发布成功（允许重发一次）")
                        }
                    }
                }
                is MutationState.Confirmed -> Text(
                    "发布成功",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
                else -> {}
            }
            val hasMedia = uploadTasks.any { it.usable }
            Button(
                onClick = {
                    localError.value = when {
                        title.isBlank() -> "请填写标题"
                        content.text.isBlank() && !hasMedia -> "请写点内容，或者加一张图"
                        // 版块要求必选分类
                        typeRequire && selectedTypeId == null -> CATEGORY_REQUIRED
                        else -> uploadBlockedReason(uploadTasks)
                    }
                    if (localError.value == null) onSubmit(title.trim(), content.text, selectedTypeId)
                },
                enabled = !submitting && authed && circleIdReady &&
                    (mutationState !is MutationState.OutcomeUnknown || unknownAcked),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                if (submitting) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        when {
                            !authed -> "需登录后发布"
                            !circleIdReady -> "板块参数获取中"
                            else -> "发布"
                        }
                    )
                }
            }
            Text(
                "提交后如果没有拿到结果，不会自动重发——请先回板块看看是不是已经发出去了。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 预览：按发出去的样子——标题、分类、正文（表情是图、空行留白）、图片缩略图、视频 */
@Composable
private fun PostPreview(title: String, typeName: String?, text: String, tasks: List<UploadTaskItem>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                title.ifBlank { "（无标题）" },
                style = MaterialTheme.typography.titleMedium,
            )
            typeName?.let { Text("分类：$it", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
            ContentPreview(text = text, tasks = tasks, keyPrefix = "pv", imageLabel = "帖子图片", videoLabel = "帖子视频")
        }
    }
}

/**
 * 正文与附件按发出去的样子（发帖预览与回复预览共用，批 A2 ①）：正文按行拆开，每行里的表情代码显示成小图，空行留白；
 * 已上传的图片、视频显示本机缩略图。[keyPrefix] 是行内图节目的键前缀，同一个父布局里两份预览不能重。
 */
@Composable
internal fun ContentPreview(
    text: String,
    tasks: List<UploadTaskItem>,
    keyPrefix: String,
    imageLabel: String,
    videoLabel: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (text.isBlank() && tasks.none { it.usable }) {
            Text("（无正文）", style = MaterialTheme.typography.bodyMedium)
        }
        val lines = remember(text) { text.split("\n") }
        lines.forEachIndexed { i, line ->
            if (line.isBlank()) {
                if (i != 0 && i != lines.lastIndex) Spacer(Modifier.height(8.dp))
            } else {
                RichText(Smilies.previewBlocks(line, "${keyPrefix}${i}_"))
            }
        }
        tasks.filter { it.usable && it.kind == UploadKind.IMAGE }.forEach { t ->
            LocalThumb(uri = t.uri, size = 160.dp, label = imageLabel)
        }
        tasks.filter { it.usable && it.kind == UploadKind.VIDEO }.forEach { t ->
            LocalThumb(uri = t.uri, video = true, size = 160.dp, label = videoLabel)
        }
    }
}

/** 在光标处（选中的字会被替换）插入一段文字，光标落到插入的内容之后 */
fun insertAtCursor(value: TextFieldValue, piece: String): TextFieldValue {
    val start = value.selection.min.coerceIn(0, value.text.length)
    val end = value.selection.max.coerceIn(0, value.text.length)
    val text = value.text.substring(0, start) + piece + value.text.substring(end)
    return TextFieldValue(text, selection = androidx.compose.ui.text.TextRange(start + piece.length))
}
