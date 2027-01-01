package io.github.deserthouse.sdgun.feature.thread

/**
 * 「举报」点下去看到的那几句（批 F，2027-01-01；独立复审 R2-06）。
 *
 * 原来是把站方的举报页（mag1 …/User/userReportView?type=14&type_value=…）交给系统浏览器：那个地址不在站内名单里，
 * 浏览器里也没有论坛的登录，举报走不通。2027-01-01 以游客身份取了一次这个地址，站方回的是
 * `{"success":false,"msg":"template not exists: …/mag/user/view/v1/_user/report.html"}`——页面在站方那边就不存在，
 * 在哪儿打开都一样。所以不再跳出应用，改成应用里一句如实说明。
 * 文字只写在这一处：界面、JVM 锁、上机检查共用。
 */
internal const val REPORT_NOTE_TITLE = "举报"
internal const val REPORT_NOTE_TEXT =
    "站方的举报页面现在打不开，本应用里做不了举报。要举报这个帖子，请在论坛网页版或官方 App 里操作。"
internal const val REPORT_NOTE_OK = "知道了"
