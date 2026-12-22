package io.github.deserthouse.sdgun.feature.messages

import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.core.model.WriteUiPhase
import io.github.deserthouse.sdgun.data.repository.ProfileRepository

/**
 * 批 4R-b（审查报告 §二十七 F04）：私信发送的几个判法。把「核对上一条」和「发送当前草稿」分开——
 * 此前上一条结果未知时，点「发送」先弹核对框，核对框的「已核对，重发」发的是**上一条**的文本；
 * 发送成功又不问是哪一条就把输入框清掉，期间新打的字一起没了。纯函数，JVM 可测。
 */
object MessageSend {

    /** 发送键按下时发不发：只在提交中拦。上一条待核对不拦——新草稿是新的一条，照发；上一条的核对另行处理 */
    fun canSend(phase: WriteUiPhase): Boolean = phase != WriteUiPhase.Pending

    /**
     * 发送成功之后要不要清输入框：只清与那一次提交同一修订的输入。
     * [confirmedText] = 站方确认发出去的那一条的文本（没有确认的就传 null）；[currentText] = 输入框里现在的字。
     */
    fun shouldClearInput(confirmedText: String?, currentText: String): Boolean =
        confirmedText != null && confirmedText == currentText

    /** 核对栏的一句话：写明是上一条、带它的短预览。[pending] = 结果未知的那一条的文本，没有就不写 */
    fun verifyMessage(pending: String?): String? = pending?.let { "上一条「${preview(it)}」没确定发出去没有" }

    fun preview(text: String, max: Int = 16): String {
        val one = text.replace(Regex("\\s+"), " ").trim()
        return if (one.length <= max) one else one.take(max) + "…"
    }
}

/**
 * 批 4R-b（审查报告 §二十七 F06 后半）：会话页的翻页。此前「加载更多」只往行列表里追加，气泡是旧列表的快照，
 * 追加进去的行永远画不出来。更早的一页接在列表**前面**（接口第 1 页是最新的、列表里最早的在上），
 * 按消息编号去重、保序。纯函数，JVM 可测。
 */
object ConversationPages {

    /**
     * 把更早的一页 [older] 接到 [rows] 前面：已有的是不接的（按编号认），其余保持它原来的先后。
     * 返回接进去的条数；0 = 这一页都是重复的，到底了。
     */
    fun prepend(rows: MutableList<ProfileRepository.MessageRow>, older: List<ProfileRepository.MessageRow>): Int {
        val seen = rows.map { it.mid }.toHashSet()
        val fresh = ArrayList<ProfileRepository.MessageRow>(older.size)
        val inPage = HashSet<String>()
        for (r in older) {
            if (r.mid in seen || r.mid in inPage) continue
            inPage.add(r.mid)
            fresh.add(r)
        }
        rows.addAll(0, fresh)
        return fresh.size
    }

    /**
     * 这次取回来之后还有没有更多：照官方 DataPage 的判法——这一页不空就当还有；
     * 取回来却一个新行都没接进去（站方又给了同一页）算到底，免得一直按一直取同一页
     */
    fun hasMore(fetched: Int, added: Int): Boolean = fetched > 0 && added > 0
}

/** 把「读这一页的状态」（不带数据）配上现算的数据：是 Data 就换成带数据的，其余原样（空 / 失败 / 要登录 / 加载中） */
fun <T> UiState<Unit>.withData(data: T): UiState<T> {
    when (this) {
        is UiState.Data<*> -> return UiState.Data(data)
        is UiState.Empty -> return this
        is UiState.RetryableError -> return this
        UiState.AuthRequired -> return UiState.AuthRequired
        else -> return UiState.InitialLoading
    }
}
