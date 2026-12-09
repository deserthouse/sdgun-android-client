package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.data.repository.ThreadSummary
import io.github.deserthouse.sdgun.web.EnrichBridge
import io.github.deserthouse.sdgun.web.ThemeInjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 批 A2 组一（网页层，docs/official_gap_audit_2026-11-30.md §十五）：⑫ 红底按钮的白字、⑨ 相册不跟着主题开关停用、
 * ⑪ 列表增强取数失败后再试一次。
 */
class A2WebLayerTest {

    private fun asset(name: String): String = java.io.File("src/main/assets/sdg/$name").readText()

    private fun applyScriptFromRealAssets(): String {
        val names = listOf("base.css", "rules.css", "hide.css", "inject.js")
        ThemeInjector.testAssets = names.associateWith { asset(it) }
        try {
            return ThemeInjector.applyScript()
        } finally {
            ThemeInjector.testAssets = null
        }
    }

    // ── ⑫ 站方自己的色底链接保持白字 ──

    @Test
    fun `site buttons keep white text under the global link colour`() {
        val css = asset("rules.css")
        val link = css.indexOf("a { color: var(--sdg-primary) !important; }")
        assertTrue("全局链接色规则不见了", link >= 0)
        // 2026-12-08 ⑫：全局链接色把站方红底按钮的白字压成了蓝字。名单取自站方两份样式表和页面内嵌样式里
        // 给链接白字的规则（逐条核过）；「取消」那颗是白底灰字，不在名单里
        val wanted = listOf(
            ".btn_exit a", ".btn_exit a:hover", ".landingPrompt a:not(.landing_off)",
            ".news_list_tab.news_tab_fixed li a", "a.byg_attach_name", ".sidenav-brand .sidenav_c a",
            ".forumdisplay_top_y a", ".btn_qqlogin a", ".btn_qqlogin a:hover",
        )
        for (sel in wanted) {
            val at = css.indexOf(sel)
            assertTrue("规则里没有：$sel", at >= 0)
            assertTrue("$sel 排在全局链接色规则之前，压不过它", at > link)
            // 所在的声明块里是白字加 !important
            val body = css.substring(at).substringAfter('{').substringBefore('}')
            assertTrue("$sel 的声明块不是白字：$body", Regex("color:\\s*#fff\\s*!important").containsMatchIn(body))
        }
        // 不带限定的 .landingPrompt a 会把白底灰字的「取消」也变成白字
        val unqualified = Regex("""\.landingPrompt a(?![\w.:])""").findAll(css).map { it.value }.count()
        assertEquals(0, unqualified)
    }

    @Test
    fun `site button rule travels with the themed rules layer`() {
        // 它属于主题层：主题关掉时这一条也不在页面上
        val js = applyScriptFromRealAssets()
        assertTrue(js.contains(".btn_exit a"))
    }

    // ── ⑨ 相册、裂图处理不依赖主题在本页生效 ──

    @Test
    fun `interaction listeners do not depend on the theme being applied`() {
        val js = applyScriptFromRealAssets()
        // 三个监听器（裂图重试、裂图占位、相册点击）只看 SDG_LIVE——脚本一进页面就置位，不看主题开关
        assertEquals(3, Regex("""if \(!window\.SDG_LIVE\) return;""").findAll(js).count())
        assertFalse("还有监听器在看主题是否生效", js.contains("if (!window.SDG_ACTIVE) return;"))
        val live = js.indexOf("window.SDG_LIVE = true;")
        assertTrue("脚本没有置 SDG_LIVE", live >= 0)
        // 置位发生在守卫之后、任何监听器注册之前
        assertTrue(live < js.indexOf("window.SDG_IMG_RETRY = function"))
        // 主题层照旧：SDG_ACTIVE 只由 SDG_APPLY 管；相册监听器调用的还是同一个原生桥
        assertTrue(js.contains("if (window.SDG_APPLY) return; window.SDG_ACTIVE = false;"))
        assertTrue(js.contains("window.sdgGallery.open("))
    }

    @Test
    fun `definitions script is the head of the theme script and applies nothing by itself`() {
        // 主题关掉时页面里注入的就是这一份（定义 + 监听器注册）
        val names = listOf("base.css", "rules.css", "hide.css", "inject.js")
        ThemeInjector.testAssets = names.associateWith { asset(it) }
        try {
            val base = ThemeInjector.applyScript()
            assertTrue(ThemeInjector.earlyApplyScript(null, androidx.compose.material3.lightColorScheme()).startsWith(base))
            assertFalse(base.contains("SDG_APPLY(null, false)"))
        } finally {
            ThemeInjector.testAssets = null
        }
    }

    // ── ⑪ 列表增强取数失败后再试一次 ──

    private fun summary(tid: Long) = ThreadSummary(
        tid = tid, title = "t$tid", author = "a", avatarUrl = null, coverUrls = emptyList(),
        applauseCount = null, lastPostText = null,
    )

    private fun page(totalPages: Int, vararg tids: Long): String =
        """{"success":true,"total_page":$totalPages,"list":[""" +
            tids.joinToString(",") { """{"tid":$it,"title":"t$it","user_name":"a"}""" } + "]}"

    private class Feed(var answers: (Int) -> String?) {
        var calls = 0
        val pauses = mutableListOf<Long>()
        val asked = mutableListOf<String>()
        fun get(url: String): String? {
            asked.add(url)
            return EnrichBridge.getPageWithRetry(url, { calls++; answers(calls) }, { pauses.add(it) }, {})
        }
    }

    @Test
    fun `a page that fails once is asked for again`() {
        val f = Feed { if (it == 1) null else "ok" }
        assertEquals("ok", f.get("u"))
        assertEquals(2, f.calls)
        assertEquals(listOf(EnrichBridge.RETRY_DELAY_MS), f.pauses)
    }

    @Test
    fun `a page that keeps failing is asked for at most twice`() {
        var calls = 0
        val pauses = mutableListOf<Long>()
        val body = EnrichBridge.getPageWithRetry("u", { calls++; null }, { pauses.add(it) }, {})
        assertEquals(null, body)
        assertEquals(EnrichBridge.MAX_ATTEMPTS, calls)
        assertEquals(1, pauses.size)
    }

    @Test
    fun `a page that answers first time is asked for once`() {
        var calls = 0
        val body = EnrichBridge.getPageWithRetry("u", { calls++; "ok" }, { throw AssertionError("不该等待") }, {})
        assertEquals("ok", body)
        assertEquals(1, calls)
    }

    @Test
    fun `gather fills every requested thread when the first attempt fails`() {
        val req = EnrichBridge.EnrichRequest(fid = 153L, tids = listOf(1L, 2L))
        val f = Feed { if (it == 1) null else page(10, 1L, 2L) }
        val remembered = mutableListOf<Map<Long, ThreadSummary>>()
        val out = EnrichBridge.gather(req, cached = null, getPage = f::get, remember = { _, m -> remembered.add(m) })
        assertEquals(listOf(1L, 2L), out.keys.sorted())
        // 同一页问了两回（第一回失败、隔一会儿再试），都找到了，没有往下翻页
        assertEquals(1, f.asked.size)
        assertEquals(2, f.calls)
        assertEquals(1, remembered.size)
    }

    @Test
    fun `gather delivers only what it has when a page keeps failing`() {
        val req = EnrichBridge.EnrichRequest(fid = 153L, tids = listOf(1L, 2L, 3L))
        val f = Feed { null }
        val out = EnrichBridge.gather(req, cached = null, getPage = f::get, remember = { _, _ -> throw AssertionError("什么都没取到不该写缓存") })
        assertEquals(emptyMap<Long, ThreadSummary>(), out)
        // 连败就停：只问同一页两次，不往下翻页
        assertEquals(1, f.asked.size)
        assertEquals(EnrichBridge.MAX_ATTEMPTS, f.calls)
    }

    @Test
    fun `gather asks for nothing when the cache already has every thread`() {
        val req = EnrichBridge.EnrichRequest(fid = 153L, tids = listOf(1L, 2L))
        val out = EnrichBridge.gather(
            req, cached = mapOf(1L to summary(1), 2L to summary(2)),
            getPage = { throw AssertionError("缓存全命中不该请求") },
            remember = { _, _ -> throw AssertionError("没取新数据不该写缓存") },
        )
        assertEquals(listOf(1L, 2L), out.keys.sorted())
    }

    @Test
    fun `gather keeps what the cache had when the next page keeps failing`() {
        val req = EnrichBridge.EnrichRequest(fid = 153L, tids = listOf(1L, 2L))
        val f = Feed { null }
        val out = EnrichBridge.gather(req, cached = mapOf(1L to summary(1)), getPage = f::get, remember = { _, _ -> })
        assertEquals(listOf(1L), out.keys.toList())
        // 缓存里已有第 1 页，缺的从第 2 页续拉
        assertTrue(f.asked.single().contains("p=2"))
    }

    // ── 列表增强并线（2026-12-09，整套第五轮之后单跑 S1 抓到：清缓存后重新打开板块页，整页头像封面都没回填）──

    @Test
    fun `a request that joins an in-flight one gets every thread it asked for`() {
        // 先到的只带一行（页面还在解析时的样子：只有最上面那条置顶帖），它不在按最后回复排的前几页里，结果为空；
        // 解析完带整页的请求并进来——修复前它只拿得到持有者那一份空结果
        val leader = EnrichBridge.EnrichRequest(fid = 153L, tids = listOf(900L))
        val whole = EnrichBridge.EnrichRequest(fid = 153L, tids = listOf(900L, 1L, 2L))
        val loaded = mutableListOf<List<Long>>()
        val known = mapOf(1L to summary(1), 2L to summary(2))
        val load: (EnrichBridge.EnrichRequest) -> Map<Long, ThreadSummary> = { r ->
            loaded.add(r.tids)
            r.tids.mapNotNull { t -> known[t]?.let { s -> t to s } }.toMap()
        }
        val out = EnrichBridge.answerFor(leader, emptyMap(), whole, load)
        assertEquals(listOf(1L, 2L), out.keys.sorted())
        assertEquals(listOf(whole.tids), loaded)
    }

    @Test
    fun `a request covered by the leader reuses its result without asking again`() {
        val leader = EnrichBridge.EnrichRequest(fid = 153L, tids = listOf(900L, 1L, 2L))
        val result = mapOf(1L to summary(1), 2L to summary(2))
        val never: (EnrichBridge.EnrichRequest) -> Map<Long, ThreadSummary> = { throw AssertionError("不该再取") }
        // 同一批编号再来一次、或少问几行：直接用持有者的结果（只给属于它自己的那几行）
        assertEquals(listOf(1L, 2L), EnrichBridge.answerFor(leader, result, EnrichBridge.EnrichRequest(153L, listOf(900L, 1L, 2L)), never).keys.sorted())
        assertEquals(listOf(2L), EnrichBridge.answerFor(leader, result, EnrichBridge.EnrichRequest(153L, listOf(2L)), never).keys.toList())
        // 持有者那一行确实对不上（结果里没有）：并进来的也拿不到它，但不会再为它去取
        assertEquals(emptyMap<Long, ThreadSummary>(), EnrichBridge.answerFor(leader, result, EnrichBridge.EnrichRequest(153L, listOf(900L)), never))
    }

    @Test
    fun `the page script does not ask for a list that is still being parsed`() {
        val js = applyScriptFromRealAssets()
        // 页面脚本里只有一处发列表请求，它在 sendEnrich 里；文档还在解析时不发，等 DOMContentLoaded 再按那时的列表发
        val calls = Regex("""window\.sdgEnrich\.enrich\(""").findAll(js).map { it.range.first }.toList()
        assertEquals(1, calls.size)
        val def = js.indexOf("var sendEnrich = function(){")
        assertTrue("没有把发请求收进一个函数", def >= 0)
        val waiting = js.indexOf("if (document.readyState === 'loading')", def)
        assertTrue("没有「文档还在解析就不发」这一判", waiting >= 0)
        assertTrue("发请求的那一处不在 sendEnrich 里（或排在解析与否的判断之后）", calls.single() in (def + 1) until waiting)
        assertTrue("解析期间没有挂「解析完再发」", js.substring(waiting).contains("addEventListener('DOMContentLoaded', function(){ window.SDG_ENRICH_WAITING = false; sendEnrich(); })"))
        assertTrue(js.contains("} else sendEnrich();"))
    }
}
