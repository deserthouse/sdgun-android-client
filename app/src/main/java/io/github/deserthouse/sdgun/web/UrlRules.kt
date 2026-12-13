package io.github.deserthouse.sdgun.web

import android.net.Uri

/**
 * URL 分流规则：站内导航 vs 外链 vs 非 Web scheme。
 */
object UrlRules {

    const val HOME = "https://bbs.sdgun.com.cn/forum.php?forumlist=1&mobile=2"
    const val SEARCH = "https://bbs.sdgun.com.cn/search.php?mod=forum&mobile=2"
    const val MESSAGES = "https://bbs.sdgun.com.cn/home.php?mod=space&do=pm&mobile=2"
    const val PROFILE = "https://bbs.sdgun.com.cn/home.php?mod=space&do=profile&mycenter=1&mobile=2"

    private val INTERNAL_HOSTS = setOf(
        "bbs.sdgun.com.cn",
        "www.sdgun.com.cn",
        "sdgun.com.cn",
    )

    sealed interface Verdict {
        /** 论坛内部页面：直接在 WebView 里加载 */
        data object Internal : Verdict

        /** 外部 http(s) 链接：交给用户选择 */
        data class External(val url: String) : Verdict

        /** 非 Web scheme（如 bzsh://、mailto:）：交给系统，失败静默 */
        data class AppScheme(val url: String) : Verdict
    }

    fun classify(url: String): Verdict =
        classifyPure(url, Uri.parse(url).host?.lowercase())

    /** 纯函数核心（host 由调用方从 url 解出；独立出来供 JVM 单测） */
    internal fun classifyPure(url: String, host: String?): Verdict = when {
        url.isBlank() -> Verdict.Internal
        url.startsWith("http://") || url.startsWith("https://") ->
            if ((host ?: "").lowercase() in INTERNAL_HOSTS) Verdict.Internal else Verdict.External(url)
        url.startsWith("about:") || url.startsWith("data:") || url.startsWith("blob:") ->
            Verdict.Internal
        url.startsWith("javascript:") -> Verdict.Internal
        // file: 拒绝在 WebView 内加载（allowFileAccess=false 的语义补全），交系统处理则静默失败
        else -> Verdict.AppScheme(url)
    }

    /** Discuz 站内地址统一强制触屏版参数（防“电脑版”入口逃逸后被 closedonpc 拦截） */
    fun normalizeInternal(url: String): String =
        normalizeInternalPure(url, Uri.parse(url).host?.lowercase())

    /** 纯函数核心：host/query 均为纯字符串，JVM 单测直测 */
    internal fun normalizeInternalPure(url: String, host: String?): String {
        if ((host ?: "").lowercase() !in INTERNAL_HOSTS) return url
        val qStart = url.indexOf('?')
        if (qStart < 0) return url
        val query = url.substring(qStart + 1)
        val rewritten = forceTouchVersionQuery(query) ?: return url
        if (rewritten == query) return url
        return url.substring(0, qStart + 1) + rewritten
    }

    /** 参数级重写：仅精确等于 mobile=no 的参数改 mobile=2，其余（含值含子串的）一律不动 */
    internal fun forceTouchVersionQuery(query: String?): String? {
        if (query.isNullOrEmpty()) return query
        return query.split('&').joinToString("&") { part ->
            if (part == "mobile=no") "mobile=2" else part
        }
    }

    /** 帖子 tid 提取（AF-07）：mod=viewthread 页的 tid 参数；非帖子页返回 null */
    fun threadTid(url: String): String? {
        if (!url.contains("mod=viewthread")) return null
        return Regex("[?&]tid=(\\d+)").find(url)?.groupValues?.get(1)
    }

    // ── 2026-12-12（独立复审 R7-13 / R7-14）：「是不是站方自己的主机」按主机名判 ──
    // 此前两处是看整条地址里有没有某个子串（资讯链接）、或者根本不看主机（帖子里的文件链接）——
    // `https://外站/x?ref=sdgun.net`、`https://外站/官方更新包.apk` 都能被当成站内的。判据只认主机名。

    /** 站方自己的两个域：论坛这一族（bbs / app / www）在 sdgun.com.cn 下；接口、文章页、图床（mag1 / picapp）在 sdgun.net 下 */
    internal val SITE_DOMAINS = listOf("sdgun.com.cn", "sdgun.net")

    /** 论坛这一族。帖子里的「附件块」只认它（2026-12-12 实测：帖子里站内链接的主机只有 app.sdgun.com.cn 与 mag1.sdgun.net） */
    internal val FORUM_DOMAINS = listOf("sdgun.com.cn")

    private val HOST_PREFIX = Regex("^https?://([^/?#]*)", RegexOption.IGNORE_CASE)
    private val HOSTNAME = Regex("^[a-z0-9]([a-z0-9.-]*[a-z0-9])?$")
    private val IPV6_LITERAL = Regex("^\\[[0-9a-f:.]+\\]$")
    private const val MAX_HOST_LENGTH = 253

    /**
     * http(s) 地址的主机名（纯字符串解析，JVM 可测；不依赖 android.net.Uri，帖子正文的解析在 JVM 单测里也要走它）。
     * 取 `://` 之后到第一个 `/`、`?`、`#` 之前的那一段，小写，去掉端口。**认不出的一律回 null**（调用方按「不是站方主机」处理）：
     * 带 `用户名:口令@` 的、带反斜杠的、带百分号编码的、带空白或其它主机名里不该有的字符的、超过 253 个字符的。
     * 地址栏与各个解析器对这几种写法各有各的理解（`https://bbs.sdgun.com.cn\@外站/` 在浏览器里主机是外站），
     * 不去猜，一律不算站内。合法的站方地址不会长成这样。
     */
    internal fun urlHost(url: String): String? {
        val m = HOST_PREFIX.find(url) ?: return null
        val authority = m.groupValues[1].lowercase()
        if (authority.isEmpty()) return null
        if (authority.startsWith("[")) {
            val end = authority.indexOf(']')
            if (end < 0) return null
            val literal = authority.substring(0, end + 1)
            return literal.takeIf { IPV6_LITERAL.matches(it) }
        }
        if (!HOSTNAME.matches(authority.substringBefore(':'))) return null
        // 端口那一截也要是数字（`主机:abc` 这种写法不认）
        val port = authority.substringAfter(':', "")
        if (port.isNotEmpty() && !port.all { it.isDigit() }) return null
        val host = authority.substringBefore(':')
        return host.takeIf { it.length <= MAX_HOST_LENGTH }
    }

    /** [host] 是不是 [domains] 里某一个域，或者它的子域（`x.sdgun.net` 算，`sdgun.net.外站` 不算） */
    internal fun hostInDomains(host: String?, domains: List<String>): Boolean {
        val h = host ?: return false
        return domains.any { h == it || h.endsWith(".$it") }
    }

    /** 地址的主机是不是站方自己的（两个域及其子域）。认不出主机名的按「不是」 */
    fun isSiteHost(url: String): Boolean = hostInDomains(urlHost(url), SITE_DOMAINS)

    /** 地址的主机是不是论坛这一族（sdgun.com.cn 及其子域）。认不出主机名的按「不是」 */
    fun isForumHost(url: String): Boolean = hostInDomains(urlHost(url), FORUM_DOMAINS)

    /**
     * H5 分享链接（AF-07）：官方 threadWapPage 单参形态（tid 即可，服务端自解析板块，
     * 实测无需 circle_id——2026-10-15 探针 HTTP 200 实渲染 + 10-09 记录一致）。
     * 已知限制：app 域 WAF 拦 PC UA（RemoteDisconnected），该链接面向手机端打开，
     * UI 文案须如实标注。非帖子页返回 null。
     */
    const val H5_WAP_PAGE = "https://app.sdgun.com.cn/mag/circle/v1/forum/threadWapPage"

    fun threadH5Url(url: String): String? =
        threadTid(url)?.let { "$H5_WAP_PAGE?tid=$it" }

    /**
     * 门户死端判定（对齐扩展 navguard）：移动版 search.php 等路径会被站方跳到
     * 门户页（portal.php 或无参 forum.php），该页对壳内导航是死端——检测到即回 HOME。
     * HOME 自身带 forumlist=1 参数，不会命中。
     */
    fun isPortalDeadEnd(url: String): Boolean {
        if (!url.contains("bbs.sdgun.com.cn")) return false
        if (url.contains("portal.php")) return true
        if (!url.contains("forum.php")) return false
        val query = url.substringAfter("forum.php", "").removePrefix("?")
        val meaningful = query.split('&').filter {
            it.isNotBlank() && !it.startsWith("mobile=")
        }
        return meaningful.isEmpty()
    }
}
