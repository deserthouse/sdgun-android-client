package io.github.deserthouse.sdgun.core.image

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log

/**
 * 调试包的图片链路自测：上机脚本经广播 `io.github.deserthouse.sdgun.SELFTEST` 调用，结果写一行 logcat（标签 SdImages）。
 * android.graphics 在 JVM 单测里不可用——缩图、头像裁剪只能在设备上验；2026-12-05 就是上机时才发现
 * [ImageResize.jpeg] 永远返回 null（换头像、发帖选图全部失败）。
 * 只处理脚本放进应用自己目录的 `file://` 地址（run-as 写入 files/），不碰相册，也不要任何权限。
 */
object ImageSelfTest {
    const val TAG = "SdImages"

    /** 跑一项，返回要写进 logcat 的那一行（ok / fail 开头，脚本按前缀判） */
    fun run(context: Context, kind: String, uri: String, edge: Int, maxBytes: Int, square: Boolean): String {
        return try {
            when (kind) {
                "resize", "avatar" -> {
                    // 缺省值与产品里用的一致：发帖图片 1920 / 4 MB 以内；头像 512 见方 / 300 KB 以内
                    val e = if (edge > 0) edge else if (kind == "avatar") 512 else 1920
                    val cap = if (maxBytes > 0) maxBytes
                        else if (kind == "avatar") 300 * 1024 else 4 * 1024 * 1024 - 64 * 1024
                    val sq = square || kind == "avatar"
                    val made = ImageResize.jpeg({ context.contentResolver.openInputStream(Uri.parse(uri)) }, e, cap, sq)
                        ?: return "selftest $kind fail: null"
                    val bmp = BitmapFactory.decodeByteArray(made.bytes, 0, made.bytes.size)
                        ?: return "selftest $kind fail: output is not a decodable image"
                    "selftest $kind ok ${bmp.width}x${bmp.height} ${made.bytes.size} bytes jpeg=${isJpeg(made.bytes)}"
                }
                else -> "selftest fail: unknown kind $kind"
            }
        } catch (e: Exception) {
            "selftest $kind fail: $e"
        }
    }

    fun log(line: String) {
        Log.i(TAG, line)
    }

    /** JPEG 文件头：FF D8 开头 */
    private fun isJpeg(b: ByteArray): Boolean = b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()
}
