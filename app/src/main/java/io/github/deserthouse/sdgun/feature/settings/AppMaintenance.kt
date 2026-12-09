package io.github.deserthouse.sdgun.feature.settings

import io.github.deserthouse.sdgun.core.model.DebugFaultStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

/**
 * 设置页的「清除缓存」与「检查更新」（批 A2 / A-13）。
 * 这里的函数要么是纯函数，要么只在给定的目录上做文件操作，JVM 可测；碰安卓运行时的那几步在 SettingsScreen 里接。
 */
object AppCache {

    data class Size(val bytes: Long, val files: Int)

    /** 目录下所有文件加起来多大、有几个。目录不存在或读不了 = 0 */
    fun measure(dir: File): Size {
        var bytes = 0L
        var files = 0
        walk(dir, onEntry = { _, attrs ->
            if (!attrs.isDirectory) {
                bytes += attrs.size()
                files++
            }
        })
        return Size(bytes, files)
    }

    /**
     * 删掉目录里的全部内容，目录本身留着。返回删掉的文件数；删不掉的跳过。
     * 自底向上：先删文件，再删空出来的目录；目录里还有没删掉的东西就留着。
     */
    fun clear(dir: File): Int {
        var removed = 0
        val root = dir.toPath()
        walk(
            dir,
            onEntry = { p, _ ->
                if (runCatching { Files.delete(p) }.isSuccess) removed++
            },
            onDirAfter = { d ->
                // 走完最外层目录时也会回调到这里——目录本身留着，只删它下面空出来的子目录
                if (d != root) runCatching { Files.delete(d) }
            },
        )
        return removed
    }

    /** 走一遍目录。**不跟随符号链接**：链接本身当作一个条目，量的、删的都是链接，不会走到缓存目录外面去 */
    private fun walk(
        dir: File,
        onEntry: (Path, BasicFileAttributes) -> Unit,
        onDirAfter: (Path) -> Unit = {},
    ) {
        if (!dir.isDirectory) return
        runCatching {
            Files.walkFileTree(
                dir.toPath(),
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        onEntry(file, attrs)
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(d: Path, exc: IOException?): FileVisitResult {
                        onDirAfter(d)
                        return FileVisitResult.CONTINUE
                    }

                    // 单个条目读不了、删不了：跳过它，继续走
                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                        FileVisitResult.CONTINUE
                },
            )
        }
    }

    fun formatSize(bytes: Long): String {
        val b = bytes.coerceAtLeast(0)
        val kb = 1024.0
        val mb = kb * 1024
        val gb = mb * 1024
        return when {
            b < 1024 -> "$b B"
            b < mb -> String.format(Locale.US, "%.1f KB", b / kb)
            b < gb -> String.format(Locale.US, "%.1f MB", b / mb)
            else -> String.format(Locale.US, "%.1f GB", b / gb)
        }
    }
}

/**
 * 检查更新：读安卓公开仓的 Release 接口。**只在用户点「检查」时发一次请求**，不自动检查；
 * 请求不带任何信息（没有凭据、没有标识）。
 * 失败如实分开说：连不上（8 秒超时）、找不到发布页（404：仓库不可见，或者还没发布过版本）、被限流（403）、
 * GitHub 出错（别的状态码）、应答认不出。
 *
 * 仓库名是 `deserthouse`，与发布脚本的远端地址（`tests/push_android_repo.py` 的 REMOTE）一致。
 * 2026-12-08 这两个地址多写了一个 s（`desserthouse`），接口回 404——当时把它记成了「仓库对外 404」，
 * 对着发布脚本的远端地址核对后改在这里；JVM 测试钉住完整地址，上机脚本用发布脚本的远端地址拼出同一个地址来对。
 */
object UpdateCheck {

    const val LATEST_URL = "https://api.github.com/repos/deserthouse/sdgun-android-client/releases/latest"
    const val RELEASES_PAGE = "https://github.com/deserthouse/sdgun-android-client/releases"
    const val TIMEOUT_MS = 8000

    data class Release(val tag: String, val name: String, val apkUrl: String?, val pageUrl: String)

    enum class FailReason { OFFLINE, NOT_FOUND, RATE_LIMITED, SERVER, UNREADABLE, NO_BROWSER }

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val current: String) : State
        data class Available(val release: Release, val current: String) : State
        /** [code] 只在 SERVER 下有意义 */
        data class Failed(val reason: FailReason, val code: Int = 0) : State
    }

    /** 一次请求拿到的回应 */
    sealed interface Answer {
        data class Ok(val body: String) : Answer

        /** 拿到了 HTTP 回应，但状态码不是 200 */
        data class Status(val code: Int) : Answer

        /** 没拿到回应：连不上、超时、请求发不出去 */
        data object Offline : Answer
    }

    /** Release 接口的应答 → 版本。不是 JSON 对象、没有版本号、或者对象是别的样子的，都算认不出 */
    fun parse(json: String?): Release? {
        val o = try {
            JSONObject(json ?: return null)
        } catch (e: JSONException) {
            return null
        }
        val tag = o.optString("tag_name").trim()
        if (tag.isEmpty()) return null
        // 只认 https 的 apk 资产
        var apk: String? = null
        val assets = o.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val url = a.optString("browser_download_url")
                if (a.optString("name").endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                    apk = url
                    break
                }
            }
        }
        return Release(tag, o.optString("name").trim(), apk, o.optString("html_url").trim())
    }

    /** 「v2.6.0」「2.10」「2.6」→ 整数段。带别的字符（预发布后缀、文字）= 认不出 */
    private fun versionParts(v: String): List<Int>? {
        val s = v.trim().removePrefix("v").removePrefix("V")
        if (s.isEmpty()) return null
        return s.split('.').map { it.toIntOrNull() ?: return null }
    }

    /** candidate 比 current 新？逐段按整数比，位数少的按 0 补。任何一边认不出都是「不比它新」 */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = versionParts(candidate) ?: return false
        val b = versionParts(current) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** 回应 → 结论。没拿到、拿到了不是 200、拿到了但看不懂，各是各的失败 */
    fun decide(current: String, answer: Answer): State = when (answer) {
        Answer.Offline -> State.Failed(FailReason.OFFLINE)
        is Answer.Status -> State.Failed(
            when (answer.code) {
                404 -> FailReason.NOT_FOUND
                403 -> FailReason.RATE_LIMITED
                else -> FailReason.SERVER
            },
            answer.code,
        )
        is Answer.Ok -> {
            val release = answer.body.takeIf { it.isNotBlank() }?.let { parse(it) }
            when {
                release == null -> State.Failed(FailReason.UNREADABLE)
                isNewer(release.tag, current) -> State.Available(release, current)
                else -> State.UpToDate(current)
            }
        }
    }

    /** 「去下载」交给浏览器的地址：发布页优先（上面有说明和校验值），其次 apk，都没有就去仓库的发布列表 */
    fun downloadUrl(release: Release): String =
        release.pageUrl.takeIf { it.startsWith("https://") }
            ?: release.apkUrl
            ?: RELEASES_PAGE

    /** 检查一次。[get] 取数（JVM 测试与调试包的假应答经它替换）；默认走网络 */
    suspend fun check(current: String, get: suspend (String) -> Answer = ::httpGet): State {
        val answer = when (debugFixture) {
            FIXTURE_AVAILABLE -> Answer.Ok(releaseBody("v9.9.9", "9.9.9"))
            FIXTURE_UPTODATE -> Answer.Ok(releaseBody("v$current", current))
            FIXTURE_NOT_FOUND -> Answer.Status(404)
            FIXTURE_FAIL -> Answer.Offline
            else -> try {
                get(LATEST_URL)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Answer.Offline
            }
        }
        return decide(current, answer)
    }

    private suspend fun httpGet(url: String): Answer = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            // GitHub 的接口要求请求带 User-Agent，否则直接拒绝
            conn.setRequestProperty("User-Agent", "SDGun-Android-Client")
            val code = conn.responseCode
            if (code != 200) Answer.Status(code)
            else Answer.Ok(conn.inputStream.use { it.bufferedReader().use { r -> r.readText() } })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Answer.Offline
        } finally {
            conn?.disconnect()
        }
    }

    // 调试包的假应答（上机脚本经故障广播设，与别的故障注入同一套落盘 / 装回）。正式包里永远是 null，照常走网络
    private val FIXTURES = setOf(FIXTURE_AVAILABLE, FIXTURE_UPTODATE, FIXTURE_NOT_FOUND, FIXTURE_FAIL)
    private const val FIXTURE_AVAILABLE = "available"       // 有新版本 v9.9.9
    private const val FIXTURE_UPTODATE = "uptodate"         // 最新就是当前版本
    private const val FIXTURE_NOT_FOUND = "notfound"        // 接口回 404（仓库不可见，或还没有发布过版本）
    private const val FIXTURE_FAIL = "fail"                 // 连不上

    private fun releaseBody(tag: String, name: String): String =
        """{"tag_name":"$tag","name":"$name","html_url":"$RELEASES_PAGE","assets":[]}"""

    @Volatile
    var debugFixture: String? = null
        private set

    fun setDebugFixture(kind: String?) {
        debugFixture = kind?.takeIf { it in FIXTURES }
        DebugFaultStore.save(DebugFaultStore.UPDATE, debugFixture)
    }

    /** 新进程起来时把上一次落盘的假应答装回来；已经是非空就不动 */
    fun restoreDebugFixture() {
        if (debugFixture != null) return
        debugFixture = DebugFaultStore.take(DebugFaultStore.UPDATE)?.takeIf { it in FIXTURES }
    }
}

/** 「检查更新」那一行的说明文字 */
internal fun updateSummary(state: UpdateCheck.State): String = when (state) {
    UpdateCheck.State.Idle -> "只在你点「检查」时向 GitHub 发一次不带任何信息的请求，不自动检查"
    UpdateCheck.State.Checking -> "正在检查…"
    is UpdateCheck.State.UpToDate -> "已是最新版本（${state.current}）"
    is UpdateCheck.State.Available -> {
        val name = state.release.name.trim()
        val shown = if (name.isEmpty() || state.release.tag.trimStart('v', 'V') == name) "" else " $name"
        "有新版本 ${state.release.tag}$shown，到发布页下载"
    }
    is UpdateCheck.State.Failed -> when (state.reason) {
        UpdateCheck.FailReason.OFFLINE -> "检查失败：连不上 GitHub，请稍后再试"
        UpdateCheck.FailReason.NOT_FOUND -> "检查失败：找不到发布页（仓库不可见，或还没有发布过版本）"
        UpdateCheck.FailReason.RATE_LIMITED -> "检查失败：GitHub 暂时限流，请过一会儿再试"
        UpdateCheck.FailReason.SERVER -> "检查失败：GitHub 暂时出错（HTTP ${state.code}）"
        UpdateCheck.FailReason.UNREADABLE -> "检查失败：发布页的应答认不出"
        UpdateCheck.FailReason.NO_BROWSER -> "没能打开浏览器，请自行到 GitHub 的发布页下载"
    }
}

/**
 * 清掉内存里的图片缓存（列表与头像、查看器、帖子大图、本地缩略图，共四处）。只丢引用、不 recycle——
 * 正显示在屏幕上的位图还被各自的组合拿着，照常显示；滚回来时重新取。
 */
fun clearImageCaches() {
    io.github.deserthouse.sdgun.core.image.SdImages.clearMemory()
    io.github.deserthouse.sdgun.feature.media.GalleryBitmapLoader.clearMemory()
    io.github.deserthouse.sdgun.feature.thread.clearPostImageCache()
    io.github.deserthouse.sdgun.feature.thread.clearLocalThumbCache()
}
