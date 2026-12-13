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
import io.github.deserthouse.sdgun.data.repository.ProfileRepository

/**
 * U3-b（F18/19）：访客/浏览历史/关注三列表页 + 收藏页（合成先行）。
 * 读接口在库（myVisitor/myViewUser/myFollowUserList）但真实数据需凭据——
 * 合成三态（设置 debug 区 profileFake）保证路由/权限/导航可走查，真实接入为增量。
 * 收藏页的真实读链（userCollectList，首页 / 加载更多 / 取消收藏）在 MainActivity 的 profile/collect 路由里，
 * 这里只放它的夹具、空态文案和首屏判定。（2026-12-09 前这里还有一个没人调用的 collectLoader，写着「待接口接入」——
 * 对照官方清单打勾时被它误导过一次，已删。）
 */

enum class PeopleKind(val title: String) {
    VISITORS("访客"),
    HISTORY("浏览历史"),
    FOLLOWS("关注"),
    FANS("粉丝"),
    FOLLOWING("关注中"),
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

/** A-3（AD03）：本人粉丝 / 关注列表的路由——必须带上当前登录身份的用户编号（不带的话列表页拿到 0 去请求，直接报错）。纯函数，JVM 可测。 */
fun selfPeopleRoute(kind: PeopleKind, uid: Long): String = "profile/people/${kind.name}?uid=$uid"

/** 合成夹具：与真实 PersonItem 同形（tid/userId 为假值，仅 debug 合成模式可见） */
private fun syntheticPeople(kind: PeopleKind): List<ProfileRepository.PersonItem> {
    val extraPrefix = when (kind) {
        PeopleKind.VISITORS -> "访问于 "
        PeopleKind.HISTORY -> "浏览于 "
        PeopleKind.FOLLOWS -> "关注于 "
        PeopleKind.FANS -> "粉丝 "
        PeopleKind.FOLLOWING -> "关注中 "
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

/** 收藏列表体：tid>0 才可跳帖（合成夹具 tid=0 禁点击）；Q2：recordId 非空行可取消收藏 */
@Composable
fun CollectListBody(
    data: CollectPageData,
    onOpenThread: (Long) -> Unit,
    onOpenUrl: ((String) -> Unit)? = null,
    onRemove: ((CollectItem) -> Unit)? = null,
    removingIds: Set<String> = emptySet(),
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
                    }
                    // Q2：取消收藏（jadx OperationHelper.collectDelete GET id）——
                    // 删除是破坏性动作，走确认对话框（调用方管理），行内只在途/可用两态
                    if (c.recordId.isNotBlank() && onRemove != null) {
                        val removing = c.recordId in removingIds
                        TextButton(
                            onClick = { onRemove(c) },
                            enabled = !removing,
                        ) { Text(if (removing) "…" else "取消收藏", style = MaterialTheme.typography.labelSmall) }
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
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        onLogin?.let { login ->
                            Button(onClick = login) { Text("去登录") }
                        }
                        onOpenWebProfile?.let { open ->
                            Button(onClick = open) { Text("用网页版查看") }
                        }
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
                    Column(Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // A0-7：用户页头像用真图（此前只有首字母圆标）
                            io.github.deserthouse.sdgun.core.image.UserAvatar(
                                url = u.head, name = u.name, sizeDp = 56.dp, uid = u.userId,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(u.name, style = MaterialTheme.typography.headlineSmall)
                        }
                        // A0-7：计数行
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
                        // Q2：关注 toggle（S03 同款相位纪律：Pending 禁点；Failed 显错不翻状态；
                        // Unknown→Verify 由调用方核对对话框把关后重发）
                        if (following != null && onFollowToggle != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Button(
                                    onClick = onFollowToggle,
                                    enabled = followState.phase !=
                                        io.github.deserthouse.sdgun.core.model.WriteUiPhase.Pending,
                                ) {
                                    Text(
                                        when (followState.phase) {
                                            io.github.deserthouse.sdgun.core.model.WriteUiPhase.Pending -> "…"
                                            else -> if (following) "取消关注" else "关注"
                                        },
                                    )
                                }
                                followState.reason?.let {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        it,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        u.groupName?.let { Text("用户组：$it", style = MaterialTheme.typography.bodyMedium) }
                        u.score?.let { Text("积分：$it", style = MaterialTheme.typography.bodyMedium) }
                        u.sign?.let { Text("签名：$it", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        // X2/A1104-F18：用户帖子列表（userForumOrShowPage，owner 加载）
                        val ctx2 = androidx.compose.runtime.rememberCoroutineScope()
                        var threadRows by remember(u.userId) {
                            mutableStateOf<List<ProfileRepository.UserThreadRow>?>(null)
                        }
                        var threadsLoading by remember(u.userId) { mutableStateOf(true) }
                        var threadsRetry by remember(u.userId) { mutableStateOf(0) }
                        androidx.compose.runtime.LaunchedEffect(u.userId, threadsRetry, syntheticThreads) {
                            threadsLoading = true
                            val t = io.github.deserthouse.sdgun.core.session.SessionManager.store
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
                        // A3/A1104-F13：粉丝/关注入口行
                        if (onOpenPeople != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                TextButton(onClick = { onOpenPeople?.invoke(
                                    io.github.deserthouse.sdgun.feature.profile.PeopleKind.FANS) }) {
                                    Text("粉丝")
                                }
                                TextButton(onClick = { onOpenPeople?.invoke(
                                    io.github.deserthouse.sdgun.feature.profile.PeopleKind.FOLLOWING) }) {
                                    Text("关注")
                                }
                            }
                        }
                        Text("TA 的帖子", style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(top = 8.dp))
                        if (threadsLoading) {
                            Text("加载中…", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else when (val rows = threadRows) {
                            null -> Text("加载失败", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error)
                            else -> if (rows.isEmpty()) {
                                Text("暂无帖子", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else rows.forEach { row ->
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


/** N1/A2-4：本地帖阅读历史页（条目可点回帖、可单条移除；纯本机存储） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalHistoryPage(
    entries: List<io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.Entry>,
    onBack: () -> Unit,
    onOpenThread: (Long) -> Unit,
    onRemove: (Long) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("帖子历史") },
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
                    title = "暂无帖子历史",
                    hint = "打开过的帖子会记录在这里（仅本机保存）",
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
