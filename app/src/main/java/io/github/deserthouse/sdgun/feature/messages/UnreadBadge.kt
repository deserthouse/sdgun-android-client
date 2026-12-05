package io.github.deserthouse.sdgun.feature.messages

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A-09：底栏「消息」上的未读。未读的状态所有者——四个一级页共用同一份，页面切换不丢。
 *
 * 约定：
 * - 游客（没有 token）不请求、不显示；
 * - 取失败保持上次的值（「取不到」不等于「没有未读」）；鉴权失效（登录已过期）清掉；
 * - 退出登录 / 换号：立即清掉，再按新的登录态重取；
 * - 同一时刻只发一个请求；在途时又有刷新请求，完成后再补一次；
 * - 两次刷新的间隔不短于 [MIN_GAP_MS]（页面来回切不会连着发），回到前台、刚登录时不受间隔限制。
 *
 * 取数函数注入：真是 [ProfileRepository.fetchUnread]，合成模式直接给夹具。JVM 可测（见 CommonFeaturesTest）。
 */
class UnreadOwner(
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.currentTimeMillis() },
    // 取数函数放在最后：调用处用尾随 lambda 传它（放在 clock 前面的话，尾随 lambda 会绑到 clock 上）
    private val loader: suspend (token: String) -> ProfileRepository.PrivateResult<ProfileRepository.Unread>,
) {
    /** 当前未读；null = 不知道（游客、还没取到、登录已过期）→ 不显示 */
    var value by mutableStateOf<ProfileRepository.Unread?>(null)
        private set

    private var token: String = ""
    private var job: Job? = null
    private var pending = false
    private var lastDoneAt = 0L

    /** 登录态变了（登录、退出、换号）。返回是否真的变了；同一个 token 反复调用没有副作用 */
    fun onSession(token: String): Boolean {
        if (token == this.token) return false
        this.token = token
        job?.cancel()
        job = null
        pending = false
        value = null
        lastDoneAt = 0L
        if (token.isNotBlank()) refresh(force = true)
        return true
    }

    /** 刷新一次。[force] 为 true 时不看间隔 */
    fun refresh(force: Boolean = false) {
        val t = token
        if (t.isBlank()) return
        if (job?.isActive == true) {
            pending = true
            return
        }
        if (!force && clock() - lastDoneAt < MIN_GAP_MS) return
        job = scope.launch {
            // 请求期间换了号：这次的结果作废
            val mine = t
            when (val r = loader(t)) {
                is ProfileRepository.PrivateResult.Ok -> if (mine == token) value = r.value
                ProfileRepository.PrivateResult.AuthExpired -> if (mine == token) value = null
                ProfileRepository.PrivateResult.Failed -> {}   // 保持上次的值
            }
            lastDoneAt = clock()
            job = null
            if (pending) {
                pending = false
                refresh(force = true)
            }
        }
    }

    companion object {
        /** 两次刷新的最短间隔 */
        const val MIN_GAP_MS = 10_000L

        /** 应用在前台时多久自动刷新一次 */
        const val PERIOD_MS = 3 * 60_000L
    }
}

/** 角标上的字：1 ~ 99 写数字，再大写「99+」，0 不显示 */
fun badgeText(count: Int): String = when {
    count <= 0 -> ""
    count > 99 -> "99+"
    else -> count.toString()
}
