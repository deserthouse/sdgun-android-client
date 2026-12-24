package io.github.deserthouse.sdgun.feature.media
import android.graphics.Bitmap
import io.github.deserthouse.sdgun.feature.media.computeSampleSize
import io.github.deserthouse.sdgun.feature.media.GalleryBitmapLoader
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.deserthouse.sdgun.web.GalleryData
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** AV-07：采样纯函数（顶层=JVM 可测，不触碰 object 的 Looper 依赖）。
 *  最长边与总像素双约束，"当前尺寸超标即减半"（目标=解码结果入界）：
 *  1000×30000 一类长图旧条件（宽高同时够大才采样）永不采样，恰是复审反例；
 *  4000×3000 在减半后才判的旧写法下也会漏采（解码 12M 像素超预算）。
 *  上限 64 防御异常输入死循环。 */
internal fun computeSampleSize(
    w: Int,
    h: Int,
    maxDimen: Int,
    maxPixels: Long,
): Int {
    var s = 1
    var cw = w
    var ch = h
    while (s < 64 && (maxOf(cw, ch) > maxDimen || cw.toLong() * ch > maxPixels)) {
        s *= 2
        cw /= 2
        ch /= 2
    }
    return s
}

/**
 * 帖子图片查看器（AF-03）：全屏 HorizontalPager + 双指缩放/拖动 + 序号指示。
 * 按需加载：只解码当前页±1 张（不预下载全帖）；内存 LruCache 复用已解码位图。
 * 图片经 HttpURLConnection 直取（无新增第三方依赖）；失败显示占位可重试。
 */
object GalleryBitmapLoader {

    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 4).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private const val MAX_DIMEN = 2048
    private const val MAX_PIXELS = 8_000_000L

    /** AV-07：在途请求表 键 -> [(reqId, 分发回调)]——同键去重复用，cancel 按 reqId 摘除。
     *  C3：键含 target——封面(512)与相册(2048)同 URL 各自解码，先到者不再决定另一方的质量。 */
    private val inFlight = HashMap<String, MutableList<Pair<Int, (Bitmap?) -> Unit>>>()

    private fun cacheKey(target: Int, url: String) = "$target:$url"

    /** AR-03：reqId=请求代次（同一 URL 快速翻页时旧任务回调由调用方按代次丢弃）；
     *  响应体上限 12MB 防异常大图；显式 disconnect。
     *  target=解码目标最长边（封面 512 档 / 相册默认档——两类图不必同精度）。 */
    fun load(url: String, reqId: Int, target: Int = MAX_DIMEN, onReady: (Bitmap) -> Unit, onError: () -> Unit) {
        // 调试包的设计样本页：假图库的图在本地画，不出网（批 V2 T0 / A6）
        if (io.github.deserthouse.sdgun.core.image.SampleImages.isSample(url)) {
            onReady(io.github.deserthouse.sdgun.feature.debug.SampleBitmaps.forUrl(url))
            return
        }
        val k = cacheKey(target, url)
        cache.get(k)?.let { onReady(it); return }
        val cb: (Bitmap?) -> Unit = { b -> if (b != null) onReady(b) else onError() }
        synchronized(inFlight) {
            val list = inFlight[k]
            if (list != null) {
                list.add(reqId to cb)
                return
            }
            inFlight[k] = mutableListOf(reqId to cb)
        }
        pool.execute {
            val bmp = runCatching {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) Chrome/130.0.0.0 Mobile Safari/537.36")
                try {
                    if (conn.contentLength > 12 * 1024 * 1024) return@runCatching null
                    conn.inputStream.use { stream ->
                        // SV-5：限长读取（64KB 块循环，超 12MB 即断）——峰值内存有界
                        val cap = 12 * 1024 * 1024
                        val buf = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(65536)
                        var total = 0
                        var n = stream.read(chunk)
                        while (n >= 0) {
                            total += n
                            if (total > cap) return@runCatching null
                            buf.write(chunk, 0, n)
                            n = stream.read(chunk)
                        }
                        val head = buf.toByteArray()
                        // 两段式：先用头部探测尺寸（decodeByteArray 不消耗网络流）
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(head, 0, head.size, opts)
                        val sample = computeSampleSize(opts.outWidth, opts.outHeight, target, MAX_PIXELS)
                        val opts2 = BitmapFactory.Options().apply {
                            inSampleSize = sample
                            inPreferredConfig = Bitmap.Config.RGB_565
                        }
                        val bmp = BitmapFactory.decodeByteArray(head, 0, head.size, opts2)
                        // AV-07 验收通道：实际解码尺寸+采样率落 logcat（脚本断言长图被采样）
                        android.util.Log.d(
                            "SDGGallery",
                            "decode ${opts.outWidth}x${opts.outHeight} sample=$sample -> ${bmp?.width}x${bmp?.height} t=$target",
                        )
                        bmp
                    }
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
            val waiters = synchronized(inFlight) { inFlight.remove(k) } ?: emptyList()
            main.post {
                if (bmp != null) cache.put(k, bmp)
                waiters.forEach { it.second(bmp) }
            }
        }
    }

    /** AV-07：页面离开/重试换代时摘除回调——迟到结果不再写已离开的组合状态 */
    fun cancel(url: String, reqId: Int, target: Int = MAX_DIMEN) {
        synchronized(inFlight) {
            inFlight[cacheKey(target, url)]?.removeAll { it.first == reqId }
        }
    }

    /** 批 A2 / A-13：「清除缓存」时清空内存里的位图（只丢引用、不 recycle） */
    fun clearMemory() = cache.evictAll()

    /** 取原图的字节（批 A2 / A-14：保存、分享用）。上限 [GalleryExport.MAX_BYTES]；回调在主线程，取不到给 null */
    fun fetchBytes(url: String, onDone: (ByteArray?) -> Unit) {
        pool.execute {
            val bytes = runCatching {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) Chrome/130.0.0.0 Mobile Safari/537.36")
                try {
                    if (conn.responseCode >= 400 || conn.contentLength > GalleryExport.MAX_BYTES) null
                    else readCapped(conn.inputStream, GalleryExport.MAX_BYTES)
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
            main.post { onDone(bytes) }
        }
    }

    /** 最多读 [cap] 个字节；超了返回 null（与查看器解码用的那一套上限一致） */
    internal fun readCapped(stream: java.io.InputStream, cap: Int): ByteArray? {
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(65536)
        var total = 0
        while (true) {
            val n = stream.read(chunk)
            if (n < 0) break
            total += n
            if (total > cap) return null
            buf.write(chunk, 0, n)
        }
        return buf.toByteArray()
    }
}

/** 保存成功的提示（批 V1-b，审查报告 §二十八.4 第 8 条）：写明存的是第几张——翻着看的时候连着点保存，
 *  只说「已保存到相册」分不清是哪一张；提示里排在前面的话不变（上机脚本按「已保存到相册」认）。只有一张时不带序号 */
internal fun savedNote(index: Int, total: Int): String {
    val base = "已保存到相册的「SDGun」文件夹"
    return if (total <= 1 || index !in 1..total) base else "$base（第 $index 张，共 $total 张）"
}

/** 分享的那一份备好之后做什么（纯函数，JVM 可测）：查看器还开着 → 拉分享面板；
 *  用户已经把查看器关了 → 不拉（拉了面板会压在帖子上，像凭空弹出来的），把备好的那一份删掉 */
internal enum class ShareStep { OPEN_PANEL, DROP }

internal fun afterStaged(viewerOpen: Boolean): ShareStep = if (viewerOpen) ShareStep.OPEN_PANEL else ShareStep.DROP

/**
 * 看图器单击之后控件组还画不画（纯函数，JVM 可测；批 V2，审查报告 §三十四 34.3 A6）：单击切换整组
 * （翻页箭头、关闭、底部一行、提示）；读屏开着（触摸探索）时不隐藏——隐藏了「关闭」就从读屏里消失了。
 */
internal fun chromeAfterTap(shown: Boolean, touchExploration: Boolean): Boolean =
    if (touchExploration) shown else !shown

/** 长图的进度标记说的是哪一段：看到的那一段从图的 [top]（0 ~ 1）开始、占图的 [height] */
internal data class ImageProgress(val top: Float, val height: Float)

/**
 * 长图才给进度标记（纯函数，JVM 可测）：按当前缩放，图比可视区高出一半以上才算长图。
 * [imageHeight] 是缩放后的图高，[viewHeight] 可视区高，[imageTop] 缩放后的图的上沿在可视区里的位置（图顶露出可视区上面时是正的）。
 * 不是长图回空。窗口的两头都夹在图里：拖过了头也只画到边上。
 */
internal fun longImageProgress(imageHeight: Float, viewHeight: Float, imageTop: Float): ImageProgress? {
    if (imageHeight <= 0f || viewHeight <= 0f || imageHeight <= viewHeight * 1.5f) return null
    val height = (viewHeight / imageHeight).coerceIn(0f, 1f)
    // 图顶正好在可视区上沿时算出来是 -0.0：夹成 +0.0，不然和 0 比相等是不等的
    val raw = -imageTop / imageHeight
    val top = if (raw <= 0f) 0f else raw.coerceAtMost(1f - height)
    return ImageProgress(top, height)
}

/** 进度标记停多久淡出：滚动或缩放时出现，手停下来 1 秒 */
internal const val PROGRESS_HOLD_MS = 1_000L

/** 读屏的触摸探索开着没有（系统的 AccessibilityManager；开着的时候看图器不隐藏控件）。变了跟着重组 */
@Composable
private fun rememberTouchExploration(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    val manager = remember {
        context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
    }
    var enabled by remember { mutableStateOf(manager?.isTouchExplorationEnabled == true) }
    DisposableEffect(manager) {
        val listener = android.view.accessibility.AccessibilityManager.TouchExplorationStateChangeListener { enabled = it }
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
    return enabled
}

@Composable
fun GalleryScreen(data: GalleryData, onClose: () -> Unit) {
    // A-4（AD04 / AD05）：查看器统一看原图、走安全地址——已验证主机的明文地址升级为 HTTPS，去掉压缩参数。
    // 在入口处做一次，帖子页和网页桥两个来路都适用；页序不变，起始页照旧对得上
    val urls = remember(data) {
        data.urls.map { io.github.deserthouse.sdgun.feature.thread.originalImageUrl(
            io.github.deserthouse.sdgun.feature.thread.resolveImageUrl(it)) }
    }
    // 批 A2 / A-14：保存、分享。存和分享的都是原图的字节（解码出来的位图降过采样，不能存）。
    // 取字节、落盘都不挂在组合的协程上：用户点了保存又把查看器关掉，文件照样存完；回来更新提示时组合已经不在，写状态是空操作。
    // 提示说的是「刚才那张」，不跟着页码走；序号在点下去的那一刻记下（批 V1-b）
    val context = androidx.compose.ui.platform.LocalContext.current
    var exporting by remember { mutableStateOf(false) }
    var exportNote by remember { mutableStateOf<String?>(null) }
    // 批 V1-b：查看器还开着没有。取字节、落盘不挂在组合上，查看器关了它们照样做完——保存照旧存完，
    // 分享则要看这个标记（见 [afterStaged]）
    val viewerOpen = remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        onDispose { viewerOpen.value = false }
    }
    fun export(save: Boolean, url: String, index: Int) {
        if (exporting) return
        exporting = true
        exportNote = null
        GalleryBitmapLoader.fetchBytes(url) { bytes ->
            val mime = bytes?.let { GalleryExport.sniffMime(it) }
            when {
                bytes == null -> {
                    exporting = false
                    exportNote = "原图没取到（超过 12 MB 或网络不通），请再试一次"
                }
                mime == null -> {
                    exporting = false
                    exportNote = "认不出这张图的格式，没有保存"
                }
                else -> {
                    val name = GalleryExport.fileNameFor(url, mime, GalleryExport.digest(bytes))
                    // 分享：后台只落盘，面板在主线程拉起
                    var staged: java.io.File? = null
                    GalleryExport.inBackground(
                        {
                            if (save) {
                                GalleryExport.saveToPictures(context.contentResolver, bytes, name, mime) != null
                            } else {
                                staged = GalleryExport.writeStaged(GalleryExport.shareDir(context), bytes, name)
                                true
                            }
                        },
                    ) { ok ->
                        exporting = false
                        if (!save && ok && staged != null) {
                            when (afterStaged(viewerOpen.value)) {
                                ShareStep.OPEN_PANEL -> context.startActivity(
                                    GalleryExport.shareIntent(GalleryExport.shareUri(context, staged!!), mime),
                                )
                                ShareStep.DROP -> staged!!.delete()
                            }
                        }
                        exportNote = when {
                            !ok && save -> "保存失败，请再试一次"
                            !ok && !save -> "打不开分享面板"
                            save -> savedNote(index, urls.size)
                            else -> null
                        }
                    }
                }
            }
        }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val pagerState = rememberPagerState(initialPage = data.startIndex) { urls.size }
        val scope = rememberCoroutineScope()
        // C4：全不透明背景（0.96 透底在浅色模式顶部露原页亮边）
        Box(
            Modifier
                .fillMaxSize()
                .background(androidx.compose.ui.graphics.Color.Black),
        ) {
            // 批 V2（A6）：控件组默认显示，单击切换；读屏开着时不隐藏
            val touchExploration = rememberTouchExploration()
            var chrome by remember { mutableStateOf(true) }
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                key = { "$it:" + urls[it] },
            ) { page ->
                GalleryPage(url = urls[page], onTap = { chrome = chromeAfterTap(chrome, touchExploration) })
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = chrome,
                enter = androidx.compose.animation.fadeIn(io.github.deserthouse.sdgun.core.designsystem.sdStateSpec()),
                exit = androidx.compose.animation.fadeOut(io.github.deserthouse.sdgun.core.designsystem.sdStateSpec()),
                modifier = Modifier.fillMaxSize(),
            ) {
            // 这一层只是控件组的容器，自己不吃触摸：控件之间的空白处点下去、单击落到图上
            Box(Modifier.fillMaxSize()) {
            // AV-03：按钮是可访问翻页入口，但不是手势修复的替代品
            if (pagerState.currentPage > 0) {
                IconButton(
                    onClick = {
                        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                    },
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(8.dp),
                ) {
                    // C4：半透明黑衬底——白底图上箭头仍可辨
                    Box(
                        Modifier
                            .size(40.dp)
                            .background(
                                androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f),
                                androidx.compose.foundation.shape.CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "上一张",
                            tint = androidx.compose.ui.graphics.Color(0xFFE6E9F2),
                        )
                    }
                }
            }
            if (pagerState.currentPage < data.urls.size - 1) {
                IconButton(
                    onClick = {
                        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                    },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .background(
                                androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f),
                                androidx.compose.foundation.shape.CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "下一张",
                            tint = androidx.compose.ui.graphics.Color(0xFFE6E9F2),
                        )
                    }
                }
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp),
            ) {
                Icon(Icons.Filled.Close, contentDescription = "关闭", tint = androidx.compose.ui.graphics.Color(0xFFE6E9F2))
            }
            // A-14：底部一行——保存、分享在左，序号在右
            Row(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val light = androidx.compose.ui.graphics.Color(0xFFE6E9F2)
                TextButton(
                    onClick = { export(save = true, url = urls[pagerState.currentPage], index = pagerState.currentPage + 1) },
                    enabled = !exporting,
                ) { Text("保存", color = light) }
                TextButton(
                    onClick = { export(save = false, url = urls[pagerState.currentPage], index = pagerState.currentPage + 1) },
                    enabled = !exporting,
                ) { Text("分享", color = light) }
                Spacer(Modifier.weight(1f))
                Text(
                    "${pagerState.currentPage + 1} / ${data.urls.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = light,
                    modifier = Modifier.padding(end = 10.dp),
                )
            }
            exportNote?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium,
                    color = androidx.compose.ui.graphics.Color(0xFFE6E9F2),
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 52.dp),
                )
            }
            }
            }
        }
    }
}

/** 长图右缘的进度标记：一条细轨道，亮的那一段是正在看的部分 */
@Composable
internal fun LongImageMark(progress: ImageProgress, modifier: Modifier = Modifier) {
    val track = 96.dp
    val thumb = with(androidx.compose.ui.platform.LocalDensity.current) {
        maxOf(8.dp.toPx(), track.toPx() * progress.height).toDp()
    }
    Box(
        modifier
            .width(3.dp)
            .height(track)
            .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.25f), androidx.compose.foundation.shape.CircleShape),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(thumb)
                .offset(y = track * progress.top)
                .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f), androidx.compose.foundation.shape.CircleShape),
        )
    }
}

/** 图片页加载状态机（AR-02）：三态互斥，重试真实重新发起请求 */
private enum class LoadState { LOADING, OK, FAILED }

@Composable
private fun GalleryPage(url: String, onTap: () -> Unit) {
    var bmp by remember(url) { mutableStateOf<Bitmap?>(null) }
    var state by remember(url) { mutableStateOf(LoadState.LOADING) }
    var attempt by remember(url) { mutableIntStateOf(0) }
    var scale by remember(url) { mutableStateOf(1f) }
    var offset by remember(url) { mutableStateOf(Offset.Zero) }
    // 批 V2（A6）：长图的进度标记——滚动或缩放时出现（[markerTick] 每动一下加一），停 [PROGRESS_HOLD_MS] 淡出
    var markerTick by remember(url) { mutableIntStateOf(0) }
    var markerVisible by remember(url) { mutableStateOf(false) }
    LaunchedEffect(markerTick) {
        if (markerTick > 0) {
            markerVisible = true
            kotlinx.coroutines.delay(PROGRESS_HOLD_MS)
            markerVisible = false
        }
    }
    var viewW by remember(url) { mutableIntStateOf(0) }
    var viewH by remember(url) { mutableIntStateOf(0) }

    LaunchedEffect(url, attempt) {
        if (state == LoadState.OK) return@LaunchedEffect
        state = LoadState.LOADING
        val req = attempt
        // AR-03：reqId 随 attempt 递增——快速翻页后旧任务的回调因代次不符被丢弃
        GalleryBitmapLoader.load(url, req, onReady = { b ->
            if (req == attempt) {
                bmp = b
                state = LoadState.OK
            }
        }, onError = {
            if (req == attempt) state = LoadState.FAILED
        })
    }
    // AV-07：离开页面/翻页换图时摘除本代次回调，迟到结果不再写已离开的组合状态
    DisposableEffect(url, attempt) {
        onDispose { GalleryBitmapLoader.cancel(url, attempt) }
    }

    Box(
        Modifier.fillMaxSize().onSizeChanged { viewW = it.width; viewH = it.height },
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = bmp
        when {
            bitmap != null -> Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    }
                    // AV-03：手势仲裁。detectTransformGestures 在 scale=1 时也消费单指
                    // 平移，HorizontalPager 永远拿不到水平滑动（反例：60 图帖横滑不翻页）。
                    // 规则：单指且未放大 → 不消费（事件放行给 Pager 翻页）；
                    // 多指捏合或已放大 → 消费并应用缩放/平移；缩回 1× 即归位让出翻页。
                    .pointerInput(url) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            // 批 V2（A6）：单击的判据——自始至终一个手指、没有走出触摸公差、按的时间不到长按；抬手时判
                            var multiSeen = false
                            var travelled = 0f
                            var held = 0L
                            do {
                                val event = awaitPointerEvent()
                                val multi = event.changes.count { it.pressed } > 1
                                if (multi) multiSeen = true
                                if (multi || scale > 1.01f) {
                                    val zoom = event.calculateZoom()
                                    val pan = event.calculatePan()
                                    val next = (scale * zoom).coerceIn(1f, 5f)
                                    scale = next
                                    offset = if (next > 1f) offset + pan else Offset.Zero
                                    if (zoom != 1f || pan != Offset.Zero) markerTick++
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) change.consume()
                                    }
                                }
                                // 翻页的手势会被 Pager 消费掉：量走了多远要看不管消没消费的位移，否则横滑翻页会被当成单击
                                event.changes.forEach { travelled += it.positionChangeIgnoreConsumed().getDistance() }
                                held = event.changes.last().uptimeMillis - down.uptimeMillis
                            } while (event.changes.any { it.pressed })
                            if (!multiSeen && travelled < viewConfiguration.touchSlop && held < viewConfiguration.longPressTimeoutMillis) {
                                onTap()
                            }
                        }
                    },
            )
            state == LoadState.FAILED -> FailureHint(attempt) { attempt++ }
            else -> CircularProgressIndicator()
        }
        // 批 V2（A6）：长图右缘的进度标记。ContentScale.Fit 居中：先按可视区缩到刚好放得下，再乘手势的缩放；
        // 图的上沿 = 居中时的上沿 + 手势的平移
        val loaded = bmp
        if (loaded != null && viewW > 0 && viewH > 0) {
            val fit = minOf(viewW.toFloat() / loaded.width, viewH.toFloat() / loaded.height)
            val drawn = loaded.height * fit * scale
            val progress = longImageProgress(drawn, viewH.toFloat(), (viewH - drawn) / 2f + offset.y)
            if (progress != null && markerVisible) {
                LongImageMark(progress, Modifier.align(Alignment.CenterEnd).padding(end = 6.dp).testTag("gallery_progress"))
            }
        }
    }
}

@Composable
private fun FailureHint(attempt: Int, retry: () -> Unit) {
    androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("加载失败", color = androidx.compose.ui.graphics.Color(0xFFE6E9F2))
        androidx.compose.material3.TextButton(onClick = retry) { Text("重试") }
        if (attempt > 0) Text("已重试 $attempt 次", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
