package io.github.deserthouse.sdgun.feature.community

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.BoardListRepository
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import kotlinx.coroutines.launch

/**
 * Q5（A1-10）搜索原生页：圈子（allTopicSearch）+ 用户（userSearch）双通道。
 * 帖子全文搜索官方无 API（api_survey 定案）——页内给站内 H5 搜索入口（诚实桥接）。
 * fetch 函数注入（JVM 可测由 Repository 纯函数承担；本页=组装+状态）。
 */

/**
 * WP3/A1104-S04：搜索状态所有者——新意图取消旧请求 + seq 复核（晚结果不覆盖新意图）。
 * fetch 函数注入（JVM 反例：A 慢返回不覆盖 B）。
 */
class SearchOwner(private val scope: kotlinx.coroutines.CoroutineScope) {
    var mode by androidx.compose.runtime.mutableStateOf(0)  // 0=圈子 1=用户

    // 查询词的 setter 里做「清空 = 放弃这一轮」（2026-12-12，独立复审 R6-A04）：原来它是普通的状态，search() 对空词直接返回、
    // 结果态不动——搜过「没有结果」再把输入框清空，结果区还留着上一次的「未找到相关圈子」。现在写进来的是空白就复位
    private val _query = androidx.compose.runtime.mutableStateOf("")
    var query: String
        get() = _query.value
        set(value) {
            _query.value = value
            if (value.isBlank()) abandon()
        }

    /** 初始提示（两个页签各一句）；清空输入时回到这里 */
    private val idleTopics: UiState<List<BoardListRepository.TopicSearchRow>> = UiState.Empty("输入关键词搜索圈子")
    private val idleUsers: UiState<List<ProfileRepository.PersonItem>> = UiState.Empty("输入关键词搜索用户")

    var topics by androidx.compose.runtime.mutableStateOf(idleTopics)
    var users by androidx.compose.runtime.mutableStateOf(idleUsers)

    // 批 4R-b（审查报告 §二十七 F09）：每个页签各自记下最后提交上去的词。输入框是两个页签共用的——
    // 圈子搜了「甲」、切到用户搜「乙」、再切回圈子：输入框里是「乙」，圈子页签留着「甲」的结果，看着像「乙」没结果又有结果
    private val submitted = arrayOf("", "")

    /** 这个页签现在的结果是用哪个词搜出来的；没搜过（或已清空）= null */
    fun resultWordFor(tab: Int): String? = submitted[tab].ifBlank { null }

    /**
     * 页面上要写的那一句：这个页签有结果（或「未找到」），而输入框里的词已经不是结果用的那个——
     * 写明下面是哪个词的结果，不偷偷按新词再搜。没有可说的 = null。
     */
    fun staleNoteFor(tab: Int): String? {
        val st = if (tab == 0) topics else users
        if (st === idleTopics || st === idleUsers) return null
        if (st !is UiState.Data<*> && st !is UiState.Empty) return null
        val word = resultWordFor(tab) ?: return null
        return if (query.trim() == word) null else "下面是「$word」的结果；输入框里的词改了，点「搜索」看新的"
    }

    // 两个页签各用一个任务槽、各数各的序号（2026-12-10，独立复审 R8-06）。原来两边共用一个：圈子搜索还在路上时
    // 切到用户页签再搜，圈子里那一次被取消，「搜索中…」留在那儿没人再写它——切回去就一直转，也没有重试入口。
    private val jobs = arrayOfNulls<kotlinx.coroutines.Job>(2)
    private val seqs = listOf(
        java.util.concurrent.atomic.AtomicInteger(0),
        java.util.concurrent.atomic.AtomicInteger(0),
    )

    /**
     * 放弃这一轮：两个页签的结果都回到初始提示，在途的那一次作废（序号加一、任务取消——它晚到的结果不再落下来）。
     * 查询词是两个页签共用的，所以两边一起复位。
     */
    private fun abandon() {
        for (i in 0..1) {
            seqs[i].incrementAndGet()
            jobs[i]?.cancel()
            jobs[i] = null
        }
        topics = idleTopics
        users = idleUsers
        submitted[0] = ""
        submitted[1] = ""
    }

    fun search(
        searchTopics: suspend (String) -> List<BoardListRepository.TopicSearchRow>?,
        searchUsers: suspend (String) -> List<ProfileRepository.PersonItem>?,
    ) {
        val kw = query.trim()
        if (kw.isBlank()) return
        submitted[mode] = kw
        val mySeq = seqs[mode].incrementAndGet()
        jobs[mode]?.cancel()
        when (mode) {
            0 -> {
                topics = UiState.InitialLoading
                jobs[0] = scope.launch {
                    val r = searchTopics(kw)
                    if (seqs[0].get() != mySeq) return@launch  // 晚结果丢弃（WP3 反例）
                    topics = when (r) {
                        null -> UiState.RetryableError("圈子搜索失败，可重试")
                        else -> if (r.isEmpty()) UiState.Empty("未找到相关圈子")
                        else UiState.Data(r)
                    }
                }
            }
            1 -> {
                users = UiState.InitialLoading
                jobs[1] = scope.launch {
                    val r = searchUsers(kw)
                    if (seqs[1].get() != mySeq) return@launch
                    users = when (r) {
                        null -> UiState.RetryableError("用户搜索失败，可重试")
                        else -> if (r.isEmpty()) UiState.Empty("未找到相关用户")
                        else UiState.Data(r)
                    }
                }
            }
        }
    }
}

/**
 * A-10：合成模式下的用户搜索结果（设置 → 开发者 → 「合成个人数据」选「有数据」时用）。
 * 用户搜索要登录才能调真接口，自动化不碰真实账号——上机核「搜索结果里的头像是真图」用这份。
 * 头像借用两个公开板块图标的地址（本站图床上的真图）；编号给互不相同的负数——行不可点
 * （合成的人不该落到哪个真实用户的主页），列表的 key 也不会撞。
 */
internal fun syntheticSearchUsers(): List<ProfileRepository.PersonItem> = listOf(
    ProfileRepository.PersonItem(
        userId = -1L, name = "（合成）搜索结果·甲",
        head = "https://bbs.sdgun.com.cn/data/attachment/common/d6/common_39_icon.jpg", extra = null,
    ),
    ProfileRepository.PersonItem(
        userId = -2L, name = "（合成）搜索结果·乙",
        head = "https://picapp.sdgun.net/pic/20190610/qi_niu_1560146784064_892_99_667.png", extra = null,
    ),
    ProfileRepository.PersonItem(
        userId = -3L, name = "（合成）搜索结果·丙", head = null, extra = null,
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchPage(
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenUser: (Long) -> Unit,
    searchTopics: suspend (String) -> List<BoardListRepository.TopicSearchRow>?,
    searchUsers: suspend (String) -> List<ProfileRepository.PersonItem>?,
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val owner = remember { SearchOwner(scope) }

    fun runSearch() = owner.search(searchTopics, searchUsers)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("搜索", maxLines = 1) },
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
            // A-7（AD08）：输入法的搜索键、键盘上的回车、右边的「搜索」按钮走同一次提交（owner.search 里空词不提交）
            fun submit() = owner.search(searchTopics, searchUsers)
            OutlinedTextField(
                value = owner.query,
                onValueChange = { owner.query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    // 硬件键盘的回车：在预览阶段截下来直接提交，不再落进输入框（也不让输入法再触发一遍）
                    .onPreviewKeyEvent { e ->
                        val enter = e.key == Key.Enter || e.key == Key.NumPadEnter
                        if (enter) {
                            if (e.type == KeyEventType.KeyUp) submit()
                            true
                        } else {
                            false
                        }
                    },
                label = { Text(if (owner.mode == 0) "搜索圈子" else "搜索用户") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                trailingIcon = {
                    TextButton(onClick = { submit() }, enabled = owner.query.isNotBlank()) { Text("搜索") }
                },
            )
            TabRow(selectedTabIndex = owner.mode) {
                Tab(selected = owner.mode == 0, onClick = { owner.mode = 0 }, text = { Text("圈子") })
                Tab(selected = owner.mode == 1, onClick = { owner.mode = 1 }, text = { Text("用户") })
            }
            // 批 4R-b（F09）：结果还是上一个词的、输入框已经改了——写明下面是哪个词的结果
            owner.staleNoteFor(owner.mode)?.let { note ->
                Text(
                    note,
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when (owner.mode) {
                0 -> when (val st = owner.topics) {
                    is UiState.InitialLoading -> Column(
                        Modifier.fillMaxSize().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) { Text("搜索中…", style = MaterialTheme.typography.bodyLarge) }
                    is UiState.Empty -> EmptyHint(st.message ?: "暂无结果")
                    is UiState.RetryableError -> Column(
                        Modifier.fillMaxSize().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(st.error, style = MaterialTheme.typography.bodyLarge)
                        TextButton(onClick = { runSearch() }) { Text("重试") }
                    }
                    is UiState.Data<*> -> {
                        @Suppress("UNCHECKED_CAST")
                        val rows = st.value as List<BoardListRepository.TopicSearchRow>
                        // 2026-12-10（R7-01 同类）：同名的圈子不止一个，link 也可能是空的——原来的 key「link 或名字」撞上即崩
                        val keys = remember(rows) {
                            io.github.deserthouse.sdgun.core.designsystem.ListKeys.of(rows) { it.link ?: it.name }
                        }
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 4.dp),
                        ) {
                            itemsIndexed(rows, key = { i, _ -> keys[i] }) { _, row ->
                                ListItem(
                                    // A0-1：圈子图标 / 用户头像用真图（此前只有文字）
                                    leadingContent = {
                                        BoardIcon(url = row.icon, fallbackName = row.name)
                                    },
                                    headlineContent = { Text(row.name) },
                                    // 行下面的小字：板块树里找出来的板块写它所在的分组，站方圈子搜索的结果写 link
                                    supportingContent = { (row.hint ?: row.link)?.let { Text(it, maxLines = 1) } },
                                    // WP3/A1104-S04：圈行真实点击（link→openLink 链=TargetParser 原生升级）；
                                    // 缺 link 诚实禁点
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable(enabled = row.link != null) {
                                            row.link?.let(onOpenUrl)
                                        },
                                )
                            }
                        }
                    }
                    else -> {}
                }
                1 -> when (val st = owner.users) {
                    is UiState.InitialLoading -> Column(
                        Modifier.fillMaxSize().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) { Text("搜索中…", style = MaterialTheme.typography.bodyLarge) }
                    is UiState.Empty -> EmptyHint(st.message ?: "暂无结果")
                    is UiState.RetryableError -> Column(
                        Modifier.fillMaxSize().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(st.error, style = MaterialTheme.typography.bodyLarge)
                        TextButton(onClick = { runSearch() }) { Text("重试") }
                    }
                    is UiState.Data<*> -> {
                        @Suppress("UNCHECKED_CAST")
                        val found = st.value as List<ProfileRepository.PersonItem>
                        // 同一个人在结果里出现两次时两行的 key 相同即崩（2026-12-10，R7-01 同类）
                        val keys = remember(found) {
                            io.github.deserthouse.sdgun.core.designsystem.ListKeys.of(found) { it.userId.toString() }
                        }
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 4.dp),
                        ) {
                            itemsIndexed(found, key = { i, _ -> keys[i] }) { _, u ->
                                ListItem(
                                    leadingContent = {
                                        io.github.deserthouse.sdgun.core.image.UserAvatar(
                                            url = u.head, name = u.name, sizeDp = 40.dp, uid = u.userId,
                                        )
                                    },
                                    headlineContent = { Text(u.name) },
                                    supportingContent = { u.extra?.let { Text(it, maxLines = 1) } },
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable(enabled = u.userId > 0) { onOpenUser(u.userId) },
                                )
                            }
                            item(key = "user_hint") {
                                Text(
                                    "点击用户行进入其主页",
                                    Modifier.padding(16.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    else -> {}
                }
            }
            // 帖子全文搜索：官方无 API（api_survey 定案）——站内 H5 诚实桥接
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                TextButton(onClick = {
                    onOpenUrl("https://bbs.sdgun.com.cn/search.php?mod=forum&mobile=2")
                }) { Text("搜索帖子全文（打开网页版）→") }
            }
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) { Text(text, style = MaterialTheme.typography.bodyLarge) }
}
