package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.image.CLEARTEXT_PERMITTED_HOSTS
import io.github.deserthouse.sdgun.core.image.SdImages
import io.github.deserthouse.sdgun.core.image.avatarUrlFor
import io.github.deserthouse.sdgun.core.image.normalizeImageUrl
import io.github.deserthouse.sdgun.core.image.resolveRedirectUrl
import io.github.deserthouse.sdgun.core.image.resolveSecureImageUrl
import io.github.deserthouse.sdgun.data.repository.FeedTarget
import io.github.deserthouse.sdgun.data.repository.NewsRepository
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import io.github.deserthouse.sdgun.feature.thread.ContentBlock
import io.github.deserthouse.sdgun.feature.thread.emotionUrl
import io.github.deserthouse.sdgun.feature.thread.groupInlineBlocks
import io.github.deserthouse.sdgun.feature.thread.parseContentBlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * 对照官方客户端的差距审查（2026-11-30，docs/official_gap_audit_2026-11-30.md）批 A0 里纯逻辑部分的回归：
 * 头像 / 板块图标 / 封面地址的规范化（A-01、A-02、A-04）、聚焦四个频道的解析（A-03）、表情块（A-05）。
 * 上机才能验的部分见 tests/av18_basics_live.py。
 */
class GapAuditFixesTest {

    // ---------------- A-01 / A-02 / A-04：图片地址规范化 ----------------

    @Test
    fun `论坛头像接口的明文地址升级为 HTTPS（帖子页、板块列表行的头像都是这个形态）`() {
        assertEquals(
            "https://bbs.sdgun.com.cn/uc_server/avatar.php?uid=654652&size=middle&random=UM",
            normalizeImageUrl("http://bbs.sdgun.com.cn/uc_server/avatar.php?uid=654652&size=middle&random=UM"),
        )
    }

    @Test
    fun `板块图标：站点域名与 picapp 图床的明文地址都升级；两个形态在真实数据里各占一半`() {
        assertEquals(
            "https://bbs.sdgun.com.cn/data/attachment/common/d6/common_39_icon.jpg",
            normalizeImageUrl("http://bbs.sdgun.com.cn/data/attachment/common/d6/common_39_icon.jpg"),
        )
        assertEquals(
            "https://picapp.sdgun.net/pic/20190610/qi_niu_1560146784064_892_99_667.png",
            normalizeImageUrl("http://picapp.sdgun.net/pic/20190610/qi_niu_1560146784064_892_99_667.png"),
        )
    }

    @Test
    fun `聚焦封面的图片代理地址升级；ymgames 保持明文；别的主机不动`() {
        assertEquals(
            "https://bbs.sdgun.com.cn/source/plugin/magmobileapi/magmobileapi.php?mag_mod=forum&mag_fuc=imageThumb&mod=image",
            normalizeImageUrl("http://bbs.sdgun.com.cn/source/plugin/magmobileapi/magmobileapi.php?mag_mod=forum&mag_fuc=imageThumb&mod=image"),
        )
        assertEquals("http://sdgun.ymgames.com.cn/a.jpg", normalizeImageUrl("http://sdgun.ymgames.com.cn/a.jpg"))
        assertEquals("http://cdn.example.com/a.jpg", normalizeImageUrl("http://cdn.example.com/a.jpg"))
    }

    @Test
    fun `协议相对地址按 https 补全，空白和不是 http 的地址返回 null`() {
        assertEquals("https://picapp.sdgun.net/x.png", normalizeImageUrl("//picapp.sdgun.net/x.png"))
        assertEquals("https://picapp.sdgun.net/x.png", normalizeImageUrl("  https://picapp.sdgun.net/x.png "))
        assertNull(normalizeImageUrl(""))
        assertNull(normalizeImageUrl("   "))
        assertNull(normalizeImageUrl(null))
        assertNull(normalizeImageUrl("data:image/png;base64,AAAA"))
        assertNull(normalizeImageUrl("/data/attachment/common/a.png"))
    }

    @Test
    fun `只是后缀里带着 sdgun 或 picapp 字样的主机不升级`() {
        assertEquals("http://notsdgun.com.cn/x.jpg", resolveSecureImageUrl("http://notsdgun.com.cn/x.jpg"))
        assertEquals("http://sdgun.com.cn.evil.example/x.jpg", resolveSecureImageUrl("http://sdgun.com.cn.evil.example/x.jpg"))
        assertEquals("http://evilpicapp.sdgun.net.evil.example/x.jpg", resolveSecureImageUrl("http://evilpicapp.sdgun.net.evil.example/x.jpg"))
    }

    // ---------------- 跳转的下一站（2026-12-03 批 A1a 读图时发现：封面被 302 到明文后一直是留白框）----------------

    @Test
    fun `缩略图地址被 302 到站点域名的明文地址时，下一站换成 https（实测「最新」前两页 40 张封面里 3 张如此）`() {
        val base = "https://bbs.sdgun.com.cn/source/plugin/magmobileapi/magmobileapi.php?mag_mod=forum&mag_fuc=imageThumb&mod=imageThumb&aid=231623&size=400x400&key=45aad2a110ccad6bd39e6d27782b9e84"
        assertEquals(
            "https://bbs.sdgun.com.cn/data/attachment/image/231623_400_400.jpg?mobile=1",
            resolveRedirectUrl(base, "http://bbs.sdgun.com.cn/./data/attachment/image/231623_400_400.jpg?mobile=1"),
        )
    }

    @Test
    fun `跳到安全配置按明文放行的主机照常跟；跳到没验证过的明文主机、它的子域、或没有 Location 就不跟`() {
        assertEquals("http://sdgun.ymgames.com.cn/a.jpg", resolveRedirectUrl("http://sdgun.ymgames.com.cn/x", "http://sdgun.ymgames.com.cn/a.jpg"))
        assertNull(resolveRedirectUrl("https://bbs.sdgun.com.cn/x", "http://other.example/a.jpg"))
        assertNull(resolveRedirectUrl("https://bbs.sdgun.com.cn/x", "http://sub.ymgames.com.cn/a.jpg"))
        assertNull(resolveRedirectUrl("https://bbs.sdgun.com.cn/x", null))
        assertNull(resolveRedirectUrl("https://bbs.sdgun.com.cn/x", "  "))
    }

    @Test
    fun `相对的 Location 按当前地址补全；https 的下一站原样跟`() {
        assertEquals("https://bbs.sdgun.com.cn/data/attachment/a.jpg", resolveRedirectUrl("https://bbs.sdgun.com.cn/x/y.php?q=1", "/data/attachment/a.jpg"))
        assertEquals("https://bbs.sdgun.com.cn/x/a.jpg", resolveRedirectUrl("https://bbs.sdgun.com.cn/x/y.php", "a.jpg"))
        assertEquals("https://picapp.sdgun.net/p/a.jpg", resolveRedirectUrl("https://bbs.sdgun.com.cn/x", "https://picapp.sdgun.net/p/a.jpg"))
    }

    @Test
    fun `明文放行清单与安全配置 XML 一致（两处各写一份，靠这条测试对齐）`() {
        val xml = File("src/main/res/xml/network_security_config.xml").readText()
        val permitted = Regex("<domain-config[^>]*cleartextTrafficPermitted=\"true\"[^>]*>(.*?)</domain-config>", RegexOption.DOT_MATCHES_ALL)
            .find(xml)!!.groupValues[1]
        val hosts = Regex("<domain[^>]*>([^<]+)</domain>").findAll(permitted).map { it.groupValues[1].trim() }.sorted().toList()
        assertEquals(hosts, CLEARTEXT_PERMITTED_HOSTS.sorted())
    }

    @Test
    fun `头像：接口给了地址就用它；没给时按用户编号向论坛头像接口取；连编号也没有才是 null`() {
        assertEquals("https://picapp.sdgun.net/pic/a.jpg", avatarUrlFor("http://picapp.sdgun.net/pic/a.jpg", 7L))
        assertEquals("https://bbs.sdgun.com.cn/uc_server/avatar.php?uid=17868&size=middle", avatarUrlFor("", 17868L))
        assertEquals("https://bbs.sdgun.com.cn/uc_server/avatar.php?uid=17868&size=middle", avatarUrlFor(null, 17868L))
        assertNull(avatarUrlFor(null, 0L))
    }

    @Test
    fun `小图解码的采样率：解码后最长边不小于目标值`() {
        assertEquals(1, SdImages.sampleSize(120, 120, 256))
        assertEquals(2, SdImages.sampleSize(600, 400, 256))       // 600 → 300，仍不小于 256
        assertEquals(4, SdImages.sampleSize(1200, 900, 256))      // 1200 → 300
        assertEquals(8, SdImages.sampleSize(2400, 1600, 256))     // 2400 → 300
        assertEquals(1, SdImages.sampleSize(0, 0, 256))
    }

    // ---------------- A-03：聚焦四个频道的条目（相对路径的 link） ----------------

    private fun feedItemJson(link: String, type: Int = 2, typeValue: String = "4441554", extra: String = ""): String =
        """{"id":5248519,"title":"【晒照】VFC系统320钢夹","des":"正文摘要","type":$type,"type_value":"$typeValue",
            "link":"$link","publish_time_str":"刚刚","user_id":17868,"pics_arr":[{"url":"http://picapp.sdgun.net/pic/a.jpg","tburl":"http://picapp.sdgun.net/pic/a.jpg"}]$extra}"""

    @Test
    fun `聚焦条目的 link 是相对路径时不再丢弃：按接口主机补全，type=2 直接当帖子编号进原生帖页`() {
        val it = NewsRepository.parseItem(org.json.JSONObject(feedItemJson("/mag/circle/v1/forum/threadViewPage?tid=4441554&circle_id=2")), "射击娱乐今日新帖")
            ?: throw AssertionError("条目被丢弃了")
        assertEquals(FeedTarget.Thread(4441554L), it.target)
        assertEquals(5248519L, it.id)
        assertEquals("https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=4441554&circle_id=2", it.link)
    }

    @Test
    fun `聚焦条目的作者与封面：只有 user_id 的条目也认得出作者；封面地址升级为 https；没有板块名时用频道名`() {
        val it = NewsRepository.parseItem(org.json.JSONObject(feedItemJson("/x")), "射击娱乐今日新帖")!!
        assertEquals(17868L, it.authorId)
        assertNull(it.authorName)
        assertNull(it.authorAvatar)
        assertEquals("射击娱乐今日新帖", it.source)
        assertEquals("https://picapp.sdgun.net/pic/a.jpg", it.coverUrl)
        assertEquals(
            "https://bbs.sdgun.com.cn/uc_server/avatar.php?uid=17868&size=middle",
            avatarUrlFor(it.authorAvatar, it.authorId ?: 0),
        )
    }

    @Test
    fun `「最新」频道的条目（带 user 头像与顶层昵称）照旧：作者名、头像、板块名都在，目标仍由绝对地址派生`() {
        val json = """{"id":7,"title":"射击持握","des":"","link":"https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=53981&circle_id=198",
            "publish_time_str":"3 分钟前","user_id":9,"forum_name":"电玩讨论区","comment_count":12,"user_name":"云祥","type":6,"type_value":"198",
            "user":{"head":"http://bbs.sdgun.com.cn/uc_server/avatar.php?uid=9&size=middle"}}"""
        val it = NewsRepository.parseItem(org.json.JSONObject(json))!!
        assertEquals("云祥", it.authorName)
        assertEquals(9L, it.authorId)
        assertEquals("https://bbs.sdgun.com.cn/uc_server/avatar.php?uid=9&size=middle", normalizeImageUrl(it.authorAvatar))
        assertEquals("电玩讨论区", it.source)
        assertEquals(12, it.comments)
        assertEquals(FeedTarget.Thread(53981L), it.target)
    }

    @Test
    fun `整个频道的响应：列表里每一条都进得来（修复前对这四个频道返回空表）`() {
        val items = (1..23).joinToString(",") { i -> feedItemJson("/mag/circle/v1/forum/threadViewPage?tid=${4000000 + i}", typeValue = "${4000000 + i}").replace("\"id\":5248519", "\"id\":$i") }
        val json = """{"success":true,"code":100,"cat_name":"玩具交易区","list":[$items]}"""
        val list = (NewsRepository.parseChannelPage(json) as io.github.deserthouse.sdgun.data.repository.ChannelPage.Ok).items
        assertEquals(23, list.size)
        assertEquals(FeedTarget.Thread(4000001L), list.first().target)
        assertEquals("玩具交易区", list.first().source)
    }

    // ---------------- A-05：表情 ----------------

    @Test
    fun `正文里的表情图变成表情块，不再被丢掉；前后文字各自成段`() {
        val html = """<p>群里还没说</p><img src="https://mag1.sdgun.net/public/emotion/face_wangchai.png">""" +
            """<p>好看！</p><img src="/static/image/smiley/coolmonkey/05.gif" smilieid="5">"""
        val blocks = parseContentBlocks(1L, html)
        assertEquals(
            listOf("Text", "Emotion", "Text", "Emotion"),
            blocks.map { it::class.simpleName },
        )
        assertEquals("https://mag1.sdgun.net/public/emotion/face_wangchai.png", (blocks[1] as ContentBlock.Emotion).url)
        assertEquals("https://bbs.sdgun.com.cn/static/image/smiley/coolmonkey/05.gif", (blocks[3] as ContentBlock.Emotion).url)
    }

    @Test
    fun `连续的文字和表情合成一个段落，图片、视频各自一组`() {
        val html = """说一句<img src="https://mag1.sdgun.net/public/emotion/face_084.png">再说<img src="http://bbs.sdgun.com.cn/data/attachment/forum/a.jpg">"""
        val groups = groupInlineBlocks(parseContentBlocks(2L, html))
        assertEquals(2, groups.size)
        assertEquals(listOf("Text", "Emotion", "Text"), groups[0].map { it::class.simpleName })
        assertEquals("Image", groups[1].single()::class.simpleName)
    }

    @Test
    fun `表情地址的三种写法都能用：绝对明文、协议相对、相对路径`() {
        assertEquals("https://bbs.sdgun.com.cn/static/image/smiley/a.png", emotionUrl("http://bbs.sdgun.com.cn/static/image/smiley/a.png"))
        assertEquals("https://bbs.sdgun.com.cn/static/image/smiley/a.png", emotionUrl("//bbs.sdgun.com.cn/static/image/smiley/a.png"))
        assertEquals("https://bbs.sdgun.com.cn/static/image/smiley/a.png", emotionUrl("/static/image/smiley/a.png"))
        assertEquals("https://bbs.sdgun.com.cn/static/image/smiley/a.png", emotionUrl("static/image/smiley/a.png"))
    }

    // ---------------- A0-7：用户主页计数 ----------------

    @Test
    fun `用户主页计数：userHome 的三个键；游客被拒（success=false）返回 null；缺的键是 null 不是 0`() {
        val c = ProfileRepository.parseUserCounts(
            """{"success":true,"code":100,"data":{"fans_count":0,"follow_count":31,"showTopicNumber":12},"tab_config":[]}""",
        )!!
        assertEquals(12L, c.threads)
        assertEquals(0L, c.fans)
        assertEquals(31L, c.following)
        assertNull(ProfileRepository.parseUserCounts("""{"success":false,"code":1001,"msg":"请先登录"}"""))
        val part = ProfileRepository.parseUserCounts("""{"success":true,"data":{"fans_count":5}}""")!!
        assertNull(part.threads)
        assertEquals(5L, part.fans)
    }

    // ---------------- A0-1（消息）：会话行的头像字段 ----------------

    @Test
    fun `会话列表行：接口带了头像地址就用，没带也能按 uid 取`() {
        val groups = ProfileRepository.parseMessageGroups(
            """{"success":true,"list":[{"id":"g1","name":"甲","count":2,"uid":11,"head":"http://bbs.sdgun.com.cn/uc_server/avatar.php?uid=11&size=middle"},
               {"id":"g2","name":"乙","count":0,"to_user_id":22}]}""",
        )!!
        assertEquals(2, groups.size)
        assertEquals("http://bbs.sdgun.com.cn/uc_server/avatar.php?uid=11&size=middle", groups[0].head)
        assertEquals(11L, groups[0].uid)
        assertNull(groups[1].head)
        assertEquals("https://bbs.sdgun.com.cn/uc_server/avatar.php?uid=22&size=middle", avatarUrlFor(groups[1].head, groups[1].uid))
    }
}
