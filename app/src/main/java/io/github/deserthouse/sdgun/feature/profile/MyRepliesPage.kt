package io.github.deserthouse.sdgun.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.designsystem.PinnedStaleNote
import io.github.deserthouse.sdgun.core.image.RemoteImage
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A-11（批 A1b）：「我的回复」——userReplyList 的分页状态与页面。
 * 一页 20 条；下一页失败时旧的行留着，顶上出一条可重试的提示；登录过期分型成 AuthRequired / Stale。
 */
class MyRepliesPager(
    private val scope: CoroutineScope,
    private val fetch: suspend (Int) -> ProfileRepository.PrivateResult<List<ProfileRepository.MyReplyRow>>,
) {
    var state by mutableStateOf<UiState<List<ProfileRepository.MyReplyRow>>>(UiState.InitialLoading)
        private set
    var nextPage by mutableIntStateOf(1)
        private set
    var hasMore by mutableStateOf(true)
        private set
    var loading by mutableStateOf(false)
        private set

    private val rows = mutableListOf<ProfileRepository.MyReplyRow>()
    private var job: Job? = null
    private var generation = 0
    private var started = false

    /** 第一次进页面才取第 1 页；从帖子返回时不重取（页面的数据由导航图之外持有） */
    fun ensureStarted() {
        if (started) return
        started = true
        load(1)
    }

    /** 第一页失败后的「重试」 */
    fun retry() = load(1)

    /** 列表底部的「加载更多」；下一页失败时顶上那条提示的重试也走这里 */
    fun loadMore() {
        if (loading || !hasMore) return
        when (state) {
            is UiState.Data, is UiState.Stale -> load(nextPage)
            else -> {}
        }
    }

    private fun load(page: Int) {
        val g = ++generation
        job?.cancel()
        job = scope.launch {
            loading = true
            val r = try {
                fetch(page)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ProfileRepository.PrivateResult.Failed
            }
            if (g != generation) return@launch        // 已经被更新的一次请求取代：晚到的结果不作数
            loading = false
            when (r) {
                is ProfileRepository.PrivateResult.Ok -> {
                    if (page == 1) {
                        rows.clear()
                        rows.addAll(r.value)
                        hasMore = r.value.isNotEmpty()
                        nextPage = 2
                        state = if (rows.isEmpty()) UiState.Empty(MY_REPLIES_EMPTY_TEXT)
                        else UiState.Data(rows.toList())
                    } else {
                        // 翻页期间新发的回复会把后面的行往前顶，下一页开头几条可能与已加载的重复：同一条只出一次
                        val known = rows.map { it.pid to it.tid }.toHashSet()
                        rows.addAll(r.value.filter { (it.pid to it.tid) !in known })
                        hasMore = r.value.isNotEmpty()
                        nextPage = page + 1
                        state = UiState.Data(rows.toList())
                    }
                }
                ProfileRepository.PrivateResult.AuthExpired ->
                    state = if (page == 1) UiState.AuthRequired
                    else UiState.Stale(rows.toList(), "登录已过期，请重新登录")
                ProfileRepository.PrivateResult.Failed ->
                    state = if (page == 1) UiState.RetryableError("我的回复加载失败，可重试")
                    else UiState.Stale(rows.toList(), "下一页加载失败，可重试")
            }
        }
    }
}

const val MY_REPLIES_EMPTY_TEXT = "还没有回复过"

/** 列表行上「我的回复」那一行字（纯函数，JVM 可测）：@某人 + 回复正文；只有图没有字时写「［图片］」 */
fun replyLine(row: ProfileRepository.MyReplyRow): String {
    val body = row.text.trim().ifEmpty { if (row.pics.isNotEmpty()) "［图片］" else "" }
    val lead = row.lead?.trim().orEmpty()
    return listOf(lead, body).filter { it.isNotEmpty() }.joinToString(" ")
}

/** 行首的那一行小字：板块 · 日期（缺哪个就不写哪个） */
fun replyMeta(row: ProfileRepository.MyReplyRow): String =
    listOfNotNull(row.forumName?.takeIf { it.isNotBlank() }, row.timeText?.takeIf { it.isNotBlank() })
        .joinToString(" · ")

/**
 * 行的第二行（批 V1-b，纯函数，JVM 可测）：所回帖的标题在前，板块与日期跟在后面；哪一样没有就不写哪一样，都没有是空串。
 * 原来的写法是「板块 · 日期」压在内容上面（overline）、所回帖单独在下面——内容不是第一行。
 */
fun replySecondLine(row: ProfileRepository.MyReplyRow): String =
    listOfNotNull(
        row.excerpt?.trim()?.takeIf { it.isNotEmpty() }?.let { "所回帖：$it" },
        replyMeta(row).takeIf { it.isNotEmpty() },
    ).joinToString("　")

/** 合成夹具（调试包 profileFake=data）：第 1 页 5 条、第 2 页 3 条、再往后没有了。帖子编号用远离真实编号的 99 亿段，点到也不会打开真帖 */
internal fun syntheticMyReplies(page: Int): List<ProfileRepository.MyReplyRow> = when (page) {
    1 -> listOf(
        ProfileRepository.MyReplyRow(
            pid = 9900000101, tid = 9900000001, forumName = "卫星区（合成）", timeText = "11-25",
            lead = "@某人（合成）", text = "这一段才是我回复的内容，一二三四五六七八九十十一十二十三十四",
            pics = listOf("https://bbs.sdgun.com.cn/data/attachment/common/d6/common_39_icon.jpg"),
            excerpt = "（合成）所回帖子的摘要主楼正文开头[表情]后面还有字",
        ),
        ProfileRepository.MyReplyRow(
            pid = 9900000102, tid = 9900000002, forumName = "水区（合成）", timeText = "12-01",
            lead = null, text = "第二条：没有 @ 人、没有图的回复", pics = emptyList(), excerpt = "纯文字摘要 &<>",
        ),
        ProfileRepository.MyReplyRow(
            pid = 9900000103, tid = 9900000003, forumName = null, timeText = "12-02",
            lead = null, text = "", pics = listOf("https://bbs.sdgun.com.cn/static/image/common/logo.png"),
            excerpt = "（合成）第三条：只回了一张图",
        ),
        ProfileRepository.MyReplyRow(
            pid = 9900000104, tid = 9900000004, forumName = "交易区（合成）", timeText = null,
            lead = "@甲（合成）", text = "第四条：回复某人的某一楼", pics = emptyList(), excerpt = null,
        ),
        ProfileRepository.MyReplyRow(
            pid = 9900000105, tid = 9900000005, forumName = "新手区（合成）", timeText = "12-03",
            lead = null, text = "第五条：第一页的最后一条回复", pics = emptyList(), excerpt = "（合成）摘要",
        ),
    )
    2 -> (6..8).map { i ->
        ProfileRepository.MyReplyRow(
            pid = 9900000100L + i, tid = 9900000010L + i, forumName = "第二页（合成）", timeText = "12-0$i",
            lead = null, text = "第二页的第 ${i - 5} 条回复", pics = emptyList(), excerpt = "（合成）第二页的摘要",
        )
    }
    else -> emptyList()
}

/**
 * 「我的回复」页：板块 · 日期 / 我的回复 / 所回帖的摘要；点一行进帖子并定位到那条回复。
 * 第一页的失败、空态、登录过期各占一屏；有数据之后（含下一页失败）列表在上、提示吸顶。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyRepliesPage(
    state: UiState<List<ProfileRepository.MyReplyRow>>,
    loading: Boolean,
    hasMore: Boolean,
    onBack: () -> Unit,
    onOpen: (ProfileRepository.MyReplyRow) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    /** 登录过期时的去处（2026-12-12，独立复审 R8-12）：接了就写「去登录」、真的去登录页；null = 只能返回 */
    onLogin: (() -> Unit)? = null,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("我的回复") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when (state) {
                is UiState.InitialLoading, is UiState.Refreshing -> Center("加载中…")
                is UiState.Empty -> Center(state.message ?: MY_REPLIES_EMPTY_TEXT)
                is UiState.RetryableError -> Center(state.error, "重试", onRetry)
                // 按钮原来写「返回去登录」、做的只是返回（2026-12-12，R8-12）
                is UiState.AuthRequired ->
                    if (onLogin != null) Center("登录后可查看我的回复", "去登录", onLogin)
                    else Center("登录后可查看我的回复", "返回去登录", onBack)
                is UiState.PermissionDenied -> Center(state.message)

                is UiState.Data, is UiState.Stale -> {
                    val rows = (state as? UiState.Data)?.value
                        ?: (state as UiState.Stale).stale
                    val staleMessage = (state as? UiState.Stale)?.error
                    // 旧回复还在，刷新没成功的提示是低强调的一条（批 V1-b 第 9 条）
                    PinnedStaleNote(message = staleMessage, onRetry = onLoadMore)
                    LazyColumn(Modifier.fillMaxSize()) {
                        itemsIndexed(rows, key = { i, r -> "${r.tid}_${r.pid}_$i" }) { _, row ->
                            MyReplyRowView(row, onOpen)
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        }
                        item(key = "footer") {
                            Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                when {
                                    loading -> Text("加载中…", style = MaterialTheme.typography.bodyMedium)
                                    hasMore -> TextButton(onClick = onLoadMore) { Text("加载更多") }
                                    else -> Text("没有更多了", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Center(text: String, button: String? = null, onClick: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        if (button != null && onClick != null) {
            Button(onClick = onClick, modifier = Modifier.padding(top = 12.dp)) { Text(button) }
        }
    }
}

@Composable
private fun MyReplyRowView(row: ProfileRepository.MyReplyRow, onOpen: (ProfileRepository.MyReplyRow) -> Unit) {
    // 批 V1-b（审查报告 §二十八.4 第 5 条）：回复的内容是第一行；板块与日期挪到第二行，和所回帖写在一起——
    // 此前它们是压在内容上面的小字（overline），一行回复先看到的是「板块 · 日期」
    ListItem(
        headlineContent = {
            Text(
                replyLine(row).ifEmpty { "（没有内容）" },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            Column {
                if (row.pics.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // 最多带 9 张图；列表行里给前 3 张缩略图，再多进帖子看
                        row.pics.take(3).forEach { url ->
                            RemoteImage(
                                url = url,
                                modifier = Modifier.size(48.dp).clip(io.github.deserthouse.sdgun.core.designsystem.SdShape.thumb)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                shape = io.github.deserthouse.sdgun.core.designsystem.SdShape.thumb,
                                contentDescription = "回复图片",
                                maxEdge = 160,
                            ) {}
                        }
                    }
                }
                Text(
                    replySecondLine(row),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        modifier = Modifier.fillMaxWidth().clickable { onOpen(row) },
    )
}
