package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.data.repository.NewsItem
import io.github.deserthouse.sdgun.data.repository.NewsRepository
import io.github.deserthouse.sdgun.feature.feed.FeedCardLayout
import io.github.deserthouse.sdgun.feature.feed.feedCardLayout
import io.github.deserthouse.sdgun.feature.feed.moreLabel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 批 A2 组六（聚焦卡片紧凑化，docs/official_gap_audit_2026-11-30.md §十五 A-15）的纯逻辑：
 * 卡片用哪几张图（pics_arr 解析）、三种版式怎么选、「+N」什么时候出。
 * 卡片画出来什么样（一屏几张、真图数、深浅色）在设备上核。
 */
class A2FocusCardsTest {

    private fun item(pics: Any?): NewsItem? =
        NewsRepository.parseItem(JSONObject().put("id", 1).put("title", "t").put("link", "https://x/y").put("pics_arr", pics))

    private fun pic(url: String, tb: String? = null): JSONObject =
        JSONObject().put("url", url).also { if (tb != null) it.put("tburl", tb) }

    @Test
    fun `the pictures are kept in order and upgraded to https`() {
        val it1 = item(JSONArray().put(pic("http://picapp.sdgun.net/a.jpg")).put(pic("http://bbs.sdgun.com.cn/data/x.png"))
            .put(pic("https://other.host/z.gif")))!!
        assertEquals(listOf("https://picapp.sdgun.net/a.jpg", "https://bbs.sdgun.com.cn/data/x.png", "https://other.host/z.gif"), it1.pics)
        assertEquals(3, it1.picCount)
    }

    @Test
    fun `the thumbnail address is preferred when both are given`() {
        val it1 = item(JSONArray().put(pic("https://x/full.jpg", "https://x/thumb.jpg")))!!
        assertEquals(listOf("https://x/thumb.jpg"), it1.pics)
    }

    @Test
    fun `bad entries are dropped and only the first three good ones are kept`() {
        val it1 = item(JSONArray()
            .put(JSONObject().put("url", "").put("tburl", ""))
            .put(JSONObject().put("url", "null"))
            .put(JSONObject().put("url", "javascript:alert(1)"))
            .put(7)
            .put(pic("https://x/1.jpg"))
            .put(pic("https://x/1.jpg"))
            .put(pic("https://x/2.jpg"))
            .put(pic("https://x/3.jpg"))
            .put(pic("https://x/4.jpg")))!!
        assertEquals(listOf("https://x/1.jpg", "https://x/2.jpg", "https://x/3.jpg"), it1.pics)
        // 能用的地址一共四个，卡片放三格——第 3 格罩着一层，上面写「+2」（从这一格起还有两张，含压在底下的那张）
        assertEquals(4, it1.picCount)
    }

    @Test
    fun `no usable picture means no pictures and the text card`() {
        assertEquals(listOf<String>(), item(null)!!.pics)
        assertEquals(0, item(null)!!.picCount)
        assertEquals(listOf<String>(), item(JSONArray())!!.pics)
        // 字段不是数组（服务端的形状变了）也不崩
        val broken = item("https://x/a.jpg")!!
        assertEquals(listOf<String>(), broken.pics)
        assertNull(broken.coverUrl)
    }

    @Test
    fun `the old cover field still takes the first original - the news screen is not changed`() {
        val it1 = item(JSONArray().put(pic("https://x/full.jpg", "https://x/thumb.jpg")))!!
        assertEquals("https://x/full.jpg", it1.coverUrl)
    }

    @Test
    fun `the layout follows the number of usable pictures`() {
        assertEquals(FeedCardLayout.TEXT, feedCardLayout(0))
        assertEquals(FeedCardLayout.SINGLE, feedCardLayout(1))
        assertEquals(FeedCardLayout.SINGLE, feedCardLayout(2))
        assertEquals(FeedCardLayout.THREE, feedCardLayout(3))
        assertEquals(FeedCardLayout.THREE, feedCardLayout(5))
    }

    @Test
    fun `the plus label appears only when there are more pictures than the card shows`() {
        assertEquals("", moreLabel(0))
        assertEquals("", moreLabel(3))
        assertEquals("+5", moreLabel(7))
        // 口径（2026-12-10，独立复审 R5a-02 之后定）：N = 从罩着的第 3 格起还有几张，含第 3 格底下压着的那张
        assertEquals("+2", moreLabel(4))
        assertEquals("+3", moreLabel(5))
    }
}
