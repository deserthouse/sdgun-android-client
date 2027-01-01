package io.github.deserthouse.sdgun.feature.community

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.BoardListRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 板块页状态所有者（A24-06）：与 ThreadViewModel 同构——代际+取消+互斥分页+空尾页原子收尾。
 * R5（U3-a）：order/typeId 筛选状态入 VM，筛选变化=新代际重拉（旧包整弃+游标复位）。
 * fetcher/meta 注入点供 JVM 反例。
 */
class BoardViewModel(
    private val scope: CoroutineScope,
    private val fetchPage: suspend (fid: Long, page: Int, order: String, typeId: String) -> BoardListRepository.PageResult? =
        { fid, page, order, typeId -> BoardListRepository.fetchPage(fid, page, order, typeId) },
    private val fetchMeta: suspend (fid: Long) -> BoardListRepository.BoardMeta? =
        { fid -> BoardListRepository.fetchBoardMeta(fid) },
    /** 现在登录了没有。批 F（独立复审 R1-03）：停在「登录限定」那一屏之后登录了、再回到这一页，要自动重取——
     *  请求层登录之后自己会带身份，这里只管「要不要再取一次」。JVM 测试里注入 */
    private val signedIn: () -> Boolean = {
        io.github.deserthouse.sdgun.core.session.SessionManager.tokenOrNull() != null
    },
) {

    var listState by androidx.compose.runtime.mutableStateOf<UiState<BoardListRepository.PageResult>>(UiState.InitialLoading)
        private set
    var meta by androidx.compose.runtime.mutableStateOf<BoardListRepository.BoardMeta?>(null)
        private set
    var order by androidx.compose.runtime.mutableStateOf("")
        private set
    var typeId by androidx.compose.runtime.mutableStateOf("")
        private set

    private val rows = androidx.compose.runtime.mutableStateListOf<BoardListRepository.ThreadRow>()
    private var page = 1
    private var totalPages = 1
    private val gen = AtomicInteger(0)
    /** R0-3（A31-S02）：分页在途改 Compose 状态（UI 响应式；原 AtomicBoolean 不触发重组） */
    var paging by androidx.compose.runtime.mutableStateOf(false)
        private set

    /**
     * 上一次追加失败的原因；null=没有。追加失败不改变 [listState]，行和滚动位置都不动，
     * 界面尾部出「重试」行——再点一次取的还是同一页（游标没推进）。
     */
    var appendError by androidx.compose.runtime.mutableStateOf<String?>(null)
        private set

    /**
     * 首页被整个换掉的次数（初次取到、换排序、刷新成功、失败后重试成功）；追加下一页不算。
     * 界面据此让停在最上面的列表从新的第一行看——不然原来那一行还停在顶上，排到它前面的新行被顶到屏幕上面
     * （见 designsystem.NewFirstPageFromTop）。
     */
    var firstPageGen by androidx.compose.runtime.mutableStateOf(0)
        private set

    /** A-22：取到过（或正在取）就不再重取——从帖子 / 作者页返回时原样接上 */
    private var started = false
    private var job: Job? = null

    /**
     * 已经在手里就什么都不做（返回时用）；上一次没取到才重取。
     * 批 F（独立复审 R1-03）：上一次站方说「要登录」（登录限定板块），而现在登录了——也重取：这一回请求带着身份。
     * 还没登录就照旧停在那一张脸上（点「登录」那个入口还在）。
     */
    fun ensureStarted(fid: Long) {
        val lockedOut = listState is UiState.AuthRequired
        if (!started || listState is UiState.RetryableError || (lockedOut && signedIn())) start(fid)
    }

    fun start(fid: Long) {
        started = true
        order = ""; typeId = ""
        meta = null
        appendError = null
        val g = gen.incrementAndGet()
        job?.cancel()
        paging = false
        listState = UiState.InitialLoading
        rows.clear(); page = 1; totalPages = 1
        job = scope.launch {
            val pr = fetchPage(fid, 1, order, typeId)
            if (gen.get() != g) return@launch
            applyFirst(pr)
            if (pr != null) {
                val m = fetchMeta(fid)
                if (gen.get() == g) meta = m
            }
        }
    }

    /** R5：筛选变化=新代际重拉；同值 no-op 防重复请求；板块元数据与筛选无关，不清除。 */
    fun setFilter(fid: Long, newOrder: String, newTypeId: String) {
        if (newOrder == order && newTypeId == typeId) return
        order = newOrder; typeId = newTypeId
        appendError = null
        val g = gen.incrementAndGet()
        job?.cancel()
        paging = false
        listState = UiState.InitialLoading
        rows.clear(); page = 1; totalPages = 1
        job = scope.launch {
            val pr = fetchPage(fid, 1, order, typeId)
            if (gen.get() != g) return@launch
            applyFirst(pr)
        }
    }

    /**
     * B1-1：下拉刷新——保留旧行进 Refreshing 态（不闪白）；
     * 成功换新首页（失败回 RetryableError 但保 rows 语义由 UiState.Stale 承载略简：失败保旧行可读）
     */
    fun refresh(fid: Long) {
        val g = gen.incrementAndGet()
        job?.cancel()
        paging = false
        appendError = null
        val oldRows = rows.toList()
        val oldPage = page
        val oldTotal = totalPages
        // 批 V1-b（审查报告 §二十八.4 第 2、9 条）：上一次取到的是空页（选了一个最近没有帖子的分类）——刷新没取到时
        // 那一句话和「查看全部分类」都留着，上面加一条低强调的提示。原来落到 applyFirst(null)：整页换成「板块加载失败」
        val wasEmpty = oldRows.isEmpty() && (listState is UiState.Empty || listState is UiState.Stale<*>)
        if (oldRows.isNotEmpty()) {
            listState = UiState.Refreshing(BoardListRepository.PageResult(oldRows, page, totalPages))
        } else if (wasEmpty) {
            // 空态里的下拉刷新（2026-12-12，独立复审 R8-14）：原来这里同样回到 InitialLoading——而空态那一支根本没包下拉刷新，
            // 这段走不到。现在空态也能下拉：转着圈等，那一句话还在，不闪成骨架屏
            listState = UiState.Refreshing(
                BoardListRepository.PageResult(emptyList(), 1, 1, emptyHint = lastEmptyHint),
            )
        } else {
            listState = UiState.InitialLoading
        }
        rows.clear(); page = 1; totalPages = 1
        job = scope.launch {
            val pr = fetchPage(fid, 1, order, typeId)
            if (gen.get() != g) return@launch
            if (pr == null && (oldRows.isNotEmpty() || wasEmpty)) {
                // R0-2（A31-S01）：刷新失败保旧行（Stale 可重试），页元数据一并回滚——
                // 旧实现走 applyFirst(null)=RetryableError 丢掉全部已取得内容（审查实锤）
                rows.clear(); rows.addAll(oldRows)
                page = oldPage; totalPages = oldTotal
                listState = UiState.Stale(
                    BoardListRepository.PageResult(oldRows, oldPage, oldTotal, emptyHint = if (wasEmpty) lastEmptyHint else null),
                    if (wasEmpty) "刷新失败，可重试" else "刷新失败，内容仍可浏览，可重试",
                )
            } else {
                applyFirst(pr)
                // 首屏没取到过（断网冷进 → 联网 → 点「重试」）：板块名和筛选项随列表一起补上。
                // 元数据原来只在 start 里取，重试只重取列表——顶栏没有板块名、筛选条不出来
                if (pr != null && meta == null) {
                    val m = fetchMeta(fid)
                    if (gen.get() == g) meta = m
                }
            }
        }
    }

    fun loadMore(fid: Long) {
        // R0-2（A31-S01）：刷新失败保旧的 Stale 态也允许取下一页——
        // 旧 !is Data 门把失败后的列表锁死成"只能离页重进"（审查实锤）
        if (paging ||
            (listState !is UiState.Data<*> && listState !is UiState.Stale<*>)
        ) return
        // R0-3：VM 终页自守——UI 门失效（旧预取缺陷）时也不越界多发（审查探针=终页后仍发请求）
        if (page >= totalPages) return
        val g = gen.get()
        paging = true
        job = scope.launch {
            val pr = fetchPage(fid, page + 1, order, typeId)
            paging = false
            if (gen.get() != g) return@launch
            when {
                pr == null -> {
                    // 失败：行、状态、页码都不动，只记下原因；重试取的还是这一页
                    appendError = "加载下一页失败，可重试"
                }
                pr.authRequired || pr.errorMsg != null -> {
                    // 站方拒绝了这一页（登录限定板块 / 权限不足）。2026-12-10 之前它落到下面的「空尾页」分支，
                    // 列表无声到头，看起来像帖子到此为止——现在尾部出失败行，写站方给的原因
                    appendError = pr.errorMsg?.let { "下一页没有取到：$it" } ?: "下一页被站方拒绝"
                }
                pr.rows.isEmpty() -> {
                    if (pr.page > page && pr.totalPages > pr.page) {
                        // 选了分类、连看的这几页里一条这个分类的都没有、原始列表还没到头（BoardListRepository.filterTyped）：
                        // 游标往前挪，行和状态的种类都不动，界面照样能再要下一页
                        appendError = null
                        page = pr.page; totalPages = pr.totalPages
                        val cur = listState
                        listState = if (cur is UiState.Stale<*>) {
                            UiState.Stale(BoardListRepository.PageResult(rows.toList(), page, totalPages), cur.error)
                        } else {
                            UiState.Data(BoardListRepository.PageResult(rows.toList(), page, totalPages))
                        }
                    } else {
                        // 空尾页原子收尾
                        totalPages = page
                        appendError = null
                        listState = UiState.Data(BoardListRepository.PageResult(rows.toList(), page, totalPages))
                    }
                }
                else -> {
                    page = pr.page
                    totalPages = pr.totalPages
                    appendError = null
                    val merged = (rows.toList() + pr.rows).distinctBy { it.tid }
                    rows.clear(); rows.addAll(merged)
                    // 状态种类不变：一次成功的追加不该抹掉「刷新失败」的横幅
                    val cur = listState
                    listState = if (cur is UiState.Stale<*>) {
                        UiState.Stale(BoardListRepository.PageResult(merged, page, totalPages), cur.error)
                    } else {
                        UiState.Data(BoardListRepository.PageResult(merged, page, totalPages))
                    }
                }
            }
        }
    }

    /** 上一次首屏是空态时界面写的那句话（选了分类时是分类的那句）；空态下拉刷新的期间接着显示 */
    private var lastEmptyHint: String? = null

    private fun applyFirst(pr: BoardListRepository.PageResult?) {
        listState = when {
            pr == null -> UiState.RetryableError("板块加载失败")
            pr.authRequired -> UiState.AuthRequired
            pr.errorMsg != null -> UiState.RetryableError(pr.errorMsg)
            pr.rows.isEmpty() -> {
                lastEmptyHint = pr.emptyHint
                UiState.Empty(pr.emptyHint ?: "该板块暂无帖子")
            }
            else -> {
                lastEmptyHint = null
                page = pr.page; totalPages = pr.totalPages
                rows.clear(); rows.addAll(pr.rows)
                firstPageGen++
                UiState.Data(pr)
            }
        }
    }
}
