package io.github.deserthouse.sdgun.web

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb

/**
 * 主题注入器：变量层（按主题生成）+ 应用脚本（一次性定义 SDG_APPLY，幂等）。
 *
 * S2-1 资产化：注入 JS 主体与 CSS 迁 `assets/sdg/`（唯一事实源：inject.js / rules.css /
 * base.css[=BASE+CONTAINER] / hide.css）；本对象只负责组装（CSS 经 jsString 嵌为
 * window.SDG_* 变量后拼 inject.js）与变量层生成。JVM 测试经 testAssets 注入假资产。
 *
 * 运行时契约（SDG_APPLY 内建）：
 *  - 内容锚点（CONTENT_ANCHORS）全不命中 → 跳过注入并返回 SKIP（未知模板保护）；
 *  - disabled=true → 移除全部注入节点（干净回退原版）；
 *  - 三个层级（vars/rules+container/hide）独立节点，主题切换只更新 vars 层。
 */
object ThemeInjector {

    /** 内容锚点：任一命中才认为本页是已知触屏模板 */
    const val CONTENT_ANCHORS: String =
        ".plc, .threadlist li, .news_list, #wp, .bmw, .subforumshow, #byg_header"

    /** JVM 测试覆盖点：非 null 时 asset() 直接查表（生产恒 null，走 context.assets） */
    internal var testAssets: Map<String, String>? = null

    private val assetCache = HashMap<String, String>()

    private fun asset(context: Context?, name: String): String {
        testAssets?.let { return it.getValue(name) }
        synchronized(assetCache) { assetCache[name]?.let { return it } }
        val text = context!!.assets.open("sdg/$name").bufferedReader().readText()
        synchronized(assetCache) { assetCache[name] = text }
        return text
    }

    private fun hex(c: Int): String = String.format("#%06X", c and 0xFFFFFF)

    /** 变量层：仅 :root 色值（规则层不变，主题切换只重发这一层） */
    fun variableCss(scheme: ColorScheme): String {
        val primary = hex(scheme.primary.toArgb())
        val onPrimary = hex(scheme.onPrimary.toArgb())
        val primaryContainer = hex(scheme.primaryContainer.toArgb())
        val onPrimaryContainer = hex(scheme.onPrimaryContainer.toArgb())
        val surface = hex(scheme.surface.toArgb())
        val onSurface = hex(scheme.onSurface.toArgb())
        val surfaceVariant = hex(scheme.surfaceVariant.toArgb())
        val onSurfaceVariant = hex(scheme.onSurfaceVariant.toArgb())
        val outlineVariant = hex(scheme.outlineVariant.toArgb())
        // 亮度判定明暗：让原生控件（select/输入框自动填充/滚动条）跟随主题渲染
        val surfaceArgb = scheme.surface.toArgb()
        val luminance = 0.299 * ((surfaceArgb shr 16) and 0xFF) +
            0.587 * ((surfaceArgb shr 8) and 0xFF) + 0.114 * (surfaceArgb and 0xFF)
        val modeName = if (luminance < 128) "dark" else "light"
        return ":root {" +
            "--sdg-primary: $primary;" +
            "--sdg-on-primary: $onPrimary;" +
            "--sdg-primary-container: $primaryContainer;" +
            "--sdg-on-primary-container: $onPrimaryContainer;" +
            "--sdg-surface: $surface;" +
            "--sdg-on-surface: $onSurface;" +
            "--sdg-surface-variant: $surfaceVariant;" +
            "--sdg-on-surface-variant: $onSurfaceVariant;" +
            "--sdg-outline-variant: $outlineVariant;" +
            "--sdg-radius: 16px;" +
            "--sdg-radius-lg: 20px;" +
            "color-scheme: $modeName;" +
            "}"
    }

    /** JS 字符串字面量转义（纯函数：含引号/反斜杠/控制符的 CSS 安全进 JS） */
    internal fun jsString(s: String): String = buildString {
        append('"')
        for (ch in s) when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
        }
        append('"')
    }

    /** 应用脚本（S2-1）：CSS 资产经 jsString 嵌为 window.SDG_* 变量 + inject.js 主体。
     *  幂等：inject.js 首行即 `if (window.SDG_APPLY) return;`，重复 evaluate 无副作用。
     *  这一份只是定义与监听器注册，不应用主题——主题由 [applyCall] 发起。相册点击、裂图重试与占位三个监听器看的是
     *  脚本自己置位的 SDG_LIVE（2026-12-08，批 A2 ⑨）：所以主题开关关着时页面里也要有这一份，点图片才开得了查看器；
     *  看得见的增强（频道条、工具条、头像封面回填等）仍只在主题生效时才有。 */
    fun applyScript(context: Context? = null): String =
        "window.SDG_RULES=" + jsString(asset(context, "base.css") + "\n" + asset(context, "rules.css")) + ";" +
            "window.SDG_HIDE=" + jsString(asset(context, "hide.css")) + ";" +
            "window.SDG_ANCHORS=" + jsString(CONTENT_ANCHORS) + ";" +
            asset(context, "inject.js")

    /** onPageStarted 阶段的提前压暗：HTML 流式渲染即用暗底，消除白→黑闪变 */
    fun earlyBgJs(scheme: ColorScheme): String {
        val bg = hex(scheme.surfaceVariant.toArgb())
        return "(function(){var h=document.documentElement;" +
            "h.style.background='" + bg + "';})()"
    }

    /** 应用调用（vars 层随主题生成；每次主题变更只发这一小段） */
    fun applyCall(scheme: ColorScheme): String =
        "if (window.SDG_APPLY) SDG_APPLY(" + jsString(variableCss(scheme)) + ", true);"

    /** 提前生效（2026-12-05）：页面脚本此前只在 onPageFinished 注入——整页加载完才算数。图多的帖子
     *  （实测 60 张动图的那一帖，冷缓存）在模拟器上要 130 秒才「加载完」，这期间主题、相册、裂图重试全都不在，
     *  点图片没有反应。导航一提交就把脚本放进去，页面自己的锚点一出现就应用：SDG_APPLY 在锚点出现前返回
     *  SKIP，所以轮询到 SDG_ACTIVE 为真为止（每 120 毫秒一次，最多 30 秒；开关被关掉就停，见 removeCall）。
     *  onPageFinished 照旧再注入一次，两处幂等（inject.js 首行的守卫）。 */
    fun earlyApplyScript(context: Context? = null, scheme: ColorScheme): String =
        // 行首的分号不能省：inject.js 末尾没有分号，紧跟着一个以括号开头的表达式会被接成「调用前一个 IIFE 的返回值」，
        // 整段脚本在定义完之后就抛异常，轮询根本跑不起来（2026-12-05 上机探针抓到：SDG_APPLY 有了，SDG_ACTIVE 一直是 false）
        applyScript(context) + "\n;(function(){ if (!window.SDG_APPLY || window.SDG_ACTIVE) return;" +
            "var n = 0; var t = setInterval(function () {" +
            "if (window.SDG_APPLY_OFF || window.SDG_ACTIVE || ++n > 250) { clearInterval(t); return; }" +
            "try { " + applyCall(scheme) + " } catch (e) { clearInterval(t); } }, 120); })()"

    /** 移除调用（注入开关关闭时）。先立标记：导航提交后放进页面的那份轮询脚本见到它就停，
     *  不会在用户关掉开关之后又把页面脚本应用回去（AV-08 迟到写回的同一个道理） */
    fun removeCall(): String =
        "window.SDG_APPLY_OFF = true; if (window.SDG_APPLY) SDG_APPLY(null, false);"
}
