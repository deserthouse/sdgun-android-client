package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.feature.thread.ThreadPostForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * U3-c 发帖表单契约（jadx ThreadPostActivity.toPost 同构）：
 * 校验规则与 THREAD_POST 表单键序。
 */
class ThreadPostFormTest {

    @Test
    fun `validate 空标题空正文缺板块三分支`() {
        assertNotNull(
            ThreadPostForm("", "c", 1L, 2L).validate()
        )
        assertNotNull(
            ThreadPostForm("t", "  ", 1L, 2L).validate()
        )
        assertNotNull(
            ThreadPostForm("t", "c", 0L, 2L).validate()
        )
        assertNull(ThreadPostForm("t", "c", 1L, 2L).validate())
    }

    @Test
    fun `params 与 jadx toPost 键集同构且标题去尾空白`() {
        val p = ThreadPostForm("  标题  ", "正文", 153L, 153L).toParams()
        // jadx：title/content/fid/circle_id（auth/users/vest 本版不带——同盾未复刻）
        assertEquals(setOf("title", "content", "fid", "circle_id"), p.keys)
        assertEquals("标题", p["title"])
        assertEquals("正文", p["content"])
        assertEquals("153", p["fid"])
        assertEquals("153", p["circle_id"])
    }

    // 附件不再写成「[附件] 文件名 地址」的文字行：A-12 起正文是内容块的 JSON，细目在 PostContentTest

    @org.junit.Test
    fun `VOTE 请求为 GET 且携带 content_id option_id`() {
        val req = io.github.deserthouse.sdgun.core.mutation.MutationRequest(
            kind = io.github.deserthouse.sdgun.core.mutation.MutationKind.VOTE,
            params = mapOf("content_id" to "123", "option_id" to "7"),
            token = "t", method = "GET",
        )
        org.junit.Assert.assertEquals("GET", req.method)
        org.junit.Assert.assertEquals(
            "https://mag1.sdgun.net/mag/circle/v1/show/addVote", req.kind.url)
    }
}
