package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.navigation.ThreadLocateRequests
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A-20 / Codex AND-05 的另一半（2026-12-03 上机收紧 av19 F3 后发现）：帖子已在栈顶时再来一条指向它的深链，
 * 旧实现按路由参数复位「已处理」标记——而 launchSingleTop 就地换栈项对象后标记原样恢复，深链没被消费。
 * 这里钉住定位请求的规则：一条请求一个新序号、绑到落到的栈项、该栈项只处理一次。
 */
class ThreadLocateRequestsTest {
    private val tid = 4475248L
    private val top = "entry-top"

    @Test
    fun `还没有请求时不为任何栈项定位`() {
        assertNull(ThreadLocateRequests().current)
        assertFalse(ThreadLocateRequests.shouldLocate(null, tid, top, ThreadLocateRequests.NONE))
    }

    @Test
    fun `第一条深链落到栈项上要定位一次`() {
        val r = ThreadLocateRequests()
        r.request(tid, 34656948L)
        r.bind(top)
        assertEquals(1, r.current!!.seq)
        assertEquals(top, r.current!!.entryId)
        assertTrue(ThreadLocateRequests.shouldLocate(r.current, tid, top, ThreadLocateRequests.NONE))
    }

    @Test
    fun `帖子已在栈顶时再来一条指向另一楼的深链是新序号，照样定位`() {
        val r = ThreadLocateRequests()
        r.request(tid, 34656948L)
        r.bind(top)
        val handled = r.current!!.seq
        assertFalse(ThreadLocateRequests.shouldLocate(r.current, tid, top, handled))

        r.request(tid, 34656997L)
        r.bind(top)
        assertEquals(34656997L, r.current!!.pid)
        assertEquals(top, r.current!!.entryId)
        assertTrue(ThreadLocateRequests.shouldLocate(r.current, tid, top, handled))
    }

    @Test
    fun `同一条深链再发一次也是新序号，照样定位`() {
        val r = ThreadLocateRequests()
        r.request(tid, 34656948L)
        r.bind(top)
        val handled = r.current!!.seq

        r.request(tid, 34656948L)
        r.bind(top)
        assertEquals(handled + 1, r.current!!.seq)
        assertTrue(ThreadLocateRequests.shouldLocate(r.current, tid, top, handled))
    }

    @Test
    fun `处理过的序号不再定位（进作者页再返回、进程重建）`() {
        val r = ThreadLocateRequests()
        r.request(tid, 34656948L)
        r.bind(top)
        val handled = r.current!!.seq
        r.bind(top)
        assertFalse(ThreadLocateRequests.shouldLocate(r.current, tid, top, handled))
        // 进程重建后请求不在了，栈项里处理过的序号还在
        assertFalse(ThreadLocateRequests.shouldLocate(ThreadLocateRequests().current, tid, top, handled))
    }

    @Test
    fun `离开后重新进同一帖是新栈项，旧请求不跟过来`() {
        val r = ThreadLocateRequests()
        r.request(tid, 34656948L)
        r.bind(top)
        // 之后不带楼层再进同一帖：导航照常发生，但这次导航不是这条请求触发的
        r.bind("entry-reopened")
        assertEquals(top, r.current!!.entryId)
        assertFalse(ThreadLocateRequests.shouldLocate(r.current, tid, "entry-reopened", ThreadLocateRequests.NONE))
    }

    @Test
    fun `别的帖子的请求不为本帖定位`() {
        val r = ThreadLocateRequests()
        r.request(4430255L, 34656948L)
        r.bind(top)
        assertFalse(ThreadLocateRequests.shouldLocate(r.current, tid, top, ThreadLocateRequests.NONE))
    }
}
