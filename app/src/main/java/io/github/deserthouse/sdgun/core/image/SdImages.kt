package io.github.deserthouse.sdgun.core.image

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 小图加载器：头像、板块图标、表情、封面都走这里。进程内 LRU 缓存 + 同一地址并发合并 +
 * 取不到的一分钟内不再重取（列表滚动时同一行反复出现，不至于每次都去撞）。
 * 地址一律先过 [normalizeImageUrl]；解码按最长边 [maxEdge] 降采样。
 * 帖子正文的大图仍走 `feature.thread.PostImage`（它有自己的失败说明与重试）。
 */
object SdImages {
    private val cache = object : android.util.LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val inflight = HashMap<String, Deferred<Bitmap?>>()
    /** 取不到的地址 → 失败的时刻（毫秒）。一分钟内不再重取，过了再试——刚打开时断网、随后联网的情况不至于整局都是占位 */
    private val failed = HashMap<String, Long>()
    private const val FAILED_TTL_MS = 60_000L
    private const val UA = "Mozilla/5.0 (Linux; Android 16; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"

    private fun key(url: String, maxEdge: Int) = "$url#$maxEdge"

    fun peek(url: String?, maxEdge: Int = 512): Bitmap? {
        val u = normalizeImageUrl(url) ?: return null
        return cache.get(key(u, maxEdge))
    }

    suspend fun load(url: String?, maxEdge: Int = 512): Bitmap? {
        val u = normalizeImageUrl(url) ?: return null
        val k = key(u, maxEdge)
        cache.get(k)?.let { return it }
        synchronized(failed) {
            val at = failed[k]
            if (at != null && android.os.SystemClock.elapsedRealtime() - at < FAILED_TTL_MS) return null
        }
        val job = lock.withLock { inflight[k] ?: scope.async { fetch(u, maxEdge) }.also { inflight[k] = it } }
        val bmp = try {
            job.await()
        } finally {
            lock.withLock { inflight.remove(k) }
        }
        synchronized(failed) {
            if (bmp != null) failed.remove(k) else failed[k] = android.os.SystemClock.elapsedRealtime()
        }
        if (bmp != null) cache.put(k, bmp)
        return bmp
    }

    private fun fetch(url: String, maxEdge: Int): Bitmap? = try {
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 12000
        conn.setRequestProperty("User-Agent", UA)
        try {
            if (conn.responseCode >= 400) {
                null
            } else {
                val bytes = conn.inputStream.use { it.readBytes() }
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val opts = android.graphics.BitmapFactory.Options().apply {
                    inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
                }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        android.util.Log.d("SdImages", "fetch fail ${url.take(90)} -> ${e.javaClass.simpleName}: ${e.message}")
        null
    }

    /** 让解码后的最长边不小于 maxEdge（保证清晰）同时尽量小：采样率取 2 的幂（纯函数，JVM 可测） */
    fun sampleSize(width: Int, height: Int, maxEdge: Int): Int {
        val longest = maxOf(width, height)
        if (longest <= 0 || maxEdge <= 0) return 1
        var sample = 1
        while (longest / (sample * 2) >= maxEdge) sample *= 2
        return sample
    }
}

/** 取到真图就画图；没给地址或取不到时画 [fallback]。[modifier] 由调用方给尺寸与点击等语义。 */
@Composable
fun RemoteImage(
    url: String?,
    modifier: Modifier = Modifier,
    shape: Shape,
    contentDescription: String? = null,
    maxEdge: Int = 512,
    fallback: @Composable () -> Unit,
) {
    var bmp by remember(url, maxEdge) { mutableStateOf(SdImages.peek(url, maxEdge)) }
    LaunchedEffect(url, maxEdge) {
        if (bmp == null) bmp = SdImages.load(url, maxEdge)
    }
    val b = bmp
    if (b != null) {
        Image(
            bitmap = b.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(shape),
        )
    } else {
        Box(modifier.clip(shape), contentAlignment = Alignment.Center) { fallback() }
    }
}

/**
 * 头像：有真图画圆形真图，没有就画名字首字母的圆标。没给头像地址时按用户编号向论坛头像接口取（见 [avatarUrlFor]）。
 * [modifier] 给调用方加点击等语义。真图的无障碍说明是「头像」——上机脚本靠它数真图。
 */
@Composable
fun UserAvatar(url: String?, name: String?, sizeDp: Dp, uid: Long = 0, modifier: Modifier = Modifier) {
    val u = avatarUrlFor(url, uid)
    RemoteImage(
        url = u,
        modifier = modifier
            .size(sizeDp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        shape = CircleShape,
        contentDescription = "头像",
        maxEdge = 256,
    ) {
        Text(
            name?.firstOrNull()?.toString() ?: "?",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
