package io.github.deserthouse.sdgun.feature.profile

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import kotlinx.coroutines.launch
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.core.model.WriteUi
import io.github.deserthouse.sdgun.core.model.WriteUiPhase
import io.github.deserthouse.sdgun.data.repository.ProfileRepository

/**
 * U3-b（F18/19）：访客/浏览历史/关注三列表页 + 收藏页（合成先行）。
 * 读接口在库（myVisitor/myViewUser/myFollowUserList）但真实数据需凭据——
 * 合成三态（设置 debug 区 profileFake）保证路由/权限/导航可走查，真实接入为增量。
 * 收藏页的真实读链（userCollectList，首页 / 加载更多 / 取消收藏）在 MainActivity 的 profile/collect 路由里，
 * 这里只放它的夹具、空态文案和首屏判定。（2026-12-09 前这里还有一个没人调用的 collectLoader，写着「待接口接入」——
 * 对照官方清单打勾时被它误导过一次，已删。）
 */

// 列表页的标题 = 「我的」页上打开它的那个入口的名字（PeopleScaffold 的 title 取 kind.title）。批 V1-b 收尾（发布轮 2 核发布说明时发现）：
// 入口叫「关注」、页面标题写「关注中」；入口叫「访问过的用户」、页面标题写「浏览历史」（还容易被当成帖子的浏览记录）——两处改成与入口同名。
// JVM 锁：BatchV1bTest「第5条」对每个带 kind 的入口断言 label == kind.title
enum class PeopleKind(val title: String) {
    VISITORS("访客"),
    HISTORY("访问过的用户"),
    FOLLOWS("关注"),
    FANS("粉丝"),
    FOLLOWING("关注"),
}

data class PeoplePageData(val people: List<ProfileRepository.PersonItem>)

/** 收藏项（帖子维度，与 PersonItem 异形）；tid<=0=合成夹具，点击禁用；link=真链行外开 */
data class CollectItem(
    val tid: Long,
    val title: String,
    val extra: String?,
    val link: String? = null,
    /** Q2：收藏记录 id（userCollectList 行 id 键）——collectDelete GET id 依赖；空=合成/旧缓存不可删 */
    val recordId: String = "",
)

data class CollectPageData(val items: List<CollectItem>)

/**
 * 装载器工厂：合成三态/游客门/真实读链的唯一决策点（JVM 可测=PeopleLoaderTest）。
 * fakeMode: off/data/empty/error（AppPrefs.profileFake，仅 debug 暴露切换）。
 */
fun peopleLoader(
    kind: PeopleKind,
    token: String?,
    fakeMode: String,
    // Q4（A0-6）：三型结果——AuthExpired→AuthRequired 引导重登（不串私有内容不误导重试）
    fetchReal: suspend (String) -> ProfileRepository.PrivateResult<List<ProfileRepository.PersonItem>>,
): suspend () -> UiState<PeoplePageData> = {
    when {
        // 调试包注入过「登录过期」（DebugFaultStore.AUTH）：这一次按登录失效呈现，上机核「登录过期时的去处」用
        fakeMode == "data" && io.github.deserthouse.sdgun.core.model.DebugFaultStore.takeAuthExpiry() -> UiState.AuthRequired
        fakeMode == "data" -> UiState.Data(PeoplePageData(syntheticPeople(kind)))
        fakeMode == "empty" -> UiState.Empty("暂无内容")
        fakeMode == "error" -> UiState.RetryableError("（合成）加载失败，可重试")
        token.isNullOrBlank() -> UiState.AuthRequired
        else -> when (val r = fetchReal(token)) {
            is ProfileRepository.PrivateResult.Ok -> when {
                r.value.isEmpty() -> UiState.Empty("暂无内容")
                else -> UiState.Data(PeoplePageData(r.value))
            }
            ProfileRepository.PrivateResult.AuthExpired -> UiState.AuthRequired
            ProfileRepository.PrivateResult.Failed -> UiState.RetryableError("加载失败，可重试")
        }
    }
}

/** A-3（AD03）：收藏空态的文案——真实读链与合成模式共用一句 */
const val COLLECT_EMPTY_TEXT = "暂无收藏"

/**
 * A-3（AD03）：收藏第一页取回来之后的状态。第一页就是空的 → 空态卡「暂无收藏」；
 * 此前不管有没有行都当成「有数据」，页面上只剩一个标题。纯函数，JVM 可测。
 */
fun collectFirstPageState(rows: List<CollectItem>): UiState<CollectPageData> =
    if (rows.isEmpty()) UiState.Empty(COLLECT_EMPTY_TEXT) else UiState.Data(CollectPageData(rows))

/**
 * 批 4R-b（审查报告 §二十七 F08）：收藏列表尾部的几个判法。此前「加载更多」是 LazyColumn 的同级兄弟——
 * 列表占满高度时它分不到地方；下一页失败送了 Stale、容器没有这一支（整页空白）；移掉最后一项得到的是一份空的 Data；
 * 「待核对」的行被当成移除中，按钮一直是「…」。纯函数，JVM 可测。
 */
object CollectTail {
    enum class After { LOAD_MORE, EMPTY, KEEP }

    /** 移除一行之后列表怎么办：屏上一行不剩、还有下一页 → 去取下一页；一行不剩、也没有下一页 → 回到统一的空态；还有行 → 不动 */
    fun afterRemove(rowsLeft: Int, hasMore: Boolean): After = when {
        rowsLeft > 0 -> After.KEEP
        hasMore -> After.LOAD_MORE
        else -> After.EMPTY
    }

    /** 行上那个按钮的字：待核对不再是「…」 */
    fun rowLabel(ui: WriteUi?): String = when (ui?.phase) {
        WriteUiPhase.Pending -> "…"
        WriteUiPhase.Verify -> "待核对"
        else -> "取消收藏"
    }

    /** 行上那个按钮能不能点：只有提交中不能点；待核对的能点——点了重新打开核对 */
    fun busy(ui: WriteUi?): Boolean = ui?.phase == WriteUiPhase.Pending

    /** 这一行没取消成的原因（站方明确拒绝）；没有 = null */
    fun rowError(ui: WriteUi?): String? =
        if (ui?.phase == WriteUiPhase.Failed) ui.reason ?: "没有取消成" else null
}

/** A-3（AD03）：本人粉丝 / 关注列表的路由——必须带上当前登录身份的用户编号（不带的话列表页拿到 0 去请求，直接报错）。纯函数，JVM 可测。 */
fun selfPeopleRoute(kind: PeopleKind, uid: Long): String = "profile/people/${kind.name}?uid=$uid"

/** 合成夹具：与真实 PersonItem 同形（tid/userId 为假值，仅 debug 合成模式可见） */
private fun syntheticPeople(kind: PeopleKind): List<ProfileRepository.PersonItem> {
    val extraPrefix = when (kind) {
        PeopleKind.VISITORS -> "访问于 "
        PeopleKind.HISTORY -> "浏览于 "
        PeopleKind.FOLLOWS -> "关注于 "
        PeopleKind.FANS -> "粉丝 "
        PeopleKind.FOLLOWING -> "关注于 "
    }
    return (1..4).map { i ->
        ProfileRepository.PersonItem(
            userId = -(100L + i),  // 负值=合成标记，真实 uid 恒正
            name = "合成用户$i（${kind.title}）",
            head = null,
            extra = extraPrefix + "2026-10-2$i",
        )
    }
}

/** 通用八态渲染（F18/19 四页共用）：AuthRequired 给登录引导文案 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> PeopleScaffold(
    title: String,
    state: UiState<T>,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    /** 登录要登录时的去处（2026-12-12，R8-12）；null = 只能返回，按钮照旧写「返回去登录」 */
    onLogin: (() -> Unit)? = null,
    listContent: @Composable (T) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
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
                is UiState.InitialLoading -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) { Text("加载中…", style = MaterialTheme.typography.bodyLarge) }

                is UiState.Empty -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) { Text(state.message ?: "暂无内容", style = MaterialTheme.typography.bodyLarge) }

                is UiState.RetryableError -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(state.error, style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = onRetry, modifier = Modifier.padding(top = 12.dp)) {
                        Text("重试")
                    }
                }

                is UiState.AuthRequired -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("登录后可查看${title}", style = MaterialTheme.typography.bodyLarge)
                    // 2026-12-12（独立复审 R8-12）：按钮原来写「返回去登录」、做的只是返回——退回上一页往往还停在持着过期令牌的页面上。
                    // 接了去登录的动作就写「去登录」、真的去登录页（登录成功回到这一页，按新的令牌重取）；没接的照旧只能返回
                    Button(onClick = onLogin ?: onBack, modifier = Modifier.padding(top = 12.dp)) {
                        Text(if (onLogin != null) "去登录" else "返回去登录")
                    }
                }

                is UiState.Data<*> -> {
                    @Suppress("UNCHECKED_CAST")
                    listContent(state.value as T)
                }

                // 批 4R-b（F08）：带着旧行的失败（下一页没取到）——旧行照旧列出来，尾部给重试。
                // 此前落到最后的 else，整页空白
                is UiState.Stale<*> -> {
                    @Suppress("UNCHECKED_CAST")
                    listContent(state.stale as T)
                }

                else -> {}
            }
        }
    }
}

/** 访客/历史/关注列表体 */
@Composable
fun PeopleListBody(
    data: PeoplePageData,
    onOpenUser: ((Long) -> Unit)? = null,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 6.dp),
    ) {
        items(data.people) { p ->
            // A2-3 前半：真实行（userId>0）可下钻他人主页；合成行（负 id）禁点
            val clickable = onOpenUser != null && p.userId > 0
            ListItem(
                leadingContent = {
                    // A0-1：真头像（接口的 head 字段），没有才退回首字母圆标
                    io.github.deserthouse.sdgun.core.image.UserAvatar(
                        url = p.head, name = p.name, sizeDp = 40.dp, uid = p.userId,
                    )
                },
                headlineContent = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = { p.extra?.let { Text(it) } },
                modifier = Modifier.fillMaxWidth()
                    .then(
                        if (clickable) Modifier.clickable { onOpenUser?.invoke(p.userId) }
                        else Modifier,
                    ),
            )
        }
    }
}

/**
 * 收藏列表体：tid>0 才可跳帖（合成夹具 tid=0 禁点击）；Q2：recordId 非空行可取消收藏。
 * 批 4R-b（F08）：「加载更多 / 下一页失败的重试」放进同一个 LazyColumn 的尾项；行上写明没取消成的原因，
 * 「待核对」的行能点（点了重新打开核对）。
 */
@Composable
fun CollectListBody(
    data: CollectPageData,
    onOpenThread: (Long) -> Unit,
    onOpenUrl: ((String) -> Unit)? = null,
    onRemove: ((CollectItem) -> Unit)? = null,
    /** 每一行的取消收藏到了哪一步（按记录编号） */
    removeUi: Map<String, WriteUi> = emptyMap(),
    /** 点「待核对」：重新打开核对 */
    onVerify: ((CollectItem) -> Unit)? = null,
    hasMore: Boolean = false,
    loadingMore: Boolean = false,
    /** 下一页没取到时的说明；null = 没有失败 */
    appendError: String? = null,
    onLoadMore: () -> Unit = {},
) {
    // 2026-12-10（R7-01）：真实行的 tid 一律是 0，key 不能再取「tid_标题」——两篇同标题的收藏同时上屏即崩。
    // 有记录编号的用编号，没有的（合成行）用标题，再经 ListKeys 去重（列表的内容作用域不是组合作用域，key 在外面算好）
    val keys = io.github.deserthouse.sdgun.core.designsystem.rememberListKeys(data.items) {
        it.recordId.ifBlank { it.title }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(data.items, key = { i, _ -> keys[i] }) { _, c ->
            val ui = removeUi[c.recordId]
            Card(
                modifier = Modifier.fillMaxWidth(),
                enabled = c.tid > 0 || c.link != null,
                onClick = {
                    when {
                        c.tid > 0 -> onOpenThread(c.tid)
                        c.link != null && onOpenUrl != null -> onOpenUrl(c.link)
                    }
                },
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c.title, style = MaterialTheme.typography.titleSmall)
                        c.extra?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        // 没取消成的原因写在这一行底下（此前只留在调用方的状态里，行上看不到）
                        if (c.recordId.isNotBlank()) CollectTail.rowError(ui)?.let { reason ->
                            Text(
                                "没取消成：$reason",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    // Q2：取消收藏（jadx OperationHelper.collectDelete GET id）——
                    // 删除是破坏性动作，走确认对话框（调用方管理），行内：提交中「…」/ 待核对「待核对」（能点）/ 其余「取消收藏」
                    if (c.recordId.isNotBlank() && onRemove != null) {
                        val verify = ui?.phase == WriteUiPhase.Verify
                        TextButton(
                            onClick = { if (verify) onVerify?.invoke(c) else onRemove(c) },
                            enabled = !CollectTail.busy(ui),
                        ) { Text(CollectTail.rowLabel(ui), style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }
        // 尾项：加载更多 / 下一页失败的重试。跟行在同一个 LazyColumn 里，列表再长也分得到地方
        if (hasMore || appendError != null) {
            item(key = "collect_tail") {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (appendError != null) {
                        Text(
                            appendError,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (hasMore) {
                        TextButton(onClick = onLoadMore, enabled = !loadingMore) {
                            Text(if (loadingMore) "加载中…" else if (appendError != null) "重试" else "加载更多")
                        }
                    }
                }
            }
        }
    }
}


/** N1/A2-3：他人主页（getUserInfo POST id= 官方契约复用；错误态诚实，不冒充空）；
 *  Q2：关注/取消关注（fansAdd/removeRelation GET user_id，jadx UserHomeFragment 同构） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserProfilePage(
    uid: Long,
    state: UiState<ProfileRepository.UserProfile>,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    /** WP3/A1104-S01：AuthRequired 相位的去登录动作（null=仅返回） */
    onLogin: (() -> Unit)? = null,
    /** X2/A1104-F18：用户帖子行点击→原生帖页（null=不可点） */
    onOpenThread: ((Long) -> Unit)? = null,
    /** A3/A1104-F13：粉丝/关注列表入口（null=不显示） */
    onOpenPeople: ((io.github.deserthouse.sdgun.feature.profile.PeopleKind) -> Unit)? = null,
    /** X2：读 token（用户帖子列表需登录态） */
    apiToken: String = "",
    /** relation_status（null=响应未携带→不渲染关注钮，诚实未知） */
    following: Boolean? = null,
    followState: io.github.deserthouse.sdgun.core.model.WriteUi =
        io.github.deserthouse.sdgun.core.model.WriteUi(),
    onFollowToggle: (() -> Unit)? = null,
    /** 调试版合成模式（U3-b 同款）：给了就不联网，直接列出这几篇（装机走查「资料页 → 他另一帖 → 返回原楼层」用） */
    syntheticThreads: List<ProfileRepository.UserThreadRow>? = null,
    /** A0-7：帖 / 粉丝 / 关注 计数（登录态从 userHome 取；没有就不显示这一行） */
    counts: ProfileRepository.UserCounts? = null,
    /** A0-6：游客的出路——用内置网页容器看论坛的公开个人空间（游客读得到） */
    onOpenWebProfile: (() -> Unit)? = null,
    /** 批 6 ④（审查报告 §四十三）：拉黑——关注按钮右边的那个按钮；null = 不画（游客、本人、名单没读到） */
    block: BlockControl? = null,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("用户主页", maxLines = 1) },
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
            when (val st = state) {
                is UiState.InitialLoading -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) { Text("加载中…", style = MaterialTheme.typography.bodyLarge) }

                is UiState.AuthRequired -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    // A0-6：游客读不到接口里的资料（服务端拒绝），但论坛网页的公开个人空间游客看得到——给这条路
                    Text("登录后可查看完整资料", style = MaterialTheme.typography.bodyLarge)
                    // 批 V1-b（审查报告 §二十八.4 第 6 条）：原来两个都是实心按钮、一样重——主次分开：登录是主按钮，
                    // 网页版是文字按钮，下面一行说明它能看到什么
                    onLogin?.let { login ->
                        Button(onClick = login, modifier = Modifier.padding(top = 16.dp)) { Text("去登录") }
                    }
                    onOpenWebProfile?.let { open ->
                        TextButton(onClick = open, modifier = Modifier.padding(top = 4.dp)) { Text("用网页版查看") }
                        Text(
                            "不登录也能看：打开论坛网页版里公开的个人空间",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                is UiState.RetryableError -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(st.error, style = MaterialTheme.typography.bodyLarge)
                    TextButton(onClick = onRetry, modifier = Modifier.padding(top = 12.dp)) {
                        Text("重试")
                    }
                }

                is UiState.Data<*> -> {
                    val u = st.value as ProfileRepository.UserProfile
                    // 批 4R-b（审查报告 §二十七 F10）：头部、关系入口、帖子和尾部提示进同一个 LazyColumn——
                    // 此前是一个不滚动的 Column、帖子逐条画：签名长、帖子多时看不到最后一条，帖子取失败也没有重试
                    var threadRows by remember(u.userId) {
                        mutableStateOf<List<ProfileRepository.UserThreadRow>?>(null)
                    }
                    var threadsLoading by remember(u.userId) { mutableStateOf(true) }
                    var threadsRetry by remember(u.userId) { mutableStateOf(0) }
                    LaunchedEffect(u.userId, threadsRetry, syntheticThreads) {
                        threadsLoading = true
                        val tok = apiToken
                        threadRows = if (syntheticThreads != null) {
                            syntheticThreads
                        } else {
                            val r = ProfileRepository.fetchUserThreads(tok, u.userId, 1)
                            when (r) {
                                is ProfileRepository.PrivateResult.Ok -> r.value
                                else -> null
                            }
                        }
                        threadsLoading = false
                    }
                    val rowsNow = threadRows
                    val threadKeys = remember(rowsNow) {
                        io.github.deserthouse.sdgun.core.designsystem.ListKeys.of(rowsNow.orEmpty()) { it.tid.toString() }
                    }
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "head") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // A0-7：用户页头像用真图（此前只有首字母圆标）
                                io.github.deserthouse.sdgun.core.image.UserAvatar(
                                    url = u.head, name = u.name, sizeDp = 56.dp, uid = u.userId,
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(u.name, style = MaterialTheme.typography.headlineSmall)
                            }
                        }
                        // A0-7：计数行
                        item(key = "counts") {
                            counts?.let { c ->
                                Text(
                                    listOfNotNull(
                                        c.threads?.let { "帖 $it" },
                                        c.fans?.let { "粉丝 $it" },
                                        c.following?.let { "关注 $it" },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        // Q2：关注 toggle（S03 同款相位纪律：Pending 禁点；Failed 显错不翻状态；
                        // Unknown→Verify 由调用方核对对话框把关后重发）
                        // 批 6 ④：拉黑的按钮画在同一行的右边（[block]；它自己的一行理由 / 那一句画在这一行下面）。
                        // 关注不画的时候（响应没带 relation_status）拉黑照画——两样各看各的前提
                        item(key = "follow") {
                            val followShown = following != null && onFollowToggle != null
                            if (followShown || block != null) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    if (followShown) {
                                        Button(
                                            onClick = onFollowToggle!!,
                                            enabled = followState.phase != WriteUiPhase.Pending,
                                        ) {
                                            Text(
                                                when (followState.phase) {
                                                    WriteUiPhase.Pending -> "…"
                                                    else -> if (following!!) "取消关注" else "关注"
                                                },
                                            )
                                        }
                                        followState.reason?.let {
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                it,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.error,
                                                // 理由只占它要的宽度：右边还有拉黑的按钮时让得出地方
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                        }
                                        if (followState.reason == null && block != null) Spacer(Modifier.weight(1f))
                                    }
                                    block?.let {
                                        UserBlockButtons(
                                            it,
                                            modifier = if (followShown) Modifier else Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }
                        item(key = "meta") {
                            u.groupName?.let { Text("用户组：$it", style = MaterialTheme.typography.bodyMedium) }
                            u.score?.let { Text("积分：$it", style = MaterialTheme.typography.bodyMedium) }
                            u.sign?.let {
                                Text(
                                    "签名：$it", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        }
                        // A3/A1104-F13：粉丝/关注入口行
                        item(key = "people") {
                            if (onOpenPeople != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    TextButton(onClick = { onOpenPeople.invoke(
                                        PeopleKind.FANS) }) {
                                        Text("粉丝")
                                    }
                                    TextButton(onClick = { onOpenPeople.invoke(
                                        PeopleKind.FOLLOWING) }) {
                                        Text("关注")
                                    }
                                }
                            }
                        }
                        item(key = "threads_title") {
                            Text("TA 的帖子", style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(top = 8.dp))
                        }
                        // X2/A1104-F18：用户帖子列表（userForumOrShowPage，owner 加载）
                        when {
                            threadsLoading -> item(key = "threads_loading") {
                                Text("加载中…", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            rowsNow == null -> item(key = "threads_failed") {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("帖子加载失败", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error)
                                    TextButton(onClick = { threadsRetry++ }) { Text("重试") }
                                }
                            }
                            rowsNow.isEmpty() -> item(key = "threads_empty") {
                                Text("暂无帖子", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            else -> itemsIndexed(rowsNow, key = { i, row -> threadKeys[i] }) { _, row ->
                                Text(
                                    row.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable { onOpenThread?.invoke(row.tid) }
                                        .padding(vertical = 4.dp),
                                )
                            }
                        }
                    }
                }

                else -> {}
            }
        }
    }
}


/** N1/A2-4：本地帖阅读历史页（条目可点回帖、可单条移除；纯本机存储）。
 *  批 V2（审查报告 §三十四 34.3 A8）：移除之后底部一条「已移除 · 撤销」（5 秒）——[undoTick] 每移除一条加一，
 *  [onUndoRemove] 把刚移除的那一条按原来的时间写回去 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalHistoryPage(
    entries: List<io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.Entry>,
    onBack: () -> Unit,
    onOpenThread: (Long) -> Unit,
    onRemove: (Long) -> Unit,
    onUndoRemove: () -> Unit = {},
    undoTick: Int = 0,
) {
    val snackbar = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() }
    androidx.compose.runtime.LaunchedEffect(undoTick) {
        if (undoTick == 0) return@LaunchedEffect
        // 停 5 秒：自己掐时间（M3 的 Short 是 4 秒、Long 是 10 秒）；点了「撤销」把那一条写回去
        val shown = launch {
            if (snackbar.showSnackbar(message = "已移除", actionLabel = "撤销", duration = androidx.compose.material3.SnackbarDuration.Indefinite) ==
                androidx.compose.material3.SnackbarResult.ActionPerformed) {
                onUndoRemove()
            }
        }
        kotlinx.coroutines.delay(5_000)
        shown.cancel()
        snackbar.currentSnackbarData?.dismiss()
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { androidx.compose.material3.SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                // 批 4R-c：游客的入口叫「最近浏览」，这一页与登录后的那一行跟着改成同一个名字（原先叫「帖子历史」）
                title = { Text("最近浏览") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        if (entries.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                io.github.deserthouse.sdgun.core.designsystem.EmptyState(
                    title = "还没有浏览记录",
                    hint = "打开过的帖子会记录在这里（只记在这台设备上）",
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                items(entries, key = { it.tid }) { e ->
                    ListItem(
                        headlineContent = { Text(e.title, maxLines = 2) },
                        supportingContent = {
                            Text("阅读于 " + io.github.deserthouse.sdgun.data.repository
                                .BoardListRepository.relativeTime(e.at.toString()))
                        },
                        modifier = Modifier.fillMaxWidth()
                            .clickable { onOpenThread(e.tid) },
                        trailingContent = {
                            TextButton(onClick = { onRemove(e.tid) }) { Text("移除") }
                        },
                    )
                }
            }
        }
    }
}
