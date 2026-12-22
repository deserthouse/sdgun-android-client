package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** N1/A2-4：本地帖历史纯函数——去重/置顶/封顶/坏数据容忍 */
class ThreadHistoryStoreTest {

    private fun e(tid: Long, title: String = "t$tid", at: Long = tid) =
        ThreadHistoryStore.Entry(tid, title, at)

    @Test
    fun `追加置顶且同 tid 去重`() {
        val out = ThreadHistoryStore.addEntry(
            listOf(e(1), e(2), e(3)), tid = 2, title = "t2-new", at = 999)
        assertEquals(listOf(2L, 1L, 3L), out.map { it.tid })
        assertEquals("t2-new", out[0].title)
        assertEquals(999L, out[0].at)
    }

    @Test
    fun `封顶 50 截尾`() {
        var list = (1L..60L).map { e(it) }
        list = ThreadHistoryStore.addEntry(list, tid = 61, title = "t61", at = 61)
        assertEquals(ThreadHistoryStore.MAX, list.size)
        assertEquals(61L, list.first().tid)
        assertEquals(49L, list.last().tid)  // [61,1..49]——最旧的 50~60 被截
    }

    @Test
    fun `非法输入零变更`() {
        val base = listOf(e(1))
        assertEquals(base, ThreadHistoryStore.addEntry(base, tid = 0, title = "x", at = 1))
        assertEquals(base, ThreadHistoryStore.addEntry(base, tid = 5, title = "  ", at = 1))
    }

    @Test
    fun `json 往返保序保字段`() {
        val list = listOf(e(7, "标题七", 123L), e(8, "标题八", 456L))
        val back = ThreadHistoryStore.fromJson(ThreadHistoryStore.toJson(list))
        assertEquals(list, back)
    }

    @Test
    fun `坏 json 与坏行容忍`() {
        assertTrue(ThreadHistoryStore.fromJson("not json").isEmpty())
        val back = ThreadHistoryStore.fromJson("""[{"tid":0,"title":"x"},{"tid":5,"title":"ok"}]""")
        assertEquals(listOf(5L), back.map { it.tid })
    }

    // ── 批 4R-c（审查报告 §二十八，R7-20）：按身份隔离 ──

    private class MemKV : ThreadHistoryStore.KV {
        val m = HashMap<String, String>()
        override fun get(key: String): String? = m[key]
        override fun put(key: String, value: String) {
            m[key] = value
        }
        override fun remove(key: String) {
            m.remove(key)
        }
    }

    private fun tids(kv: MemKV, uid: Long): List<Long> =
        ThreadHistoryStore.load(kv, uid).map { it.tid }

    @Test
    fun `游客一份、每个账号一份，键各是各的`() {
        assertEquals("guest", ThreadHistoryStore.bucketFor(0L))
        assertEquals("u7", ThreadHistoryStore.bucketFor(7L))
        assertEquals("thread_history.guest", ThreadHistoryStore.keyFor(0L))
        assertEquals("thread_history.u7", ThreadHistoryStore.keyFor(7L))
    }

    @Test
    fun `记在谁名下就是谁的：甲打开的帖子游客和乙都看不到`() {
        val kv = MemKV()
        ThreadHistoryStore.record(kv, 7L, 1L, "甲看的", 10L)
        ThreadHistoryStore.record(kv, 0L, 2L, "游客看的", 11L)
        assertEquals(listOf(1L), tids(kv, 7L))
        assertEquals(listOf(2L), tids(kv, 0L))
        assertTrue("乙名下什么都没有", tids(kv, 8L).isEmpty())
        // 移除也只动自己名下的
        ThreadHistoryStore.remove(kv, 7L, 1L)
        assertTrue(tids(kv, 7L).isEmpty())
        assertEquals(listOf(2L), tids(kv, 0L))
    }

    @Test
    fun `升级之前那一份归第一次用到它的身份（游客），归过之后旧键删掉、别的身份拿不到`() {
        val kv = MemKV()
        kv.put(ThreadHistoryStore.LEGACY_KEY, ThreadHistoryStore.toJson(listOf(e(5), e(6))))
        assertEquals(listOf(5L, 6L), tids(kv, 0L))
        assertTrue(kv.get(ThreadHistoryStore.LEGACY_KEY) == null)
        assertEquals(listOf(5L, 6L), tids(kv, 0L))
        assertTrue("之后登录的账号拿不到", tids(kv, 7L).isEmpty())
    }

    @Test
    fun `登录状态下升级：旧的一份归那个账号，自己已有的排在前面、重复的不进`() {
        val kv = MemKV()
        kv.put(ThreadHistoryStore.LEGACY_KEY, ThreadHistoryStore.toJson(listOf(e(5), e(6, at = 6L))))
        ThreadHistoryStore.record(kv, 7L, 6L, "甲新看的", 100L)
        assertEquals(listOf(6L, 5L), tids(kv, 7L))
        assertEquals(100L, ThreadHistoryStore.load(kv, 7L)[0].at)
        assertTrue(kv.get(ThreadHistoryStore.LEGACY_KEY) == null)
        assertTrue("游客名下没有被建出来", kv.get(ThreadHistoryStore.keyFor(0L)) == null)
    }

    @Test
    fun `旧键里不是 JSON 也不坏：当空的，旧键照样删掉`() {
        val kv = MemKV()
        kv.put(ThreadHistoryStore.LEGACY_KEY, "not json")
        assertTrue(tids(kv, 0L).isEmpty())
        assertTrue(kv.get(ThreadHistoryStore.LEGACY_KEY) == null)
    }
}
