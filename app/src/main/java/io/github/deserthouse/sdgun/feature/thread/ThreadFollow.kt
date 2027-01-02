package io.github.deserthouse.sdgun.feature.thread

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import io.github.deserthouse.sdgun.core.model.MutationState
import io.github.deserthouse.sdgun.core.mutation.MutationKind
import io.github.deserthouse.sdgun.core.mutation.MutationGateway
import io.github.deserthouse.sdgun.core.mutation.MutationRequest
import io.github.deserthouse.sdgun.core.mutation.MutationRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 帖子页主楼作者行上的关注（批 6 ②，审查报告 §四十二）。
 *
 * 事实（2027-01-02）：帖子接口（threadView）里没有作者的关注状态；关注状态 = `getUserInfo`（POST id = 作者）回答里的
 * `relation_status`（1 = 已关注；没有这个键 = 未知）——个人页（Q2）读的就是它。写 = `FOLLOW_ADD` / `FOLLOW_REMOVE`，与个人页同一份请求。
 *
 * 画不画：登录了、作者不是本人、状态读到了，三样都成立才画（个人页的规矩：未知不画、不猜）。
 * 结果未知：字不变、相位「待核对」，点了出对话框，核对 = 重新读一次以站方为准，**不重发**（与加入板块同一口径）。
 */
sealed class FollowWrite {
    data object Idle : FollowWrite()
    data object Submitting : FollowWrite()
    data class Rejected(val reason: String) : FollowWrite()
    data object Verify : FollowWrite()
}

object ThreadFollowLogic {
    const val FOLLOW_LABEL = "关注"
    const val FOLLOWING_LABEL = "取消关注"
    const val PENDING_LABEL = "…"
    const val VERIFY_LABEL = "待核对"
    const val VERIFY_TITLE = "结果待确认"
    const val VERIFY_TEXT = "上一次关注请求站方没有明确答复。重新读一次以站方说的为准。"
    const val VERIFY_CONFIRM = "重新取一次"

    enum class Tap { TOGGLE, VERIFY, NONE }

    /** 要不要读这位作者的关注状态：登录了、有作者编号、作者不是本人 */
    fun shouldRead(loggedIn: Boolean, authorId: Long, myUid: Long): Boolean =
        loggedIn && authorId > 0 && authorId != myUid

    /** 按钮画不画（三样都成立） */
    fun shows(loggedIn: Boolean, authorId: Long, myUid: Long, state: FollowState?): Boolean =
        shouldRead(loggedIn, authorId, myUid) && state != null

    /** 点一下做什么：在途不响应；待核对 = 出对话框；其余 = 按当前态翻转 */
    fun tap(write: FollowWrite): Tap = when (write) {
        FollowWrite.Submitting -> Tap.NONE
        FollowWrite.Verify -> Tap.VERIFY
        else -> Tap.TOGGLE
    }

    /** 按钮上的字：在途「…」、待核对「待核对」；其余看关注没有 */
    fun label(state: FollowState?, write: FollowWrite): String = when (write) {
        FollowWrite.Submitting -> PENDING_LABEL
        FollowWrite.Verify -> VERIFY_LABEL
        else -> if (state?.following == true) FOLLOWING_LABEL else FOLLOW_LABEL
    }

    /** 主楼作者行下面那一行里关注的那一句（纯函数）：在途 / 失败（带着站方的话）/ 待核对；平时不写 */
    fun statusText(write: FollowWrite): String? = when (write) {
        FollowWrite.Submitting -> "关注中…"
        is FollowWrite.Rejected -> "关注失败，请再试一次" + write.reason.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()
        FollowWrite.Verify -> "关注结果待核对"
        FollowWrite.Idle -> null
    }

    /** 请求：关注 = fansAdd user_id；取消 = removeRelation user_id + remove_his=0（jadx UserHomeFragment.attentionToNet，与个人页同一份）。
     *  作者编号无效、没有令牌 = null（不发） */
    fun request(uid: Long, following: Boolean, token: String): MutationRequest? {
        if (uid <= 0 || token.isBlank()) return null
        val (kind, params) = if (following) {
            MutationKind.FOLLOW_REMOVE to mapOf("user_id" to "$uid", "remove_his" to "0")
        } else {
            MutationKind.FOLLOW_ADD to mapOf("user_id" to "$uid")
        }
        return MutationRequest(kind, params, token)
    }

    /** 一次写落定之后的样子：[following] = 现在算不算关注了（null = 不变），[write] = 相位，[reread] = 要不要重读 */
    data class After(val following: Boolean?, val write: FollowWrite, val reread: Boolean)

    fun after(wasFollowing: Boolean, state: MutationState): After = when (state) {
        is MutationState.Confirmed -> After(following = !wasFollowing, write = FollowWrite.Idle, reread = false)
        // 驳回：字回到原来的样子，原因写在状态行；再点一次是重发
        is MutationState.Rejected -> After(following = wasFollowing, write = FollowWrite.Rejected(state.reason), reread = false)
        // 结果未知：字不变、锁住；核对 = 重读（refreshTick），不重发
        is MutationState.OutcomeUnknown -> After(following = wasFollowing, write = FollowWrite.Verify, reread = false)
        // 请求在途时登出 / 换号：这一下作废，回到原来的样子
        MutationState.Draft -> After(following = wasFollowing, write = FollowWrite.Idle, reread = false)
        else -> error("in flight: $state")
    }
}

/** 某一位作者的关注状态：[following] = 现在算不算关注了 */
data class FollowState(val following: Boolean)

/** 交给界面画的一个作者的关注（主楼作者行右端的按钮） */
data class FollowControl(
    val following: Boolean,
    val write: FollowWrite,
    val onToggle: () -> Unit,
    val onVerify: () -> Unit,
)

/**
 * 关注的状态与写，按作者编号存，导航图之外持有：进作者页再回来、换页签再回来按钮还在、相位不丢；换号 / 登出清空。
 * 读到的（站方说的）与本地覆盖（乐观与确认是同一种）分开存：屏上看覆盖、没有覆盖看站方的。
 * 每落定一次写推进一代（[gen]）；一趟读开跑时记下这一代，回来只处理这一代之前落定的——在途的那一趟读回来的是旧数据时，
 * 不会把之后才落定的覆盖冲掉（与 BoardJoinStore 同一种结构）。
 * [fakeMemory]：调试包的合成会话下「站方记得的那一份」——假网关确认了的那一下记在这里，重读时读它（合成会话不碰真接口）。
 */
class ThreadFollowStore(
    private val scope: CoroutineScope,
    private val epochCap: () -> Int = { io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value },
    private val epochCurrent: (Int) -> Boolean = { c ->
        io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.isCurrent(c)
    },
) {
    /** 读到的：站方说关注没关注 */
    private val server = mutableStateMapOf<Long, Boolean>()
    /** 本地的覆盖：乐观的那一下与确认了的那一下 */
    private val overrides = mutableStateMapOf<Long, Boolean>()
    private val writes = mutableStateMapOf<Long, FollowWrite>()
    private val settledAt = HashMap<Long, Int>()
    private val fakeMemory = mutableStateMapOf<Long, Boolean>()
    private val fakeTracked = HashSet<Long>()
    var gen by mutableIntStateOf(0)
        private set

    /** 这一位作者的状态读到了没有 */
    fun known(uid: Long): Boolean = overrides.containsKey(uid) || server.containsKey(uid)

    fun state(uid: Long): FollowState? = (overrides[uid] ?: server[uid])?.let { FollowState(it) }

    fun write(uid: Long): FollowWrite = writes[uid] ?: FollowWrite.Idle

    /** 一趟读回来了：[following] 为 null = 没读到，什么都不动；读到了就当作站方的真值——这一趟开跑（[forGen]）之前落定的
     *  覆盖、驳回、待核对都撤掉；在途的、这一趟开跑之后才落定的照旧留着 */
    fun settleRead(uid: Long, following: Boolean?, forGen: Int) {
        if (following == null) return
        server[uid] = following
        val at = settledAt[uid] ?: return
        if (at > forGen) return
        overrides.remove(uid)
        writes.remove(uid)
        settledAt.remove(uid)
    }

    /**
     * 点一下关注 / 取消关注。返回 false = 什么都没发（在途、待核对、请求拼不出来）。先换样子再发；令牌是空的由调用方拦下去登录。
     * [rememberFake]：假服务模式下置真——确认了的那一下记进 [fakeMemory]
     */
    fun toggle(uid: Long, token: String, gateway: MutationGateway, rememberFake: Boolean = false): Boolean {
        if (ThreadFollowLogic.tap(write(uid)) != ThreadFollowLogic.Tap.TOGGLE) return false
        val was = state(uid)?.following ?: return false
        val request = ThreadFollowLogic.request(uid, was, token) ?: return false
        overrides[uid] = !was
        writes[uid] = FollowWrite.Submitting
        settledAt.remove(uid)
        if (rememberFake) fakeTracked.add(uid)
        val cap = epochCap()
        scope.launch {
            apply(uid, was, MutationRunner.submit(request, gateway, cap, epochCurrent))
        }
        return true
    }

    /** 一次写的结果落定（JVM 直接调它验真值表） */
    internal fun apply(uid: Long, wasFollowing: Boolean, state: MutationState) {
        val a = ThreadFollowLogic.after(wasFollowing, state)
        // 落定的样子与站方上次读到的一样 → 不留覆盖（屏上看站方的）；不一样才留（确认了的新样子）。
        // 驳回 / 未知 / 作废回的是「点之前的样子」——不是撤掉覆盖：站方上次读到的可能是更旧的（关注确认了、还没重读，
        // 这时取消被驳回，撤掉覆盖会退回「没关注」）
        val serverSays = server[uid]
        if (a.following == serverSays) overrides.remove(uid) else overrides[uid] = a.following!!
        if (a.write == FollowWrite.Idle) writes.remove(uid) else writes[uid] = a.write
        gen++
        settledAt[uid] = gen
        // 假服务的那一份：确认 = 做成了（关注与否 = 这一次的目标）；驳回 / 结果未知 / 代际变了 = 没做成（还是原来那样）
        if (fakeTracked.remove(uid)) fakeMemory[uid] = if (state is MutationState.Confirmed) !wasFollowing else wasFollowing
    }

    /** 假服务记得的关注与否（合成会话重读时读它）；没记过 = null */
    fun fakeMemoryOf(uid: Long): Boolean? = fakeMemory[uid]

    /** 换号 / 登出：关注与否跟着会话变，本地什么都不留 */
    fun reset() {
        server.clear()
        overrides.clear()
        writes.clear()
        settledAt.clear()
        fakeMemory.clear()
        fakeTracked.clear()
    }
}
