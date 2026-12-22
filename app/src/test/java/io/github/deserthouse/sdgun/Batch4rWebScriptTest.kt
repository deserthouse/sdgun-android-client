package io.github.deserthouse.sdgun

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 批 4R-b（审查报告 §二十七 SL-08 ~ 10）随包网页脚本的接线锁。脚本在 JVM 里跑不起来，这里只钉「那一句在不在」；
 * 行为另看（上机或全量测试轮）。每条先对着批 4R-b 之前的脚本红。
 */
class Batch4rWebScriptTest {

    private val js by lazy { File("src/main/assets/sdg/inject.js").readText() }

    @Test
    fun `SL-08 点的不是图集里的图 直接交还网页 不开别人的图`() {
        assertTrue(js.contains("if (imgs.indexOf(im) < 0) return;"))
    }

    @Test
    fun `SL-09 频道条跳转给目标留出吸顶条的高度 频道是按钮`() {
        assertTrue(js.contains("g.style.scrollMarginTop = (bar.offsetHeight + 8) + 'px';g.scrollIntoView({behavior:'smooth',block:'start'});"))
        assertTrue(js.contains("var mk = function(txt, fn) { var c = document.createElement('button');c.type = 'button';"))
        assertTrue("「最近访问」那一条也是点着走的标签，同样是按钮",
            js.contains("var mk2 = function(label, fid) { var c = document.createElement('button');c.type = 'button';"))
        assertFalse("点着走的标签不再用 span", js.contains("var c = document.createElement('span')"))
    }

    @Test
    fun `SL-10 第二次注入不再把主题色记成原值`() {
        assertTrue(js.contains("if (document.documentElement.dataset.sdgHbg === undefined) {"))
        assertFalse(js.contains("if (!document.documentElement.dataset.sdgHbg) {"))
    }
}
