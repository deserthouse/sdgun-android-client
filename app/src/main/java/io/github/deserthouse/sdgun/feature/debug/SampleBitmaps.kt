package io.github.deserthouse.sdgun.feature.debug

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader

/**
 * 调试包的设计样本页用的假图（批 V2 T0，审查报告 §三十四 34.7）：看图器加载的 `sample://gallery/<名字>` 不出网，在本地画一张。
 * 只有调试包认这种地址（见 core.image.SampleImages.isSample）。名字里带 tall 的是长图（1 ∶ 4），其余是 3 ∶ 2。
 * 图上每四分之一高画一条浅线、写着第几段——读图的人看得出进度标记指的是哪一段。
 */
object SampleBitmaps {

    fun forUrl(url: String): Bitmap {
        val name = url.trimEnd('/').substringAfterLast('/').lowercase()
        val tall = name.contains("tall")
        val w = if (tall) 900 else 1200
        val h = if (tall) 3600 else 800
        val base = io.github.deserthouse.sdgun.core.image.SampleImages.colorFor(url)
        val c0 = Color.argb(255, (base.red * 255).toInt(), (base.green * 255).toInt(), (base.blue * 255).toInt())
        val c1 = Color.argb(255, (c0 shr 16 and 255) / 2 + 110, (c0 shr 8 and 255) / 2 + 110, (c0 and 255) / 2 + 110)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), c0, c1, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null
        paint.color = Color.argb(110, 255, 255, 255)
        paint.strokeWidth = 6f
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 64f; isFakeBoldText = true }
        val parts = if (tall) 4 else 2
        for (i in 0 until parts) {
            val y = h.toFloat() * i / parts
            c.drawLine(0f, y, w.toFloat(), y, paint)
            c.drawText("第 ${i + 1} / $parts 段", 40f, y + 96f, text)
        }
        return bmp
    }
}
