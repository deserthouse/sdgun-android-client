package io.github.deserthouse.sdgun.feature.media

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest

/**
 * 图片查看器的保存 / 分享（批 A2 / A-14）。
 * 存和分享的都是**原图的字节**——查看器里解码出来的位图降过采样、是 16 位色，动图还只剩第一帧，不能拿来存。
 * - 保存：经系统媒体库放进「相册 / SDGun」，不需要存储权限（Android 10 起，应用往 Pictures/ 里写自己创建的文件不用申请）。
 *   先按待写入登记、写完再改成可见，中途失败就把登记删掉，相册里不会留半个文件。
 * - 分享：字节放进应用缓存目录里的一个子目录，经 FileProvider 交给系统分享面板（清单里的 provider 只对外开放这一个子目录）。
 * 文件类型按文件头判断，不信地址后缀；GIF 存的是原文件，不丢动画。
 * 文件名、类型判断、媒体库字段、落盘这几步是纯函数或在给定目录上操作，JVM 可测。
 */
object GalleryExport {

    /** 单张上限，与查看器一致 */
    const val MAX_BYTES = 12 * 1024 * 1024

    /** 相册里的文件夹 */
    const val RELATIVE_DIR = "Pictures/SDGun"

    /** 缓存目录里给分享用的子目录（FileProvider 只对外开放它） */
    const val SHARE_DIR = "shared"

    /** 文件名主干最多这么长（相册里显示得下） */
    const val MAX_STEM = 64

    /** 地址 → 文件名。取路径最后一段（去掉查询串和片段），只留字母、数字、点、横线、下划线；
     *  后缀按类型定（地址里的后缀不可靠）；最后一段没有可用字符时用「sdgun_ + 内容摘要」 */
    fun fileNameFor(url: String, mime: String, digest: String = ""): String {
        val last = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        val clean = buildString {
            for (ch in last) {
                if (ch.isLetterOrDigit() || ch == '.' || ch == '-' || ch == '_') append(ch) else append('_')
            }
        }
        var stem = clean.substringBeforeLast('.', clean)
        stem = stem.trim('.', '_', '-').take(MAX_STEM).trim('.', '_', '-')
        if (stem.isEmpty()) stem = "sdgun_" + digest.ifEmpty { "image" }
        return stem + extensionFor(mime)
    }

    /** 按文件头判断图片类型；认不出返回 null */
    fun sniffMime(head: ByteArray): String? = when {
        head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte() -> "image/jpeg"
        head.size >= 8 && head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte() && head[2] == 'N'.code.toByte() &&
            head[3] == 'G'.code.toByte() -> "image/png"
        head.size >= 6 && String(head, 0, 6, Charsets.US_ASCII).let { it == "GIF87a" || it == "GIF89a" } -> "image/gif"
        head.size >= 12 && String(head, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(head, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
        head.size >= 2 && head[0] == 'B'.code.toByte() && head[1] == 'M'.code.toByte() -> "image/bmp"
        else -> null
    }

    /** 类型 → 文件后缀（带点）。认不出的类型按 jpg */
    fun extensionFor(mime: String): String = when (mime.lowercase()) {
        "image/png" -> ".png"
        "image/gif" -> ".gif"
        "image/webp" -> ".webp"
        "image/bmp" -> ".bmp"
        else -> ".jpg"
    }

    /** 内容摘要的前 12 位十六进制（文件名兜底用；JVM 可测） */
    fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(12)

    /** 媒体库登记的字段（纯函数；Android 的 ContentValues 在 JVM 单测里是空壳，所以这里给普通 Map） */
    fun mediaFields(name: String, mime: String): Map<String, Any> = mapOf(
        MediaStore.Images.Media.DISPLAY_NAME to name,
        MediaStore.Images.Media.MIME_TYPE to mime,
        MediaStore.Images.Media.RELATIVE_PATH to RELATIVE_DIR,
        MediaStore.Images.Media.IS_PENDING to 1,
    )

    /** 存进相册。成功返回这一条的地址；任何一步失败都把登记删掉、返回 null */
    fun saveToPictures(resolver: android.content.ContentResolver, bytes: ByteArray, name: String, mime: String): Uri? {
        val values = toValues(mediaFields(name, mime))
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw java.io.IOException("no stream")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    /** 把要分享的那一份写进 [dir]（先清掉上一次留下的，只留最新一份）。纯文件操作，JVM 可测 */
    fun writeStaged(dir: File, bytes: ByteArray, name: String): File {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, name)
        f.writeBytes(bytes)
        return f
    }

    private fun toValues(fields: Map<String, Any>): ContentValues = ContentValues().apply {
        fields.forEach { (k, v) ->
            when (v) {
                is String -> put(k, v)
                is Int -> put(k, v)
                else -> throw IllegalArgumentException("unexpected field type: ${v::class.java.name}")
            }
        }
    }

    /** 分享子目录在缓存目录下的位置 */
    fun shareDir(context: Context): File = File(context.cacheDir, SHARE_DIR)

    /** 放进分享子目录的那一份换成 FileProvider 的地址（清单里的 provider 只对外开放这个子目录） */
    fun shareUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)

    /** 系统分享面板：只授读这一个文件的权限 */
    fun shareIntent(uri: Uri, mime: String): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newRawUri("image", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        // 读权限也要给分享面板自己（它在本应用进程之外）。只给目标应用的话面板画不出预览——2026-12-08 上机实测：
        // 面板出来了、目标应用都能收到图，但面板里没有图的预览
        return Intent.createChooser(send, "分享图片").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** 媒体库条目的编号（上机脚本核对用） */
    fun rowId(uri: Uri): Long = ContentUris.parseId(uri)

    // 懒初始化：JVM 单测只碰上面的纯函数，不会走到安卓的 Looper
    private val worker: java.util.concurrent.ExecutorService by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }
    private val main: android.os.Handler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** 在后台线程做一件事，结果回主线程；抛了异常按失败处理。不挂在组合的协程上（查看器关掉之后要做完的事走这里） */
    fun inBackground(block: () -> Boolean, onDone: (Boolean) -> Unit) {
        worker.execute {
            val ok = runCatching(block).getOrDefault(false)
            main.post { onDone(ok) }
        }
    }
}
