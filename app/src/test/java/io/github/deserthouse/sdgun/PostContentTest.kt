package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.data.repository.BoardRepository
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.feature.thread.ContentBlock
import io.github.deserthouse.sdgun.feature.thread.PostContent
import io.github.deserthouse.sdgun.feature.thread.Smilies
import io.github.deserthouse.sdgun.feature.thread.UploadKind
import io.github.deserthouse.sdgun.feature.thread.UploadQueueLogic
import io.github.deserthouse.sdgun.feature.thread.UploadState
import io.github.deserthouse.sdgun.feature.thread.UploadTaskItem
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A-12：发帖正文的组装、表情、circle_id 的来源、板块参数的解析。
 * 依据是官方 APK（ThreadPostActivity.toThreadContent / toPost、WebObj.webAddALabel、TextFaceUtil）
 * 与 2026-12-05 的只读实测（circleTree 节点、threadAddColumnInfoV2 的形状）。
 */
class PostContentTest {

    // ---------------- 链接包装（官方 webAddALabel） ----------------

    @Test
    fun `正文里的裸链接被包成 url 标签，链接本身不动`() {
        assertEquals(
            "看 [url=https://bbs.sdgun.com.cn/forum.php?mod=viewthread&tid=1]https://bbs.sdgun.com.cn/forum.php?mod=viewthread&tid=1[/url] 这个帖子",
            PostContent.webAddALabel("看 https://bbs.sdgun.com.cn/forum.php?mod=viewthread&tid=1 这个帖子"),
        )
        assertEquals("", PostContent.webAddALabel(null))
        assertEquals("没有链接", PostContent.webAddALabel("没有链接"))
        // 前面紧挨着单引号的不包（官方的 lookbehind）
        assertEquals("'https://x.com", PostContent.webAddALabel("'https://x.com"))
    }

    @Test
    fun `链接包装的边界：大小写、多个链接、中文标点截断、带端口的地址、JSON 串里的链接`() {
        // 匹配不分大小写（官方 (?is)），链接里的大小写原样保留
        assertEquals("[url=HTTPS://EXAMPLE.COM/Path/To]HTTPS://EXAMPLE.COM/Path/To[/url]",
            PostContent.webAddALabel("HTTPS://EXAMPLE.COM/Path/To"))
        assertEquals(
            "两个 [url=http://1.cn]http://1.cn[/url] 和 [url=http://2.cn/]http://2.cn/[/url]",
            PostContent.webAddALabel("两个 http://1.cn 和 http://2.cn/"),
        )
        // 中文句号不在官方的字符类里：链接到句号前为止
        assertEquals(
            "句号在后面 [url=https://x.y/z]https://x.y/z[/url]。结束",
            PostContent.webAddALabel("句号在后面 https://x.y/z。结束"),
        )
        assertEquals("括号里的（[url=https://x.y/z]https://x.y/z[/url]）", PostContent.webAddALabel("括号里的（https://x.y/z）"))
        assertEquals("[url=https://host:8080/x]https://host:8080/x[/url]", PostContent.webAddALabel("https://host:8080/x"))
        // 整段 JSON 里的链接（官方就是对整段 JSON 做的）：到引号前为止
        assertEquals(
            """{"type":"text","content":"见 [url=http://x.y/z?a=1]http://x.y/z?a=1[/url]"}""",
            PostContent.webAddALabel("""{"type":"text","content":"见 http://x.y/z?a=1"}"""),
        )
        assertEquals(
            "图 [url=https://picapp.sdgun.net/pic/a.png?imageView2/2/w/240]https://picapp.sdgun.net/pic/a.png?imageView2/2/w/240[/url]",
            PostContent.webAddALabel("图 https://picapp.sdgun.net/pic/a.png?imageView2/2/w/240"),
        )
    }

    // ---------------- 内容块（官方 toThreadContent） ----------------

    /** 块的简写：文字块 = "text:<content>"，其余 = "<type>:<list 的 JSON>" */
    private fun blocksOf(json: String): List<String> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val t = o.getString("type")
            if (t == "text") "text:" + o.getString("content") else "$t:" + o.get("list").toString()
        }
    }

    @Test
    fun `正文块：一段文字一个块，每张图各一个块，视频一个块；没写字就没有文字块`() {
        val draft = PostContent.Draft(
            "  今天天气不错 \n第二行  ",
            imageAids = listOf("1001", "1002"),
            videos = listOf("v7" to "p8"),
        )
        assertEquals(
            listOf(
                "text:今天天气不错 \n第二行",
                """imgurl:["1001"]""",
                """imgurl:["1002"]""",
                """video:[{"video_aid":"v7","pic_aid":"p8"}]""",
            ),
            blocksOf(PostContent.blocks(draft)),
        )
        // 只有图、没写字：没有文字块
        assertEquals(listOf("""imgurl:["1"]""", """imgurl:["2"]"""), blocksOf(PostContent.blocks(PostContent.Draft("", listOf("1", "2")))))
        assertEquals("[]", PostContent.blocks(PostContent.Draft("   ")))
        assertTrue(PostContent.Draft("", emptyList(), emptyList()).isEmpty)
        assertFalse(PostContent.Draft("", listOf("1")).isEmpty)
    }

    @Test
    fun `发到 threadAdd 的 content：块的 JSON，里面的链接也包上 url 标签（官方对整段 JSON 做的）`() {
        val out = PostContent.threadBody(PostContent.Draft("见 https://bbs.sdgun.com.cn/t/1"))
        assertEquals(
            """[{"type":"text","content":"见 [url=https://bbs.sdgun.com.cn/t/1]https://bbs.sdgun.com.cn/t/1[/url]"}]""",
            out,
        )
    }

    @Test
    fun `回复与参数：回复正文原样，附件编号逗号相连，users 末尾也带逗号`() {
        assertEquals("好的 :) <b>", PostContent.replyText("  好的 :) <b>  "))
        assertEquals("1,2", PostContent.aidsParam(listOf("1", "", "2")))
        assertEquals("", PostContent.aidsParam(emptyList()))
        assertEquals("7,9,", PostContent.usersParam(listOf(7L, 0L, 9L)))
        assertEquals("", PostContent.usersParam(emptyList()))
    }

    @Test
    fun `表单：选了分类才带 type_id，@ 了人才带 users`() {
        val plain = PostContent.Draft("正文")
        val base = io.github.deserthouse.sdgun.feature.thread.ThreadPostForm("标题", PostContent.threadBody(plain), 153, 162).toParams()
        assertEquals(setOf("title", "content", "fid", "circle_id"), base.keys)
        assertEquals("162", base["circle_id"])
        val full = io.github.deserthouse.sdgun.feature.thread.ThreadPostForm(
            "标题", "[]", 153, 162, typeId = 3, userIds = listOf(5, 6),
        ).toParams()
        assertEquals("3", full["type_id"])
        assertEquals("5,6,", full["users"])
        // circle_id 缺了算缺板块参数（不拿 fid 冒充）
        assertEquals("缺少板块参数", io.github.deserthouse.sdgun.feature.thread.ThreadPostForm("t", "c", 153, 0).validate())
    }

    @Test
    fun `回复的表单：circle_id 是板块的 fid，图片编号进 image，视频时 video + 封面进 image，没 @ 人不带 users`() {
        // 旧实现发的 circle_id 是空串、还带着空的 video 和 auth——官方不是这样
        assertEquals(
            linkedMapOf("tid" to "8899", "reply_id" to "", "circle_id" to "153", "content" to "好的", "image" to ""),
            PostContent.replyParams(8899, null, 153, "好的"),
        )
        assertEquals(
            linkedMapOf("tid" to "8899", "reply_id" to "77", "circle_id" to "153", "content" to "好的",
                "image" to "1,2", "users" to "9,"),
            PostContent.replyParams(8899, 77, 153, "  好的  ", imageAids = listOf("1", "2"), userIds = listOf(9, 0)),
        )
        assertEquals(
            linkedMapOf("tid" to "8899", "reply_id" to "", "circle_id" to "153", "content" to "",
                "image" to "p1", "video" to "v1"),
            PostContent.replyParams(8899, null, 153, "", video = "v1" to "p1"),
        )
    }

    @Test
    fun `一条回复里图片和视频不能同时有`() {
        val image = task(UploadKind.IMAGE, UploadState.UPLOADED)
        val video = task(UploadKind.VIDEO, UploadState.UPLOADED)
        assertNull(PostContent.replyMediaIssue(emptyList()))
        assertNull(PostContent.replyMediaIssue(listOf(image)))
        assertNull(PostContent.replyMediaIssue(listOf(video, video)))
        assertTrue(PostContent.replyMediaIssue(listOf(image, video))!!.contains("只能选一种"))
        // 发帖不受这个限制（内容块里图片和视频可以并存）
        assertEquals(listOf("a1"), UploadQueueLogic.imageAids(listOf(image, video)))
        assertEquals(listOf("a1" to "t1"), UploadQueueLogic.videos(listOf(image, video)))
    }

    // ---------------- 表情 ----------------

    @Test
    fun `两套表情共 110 个、名字不重复；文件名与官方 App 的图片资源编号一致`() {
        assertEquals(18, Smilies.COMMON.size)
        assertEquals(92, Smilies.BUILT_IN.size)
        assertEquals(110, (Smilies.COMMON.map { it.first } + Smilies.BUILT_IN).toSet().size)
        // 2026-12-05 下载真实图片逐个看过：序号 → 表情含义对得上
        assertEquals("https://mag1.sdgun.net/public/emotion/face_001.png", Smilies.url("爱你"))
        assertEquals("https://mag1.sdgun.net/public/emotion/face_004.png", Smilies.url("沮丧"))
        assertEquals("https://mag1.sdgun.net/public/emotion/face_020.png", Smilies.url("汗"))
        assertEquals("https://mag1.sdgun.net/public/emotion/face_021.png", Smilies.url("口罩"))
        assertEquals("https://mag1.sdgun.net/public/emotion/face_072.png", Smilies.url("弱"))
        assertEquals("https://mag1.sdgun.net/public/emotion/face_091.png", Smilies.url("飞机"))
        assertEquals("https://mag1.sdgun.net/public/emotion/face_093.png", Smilies.url("干杯"))       // 最后一个跳过 face_092
        assertEquals("face_009.png", Smilies.builtInFile(8))
        assertEquals("face_010.png", Smilies.builtInFile(9))
        assertEquals("face_093.png", Smilies.builtInFile(91))
        assertEquals("https://mag1.sdgun.net/public/emotion/face_chigua.png", Smilies.url("吃瓜"))
        assertEquals("https://mag1.sdgun.net/public/emotion/face_heiha.png", Smilies.url("嘿哈"))
        assertEquals("https://mag1.sdgun.net/public/emotion/face_liekai.png", Smilies.url("裂开"))
        assertNull(Smilies.url("咧嘴笑没有的"))
        assertEquals("{:吃瓜:}", Smilies.code("吃瓜"))
    }

    @Test
    fun `预览：认识的表情代码变成表情块，不认识的照原样当文字；数得清几个表情`() {
        val blocks = Smilies.previewBlocks("前 {:吃瓜:} 中 {:不存在的:} 后 {:爱你:}", "k")
        assertEquals(
            listOf(
                ContentBlock.Text("k0", "前 "),
                ContentBlock.Emotion("k1", "https://mag1.sdgun.net/public/emotion/face_chigua.png"),
                ContentBlock.Text("k2", " 中 {:不存在的:} 后 "),
                ContentBlock.Emotion("k3", "https://mag1.sdgun.net/public/emotion/face_001.png"),
            ),
            blocks,
        )
        assertEquals(listOf(ContentBlock.Text("k0", "没有表情")), Smilies.previewBlocks("没有表情", "k"))
        assertEquals(emptyList<ContentBlock>(), Smilies.previewBlocks("", "k"))
        assertEquals(2, Smilies.count("前 {:吃瓜:} 中 {:不存在的:} 后 {:爱你:}"))
        assertEquals(0, Smilies.count(""))
    }

    // ---------------- circle_id 与板块参数 ----------------

    /** 2026-12-05 实测的 circleTree 形状（节点的 link 里就写着 fid 与 circleId） */
    private val tree = """{"success":true,"code":100,"msg":null,"list":[
        {"id":23,"name":"旧时代的墓碑","circle_list":[
            {"id":162,"type":1,"type_value":"153","name":"卫星区","link":"shuidan://forumThreadList?fid=153&circleId=162"},
            {"id":119,"type":1,"type_value":"109","name":"矛盾解决区","link":"shuidan://forumThreadList?fid=109&circleId=119"}]},
        {"id":28,"name":"玩具讨论","circle_list":[
            {"id":185,"type":1,"type_value":"176","name":"玩具交易区"}]}]}"""

    @Test
    fun `circle_id 是板块树节点的 id，不是 fid；树里没有的板块给空`() {
        val groups = BoardRepository.parseTree(tree)
        assertEquals(162L, BoardRepository.circleIdFor(groups, 153))
        assertEquals(119L, BoardRepository.circleIdFor(groups, 109))
        assertEquals(185L, BoardRepository.circleIdFor(groups, 176))
        assertNull(BoardRepository.circleIdFor(groups, 999))        // 不在树里的 fid：不拿 fid 冒充
        assertNull(BoardRepository.circleIdFor(groups, 0))
        assertNull(BoardRepository.circleIdFor(emptyList(), 153))
    }

    /** 2026-12-05 实测的 threadAddColumnInfoV2 形状（没有 circle_id 这个键） */
    private val columnInfo = """{"success":true,"code":100,"msg":null,"data":{"fid":"188","name":"南山",
        "type_require":true,"types":[{"name":"请勿发色情图片","id":115}],"classified_require":null,"classifieds":[],
        "defaultshow":0,"sorts":{"required":false,"types":[]}},"pay_config":{"is_open_pay":-1},
        "publish_tips_text":"本版只允许发送新品爆料信息，如无法接受以上内容建议移步综合区。"}"""

    @Test
    fun `板块参数：分类、是否必选、版块说明；没有 circle_id 也能解析`() {
        val info = ThreadRepository.parsePostColumnInfo(columnInfo)!!
        assertEquals(listOf(115 to "请勿发色情图片"), info.types)
        assertTrue(info.typeRequire)
        assertEquals("本版只允许发送新品爆料信息，如无法接受以上内容建议移步综合区。", info.publishTips)
        // 卫星区的形状：分类为空、不必选、说明是一大段版规
        val sat = ThreadRepository.parsePostColumnInfo("""{"success":true,"data":{"fid":"153","type_require":null,"types":[]},
            "publish_tips_text":"本版只允许发送新品爆料信息，如果发布无关内容将会被删帖封号。"}""")!!
        assertEquals(emptyList<Pair<Int, String>>(), sat.types)
        assertFalse(sat.typeRequire)
        assertTrue(sat.publishTips!!.startsWith("本版只允许发送新品爆料信息"))
        // 占位的「内容」不算版块说明
        assertNull(ThreadRepository.parsePostColumnInfo("""{"success":true,"data":{},"publish_tips_text":"内容"}""")!!.publishTips)
        assertNull(ThreadRepository.parsePostColumnInfo("""{"success":true,"data":{}}""")!!.publishTips)
    }

    @Test
    fun `板块参数：拒绝、不是 JSON、success 不是布尔都算失败`() {
        assertNull(ThreadRepository.parsePostColumnInfo("""{"success":false,"msg":"抱歉，您尚未登录，没有权限访问该版块","code":0}"""))
        assertNull(ThreadRepository.parsePostColumnInfo("""{"success":"true","data":{}}"""))
        assertNull(ThreadRepository.parsePostColumnInfo("<html>网关页</html>"))
        assertNull(ThreadRepository.parsePostColumnInfo(""))
        assertNull(ThreadRepository.parsePostColumnInfo("""{"success":true}"""))          // 没有 data
    }

    // ---------------- 上传任务 → 正文 ----------------

    private fun task(kind: UploadKind, state: UploadState, aid: String? = "a1", thumb: String? = "t1") =
        UploadTaskItem("u", "x", state, uri = "content://x", kind = kind, aid = aid, thumbAid = thumb)

    @Test
    fun `正文只用上传完、编号齐全的任务；失败和在途的不算`() {
        val tasks = listOf(
            task(UploadKind.IMAGE, UploadState.UPLOADED),
            task(UploadKind.IMAGE, UploadState.FAILED),
            task(UploadKind.IMAGE, UploadState.RUNNING),
            task(UploadKind.IMAGE, UploadState.UPLOADED, aid = null),            // 传完了却没拿到编号
            task(UploadKind.VIDEO, UploadState.UPLOADED),
            task(UploadKind.VIDEO, UploadState.UPLOADED, thumb = null),           // 视频缺封面编号
        )
        assertEquals(listOf("a1"), UploadQueueLogic.imageAids(tasks))
        assertEquals(listOf("a1" to "t1"), UploadQueueLogic.videos(tasks))
        assertTrue(tasks[0].usable)
        assertFalse(tasks[1].usable)
        assertFalse(tasks[3].usable)
        assertFalse(tasks[5].usable)
        // 组装出来的正文：文字块之后是一张图、一段视频
        assertEquals(listOf("text:看这个", """imgurl:["a1"]""", """video:[{"video_aid":"a1","pic_aid":"t1"}]"""),
            blocksOf(PostContent.blocks(PostContent.Draft(
                "看这个", UploadQueueLogic.imageAids(tasks), UploadQueueLogic.videos(tasks)))))
    }

    // ---------------- 用哪个传输（合成模式零触网） ----------------

    // 2026-12-05 上机前审路由接线：FakeUploadTransport 定义了却没接进任何路由——发帖走假网关、上传走真七牛，
    // 合成会话的令牌会被拿去打真实的上传链。路由一律经 uploadTransportFor 选传输。

    @Test
    fun `假服务模式下上传也走假传输，哪怕带着登录令牌`() = kotlinx.coroutines.runBlocking {
        val real = io.github.deserthouse.sdgun.feature.thread.UploadTransport { _, _ ->
            error("真实传输不该被构造，更不该被调用")
        }
        val out = io.github.deserthouse.sdgun.feature.thread.uploadTransportFor(fakeMode = true, authed = true) { real }
            .upload(task(UploadKind.IMAGE, UploadState.WAITING)) {}
        val ok = out as io.github.deserthouse.sdgun.feature.thread.UploadOutcome.Ok
        assertTrue(ok.aid!!.startsWith("fake-aid-"))
        assertEquals("fake://img", ok.url)
    }

    @Test
    fun `假服务模式可以让假传输失败（批 A2 ⑥ 的上机验证：回复面板里「上传失败」的提示在移掉任务后消失）`() = kotlinx.coroutines.runBlocking {
        val real = io.github.deserthouse.sdgun.feature.thread.UploadTransport { _, _ ->
            error("真实传输不该被构造，更不该被调用")
        }
        val failed = io.github.deserthouse.sdgun.feature.thread.uploadTransportFor(fakeMode = true, authed = true, fail = true) { real }
            .upload(task(UploadKind.IMAGE, UploadState.WAITING)) {}
        assertEquals("（合成）上传失败", (failed as io.github.deserthouse.sdgun.feature.thread.UploadOutcome.Fail).msg)
        // 不说要失败，照旧成功
        val ok = io.github.deserthouse.sdgun.feature.thread.uploadTransportFor(fakeMode = true, authed = true, fail = false) { real }
            .upload(task(UploadKind.IMAGE, UploadState.WAITING)) {}
        assertTrue(ok is io.github.deserthouse.sdgun.feature.thread.UploadOutcome.Ok)
    }

    @Test
    fun `登录=真实传输；游客=诚实不可用，真实传输根本不构造`() {
        val real = io.github.deserthouse.sdgun.feature.thread.UploadTransport { _, _ ->
            io.github.deserthouse.sdgun.feature.thread.UploadOutcome.Ok(aid = "a")
        }
        assertSame(real, io.github.deserthouse.sdgun.feature.thread.uploadTransportFor(false, true) { real })
        var built = false
        val guest = io.github.deserthouse.sdgun.feature.thread.uploadTransportFor(false, false) { built = true; real }
        assertSame(io.github.deserthouse.sdgun.feature.thread.HonestUnavailableUpload, guest)
        assertFalse(built)
    }

    @Test
    fun `假服务模式的栏目夹具：两个分类、必选、带版块说明`() {
        val info = io.github.deserthouse.sdgun.feature.thread.SYNTHETIC_POST_INFO
        assertEquals(listOf(9001 to "（合成）评测", 9002 to "（合成）求购"), info.types)
        assertTrue(info.typeRequire)
        assertEquals("（合成）本版只收成品，请勿发布半成品。\n发之前先搜一搜：有人问过的问题写在置顶索引里。", info.publishTips)
        // 「必选分类」是表单页按 type_require 把关的（上机走查核对）；表单本身只管带了分类就进参数
        val base = io.github.deserthouse.sdgun.feature.thread.ThreadPostForm("t", "c", 153, circleId = 162)
        assertNull(base.validate())
        assertNull(base.toParams()["type_id"])
        val withType = io.github.deserthouse.sdgun.feature.thread.ThreadPostForm("t", "c", 153, circleId = 162, typeId = 9001)
        assertNull(withType.validate())
        assertEquals("9001", withType.toParams()["type_id"])
    }

    // ---------------- 视频的限制（threadAddColumnInfoV2 的 video_config） ----------------

    // 官方客户端在裁剪、压缩之后把关：时长 ≤ add_max_time 秒（「视频时长不能大于15秒」），
    // 大小 < max_size MB（VideoTrimActivity：「视频大小要小于」+ videoSize +「M」，2026-12-05 dex 反汇编核对）

    @Test
    fun `视频限制：从栏目信息里读出来；没有 video_config 就是没说`() {
        val info = ThreadRepository.parsePostColumnInfo(
            """{"success":true,"data":{"fid":"153","types":[]},"user_publish_privacy":{"video_config":
                {"is_open":1,"add_max_time":15,"edit_max_time":15,"max_size":5}}}""",
        )!!
        assertEquals(ThreadRepository.VideoRule(open = true, maxSeconds = 15, maxMb = 5), info.video)
        assertEquals(ThreadRepository.VideoRule(open = false, maxSeconds = 0, maxMb = 30),
            ThreadRepository.parseVideoRule(org.json.JSONObject("""{"is_open":0,"max_size":30}""")))
        assertNull(ThreadRepository.parseVideoRule(null))
        assertNull(ThreadRepository.parsePostColumnInfo("""{"success":true,"data":{"fid":"153","types":[]}}""")!!.video)
        // 负数 / 不是数都不当成上限
        assertEquals(0, ThreadRepository.parseVideoRule(org.json.JSONObject("""{"add_max_time":-3}"""))!!.maxSeconds)
        assertEquals(0, ThreadRepository.parseVideoRule(org.json.JSONObject("""{"max_size":"abc"}"""))!!.maxMb)
        assertEquals(true, io.github.deserthouse.sdgun.feature.thread.SYNTHETIC_POST_INFO.video!!.open)
    }

    private val rule = ThreadRepository.VideoRule(open = true, maxSeconds = 15, maxMb = 5)
    private val mb = 1_048_576L

    @Test
    fun `视频限制：超时长、到不了大小线都拦，并说清楚差多少；没说的项不拦`() {
        val issue = { r: ThreadRepository.VideoRule?, s: Long, d: Int? ->
            io.github.deserthouse.sdgun.feature.thread.videoRuleIssue(r, s, d)
        }
        assertNull(issue(null, 900 * mb, 600))                                   // 站方没说 = 不拦（兜底上限在传输里）
        assertNull(issue(rule, 4 * mb, 15))                                      // 刚好 15 秒、小于 5 MB
        assertEquals("视频最长 15 秒（这段 16 秒），先裁短再发", issue(rule, 4 * mb, 16))
        // 「要小于」= 到线就不行；时长取不到时只看大小
        assertEquals("视频要小于 5 MB（这段 5.0 MB）；这个客户端不压缩视频，请先在别处压小", issue(rule, 5 * mb, null))
        assertEquals("视频要小于 5 MB（这段 12.3 MB）；这个客户端不压缩视频，请先在别处压小",
            issue(rule, 12_900_000L, 9))
        assertEquals("这个账号不能发视频", issue(rule.copy(open = false), 1000, 1))
        assertNull(issue(rule.copy(maxSeconds = 0, maxMb = 0), 900 * mb, 600))
    }

    // ---------------- 上传出异常不崩 ----------------

    // 进程重建后恢复的任务，相册地址可能已经没有读取授权：传输抛的异常要收成失败，不能让应用反复崩
    @Test
    fun `传输抛异常收成失败：读不到文件说人话，别的说出错类型；任务不卡在上传中`() = kotlinx.coroutines.runBlocking {
        val cases = listOf(
            java.io.FileNotFoundException("no grant") to "读不到这个文件了（可能已在相册里删除），请移除后重新选择",
            SecurityException("no grant") to "读不到这个文件了（可能已在相册里删除），请移除后重新选择",
            IllegalStateException("boom") to "上传出错：IllegalStateException",
        )
        for ((thrown, want) in cases) {
            var out: UploadTaskItem? = null
            val transport = io.github.deserthouse.sdgun.feature.thread.UploadTransport { _, _ -> throw thrown }
            UploadQueueLogic.runTask(task(UploadKind.IMAGE, UploadState.WAITING), transport, update = { out = it })
            assertEquals(UploadState.FAILED, out?.state)
            assertEquals(want, out?.message)
            assertFalse(out!!.usable)
        }
        // 取消照常往上抛（不是失败）
        var cancelled = false
        try {
            UploadQueueLogic.runTask(
                task(UploadKind.IMAGE, UploadState.WAITING),
                io.github.deserthouse.sdgun.feature.thread.UploadTransport { _, _ ->
                    throw kotlin.coroutines.cancellation.CancellationException("leaving")
                },
                update = {},
            )
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }
}
