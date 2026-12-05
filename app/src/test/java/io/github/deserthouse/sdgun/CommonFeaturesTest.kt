package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.MutationResult
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.core.network.SdApi
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.feature.account.EditOutcome
import io.github.deserthouse.sdgun.feature.account.ProfileEdits
import io.github.deserthouse.sdgun.feature.account.avatarNotice
import io.github.deserthouse.sdgun.feature.account.avatarOutcomeOf
import io.github.deserthouse.sdgun.feature.account.signNotice
import io.github.deserthouse.sdgun.feature.account.signOutcomeOf
import io.github.deserthouse.sdgun.feature.profile.MY_REPLIES_EMPTY_TEXT
import io.github.deserthouse.sdgun.feature.profile.MyRepliesPager
import io.github.deserthouse.sdgun.feature.profile.replyLine
import io.github.deserthouse.sdgun.feature.profile.replyMeta
import io.github.deserthouse.sdgun.feature.profile.syntheticMyReplies
import io.github.deserthouse.sdgun.feature.community.syntheticSearchUsers
import io.github.deserthouse.sdgun.feature.messages.messageBlocks
import io.github.deserthouse.sdgun.feature.messages.syntheticConversation
import io.github.deserthouse.sdgun.feature.thread.ContentBlock
import io.github.deserthouse.sdgun.feature.thread.groupInlineBlocks
import io.github.deserthouse.sdgun.feature.messages.UnreadOwner
import io.github.deserthouse.sdgun.feature.messages.badgeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 批 A1b（安卓常用功能，docs/official_gap_audit_2026-11-30.md §十一）里纯逻辑部分的回归。
 * 样本的键名与类型取自真实接口（2026-12-05 只读探针实测的形态），值是编的。
 * 上机才能验的部分见 tests/av20_common_features.py。
 */
class CommonFeaturesTest {

    // ---------------- A-07：帖子页的板块名 ----------------

    @Test
    fun `主楼带着所在板块名（threadView 的 forum_name，真实帖 4475248 在「卫星区」）`() {
        val op = ThreadRepository.parseOP(
            """{"success":true,"code":100,"data":{"tid":4475248,"pid":4475248,"fid":153,"forum_name":"卫星区",
                "title":"幻影注塑杠杆发射器","content":"<p>正文</p>","user_id":654652,"user_name":"某人"}}""",
        )!!
        assertEquals(153L, op.fid)
        assertEquals("卫星区", op.forumName)
    }

    @Test
    fun `没有板块名、或写成字符串 null 时主楼的板块名是空，界面上不出这一行`() {
        val noField = ThreadRepository.parseOP("""{"data":{"tid":1,"title":"t","fid":153}}""")!!
        val nullString = ThreadRepository.parseOP("""{"data":{"tid":1,"title":"t","fid":153,"forum_name":"null"}}""")!!
        val blank = ThreadRepository.parseOP("""{"data":{"tid":1,"title":"t","fid":153,"forum_name":" "}}""")!!
        assertNull(noField.forumName)
        assertNull(nullString.forumName)
        assertNull(blank.forumName)
    }

    // ---------------- A-10：搜索结果的头像 ----------------

    @Test
    fun `用户搜索的行头像键是 head（2026-11-05 真数据实采的形态），此前只认 user_head`() {
        val rows = ProfileRepository.parsePeople(
            """{"success":true,"list":[{"id":100001,"name":"甲","head":"https://bbs.sdgun.com.cn/uc_server/avatar.php?uid=100001","cert_des":""}]}""",
        )!!
        assertEquals(100001L, rows[0].userId)
        assertEquals("https://bbs.sdgun.com.cn/uc_server/avatar.php?uid=100001", rows[0].head)
    }

    @Test
    fun `粉丝关注列表的头像键 user_head 照旧认，两个键都在时以 user_head 为准`() {
        val rows = ProfileRepository.parsePeople(
            """{"success":true,"list":[
                {"user_id":7,"user_name":"乙","user_head":"https://bbs.sdgun.com.cn/a.gif","head":"https://bbs.sdgun.com.cn/b.gif"},
                {"user_id":8,"user_name":"丙","avatar":"https://picapp.sdgun.net/c.png"}]}""",
        )!!
        assertEquals("https://bbs.sdgun.com.cn/a.gif", rows[0].head)
        assertEquals("https://picapp.sdgun.net/c.png", rows[1].head)
    }

    @Test
    fun `合成搜索结果：三个人的编号互不相同（列表 key 不撞），两个带头像地址、一个没有`() {
        val rows = syntheticSearchUsers()
        assertEquals(3, rows.size)
        assertEquals(3, rows.map { it.userId }.toSet().size)
        assertTrue(rows.all { it.userId <= 0 })          // 不可点：合成的人不落到真实用户的主页
        assertEquals(2, rows.count { it.head?.startsWith("https://") == true })
    }

    // ---------------- A-09：消息未读角标 ----------------

    /** 2026-12-05 只读探针实测的 v3 userNotifyIndex 形态（值是编的） */
    private val indexV3 = """{"success":true,"code":100,"msg":null,"data":{"open_letter":1,"has_letter":false,
        "notifyList":[{"code":"at","count":2,"content":"","create_time":"","create_time_str":""},
                      {"code":"focus","count":0,"content":"","create_time":"","create_time_str":""},
                      {"code":"chat","count":3,"content":"","create_time":"","create_time_str":""}]}}"""

    @Test
    fun `未读数是各分类 count 之和；has_letter 是布尔`() {
        assertEquals(ProfileRepository.Unread(count = 5, hasLetter = false), ProfileRepository.parseUnread(indexV3))
    }

    @Test
    fun `计数写成字符串、或没有分类列表、或拒绝、或不是 JSON`() {
        assertEquals(
            ProfileRepository.Unread(4, true),
            ProfileRepository.parseUnread("""{"success":true,"data":{"has_letter":true,"notifyList":[{"code":"at","count":"4"}]}}"""),
        )
        assertEquals(
            ProfileRepository.Unread(0, false),
            ProfileRepository.parseUnread("""{"success":true,"data":{"has_letter":false}}"""),
        )
        assertNull(ProfileRepository.parseUnread("""{"success":false,"code":1001,"msg":"请先登录"}"""))
        assertNull(ProfileRepository.parseUnread("""{"success":"true","data":{}}"""))     // success 不是布尔 = 未知信封
        assertNull(ProfileRepository.parseUnread("""<html>网关页</html>"""))
    }

    @Test
    fun `角标上的字：0 不显示，99 以内写数字，再大写 99+`() {
        assertEquals("", badgeText(0))
        assertEquals("", badgeText(-3))
        assertEquals("5", badgeText(5))
        assertEquals("99", badgeText(99))
        assertEquals("99+", badgeText(100))
        assertEquals("99+", badgeText(12345))
    }

    /** 测试用的所有者： Unconfined 调度（不切线程，结果当场可见）。取数函数用尾随 lambda 传，所以放在最后 */
    private fun owner(
        clock: () -> Long = { 1_000L },
        loader: suspend (String) -> ProfileRepository.PrivateResult<ProfileRepository.Unread>,
    ) = UnreadOwner(
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined), clock = clock, loader = loader,
    )

    private val ok5 = ProfileRepository.PrivateResult.Ok(ProfileRepository.Unread(5, true))

    @Test
    fun `游客不请求；登录后取一次；取失败保持上次的值；登录过期清掉；退出登录清掉且不再请求`() = kotlinx.coroutines.runBlocking {
        var calls = 0
        var next: ProfileRepository.PrivateResult<ProfileRepository.Unread> = ok5
        val o = owner { calls++; next }
        o.onSession("")
        o.refresh(force = true)
        assertEquals(0, calls)                                   // 游客：一个请求都不发
        assertEquals(null, o.value)
        assertTrue(o.onSession("t"))
        assertEquals(1, calls)
        assertEquals(ProfileRepository.Unread(5, true), o.value)
        next = ProfileRepository.PrivateResult.Failed
        o.refresh(force = true)
        assertEquals(ProfileRepository.Unread(5, true), o.value)  // 取不到 ≠ 没有未读
        next = ProfileRepository.PrivateResult.AuthExpired
        o.refresh(force = true)
        assertEquals(null, o.value)                               // 登录已过期：不再显示旧的数
        next = ok5
        o.refresh(force = true)
        assertEquals(ProfileRepository.Unread(5, true), o.value)
        assertTrue(o.onSession(""))
        assertEquals(null, o.value)
        val before = calls
        o.refresh(force = true)
        assertEquals(before, calls)
    }

    @Test
    fun `间隔内的刷新不发；同一个登录态反复 onSession 不重复请求；在途时不重复发、完成后补一次；退出后晚到的结果作废`() = kotlinx.coroutines.runBlocking {
        var calls = 0
        val gates = Array(3) { kotlinx.coroutines.CompletableDeferred<Unit>() }
        val o = owner { calls++; if (calls <= 3) gates[calls - 1].await(); ok5 }
        assertTrue(o.onSession("t"))
        assertEquals(1, calls)                                   // 第一个请求在途
        o.refresh(force = true)
        o.refresh()
        assertEquals(1, calls)                                   // 在途：不重复发，只记一笔
        gates[0].complete(Unit)
        assertEquals(2, calls)                                   // 完成后把记下的那一笔补上
        gates[1].complete(Unit)
        assertEquals(ProfileRepository.Unread(5, true), o.value)
        assertFalse(o.onSession("t"))                            // 同一个 token：没有副作用
        assertEquals(2, calls)
        var now = 1_000L
        val throttled = owner(clock = { now }) { calls++; ok5 }
        throttled.onSession("x")
        val base = calls
        throttled.refresh()                                      // 间隔 0 毫秒：不发
        now += UnreadOwner.MIN_GAP_MS - 1
        throttled.refresh()                                      // 还差 1 毫秒：不发
        assertEquals(base, calls)
        now += 1
        throttled.refresh()                                      // 到了间隔：发
        assertEquals(base + 1, calls)
        // 请求在途时退出登录：晚到的结果不落到界面上
        val late = owner { gates[2].await(); ok5 }
        late.onSession("y")
        late.onSession("")
        gates[2].complete(Unit)
        assertEquals(null, late.value)
    }

    // ---------------- A-11：我的回复 / 改签名 / 改头像 ----------------

    /** 2026-12-05 只读探针实测的 userReplyList 行形态（键名与类型是真的，值是编的） */
    private val replies = """{"success":true,"code":100,"msg":"","page":1,"step":20,"list":[
        {"id":4475301,"tid":4475248,"fid":153,"user_name":"我","user_id":1,"pubdate":"11-25",
         "content":"主楼正文开头<img class=\"img-emoj\" src=\"https://mag1.sdgun.net/public/emotion/face_003.png\" alt=\" \"/>后面还有字",
         "pic_arr":[{"url":"https://bbs.sdgun.com.cn/data/attachment/forum/a.jpg","tburl":"https://bbs.sdgun.com.cn/data/attachment/forum/a.thumb.jpg","width":800,"height":600}],
         "pic_count":1,"is_reply":1,"reply_info":"@某人 ","reply_content":"这一段才是我回复的",
         "forumname":"卫星区","link":"/mag/circle/v1/forum/threadViewPage?tid=4475248&reply_id=4475301"},
        {"id":4475302,"tid":4475249,"fid":2,"pubdate":"12-01","content":"纯文字摘要&nbsp;&amp;&lt;b&gt;","pic_arr":[],
         "pic_count":0,"is_reply":0,"reply_info":"","reply_content":"回复二的正文 <- 这里的尖括号是用户写的","forumname":"水区"},
        {"id":4475303,"tid":4475250,"content":"<p></p>","reply_info":"","reply_content":"摘要去掉标签之后什么都不剩","forumname":null},
        {"id":0,"tid":0,"content":"没有帖子编号的行点了没处去，丢掉"}
    ]}"""

    @Test
    fun `我的回复：一条回复的楼层号、帖子、板块、日期、@ 的人、回复正文、所回帖摘要与图片`() {
        val rows = ProfileRepository.parseMyReplies(replies)!!
        assertEquals(3, rows.size)                                    // 没有 tid 的行丢掉
        val r = rows[0]
        assertEquals(4475301L, r.pid)
        assertEquals(4475248L, r.tid)
        assertEquals("卫星区", r.forumName)
        assertEquals("11-25", r.timeText)
        assertEquals("@某人 ", r.lead)
        assertEquals("这一段才是我回复的", r.text)
        assertEquals(1, r.pics.size)
        assertTrue(r.pics[0].endsWith("a.thumb.jpg"))                 // 缩略图优先
        assertEquals("主楼正文开头[表情]后面还有字", r.excerpt)          // 摘要是 HTML 片段：解析时已经去掉标签
        // 回复正文是纯文本：用户写的尖括号原样保留，不去标签
        assertEquals("回复二的正文 <- 这里的尖括号是用户写的", rows[1].text)
        // 摘要里的 &lt;b&gt; 是被转义的文字（不是标签）：先去标签、再还原实体，还原出来还在
        assertEquals("纯文字摘要 &<b>", rows[1].excerpt)
        assertEquals(0, rows[1].pics.size)
        assertNull(rows[2].excerpt)                                   // 去掉标签后什么都不剩 = 没有摘要
        assertNull(rows[2].forumName)
        assertNull(rows[2].lead)
    }

    @Test
    fun `摘要去标签：表情图写成带方括号的表情二字，其余标签去掉，实体还原`() {
        assertEquals("主楼正文开头[表情]后面还有字",
            ProfileRepository.plainExcerpt("主楼正文开头<img class=\"img-emoj\" src=\"x.png\"/>后面还有字"))
        assertEquals("", ProfileRepository.plainExcerpt("   <p></p>  "))
        assertEquals("a<b & \"c\"", ProfileRepository.plainExcerpt("a&lt;b &amp; &quot;c&quot;"))
        assertEquals("a<b>", ProfileRepository.plainExcerpt("a&lt;b&gt;"))       // 转义过的尖括号不当标签删
        assertEquals("a粗体", ProfileRepository.plainExcerpt("a<b>粗体</b>"))    // 真标签删掉，里面的字留着
    }

    @Test
    fun `我的回复：拒绝、没有列表键、不是 JSON 都算失败；空列表是合法的空`() {
        assertNull(ProfileRepository.parseMyReplies("""{"success":false,"code":1001,"msg":"请先登录"}"""))
        assertNull(ProfileRepository.parseMyReplies("""{"success":true}"""))
        assertNull(ProfileRepository.parseMyReplies("""{"success":"true","list":[]}"""))
        assertNull(ProfileRepository.parseMyReplies("""<html></html>"""))
        assertEquals(0, ProfileRepository.parseMyReplies("""{"success":true,"list":[]}""")!!.size)
    }

    private fun reply(pid: Long, tid: Long) = ProfileRepository.MyReplyRow(
        pid = pid, tid = tid, forumName = null, timeText = null, lead = null,
        text = "回复$pid", pics = emptyList(), excerpt = null,
    )

    @Test
    fun `列表行上的字：板块 · 日期；@某人 + 回复正文；只有图没有字写「［图片］」`() {
        val base = reply(1, 10)
        assertEquals("回复1", replyLine(base))
        assertEquals("", replyMeta(base))
        assertEquals("卫星区 · 11-25", replyMeta(base.copy(forumName = "卫星区", timeText = "11-25")))
        assertEquals("卫星区", replyMeta(base.copy(forumName = "卫星区")))
        assertEquals("@某人 回复1", replyLine(base.copy(lead = "@某人 ")))
        assertEquals("［图片］", replyLine(base.copy(text = "  ", pics = listOf("https://x/y.jpg"))))
        assertEquals("", replyLine(base.copy(text = " ")))                  // 没字也没图：空
        // 合成夹具自己：五种形态都在（带图、带 @、只有图、没有板块名、没有摘要）
        val page1 = syntheticMyReplies(1)
        assertEquals(5, page1.size)
        assertEquals("［图片］", replyLine(page1[2]))
        assertTrue(replyLine(page1[0]).startsWith("@某人（合成） 这一段才是我回复的内容"))
        assertEquals("12-02", replyMeta(page1[2]))                      // 没有板块名就只剩日期
        assertNull(page1[3].excerpt)
        assertEquals(3, syntheticMyReplies(2).size)
        assertEquals(0, syntheticMyReplies(3).size)
        // 合成夹具的帖子编号都落在 99 亿段：点到也不会打开真帖
        assertTrue((syntheticMyReplies(1) + syntheticMyReplies(2)).all { it.tid in 9_900_000_000L..9_999_999_999L })
    }

    @Test
    fun `我的回复分页：第一页 → 加载更多 → 到尾页停；同一条只出一次；返回页面不重取`() {
        val asked = mutableListOf<Int>()
        val pages = mapOf(
            1 to listOf(reply(1, 10), reply(2, 10)),
            2 to listOf(reply(2, 10), reply(3, 11)),        // 翻页期间新回复把第 2 页往前顶了一条
            3 to emptyList(),
        )
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val pager = MyRepliesPager(scope) { page -> asked += page; ProfileRepository.PrivateResult.Ok(pages.getValue(page)) }
        pager.ensureStarted()
        pager.ensureStarted()                                        // 从帖子返回：页面还在，不重取
        assertEquals(listOf(1), asked)
        assertEquals(UiState.Data(pages.getValue(1)), pager.state)
        assertEquals(2, pager.nextPage)
        assertTrue(pager.hasMore)
        assertFalse(pager.loading)
        pager.loadMore()
        assertEquals(listOf(1, 2), asked)
        assertEquals(listOf(1L, 2L, 3L), (pager.state as UiState.Data).value.map { it.pid })
        pager.loadMore()                                             // 第 3 页是空的：到底了
        assertEquals(listOf(1, 2, 3), asked)
        assertFalse(pager.hasMore)
        pager.loadMore()                                             // 到底之后不再请求
        assertEquals(listOf(1, 2, 3), asked)
    }

    @Test
    fun `我的回复分页：第一页空、失败后重试、登录过期；下一页失败时旧行留着并可重试`() {
        var next: ProfileRepository.PrivateResult<List<ProfileRepository.MyReplyRow>> =
            ProfileRepository.PrivateResult.Ok(emptyList())
        val asked = mutableListOf<Int>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val pager = MyRepliesPager(scope) { page -> asked += page; next }
        pager.ensureStarted()
        assertEquals(UiState.Empty(MY_REPLIES_EMPTY_TEXT), pager.state)     // 服务端确认的空，不是失败
        assertFalse(pager.hasMore)
        next = ProfileRepository.PrivateResult.Failed
        pager.retry()
        assertEquals(UiState.RetryableError("我的回复加载失败，可重试"), pager.state)
        next = ProfileRepository.PrivateResult.AuthExpired
        pager.retry()
        assertEquals(UiState.AuthRequired, pager.state)
        next = ProfileRepository.PrivateResult.Ok(listOf(reply(1, 10), reply(2, 10)))
        pager.retry()
        assertTrue(pager.state is UiState.Data)
        next = ProfileRepository.PrivateResult.Failed                     // 下一页失败
        pager.loadMore()
        val stale = pager.state as UiState.Stale
        assertEquals(2, stale.stale.size)                                 // 已加载的行还在
        assertEquals("下一页加载失败，可重试", stale.error)
        assertEquals(2, pager.nextPage)                                   // 页码没往前走
        pager.loadMore()                                                  // 提示上的重试 = 再取同一页
        assertEquals(listOf(1, 1, 1, 1, 2, 2), asked)
        assertEquals(2, (pager.state as UiState.Stale).stale.size)         // 还是失败：行不变
        next = ProfileRepository.PrivateResult.Ok(listOf(reply(3, 11)))
        pager.loadMore()
        assertEquals(3, (pager.state as UiState.Data).value.size)
        assertEquals(3, pager.nextPage)
        next = ProfileRepository.PrivateResult.AuthExpired                // 翻到一半登录过期
        pager.loadMore()
        assertEquals("登录已过期，请重新登录", (pager.state as UiState.Stale).error)
        pager.retry()
        assertEquals(UiState.AuthRequired, pager.state)                   // 重试第一页：如实要登录
    }

    @Test
    fun `取数的函数自己抛异常也按失败处理，页面不崩`() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val pager = MyRepliesPager(scope) { throw IllegalStateException("boom") }
        pager.ensureStarted()
        assertEquals(UiState.RetryableError("我的回复加载失败，可重试"), pager.state)
        assertFalse(pager.loading)
    }

    // ---------------- A-11：改签名 ----------------

    @Test
    fun `分段加密：117 字节一段，不足一段也单独算，空明文一次都不加密`() {
        fun segments(n: Int): List<Int> {
            val sizes = mutableListOf<Int>()
            SdApi.rsaBlocks(ByteArray(n)) { sizes += it.size; it }
            return sizes
        }
        assertEquals(emptyList<Int>(), segments(0))
        assertEquals(listOf(1), segments(1))
        assertEquals(listOf(117), segments(117))
        assertEquals(listOf(117, 1), segments(118))
        assertEquals(listOf(117, 117, 1), segments(235))
        assertEquals(listOf(117, 117, 117), segments(351))
        // 不加密（原样返回）时拼起来就是原文：段与段之间不多不少
        val plain = ByteArray(1000) { (it % 251).toByte() }
        assertTrue(plain.contentEquals(SdApi.rsaBlocks(plain) { it }))
    }

    @Test
    fun `写接口的 params：每段密文 128 字节，Base64 每 76 字符换行、结尾补换行，空明文是空串`() {
        // 输出带换行（与登录密码同一个口径），要用 MIME 解码器读
        val decoded = java.util.Base64.getMimeDecoder().decode(SdApi.encryptParams("签名"))
        assertEquals(128, decoded.size)                              // 6 字节明文 = 一段
        val long = SdApi.encryptParams("字".repeat(300))               // 900 字节 = 8 段
        assertTrue(long.endsWith("\n"))
        // 带换行的 Base64 用 MIME 解码器读（安卓 Base64.DEFAULT 解自己的输出也是这个口径）
        assertEquals(8 * 128, java.util.Base64.getMimeDecoder().decode(long).size)
        val lines = long.split("\n")
        assertEquals("", lines.last())                                // 结尾补的那一个换行
        assertTrue(lines.dropLast(1).all { it.length == 76 })         // 其余每行都是 76 字符
        assertEquals("", SdApi.encryptParams(""))
    }

    @Test
    fun `改签名的表单：params 是加密后的只含 sign 一个键的 JSON，user_id 是自己的编号`() {
        fun plainOf(encoded: String) = encoded.removePrefix("E(").removeSuffix(")")
        val form = ProfileRepository.updateSignForm(42L, "新的签名") { "E($it)" }
        assertEquals("42", form["user_id"])
        assertEquals("新的签名", org.json.JSONObject(plainOf(form["params"]!!)).getString("sign"))
        // 带引号、反斜杠、换行的签名：JSON 转义后仍是那一个键，还原出来一字不差
        val odd = "a\"b\\c\nd\t字"
        val oddForm = ProfileRepository.updateSignForm(7L, odd) { "E($it)" }
        assertEquals(1, org.json.JSONObject(plainOf(oddForm["params"]!!)).length())
        assertEquals(odd, org.json.JSONObject(plainOf(oddForm["params"]!!)).getString("sign"))
    }

    // ---------------- A-11：改头像 ----------------

    private val head = "https://bbs.sdgun.com.cn/new.jpg"

    @Test
    fun `改头像的应答：新地址在 data 里；audit 为 1 表示不用审核直接生效`() {
        fun parse(body: String?) = ProfileRepository.parseAvatarChange(body)
        assertEquals(ProfileRepository.AvatarChange(head, effective = true),
            parse("""{"success":true,"data":"$head","audit":"1"}"""))
        assertEquals(ProfileRepository.AvatarChange(head, effective = false),
            parse("""{"success":true,"data":"$head"}"""))
        assertEquals(ProfileRepository.AvatarChange("https://bbs.sdgun.com.cn/h.jpg", effective = true),
            parse("""{"success":true,"data":{"head":"https://bbs.sdgun.com.cn/h.jpg"},"audit":1}"""))
        assertEquals(ProfileRepository.AvatarChange(null, effective = true),
            parse("""{"success":true,"data":"not-a-url","audit":"1"}"""))
        assertNull(parse("""{"success":false,"code":1001,"msg":"请先登录"}"""))
        assertNull(parse("""{"success":"true","data":"$head"}"""))      // success 不是布尔 = 未知信封
        assertNull(parse("<html>网关页</html>"))
        assertNull(parse(null))
    }

    @Test
    fun `修改的结果怎么落到页面上：成了、拒了、结果未知，各有一句说明`() {
        assertEquals(EditOutcome.Done, signOutcomeOf(MutationResult.Confirmed("已受理", "{}")))
        assertEquals(EditOutcome.Refused("签名太长"), signOutcomeOf(MutationResult.Rejected(400, "签名太长")))
        assertEquals(EditOutcome.Refused("服务端拒绝（0）"), signOutcomeOf(MutationResult.Rejected(0, "")))
        assertEquals(EditOutcome.Unknown, signOutcomeOf(MutationResult.OutcomeUnknown))

        val body = """{"success":true,"data":"$head","audit":"1"}"""
        assertEquals(EditOutcome.AvatarDone(head, true), avatarOutcomeOf(MutationResult.Confirmed("已受理", body)))
        assertEquals(EditOutcome.AvatarDone(head, false), avatarOutcomeOf(MutationResult.Confirmed("x", """{"success":true,"data":"$head"}""")))
        // 服务端说成了但没给新地址（官方客户端也容忍 data 为空）：算成了，地址未知、按等审核显示
        assertEquals(EditOutcome.AvatarDone(null, false), avatarOutcomeOf(MutationResult.Confirmed("x", """{"success":true}""")))
        // 成了却没有应答体：不冒充知道结果
        assertEquals(EditOutcome.Unknown, avatarOutcomeOf(MutationResult.Confirmed("x", null)))
        assertEquals(EditOutcome.Refused("HTTP 413"), avatarOutcomeOf(MutationResult.Rejected(413, "HTTP 413")))
        assertEquals(EditOutcome.Unknown, avatarOutcomeOf(MutationResult.OutcomeUnknown))

        assertEquals("签名已修改", signNotice(EditOutcome.Done))
        assertEquals("签名没有改成：签名太长", signNotice(EditOutcome.Refused("签名太长")))
        assertEquals("没能确认签名是否已保存，已重新读取资料，以当前显示的为准", signNotice(EditOutcome.Unknown))
        assertEquals("头像已更新", avatarNotice(EditOutcome.AvatarDone(head, true)))
        assertEquals("头像已提交，审核通过后才会显示", avatarNotice(EditOutcome.AvatarDone(head, false)))
        assertEquals("头像没有换成：HTTP 413", avatarNotice(EditOutcome.Refused("HTTP 413")))
        assertEquals("没能确认头像是否已更换，已重新读取资料，以当前显示的为准", avatarNotice(EditOutcome.Unknown))
        // 张冠李戴的结果不出说明（页面上不会走到，宁可没有也不要错的那句）
        assertNull(signNotice(EditOutcome.AvatarDone(head, true)))
        assertNull(avatarNotice(EditOutcome.Done))
    }

    @Test
    fun `改签名与换头像走同一套结果：调试包假服务的四个分支`() = kotlinx.coroutines.runBlocking {
        val fakeHead = "https://bbs.sdgun.com.cn/data/attachment/common/d6/common_39_icon.jpg"
        for (mode in listOf("confirm", "reject", "timeout", "audit")) {
            val edits = ProfileEdits(ProfileRepository.FakeProfileWriter(mode))
            val sign = edits.saveSign("t", 1L, "新签名")
            val avatar = edits.changeAvatar("t", 1L, byteArrayOf(1, 2, 3), "image/jpeg")
            when (mode) {
                "confirm" -> {
                    assertEquals(EditOutcome.Done, sign)
                    assertEquals(EditOutcome.AvatarDone(fakeHead, true), avatar)
                }
                "reject" -> {
                    assertEquals(EditOutcome.Refused("假服务：权限不足（模拟）"), sign)
                    assertEquals(EditOutcome.Refused("假服务：图片过大（模拟）"), avatar)
                }
                "timeout" -> {
                    assertEquals(EditOutcome.Unknown, sign)
                    assertEquals(EditOutcome.Unknown, avatar)
                }
                else -> {
                    assertEquals(EditOutcome.Done, sign)
                    assertEquals(EditOutcome.AvatarDone(fakeHead, false), avatar)     // 已提交、等审核
                }
            }
        }
    }

    // ---------------- A-08：消息内容 ----------------

    private val face = "https://mag1.sdgun.net/public/emotion/face_003.png"

    @Test
    fun `消息内容是 HTML 片段：表情成图、换行和实体保留、链接单独成块`() {
        val blocks = messageBlocks(7L,
            "收到 <img class=\"img-emoj\" src=\"$face\" alt=\" \" /> 了<br>第二行 &amp; 结束" +
                " <a href=\"https://bbs.sdgun.com.cn/forum.php?mod=viewthread&tid=1\">看这个帖</a>")
        assertEquals(
            listOf(
                ContentBlock.Text("7_t0", "收到"),
                ContentBlock.Emotion("7_e1", face),
                ContentBlock.Text("7_t2", "了\n第二行 & 结束"),
                ContentBlock.Link("7_l3", "https://bbs.sdgun.com.cn/forum.php?mod=viewthread&tid=1", "看这个帖"),
            ),
            blocks,
        )
        val groups = groupInlineBlocks(blocks)
        assertEquals(2, groups.size)
        assertEquals(3, groups[0].size)                         // 文字 + 表情 + 文字合成一段，行内排
        assertTrue(groups[1][0] is ContentBlock.Link)
    }

    @Test
    fun `表情图后面紧跟换行：换行留着（上机实测「表情 + br + 下一行」曾被拼成一行）；图片后面的换行不留`() {
        assertEquals(
            listOf(
                ContentBlock.Text("8_t0", "好的！"),
                ContentBlock.Emotion("8_e1", face),
                ContentBlock.Text("8_t2", "\n第二行"),
            ),
            messageBlocks(8L, "好的！<img class=\"img-emoj\" src=\"$face\" alt=\" \" /><br>第二行"),
        )
        // 合成会话里那条消息的最后一行前面带换行
        val bubble = syntheticConversation("x").bubbles.first { it.id == "syn_3" }
        val last = messageBlocks(0L, bubble.text).last()
        assertTrue(last is ContentBlock.Text && last.text == "\n第二行 & 结束")
        // 图片独占一行：<img><br><img> 之间不多出空行，也没有多出来的文字块
        val pic = "https://picapp.sdgun.net/pic/a.jpg"
        val pics = io.github.deserthouse.sdgun.feature.thread.parseContentBlocks(9L, "<img src=\"$pic\" /><br><img src=\"$pic\" />")
        assertEquals(2, pics.size)
        assertTrue(pics.all { it is ContentBlock.Image })
    }

    @Test
    fun `纯文本的消息不当 HTML 解析：小于号、与号照原样`() {
        assertEquals(listOf(ContentBlock.Text("m3_t0", "3<5 > 2 && a<b")), messageBlocks(3L, " 3<5 > 2 && a<b "))
        assertEquals(
            listOf(ContentBlock.Text("m4_t0", "<-- 这是箭头，不是标签")),
            messageBlocks(4L, "<-- 这是箭头，不是标签"),
        )
        assertEquals(emptyList<ContentBlock>(), messageBlocks(5L, "   "))
    }

    @Test
    fun `合成会话里有一条带表情图的消息（上机脚本靠它看「表情是图」）`() {
        val bubbles = syntheticConversation("测试群").bubbles
        assertEquals(3, bubbles.size)
        val emojiBubble = bubbles.first { it.id == "syn_3" }
        val blocks = messageBlocks(0L, emojiBubble.text)
        assertEquals(1, blocks.count { it is ContentBlock.Emotion })
        assertTrue(blocks.any { it is ContentBlock.Text && it.text.contains("第二行 & 结束") })
        assertTrue(blocks.none { it is ContentBlock.Text && it.text.contains("<img") })   // HTML 原文不显示
    }
}
