package io.github.deserthouse.sdgun.core.image

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 小图加载器：头像、板块图标、表情、封面都走这里。进程内 LRU 缓存 + 同一地址并发合并。
 * 取不到时自动重试几次，间隔逐次拉长；用完就停，隔一分钟再有请求才从头来（A-23，Codex AND-04：
 * 旧实现失败后一分钟内不再重取，而一分钟过后也不会自己再取——图片一直留在屏上就永远是占位）。
 * 地址一律先过 [normalizeImageUrl]；解码按最长边 [maxEdge] 降采样。
 * 帖子正文的大图仍走 `feature.thread.PostImage`（它有自己的失败说明与重试）。
 */
object SdImages {
    /** 自动重试的间隔（毫秒），按失败次数依次取；用完为止 */
    val BACKOFF_MS = longArrayOf(1_500, 4_000, 10_000, 25_000)

    /** 失败后隔这么久再有请求，就当作新的开始（列表滚出滚回、重新进页） */
    const val FAILED_RESET_MS = 60_000L

    /**
     * 纯函数：上一次失败之后要不要再自动取一次。[failures]=已经连续失败几次，[sinceFailureMs]=离上次失败多久。
     * 返回这次取之前要等多久；负数=不再自动取（等用户点重试，或隔 [FAILED_RESET_MS] 再来）。
     */
    fun retryDelayMs(failures: Int, sinceFailureMs: Long): Long {
        if (failures <= 0) return 0
        if (sinceFailureMs >= FAILED_RESET_MS) return 0
        val index = failures - 1
        if (index >= BACKOFF_MS.size) return -1
        return (BACKOFF_MS[index] - sinceFailureMs).coerceAtLeast(0)
    }

    private val cache = object : android.util.LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val inflight = HashMap<String, Deferred<Bitmap?>>()

    /** 取不到的地址 → 连续失败了几次、上次失败的时刻（毫秒） */
    private class Failure(var count: Int, var at: Long)

    private val failed = HashMap<String, Failure>()
    private const val UA = "Mozilla/5.0 (Linux; Android 16; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"

    // debug 构建的故障注入（广播接收器只在 debug 构建注册，见 MainActivity）：接下来这么多次取图直接当失败。
    // 写完落盘（上机脚本先注入、再冷启），新进程起来时由 restoreDebugFault 装回来
    @Volatile
    var debugFailNext: Int = 0
        private set

    fun setDebugFault(count: Int) {
        debugFailNext = count.coerceAtLeast(0)
        io.github.deserthouse.sdgun.core.model.DebugFaultStore.save(
            io.github.deserthouse.sdgun.core.model.DebugFaultStore.IMAGE,
            debugFailNext.takeIf { it > 0 }?.toString(),
        )
    }

    fun restoreDebugFault() {
        if (debugFailNext != 0) return
        debugFailNext = io.github.deserthouse.sdgun.core.model.DebugFaultStore.take(
            io.github.deserthouse.sdgun.core.model.DebugFaultStore.IMAGE,
        )?.toIntOrNull() ?: 0
    }

    private fun key(url: String, maxEdge: Int) = "$url#$maxEdge"

    fun peek(url: String?, maxEdge: Int = 512): Bitmap? {
        val u = normalizeImageUrl(url) ?: return null
        return cache.get(key(u, maxEdge))
    }

    /** 用户点了「重试」：清掉这个地址的失败记录，下次 [load] 立刻取 */
    fun forgetFailure(url: String?, maxEdge: Int = 512) {
        val u = normalizeImageUrl(url) ?: return
        synchronized(failed) { failed.remove(key(u, maxEdge)) }
    }

    /**
     * 批次号：每清一次失败记录加一。屏上的图组件（[RemoteImage]）看着它——变了就把还空着的重新取。
     * 下拉刷新（B1PullToRefresh）和刷新失败后的「重试」清记录时，不用每一页各自给图组件接线。
     */
    internal val retryEpoch = androidx.compose.runtime.mutableLongStateOf(0L)

    /**
     * 批 A2：清掉全部失败记录。列表的下拉刷新调——卡片上的图不叠「点击重试」，刷新就是手动重试：
     * 自动重试用完还空着的图位，刷新之后立刻重新取（不清的话，一分钟内的刷新还是空着，
     * 而且列表刷新前后是同一批行，图组件不会重建、也就不会再取）。
     */
    fun resetFailures() {
        synchronized(failed) { failed.clear() }
        retryEpoch.longValue++
    }

    /** 这个地址现在取之前要等多久（0 = 马上，负数 = 不再自动取）。只查表，不发请求；JVM 可测 */
    internal fun retryWait(url: String, maxEdge: Int, now: Long): Long = synchronized(failed) {
        val f = failed[key(url, maxEdge)] ?: return@synchronized 0L
        retryDelayMs(f.count, now - f.at)
    }

    /** 记一次取图结果：取到清记录，没取到累计次数。取数的协程里调；JVM 测试直接调它摆失败记录 */
    internal fun noteResult(url: String, maxEdge: Int, ok: Boolean, now: Long) {
        val k = key(url, maxEdge)
        synchronized(failed) {
            if (ok) failed.remove(k) else {
                val f = failed[k]
                if (f == null) failed[k] = Failure(1, now) else {
                    f.count++
                    f.at = now
                }
            }
        }
    }

    /** 换了头像之后调一下：新旧两个地址只要还在缓存里就清掉，下次显示重新取（服务端若回同一个地址，也不会一直画旧图） */
    fun evict(url: String?) {
        val u = normalizeImageUrl(url) ?: return
        val prefix = "$u#"
        for (k in cache.snapshot().keys.filter { it.startsWith(prefix) }) cache.remove(k)
    }

    /** 批 A2 / A-13：「清除缓存」时清空内存里的图片。只丢引用、不 recycle（正显示在屏幕上的位图还被各自的组合拿着） */
    fun clearMemory() = cache.evictAll()

    /**
     * 取一张图。失败不会立刻返回：留在画面上的组件会按退避间隔再试，直到取到、自动重试用完，或者组件离开画面
     * （调用方的协程被取消）——所以重试只发生在图片真的还显示着的时候，离开画面后既没有多余请求，也没有迟到回写。
     */
    suspend fun load(url: String?, maxEdge: Int = 512): Bitmap? {
        val u = normalizeImageUrl(url) ?: return null
        val k = key(u, maxEdge)
        while (true) {
            cache.get(k)?.let { return it }
            val wait = retryWait(u, maxEdge, android.os.SystemClock.elapsedRealtime())
            if (wait < 0) return null
            if (wait > 0) kotlinx.coroutines.delay(wait)
            // 失败记录是在真正发请求的那个协程里写的：同一张图同时有几个组件在等，也只算一次失败
            val job = lock.withLock {
                inflight[k] ?: scope.async {
                    val b = fetch(u, maxEdge)
                    noteResult(u, maxEdge, b != null, android.os.SystemClock.elapsedRealtime())
                    b
                }.also { inflight[k] = it }
            }
            val bmp = try {
                job.await()
            } finally {
                lock.withLock { inflight.remove(k) }
            }
            if (bmp != null) {
                cache.put(k, bmp)
                return bmp
            }
        }
    }

    private fun fetch(url: String, maxEdge: Int): Bitmap? {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val got = fetchInner(url, maxEdge)
        val bmp = got?.bitmap
        // 调试包：每次取图记一行（结果、耗时、主机、地址），上机探针量「图多久到齐」用，排查时也靠它分清取的是哪一张；
        // 失败那行本来就带地址。正式包不记。批 F 起末尾多两项：正文的字节数、取的是不是图床缩过的那一份
        if (io.github.deserthouse.sdgun.BuildConfig.DEBUG) {
            android.util.Log.d(
                "SdImages",
                "done ${if (bmp != null) "ok" else "fail"} ${android.os.SystemClock.elapsedRealtime() - t0}ms " +
                    runCatching { java.net.URL(url).host }.getOrDefault("?") + " " + (got?.url ?: url).take(140) +
                    (if (got != null) " bytes=${got.bytes}" else "") + (if (got?.resized == true) " resized" else ""),
            )
        }
        return bmp
    }

    private class Fetched(val bitmap: Bitmap, val bytes: Int, val url: String, val resized: Boolean)

    private fun fetchInner(url: String, maxEdge: Int): Fetched? = try {
        if (debugFailNext > 0) {
            debugFailNext--
            // 这份故障已经在活着的进程里用上了，落盘的那份只留给「注入后冷启」的情况，用掉就删
            io.github.deserthouse.sdgun.core.model.DebugFaultStore.save(
                io.github.deserthouse.sdgun.core.model.DebugFaultStore.IMAGE, null,
            )
            throw java.io.IOException("debug fault")
        }
        val conn = openImageConnection(url, 8000, 12000, UA)
        // 大图（批 F，K 项）：先只看响应头里的正文长度，到线就断开、改取向图床要缩好的那一份——原地址的正文一个字节都没读。
        // 缩过的那一份取不到（响应码不对、读到一半断了）就退回原地址
        val alt = if (conn.responseCode >= 400) null else resizedUrlForLargeImage(url, conn.contentLengthLong, maxEdge)
        if (alt == null) {
            readAndDecode(conn, url, maxEdge, resized = false)
        } else {
            conn.disconnect()
            val small = runCatching {
                readAndDecode(openImageConnection(alt, 8000, 12000, UA), alt, maxEdge, resized = true)
            }.getOrNull()
            small ?: readAndDecode(openImageConnection(url, 8000, 12000, UA), url, maxEdge, resized = false)
        }
    } catch (e: Exception) {
        android.util.Log.d("SdImages", "fetch fail ${url.take(90)} -> ${e.javaClass.simpleName}: ${e.message}")
        null
    }

    /** 从打开的连接读正文、按 [maxEdge] 解码；用完断开。响应码 ≥ 400 返回 null */
    private fun readAndDecode(
        conn: java.net.HttpURLConnection,
        target: String,
        maxEdge: Int,
        resized: Boolean,
    ): Fetched? = try {
        if (conn.responseCode >= 400) {
            null
        } else {
            val bytes = conn.inputStream.use { it.readBytes() }
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val opts = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
            }
            val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            bmp?.let { Fetched(it, bytes.size, target, resized) }
        }
    } finally {
        conn.disconnect()
    }

    /** 支持按地址参数现缩一份的两个图床（都是七牛；2027-01-01 在宿主上量的：`imageView2/0/w/N/h/N` = 等比缩到 N×N 以内、
     *  不裁剪、小图不放大——640×7075 的长图缩到 65×719、548 KB 变 12.8 KB；64×28 的小图原样）。头像主机与站内附件不认 */
    private val RESIZABLE_IMAGE_HOSTS = setOf("picapp.sdgun.net", "sdgun.ymgames.com.cn")

    /** 缩略图的正文超过这个字节数的，改取向图床要缩好的那一份（列表现有的图多在几十到几百 KB，长图、原图直出的才过线） */
    const val LARGE_IMAGE_BYTES = 500_000L

    /** 只给缩略图一档用（头像、封面、表情、卡片的图，边长不超过 512）；更大的边不替用户省这个 */
    private const val RESIZE_MAX_EDGE = 512

    /**
     * 大图缩略图的取法（纯函数，JVM 可测）。图床认缩图参数、是缩略图一档、响应头给的正文长度到 [LARGE_IMAGE_BYTES] 时，
     * 返回同一张图缩到 (2·[maxEdge]−1)×(2·[maxEdge]−1) 以内的地址；其余情况返回 null（照原地址取）。
     * 为什么是 2 倍减 1：原来整张取回来按 [sampleSize] 解出来的最长边落在 [maxEdge, 2·maxEdge) 里；缩过的图最长边
     * 不超过 2·maxEdge−1，[sampleSize] 对它不再往小里采样，解出来的不比原来的差，占的内存也不超过原来的上界。
     * 正文长度不知道（没有 Content-Length）、地址上已经带过缩图参数、别的图床：都不管。
     */
    fun resizedUrlForLargeImage(url: String, contentLength: Long, maxEdge: Int): String? {
        if (contentLength < LARGE_IMAGE_BYTES || maxEdge <= 0 || maxEdge > RESIZE_MAX_EDGE) return null
        if ("imageView2" in url || "imageMogr2" in url) return null
        val u = runCatching { java.net.URL(url) }.getOrNull() ?: return null
        if (u.host !in RESIZABLE_IMAGE_HOSTS) return null
        // 只认图片的扩展名：同一个图床也放视频（接口的行里就有几 MB 的 mp4），给视频地址缀上缩图参数取不回来
        val path = u.path.lowercase()
        if (IMAGE_EXTENSIONS.none { path.endsWith(it) }) return null
        val n = 2 * maxEdge - 1
        return url + (if ('?' in url) "&" else "?") + "imageView2/0/w/$n/h/$n"
    }

    private val IMAGE_EXTENSIONS = listOf(".jpg", ".jpeg", ".png", ".webp", ".gif")

    /**
     * 打开图片连接并跟完跳转，返回最后一站的连接（调用方读响应码和正文，用完 disconnect）。
     * 不让 HttpURLConnection 自己跟：站点会把一部分 https 缩略图地址 302 到明文
     * （`http://bbs.sdgun.com.cn/./data/attachment/image/…`），内置的跟法跟过去就被应用自己的安全配置拦掉，
     * 而那个地址走 https 是 200、字节相同（2026-12-03 实测「最新」前两页 40 张封面里 3 张如此——它们一直是留白框）。
     * 每一站都过 [resolveRedirectUrl]：它返回 null、或跳转超过 [MAX_IMAGE_REDIRECTS] 次，抛 IOException。
     * [userAgent] 为 null 时用系统默认值（帖子正文图一直是）。
     */
    internal fun openImageConnection(
        url: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        userAgent: String?,
    ): java.net.HttpURLConnection {
        var current = url
        repeat(MAX_IMAGE_REDIRECTS) {
            val conn = java.net.URL(current).openConnection() as java.net.HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            if (userAgent != null) conn.setRequestProperty("User-Agent", userAgent)
            val code = conn.responseCode
            // 内置跟法认的也是这五种；304 之类照旧交给调用方当普通响应处理
            if (code !in REDIRECT_CODES) return conn
            val location = conn.getHeaderField("Location")
            conn.disconnect()
            current = resolveRedirectUrl(current, location)
                ?: throw java.io.IOException("redirect to a cleartext address the app does not permit: $location")
        }
        throw java.io.IOException("too many redirects")
    }

    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    /** 让解码后的最长边不小于 maxEdge（保证清晰）同时尽量小：采样率取 2 的幂（纯函数，JVM 可测） */
    fun sampleSize(width: Int, height: Int, maxEdge: Int): Int {
        val longest = maxOf(width, height)
        if (longest <= 0 || maxEdge <= 0) return 1
        var sample = 1
        while (longest / (sample * 2) >= maxEdge) sample *= 2
        return sample
    }
}

/**
 * 取到真图就画图；没给地址或还没取到时画 [fallback]。[modifier] 由调用方给尺寸与点击等语义。
 * 取不到时留在画面上会自动重试（见 [SdImages.load]）；用完之后的手动重试是所在列表的下拉刷新（批 A2）。
 * [retryLabel] 给大图用——自动重试用完后在占位上叠「点击重试」。
 * 小图（头像、表情、缩略图）不叠：它们多半本身就在一个可点的行里，点一下却变成重试会出乎意料。
 * [contentScale] 缺省是裁满格子；聚焦页的轮播 / 横幅给 Fit——图在槽位里等比放下、不裁（批 5，审查报告 §三十八 38.2）。
 */
@Composable
fun RemoteImage(
    url: String?,
    modifier: Modifier = Modifier,
    shape: Shape,
    contentDescription: String? = null,
    maxEdge: Int = 512,
    retryLabel: Boolean = false,
    contentScale: ContentScale = ContentScale.Crop,
    fallback: @Composable () -> Unit,
) {
    // 调试包的设计样本页（批 V2 T0，审查报告 §三十四 34.7）：地址以 sample:// 开头的图是本地的色块，不出网、不进缓存
    if (SampleImages.isSample(url)) {
        Box(modifier.clip(shape).background(SampleImages.colorFor(url!!)))
        return
    }
    var bmp by remember(url, maxEdge) { mutableStateOf(SdImages.peek(url, maxEdge)) }
    var failed by remember(url, maxEdge) { mutableStateOf(false) }
    var attempt by remember(url, maxEdge) { androidx.compose.runtime.mutableIntStateOf(0) }
    // 下拉刷新清了失败记录（[SdImages.resetFailures]）：批次号一变，还空着的图重新取；已经取到的不受影响
    val epoch = SdImages.retryEpoch.longValue
    LaunchedEffect(url, maxEdge, attempt, epoch) {
        if (bmp == null) {
            // 组件离开画面时这个协程被取消，走不到赋值——没有迟到回写
            val b = SdImages.load(url, maxEdge)
            if (b != null) bmp = b else failed = true
        }
    }
    val b = bmp
    if (b != null) {
        Image(
            bitmap = b.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier.clip(shape),
        )
    } else {
        // 调试包：给了地址的图位还在取时描一圈琥珀色、取失败时描一圈红色（2026-12-12）。两种情况画的占位一模一样，单张截图
        // 分不出来「滚动之后马上截、图还在取」和「取失败」（2.6.2 的证据截图里三处空位都要另截一张才能分清）。
        // 没给地址的（本来就该画占位，比如没有头像的人）不描。正式包不描
        val probe = if (io.github.deserthouse.sdgun.BuildConfig.DEBUG && url != null) {
            Modifier.border(2.dp, if (failed) Color(0xFFF44336) else Color(0xFFFFC107), shape)
        } else Modifier
        Box(modifier.clip(shape).then(probe), contentAlignment = Alignment.Center) {
            fallback()
            if (failed && retryLabel && url != null) {
                Box(
                    Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = 0.38f))
                        .clickable {
                            SdImages.forgetFailure(url, maxEdge)
                            failed = false
                            attempt++
                        }
                        .semantics { this.contentDescription = "图片没加载出来，点击重试" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("点击重试", style = MaterialTheme.typography.labelMedium, color = Color.White)
                }
            }
        }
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
            avatarLetter(name),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 头像圆标里的那一个字（纯函数，JVM 可测）：名字里第一个不是标点的字。
 * 名字以括号、引号、空格开头时原来直接取第一个字——圆里画的是一个括号（2026-12-10，已知第 7 项）。
 * 字母、数字、汉字都算字；一个字都没有的（只有符号、表情）取第一个不是空白的；空的回「?」。
 */
internal fun avatarLetter(name: String?): String {
    if (name.isNullOrBlank()) return "?"
    name.firstOrNull { it.isLetterOrDigit() }?.let { return it.toString() }
    // 一个字都没有的：表情这类符号可以当首字，标点和空白跳过。表情在字符串里占两个字符，要成对取
    var i = 0
    while (i < name.length) {
        val c = name[i]
        val skipped = when (Character.getType(c).toByte()) {
            Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
            Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
            Character.OTHER_PUNCTUATION, Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR,
            Character.PARAGRAPH_SEPARATOR -> true
            else -> false
        }
        if (!skipped) {
            return if (c.isHighSurrogate() && i + 1 < name.length && name[i + 1].isLowSurrogate()) {
                name.substring(i, i + 2)
            } else c.toString()
        }
        i++
    }
    return "?"
}

/**
 * 调试包的设计样本页用的图（批 V2 T0，审查报告 §三十四 34.7）：地址以 [SCHEME] 开头的不出网，画一块按地址定下的颜色。
 * 只有调试包认——正式包里这种地址走普通的取图。颜色是纯函数，JVM 可测。
 */
object SampleImages {
    const val SCHEME = "sample://"

    private val PALETTE = listOf(
        0xFFB35C6A, 0xFF5C8A6A, 0xFF5F7DB3, 0xFFB0894A,
        0xFF8A6AB3, 0xFF4A9AA6, 0xFFA65F86, 0xFF7A8A4A,
    )

    fun isSample(url: String?): Boolean =
        io.github.deserthouse.sdgun.BuildConfig.DEBUG && url != null && url.startsWith(SCHEME)

    /** 颜色按地址最后一段定：是数字就按数字，不是就按整段的散列；同一个地址永远是同一块颜色 */
    fun colorFor(url: String): Color {
        require(url.startsWith(SCHEME)) { "not a sample address: $url" }
        val last = url.trimEnd('/').substringAfterLast('/')
        val n = last.toIntOrNull() ?: (url.hashCode() and Int.MAX_VALUE)
        return Color(PALETTE[((n % PALETTE.size) + PALETTE.size) % PALETTE.size])
    }
}
