package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.feature.thread.FakeUploadTransport
import io.github.deserthouse.sdgun.feature.thread.HonestUnavailableUpload
import io.github.deserthouse.sdgun.feature.thread.ThreadPostForm
import io.github.deserthouse.sdgun.feature.thread.UploadMultipart
import io.github.deserthouse.sdgun.feature.thread.UploadOutcome
import io.github.deserthouse.sdgun.feature.thread.UploadQueueLogic
import io.github.deserthouse.sdgun.feature.thread.UploadState
import io.github.deserthouse.sdgun.feature.thread.UploadTaskItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 投稿链常驻回归（合成关闭制）：
 * column-info 解析（分类 types）/ multipart 体构造（改头像 changUserHead 在用）/
 * runTask 收尾语义 / threadAdd 成功定位 tid 解析 / 表单 type_id 贯通 / 上传队列所有者。
 * A-12 修正了两条旧契约：circle_id 取自板块树节点的 id（不在 threadAddColumnInfoV2 里）；
 * 图片上传走七牛三步而不是 uploadPicNew。这两处的细目在 PostContentTest 与 QiniuUploadTest。
 */
class Q3PostFlowTest {

    // ── column-info 解析 ──
    // A-12 修正：threadAddColumnInfoV2 里没有 circle_id（旧测试锁的是照 jadx 编辑分支抄来的错误契约），
    // 解析的细目在 PostContentTest；这里只留一条回归：不带 circle_id 也解析得出分类。

    @Test
    fun `C1 column-info 解析出分类，不需要 circle_id`() {
        val info = ThreadRepository.parsePostColumnInfo(
            """{"success":true,"data":{"types":[{"id":3,"name":"评测"},{"id":7,"name":"求购"}]}}""",
        )
        assertEquals(listOf(3 to "评测", 7 to "求购"), info?.types)
    }

    // ── multipart 体构造（官方字段形态逐项断言） ──

    @Test
    fun `M1 multipart 含官方三字段与文件段`() {
        val body = UploadMultipart.build(
            boundary = "BNDR",
            fields = mapOf("type" to "share", "filename" to "imgs", "time_stamp" to "1730000000"),
            fileField = "imgs", fileName = "pic.jpg",
            fileBytes = byteArrayOf(1, 2, 3), fileMime = "image/jpeg",
        )
        val text = body.toString(Charsets.UTF_8)
        assertTrue(text.contains("""Content-Disposition: form-data; name="type""""))
        assertTrue(text.contains("share"))
        assertTrue(text.contains("""name="filename""""))
        assertTrue(text.contains("imgs"))
        assertTrue(text.contains("""name="imgs"; filename="pic.jpg""""))
        assertTrue(text.contains("Content-Type: image/jpeg"))
        assertTrue(body.toList().windowed(3).contains(listOf<Byte>(1, 2, 3)))
        assertTrue(text.trimEnd().endsWith("--BNDR--"))
    }

    @Test
    fun `M2 mime 按扩展名判定`() {
        assertEquals("image/png", UploadMultipart.mimeOf("a.PNG"))
        assertEquals("image/jpeg", UploadMultipart.mimeOf("b.jpeg"))
        assertEquals("application/octet-stream", UploadMultipart.mimeOf("c.bin"))
    }

    // ── 上传应答的判定：A-12 起在 QiniuProtocol / QiniuUploadTest 里（七牛三步） ──

    // ── runTask 收尾语义 ──

    private fun task(state: UploadState, url: String? = null, uri: String? = null) =
        UploadTaskItem("u1", "pic.jpg", state, url = url, uri = uri)

    @Test
    fun `R1 Ok 带附件编号转 UPLOADED，地址与编号都落下`() = runBlocking {
        var out: UploadTaskItem? = null
        UploadQueueLogic.runTask(
            task(UploadState.WAITING, uri = "content://x"),
            FakeUploadTransport(ok = true, url = "https://pic/x.jpg"),
            update = { out = it },
        )
        assertEquals(UploadState.UPLOADED, out?.state)
        assertEquals("https://pic/x.jpg", out?.url)
        assertEquals("fake-aid-u1", out?.aid)
        assertTrue(out!!.usable)
    }

    @Test
    fun `R2 成功却没带附件编号转 FAILED 显错（正文引用不了它，不假称成功）`() = runBlocking {
        var out: UploadTaskItem? = null
        UploadQueueLogic.runTask(
            task(UploadState.WAITING),
            object : io.github.deserthouse.sdgun.feature.thread.UploadTransport {
                override suspend fun upload(t: UploadTaskItem, onProgress: (Int) -> Unit) =
                    io.github.deserthouse.sdgun.feature.thread.UploadOutcome.Ok(url = "https://pic/x.jpg")
            },
            update = { out = it })
        assertEquals(UploadState.FAILED, out?.state)
        assertEquals("上传响应缺少附件编号", out?.message)
    }

    @Test
    fun `R2b 视频缺封面的编号也算失败`() = runBlocking {
        var out: UploadTaskItem? = null
        UploadQueueLogic.runTask(
            task(UploadState.WAITING).copy(kind = io.github.deserthouse.sdgun.feature.thread.UploadKind.VIDEO),
            object : io.github.deserthouse.sdgun.feature.thread.UploadTransport {
                override suspend fun upload(t: UploadTaskItem, onProgress: (Int) -> Unit) =
                    io.github.deserthouse.sdgun.feature.thread.UploadOutcome.Ok(aid = "v1")
            },
            update = { out = it })
        assertEquals(UploadState.FAILED, out?.state)
        assertEquals("上传响应缺少封面编号", out?.message)
    }

    @Test
    fun `R3 失败带原因 RUNNING 与 UPLOADED 幂等`() = runBlocking {
        var out: UploadTaskItem? = null
        UploadQueueLogic.runTask(task(UploadState.WAITING), FakeUploadTransport(ok = false), update = { out = it })
        assertEquals(UploadState.FAILED, out?.state)
        assertEquals("（合成）上传失败", out?.message)
        var out2: UploadTaskItem? = null
        UploadQueueLogic.runTask(task(UploadState.UPLOADED, "u"), FakeUploadTransport(ok = true), update = { out2 = it })
        assertNull(out2)  // 幂等：已上传不再推进
    }

    // ── threadAdd 成功定位 ──

    @Test
    fun `P1 新帖 tid 从 data 或顶层解析`() {
        assertEquals(8899L, ThreadRepository.parseThreadAddTid("""{"success":true,"data":{"tid":"8899"}}"""))
        assertEquals(8899L, ThreadRepository.parseThreadAddTid("""{"success":true,"tid":8899}"""))
        assertNull(ThreadRepository.parseThreadAddTid("""{"success":true,"msg":"ok"}"""))
        assertNull(ThreadRepository.parseThreadAddTid(null))
        assertNull(ThreadRepository.parseThreadAddTid("garbage"))
    }

    // ── 表单 type_id 贯通 ──

    @Test
    fun `F1 type_id 选中才入参`() {
        val with = ThreadPostForm("t", "c", 153, 99, typeId = 3).toParams()
        assertEquals("3", with["type_id"])
        val without = ThreadPostForm("t", "c", 153, 99).toParams()
        assertTrue(!without.containsKey("type_id"))
    }

    @Test
    fun `F2 游客传输诚实失败`() = runBlocking {
        val r = HonestUnavailableUpload.upload(task(UploadState.WAITING)) { }
        assertTrue(r is UploadOutcome.Fail)
    }

    // ── WP4-A/S02：UploadQueueOwner（enqueue 即启动/阻塞计数/移除） ──

    private fun ownerWith(transport: io.github.deserthouse.sdgun.feature.thread.UploadTransport) =
        io.github.deserthouse.sdgun.feature.thread.UploadQueueOwner(
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            androidx.compose.runtime.mutableStateListOf(),
            transport,
        )

    @Test
    fun `Q1 enqueue 即启动（首次上传入口）`() = runBlocking {
        val owner = ownerWith(FakeUploadTransport(ok = true, url = "https://pic/x.jpg"))
        owner.enqueue(task(UploadState.WAITING, uri = "content://x"))
        kotlinx.coroutines.delay(600)
        assertEquals(UploadState.UPLOADED, owner.tasks.first().state)
        assertEquals("https://pic/x.jpg", owner.tasks.first().url)
    }

    @Test
    fun `Q2 阻塞计数 WAITING-FAILED-RUNNING 分型`() {
        val owner = ownerWith(HonestUnavailableUpload)
        owner.tasks.addAll(listOf(
            UploadTaskItem("1", "a", UploadState.WAITING, uri = "content://a"),
            UploadTaskItem("2", "b", UploadState.FAILED, message = "x"),
        ))
        assertTrue(owner.blockedReason()!!.contains("失败"))
        owner.tasks.clear()
        owner.tasks.add(UploadTaskItem("3", "c", UploadState.RUNNING))
        assertTrue(owner.blockedReason()!!.contains("进行中"))
        owner.tasks.clear()
        owner.tasks.add(UploadTaskItem("4", "d", UploadState.UPLOADED, url = "u", aid = "a4"))
        assertNull(owner.blockedReason())
        // 传完了却没有附件编号的也要拦（正文引用不了它）
        owner.tasks.clear()
        owner.tasks.add(UploadTaskItem("5", "e", UploadState.UPLOADED, url = "u"))
        assertTrue(owner.blockedReason()!!.contains("附件编号"))
    }

    @Test
    fun `Q3 同 uuid 幂等不入列`() = runBlocking {
        val owner = ownerWith(FakeUploadTransport(ok = true, url = "u"))
        owner.enqueue(UploadTaskItem("dup", "a", UploadState.WAITING, uri = "content://a"))
        owner.enqueue(UploadTaskItem("dup", "a", UploadState.WAITING, uri = "content://a"))
        kotlinx.coroutines.delay(600)
        assertEquals(1, owner.tasks.size)
    }

}
