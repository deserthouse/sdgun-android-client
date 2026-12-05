package io.github.deserthouse.sdgun.core.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.roundToInt

/** 缩图结果：JPEG 字节与最终的宽高 */
data class ResizedImage(val bytes: ByteArray, val width: Int, val height: Int)

/**
 * 把一张图做成要上传的 JPEG：按拍摄方向转正 →（[square] 时取中间的正方形）→ 最长边不超过 [maxEdge] → JPEG。
 * 超过 [maxBytes] 就逐级降质量（85 → 70 → 55）；带透明的图先垫一层白底（JPEG 没有透明通道，否则透明处是黑的）。
 * [open] 每次给一个新的流（要读三遍：尺寸、拍摄方向、像素）。
 * 解不出来（文件损坏、不是图、内存不够）返回 null，不抛。
 */
object ImageResize {

    fun jpeg(open: () -> InputStream?, maxEdge: Int, maxBytes: Int, square: Boolean = false): ResizedImage? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            // 只取尺寸时 decodeStream 的返回值本来就是 null：要判的是「流打不开」和「尺寸解不出来」，不是解码的返回值
            // （2026-12-05 上机：这里原来写成 `open()?.use { decode } ?: return null`，于是永远 return null——
            // 换头像永远报「这张图片读不出来」，发帖选图也全部失败；JVM 测不到 android.graphics）
            val probe = open() ?: return null
            probe.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = SdImages.sampleSize(bounds.outWidth, bounds.outHeight, maxEdge * 2)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = open()?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
            val upright = rotate(raw, exifDegrees(open)) ?: return null
            val src = if (square) {
                val side = minOf(upright.width, upright.height)
                if (side <= 0) return null
                Bitmap.createBitmap(
                    upright, (upright.width - side) / 2, (upright.height - side) / 2, side, side,
                )
            } else upright
            val scale = minOf(1f, maxEdge.toFloat() / maxOf(src.width, src.height))
            val small = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    src, (src.width * scale).roundToInt().coerceAtLeast(1),
                    (src.height * scale).roundToInt().coerceAtLeast(1), true,
                )
            } else src
            val flat = flatten(small)
            val bytes = encode(flat, maxBytes)
            ResizedImage(bytes, flat.width, flat.height)
        } catch (e: Exception) {
            warn("resize failed", e)
            null
        } catch (e: OutOfMemoryError) {
            warn("resize out of memory", e)
            null
        }
    }

    /** 失败原因留痕（不吞成无声的 null——上机排查全靠它）；JVM 里没有 Log */
    private fun warn(what: String, e: Throwable) {
        runCatching { android.util.Log.w("SdImages", "$what: $e") }
    }

    private fun rotate(src: Bitmap, degrees: Int): Bitmap? =
        if (degrees == 0) src else runCatching {
            val m = Matrix().apply { postRotate(degrees.toFloat()) }
            Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        }.getOrNull()

    /** 手机拍的照片常把「横着拍」记在文件里而不是真的转过来：按那个标记转正 */
    private fun exifDegrees(open: () -> InputStream?): Int = try {
        open()?.use { s ->
            when (android.media.ExifInterface(s)
                .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } ?: 0
    } catch (e: Exception) {
        0
    }

    private fun flatten(src: Bitmap): Bitmap {
        if (!src.hasAlpha()) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, 0f, 0f, null)
        return out
    }

    private fun encode(bmp: Bitmap, maxBytes: Int): ByteArray {
        var last: ByteArray = ByteArray(0)
        for (quality in intArrayOf(85, 70, 55)) {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            last = out.toByteArray()
            if (last.size <= maxBytes) break
        }
        return last
    }
}
