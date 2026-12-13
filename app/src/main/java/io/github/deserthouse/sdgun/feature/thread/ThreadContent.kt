package io.github.deserthouse.sdgun.feature.thread

/**
 * 帖子内容块（A70-04/R-A5 + AF29-04 媒体模型）：正文按文档序拆成
 * 文本/图/视频/附件/链接交错块，稳定 key=`<pid>_t<n>/<i<n>>/<v/a/l<n>>`。
 */
sealed interface ContentBlock {
    val key: String

    data class Text(override val key: String, val text: String) : ContentBlock
    data class Image(override val key: String, val url: String) : ContentBlock

    /** AF29-04（A1-1）：视频块——真实可点击外开（原生播放器=另立任务） */
    data class Video(override val key: String, val url: String) : ContentBlock

    /** AF29-04：附件块（<a href> 媒体文件/非论坛内链）——下载/外开意图 */
    data class Attachment(override val key: String, val url: String, val name: String) : ContentBlock

    /** AF29-04：正文内链接——保留 URL 语义（净化不再丢任务） */
    data class Link(override val key: String, val url: String, val text: String) : ContentBlock

    /**
     * A0-5（2026-11-30 用户真机打回）：正文里的表情图（`/smiley`、`/emotion/` 的小图）。
     * 此前被当成「非图片」直接丢掉——同一个帖子浏览器里四个表情、安卓一个都没有。现在是独立块，
     * 渲染时和前后文字合成一段、行内显示（见 [groupInlineBlocks] 与 ThreadCards 的 RichParagraph）。
     */
    data class Emotion(override val key: String, val url: String) : ContentBlock
}

private val IMG_TAG = Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE)
private val ANY_TAG = Regex("<[^>]+>")
private val A_TAG = Regex(
    "<a\\b[^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)
private val VIDEO_TAG = Regex("<video\\b[^>]*>(.*?)</video>|<video\\b[^>]*/>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val SRC_ATTR = Regex("(?:data-original|data-src|src)\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
private val MEDIA_EXT = Regex("\\.(zip|rar|7z|pdf|mp3|mp4|apk|docx?|xlsx?)(([?#]).*)?$", RegexOption.IGNORE_CASE)

/** 图源属性优先序：懒加载真图 data-original > Discuz file > 普通 src（2026-10-22 实测定案） */
private val IMG_ATTRS = listOf("data-original", "file", "src")

/**
 * A-4（AD04）：图片地址的安全形态。明文地址在**已验证支持 HTTPS** 的主机上统一升级协议——端口、路径和参数都保留；
 * 别的主机的明文地址原样返回（继续被系统的明文限制拦住，不替没验证过的主机做主）。非 http:// 开头的原样返回。
 * 规则本体在 `core.image`（2026-11-30 起头像、板块图标、封面也走它），这里留个入口给既有的调用与 JVM 回归。
 * 纯函数，JVM 可测。
 */
fun resolveImageUrl(raw: String): String = io.github.deserthouse.sdgun.core.image.resolveSecureImageUrl(raw)

private val IMAGE_PROCESS_QUERY = Regex("^(imageView2?|imageMogr2?)(/.*)?$", RegexOption.IGNORE_CASE)

/**
 * A-4（AD05）：原图地址。站方图床用七牛风格的参数出压缩图（例：`…/a.jpg?imageView2/3/w/600/q/75`，600 像素宽），
 * 去掉以 imageView2 开头的那一段查询串就是原图；其余查询参数保留。没有压缩参数的原样返回。纯函数，JVM 可测。
 */
fun originalImageUrl(url: String): String {
    val q = url.indexOf('?')
    if (q < 0) return url
    val kept = url.substring(q + 1).split('&').filter { it.isNotEmpty() && !IMAGE_PROCESS_QUERY.containsMatchIn(it) }
    return if (kept.isEmpty()) url.substring(0, q) else url.substring(0, q + 1) + kept.joinToString("&")
}

/** 实体解码。实现只有一份（数据层的 HtmlText，板块标题、「我的回复」摘要也走它）：数字（含十六进制）+ 常用的几个，&amp; 最后解 */
internal fun decodeEntities(s: String): String =
    io.github.deserthouse.sdgun.data.repository.HtmlText.decodeEntities(s)

/**
 * HTML 片段 → 一段纯文字（[pushText] 和引用块的摘要共用，两处的空白规则因此一致）：
 * `<br>` 是换行、`</p>` 是空一行、其余标签剥掉、实体还原；换行前的空白去掉、三个以上的换行收成两个、两头修掉。
 * 2026-12-10 之前它是 [pushText] 里的内联代码，引用块没用上——引用里「&nbsp;&nbsp;」「<br>」原样显示（已知问题 4）。
 */
internal fun cleanText(raw: String): String = decodeEntities(
    raw.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("</p\\s*>", RegexOption.IGNORE_CASE), "\n\n")
        .let { ANY_TAG.replace(it, "") },
).replace(Regex("[ \\t\\x0C\\r]+\\n"), "\n")
    .replace(Regex("\\n{3,}"), "\n\n")
    .trim()

/** 统一文档序标记：img/video/a 三类一并按 start 排序推进（AF29-04 混排语义） */
private data class Mark(val start: Int, val end: Int, val kind: String, val payload: String?, val label: String = "")

/** 一段文字的开头是不是换行标签（前面可以有空格） */
private val LEADING_BREAK = Regex("^\\s*(?:<br\\s*/?>|</p\\s*>)", RegexOption.IGNORE_CASE)

/**
 * content HTML → 块流（A70-04 + AF29-04）：
 * - `<img>` → Image（data-original > file > src）；表情图（/smiley、/emotion/）→ Emotion
 * - `<video>`（src/data-src）→ Video（真实可点击外开，原生播放=另立任务）
 * - `<a href>`：论坛主机上带文件后缀的 → Attachment（文件名取链接文本）；其余（论坛内链、外站链接、外站的文件链接）→ Link
 *   （URL 语义保留；外站的按外链分流）
 * - 其余文本按 <br>/<p> 断段、剥标签、实体解码，空白段丢弃
 * - 紧跟在文字 / 表情图后面的换行留着（表情后面另起一行）；前面是图片、视频、链接这些独占一行的块就不用
 */
fun parseContentBlocks(pid: Long, html: String): List<ContentBlock> {
    val out = mutableListOf<ContentBlock>()
    var n = 0

    fun pushText(raw: String) {
        var body = cleanText(raw)
        // B0-2（V2）：站方按 UA 探测输出的视频回退文案是零信息噪声，滤除
        // （B0-2 余项 2026-11-02 兑现：游客真读实采 <video class=mag-video><source src>
        // 形态——SRC_ATTR 匹配区含 source 子元素，机制已覆盖，QSmallItemsTest.V1 锁定）
        if (body.contains("您的设备不支持视频标签")) {
            body = body.replace("您的设备不支持视频标签。", "")
                .replace("您的设备不支持视频标签", "")
                .trim()
        }
        // 文字 / 表情图和后面的文字排在同一行（见 groupInlineBlocks），中间的换行标签要留成换行；
        // 否则「表情 + <br> + 下一行」会被拼成一行（2026-12-05 上机在私信里看到）。
        // 图片、视频本来就各占一行，它们后面的换行不留——<img><br><img> 之间不该多出一个空行
        if (body.isNotEmpty() && LEADING_BREAK.containsMatchIn(raw) &&
            out.lastOrNull().let { it is ContentBlock.Text || it is ContentBlock.Emotion }
        ) {
            body = "\n" + body
        }
        if (body.isNotEmpty()) {
            out += ContentBlock.Text("${pid}_t${n++}", body)
        }
    }

    val marks = mutableListOf<Mark>()
    for (m in IMG_TAG.findAll(html)) {
        marks += Mark(
            m.range.first, m.range.last + 1, "img",
            IMG_ATTRS.firstNotNullOfOrNull { attr ->
                Regex("$attr\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                    .find(m.value)?.groupValues?.get(1)
            },
        )
    }
    for (vm in VIDEO_TAG.findAll(html)) {
        val vsrc = SRC_ATTR.find(vm.value)?.groupValues?.get(1)
        if (vsrc != null && vsrc.startsWith("http")) {
            marks += Mark(vm.range.first, vm.range.last + 1, "video", vsrc)
        }
    }
    for (am in A_TAG.findAll(html)) {
        val href = am.groupValues[1]
        if (!href.startsWith("http")) continue
        val label = decodeEntities(ANY_TAG.replace(am.groupValues[2], "")).trim()
        val isMedia = MEDIA_EXT.containsMatchIn(href)
        // R1/S04（A31）：论坛内链不再剥成纯文本——保留 Link 块（openLink 按 UrlRules 分流：
        // 域内进壳内浏览/原生路由），点击不丢目标
        // 2026-12-12（独立复审 R7-13）：附件块只给论坛这一族主机上的地址（UrlRules.isForumHost，按主机名判）。
        // 原来只要有文件后缀就是附件块、不看主机——有人在帖子里放一条外站的 .apk 链接、文字写成「官方更新包」，
        // 也画成「附件：官方更新包」，一点就交给系统下载器开始下载：不显示地址、不用确认，比普通外链还省事。
        // 外站的文件链接现在按普通外链走（点开先显示地址，确认之后交给系统）
        val isAttachment = isMedia && io.github.deserthouse.sdgun.web.UrlRules.isForumHost(href)
        marks += if (isAttachment) {
            Mark(am.range.first, am.range.last + 1, "attach", href, label.ifBlank { href.substringAfterLast('/') })
        } else {
            Mark(am.range.first, am.range.last + 1, "link", href, label.ifBlank { href })
        }
    }
    marks.sortBy { it.start }
    // 嵌套优先级：<a> 包 <img>/<video> 时弃 a 保媒体（图片本体是内容，链接语义交给查看器）
    val mediaMarks = marks.filter { it.kind == "img" || it.kind == "video" }
    if (mediaMarks.isNotEmpty()) {
        marks.removeAll { mk ->
            (mk.kind == "link" || mk.kind == "attach") &&
                mediaMarks.any { it.start >= mk.start && it.end <= mk.end }
        }
    }

    var last = 0
    for (mk in marks) {
        if (mk.start < last) continue // 嵌套（a 包 img 等）：外层已消费区间内跳过
        pushText(html.substring(last, mk.start))
        last = mk.end
        when (mk.kind) {
            "img" -> {
                val src = mk.payload
                val isEmotion = src != null && (
                    src.contains("/smiley", ignoreCase = true) ||
                        src.contains("/emotion/", ignoreCase = true)
                    )
                when {
                    src == null -> {}
                    isEmotion -> out += ContentBlock.Emotion("${pid}_e${n++}", emotionUrl(src))
                    src.startsWith("http") ->
                        // A-4（AD04）：老帖的明文图片地址，在已验证支持 HTTPS 的主机上升级协议（否则被系统的明文限制拦截，显示加载失败）
                        out += ContentBlock.Image("${pid}_i${n++}", resolveImageUrl(src))
                    else -> {}
                }
            }
            "video" -> out += ContentBlock.Video("${pid}_v${n++}", mk.payload ?: continue)
            "attach" -> out += ContentBlock.Attachment("${pid}_a${n++}", mk.payload ?: continue, mk.label)
            "link" -> out += ContentBlock.Link("${pid}_l${n++}", mk.payload ?: continue, mk.label)
        }
    }
    pushText(html.substring(last))
    return out
}

/**
 * 表情图地址：绝对地址按安全形态规范化；相对路径（`/static/image/smiley/…`、`data/attachment/…`）挂在论坛站点域名下。
 * 纯函数，JVM 可测。
 */
fun emotionUrl(src: String): String {
    val t = src.trim()
    val full = when {
        t.startsWith("//") -> "https:$t"
        t.startsWith("/") -> "https://bbs.sdgun.com.cn$t"
        !t.startsWith("http", ignoreCase = true) -> "https://bbs.sdgun.com.cn/$t"
        else -> t
    }
    return resolveImageUrl(full)
}

/**
 * 把块流按渲染单位分组：连续的 文字 / 表情 合成一组（一个段落里行内排），其余块各自一组。
 * 纯函数，JVM 可测。
 */
fun groupInlineBlocks(blocks: List<ContentBlock>): List<List<ContentBlock>> {
    val out = mutableListOf<List<ContentBlock>>()
    var run = mutableListOf<ContentBlock>()
    fun flush() {
        if (run.isNotEmpty()) {
            out += run
            run = mutableListOf()
        }
    }
    for (b in blocks) {
        if (b is ContentBlock.Text || b is ContentBlock.Emotion) run += b else {
            flush()
            out += listOf(b)
        }
    }
    flush()
    return out
}

/** 该内容块组里的全部图片 URL（查看器图组用，保持文档序） */
fun imageUrls(blocks: List<ContentBlock>): List<String> =
    blocks.filterIsInstance<ContentBlock.Image>().map { it.url }
