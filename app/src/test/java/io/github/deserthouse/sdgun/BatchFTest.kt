package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.core.model.WriteMemory
import io.github.deserthouse.sdgun.core.network.SdApi
import io.github.deserthouse.sdgun.core.image.SdImages
import io.github.deserthouse.sdgun.core.model.WriteUiPhase
import io.github.deserthouse.sdgun.data.repository.BoardListRepository
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.feature.community.BoardViewModel
import io.github.deserthouse.sdgun.feature.thread.ThreadViewModel
import io.github.deserthouse.sdgun.feature.thread.likeLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 批 F（2027-01-01，「能从代码上看出问题的就先修」）里用到本批新接口的行为用例：
 * B 回复之后落在哪、E3 跳楼等首屏的上限、G 登录限定板块登录后重取、C 站方的 is_applaud 与按账号的记录、H 请求头的纯函数。
 * 源码锁和只用旧接口写得出来的 E1 / E2 在 [BatchFOldSourceRedTest]（那一组在没改的源码上是红的）。
 * 行为类的用例里带一条「反例」：把老做法钉成反例，看得出新旧差在哪。
 */
class BatchFTest {

    private fun floor(pid: Long, fl: Int, page: Int = 1) = ThreadRepository.Floor(
        pid = pid, floor = fl, authorName = null, authorId = null, avatarUrl = null,
        contentHtml = "", pics = emptyList(), createTime = null, applaudCount = null,
        isPublisher = false, page = page,
    )

    /** 第 p 页两楼：p*10+1、p*10+2 */
    private fun page(p: Int, total: Int) = ThreadRepository.FloorsPage(
        listOf(floor(p * 10L + 1, p, p), floor(p * 10L + 2, p + 1, p)), p, total,
    )

    private fun op(tid: Long) = ThreadRepository.ThreadOP(
        tid = tid, pid = tid, fid = 9L, title = "t", contentHtml = "", authorName = null,
        authorId = 7L, avatarUrl = null, createTime = null, viewCount = null,
        replyCount = null, pics = emptyList(),
    )

    private suspend fun await(vm: ThreadViewModel, ticks: Int = 400, cond: () -> Boolean) {
        var n = 0
        while (!cond() && n++ < ticks) delay(5)
    }

    private fun vm(total: Int, firstPage: (suspend () -> ThreadRepository.FloorsPage?)? = null, waitMs: Long = 60_000) =
        ThreadViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchOp = { t, _ -> op(t) },
            fetchFloors = { _, p, _, _ -> if (p == 1 && firstPage != null) firstPage() else page(p, total) },
            jumpPollMs = 1,
            jumpWaitMs = waitMs,
        )

    // ══ B 回复成功之后落在哪（独立复审 R2-15）══

    @Test
    fun `B1 回复成功 正序长帖翻到最后一页 停在那一页的最后一楼`() = runBlocking {
        val vm = vm(3)
        vm.start(1, 0)
        await(vm) { vm.floorsState is UiState.Data<*> }
        vm.loadMore(1)
        await(vm) { vm.floorPage == 2 }
        vm.afterReply(1)
        await(vm) { vm.floorPage == 3 }
        await(vm) { vm.jumpState is ThreadViewModel.JumpState.Idle }
        assertEquals("翻到最后一页", 3, vm.floorPage)
        assertEquals("停在最后一楼（第 3 页的 32）", 32L, vm.pendingLocate)
    }

    @Test
    fun `B2 回复成功 倒序照旧回第 1 页 不另定位`() = runBlocking {
        val vm = vm(3)
        vm.start(1, 0)
        await(vm) { vm.floorsState is UiState.Data<*> }
        vm.toggleOrder(1)
        await(vm) { vm.floorsState is UiState.Data<*> && vm.descending }
        vm.loadMore(1)
        await(vm) { vm.floorPage == 2 }
        vm.afterReply(1)
        await(vm) { vm.floorsState is UiState.Data<*> }
        assertEquals(1, vm.floorPage)
        assertNull("倒序回第 1 页就行，不定位", vm.pendingLocate)
        assertTrue(vm.jumpState is ThreadViewModel.JumpState.Idle)
    }

    @Test
    fun `B3 回复成功 正序单页帖直接停到最后一楼`() = runBlocking {
        val vm = vm(1)
        vm.start(1, 0)
        await(vm) { vm.floorsState is UiState.Data<*> }
        vm.afterReply(1)
        await(vm) { vm.pendingLocate != null }
        assertEquals(12L, vm.pendingLocate)
        assertEquals(1, vm.floorPage)
    }

    @Test
    fun `B4 回复成功之后翻页的中途换了排序 这一趟作废`() = runBlocking {
        val vm = vm(60, firstPage = { delay(200); page(1, 60) })
        vm.start(1, 0)
        await(vm) { vm.floorsState is UiState.Data<*> }
        vm.afterReply(1)                 // 重取第 1 页要 200 毫秒
        vm.toggleOrder(1)                // 中途换成倒序：翻到最后一页那一趟不该再往下走
        await(vm) { vm.floorsState is UiState.Data<*> && vm.descending }
        delay(300)
        assertTrue("没有停在「正在定位」（实际 ${vm.jumpState}）", vm.jumpState is ThreadViewModel.JumpState.Idle)
        assertNull(vm.pendingLocate)
        assertEquals(1, vm.floorPage)
    }

    @Test
    fun `B 反例 老做法 retryFloors 在正序长帖里回到第 1 页`() = runBlocking {
        val vm = vm(3)
        vm.start(1, 0)
        await(vm) { vm.floorsState is UiState.Data<*> }
        vm.loadMore(1)
        await(vm) { vm.floorPage == 2 }
        vm.retryFloors(1)   // 回复成功之后原来调的就是它
        await(vm) { vm.floorsState is UiState.Data<*> }
        assertEquals("老做法：回到第 1 页", 1, vm.floorPage)
        assertNull(vm.pendingLocate)
    }

    // ══ E 跳楼等首屏的上限（E1、E2 在 BatchFOldSourceRedTest）══

    @Test
    fun `E3 跳楼 首屏一直不到 等到上限报没加载出来 不无限等`() = runBlocking {
        val vm = vm(3, firstPage = { delay(60_000); page(1, 3) }, waitMs = 30)
        vm.start(1, 0)
        vm.jumpTo(1, targetPid = 11L)
        await(vm, ticks = 2000) { vm.jumpState !is ThreadViewModel.JumpState.Searching }
        assertTrue(vm.jumpState.toString(), vm.jumpState is ThreadViewModel.JumpState.PageFailed)
    }

    // ══ G 登录限定板块（独立复审 R1-03）══

    private fun row(tid: Long) = BoardListRepository.ThreadRow(
        tid = tid, title = "t$tid", authorName = null, authorId = null, avatarUrl = null,
        coverUrl = null, replyCount = null, viewCount = null, lastReplyTime = null,
        isTop = false, isDigest = false, applaudCount = null,
    )

    @Test
    fun `G1 登录限定板块 登录之后回到这一页自动重取 没登录照旧停着`() = runBlocking {
        var signedIn = false
        var calls = 0
        val vm = BoardViewModel(
            CoroutineScope(Dispatchers.Unconfined),
            fetchPage = { _, _, _, _ ->
                calls++
                if (signedIn) BoardListRepository.PageResult(listOf(row(1)), 1, 2)
                else BoardListRepository.PageResult(emptyList(), 1, 1, authRequired = true)
            },
            fetchMeta = { null },
            signedIn = { signedIn },
        )
        vm.start(5)
        assertTrue(vm.listState is UiState.AuthRequired)
        vm.ensureStarted(5)
        assertEquals("没登录：不重取，停在那张脸上", 1, calls)
        signedIn = true
        vm.ensureStarted(5)
        assertTrue("登录之后回来：重取（实际 ${vm.listState}，取了 $calls 次）", vm.listState is UiState.Data<*>)
        assertEquals(2, calls)
    }

    @Test
    fun `G2 读接口的请求头 登录了带身份 没登录是普通的浏览器 UA`() {
        val tokenUa = SdApi.readUa("abc123", "tok")
        assertEquals("游客是普通的浏览器 UA", SdApi.PLAIN_WEB_UA, SdApi.readUa("abc123", null))
        assertEquals("空令牌也算没登录", SdApi.PLAIN_WEB_UA, SdApi.readUa("abc123", ""))
        assertEquals(SdApi.identityUa("abc123", "tok"), tokenUa)
        assertTrue(tokenUa.endsWith("|tok"))
    }

    @Test
    fun `G3 令牌过期了的回答 站方说 1001 才算 别的不算`() {
        // 2027-01-01 带一个失效的令牌量的：success:false、code 1001、「登录信息已过期请重新登录」
        assertTrue(SdApi.loginExpired("""{"success":false,"code":1001,"msg":"登录信息已过期请重新登录"}"""))
        assertFalse("登录限定的板块拒绝游客不是过期", SdApi.loginExpired("""{"success":false,"code":502,"msg":"尚未登录"}"""))
        assertFalse(SdApi.loginExpired("""{"success":true,"code":100,"list":[]}"""))
        assertFalse(SdApi.loginExpired("""{"success":false,"msg":"no code"}"""))
        assertFalse("不是 JSON", SdApi.loginExpired("<html>gateway</html>"))
        assertFalse(SdApi.loginExpired(""))
    }

    @Test
    fun `G4 按游客取到的正文摘掉 is_applaud 游客的 false 不是「你没赞过」`() {
        // 游客的回答（2027-01-01 量的）：主楼与每一行都是 is_applaud=false
        val guest = """{"success":true,"data":{"tid":7,"is_applaud":false,"applaud_count":3},
            "list":[{"id":11,"is_applaud":false,"applaud_count":17},{"id":12,"is_applaud":false}]}"""
        val o = org.json.JSONObject(SdApi.withoutApplaud(guest))
        assertFalse("主楼里的摘掉了", o.getJSONObject("data").has("is_applaud"))
        assertEquals("别的键都还在", 3, o.getJSONObject("data").getInt("applaud_count"))
        val rows = o.getJSONArray("list")
        assertFalse(rows.getJSONObject(0).has("is_applaud"))
        assertEquals(17, rows.getJSONObject(0).getInt("applaud_count"))
        assertFalse(rows.getJSONObject(1).has("is_applaud"))
        assertEquals("摘掉之后解析出来是「没说」", null, ThreadRepository.parseApplauded(rows.getJSONObject(0)))
        assertEquals("<html>gateway</html>", SdApi.withoutApplaud("<html>gateway</html>"))
        assertEquals("空正文原样", "", SdApi.withoutApplaud(""))
        assertEquals("没有 data 的信封也不坏", """{"success":true,"list":[]}""", SdApi.withoutApplaud("""{"success":true,"list":[]}"""))
    }

    // ══ H 设备身份（独立复审 R1-02 / R2-13）══

    @Test
    fun `H1 带身份的请求头 设备号 签名 令牌各就各位`() {
        val ua = SdApi.identityUa("abc123", "tok")
        assertTrue(ua.startsWith("Mozilla/5.0 (Linux; Android 16; Pixel 8) MAGAPPX|"))
        val segs = ua.substringAfter("MAGAPPX|").split("|")
        assertEquals(listOf("6.4.0-2.90-30042", "Android 16 google Pixel 8", "shuidan", "abc123",
            SdApi.sig1("abc123"), SdApi.sig2("abc123"), "tok"), segs)
        assertEquals("没有令牌是 7 段（MAGAPPX 在内）", 7, SdApi.identityUa("abc123", null).substring(SdApi.identityUa("abc123", null).indexOf("MAGAPPX|")).split("|").size)
    }

    // ══ C 赞过没有 站方说了听站方的 没说听记下来的（独立复审 R2-05 / R7-10 / R8-07）══

    @Test
    fun `C1 站方的 is_applaud 布尔 01 字符串都认 没有这个键是没说`() {
        fun v(json: String) = ThreadRepository.parseApplauded(JSONObject(json))
        assertEquals(true, v("""{"is_applaud":true}"""))
        assertEquals(false, v("""{"is_applaud":false}"""))
        assertEquals(true, v("""{"is_applaud":1}"""))
        assertEquals(false, v("""{"is_applaud":0}"""))
        assertEquals(true, v("""{"is_applaud":"1"}"""))
        assertEquals(false, v("""{"is_applaud":"0"}"""))
        assertNull("游客的回答里没有这个键", v("""{"applaud_count":3}"""))
        assertNull("JSON null 是没说", v("""{"is_applaud":null}"""))
        assertNull("认不出的写法是没说", v("""{"is_applaud":"yes"}"""))
    }

    @Test
    fun `C2 主楼与楼层解析时带上 is_applaud`() {
        val opJson = """{"success":true,"data":{"tid":7,"pid":7,"fid":9,"title":"t","content":"c","is_applaud":true}}"""
        assertEquals(true, ThreadRepository.parseOP(opJson)?.applauded)
        val floorsJson = """{"success":true,"total_page":1,"list":[
            {"id":11,"floor":2,"content":"a","user_name":"x","is_applaud":0},
            {"id":12,"floor":3,"content":"b","user_name":"y"}]}"""
        val floors = ThreadRepository.parseFloors(floorsJson, 1)?.floors.orEmpty()
        assertEquals(listOf(false, null), floors.map { it.applauded })
    }

    private class MapSink : WriteMemory.Sink {
        val map = mutableMapOf<String, String>()
        override fun load(kind: String): String? = map[kind]
        override fun save(kind: String, value: String) { map[kind] = value }
    }

    @Test
    fun `C3 赞过与收藏过按账号记 落盘之后另一个实例读得回来`() {
        val sink = MapSink()
        val a = WriteMemory(sink)
        a.load()
        a.setApplauded("u1", 11L, true)
        a.setCollected("u1", 77L, true)
        a.setApplauded("u2", 11L, false)
        assertTrue(a.isApplauded("u1", 11L))
        assertFalse("别的账号看不到这一份", a.isApplauded("u2", 11L))
        assertFalse(a.isApplauded("u1", 12L))
        assertTrue(a.isCollected("u1", 77L))
        assertFalse(a.isCollected("u2", 77L))
        // 重启：新的实例从同一份存档读回来
        val b = WriteMemory(sink)
        assertTrue(b.isApplauded("u1", 11L))
        assertTrue(b.isCollected("u1", 77L))
        // 取消赞 / 取消收藏：记下来的跟着去掉
        a.setApplauded("u1", 11L, false)
        a.setCollected("u1", 77L, false)
        val c = WriteMemory(sink)
        assertFalse(c.isApplauded("u1", 11L))
        assertFalse(c.isCollected("u1", 77L))
    }

    @Test
    fun `C4 记下来的存档坏了 只跳过坏片段`() {
        assertEquals(mapOf("u1:12" to true, "guest:9" to true), WriteMemory.decode("u1:12,bad,guest:9,"))
        assertEquals(emptyMap<String, Boolean>(), WriteMemory.decode(null))
        assertEquals(emptyMap<String, Boolean>(), WriteMemory.decode(""))
        assertEquals("u1:12,u1:14", WriteMemory.encode(listOf("u1:12", "u1:14", "bad")))
    }

    @Test
    fun `C5 一批数据到了 站方说了听站方的 没说听记下来的 在途的不动`() {
        // 站方说 11 赞过、12 没赞过、13 没说（记下来是赞过）、14 没说也没记（按钮上却有——站不住）、15 在途
        val current = setOf(12L, 14L, 15L)
        val items = listOf(11L to true as Boolean?, 12L to false, 13L to null, 14L to null, 15L to true)
        val remembered = setOf(13L, 15L)
        val inFlight = setOf(15L)
        val d = WriteMemory.reconcile(current, items, remembered, inFlight)
        assertEquals(setOf(11L, 13L, 15L), d.applauded)
        assertEquals("11 记成赞过；12 本来就没记、不用写；13、14 不用写；15 在途不动", listOf(11L to true), d.writes)
        // 站方说没赞过、记下来的却是赞过（在别的设备上取消过）：按钮和记下来的都跟着改
        val d4 = WriteMemory.reconcile(setOf(31L), listOf(31L to false), setOf(31L), emptySet())
        assertEquals(emptySet<Long>(), d4.applauded)
        assertEquals(listOf(31L to false), d4.writes)
        // 站方没说、记下来的也没有、按钮上却有：这一条站没住，去掉
        val d2 = WriteMemory.reconcile(setOf(21L), listOf(21L to null), emptySet(), emptySet())
        assertEquals(emptySet<Long>(), d2.applauded)
        assertEquals(emptyList<Pair<Long, Boolean>>(), d2.writes)
        // 编号不合法的跳过
        val d3 = WriteMemory.reconcile(emptySet(), listOf(0L to true, -1L to true), emptySet(), emptySet())
        assertEquals(emptySet<Long>(), d3.applauded)
    }

    @Test
    fun `C6 收藏行里的帖子编号从 link 里取`() {
        assertEquals(123L, ProfileRepository.collectTid("https://bbs.sdgun.com.cn/forum.php?mod=viewthread&tid=123"))
        assertEquals(456L, ProfileRepository.collectTid("https://x/?a=1&tid=456&b=2"))
        assertEquals(0L, ProfileRepository.collectTid("https://x/?a=1"))
        assertEquals(0L, ProfileRepository.collectTid(null))
        assertEquals("atid= 不算", 0L, ProfileRepository.collectTid("https://x/?atid=9"))
    }

    @Test
    fun `C7 楼层上点赞按钮的字 进来时读回的已赞也写已赞 不只这一页里刚赞的`() {
        // 上机 L3（2027-01-01）：记下来的读回来了、数字加了 1，字却还写着「赞」——原来只有 Done 才写「已赞」
        assertEquals("已赞 18 · 取消", likeLabel(WriteUiPhase.Idle, applauded = true, count = 18))
        assertEquals("已赞 18 · 取消", likeLabel(WriteUiPhase.Done, applauded = true, count = 18))
        assertEquals("赞 17", likeLabel(WriteUiPhase.Idle, applauded = false, count = 17))
        assertEquals("赞 17", likeLabel(WriteUiPhase.Done, applauded = false, count = 17))
        assertEquals("…", likeLabel(WriteUiPhase.Pending, applauded = true, count = 18))
        assertEquals("赞失败", likeLabel(WriteUiPhase.Failed, applauded = false, count = 17))
        assertEquals("待核对", likeLabel(WriteUiPhase.Verify, applauded = false, count = 17))
        assertEquals("没有数：已赞 · 取消", "已赞 · 取消", likeLabel(WriteUiPhase.Idle, applauded = true, count = null))
        assertEquals("赞", likeLabel(WriteUiPhase.Idle, applauded = false, count = null))
    }

    @Test
    fun `C 反例 老做法 Idle 时一律写赞 读回的已赞看不出来`() {
        // 老代码的 when 写在 FloorCard 里：Idle -> "赞 N"，不看 applauded。这里钉住同一组输入在新判法下不是「赞」
        assertFalse(likeLabel(WriteUiPhase.Idle, applauded = true, count = 18).startsWith("赞 "))
    }

    // ══ K 长图的缩略图（2.8.0 起的已知项：30000×1004、3.1 MB 的长图整张取回来做缩略图）══

    private val strip = "https://picapp.sdgun.net/pic/20260123/1769107988073954788.jpg"   // 640×7075、548 KB（2027-01-01 量的）

    @Test
    fun `K1 大图缩略图 图床认缩图参数 正文到线 边是缩略图一档 才改取缩好的`() {
        assertEquals(strip + "?imageView2/0/w/719/h/719", SdImages.resizedUrlForLargeImage(strip, 3_100_000, 360))
        assertEquals("边 256 → 511", strip + "?imageView2/0/w/511/h/511", SdImages.resizedUrlForLargeImage(strip, 548_121, 256))
        assertEquals("第二个图床（明文）", "http://sdgun.ymgames.com.cn/p/a.jpg?imageView2/0/w/719/h/719",
            SdImages.resizedUrlForLargeImage("http://sdgun.ymgames.com.cn/p/a.jpg", 600_000, 360))
        assertEquals("地址上已有参数：接在后面", "http://sdgun.ymgames.com.cn/p/a.jpg?v=1&imageView2/0/w/719/h/719",
            SdImages.resizedUrlForLargeImage("http://sdgun.ymgames.com.cn/p/a.jpg?v=1", 600_000, 360))
        assertEquals("刚好到线也取", strip + "?imageView2/0/w/719/h/719", SdImages.resizedUrlForLargeImage(strip, SdImages.LARGE_IMAGE_BYTES, 360))
        assertNull("正文不到线：照原地址取", SdImages.resizedUrlForLargeImage(strip, SdImages.LARGE_IMAGE_BYTES - 1, 360))
        assertNull("正文长度不知道（没有 Content-Length）", SdImages.resizedUrlForLargeImage(strip, -1, 360))
        assertNull("头像主机不认", SdImages.resizedUrlForLargeImage("https://bbs.sdgun.com.cn/uc_server/avatar.php?uid=1&size=middle", 900_000, 96))
        assertNull("站内附件不认", SdImages.resizedUrlForLargeImage("https://bbs.sdgun.com.cn/data/attachment/image/a.jpg", 900_000, 360))
        assertNull("别的图床不认", SdImages.resizedUrlForLargeImage("https://img.example.com/a.jpg", 900_000, 360))
        assertNull("边太大（看图那一档）不替用户省", SdImages.resizedUrlForLargeImage(strip, 900_000, 513))
        assertNull("边 0", SdImages.resizedUrlForLargeImage(strip, 900_000, 0))
        assertNull("已经带过缩图参数的不叠", SdImages.resizedUrlForLargeImage(strip + "?imageView2/0/w/719/h/719", 900_000, 360))
        assertNull("同一个图床上的视频不缀（缀了取不回来）", SdImages.resizedUrlForLargeImage(
            "http://picapp.sdgun.net/video/20260110/1768056190195859_244.mp4", 2_076_751, 320))
        assertNull("没有扩展名的地址不缀", SdImages.resizedUrlForLargeImage("http://picapp.sdgun.net/pic/x", 900_000, 360))
        assertNull("不是地址", SdImages.resizedUrlForLargeImage("not a url", 900_000, 360))
    }

    @Test
    fun `K2 缩过之后解出来的不比原来差 占的内存不超原来的上界`() {
        // 原来：7075 的长边解成 442（16 倍降采样，落在 [360, 720) 里）；缩过：65×719，不再降采样
        assertEquals(16, SdImages.sampleSize(640, 7075, 360))
        assertEquals(1, SdImages.sampleSize(65, 719, 360))
        assertEquals(1, SdImages.sampleSize(719, 719, 360))
        assertEquals("2·maxEdge−1 的边不再往小里采样；到 2·maxEdge 就会", 1, SdImages.sampleSize(719, 100, 360))
        assertEquals(2, SdImages.sampleSize(720, 100, 360))
    }

    @Test
    fun `K 反例 老做法 任何图都照原地址整张取`() {
        // 老代码里没有这一步：长图 3.1 MB 整张取回。这里钉住新判法在长图上一定给出缩过的地址（老做法是 null）
        assertTrue(SdImages.resizedUrlForLargeImage("http://picapp.sdgun.net/pic/x.jpg", 3_100_000, 320)!!.endsWith("?imageView2/0/w/639/h/639"))
    }
}
