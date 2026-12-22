package io.github.deserthouse.sdgun.feature.thread

import org.json.JSONArray
import org.json.JSONObject

/**
 * A-12（批 A1b）：发帖正文的组装与表情代码。纯函数，JVM 可测。
 * 依据是官方 APK 的 ThreadPostActivity.toThreadContent / toPost 与 TextFaceUtil（2026-12-05 反编译核对）。
 */
object PostContent {

    private val LINK = Regex("(?is)(?<!')(http[s]{0,1}://[a-zA-Z0-9.\\-]+(:\\d+)?(/[a-zA-Z0-9.\\-~!@#\$%^&*+?:_/=<>]*)?)")

    /**
     * 官方 WebObj.webAddALabel：把裸链接包成 `[url=链接]链接[/url]`（前面紧挨着单引号的不算）。
     * 官方是对整段 JSON 块做的，所以正文里的链接在发出去的 content 里就是这个样子。
     */
    fun webAddALabel(text: String?): String {
        if (text == null) return ""
        return LINK.replace(text, "[url=$1]$1[/url]")
    }

    /** 一段待发的内容：文字、已换到附件编号的图片、视频（video_aid 与封面 pic_aid） */
    data class Draft(val text: String, val imageAids: List<String> = emptyList(), val videos: List<Pair<String, String>> = emptyList()) {
        val isEmpty: Boolean get() = text.isBlank() && imageAids.isEmpty() && videos.isEmpty()
    }

    /**
     * 官方 toThreadContent 同构：一段文字一个块（没写文字就没有这个块）；每张图各占一个块；
     * 每段视频一个块。以前安卓版本把已上传的图写成一行文字「[附件] 文件名 地址」拼在正文后面——那不是这个站认识的格式。
     */
    fun blocks(draft: Draft): String {
        val arr = JSONArray()
        if (draft.text.isNotBlank()) {
            arr.put(JSONObject().put("type", "text").put("content", draft.text.trim()))
        }
        for (aid in draft.imageAids) {
            arr.put(JSONObject().put("type", "imgurl").put("list", JSONArray().put(aid)))
        }
        for ((videoAid, picAid) in draft.videos) {
            arr.put(
                JSONObject().put("type", "video")
                    .put("list", JSONArray().put(JSONObject().put("video_aid", videoAid).put("pic_aid", picAid))),
            )
        }
        return arr.toString()
    }

    /** 发到 threadAdd 的 content：块的 JSON，外面再过一遍链接包装（官方就是对这个整串做的） */
    fun threadBody(draft: Draft): String = webAddALabel(blocks(draft))

    /**
     * 回复（replyAdd）的 content：纯文字，表情是 `{:名字:}` 代码；不做链接包装
     * （官方 CommonCommentActivity 直接发输入框里的原文）。只回了一张图、没写字时空着。
     */
    fun replyText(text: String): String = text.trim()

    /** replyAdd 的 image 参数：附件编号用逗号连起来（官方 PicUploadLayout.getPicAids） */
    fun aidsParam(aids: List<String>): String = aids.filter { it.isNotBlank() }.joinToString(",")

    /**
     * replyAdd 的表单（官方 CommonCommentActivity 的回调 → FroumFriendsDataView，2026-12-05 反编译核对）：
     * tid、reply_id（引用的楼层，没有就空）、circle_id = 帖子所在板块的 fid、content（纯文字）、
     * image = 图片编号逗号串；带视频时 video = video_aid、image 改放封面的编号；@ 了人才带 users。
     * 没有 auth（那是同盾参数，本站没配）。
     */
    fun replyParams(
        tid: Long, replyId: Long?, fid: Long, text: String,
        imageAids: List<String> = emptyList(),
        video: Pair<String, String>? = null,
        userIds: List<Long> = emptyList(),
    ): Map<String, String> {
        val m = linkedMapOf(
            "tid" to tid.toString(),
            "reply_id" to (replyId?.toString() ?: ""),
            "circle_id" to fid.toString(),
            "content" to replyText(text),
            "image" to aidsParam(imageAids),
        )
        if (video != null) {
            m["video"] = video.first
            m["image"] = video.second
        }
        if (userIds.any { it > 0 }) m["users"] = usersParam(userIds)
        return m
    }

    /**
     * 回复里图片和视频只能选一种（官方的回复只有一个媒体位：image 参数带视频时放的是封面的编号）。
     * 返回不能发的原因；可以发 = null。
     */
    fun replyMediaIssue(tasks: List<UploadTaskItem>): String? =
        if (tasks.any { it.kind == UploadKind.VIDEO } && tasks.any { it.kind == UploadKind.IMAGE }) {
            "一条回复里图片和视频只能选一种，请移掉其中一类"
        } else null

    /** threadAdd 的 users 参数：@ 到的用户编号，逗号分隔、末尾也带一个逗号（官方 checkUser 的拼法） */
    fun usersParam(uids: List<Long>): String {
        val kept = uids.filter { it > 0 }
        return if (kept.isEmpty()) "" else kept.joinToString(",", postfix = ",")
    }

    /**
     * 批 4R-b（审查报告 §二十七 F03）：正文里还留着的 @ 才算数。@ 选了人之后名单是另记的一份，用户把正文里的
     * 「@名字」删掉了名单里还有他，发出去的 users 里也还有他。这里按正文过滤：正文里没有「@名字」的不进名单；
     * 同一个人只算一次，先后照选的顺序。只认选过的（手敲的「@名字」不自动绑人）。
     * 局限：只按「@+名字」这一串找，名字恰好是另一个名字开头的那种分不开。
     */
    fun liveMentions(text: String, mentions: List<Pair<Long, String>>): List<Pair<Long, String>> =
        mentions.filter { (uid, name) -> uid > 0 && name.isNotBlank() && text.contains("@$name") }
            .distinctBy { it.first }
}

/**
 * 论坛表情。发出去的是代码 `{:名字:}`，站方渲染成 `mag1.sdgun.net/public/emotion/face_*.png` 的小图。
 * 两套：常用的 18 个（名字直接对应拼音文件名）和内置的 92 个（按顺序编号，第 i 个是 face_00(i+1)，
 * 最后一个「干杯」跳到 face_093）——与官方 App 自带的图片资源编号一致，2026-12-05 抽了 9 个对着真实图片核过。
 */
object Smilies {
    const val BASE = "https://mag1.sdgun.net/public/emotion/"

    /** 常用 18 个：名字 → 文件名（官方 faceRecommendMap） */
    val COMMON: List<Pair<String, String>> = listOf(
        "嘿哈" to "face_heiha", "捂脸" to "face_wulian", "机智" to "face_jizhi", "皱眉" to "face_zhoumei",
        "吃瓜" to "face_chigua", "加油" to "face_jiayou", "天呐" to "face_tianna", "Umm" to "face_umm",
        "社会人" to "face_shehuiren", "旺柴" to "face_wangchai", "好的" to "face_ok", "哇" to "face_wa",
        "翻白眼" to "face_fanbaiyan", "666" to "face_666", "让我看看" to "face_kankan", "叹气" to "face_tanqi",
        "苦涩" to "face_kuse", "裂开" to "face_liekai",
    )

    /** 内置 92 个（官方 TextFaceUtil.facenames，顺序不能动） */
    val BUILT_IN: List<String> = listOf(
        "爱你", "奸笑", "鼓掌", "沮丧", "拜拜", "悲伤", "调皮", "鄙视", "闭嘴", "恶心",
        "馋嘴", "抱抱", "吃惊", "打哈欠", "打脸", "惊讶", "打头", "憨笑", "害羞", "汗",
        "口罩", "微笑", "糗", "哼", "色", "挤眼", "可爱", "可怜", "得意", "困",
        "懒得理你", "大哭", "暴怒", "怒骂", "钱", "亲亲", "傻眼", "生病", "失望", "糗大了",
        "睡着了", "思考", "太开心", "偷笑", "吐", "抠鼻孔", "委屈", "笑哭", "大笑", "嘘",
        "阴险", "疑问", "右哼哼", "左哼哼", "晕", "抓狂", "男孩儿", "女孩儿", "围观", "奥特曼",
        "狗狗", "喵", "神兽", "兔子", "熊猫", "猪头", "不要", "赞", "哈哈", "来啊",
        "OK", "弱", "握手", "耶", "牛", "作揖", "防毒面具", "肥皂", "旅行", "炸弹",
        "玫瑰", "礼品", "蛋糕", "给力", "囧", "萌", "神马", "V5", "双喜", "毛线",
        "飞机", "干杯",
    )

    private val commonFiles = COMMON.toMap()
    private val builtInIndex = BUILT_IN.withIndex().associate { it.value to it.index }

    private val CODE = Regex("\\{:([^:{}]+):\\}")

    fun code(name: String): String = "{:$name:}"

    /** 内置表情的图片文件名：第 i 个（从 0 数）是 face_00(i+1)；i ≥ 91 时跳过一个号 */
    fun builtInFile(i: Int): String {
        val n = if (i >= 91) i + 2 else i + 1
        return (if (n < 10) "face_00$n" else "face_0$n") + ".png"
    }

    /** 表情的图片地址；两套里都没有这个名字 = null */
    fun url(name: String): String? {
        commonFiles[name]?.let { return BASE + it + ".png" }
        val i = builtInIndex[name] ?: return null
        return BASE + builtInFile(i)
    }

    /**
     * 带表情代码的文字 → 内容块（给编辑器的预览用）：认识的代码变成表情块，其余是文字块；
     * 不认识的代码（两套里都没有的名字）照原样当文字。
     */
    fun previewBlocks(text: String, keyPrefix: String): List<ContentBlock> {
        val out = mutableListOf<ContentBlock>()
        val buf = StringBuilder()
        var last = 0
        var n = 0
        fun flush() {
            if (buf.isNotEmpty()) out += ContentBlock.Text("$keyPrefix${n++}", buf.toString())
            buf.setLength(0)
        }
        for (m in CODE.findAll(text)) {
            val u = url(m.groupValues[1]) ?: continue         // 不认识的代码：留在文字里
            buf.append(text, last, m.range.first)
            flush()
            out += ContentBlock.Emotion("$keyPrefix${n++}", u)
            last = m.range.last + 1
        }
        buf.append(text, last, text.length)
        flush()
        return out
    }

    /** 文字里有几个认识的表情代码 */
    fun count(text: String): Int = CODE.findAll(text).count { url(it.groupValues[1]) != null }
}
