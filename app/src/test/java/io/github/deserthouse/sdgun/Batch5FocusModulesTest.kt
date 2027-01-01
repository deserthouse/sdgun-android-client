package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.feature.feed.CarouselItem
import io.github.deserthouse.sdgun.feature.feed.FocusModule
import io.github.deserthouse.sdgun.feature.feed.FocusModulesStore
import io.github.deserthouse.sdgun.feature.feed.FocusModuleParser
import io.github.deserthouse.sdgun.feature.feed.FocusTab
import io.github.deserthouse.sdgun.feature.feed.MODULE_WAIT_MS
import io.github.deserthouse.sdgun.feature.feed.ModuleLink
import io.github.deserthouse.sdgun.feature.feed.ModuleLinks
import io.github.deserthouse.sdgun.feature.feed.ModuleSpec
import io.github.deserthouse.sdgun.feature.feed.ModuleTool
import io.github.deserthouse.sdgun.feature.feed.NoticeItem
import io.github.deserthouse.sdgun.feature.feed.QuickBoard
import io.github.deserthouse.sdgun.feature.feed.RecentBoardsStore
import io.github.deserthouse.sdgun.feature.feed.carouselIsAd
import io.github.deserthouse.sdgun.feature.feed.loadFocusModules
import io.github.deserthouse.sdgun.feature.feed.moduleChannelId
import io.github.deserthouse.sdgun.feature.feed.nextCarouselPage
import io.github.deserthouse.sdgun.feature.feed.quickBoards
import io.github.deserthouse.sdgun.feature.feed.revealHeaders
import io.github.deserthouse.sdgun.feature.feed.waitForModules
import io.github.deserthouse.sdgun.feature.debug.SampleData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 批 5（2027-01-01，审查报告 §三十八 38.3「验收」的安卓一栏）：聚焦页官方模块的行为用例——
 * 配置 → 模块（类型挑得出、show=false 与不认识的类型跳过、次序照接口）、轮播的高宽比 = 官方算法、链接分类那张表逐行、
 * 取数与缓存、板块速览列哪些；再加几条源码锁（钉接线）。夹具的形态照 2027-01-01 以游客身份取到的那几份回答。
 */
class Batch5FocusModulesTest {

    // ── 夹具：照线上回答的形状搭 ──

    private fun slide(place: String, style: Int, showTypeSelect: Int = 1, shown: Boolean = true, sh: Any = "", sw: Any = "") =
        JSONObject().put("_name", "图片轮播").put("_type", "pic_slide").put("style", style).put("show", shown)
            .put("name", "图片轮播").put("place", place).put("sh", sh).put("sw", sw).put("show_type_select", showTypeSelect)

    private fun config(vararg modules: JSONObject): String =
        JSONObject().put("success", true).put("code", 200)
            .put("data", JSONObject().put("channel_name", "聚焦").put("operative_config", JSONArray(modules.toList()))).toString()

    /** 频道 6 眼下的五个模块（外加一个 show=false 的、一个不认识的类型） */
    private fun liveConfig6(): String = config(
        slide("pic_slide_1559697851", 2),
        JSONObject().put("_type", "user_tool").put("show", true).put("name", "常用工具（右方+号扩展）"),
        JSONObject().put("_type", "banner_component").put("show", true).put("name", "横幅组件").put("style", "5")
            .put("title", "").put("items", JSONArray().put(
                JSONObject().put("picId", "11106907").put("link", "/mag/circle/v1/forum/threadViewPage?tid=1505390&themecolor=000000")
                    .put("pic", "http://picapp.sdgun.net/pic/20230630/qi_niu_1688119222259_495_745_538.png"),
            )),
        JSONObject().put("_type", "rolling_notice").put("show", true).put("name", "滚动公告").put("count", "1").put("limit", "3")
            .put("source", 101).put("pic_tburl", "http://picapp.sdgun.net/pic/20190830/qi_niu_1567151744843_393_232_610.jpg"),
        slide("pic_slide_1591965655", 3),
        slide("pic_slide_hidden", 2, shown = false),
        JSONObject().put("_type", "something_new").put("show", true).put("name", "站点新加的组件"),
    )

    /** 频道 9 的两个：一个空着的轮播位 + 工具 */
    private fun liveConfig9(): String = config(slide("pic_slide_1575611010", 2), JSONObject().put("_type", "user_tool").put("show", true))

    private fun slides(vararg ids: Int): String {
        val arr = JSONArray()
        ids.forEach { id ->
            arr.put(JSONObject().put("id", id).put("title", "t$id").put("link", "https://mobile.yangkeduo.com/goods$id.html?ps=x").put("pic", "29583$id")
                .put("pic_arr", JSONArray().put(JSONObject().put("aid", "29583$id").put("url", "http://picapp.sdgun.net/pic/$id.jpg")
                    .put("tburl", "http://picapp.sdgun.net/pic/${id}_tb.jpg").put("width", 750).put("height", 250))))
        }
        return JSONObject().put("code", 200).put("list", arr).toString()
    }

    private fun notices(vararg ids: Int): String {
        val arr = JSONArray()
        ids.forEach { arr.put(JSONObject().put("id", "$it").put("title", "公告 $it").put("link", "https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=$it&circle_id=")) }
        return JSONObject().put("success", true).put("count", ids.size).put("list", arr).toString()
    }

    private fun tool(title: String, link: String) = JSONObject().put("title", title).put("link", link).put("pic", "http://picapp.sdgun.net/pic/$title.png")

    private val fourTools = JSONObject().put("success", true)
        .put("list", JSONArray().put(tool("打卡签到", "https://shuidan.app1.magcloud.net/mag/addon/v1/sign/signView?needlogin=1"))
            .put(tool("每日任务", "/mag/user/v1/user/task?needlogin=1"))
            .put(tool("歼敌删帖", "http://bbs.sdgun.com.cn/plugin.php?id=zimucms_shantie"))
            .put(tool("歼敌商城", "/mag/addon/v1/mall/home?needlogin=1")))
        .toString()

    private val fourteenTools: String = JSONObject().put("success", true).put("data", JSONObject().put("all", JSONArray().put(
        JSONObject().put("name", "全部工具").put("items", JSONArray().put(tool("版规", "https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=51231&needlogin=1"))
            .put(tool("歼敌删帖", "http://bbs.sdgun.com.cn/plugin.php?id=zimucms_shantie"))
            .put(tool("关注动态", "shuidan://friendTimeline?needlogin=1"))
            .put(tool("改用户名", "http://bbs.sdgun.com.cn/plugin.php?id=zimucms_gaiming"))
            .put(tool("名人榜", "http://bbs.sdgun.com.cn/plugin.php?id=fn_ranking&m=list&rid=6"))
            .put(tool("打卡签到", "https://shuidan.app1.magcloud.net/mag/addon/v1/sign/signView?needlogin=1"))
            .put(tool("萌新入坑", "/mag/circle/v1/forum/threadViewPage?tid=1505390"))
            .put(tool("附近频道", "shuidan://nearby?needlogin=1"))
            .put(tool("每日任务", "/mag/user/v1/user/task?needlogin=1"))
            .put(tool("官方群聊", "shuidan://channelList?channel_id=10&needlogin=1"))
            .put(tool("全部工具", "magapp://toollist"))
            .put(tool("歼敌充值", "/mag/user/v1/gradeScore/scoreTopUp?needlogin=1"))
            .put(tool("歼敌商城", "/mag/addon/v1/mall/home?needlogin=1"))
            .put(tool("卡包", "shuidan://cardwallet?needlogin=1"))),
    ))).toString()

    private class Fake(vararg pairs: Pair<String, String?>) {
        val bodies = HashMap<String, String?>(pairs.toMap())
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        suspend fun fetch(url: String): String? {
            asked += url
            return bodies[url]
        }
    }

    private suspend fun awaitUntil(ticks: Int = 2000, detail: () -> Any = { "" }, cond: () -> Boolean) {
        var n = 0
        while (!cond() && n++ < ticks) delay(5)
        assertTrue("等不到（${ticks * 5} 毫秒内）；现场：${detail()}", cond())
    }

    private fun kinds(list: List<FocusModule>) = list.map { it::class.simpleName }

    private fun src(path: String) = File("src/main/java/io/github/deserthouse/sdgun/$path").readText().replace("\r\n", "\n")

    // ── 配置 → 模块 ──

    @Test fun specs_pickKnownTypesInOrderAndSkipHiddenAndUnknown() {
        val specs = FocusModuleParser.specs(liveConfig6())!!
        assertEquals(listOf("Carousel", "Tools", "Banner", "Notice", "Carousel"), specs.map { it::class.simpleName })
        // 次序是它在配置里的位置：show=false 的、不认识的都不占号
        assertEquals(listOf(0, 1, 2, 3, 4), specs.map { it.order })
        val first = specs[0] as ModuleSpec.Carousel
        assertEquals("pic_slide_1559697851", first.place)
        assertEquals(5f / 16f, first.how, 1e-6f)
        assertEquals(3f / 16f, (specs[4] as ModuleSpec.Carousel).how, 1e-6f)
        val banner = specs[2] as ModuleSpec.Banner
        assertEquals(1f / 5f, banner.how, 1e-6f)
        assertTrue(banner.pic.endsWith("qi_niu_1688119222259_495_745_538.png"))
        assertEquals("/mag/circle/v1/forum/threadViewPage?tid=1505390&themecolor=000000", banner.link)
        val notice = specs[3] as ModuleSpec.Notice
        assertEquals(101, notice.source)
        assertEquals(3, notice.limit)
        assertTrue(notice.icon!!.contains("qi_niu_1567151744843"))
    }

    @Test fun specs_configWithoutArrayIsNull_notEmptyList() {
        assertNull(FocusModuleParser.specs("not json"))
        assertNull(FocusModuleParser.specs("{\"success\":false,\"code\":1001,\"msg\":\"登录信息已过期\"}"))
        assertNull(FocusModuleParser.specs("{\"data\":{\"operative_config\":\"oops\"}}"))
        // 空数组是「没有模块」，不是「没取到」
        assertEquals(0, FocusModuleParser.specs(config())!!.size)
    }

    @Test fun specs_skipModulesMissingTheirKeyField() {
        val specs = FocusModuleParser.specs(config(
            slide("", 2),
            slide("ok", 2),
            JSONObject().put("_type", "banner_component").put("show", true).put("items", JSONArray()),
            JSONObject().put("_type", "banner_component").put("show", true).put("items", JSONArray().put(JSONObject().put("link", "/x"))),
            JSONObject().put("_type", "rolling_notice").put("show", true).put("source", 0),
            JSONObject().put("_type", "rolling_notice").put("show", true).put("source", 5),
        ))!!
        assertEquals(listOf("Carousel", "Notice"), specs.map { it::class.simpleName })
        assertEquals(listOf(1, 5), specs.map { it.order })
    }

    // ── 轮播 / 横幅的高宽比：官方的表 ──

    @Test fun carouselHeight_overWidth_followsTheOfficialTable() {
        val d = 1e-6f
        // show_type_select 1（眼下站点的）：style 1 / 2 / 3 / 5 / 别的 = 7:16、5:16、3:16、自定、7:16
        assertEquals(7f / 16f, FocusModuleParser.carouselHeightOverWidth(1, 1, 0, 0), d)
        assertEquals(5f / 16f, FocusModuleParser.carouselHeightOverWidth(1, 2, 0, 0), d)
        assertEquals(3f / 16f, FocusModuleParser.carouselHeightOverWidth(1, 3, 0, 0), d)
        assertEquals(156f / 328f, FocusModuleParser.carouselHeightOverWidth(1, 5, 156, 328), d)
        assertEquals(7f / 16f, FocusModuleParser.carouselHeightOverWidth(1, 0, 0, 0), d)
        assertEquals(7f / 16f, FocusModuleParser.carouselHeightOverWidth(1, 9, 0, 0), d)
        // 5 自定：sh / sw 缺一个按 style 1
        assertEquals(7f / 16f, FocusModuleParser.carouselHeightOverWidth(1, 5, 0, 328), d)
        assertEquals(7f / 16f, FocusModuleParser.carouselHeightOverWidth(1, 5, 156, 0), d)
        // show_type_select 3：/328 那张表
        assertEquals(156f / 328f, FocusModuleParser.carouselHeightOverWidth(3, 1, 0, 0), d)
        assertEquals(111f / 328f, FocusModuleParser.carouselHeightOverWidth(3, 2, 0, 0), d)
        assertEquals(68f / 328f, FocusModuleParser.carouselHeightOverWidth(3, 3, 0, 0), d)
        assertEquals(156f / 328f, FocusModuleParser.carouselHeightOverWidth(3, 5, 0, 0), d)
        assertEquals(200f / 300f, FocusModuleParser.carouselHeightOverWidth(3, 5, 200, 300), d)
        // show_type_select 2：/345 那张表
        assertEquals(164f / 345f, FocusModuleParser.carouselHeightOverWidth(2, 1, 0, 0), d)
        assertEquals(117f / 345f, FocusModuleParser.carouselHeightOverWidth(2, 2, 0, 0), d)
        assertEquals(67f / 345f, FocusModuleParser.carouselHeightOverWidth(2, 3, 0, 0), d)
        assertEquals(164f / 345f, FocusModuleParser.carouselHeightOverWidth(2, 5, 0, 0), d)
        assertEquals(164f / 345f, FocusModuleParser.carouselHeightOverWidth(2, 4, 0, 0), d)
    }

    @Test fun carouselHeight_emptyStringsForShSw_readAsZero() {
        // 站点把空值写成空串（`sh = ''`）：取不成数字，当 0 → 走缺省
        val spec = FocusModuleParser.specs(config(slide("p", 2, showTypeSelect = 1, sh = "", sw = "")))!!.single() as ModuleSpec.Carousel
        assertEquals(5f / 16f, spec.how, 1e-6f)
    }

    @Test fun bannerHeight_followsTheOfficialTable() {
        val d = 1e-6f
        assertEquals(1f, FocusModuleParser.bannerHeightOverWidth("1", 0, 0), d)
        assertEquals(3f / 4f, FocusModuleParser.bannerHeightOverWidth("2", 0, 0), d)
        assertEquals(9f / 16f, FocusModuleParser.bannerHeightOverWidth("3", 0, 0), d)
        assertEquals(1f / 4f, FocusModuleParser.bannerHeightOverWidth("4", 0, 0), d)
        assertEquals(1f / 5f, FocusModuleParser.bannerHeightOverWidth("5", 0, 0), d)
        assertEquals(3f / 10f, FocusModuleParser.bannerHeightOverWidth("6", 10, 3), d)
        assertEquals(1f / 4f, FocusModuleParser.bannerHeightOverWidth("6", 0, 3), d)
        assertEquals(1f / 4f, FocusModuleParser.bannerHeightOverWidth("6", 10, 0), d)
        assertEquals(1f / 4f, FocusModuleParser.bannerHeightOverWidth(null, 0, 0), d)
        assertEquals(1f / 4f, FocusModuleParser.bannerHeightOverWidth("7", 0, 0), d)
    }

    // ── 各块的内容 ──

    @Test fun carouselItems_needAPictureUrl() {
        val items = FocusModuleParser.carouselItems(slides(651, 782))!!
        assertEquals(listOf("651", "782"), items.map { it.id })
        assertEquals("http://picapp.sdgun.net/pic/651.jpg", items[0].pic)
        assertEquals("https://mobile.yangkeduo.com/goods782.html?ps=x", items[1].link)
        assertNull(FocusModuleParser.carouselItems("not json"))
        assertEquals(0, FocusModuleParser.carouselItems("{\"list\":[]}")!!.size)
        // pic_arr 空的那张没有地址（`pic` 是附件编号不是地址）：不画
        val noPic = JSONObject().put("list", JSONArray().put(JSONObject().put("id", 5).put("title", "t").put("pic", "29583").put("pic_arr", JSONArray()))).toString()
        assertEquals(0, FocusModuleParser.carouselItems(noPic)!!.size)
    }

    @Test fun noticeItems_takeTheLimit() {
        val items = FocusModuleParser.noticeItems(notices(4558253, 4464004, 3965204), 2)!!
        assertEquals(listOf("4558253", "4464004"), items.map { it.id })
        assertEquals("公告 4558253", items[0].title)
        assertTrue(items[0].link.contains("tid=4558253"))
        // limit 0 也不是一条都不画
        assertEquals(1, FocusModuleParser.noticeItems(notices(1, 2), 0)!!.size)
        assertNull(FocusModuleParser.noticeItems("[]", 3))
    }

    @Test fun tools_defaultFour_andAllMinusTheListItself() {
        val four = FocusModuleParser.defaultTools(fourTools)!!
        assertEquals(listOf("打卡签到", "每日任务", "歼敌删帖", "歼敌商城"), four.map { it.title })
        assertEquals("http://picapp.sdgun.net/pic/每日任务.png", four[1].pic)
        val all = FocusModuleParser.allTools(fourteenTools)!!
        // 接口 14 项，「全部工具」自己不列 → 13；关注动态在第三格
        assertEquals(13, all.size)
        assertEquals("版规", all[0].title)
        assertEquals("关注动态", all[2].title)
        assertEquals("卡包", all[12].title)
        assertNull(FocusModuleParser.allTools("{\"success\":true,\"data\":{}}"))
        assertNull(FocusModuleParser.defaultTools("x"))
    }

    // ── 链接怎么走：38.2 那张表逐行 ──

    private fun assertIs(expected: ModuleLink, raw: String?, loggedIn: Boolean = false, name: String = "") {
        val got = ModuleLinks.classify(raw, loggedIn, name)
        assertEquals("『$raw』登录=$loggedIn →", expected, got)
    }

    @Test fun links_threadsAndBoardsGoToTheAppPages() {
        assertIs(ModuleLink.Thread(1505390, null), "https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=1505390&themecolor=000000")
        assertIs(ModuleLink.Thread(51231, null), "https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=51231&themecolor=000000&needlogin=1")
        assertIs(ModuleLink.Thread(42, 7L), "http://bbs.sdgun.com.cn/forum.php?mod=viewthread&tid=42&pid=7")
        assertIs(ModuleLink.Thread(99, 100L), "shuidan://forumThread?tid=99&pid=100")
        assertIs(ModuleLink.Board(198), "shuidan://forumThreadList?fid=198")
        assertIs(ModuleLink.Board(7), "https://bbs.sdgun.com.cn/forum.php?mod=forumdisplay&fid=7")
        // 相对地址先补成 mag1：萌新入坑那一项
        assertIs(ModuleLink.Thread(1505390, null), "/mag/circle/v1/forum/threadViewPage?tid=1505390")
    }

    @Test fun links_officialAppFeaturesAreAppOnly_evenWithNeedLogin_evenLoggedIn() {
        for (loggedIn in listOf(false, true)) {
            assertIs(ModuleLink.AppOnly("关注动态"), "shuidan://friendTimeline?needlogin=1", loggedIn, "关注动态")
            assertIs(ModuleLink.AppOnly("附近频道"), "shuidan://nearby?needlogin=1", loggedIn, "附近频道")
            assertIs(ModuleLink.AppOnly("官方群聊"), "shuidan://channelList?channel_id=10&needlogin=1", loggedIn, "官方群聊")
            assertIs(ModuleLink.AppOnly("卡包"), "shuidan://cardwallet?needlogin=1", loggedIn, "卡包")
            assertIs(ModuleLink.AppOnly("全部工具"), "magapp://toollist", loggedIn, "全部工具")
        }
    }

    @Test fun links_needLoginOnTheSite_meansLoginFirstForAGuest_andTheShellOnceLoggedIn() {
        val task = "/mag/user/v1/user/task?needlogin=1"
        assertIs(ModuleLink.Login("https://mag1.sdgun.net/mag/user/v1/user/task?needlogin=1"), task, loggedIn = false)
        assertIs(ModuleLink.SiteWeb("https://mag1.sdgun.net/mag/user/v1/user/task?needlogin=1"), task, loggedIn = true)
        val sign = "https://shuidan.app1.magcloud.net/mag/addon/v1/sign/signView?needlogin=1"
        assertIs(ModuleLink.Login(sign), sign, loggedIn = false)
        assertIs(ModuleLink.SiteWeb(sign), sign, loggedIn = true)
        // 不要登录的站内网页：游客也直接进兼容壳
        val bbs = "http://bbs.sdgun.com.cn/plugin.php?id=zimucms_shantie"
        assertIs(ModuleLink.SiteWeb(bbs), bbs, loggedIn = false)
        assertIs(ModuleLink.SiteWeb(bbs), bbs, loggedIn = true)
    }

    @Test fun links_offSiteAreExternal_trimmed() {
        assertIs(ModuleLink.External("https://mobile.yangkeduo.com/goods2.html?ps=xbOVk3TJwM"), "https://mobile.yangkeduo.com/goods2.html?ps=xbOVk3TJwM")
        // 淘宝那条地址末尾带一个空格（2027-01-01 取到的原样）
        assertIs(ModuleLink.External("https://e.tb.cn/h.jVnZ4uOcLd6gvih?tk=6ufpTCvbGwO"), "https://e.tb.cn/h.jVnZ4uOcLd6gvih?tk=6ufpTCvbGwO ")
        assertIs(ModuleLink.External("https://s.wsxc.cn/j2QmY4"), "https://s.wsxc.cn/j2QmY4")
        // 站外的主机带着 needlogin 也还是站外；像站内名字的外站不算站内
        assertIs(ModuleLink.External("https://example.com/x?needlogin=1"), "https://example.com/x?needlogin=1", loggedIn = false)
        assertIs(ModuleLink.External("https://mag1.sdgun.net.evil.example/x"), "https://mag1.sdgun.net.evil.example/x", loggedIn = false)
    }

    @Test fun links_blankAndOtherSchemesAreNone() {
        assertIs(ModuleLink.None, null)
        assertIs(ModuleLink.None, "")
        assertIs(ModuleLink.None, "   ")
        assertIs(ModuleLink.None, "javascript:void(0)")
        assertIs(ModuleLink.None, "mailto:a@b.c")
        assertIs(ModuleLink.None, "forum.php?mod=forumdisplay&fid=7")
    }

    @Test fun links_needLoginParameter() {
        assertTrue(ModuleLinks.needsLogin("https://x.y/a?needlogin=1"))
        assertTrue(ModuleLinks.needsLogin("https://x.y/a?needlogin=1&b=2"))
        assertTrue(ModuleLinks.needsLogin("https://x.y/a?b=2&needlogin=true"))
        assertTrue(ModuleLinks.needsLogin("https://x.y/a?NeedLogin=1"))
        assertFalse(ModuleLinks.needsLogin("https://x.y/a?needlogin=0"))
        assertFalse(ModuleLinks.needsLogin("https://x.y/a?needloginx=1"))
        assertFalse(ModuleLinks.needsLogin("https://x.y/a?xneedlogin=1"))
        assertFalse(ModuleLinks.needsLogin("https://x.y/a"))
    }

    @Test fun carousel_adTagAndPaging() {
        assertTrue(carouselIsAd("https://mobile.yangkeduo.com/goods2.html"))
        assertTrue(carouselIsAd("https://e.tb.cn/h.jVnZ4uOcLd6gvih?tk=6ufpTCvbGwO "))
        assertFalse(carouselIsAd("https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=1505390"))
        assertFalse(carouselIsAd("/mag/addon/v1/mall/home?needlogin=1"))
        assertFalse(carouselIsAd(""))
        assertEquals(1, nextCarouselPage(0, 3))
        assertEquals(2, nextCarouselPage(1, 3))
        assertEquals(0, nextCarouselPage(2, 3))
        assertEquals(0, nextCarouselPage(0, 1))
    }

    // ── 取数：一个频道的模块 ──

    private fun bodies6() = arrayOf(
        FocusModuleParser.CONFIG_URL + "6" to liveConfig6(),
        FocusModuleParser.CAROUSEL_URL + "pic_slide_1559697851" to slides(651, 782),
        FocusModuleParser.CAROUSEL_URL + "pic_slide_1591965655" to slides(626),
        FocusModuleParser.TOOLS_DEFAULT_URL to fourTools,
        FocusModuleParser.NOTICE_URL + "101&is_insert_ad=-1" to notices(4558253, 4464004, 3965204, 3965204),
    )

    @Test fun load_followsTheConfigAndKeepsItsOrder() = runBlocking {
        val fake = Fake(*bodies6())
        val modules = loadFocusModules(6, fake::fetch)!!
        assertEquals(listOf("Carousel", "Tools", "Banner", "Notice", "Carousel"), kinds(modules))
        assertEquals(listOf(0, 1, 2, 3, 4), modules.map { it.order })
        val carousel = modules[0] as FocusModule.Carousel
        assertEquals(2, carousel.items.size)
        assertEquals(16f / 5f, carousel.ratio, 1e-6f)
        // ratio 是宽比高：横幅 style 5 的高是宽的 1/5 → 5
        assertEquals(5f, (modules[2] as FocusModule.Banner).ratio, 1e-6f)
        // 公告 limit 3：15 条里取前 3
        assertEquals(3, (modules[3] as FocusModule.Notice).items.size)
        assertEquals(4, (modules[1] as FocusModule.Tools).tools.size)
        // 每一块各取了一次
        assertEquals(5, fake.asked.size)
        assertTrue(fake.asked.contains(FocusModuleParser.NOTICE_URL + "101&is_insert_ad=-1"))
    }

    @Test fun load_anEmptyCarouselIsNotDrawn_channel9HasOnlyTools() = runBlocking {
        val fake = Fake(
            FocusModuleParser.CONFIG_URL + "9" to liveConfig9(),
            FocusModuleParser.CAROUSEL_URL + "pic_slide_1575611010" to "{\"list\":[]}",
            FocusModuleParser.TOOLS_DEFAULT_URL to fourTools,
        )
        val modules = loadFocusModules(9, fake::fetch)!!
        assertEquals(listOf("Tools"), kinds(modules))
        assertEquals(1, modules[0].order)
    }

    @Test fun load_aFailedPieceIsDropped_theOthersStillDraw() = runBlocking {
        val fake = Fake(*bodies6().filter { it.first != FocusModuleParser.NOTICE_URL + "101&is_insert_ad=-1" }.toTypedArray())
        val modules = loadFocusModules(6, fake::fetch)!!
        assertEquals(listOf("Carousel", "Tools", "Banner", "Carousel"), kinds(modules))
    }

    @Test fun load_configNotFetchedOrNull_isNull() = runBlocking {
        assertNull(loadFocusModules(6, Fake().let { f -> f::fetch }))
        assertNull(loadFocusModules(6, Fake(FocusModuleParser.CONFIG_URL + "6" to "not json").let { f -> f::fetch }))
    }

    @Test fun tabs_withModules_mapToTheirChannel() {
        assertEquals(6, FocusTab.FOCUS.moduleChannelId)
        assertEquals(9, FocusTab.NERF.moduleChannelId)
        assertNull(FocusTab.HOT_TODAY.moduleChannelId)
        assertNull(FocusTab.HOT_WEEK.moduleChannelId)
    }

    // ── 缓存与刷新 ──

    @Test fun store_loadsOncePerTab_refreshRefetchesAndKeepsTheOldOnFailure() = runBlocking {
        val fake = Fake(*bodies6())
        val store = FocusModulesStore(CoroutineScope(Dispatchers.Unconfined), fake::fetch)
        assertEquals(0, fake.asked.size)
        store.ensureLoaded(FocusTab.FOCUS)
        awaitUntil(detail = { mapOf("asked" to fake.asked.toList(), "modules" to store.modules(FocusTab.FOCUS).value.map { it::class.simpleName }, "busy" to store.isBusy(FocusTab.FOCUS)) }) {
            store.modules(FocusTab.FOCUS).value.size == 5 && !store.isBusy(FocusTab.FOCUS)
        }
        val askedFirst = fake.asked.size
        assertEquals(5, askedFirst)
        // 再看到这个页签不重取；没有模块的页签不发请求
        store.ensureLoaded(FocusTab.FOCUS); store.ensureLoaded(FocusTab.FOCUS)
        store.ensureLoaded(FocusTab.HOT_TODAY); store.ensureLoaded(FocusTab.HOT_WEEK)
        assertEquals(askedFirst, fake.asked.size)
        assertTrue(store.modules(FocusTab.HOT_TODAY).value.isEmpty())
        // 刷新：公告这一次取不到 → 那一块不画，别的重取；旧的没被清空成空表
        fake.bodies[FocusModuleParser.NOTICE_URL + "101&is_insert_ad=-1"] = null
        store.refresh(FocusTab.FOCUS)
        awaitUntil { fake.asked.count { it == FocusModuleParser.CONFIG_URL + "6" } == 2 && !store.isBusy(FocusTab.FOCUS) }
        assertEquals(listOf("Carousel", "Tools", "Banner", "Carousel"), kinds(store.modules(FocusTab.FOCUS).value))
        // 配置取不到（站点不通）：留旧的
        fake.bodies[FocusModuleParser.CONFIG_URL + "6"] = null
        store.refresh(FocusTab.FOCUS)
        awaitUntil { fake.asked.count { it == FocusModuleParser.CONFIG_URL + "6" } == 3 && !store.isBusy(FocusTab.FOCUS) }
        assertEquals(listOf("Carousel", "Tools", "Banner", "Carousel"), kinds(store.modules(FocusTab.FOCUS).value))
    }

    @Test fun store_allToolsIsFetchedOnce_andAgainAfterARefresh() = runBlocking {
        val fake = Fake(*bodies6(), FocusModuleParser.TOOLS_ALL_URL to fourteenTools)
        val store = FocusModulesStore(CoroutineScope(Dispatchers.Unconfined), fake::fetch)
        assertEquals(13, store.allTools()!!.size)
        assertEquals(13, store.allTools()!!.size)
        assertEquals(1, fake.asked.count { it == FocusModuleParser.TOOLS_ALL_URL })
        store.ensureLoaded(FocusTab.FOCUS)
        awaitUntil { store.modules(FocusTab.FOCUS).value.size == 5 && !store.isBusy(FocusTab.FOCUS) }
        store.refresh(FocusTab.FOCUS)
        awaitUntil { !store.isBusy(FocusTab.FOCUS) }
        assertEquals(13, store.allTools()!!.size)
        assertEquals(2, fake.asked.count { it == FocusModuleParser.TOOLS_ALL_URL })
        // 取不到回 null（面板里写「加载失败」），下一次再取
        fake.bodies[FocusModuleParser.TOOLS_ALL_URL] = "not json"
        store.refresh(FocusTab.FOCUS)
        awaitUntil { !store.isBusy(FocusTab.FOCUS) }
        assertNull(store.allTools())
    }

    // ── 表头到了回不回最上面；板块速览列哪些 ──

    @Test fun revealHeaders_onlyWhenTheFirstCardIsStillTheFirstVisibleItemAtOffsetZero() {
        // 冷启动：模块到了，列表原来停在第一张卡上
        assertTrue(revealHeaders(0, 6, firstKey = 1L, firstOffset = 0, firstCardKey = 1L))
        // 往下翻过（看到的是第三张卡 / 第一张卡被裁了一截）：不动
        assertFalse(revealHeaders(0, 6, firstKey = 3L, firstOffset = 0, firstCardKey = 1L))
        assertFalse(revealHeaders(0, 6, firstKey = 1L, firstOffset = 180, firstCardKey = 1L))
        // 已经在表头上（停在最上面、模块本来就画着）：不用回
        assertFalse(revealHeaders(5, 6, firstKey = "module_0", firstOffset = 0, firstCardKey = 1L))
        // 表头没变多（变少了、没变）：不动
        assertFalse(revealHeaders(6, 6, firstKey = 1L, firstOffset = 0, firstCardKey = 1L))
        assertFalse(revealHeaders(6, 3, firstKey = 1L, firstOffset = 0, firstCardKey = 1L))
        // 列表是空的（没有第一张卡）：不动
        assertFalse(revealHeaders(0, 6, firstKey = null, firstOffset = 0, firstCardKey = null))
    }

    @Test fun recentBoards_newestFirst_deduped_capped_keepsTheOldName() {
        var list = emptyList<RecentBoardsStore.Entry>()
        list = RecentBoardsStore.add(list, 153, "卫星区")
        list = RecentBoardsStore.add(list, 175, "玩具交易区")
        list = RecentBoardsStore.add(list, 153, "")
        assertEquals(listOf(153L, 175L), list.map { it.fid })
        assertEquals("卫星区", list[0].name)
        list = RecentBoardsStore.add(list, 176, "NERF讨论")
        assertEquals("NERF讨论", list[0].name)
        assertEquals("卫星区", list[1].name)
        // 不合法的不记
        assertEquals(list, RecentBoardsStore.add(list, 0, "x"))
        repeat(40) { i -> list = RecentBoardsStore.add(list, 1000L + i, "板块$i") }
        assertEquals(RecentBoardsStore.KEEP, list.size)
        assertEquals("板块39", list[0].name)
        // 存了再读回来是一样的
        assertEquals(list, RecentBoardsStore.fromJson(RecentBoardsStore.toJson(list)))
        assertEquals(emptyList<RecentBoardsStore.Entry>(), RecentBoardsStore.fromJson("oops"))
        assertEquals(emptyList<RecentBoardsStore.Entry>(), RecentBoardsStore.fromJson(null))
    }

    /** 一个都没进过时缺省的七个；名字表里的 9 是个早已不在缺省表里的板块（「进过的全都不认识」那一相不该靠它） */
    @Test fun quickBoards_recentFirst_fallingBackToTheSeven() {
        val names = mapOf(153L to "卫星区", 175L to "玩具交易区", 176L to "NERF讨论", 198L to "射击娱乐", 194L to "新时代", 190L to "讨论", 195L to "求助")
        // 一个都没进过：缺省的七个，只知道名字的
        val fresh = quickBoards(emptyList()) { names[it] }
        assertEquals(RecentBoardsStore.DEFAULT_FIDS, fresh.map { it.fid })
        assertEquals("卫星区", fresh[0].name)
        // 进过的：按记的次序（最新的在前）；没记名字的从树里补；树里也没有的不列；凑不满 8 个就少列
        val recent = listOf(
            RecentBoardsStore.Entry(210, "进过的10"), RecentBoardsStore.Entry(209, ""), RecentBoardsStore.Entry(208, ""),
            RecentBoardsStore.Entry(207, "进过的7"), RecentBoardsStore.Entry(206, "进过的6"), RecentBoardsStore.Entry(205, "进过的5"),
            RecentBoardsStore.Entry(204, "进过的4"), RecentBoardsStore.Entry(203, "进过的3"), RecentBoardsStore.Entry(202, "进过的2"),
            RecentBoardsStore.Entry(201, "进过的1"),
        )
        val shown = quickBoards(recent) { fid -> if (fid == 209L) "树里补上的" else null }
        assertEquals(8, shown.size)
        assertEquals(QuickBoard(210, "进过的10"), shown[0])
        assertEquals(QuickBoard(209, "树里补上的"), shown[1])
        assertEquals(207L, shown[2].fid)
        // 进过的全都不认识：回到缺省的七个
        assertEquals(RecentBoardsStore.DEFAULT_FIDS, quickBoards(listOf(RecentBoardsStore.Entry(9, ""))) { names[it] }.map { it.fid })
        assertEquals(emptyList<QuickBoard>(), quickBoards(emptyList()) { null })
    }

    // ── 文字只写一处；样本页的数据 ──

    @Test fun moduleTexts_areTheOnesTheDeviceCheckReads() {
        assertEquals("常用工具", io.github.deserthouse.sdgun.feature.feed.FocusModuleText.TOOLS_TITLE)
        assertEquals("全部", io.github.deserthouse.sdgun.feature.feed.FocusModuleText.TOOLS_ALL)
        assertEquals("全部工具", io.github.deserthouse.sdgun.feature.feed.FocusModuleText.TOOLS_SHEET_TITLE)
        assertEquals("广告", io.github.deserthouse.sdgun.feature.feed.FocusModuleText.AD_TAG)
        assertEquals("公告", io.github.deserthouse.sdgun.feature.feed.FocusModuleText.NOTICE_LABEL)
        assertEquals("这里打不开", io.github.deserthouse.sdgun.feature.feed.FocusModuleText.APP_ONLY_NOTE_TITLE)
        assertEquals("知道了", io.github.deserthouse.sdgun.feature.feed.FocusModuleText.NOTE_OK)
        assertEquals("「关注动态」是官方客户端里的功能，这个客户端里做不了。",
            io.github.deserthouse.sdgun.feature.feed.FocusModuleText.appOnlyNote("关注动态"))
        assertEquals("这一项是官方客户端里的功能，这个客户端里做不了。",
            io.github.deserthouse.sdgun.feature.feed.FocusModuleText.appOnlyNote(" "))
        assertEquals(3_000L, io.github.deserthouse.sdgun.feature.feed.FocusModuleText.CAROUSEL_PERIOD_MS)
        assertEquals(3_000L, io.github.deserthouse.sdgun.feature.feed.FocusModuleText.NOTICE_PERIOD_MS)
    }

    @Test fun samplePageData_matchesTheModuleShapes() {
        assertEquals(3, SampleData.carousel.items.size)
        assertTrue(carouselIsAd(SampleData.carousel.items[1].link))
        assertFalse(carouselIsAd(SampleData.carousel.items[0].link))
        assertEquals(4, SampleData.tools.tools.size)
        assertEquals(7, SampleData.quickBoards.size)
        assertEquals(3, SampleData.notice.items.size)
        // 面板的 13 项对着 38.2 的表走一遍（游客）：4 项官方独有、4 项先去登录、3 项站内网页、2 项帖子
        val all = SampleData.toolsAll
        assertEquals(13, all.size)
        fun count(loggedIn: Boolean, match: (ModuleLink) -> Boolean) = all.count { match(ModuleLinks.classify(it.link, loggedIn, it.title)) }
        assertEquals(4, count(false) { it is ModuleLink.AppOnly })
        assertEquals(4, count(true) { it is ModuleLink.AppOnly })
        assertEquals(4, count(false) { it is ModuleLink.Login })
        assertEquals(0, count(true) { it is ModuleLink.Login })
        assertEquals(3, count(false) { it is ModuleLink.SiteWeb })
        assertEquals(7, count(true) { it is ModuleLink.SiteWeb })
        assertEquals(2, count(false) { it is ModuleLink.Thread })
        assertEquals(0, count(false) { it is ModuleLink.External || it is ModuleLink.None })
    }

    // ── 源码锁：钉接线 ──

    @Test fun lock_feedList_emitsModulesAsHeaderItemsBeforeTheCards() {
        val page = src("feature/feed/FocusPage.kt")
        val headerAt = page.indexOf("item(key = \"module_\${module.order}\", contentType = \"focus_module\")")
        val quickAt = page.indexOf("item(key = \"quick_boards\", contentType = \"focus_module\")")
        val cardsAt = page.indexOf("items(items, key = { it.id }) { item ->")
        assertTrue("模块的表头项在 FocusPage.kt 里", headerAt > 0)
        assertTrue("板块速览的表头项在 FocusPage.kt 里", quickAt > headerAt)
        assertTrue("表头项在卡片前面", cardsAt > quickAt)
        assertTrue(page.contains("FocusModuleItem(module, loggedIn, onOpenModuleLink, onOpenAllTools)"))
        assertTrue(page.contains("FocusQuickBoards(quickBoards, onOpen = onOpenQuickBoard)"))
        // 表头到了回最上面：判法是纯函数 revealHeaders（第一张可见的项按 key 认），回的动作是 scrollToItem(0)
        assertTrue(page.contains(
            "if (revealHeaders(before, headerCount, firstKey, listState.firstVisibleItemScrollOffset, items.firstOrNull()?.id)) {\n" +
                "            listState.scrollToItem(0)",
        ))
        assertTrue(page.contains("val firstKey = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key"))
        // 「全部工具」面板画在页面里，清单由调用方给
        assertTrue(page.contains("load = loadAllTools, loggedIn = loggedIn, onOpenLink = onOpenModuleLink,"))
    }

    @Test fun lock_mainActivity_refreshesModulesWithTheFeed_andRoutesModuleLinks() {
        val act = src("MainActivity.kt")
        assertTrue(act.contains("FocusModulesStore(focusScope)"))
        assertTrue(act.contains(
            "onRetry = {\n                        vm.load(channel)\n                        moduleStore.refresh(channel.tab)\n                    },",
        ))
        assertEquals(3, Regex("moduleStore\\.ensureLoaded\\(").findAll(act).count())
        assertTrue(act.contains("modules = focusModules,"))
        assertTrue(act.contains("loadAllTools = { moduleStore.allTools() },"))
        assertTrue(act.contains("loggedIn = focusToken.isNotBlank(),"))
        // 分流：登录面、外链对话框（与网页里同一个状态）、说明
        assertTrue(act.contains("ModuleLink.Login -> navController.navigate(\"login\")"))
        assertTrue(act.contains("ModuleLink.External -> state.externalLink = t.url"))
        assertTrue(act.contains("ModuleLink.AppOnly -> moduleNote = t.name"))
        assertTrue(act.contains("ModuleLink.SiteWeb -> {\n                webView.loadUrl(UrlRules.normalizeInternal(t.url))\n                openShell()"))
        assertTrue(act.contains("FocusModuleNote(name) { moduleNote = null }"))
        // 板块速览只在「聚焦」上；进板块页记一笔（记在板块页的路由里、线程路由之前）
        assertTrue(act.contains("if (channel.tab == io.github.deserthouse.sdgun.feature.feed.FocusTab.FOCUS) quickBoards = quickBoardsNow()"))
        val boardRoute = act.indexOf("composable(\"board/{fid}?name={name}\")")
        val record = act.indexOf("RecentBoardsStore.record(")
        val threadRoute = act.indexOf("composable(\"thread/{tid}/{fid}?pid={pid}\")")
        assertTrue(boardRoute > 0 && record > boardRoute && threadRoute > record)
    }

    // ── 卡等模块落定（2027-01-02：浏览器的首页量出同一个问题——先出卡、后出模块，整列被推下去）──

    @Test fun waitForModules_truthTable() {
        // 模块没落定、也没等够：等（骨架接着画）
        assertTrue(waitForModules(modulesSettled = false, waitOver = false))
        // 落定了（到了、空了、取不到都算）：不等
        assertFalse(waitForModules(modulesSettled = true, waitOver = false))
        // 没落定但等够了预算（接口卡住）：不等
        assertFalse(waitForModules(modulesSettled = false, waitOver = true))
        assertFalse(waitForModules(modulesSettled = true, waitOver = true))
        assertEquals(1500L, MODULE_WAIT_MS)
    }

    @Test fun store_settled_flipsWhenTheFirstLoadEnds_evenWhenItFails_tabsWithoutModulesStartSettled() = runBlocking {
        val fake = Fake(FocusModuleParser.CONFIG_URL + "6" to "not json")
        val store = FocusModulesStore(CoroutineScope(Dispatchers.Unconfined), fake::fetch)
        assertFalse(store.settled(FocusTab.FOCUS).value)
        assertFalse(store.settled(FocusTab.NERF).value)
        assertTrue(store.settled(FocusTab.HOT_TODAY).value)
        assertTrue(store.settled(FocusTab.HOT_WEEK).value)
        store.ensureLoaded(FocusTab.FOCUS)
        awaitUntil { !store.isBusy(FocusTab.FOCUS) }
        assertTrue("配置取不到也算落定——卡不能一直等着", store.settled(FocusTab.FOCUS).value)
        assertTrue(store.modules(FocusTab.FOCUS).value.isEmpty())
        assertFalse("别的页签不受影响", store.settled(FocusTab.NERF).value)
    }

    @Test fun lock_focusPage_cardsWaitForTheModules_withABudget() {
        val page = src("feature/feed/FocusPage.kt")
        val gateAt = page.indexOf("if (waitForModules(modulesSettled, moduleWaitOver)) {")
        val skeletonAt = page.indexOf("rows = 5, withMedia = true, modifier = Modifier.fillMaxSize())", gateAt + 1)
        val feedListAt = page.indexOf("FeedList(", gateAt + 1)
        assertTrue("卡到了、模块没落定：数据分支先过这一道门", gateAt > 0)
        assertTrue("门里画的是骨架", skeletonAt > gateAt && skeletonAt < feedListAt)
        assertTrue("等够预算就放：记着是哪个页签的（换页签不带上一页签的「等完了」）", page.contains(
            "var moduleWaitOver by remember(currentTab) { mutableStateOf(false) }\n" +
                "    LaunchedEffect(currentTab, modulesSettled) {\n" +
                "        if (!modulesSettled) {\n" +
                "            kotlinx.coroutines.delay(MODULE_WAIT_MS)",
        ))
        assertTrue("判法与预算在一处", page.contains("internal fun waitForModules(modulesSettled: Boolean, waitOver: Boolean): Boolean = !modulesSettled && !waitOver"))
        assertTrue("FocusPage 把落定与否交给 FocusFeed", page.contains("loadAllTools = loadAllTools, modulesSettled = modulesSettled,"))
        val act = src("MainActivity.kt")
        assertTrue(act.contains("val focusModulesSettled by moduleStore.settled(channel.tab).collectAsState()"))
        assertTrue(act.contains("modulesSettled = focusModulesSettled,"))
        val store = src("feature/feed/FocusModules.kt")
        assertTrue("取数落定（到了、空了、取不到）才算落定", store.contains(
            "busy.getValue(tab).set(false)\n            settled.getValue(tab).value = true",
        ))
        assertTrue(store.contains("MutableStateFlow(it.moduleChannelId == null)"))
    }

    @Test fun lock_moduleViews_fitNotCrop_pauseOffScreen_andTextsFromOnePlace() {
        val views = src("feature/feed/FocusModuleViews.kt")
        // 轮播与横幅：等比放下不裁（卡片上的图是裁的）
        assertEquals(2, Regex("contentScale = ContentScale\\.Fit").findAll(views).count())
        assertTrue(views.contains(".aspectRatio(module.ratio)"))
        // 轮播与公告的节拍走 repeatOnLifecycle（页面不在前台不翻）；手指按着不翻
        assertEquals(2, Regex("repeatOnLifecycle\\(Lifecycle\\.State\\.STARTED\\)").findAll(views).count())
        assertTrue(views.contains("if (pages.size <= 1 || pressed) return@LaunchedEffect"))
        assertTrue(views.contains("delay(FocusModuleText.CAROUSEL_PERIOD_MS)"))
        assertTrue(views.contains("delay(FocusModuleText.NOTICE_PERIOD_MS)"))
        assertTrue(views.contains("FocusModuleText.TOOLS_TITLE,"))
        assertTrue(views.contains("beyondViewportPageCount = 1,"))
        // 置灰的判法与分流用的是同一个 classify；面板里点一格先收面板再走链接
        assertTrue(views.contains("ModuleLinks.classify(tool.link, loggedIn, tool.title) is ModuleLink.AppOnly"))
        assertEquals(2, Regex("is ModuleLink\\.AppOnly").findAll(views).count())
        assertTrue(views.contains("onDismiss()\n                            onOpenLink(tool.title, tool.link)"))
        // 取图缺省还是裁：别的调用方不受这一批影响
        val images = src("core/image/SdImages.kt")
        assertTrue(images.contains("contentScale: ContentScale = ContentScale.Crop,"))
        assertTrue(images.contains("contentScale = contentScale,"))
    }
}
