package io.github.deserthouse.sdgun.feature.thread

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.image.RemoteImage
import io.github.deserthouse.sdgun.core.image.SdImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 表情面板（A-12）：常用 18 个一行，内置 92 个八列网格。点一个，把 `{:名字:}` 交给 [onPick]（调用方插到光标处）。
 * 图直接取站方的表情图片，和帖子里渲染出来的是同一批文件。
 */
@Composable
fun SmileyPanel(onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(vertical = 6.dp),
    ) {
        Text("常用", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 6.dp)) {
            items(Smilies.COMMON, key = { "c_${it.first}" }) { (name, _) -> SmileyCell(name, onPick) }
        }
        Text("全部", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        // 固定高度的网格：面板在可滚动的表单里自己滚，不会把发布钮顶出屏幕
        LazyVerticalGrid(
            columns = GridCells.Fixed(8),
            modifier = Modifier.fillMaxWidth().height(216.dp),
            contentPadding = PaddingValues(horizontal = 4.dp),
        ) {
            gridItems(Smilies.BUILT_IN, key = { "b_$it" }) { name -> SmileyCell(name, onPick) }
        }
    }
}

@Composable
private fun SmileyCell(name: String, onPick: (String) -> Unit) {
    IconButton(onClick = { onPick(name) }, modifier = Modifier.size(42.dp)) {
        RemoteImage(
            url = Smilies.url(name),
            modifier = Modifier.size(30.dp),
            shape = RectangleShape,
            contentDescription = "表情 $name",
            maxEdge = 64,
        ) {
            Text(name.take(1), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 本地缩略图的内存缓存（按地址；视频帧与图片分开算） */
private object LocalThumbCache {
    private val cache = object : android.util.LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }
    fun get(uri: String, video: Boolean): ImageBitmap? = cache.get(key(uri, video))
    fun put(uri: String, video: Boolean, bmp: ImageBitmap) = cache.put(key(uri, video), bmp)
    private fun key(uri: String, video: Boolean) = "$uri#${if (video) "v" else "i"}"
}

/**
 * 本地图片 / 视频某一帧的小缩略图（content Uri）。解不出来留一块同样大小的底色。
 * 上机脚本靠 [label]（给了才有）在无障碍树里找到「帖子图片」。
 */
@Composable
fun LocalThumb(
    uri: String?,
    size: Dp,
    video: Boolean = false,
    label: String? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val bmp by produceState<ImageBitmap?>(initialValue = null, key1 = uri, key2 = video) {
        val u = uri ?: return@produceState
        val cached = LocalThumbCache.get(u, video)
        value = cached ?: withContext(Dispatchers.IO) {
            runCatching {
                if (video) {
                    VideoThumb.frameBitmap(context, u, 320)
                } else {
                    val parsed = android.net.Uri.parse(u)
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = SdImages.sampleSize(bounds.outWidth, bounds.outHeight, 320)
                    }
                    context.contentResolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it, null, opts) }
                }?.asImageBitmap()
            }.getOrNull()?.also { LocalThumbCache.put(u, video, it) }
        }
    }
    val b = bmp
    Box(
        modifier.size(size).clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (b != null) {
            Image(
                bitmap = b,
                contentDescription = label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
