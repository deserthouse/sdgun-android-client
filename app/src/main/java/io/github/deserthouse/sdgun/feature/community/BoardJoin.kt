package io.github.deserthouse.sdgun.feature.community

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.deserthouse.sdgun.core.model.MutationState
import io.github.deserthouse.sdgun.core.mutation.MutationGateway
import io.github.deserthouse.sdgun.core.mutation.MutationKind
import io.github.deserthouse.sdgun.core.mutation.MutationRequest
import io.github.deserthouse.sdgun.core.mutation.MutationRunner
import io.github.deserthouse.sdgun.data.repository.BoardRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 批 6 ①（审查报告 §三十九 39.2）：加入 / 退出板块的写状态，一个板块一份。
 *
 * - [Idle]：没在写；
 * - [Submitting]：在途——乐观的样子已经画上了（想加入就先画「已加入」），按钮不能再点；
 * - [Rejected]：站方驳回——乐观的样子撤掉，[target] 留着写那一句「没加入成 / 没退出成」；
 * - [Verify]：结果未知（超时、断网、认不出的应答）——乐观的样子留着、按钮锁住写「待核对」，**不自动重发**；
 *   核对 = 重取一次「我的板块」以站方为准（与关注同一条规矩：先核对才能再做）。
 */
sealed class JoinWrite {
    data object Idle : JoinWrite()
    data object Submitting : JoinWrite()
    data class Rejected(val target: Boolean, val reason: String) : JoinWrite()
    data class Verify(val target: Boolean) : JoinWrite()
}

/** 判法与文案（纯函数，JVM 可测；真值表在 Batch6JoinBoardTest） */
object BoardJoinLogic {
    const val JOIN_LABEL = "+ 加入"
    const val JOINED_LABEL = "已加入"
    const val PENDING_LABEL = "…"
    const val VERIFY_LABEL = "待核对"

    enum class Tap { TOGGLE, VERIFY, NONE }

    /**
     * 加入 / 退出各一个端点，表单只有 circle_id——板块树节点的 id，不是板块编号 fid（「卫星区」fid=153、id=162，
     * 发的是 162）。树里没有这个板块（拿不到编号）= null，不画按钮。
     */
    fun request(join: Boolean, circleId: Long, token: String): MutationRequest? {
        if (circleId <= 0) return null
        val kind = if (join) MutationKind.BOARD_JOIN else MutationKind.BOARD_LEAVE
        return MutationRequest(kind, mapOf("circle_id" to "$circleId"), token)
    }

    /** 点一下按钮该做什么：在途 = 不做；待核对 = 打开核对的对话框；其余 = 加入 / 退出 */
    fun tap(write: JoinWrite): Tap = when (write) {
        JoinWrite.Submitting -> Tap.NONE
        is JoinWrite.Verify -> Tap.VERIFY
        else -> Tap.TOGGLE
    }

    /** 按钮上的字 */
    fun label(joined: Boolean, write: JoinWrite): String = when (write) {
        JoinWrite.Submitting -> PENDING_LABEL
        is JoinWrite.Verify -> VERIFY_LABEL
        else -> if (joined) JOINED_LABEL else JOIN_LABEL
    }

    /** 驳回那一句 */
    fun failText(write: JoinWrite.Rejected): String =
        (if (write.target) "没加入成：" else "没退出成：") + write.reason

    /** 核对对话框里的那一句 */
    fun verifyText(write: JoinWrite.Verify): String =
        "上次${if (write.target) "加入" else "退出"}请求没有收到明确的答复，结果未知。可以重新取一次「我的板块」核对。"

    /** 一次写的结果落定之后的样子（[override] = null = 以站方为准） */
    data class After(val override: Boolean?, val write: JoinWrite, val refetch: Boolean)

    fun after(target: Boolean, state: MutationState): After = when (state) {
        is MutationState.Confirmed -> After(target, JoinWrite.Idle, refetch = true)
        is MutationState.Rejected -> After(null, JoinWrite.Rejected(target, state.reason), refetch = false)
        MutationState.OutcomeUnknown -> After(target, JoinWrite.Verify(target), refetch = false)
        // 登录代际变了（登出 / 换号）：这一笔属于旧会话，本地什么都别留
        MutationState.Draft -> After(null, JoinWrite.Idle, refetch = false)
        MutationState.Submitting, MutationState.Validating -> error("结果不会是在途：$state")
    }

    /** 屏上算不算已加入：本地的覆盖优先，没有覆盖听站方的 */
    fun displayJoined(serverJoined: Boolean, override: Boolean?): Boolean = override ?: serverJoined
}

/**
 * 加入 / 退出的状态与「我的板块」的行，提到导航图之外持有（MainActivity 里 remember 一份）：社区页与板块页两处
 * 共用，进帖子再回来、换页签再回来都还在。
 *
 * 乐观与确认是同一种覆盖（[overrides]）：站方确认之后覆盖留着，等「我的板块」重取回来（[reconcile]）才撤掉、
 * 以站方为准；驳回撤掉；结果未知留着、锁住，重取回来以站方为准。每落定一次写推进一代（[gen]）：一趟重取开跑时
 * 记下这一代，回来只处理这一代之前落定的——在途的那一趟取回来的是旧数据时，不会把之后才落定的覆盖冲掉。
 */
class BoardJoinStore(
    private val scope: CoroutineScope,
    private val epochCap: () -> Int = { io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value },
    private val epochCurrent: (Int) -> Boolean = { c ->
        io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.isCurrent(c)
    },
) {
    private val overrides = mutableStateMapOf<Long, Boolean>()
    private val writes = mutableStateMapOf<Long, JoinWrite>()
    /** 每个板块最近一次落定的代（在途的没有） */
    private val settledAt = HashMap<Long, Int>()
    /**
     * 假服务「记得」的那一份（调试包的合成会话，[toggle] 的 [rememberFake]）：站方确认了的加入 / 退出在这里落定，
     * 合成会话的「我的板块」从它叠出来——确认之后重取回来的行才对得上。真实站点不用它（站方自己记得）
     */
    private val fakeMemory = mutableStateMapOf<Long, Boolean>()
    /** 这一次写要不要记进 [fakeMemory]（在途的那些） */
    private val fakeTracked = HashSet<Long>()

    /** 「我的板块」接口的行：null = 游客，或者没取到（页面退到树里标着已加入的板块） */
    var rows by mutableStateOf<List<BoardRepository.Board>?>(null)
    /**
     * 登录之后这一趟取过了没有（取不到也算取过）。false 期间社区页不组合列表——列表先按「没有页首那一组」组合一次、
     * 行到了再插到最前面，Compose 的列表按 key 锚住原来排第一的那一项，新插的那一组落在视口上方（2027-01-02 av30 抓到）
     */
    var rowsSettled by mutableStateOf(false)
        private set

    /** 一趟「我的板块」落定（取到 / 取不到都算）；[newRows] 为 null = 游客或者没取到 */
    fun settleRows(newRows: List<BoardRepository.Board>?) {
        rows = newRows
        rowsSettled = true
    }
    /** 最近一次拿到的板块树（circle_id 从这里取） */
    var tree by mutableStateOf<List<BoardRepository.Group>>(emptyList())
    /** 「我的板块」要不要重取：每确认一次加入 / 退出、每次核对就 +1，读它的那一趟以它为键 */
    var refreshTick by mutableIntStateOf(0)
        private set
    var gen by mutableIntStateOf(0)
        private set

    fun write(fid: Long): JoinWrite = writes[fid] ?: JoinWrite.Idle
    fun overrideOf(fid: Long): Boolean? = overrides[fid]
    fun overridesSnapshot(): Map<Long, Boolean> = overrides.toMap()

    /** 站方说的算不算已加入：「我的板块」的行 + 树里标了的 */
    fun serverJoined(fid: Long): Boolean = fid in BoardRepository.joinedFids(rows, tree)

    /** 屏上算不算已加入：本地的覆盖优先 */
    fun displayJoined(fid: Long): Boolean = BoardJoinLogic.displayJoined(serverJoined(fid), overrides[fid])

    /** 这个板块在树里的编号（加入 / 退出要发的那个）；树里没有 = null */
    fun circleIdOf(fid: Long): Long? = BoardRepository.circleIdFor(tree, fid)

    /**
     * 点一下「+ 加入」/「已加入」。返回 false = 什么都没发（在途、待核对、拿不到编号）。
     * 先换样子，再发；结果回来走 [apply]。令牌是空的（游客）由调用方先拦下去登录，这里不处理。
     * [rememberFake]：假服务模式下置真——站方确认了的那一下记进 [fakeMemory]（合成会话重取「我的板块」时要它）
     */
    fun toggle(fid: Long, token: String, gateway: MutationGateway, rememberFake: Boolean = false): Boolean {
        if (BoardJoinLogic.tap(write(fid)) != BoardJoinLogic.Tap.TOGGLE) return false
        val target = !displayJoined(fid)
        val request = BoardJoinLogic.request(target, circleIdOf(fid) ?: return false, token) ?: return false
        overrides[fid] = target
        writes[fid] = JoinWrite.Submitting
        settledAt.remove(fid)
        if (rememberFake) fakeTracked.add(fid)
        val cap = epochCap()
        scope.launch {
            apply(fid, target, MutationRunner.submit(request, gateway, cap, epochCurrent))
        }
        return true
    }

    /** 一次写的结果落定（JVM 直接调它验真值表） */
    internal fun apply(fid: Long, target: Boolean, state: MutationState) {
        val a = BoardJoinLogic.after(target, state)
        when {
            a.override != null -> setOverride(fid, a.override)
            // 驳回 / 作废：回到点之前的样子。站方上次读到的正是它 → 不留覆盖；不是（上一次确认了、重取还没回来或者没取到）
            // → 留着——撤掉覆盖会退回站方上次读到的旧样子（批 6 ② 做帖子页关注时看出来的，ThreadFollowStore 同一条）
            serverJoined(fid) == !target -> setOverride(fid, null)
            else -> setOverride(fid, !target)
        }
        if (a.write == JoinWrite.Idle) writes.remove(fid) else writes[fid] = a.write
        gen++
        settledAt[fid] = gen
        if (a.refetch) refreshTick++
        // 假服务的那一份：确认 = 做成了（加入与否 = 这一次的目标）；驳回 / 结果未知 / 代际变了 = 没做成（还是原来那样）
        if (fakeTracked.remove(fid)) fakeMemory[fid] = if (state is MutationState.Confirmed) target else !target
    }

    /** 假服务记得的加入 / 退出（板块编号 → 加入与否）；合成会话的「我的板块」夹具叠上它 */
    fun fakeMemorySnapshot(): Map<Long, Boolean> = fakeMemory.toMap()

    /**
     * 一趟「我的板块」回来了：[newRows] 为 null = 没取到，什么都不动；取到了就把它当作站方的真值——
     * 这一趟开跑（[forGen]）之前落定的那些（确认了的覆盖、驳回的那一句、待核对）都撤掉；在途的、这一趟开跑之后
     * 才落定的照旧留着，等下一趟。
     */
    fun reconcile(newRows: List<BoardRepository.Board>?, forGen: Int) {
        if (newRows == null) return
        for (fid in (overrides.keys + writes.keys).toList()) {
            val at = settledAt[fid] ?: continue
            if (at > forGen) continue
            overrides.remove(fid)
            writes.remove(fid)
            settledAt.remove(fid)
        }
    }

    /** 「我的板块」重取一次（待核对的对话框里「重新取一次」） */
    fun requestRefresh() {
        refreshTick++
    }

    /** 换号 / 登出：加入与否跟着会话变，本地什么都不留；「我的板块」也重取 */
    fun reset() {
        overrides.clear()
        writes.clear()
        settledAt.clear()
        fakeMemory.clear()
        fakeTracked.clear()
        rows = null
        rowsSettled = false
        refreshTick++
    }

    private fun setOverride(fid: Long, value: Boolean?) {
        if (value == null) overrides.remove(fid) else overrides[fid] = value
    }
}
