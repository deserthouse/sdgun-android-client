package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.designsystem.ListKeys
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 2026-12-10（独立复审 R7-01）：懒列表的 key 取自数据字段，重名即崩。
 * 收藏列表的 tid 一律是 0，key 实际是「0_标题」——两篇同标题的收藏同时上屏就抛异常。
 */
class ListKeysTest {

    @Test
    fun `没有重复 原样返回`() {
        val keys = ListKeys.of(listOf("甲", "乙", "丙")) { it }
        assertEquals(listOf("甲", "乙", "丙"), keys)
        assertEquals(emptyList<String>(), ListKeys.of(emptyList<String>()) { it })
    }

    @Test
    fun `两篇同标题的收藏 key 不同 第一条留原名`() {
        val titles = listOf("原载便携弓制作分享", "新手入门", "原载便携弓制作分享", "原载便携弓制作分享")
        val keys = ListKeys.of(titles) { "0_$it" }
        assertEquals(
            listOf("0_原载便携弓制作分享", "0_新手入门", "0_原载便携弓制作分享#2", "0_原载便携弓制作分享#3"),
            keys,
        )
        assertEquals("不重复", keys.size, keys.toSet().size)
    }

    @Test
    fun `加了下标还撞 再加一撇`() {
        // 数据里本来就有叫「甲#2」的一条，和「甲」的第二条（下标 2）撞上
        val keys = ListKeys.of(listOf("甲#2", "甲", "甲")) { it }
        assertEquals(listOf("甲#2", "甲", "甲#2'"), keys)
        assertEquals("不重复", keys.size, keys.toSet().size)

        // 撞的是先到的那一条自己带了后缀
        val tricky = listOf("乙#3", "乙", "乙", "乙", "乙")
        val t = ListKeys.of(tricky) { it }
        assertEquals(5, t.toSet().size)
        assertEquals("乙#3", t[0])
        assertEquals("乙", t[1])          // 第一次出现的留原名
        assertEquals("乙#2", t[2])
        assertEquals("乙#3'", t[3])
        assertEquals("乙#4", t[4])
    }

    @Test
    fun `不同来源的 key 混在一起 也不重复`() {
        data class Row(val link: String?, val name: String)
        val rows = listOf(
            Row(null, "原载区"), Row("https://bbs/x?fid=1", "原载区"), Row("https://bbs/x?fid=1", "交易区"),
            Row(null, "原载区"), Row("https://bbs/x?fid=1", "原载区"),
        )
        val keys = ListKeys.of(rows) { it.link ?: it.name }
        assertEquals(5, keys.size)
        assertEquals("不重复", keys.size, keys.toSet().size)
        assertEquals(listOf("原载区", "原载区#3"), keys.filter { it.startsWith("原载区") })
    }
}
