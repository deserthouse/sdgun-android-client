package io.github.deserthouse.sdgun.data.repository

/**
 * HTML 片段 → 给人看的纯文字：剥标签、还原实体。数据层几处摘要共用这一份实现。
 *
 * 2026-12-10（独立复审 R1-07 / R2-20 / R7-28）之前各写各的，三处有缺口：板块列表的标题不还原实体；
 * 「我的回复」的摘要把 `&amp;` 放在最前面解，双重转义的 `&amp;nbsp;` 会漏成字面的 `&nbsp;`；十六进制实体（`&#x27;`）没人管。
 * 纯函数，JVM 反例见 ReviewBatchTest。
 */
internal object HtmlText {
    private val DECIMAL = Regex("&#(\\d+);")
    private val HEX = Regex("&#x([0-9a-fA-F]+);")
    private val TAG = Regex("<[^>]*>")

    /**
     * 还原实体：数字（十进制、十六进制）、&nbsp; &lt; &gt; &quot; &apos;，最后才是 &amp;。
     * 顺序是要紧的——「&amp;lt;」是用户写的字面「&lt;」，先解 &amp; 会把它错变成「<」。
     */
    fun decodeEntities(s: String): String = s
        .replace(DECIMAL) { m -> m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value }
        .replace(HEX) { m -> m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value }
        .replace("&nbsp;", " ")
        .replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&amp;", "&")

    /** 剥掉所有标签，再 [decodeEntities] */
    fun plain(html: String): String = decodeEntities(TAG.replace(html, ""))
}
