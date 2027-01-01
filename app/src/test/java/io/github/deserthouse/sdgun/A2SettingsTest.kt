package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.feature.settings.AppCache
import io.github.deserthouse.sdgun.feature.settings.UpdateCheck
import io.github.deserthouse.sdgun.feature.settings.updateSummary
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 批 A2 组五（设置补全，docs/official_gap_audit_2026-11-30.md §十五 A-13）里不碰安卓运行时的那几步：
 * 缓存目录的大小统计与清空、大小文字；更新检查的版本比较、Release 应答解析、各种回应的结论与说明文字。
 * 真正清网页组件的缓存、清内存里的图片缓存、连 GitHub、拉起浏览器只能在设备上核（上机脚本）。
 */
class A2SettingsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun resetFixture() {
        UpdateCheck.setDebugFixture(null)
    }

    private fun touch(path: String, bytes: Int): File =
        File(path).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(bytes)) }

    private fun ok(json: String) = UpdateCheck.Answer.Ok(json)

    // ── ① 清除缓存 ──

    @Test
    fun `cache size adds up every file under the folder, nested ones too`() {
        val cache = tmp.newFolder("cache")
        touch(File(cache, "WebView/Default/HTTP Cache/a").path, 100)
        touch(File(cache, "WebView/Default/HTTP Cache/b").path, 250)
        touch(File(cache, "shared/x.jpg").path, 12)
        touch(File(cache, "top.bin").path, 5)
        assertEquals(AppCache.Size(367, 4), AppCache.measure(cache))
    }

    @Test
    fun `cache size of a missing folder is zero`() {
        assertEquals(AppCache.Size(0, 0), AppCache.measure(File(tmp.root, "no-such-dir")))
        assertEquals(AppCache.Size(0, 0), AppCache.measure(tmp.newFolder("empty")))
    }

    @Test
    fun `clearing the cache removes the contents and keeps the folder itself`() {
        val cache = tmp.newFolder("cache")
        touch(File(cache, "WebView/Default/HTTP Cache/a").path, 100)
        touch(File(cache, "shared/x.jpg").path, 12)
        assertEquals(2, AppCache.clear(cache))
        assertTrue(cache.isDirectory)
        assertEquals(0, cache.listFiles()!!.size)
        assertEquals(AppCache.Size(0, 0), AppCache.measure(cache))
        // 空目录再清一次不报错
        assertEquals(0, AppCache.clear(File(tmp.root, "no-such-dir")))
    }

    @Test
    fun `clearing never follows a link out of the cache folder`() {
        val cache = tmp.newFolder("cache")
        val outside = tmp.newFolder("outside")
        touch(File(outside, "keep.txt").path, 7)
        val link = File(cache, "link")
        val created = runCatching {
            java.nio.file.Files.createSymbolicLink(link.toPath(), outside.toPath())
        }.isSuccess
        if (!created) return   // 这台机器不让建符号链接（Windows 要开发者模式）：这条在这里没法验
        // 对照：顺着目录递归删的写法（File.deleteRecursively）会跟着链接删到缓存目录外面
        val naive = tmp.newFolder("naive")
        val naiveOutside = tmp.newFolder("naive_outside")
        touch(File(naiveOutside, "keep.txt").path, 7)
        java.nio.file.Files.createSymbolicLink(File(naive, "link").toPath(), naiveOutside.toPath())
        naive.deleteRecursively()
        assertFalse(File(naiveOutside, "keep.txt").exists())
        AppCache.clear(cache)
        assertTrue(File(outside, "keep.txt").isFile)
        assertFalse(link.exists())
    }

    @Test
    fun `size text uses bytes below a kilobyte and one decimal above`() {
        assertEquals("0 B", AppCache.formatSize(0))
        assertEquals("512 B", AppCache.formatSize(512))
        assertEquals("1.5 KB", AppCache.formatSize(1536))
        assertEquals("12.0 MB", AppCache.formatSize(12L * 1024 * 1024))
        assertEquals("1.2 GB", AppCache.formatSize(1200L * 1024 * 1024))
    }

    // ── 说明文字里的主机清单 ──

    @Test
    fun `the hosts named in the settings note are exactly the hosts named in the source`() {
        // 关闭条件「说明文字里的域名逐个对源码核」落成断言：以后源码里接入新的主机，这里会红，提醒同步改说明
        val text = StringBuilder()
        fun read(f: File) {
            if (f.isDirectory) f.listFiles()!!.forEach { read(it) }
            else if (f.extension in setOf("kt", "xml", "js", "css", "json", "html")) text.append(f.readText())
        }
        listOf(File("src/main/java"), File("src/main/res"), File("src/main/assets")).forEach { read(it) }
        // 模式里的命名空间不是主机；github.com 是「去下载」交给浏览器打开发布页的地址，应用自己不连接
        // www.example.com 是设计样本页里外链对话框的样本地址（批 V2）：只画在对话框里，应用不连接
        // s.wsxc.cn 是设计样本页里轮播「广告」角标的样本地址（批 5）：只画在样本页里，应用不连接
        val notConnected = setOf("schemas.android.com", "www.w3.org", "github.com", "www.example.com", "s.wsxc.cn")
        // 两处写主机的地方：源码与资源里带协议前缀的地址；网络安全配置里逐个放行明文的主机（那里不带协议前缀）
        val inCode = (
            Regex("""https?://([A-Za-z0-9.-]+)""").findAll(text).map { it.groupValues[1] } +
                Regex("""<domain[^>]*>([A-Za-z0-9.-]+)</domain>""").findAll(text).map { it.groupValues[1] }
            )
            .map { it.lowercase() }
            .filter { it !in notConnected }
            .toSortedSet()
        // shuidan.app1.magcloud.net（批 5）：聚焦页「常用工具」里的打卡签到那一类 H5 页面，登录后在应用内的网页里打开
        assertEquals(
            sortedSetOf(
                "app.sdgun.com.cn", "mag1.sdgun.net", "bbs.sdgun.com.cn", "picapp.sdgun.net", "sdgun.ymgames.com.cn",
                "shuidan.app1.magcloud.net", "uc.qbox.me", "upload.qiniup.com", "api.github.com", "vmall.hhg365.cn",
            ),
            inCode,
        )
        // 批 V1-b（2026-12-22）：主机清单的说明收进了 AboutCopy（AboutPage.kt），设置页的「关于」卡与关于页都从那里取
        val note = File("src/main/java/io/github/deserthouse/sdgun/feature/settings/AboutPage.kt").readText() +
            File("src/main/java/io/github/deserthouse/sdgun/feature/settings/SettingsScreen.kt").readText()
        for (h in inCode) assertTrue("源码里有 $h，设置页的说明里没写", note.contains(h))
    }

    // ── 「检查更新」那一行的文字 ──

    @Test
    fun `the update line says what happened, and never claims a new version on a failure`() {
        assertEquals("只在你点「检查」时向 GitHub 发一次不带任何信息的请求，不自动检查", updateSummary(UpdateCheck.State.Idle))
        assertEquals("正在检查…", updateSummary(UpdateCheck.State.Checking))
        assertEquals("已是最新版本（2.5.0）", updateSummary(UpdateCheck.State.UpToDate("2.5.0")))
        assertEquals(
            "有新版本 v9.9.9 9.9.9 正式版，到发布页下载",
            updateSummary(UpdateCheck.State.Available(UpdateCheck.Release("v9.9.9", "9.9.9 正式版", null, "https://x"), "2.5.0")),
        )
        // 名字和版本号是一回事时不重复写
        assertEquals(
            "有新版本 v9.9.9，到发布页下载",
            updateSummary(UpdateCheck.State.Available(UpdateCheck.Release("v9.9.9", "9.9.9", null, "https://x"), "2.5.0")),
        )
        // 五种失败各有各的说法。分开报的起因是 2026-12-08 的上机：当时仓库名拼错了（见 UpdateCheck 的说明），
        // 接口回 404，而产品只会说「连不上」——连不上和找不到是两回事，用户照着「连不上」去查自己的网络
        assertEquals("检查失败：连不上 GitHub，请稍后再试", updateSummary(UpdateCheck.State.Failed(UpdateCheck.FailReason.OFFLINE)))
        assertEquals("检查失败：找不到发布页（仓库不可见，或还没有发布过版本）",
                     updateSummary(UpdateCheck.State.Failed(UpdateCheck.FailReason.NOT_FOUND)))
        assertEquals("检查失败：GitHub 暂时限流，请过一会儿再试",
                     updateSummary(UpdateCheck.State.Failed(UpdateCheck.FailReason.RATE_LIMITED)))
        assertEquals("检查失败：GitHub 暂时出错（HTTP 502）", updateSummary(UpdateCheck.State.Failed(UpdateCheck.FailReason.SERVER, 502)))
        assertEquals("检查失败：发布页的应答认不出", updateSummary(UpdateCheck.State.Failed(UpdateCheck.FailReason.UNREADABLE)))
        assertEquals("没能打开浏览器，请自行到 GitHub 的发布页下载", updateSummary(UpdateCheck.State.Failed(UpdateCheck.FailReason.NO_BROWSER)))
    }

    // ── ② 解析与比较 ──

    @Test
    fun `release answer is read - tag, name, apk asset, page`() {
        val body = """
            {"tag_name":"v2.6.0","name":"2.6.0","html_url":"https://github.com/deserthouse/sdgun-android-client/releases/tag/v2.6.0",
             "body":"notes","draft":false,"prerelease":false,
             "assets":[{"name":"SDGun-v2.6.0-20261209-101010.apk","content_type":"application/vnd.android.package-archive",
                        "browser_download_url":"https://github.com/deserthouse/sdgun-android-client/releases/download/v2.6.0/SDGun-v2.6.0-20261209-101010.apk"},
                       {"name":"SHA256SUMS.txt","browser_download_url":"https://github.com/x/y/releases/download/v2.6.0/SHA256SUMS.txt"}]}
        """.trimIndent()
        val r = UpdateCheck.parse(body)!!
        assertEquals("v2.6.0", r.tag)
        assertEquals("2.6.0", r.name)
        assertEquals(
            "https://github.com/deserthouse/sdgun-android-client/releases/download/v2.6.0/SDGun-v2.6.0-20261209-101010.apk",
            r.apkUrl,
        )
        assertEquals("https://github.com/deserthouse/sdgun-android-client/releases/tag/v2.6.0", r.pageUrl)
    }

    @Test
    fun `a release without an apk asset still gives tag and page`() {
        val r = UpdateCheck.parse("""{"tag_name":"v2.7.0","html_url":"https://github.com/x/y/releases/tag/v2.7.0","assets":[]}""")!!
        assertEquals("v2.7.0", r.tag)
        assertNull(r.apkUrl)
        assertEquals("https://github.com/x/y/releases/tag/v2.7.0", r.pageUrl)
    }

    @Test
    fun `bad answers are rejected`() {
        assertNull(UpdateCheck.parse("<html><body>404</body></html>"))
        assertNull(UpdateCheck.parse(""))
        assertNull(UpdateCheck.parse("   "))
        assertNull(UpdateCheck.parse("[]"))
        assertNull(UpdateCheck.parse("""{"message":"Not Found","documentation_url":"https://docs.github.com/rest"}"""))
        assertNull(UpdateCheck.parse("""{"tag_name":"  ","html_url":"https://x"}"""))
        // 资产的地址不是 https 的不收
        val r = UpdateCheck.parse(
            """{"tag_name":"v9.0.0","html_url":"https://x","assets":[{"name":"a.apk","browser_download_url":"http://x/a.apk"}]}""",
        )!!
        assertNull(r.apkUrl)
    }

    @Test
    fun `newer is compared number by number`() {
        assertTrue(UpdateCheck.isNewer("v2.6.0", "2.5.0"))
        assertTrue(UpdateCheck.isNewer("2.10.0", "2.9.9"))
        assertTrue(UpdateCheck.isNewer("2.6", "2.5.9"))
        assertFalse(UpdateCheck.isNewer("v2.5.0", "2.6.0"))
        assertFalse(UpdateCheck.isNewer("v2.5.0", "2.5.0"))
        // 按点分开逐段比，不按字符串比（"2.10" 排在 "2.9" 前面是错的）
        assertFalse(UpdateCheck.isNewer("2.9.0", "2.10.0"))
        // 位数不同的按 0 补：2.6.0 与 2.6 是同一个版本
        assertFalse(UpdateCheck.isNewer("2.6.0", "2.6"))
        assertFalse(UpdateCheck.isNewer("2.6", "2.6.0"))
    }

    @Test
    fun `a version that is not plain numbers is never newer`() {
        assertFalse(UpdateCheck.isNewer("2.6.0-beta", "2.5.0"))
        assertFalse(UpdateCheck.isNewer("", "2.5.0"))
        assertFalse(UpdateCheck.isNewer("latest", "2.5.0"))
        // 本机版本读不出来时同样不报「有新版本」
        assertFalse(UpdateCheck.isNewer("2.6.0", ""))
        assertFalse(UpdateCheck.isNewer("2.6.0", "?"))
    }

    @Test
    fun `the answer becomes up to date, available, or one of the failures`() {
        val release = UpdateCheck.Release("v9.9.9", "", "https://x/a.apk", "https://x/releases/tag/v9.9.9")
        assertEquals(
            UpdateCheck.State.Available(release, "2.5.0"),
            UpdateCheck.decide("2.5.0", ok("""{"tag_name":"v9.9.9","html_url":"https://x/releases/tag/v9.9.9","assets":[{"name":"a.apk","browser_download_url":"https://x/a.apk"}]}""")),
        )
        assertEquals(UpdateCheck.State.UpToDate("2.5.0"), UpdateCheck.decide("2.5.0", ok("""{"tag_name":"v2.5.0","html_url":"https://x"}""")))
        assertEquals(UpdateCheck.State.UpToDate("2.5.0"), UpdateCheck.decide("2.5.0", ok("""{"tag_name":"v2.4.0","html_url":"https://x"}""")))
        // 没拿到回应
        assertEquals(UpdateCheck.State.Failed(UpdateCheck.FailReason.OFFLINE), UpdateCheck.decide("2.5.0", UpdateCheck.Answer.Offline))
        // 拿到了回应、不是 200：404 / 403 / 其它各算各的
        assertEquals(UpdateCheck.State.Failed(UpdateCheck.FailReason.NOT_FOUND, 404), UpdateCheck.decide("2.5.0", UpdateCheck.Answer.Status(404)))
        assertEquals(UpdateCheck.State.Failed(UpdateCheck.FailReason.RATE_LIMITED, 403), UpdateCheck.decide("2.5.0", UpdateCheck.Answer.Status(403)))
        assertEquals(UpdateCheck.State.Failed(UpdateCheck.FailReason.SERVER, 502), UpdateCheck.decide("2.5.0", UpdateCheck.Answer.Status(502)))
        // 拿到了 200 但看不懂
        assertEquals(UpdateCheck.State.Failed(UpdateCheck.FailReason.UNREADABLE), UpdateCheck.decide("2.5.0", ok("")))
        assertEquals(UpdateCheck.State.Failed(UpdateCheck.FailReason.UNREADABLE), UpdateCheck.decide("2.5.0", ok("<html>")))
        assertEquals(UpdateCheck.State.Failed(UpdateCheck.FailReason.UNREADABLE), UpdateCheck.decide("2.5.0", ok("[]")))
    }

    @Test
    fun `check asks once at the releases address and only when told to`() = runBlocking {
        val asked = mutableListOf<String>()
        val s = UpdateCheck.check("2.5.0", get = { url -> asked.add(url); ok("""{"tag_name":"v2.5.0","html_url":"https://x"}""") })
        assertEquals(listOf(UpdateCheck.LATEST_URL), asked)
        assertEquals(UpdateCheck.State.UpToDate("2.5.0"), s)
        // 完整地址写死在这里（2026-12-08 仓库名多写过一个 s，接口回 404，产品里显示成「找不到发布页」）。
        // 这里的字面量和常量是同一只手写的，不算独立：上机脚本 tests/av23_a2_batch.py 另拿发布脚本的远端地址拼出同一个地址来对
        assertEquals("https://api.github.com/repos/deserthouse/sdgun-android-client/releases/latest", UpdateCheck.LATEST_URL)
        assertEquals("https://github.com/deserthouse/sdgun-android-client/releases", UpdateCheck.RELEASES_PAGE)
        // 超时 8 秒（契约）
        assertEquals(8000, UpdateCheck.TIMEOUT_MS)
    }

    @Test
    fun `a getter that throws counts as offline`() = runBlocking {
        val s = UpdateCheck.check("2.5.0", get = { throw java.io.IOException("refused") })
        assertEquals(UpdateCheck.State.Failed(UpdateCheck.FailReason.OFFLINE), s)
    }

    @Test
    fun `debug fixtures answer without touching the network`() = runBlocking {
        var asked = 0
        val get: suspend (String) -> UpdateCheck.Answer = { asked++; UpdateCheck.Answer.Offline }
        UpdateCheck.setDebugFixture("available")
        val a = UpdateCheck.check("2.5.0", get = get)
        assertTrue(a is UpdateCheck.State.Available)
        UpdateCheck.setDebugFixture("uptodate")
        assertEquals(UpdateCheck.State.UpToDate("2.5.0"), UpdateCheck.check("2.5.0", get = get))
        UpdateCheck.setDebugFixture("notfound")
        assertEquals(UpdateCheck.State.Failed(UpdateCheck.FailReason.NOT_FOUND, 404), UpdateCheck.check("2.5.0", get = get))
        UpdateCheck.setDebugFixture("fail")
        assertEquals(UpdateCheck.State.Failed(UpdateCheck.FailReason.OFFLINE), UpdateCheck.check("2.5.0", get = get))
        assertEquals(0, asked)
        // off 与认不出的名字都不算夹具，照常走网络
        UpdateCheck.setDebugFixture("off")
        assertEquals(UpdateCheck.State.Failed(UpdateCheck.FailReason.OFFLINE), UpdateCheck.check("2.5.0", get = get))
        assertEquals(1, asked)
        UpdateCheck.setDebugFixture("nonsense")
        UpdateCheck.check("2.5.0", get = get)
        assertEquals(2, asked)
    }

    @Test
    fun `the download page falls back from the release page to the apk to the repository`() {
        val base = "https://github.com/deserthouse/sdgun-android-client/releases"
        assertEquals(
            "https://x/releases/tag/v9",
            UpdateCheck.downloadUrl(UpdateCheck.Release("v9", "", "https://x/a.apk", "https://x/releases/tag/v9")),
        )
        assertEquals("https://x/a.apk", UpdateCheck.downloadUrl(UpdateCheck.Release("v9", "", "https://x/a.apk", "")))
        assertEquals(base, UpdateCheck.downloadUrl(UpdateCheck.Release("v9", "", null, "")))
        // 页面地址不是 https（不应答里被改坏）就不交给浏览器，退到发布页
        assertEquals(base, UpdateCheck.downloadUrl(UpdateCheck.Release("v9", "", null, "javascript:alert(1)")))
        assertTrue(UpdateCheck.RELEASES_PAGE.startsWith("https://"))
    }
}
