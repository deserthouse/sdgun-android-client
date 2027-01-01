package io.github.deserthouse.sdgun.feature.thread

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 帖子页状态所有者（A24-06→WP5 重构）：查询代际+取消+互斥分页。
 *
 * WP5/A1104-S06：尾行状态 [Footer] 单一所有权——分页失败不再占用 floorsState=Stale
 * （旧行保留为 Data，失败语义独立在 footer=Failed，UI 单一尾行渲染重试）。
 * WP5/A1104-S05：跳楼扫描 [jumpScan] 直取 fetchFloors typed 结果（不再轮询 UI 态
 * /调 loadMore——Data 门把暂败扫死成 NotFound 误报），传输失败同页重试 3 次。
 * fetcher 注入点供 JVM 反例。
 */
class ThreadViewModel(
    private val scope: CoroutineScope,
    private val fetchOp: suspend (tid: Long, fid: Long) -> ThreadRepository.ThreadOP? =
        { tid, fid -> ThreadRepository.fetchOP(tid, fid) },
    private val fetchFloors: suspend (tid: Long, page: Int, descending: Boolean, authorId: Long?) -> ThreadRepository.FloorsPage? =
        { tid, page, desc, aid -> ThreadRepository.fetchFloors(tid, page, desc, aid) },
    /** 跳楼轮询间隔（测试注入 1ms；生产 50ms） */
    private val jumpPollMs: Long = 50,
    /** 等首屏的上限（毫秒；跳楼扫描与回复后的翻页共用）：到了就不等了，报「第 1 页没加载出来」。请求自己有超时，正常用不到 */
    private val jumpWaitMs: Long = 60_000,
) {

    var opState by androidx.compose.runtime.mutableStateOf<UiState<ThreadRepository.ThreadOP>>(UiState.InitialLoading)
        private set
    var floorsState by androidx.compose.runtime.mutableStateOf<UiState<ThreadRepository.FloorsPage>>(UiState.InitialLoading)
        private set
    var descending by androidx.compose.runtime.mutableStateOf(false)
        private set
    var posterOnly by androidx.compose.runtime.mutableStateOf(false)
        private set

    /** WP5/A1104-S06：尾行状态（单一所有权；floorsItems 唯一消费点） */
    sealed class Footer {
        object More : Footer()
        object Loading : Footer()
        data class Failed(val page: Int) : Footer()
        object End : Footer()
    }

    var footer by androidx.compose.runtime.mutableStateOf<Footer>(Footer.Loading)
        private set

    private var authorId: Long? = null
    private val floors = androidx.compose.runtime.mutableStateListOf<ThreadRepository.Floor>()
    /** 当前页/总页（internal setter private，getter public 供 JVM 反例断言） */
    var floorPage = 1
        private set
    var floorTotal = 1
        private set
    private val gen = AtomicInteger(0)
    /** 主楼请求自己的代际（2026-12-03 上机抓到）：restartFloors / jumpScan 换楼层代际时，在途的主楼结果不能跟着作废——
     *  作废了没人再给 opState 赋值，页面一直转圈。只有 start 换主楼代际 */
    private val opGen = AtomicInteger(0)
    private val paging = AtomicBoolean(false)
    private var floorsJob: Job? = null
    private var opJob: Job? = null

    /** A-22：取到过（或正在取）就不再重取——从作者页、图集、引用帖返回时原样接上 */
    private var started = false

    /** 返回帖子时用：已经在手里就什么都不做；主楼没取到才重取 */
    fun ensureStarted(tid: Long, fid: Long) {
        if (!started || opState is UiState.RetryableError) start(tid, fid)
    }

    /** 进入帖子（或换帖）：全量复位+新代际 */
    fun start(tid: Long, fid: Long) {
        started = true
        val g = gen.incrementAndGet()
        val og = opGen.incrementAndGet()
        opJob?.cancel(); floorsJob?.cancel()
        paging.set(false)
        // A-22：这个 ViewModel 会被下一次打开同一帖时复用（threadVms 持有），上一次的倒序 / 只看楼主、跳楼状态不能带过来
        descending = false
        posterOnly = false
        jumpJob?.cancel()
        jumpState = JumpState.Idle
        pendingLocate = null
        opState = UiState.InitialLoading
        floorsState = UiState.InitialLoading
        floors.clear()
        floorPage = 1; floorTotal = 1
        authorId = null
        footer = Footer.Loading
        opJob = scope.launch {
            val op = fetchOp(tid, fid)
            if (opGen.get() != og) return@launch
            opState = if (op == null) {
                UiState.RetryableError("主楼加载失败")
            } else {
                UiState.Data(op)
            }
            if (op != null) {
                authorId = op.authorId
                loadFloorsInternal(tid, 1, g)
            }
        }
    }

    fun toggleOrder(tid: Long) {
        descending = !descending
        restartFloors(tid)
    }

    fun togglePoster(tid: Long) {
        posterOnly = !posterOnly
        restartFloors(tid)
    }

    /** 失败态恢复：按当前筛选重拉楼层（A24-06：失败可操作） */
    fun retryFloors(tid: Long) = restartFloors(tid)

    /**
     * 回复成功之后楼层怎么摆（批 F，2027-01-01；独立复审 R2-15）。原来一律清空、从第 1 页重拉：
     * 倒序（新的在前）没问题——新回复就在第 1 页的最上面；正序的长帖里新回复在最后一页的最下面，回到第 1 页
     * 等于回复「没了」，刚才读到哪里也丢了。现在：
     * - 倒序：照旧回第 1 页（新回复就在那儿的最上面）；
     * - 正序：重取之后翻到最后一页、停在那一页的最后一楼（单页帖直接停到最后一楼）。
     * 站方要过一会儿才把新回复列出来的时候，停的是它前面那一楼——下拉一下就有。
     * 中途换了排序 / 只看楼主、或者又去跳楼，这一趟就作废（与翻页同一个序号）。
     */
    fun afterReply(tid: Long) {
        restartFloors(tid)
        if (descending) return
        jumpJob?.cancel()
        val seq = jumpSeq.incrementAndGet()
        val g = gen.get()
        jumpState = JumpState.Searching(null, null, 1, 0)
        jumpJob = scope.launch {
            val waitStart = System.currentTimeMillis()
            while (floorsState is UiState.InitialLoading && gen.get() == g) {
                if (jumpSeq.get() != seq) return@launch
                if (System.currentTimeMillis() - waitStart >= jumpWaitMs) break
                kotlinx.coroutines.delay(jumpPollMs)
            }
            if (jumpSeq.get() != seq) return@launch
            if (gen.get() != g) { jumpState = JumpState.Idle; return@launch }  // 等着的时候换了排序 / 只看楼主：这一趟作废，别停在「正在定位」
            when {
                floorsState !is UiState.Data<*> -> jumpState = JumpState.Idle  // 没取到：首屏自己的失败态带重试
                floorTotal <= 1 -> {
                    jumpState = JumpState.Idle
                    pendingLocate = floors.lastOrNull()?.pid
                }
                else -> pageScan(tid, floorTotal, seq, toEnd = true)
            }
        }
    }

    /** WP5：Footer.Failed 的重试（重取失败页，非全量重启） */
    fun retryFooter(tid: Long) {
        if (footer !is Footer.Failed) return
        loadMore(tid)
    }

    private fun restartFloors(tid: Long) {
        val g = gen.incrementAndGet()
        floorsJob?.cancel()
        paging.set(false)
        floors.clear()
        floorPage = 1
        floorsState = UiState.InitialLoading
        footer = Footer.Loading
        loadFloorsInternal(tid, 1, g)
    }

    /** 加载更多（互斥；终页/空尾页零越界；Failed 重试同页） */
    fun loadMore(tid: Long) {
        if (paging.get() || footer is Footer.Loading) return
        if (floorPage >= floorTotal && footer !is Footer.Failed) return  // 已知终页零越界（S05 关闭门）
        val g = gen.get()
        paging.set(true)
        footer = Footer.Loading
        loadFloorsInternal(tid, floorPage + 1, g, onDone = { paging.set(false) })
    }

    private fun loadFloorsInternal(
        tid: Long,
        page: Int,
        g: Int,
        onDone: () -> Unit = {},
    ) {
        floorsJob = scope.launch {
            val fp = fetchFloors(tid, page, descending, if (posterOnly) authorId else null)
            if (gen.get() != g) { onDone(); return@launch }  // 迟到旧结果整包丢弃
            if (fp == null) {
                if (page == 1) {
                    floorsState = UiState.RetryableError("楼层加载失败")
                    footer = Footer.End
                } else {
                    // WP5/S05：暂败不再占用 floorsState=Stale——旧行保留 Data，失败语义归 footer
                    floorsState = UiState.Data(
                        ThreadRepository.FloorsPage(floors.toList(), floorPage, floorTotal)
                    )
                    footer = Footer.Failed(floorPage + 1)
                }
            } else if (fp.floors.isEmpty()) {
                if (page == 1) {
                    floorsState = UiState.Empty("暂无楼层")
                    footer = Footer.End
                } else {
                    floorTotal = floorPage  // 空尾页原子收尾：不再可加载
                    floorsState = UiState.Data(
                        ThreadRepository.FloorsPage(floors.toList(), floorPage, floorTotal)
                    )
                    footer = Footer.End
                }
            } else {
                floorPage = fp.page
                floorTotal = fp.totalPages
                val merged = if (page == 1) fp.floors
                else (floors.toList() + fp.floors).distinctBy { it.pid }
                floors.clear()
                floors.addAll(merged)
                floorsState = UiState.Data(
                    ThreadRepository.FloorsPage(merged, floorPage, floorTotal)
                )
                footer = if (floorPage >= floorTotal) Footer.End else Footer.More
            }
            onDone()
        }
    }

    // ── 跳楼（WP5/A1104-S05：直取 typed fetch，不再轮询 UI 态）──

    /** 跳楼状态：Idle / 扫描中（pid 或楼层号 + 当前进度） / 未找到 */
    sealed class JumpState {
        object Idle : JumpState()
        data class Searching(val pid: Long?, val floor: Int?, val page: Int, val total: Int) : JumpState()
        data class NotFound(val pid: Long?, val floor: Int?) : JumpState()

        /** A-17：翻页时这一页同页试了三次都没取到（pid / floor 为空表示是翻页，不是找某一楼） */
        data class PageFailed(val page: Int) : JumpState()
    }

    var jumpState by androidx.compose.runtime.mutableStateOf<JumpState>(JumpState.Idle)
        private set

    /** 已命中待滚动目标（pid 在当前 floors 列表内）；UI 滚动完成后调 [consumeLocate] */
    var pendingLocate by androidx.compose.runtime.mutableStateOf<Long?>(null)
        private set

    private var jumpJob: Job? = null

    /** 每开始一次跳转（跳楼 / 翻页 / 已加载即时定位）加一：被取代的旧扫描醒来后不再写任何状态 */
    private val jumpSeq = AtomicInteger(0)

    fun clearLocate() { pendingLocate = null }

    /**
     * 跳转到目标楼层：已加载 → 即时定位；未加载 → 关掉「只看楼主」、照用户当前的排序逐页扫描
     * （直取 fetchFloors，失败同页重试 ≤3 次，护栏 ≤100 页）。
     * 2026-12-12（独立复审 R6-A03）起排序不动：原来一律切回正序——倒序进帖、跳到没加载的楼层，排序被悄悄改回正序。
     * 「只看楼主」照旧重置：目标不是楼主的楼层时，留着它就看不到目标（见 [jumpNeedsRestart]）。
     */
    fun jumpTo(tid: Long, targetPid: Long? = null, targetFloor: Int? = null) {
        if (targetPid == null && targetFloor == null) return
        // 已加载层内命中（含倒序/只看楼主过滤下的当前列表）——即时定位，不动筛选
        floors.firstOrNull { it.pid == targetPid || (targetFloor != null && it.floor == targetFloor) }
            ?.let { hit ->
                jumpJob?.cancel()
                jumpSeq.incrementAndGet()
                jumpState = JumpState.Idle
                pendingLocate = hit.pid
                return
            }
        jumpJob?.cancel()
        val seq = jumpSeq.incrementAndGet()
        jumpState = JumpState.Searching(targetPid, targetFloor, 1, 0)
        jumpJob = scope.launch { jumpScan(tid, targetPid, targetFloor, seq) }
    }

    /** WP5/S05：直取扫描（非 UI 轮询）。传回新页追加进 floors；命中即定位。
     *  2026-12-12（R6-A03）：排序照用户当前的（原来写死正序）；扫描期间「加载更多」不抢同一个游标（与翻页的 pageScan 同一个闸）。 */
    private suspend fun jumpScan(tid: Long, targetPid: Long?, targetFloor: Int?, seq: Int) {
        if (jumpNeedsRestart(posterOnly, floorsState is UiState.RetryableError)) {
            posterOnly = false
            restartFloors(tid)
        }
        // WP5 修正：g 必须在 restartFloors 之后捕获（restart 自增 gen，先捕获=全程代际错配）
        val g = gen.get()
        paging.set(true)
        try {
            // 等首屏就绪。批 F（2027-01-01，独立复审 R2-09）：原来最多等 10 秒（200 × 50 毫秒），首屏没到就按「没找到」报——
            // 慢网下首屏超过 10 秒才到，明明在第 1 页上的那一楼被报成「未找到目标楼层」，首屏到了也不改口。
            // 现在：首屏还在取就一直等——取到、取失败、楼层被别处换掉，这几种都会醒（请求自己有超时，不会等不完）；
            // 只留一个很宽的上限（[jumpWaitMs]，默认一分钟），到了就报「第 1 页没加载出来」，不报「未找到」
            val waitStart = System.currentTimeMillis()
            while (floorsState is UiState.InitialLoading && gen.get() == g) {
                if (jumpSeq.get() != seq) return
                if (System.currentTimeMillis() - waitStart >= jumpWaitMs) break
                kotlinx.coroutines.delay(jumpPollMs)
            }
            if (jumpSeq.get() != seq) return
            if (gen.get() != g) { jumpState = JumpState.Idle; return }  // 楼层被换掉（用户改了排序等）：不再找，也别停在「正在定位」
            if (floorsState !is UiState.Data<*> && floorsState !is UiState.Empty) {
                // 第 1 页没出来：是页面没加载出来，不是这一楼不存在（首屏自己的失败态带重试）
                jumpState = JumpState.PageFailed(1); return
            }
            // 首屏到了先在已经取到的楼层里找（批 F，R2-09 的后半）：目标在第 1 页上时（跳到前几楼、进帖时带的楼层号）
            // 原来不查、直接从第 2 页往后扫，第 1 页上的那一楼永远「未找到」
            floors.firstOrNull {
                it.pid == targetPid || (targetFloor != null && it.floor == targetFloor)
            }?.let { hit ->
                jumpState = JumpState.Idle
                pendingLocate = hit.pid
                return
            }
            // 逐页直取（首屏已含 p1；从 p2 开始），按用户当前的排序
            var page = floorPage + 1
            while (page <= minOf(floorTotal, 100) && gen.get() == g) {
                jumpState = JumpState.Searching(targetPid, targetFloor, page, floorTotal)
                // 同页重试 ≤3 次（传输失败≠真正NotFound）
                var fp: ThreadRepository.FloorsPage? = null
                var attempts = 0
                while (attempts < 3 && gen.get() == g) {
                    fp = fetchFloors(tid, page, descending, null)
                    if (fp != null) break
                    attempts++
                    kotlinx.coroutines.delay(jumpPollMs * 6)
                }
                if (jumpSeq.get() != seq) return
                if (gen.get() != g) { jumpState = JumpState.Idle; return }
                if (fp == null) {
                    jumpState = JumpState.NotFound(targetPid, targetFloor); return  // 诚实：连败不假称扫完
                }
                if (fp.floors.isEmpty()) {
                    floorTotal = (page - 1).coerceAtLeast(1)  // 服务端说这一页是空的：到头了，总页数按实际收
                    break
                }
                // 追加新页
                val merged = (floors.toList() + fp.floors).distinctBy { it.pid }
                floors.clear()
                floors.addAll(merged)
                floorPage = fp.page
                floorTotal = fp.totalPages
                floorsState = UiState.Data(
                    ThreadRepository.FloorsPage(merged, floorPage, floorTotal)
                )
                // 命中检查
                val hit = floors.firstOrNull {
                    it.pid == targetPid || (targetFloor != null && it.floor == targetFloor)
                }
                if (hit != null) {
                    jumpState = JumpState.Idle
                    pendingLocate = hit.pid
                    return
                }
                page = floorPage + 1
            }
            if (jumpSeq.get() != seq) return
            jumpState = if (gen.get() == g) JumpState.NotFound(targetPid, targetFloor) else JumpState.Idle  // 护栏耗尽/扫完
        } finally {
            // 扫过了几页，尾行跟着实际情况摆（扫到最后一页之后就不再是「还有更多」）。楼层被别处换掉的话由那边摆
            if (gen.get() == g) {
                paging.set(false)
                footer = if (floorPage >= floorTotal) Footer.End else Footer.More
            }
        }
    }

    // ── 翻页（批 A2 / A-17：底部页码「n/N」）──

    /**
     * 翻到第 [target] 页，停到那一页的第一楼。已经加载过就直接定位；没加载过就按**当前的**排序 / 只看楼主设置
     * 从下一页逐页加载到它（与跳楼不同：不重置用户的选择，因为页码本身就是按当前筛选算的）。
     * 每页同页重试 ≤3 次；中途某一页取不到就停在那儿、定位到最后加载到的那一页，尾行给重试入口。
     * 超出总页数的不动作。
     */
    fun jumpToPage(tid: Long, target: Int) {
        if (target < 1 || target > floorTotal) return
        jumpJob?.cancel()
        val seq = jumpSeq.incrementAndGet()
        if (target <= floorPage) {
            jumpState = JumpState.Idle
            locatePage(target)
            return
        }
        jumpState = JumpState.Searching(null, null, floorPage + 1, target)
        jumpJob = scope.launch { pageScan(tid, target, seq) }
    }

    /** 定位到某一页在列表里的第一楼（倒序时也是列表顺序上的第一个） */
    private fun locatePage(page: Int) {
        pendingLocate = floors.firstOrNull { it.page == page }?.pid
    }

    /** 逐页加载到目标页。扫描期间「加载更多」被挡住（同一个 paging 闸），结束前把尾行状态摆回去。
     *  [toEnd]：停到那一页的最后一楼（回复成功之后的翻页用），否则照常停在那一页的第一楼 */
    private suspend fun pageScan(tid: Long, target: Int, seq: Int, toEnd: Boolean = false) {
        val g = gen.get()
        var lastGood = floorPage
        var failedPage = 0
        paging.set(true)
        try {
            var page = floorPage + 1
            while (page <= target && gen.get() == g) {
                jumpState = JumpState.Searching(null, null, page, target)
                footer = Footer.Loading
                var fp: ThreadRepository.FloorsPage? = null
                var attempts = 0
                while (attempts < 3 && gen.get() == g) {
                    fp = fetchFloors(tid, page, descending, if (posterOnly) authorId else null)
                    if (fp != null) break
                    attempts++
                    kotlinx.coroutines.delay(jumpPollMs * 6)
                }
                if (jumpSeq.get() != seq) return
                if (gen.get() != g) { jumpState = JumpState.Idle; return }  // 楼层被换掉：不再翻，也别停在「正在定位」
                if (fp == null) {
                    footer = Footer.Failed(page)
                    failedPage = page
                    break
                }
                if (fp.floors.isEmpty()) {
                    // 服务端说这一页是空的：到头了，总页数按实际收
                    floorTotal = (page - 1).coerceAtLeast(1)
                    footer = Footer.End
                    break
                }
                val merged = (floors.toList() + fp.floors).distinctBy { it.pid }
                floors.clear()
                floors.addAll(merged)
                floorPage = fp.page
                floorTotal = fp.totalPages
                lastGood = floorPage
                floorsState = UiState.Data(
                    ThreadRepository.FloorsPage(merged, floorPage, floorTotal)
                )
                if (floorPage >= target) break
                page = floorPage + 1
            }
        } finally {
            if (gen.get() == g) {
                paging.set(false)
                if (footer is Footer.Loading) {
                    footer = if (floorPage >= floorTotal) Footer.End else Footer.More
                }
            }
        }
        if (jumpSeq.get() != seq) return
        // 先定位、再报结果：「第 N 页没加载出来」一出现，定位就已经摆好（两步之间不留可见的中间态）
        if (toEnd) pendingLocate = floors.lastOrNull()?.pid else locatePage(lastGood)
        if (failedPage > 0) jumpState = JumpState.PageFailed(failedPage)
        else if (jumpState is JumpState.Searching) jumpState = JumpState.Idle
    }
}

/**
 * 跳楼之前要不要把楼层从头重取（纯函数，JVM 可测；2026-12-12，独立复审 R6-A03）。两种情况要：
 * 「只看楼主」开着——关掉它之后列表里得有别人的楼层，目标可能不是楼主的；第 1 页没取到——手上没有可以接着往下扫的东西。
 * 其余情况不动已经加载的页，从后面接着取。排序不在其列：跳楼照用户当前的排序扫。
 */
internal fun jumpNeedsRestart(posterOnly: Boolean, firstPageFailed: Boolean): Boolean =
    posterOnly || firstPageFailed
