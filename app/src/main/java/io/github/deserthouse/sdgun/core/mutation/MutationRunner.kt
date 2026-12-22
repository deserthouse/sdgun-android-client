package io.github.deserthouse.sdgun.core.mutation

import io.github.deserthouse.sdgun.core.model.MutationState
import io.github.deserthouse.sdgun.core.model.MutationResult
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * 写操作状态机 runner（G4）：Draft→Submitting→(Confirmed|Rejected|OutcomeUnknown)。
 *
 * 契约（总设计 §4 / MutationState）：
 * - 超时 → OutcomeUnknown（"结果待确认"）：**绝不自动重发**，由人工核对后决定；
 * - UI 防双击由状态判断（Submitting 中忽略新提交），不冒充服务器幂等；
 * - epoch 捕获-比对：登出/换号后迟到结果一律丢弃（SessionManager 单一事实源）。
 */
object MutationRunner {

    const val TIMEOUT_MS = 15_000L

    /**
     * 提交一次写操作。返回最终 MutationState（调用方负责渲染）；
     * 中间态经 onState 回调（Submitting）。
     *
     * @param epochCurrent 提交时捕获的 epoch 是否仍为当前（SessionManager.store.epoch::isCurrent）
     */
    suspend fun submit(
        request: MutationRequest,
        gateway: MutationGateway,
        epochCapture: Int,
        epochCurrent: (Int) -> Boolean,
        timeoutMs: Long = TIMEOUT_MS,
        onState: (MutationState) -> Unit = {},
    ): MutationState {
        onState(MutationState.Submitting)
        val result = try {
            withTimeout(timeoutMs) {
                gateway.execute(request)
            }
        } catch (e: TimeoutCancellationException) {
            null
        }
        // epoch 已换代：本结果属于旧会话，一律丢弃（不推进状态、不落 UI）
        if (!epochCurrent(epochCapture)) return MutationState.Draft
        return when (result) {
            null -> MutationState.OutcomeUnknown.also { onState(it) }
            is MutationResult.Confirmed -> MutationState.Confirmed(result.payload).also { onState(it) }
            is MutationResult.Rejected -> MutationState.Rejected(result.msg).also { onState(it) }
            is MutationResult.OutcomeUnknown -> MutationState.OutcomeUnknown.also { onState(it) }
        }
    }

    /**
     * 提交，并把每一步都交给 [render]（界面用它落状态）。与 [submit] 只差一处：登录代际变了的那一支，
     * [submit] 只返回 Draft、不走回调——只拿回调渲染的调用方（点赞、收藏、回复）就停在「进行中」，按钮一直不能点，
     * 要离开页面才恢复（2026-12-12，独立复审 R7-21）。这里把那一下也交出去；正常路径不多交一次。
     */
    suspend fun submitRendering(
        request: MutationRequest,
        gateway: MutationGateway,
        epochCapture: Int,
        epochCurrent: (Int) -> Boolean,
        timeoutMs: Long = TIMEOUT_MS,
        render: (MutationState) -> Unit,
    ) {
        val st = submit(request, gateway, epochCapture, epochCurrent, timeoutMs, onState = render)
        if (st == MutationState.Draft) render(st)
    }
}

/**
 * 批 4R-b（审查报告 §二十七 F02）：重新打开编辑面板时，要不要把这一项的写状态赋回 Draft。
 * 在途（Submitting）不赋——面板关了再开，同一次提交还在路上，赋回 Draft 等于放行第二次提交；
 * 结果未知（OutcomeUnknown）也不赋（WP4-A/S09：先核对才能重发）。其余照旧复位（旧目标的失败态不串）。
 */
fun reopenResetsToDraft(state: MutationState): Boolean =
    state !is MutationState.Submitting && state !is MutationState.OutcomeUnknown
