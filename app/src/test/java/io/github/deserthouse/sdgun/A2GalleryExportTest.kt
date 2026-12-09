package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.feature.media.GalleryExport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import android.provider.MediaStore

/**
 * 批 A2 组四（图片查看器的保存 / 分享，docs/official_gap_audit_2026-11-30.md §十五 A-14）里不碰安卓运行时的那几步：
 * 文件名、按文件头判断类型、后缀、内容摘要、媒体库字段、给分享落盘。
 * 真正写进相册、FileProvider、系统分享面板这几步只能在设备上核（上机脚本）。
 */
class A2GalleryExportTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `file name comes from the path with the type's extension`() {
        assertEquals("photo_1.jpg", GalleryExport.fileNameFor("https://bbs.sdgun.com.cn/data/attachment/forum/photo 1.jpg?x=1#y", "image/jpeg"))
        assertEquals("a.b.png", GalleryExport.fileNameFor("https://x/y/a.b.png", "image/png"))
        // 地址里的后缀不可靠：后缀按文件头判断出来的类型定
        assertEquals("cover.webp", GalleryExport.fileNameFor("https://x/dir/cover.jpg", "image/webp"))
        assertEquals("clip.gif", GalleryExport.fileNameFor("https://x/clip.mp4", "image/gif"))
        // 中文保留（相册里显示得出），空格和符号换成下划线
        assertEquals("截图_1.png", GalleryExport.fileNameFor("https://x/截图 1.png", "image/png"))
    }

    @Test
    fun `file name falls back to the digest when the path has nothing usable`() {
        assertEquals("sdgun_ba7816bf8f01.gif", GalleryExport.fileNameFor("https://x/", "image/gif", GalleryExport.digest("abc".toByteArray())))
        assertEquals("sdgun_image.jpg", GalleryExport.fileNameFor("", "image/jpeg"))
        assertEquals("sdgun_image.jpg", GalleryExport.fileNameFor("https://x/....", "image/jpeg"))
        assertEquals("sdgun_image.jpg", GalleryExport.fileNameFor("https://x/??id=9", "image/jpeg"))
    }

    @Test
    fun `file name stem is capped`() {
        val name = GalleryExport.fileNameFor("https://x/" + "a".repeat(200) + ".png", "image/png")
        assertEquals(GalleryExport.MAX_STEM + ".png".length, name.length)
        assertTrue(name.endsWith(".png"))
    }

    @Test
    fun `type is read from the file header, not from the address`() {
        fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals("image/jpeg", GalleryExport.sniffMime(hex("ffd8ffe000104a464946")))
        assertEquals("image/png", GalleryExport.sniffMime(hex("89504e470d0a1a0a0000000d")))
        assertEquals("image/gif", GalleryExport.sniffMime("GIF89a\u0001\u0000".toByteArray()))
        assertEquals("image/gif", GalleryExport.sniffMime("GIF87a----".toByteArray()))
        assertEquals("image/webp", GalleryExport.sniffMime(("RIFF" + "\u0000\u0000\u0000\u0000" + "WEBPVP8 ").toByteArray()))
        assertEquals("image/bmp", GalleryExport.sniffMime("BM·······".toByteArray()))
        // 站点回的 HTML 错误页、空内容、截断的头：认不出就是认不出
        assertNull(GalleryExport.sniffMime("<html><body>404</body></html>".toByteArray()))
        assertNull(GalleryExport.sniffMime(ByteArray(0)))
        assertNull(GalleryExport.sniffMime("RIFF".toByteArray()))
        assertNull(GalleryExport.sniffMime("RIFF····WAVE".toByteArray()))
    }

    @Test
    fun `extension follows the type and unknown types fall back to jpg`() {
        assertEquals(".png", GalleryExport.extensionFor("image/png"))
        assertEquals(".gif", GalleryExport.extensionFor("image/gif"))
        assertEquals(".webp", GalleryExport.extensionFor("image/webp"))
        assertEquals(".bmp", GalleryExport.extensionFor("image/bmp"))
        assertEquals(".jpg", GalleryExport.extensionFor("image/jpeg"))
        assertEquals(".jpg", GalleryExport.extensionFor("IMAGE/JPEG"))
        assertEquals(".jpg", GalleryExport.extensionFor("application/octet-stream"))
    }

    @Test
    fun `digest is the first twelve hex digits of sha256`() {
        assertEquals("ba7816bf8f01", GalleryExport.digest("abc".toByteArray()))
    }

    @Test
    fun `media row is created pending inside Pictures-SDGun`() {
        val fields = GalleryExport.mediaFields("a.png", "image/png")
        assertEquals("a.png", fields[MediaStore.Images.Media.DISPLAY_NAME])
        assertEquals("image/png", fields[MediaStore.Images.Media.MIME_TYPE])
        assertEquals("Pictures/SDGun", fields[MediaStore.Images.Media.RELATIVE_PATH])
        assertEquals(1, fields[MediaStore.Images.Media.IS_PENDING])
        assertEquals(4, fields.size)
    }

    @Test
    fun `staged share file replaces the previous one`() {
        val dir = tmp.newFolder("cache")
        val a = GalleryExport.writeStaged(dir, byteArrayOf(1, 2, 3), "a.jpg")
        assertEquals("a.jpg", a.name)
        assertArrayEquals(byteArrayOf(1, 2, 3), a.readBytes())
        // 第二次分享：上一次的那份删掉，目录里只有最新的一份
        val b = GalleryExport.writeStaged(dir, byteArrayOf(9), "b.png")
        assertEquals("b.png", b.name)
        assertEquals(listOf("b.png"), dir.listFiles()!!.map { it.name })
        assertArrayEquals(byteArrayOf(9), b.readBytes())
    }

    @Test
    fun `staged file goes into the share subfolder of the given root`() {
        val cache = tmp.newFolder("cache")
        val f = GalleryExport.writeStaged(java.io.File(cache, GalleryExport.SHARE_DIR), byteArrayOf(1), "x.jpg")
        assertEquals(listOf(GalleryExport.SHARE_DIR), cache.listFiles()!!.map { it.name })
        assertEquals("x.jpg", f.name)
    }
}
