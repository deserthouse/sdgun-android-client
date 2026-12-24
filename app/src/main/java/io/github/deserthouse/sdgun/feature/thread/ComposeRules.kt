package io.github.deserthouse.sdgun.feature.thread

import android.content.Context
import io.github.deserthouse.sdgun.data.repository.ThreadRepository

/**
 * 批 V2（审查报告 §三十四 34.4）：全屏写帖与回复面板里「判法」的那几条纯函数，JVM 拿真值表钉（BatchV2ComposeTest）。
 */

/** 「发布」发不了的第一条原因（C3）：按表单从上到下只报一条；null = 可以发 */
internal fun publishBlockReason(
    authed: Boolean,
    title: String,
    /** 版块要求必选分类、还没选 */
    categoryMissing: Boolean,
    /** 正文是空的，也没有可用的附件 */
    bodyEmpty: Boolean,
    /** [uploadBlockedReason] 的结果 */
    uploadIssue: String?,
    circleIdReady: Boolean,
    /** 上一次的结果待确认，还没点「我已核对」 */
    resultUnconfirmed: Boolean,
): String? = when {
    // 游客给可执行下一步——登录（表单内容已自动保存，登录回来恢复）；「去登录」在旁边
    !authed -> "登录后即可发布（当前输入已自动保存）"
    title.isBlank() -> "请填写标题"
    categoryMissing -> CATEGORY_REQUIRED
    bodyEmpty -> "请写点内容，或者加一张图"
    uploadIssue != null -> uploadIssue
    !circleIdReady -> "板块参数还没到，稍等一下再发"
    resultUnconfirmed -> "上一次的结果还没核对——先回板块看看发出去了没有，再点「我已核对」"
    else -> null
}

/** 「发布」按钮上的字（C3）：提交中「发布中…」、没登录「需登录后发布」，其余「发布」 */
internal fun publishLabel(submitting: Boolean, authed: Boolean): String = when {
    submitting -> "发布中…"
    !authed -> "需登录后发布"
    else -> "发布"
}

/** 版块说明折成一行时显示的那一行（C4）：第一个非空行；说明是空的给空串 */
internal fun publishTipsHead(tips: String): String =
    tips.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""

/** 版块说明折起时的那一行（C4）：「版块说明 ·（第一行）」；只有一个段落时它就是全文，不给「展开」 */
internal fun publishTipsLine(tips: String, open: Boolean): Pair<String, Boolean> {
    val full = tips.trim()
    val head = publishTipsHead(full)
    // 第二项 = 要不要给「展开」：只有一个段落时，折起和展开是同一句话
    return (if (open) "版块说明 · $full" else "版块说明 · $head") to (head != full)
}

/** 回复面板打开是不是全高（C7）：阅读字号 ≥ 130%、横屏，或附件 ≥ 3 个 */
internal fun replyStartsFull(fontScale: Float, landscape: Boolean, attachments: Int): Boolean =
    fontScale >= REPLY_FULL_FONT_SCALE || landscape || attachments >= REPLY_FULL_ATTACHMENTS

internal const val REPLY_FULL_FONT_SCALE = 1.3f
internal const val REPLY_FULL_ATTACHMENTS = 3

/** 回复面板半高的时候最高到屏幕的多高（键盘没弹出来时） */
internal const val REPLY_PARTIAL_FRACTION = 0.46f

/** 回复面板首行的字（C7）：回复某一楼或引用时「回复 某人 · 第 n 楼」；没有目标就是「回复」 */
internal fun replyTitle(floors: List<ThreadRepository.Floor>, targetPid: Long?): String {
    if (targetPid == null) return "回复"
    val f = floors.firstOrNull { it.pid == targetPid } ?: return "回复楼层 #$targetPid"
    return "回复 ${f.authorName?.takeIf { it.isNotBlank() } ?: "某人"} · 第 ${f.floor} 楼"
}

/** 某个板块的写帖面板打开过没有（C4）：第一次打开时版块说明是展开的。本机存一份，键 = 板块名 */
internal object PostTipsSeen {
    private const val FILE = "sdgun_post_tips"

    fun hasOpened(context: Context, boardName: String): Boolean = prefs(context).getBoolean(boardName, false)

    fun markOpened(context: Context, boardName: String) {
        prefs(context).edit().putBoolean(boardName, true).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
