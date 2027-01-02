package io.github.deserthouse.sdgun.feature.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.designsystem.ListKeys
import io.github.deserthouse.sdgun.core.designsystem.StateFace
import io.github.deserthouse.sdgun.core.designsystem.StateKind
import io.github.deserthouse.sdgun.core.image.UserAvatar
import io.github.deserthouse.sdgun.core.model.MutationState
import io.github.deserthouse.sdgun.core.mutation.MutationGateway
import io.github.deserthouse.sdgun.core.mutation.MutationKind
import io.github.deserthouse.sdgun.core.mutation.MutationRequest
import io.github.deserthouse.sdgun.core.mutation.MutationRunner
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 拉黑与黑名单（批 6 ④，审查报告 §四十一 / §四十三）。
 *
 * 事实（2027-01-02，41.1）：资料数据里没有「是否已拉黑」；名单整份在 `GET /mag/user/v1/User/blacks?p=1&step=1000`
 * （行 = user_id / name / head）。写 = `BLOCK_ADD` / `BLOCK_REMOVE`（POST 表单 black_id）。官方在启动与登录之后把整份名单
 * 取下来记在本机——本端第一次用到时取一次（进他人主页、进黑名单页），存在导航图之外（[BlacklistStore]），换号 / 登出清空。
 *
 * 画：他人主页头部、关注按钮右边一个文字按钮（登录了、不是本人、名单读到了才画——关注那条规矩：未知不画）；
 * 黑名单页每一行「解除拉黑」。两处确认都是对话框（官方也是对话框）。
 * 结果未知：字「待核对」锁住，点了出对话框，核对 = 重读名单以站方为准，**不重发**（与关注 / 加入板块同一口径）。
 */
sealed class BlockWrite {
    data object Idle : BlockWrite()
    data object Submitting : BlockWrite()
    /** [removing] = 被驳回的这一下是解除（true）还是拉黑（false） */
    data class Rejected(val removing: Boolean, val reason: String) : BlockWrite()
    data object Verify : BlockWrite()
}

object BlacklistLogic {
    const val BLOCK_LABEL = "拉黑"
    const val BLOCKED_LABEL = "已拉黑"
    const val PENDING_LABEL = "…"
    const val VERIFY_LABEL = "待核对"
    const val REMOVE_LABEL = "解除拉黑"
    const val CANCEL = "取消"

    // 官方的三句原话（jadx UserHomeActivity / BlackListActivity，审查报告 41.1）
    const val ADD_TITLE = "提示"
    const val ADD_TEXT = "拉黑用户后，ta将不能和你聊天、不能评论你的主题、不能访问你的主页"
    const val ADD_CONFIRM = "继续拉黑"
    const val REMOVE_TEXT = "是否把该用户移除黑名单？"
    const val REMOVE_CONFIRM = "确定"
    const val ADDED_NOTICE = "用户已加入黑名单"
    const val REMOVED_NOTICE = "已移出黑名单"

    const val VERIFY_TITLE = "结果待确认"
    const val VERIFY_CONFIRM = "重新取一次"

    const val EMPTY_TEXT = "还没有拉黑任何人"
    const val FAILED_TEXT = "黑名单加载失败"
    const val STALE_TEXT = "刷新失败，显示的是上一次的名单"

    /** 主页上那个按钮点一下做什么 */
    enum class Tap { CONFIRM_ADD, OPEN_LIST, VERIFY, NONE }

    /** 按钮画不画：登录了、有编号、不是本人、名单读到了（未知不画） */
    fun showsButton(loggedIn: Boolean, uid: Long, myUid: Long, loaded: Boolean): Boolean =
        loggedIn && uid > 0 && uid != myUid && loaded

    /** 点一下：在途不响应；待核对 = 出对话框；已拉黑 = 去黑名单页；其余 = 出确认框 */
    fun tap(blocked: Boolean, write: BlockWrite): Tap = when (write) {
        BlockWrite.Submitting -> Tap.NONE
        BlockWrite.Verify -> Tap.VERIFY
        else -> if (blocked) Tap.OPEN_LIST else Tap.CONFIRM_ADD
    }

    /** 主页上按钮的字：在途「…」、待核对「待核对」；驳回之后按站方的状态写；其余看拉黑没有 */
    fun label(blocked: Boolean, write: BlockWrite): String = when (write) {
        BlockWrite.Submitting -> PENDING_LABEL
        BlockWrite.Verify -> VERIFY_LABEL
        else -> if (blocked) BLOCKED_LABEL else BLOCK_LABEL
    }

    /** 名单页每一行的按钮能不能点、点了做什么 */
    enum class RowTap { CONFIRM_REMOVE, VERIFY, NONE }

    fun rowTap(write: BlockWrite): RowTap = when (write) {
        BlockWrite.Submitting -> RowTap.NONE
        BlockWrite.Verify -> RowTap.VERIFY
        else -> RowTap.CONFIRM_REMOVE
    }

    fun rowLabel(write: BlockWrite): String = when (write) {
        BlockWrite.Submitting -> PENDING_LABEL
        BlockWrite.Verify -> VERIFY_LABEL
        else -> REMOVE_LABEL
    }

    /** 按钮下面那一行：[error] = 红字（站方的理由）；平时不写 */
    data class Status(val text: String, val error: Boolean)

    /** 驳回的那一句：是哪一下失败了看 [write] 自己带的，不看作画的是哪一页（名单页上驳回的解除，再打开那个人的主页也在） */
    private fun failText(write: BlockWrite.Rejected): Status =
        Status(
            (if (write.removing) "解除失败，请再试一次" else "拉黑失败，请再试一次") +
                write.reason.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty(),
            error = true,
        )

    /** 主页上按钮下面的一行（纯函数）：驳回 → 理由；结果未知 → 一句；刚做成 → 站方的那句 */
    fun userStatus(write: BlockWrite, notice: String?): Status? = when (write) {
        is BlockWrite.Rejected -> failText(write)
        BlockWrite.Verify -> Status("拉黑结果待核对", error = false)
        BlockWrite.Submitting -> null
        BlockWrite.Idle -> notice?.let { Status(it, error = false) }
    }

    /** 名单页行下面的一行（纯函数） */
    fun rowStatus(write: BlockWrite): Status? = when (write) {
        is BlockWrite.Rejected -> failText(write)
        BlockWrite.Verify -> Status("解除结果待核对", error = false)
        else -> null
    }

    /** 待核对的那句：上一下是解除还是拉黑，看站方现在名单里有没有这个人 */
    fun verifyText(blocked: Boolean): String =
        if (blocked) "上一次解除请求站方没有明确答复。重新读一次名单，以站方说的为准。"
        else "上一次拉黑请求站方没有明确答复。重新读一次名单，以站方说的为准。"

    /** 请求：拉黑 = blackAdd、解除 = blackDelete，表单都只有 black_id。编号无效、没有令牌 = null（不发） */
    fun request(uid: Long, removing: Boolean, token: String): MutationRequest? {
        if (uid <= 0 || token.isBlank()) return null
        val kind = if (removing) MutationKind.BLOCK_REMOVE else MutationKind.BLOCK_ADD
        return MutationRequest(kind, mapOf("black_id" to "$uid"), token)
    }

    /** 黑名单页画哪一张脸（纯函数）：[loaded] = 名单读到过一次 */
    enum class Face { LIST, LOADING, FAILED, EMPTY }

    fun face(rows: Int, loading: Boolean, failed: Boolean, loaded: Boolean): Face = when {
        rows > 0 -> Face.LIST
        loading -> Face.LOADING
        failed -> Face.FAILED
        loaded -> Face.EMPTY
        else -> Face.LOADING
    }

    /** 一次写落定之后的样子：[write] = 相位，[notice] = 刚做成时站方的那句 */
    data class After(val write: BlockWrite, val notice: String?)

    fun after(state: MutationState, removing: Boolean): After = when (state) {
        // 确认：乐观的样子就是确认的样子，相位回 Idle；记一句站方的话
        is MutationState.Confirmed -> After(BlockWrite.Idle, if (removing) REMOVED_NOTICE else ADDED_NOTICE)
        // 驳回：撤回乐观的那一下、写理由；再点一次是重发
        is MutationState.Rejected -> After(BlockWrite.Rejected(removing, state.reason), null)
        // 结果未知：回到站方上次读到的样子、锁住；核对 = 重读，不重发
        MutationState.OutcomeUnknown -> After(BlockWrite.Verify, null)
        // 请求在途时登出 / 换号：这一下作废
        MutationState.Draft -> After(BlockWrite.Idle, null)
        else -> error("in flight: $state")
    }
}

/** 交给他人主页画的一个用户的拉黑 */
data class BlockControl(
    val blocked: Boolean,
    val write: BlockWrite,
    val onTap: () -> Unit,
    /** 刚做成时站方的那句（成功之后写在按钮下面，下一次点之前一直在） */
    val notice: String? = null,
)

/**
 * 黑名单，导航图之外持有：名单读一次全页都知道谁在名单里；写在落定时当场改这一份；换号 / 登出清空。
 * 读到的（站方那一份）与本地覆盖分开存：拉黑 = 本地加进去（[added]），解除 = 本地拿掉（[removed]）；乐观与确认是同一种覆盖。
 * 一趟读回来以它为准——这一趟开跑之前落定的覆盖都撤掉；在途的、开跑之后才落定的留着（与 ThreadFollowStore 同一种结构）。
 * [fakeMemory]：调试包的合成会话下「假服务记得的那一份名单」——拉黑确认了的记进去、解除确认了的拿掉；合成会话读它，不碰真接口。
 */
class BlacklistStore(
    private val scope: CoroutineScope,
    private val epochCap: () -> Int = { io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value },
    private val epochCurrent: (Int) -> Boolean = { c ->
        io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.isCurrent(c)
    },
    private val fetch: suspend (String) -> ProfileRepository.PrivateResult<List<ProfileRepository.PersonItem>> =
        { ProfileRepository.fetchBlacks(it) },
) {
    private val server = mutableStateMapOf<Long, ProfileRepository.PersonItem>()
    private val added = mutableStateMapOf<Long, ProfileRepository.PersonItem>()
    private val removed = mutableStateSetOf<Long>()
    private val writes = mutableStateMapOf<Long, BlockWrite>()
    private val settledAt = HashMap<Long, Int>()
    private val fakeMemory = mutableStateListOf<ProfileRepository.PersonItem>()
    private val fakeTracked = HashSet<Pair<Long, Boolean>>()

    var loaded by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var gen by mutableIntStateOf(0)
        private set

    /** 刚做成的那一句记在谁的头上；[removing] = 那一下是解除（名单页写它）还是拉黑（那个人的主页写它） */
    data class Notice(val uid: Long, val text: String, val removing: Boolean)

    var notice by mutableStateOf<Notice?>(null)
        private set

    /** 这个人在不在名单里；名单没读到 = null（未知） */
    fun blocked(uid: Long): Boolean? {
        if (!loaded) return null
        if (uid in removed) return false
        return uid in added || uid in server
    }

    fun write(uid: Long): BlockWrite = writes[uid] ?: BlockWrite.Idle

    /** 主页上按钮下面那一句：刚拉黑成了的那一句，只写在那个人的主页上 */
    fun noticeFor(uid: Long): String? =
        notice?.takeIf { it.uid == uid && !it.removing }?.text

    /** 名单页顶上那一句：刚移出黑名单的那一句 */
    fun removalNotice(): String? = notice?.takeIf { it.removing }?.text

    /** 现在画的名单：站方那一份（去掉本地拿掉的）+ 本地加进来的（也去掉本地又拿掉的） */
    fun rows(): List<ProfileRepository.PersonItem> =
        server.values.filter { it.userId !in removed } + added.values.filter { it.userId !in removed }

    /** 取一次名单（进黑名单页、核对）。[synthetic] = 调试包的合成会话——读假服务记得的那一份，不碰真接口 */
    fun load(token: String, synthetic: Boolean = false) {
        if (token.isBlank()) return
        val forGen = gen
        loading = true
        scope.launch {
            val r = if (synthetic) {
                ProfileRepository.PrivateResult.Ok(fakeMemory.toList())
            } else {
                fetch(token)
            }
            settle(r, forGen)
        }
    }

    /** 第一次用到时取一次（进他人主页）：在途的那一趟不重发；上一次没取到、再进来会再试 */
    fun ensureLoaded(token: String, synthetic: Boolean = false) {
        if (loaded || loading) return
        load(token, synthetic)
    }

    /** 一趟读回来了（JVM 直接调它验真值表）。取到了才动名单；没取到只记一笔失败，手里有的照旧 */
    internal fun settle(r: ProfileRepository.PrivateResult<List<ProfileRepository.PersonItem>>, forGen: Int) {
        loading = false
        when (r) {
            is ProfileRepository.PrivateResult.Ok -> {
                server.clear()
                r.value.forEach { server[it.userId] = it }
                loaded = true
                failed = false
                // 这一趟开跑之前就落定的覆盖、驳回、待核对都撤掉（以这一趟为准）；在途的、开跑之后才落定的留着。
                // 驳回 / 待核对不留覆盖，所以要连带着写与落定记录的编号一起看（第一版只看了有覆盖的那几个：驳回之后再重读，红字一直挂着）
                for (uid in (added.keys + removed + writes.keys + settledAt.keys).toSet()) {
                    val at = settledAt[uid]
                    if (writes[uid] is BlockWrite.Submitting || (at != null && at > forGen)) continue
                    added.remove(uid)
                    removed.remove(uid)
                    writes.remove(uid)
                    settledAt.remove(uid)
                }
            }
            else -> failed = true
        }
    }

    /** 拉黑：名单读到了、这个人不在名单里、没有在途 / 待核对的写才发。先换样子再发；令牌是空的由调用方拦下去登录 */
    fun add(row: ProfileRepository.PersonItem, token: String, gateway: MutationGateway, rememberFake: Boolean = false): Boolean =
        write(row.userId, row, removing = false, token, gateway, rememberFake)

    /** 解除拉黑：这个人在名单里才发 */
    fun remove(uid: Long, token: String, gateway: MutationGateway, rememberFake: Boolean = false): Boolean =
        write(uid, null, removing = true, token, gateway, rememberFake)

    private fun write(
        uid: Long, row: ProfileRepository.PersonItem?, removing: Boolean,
        token: String, gateway: MutationGateway, rememberFake: Boolean,
    ): Boolean {
        if (if (removing) blocked(uid) != true else blocked(uid) != false) return false
        val w = write(uid)
        if (w !is BlockWrite.Idle && w !is BlockWrite.Rejected) return false
        if (!removing && row == null) return false
        val request = BlacklistLogic.request(uid, removing, token) ?: return false
        if (removing) removed.add(uid) else added[uid] = row!!
        writes[uid] = BlockWrite.Submitting
        settledAt.remove(uid)
        if (notice?.uid == uid) notice = null
        if (rememberFake) fakeTracked.add(uid to removing)
        val cap = epochCap()
        scope.launch {
            apply(uid, if (removing) null else added[uid], removing, MutationRunner.submit(request, gateway, cap, epochCurrent))
        }
        return true
    }

    /** 一次写的结果落定（JVM 直接调它验真值表） */
    internal fun apply(uid: Long, row: ProfileRepository.PersonItem?, removing: Boolean, state: MutationState) {
        val a = BlacklistLogic.after(state, removing)
        if (state !is MutationState.Confirmed) {
            // 驳回 / 结果未知 / 作废：撤回乐观的那一下，回到站方上次读到的样子
            added.remove(uid)
            removed.remove(uid)
        }
        if (a.write == BlockWrite.Idle) writes.remove(uid) else writes[uid] = a.write
        notice = a.notice?.let { Notice(uid, it, removing) }
        gen++
        settledAt[uid] = gen
        // 假服务记得的那一份：确认 = 做成了；驳回 / 结果未知 / 代际变了 = 没做成（还是原来那样）
        if (fakeTracked.remove(uid to removing) && state is MutationState.Confirmed) {
            fakeMemory.removeAll { it.userId == uid }
            row?.let { fakeMemory.add(it) }
        }
    }

    /** 假服务记得的名单（合成会话读它） */
    fun fakeMemorySnapshot(): List<ProfileRepository.PersonItem> = fakeMemory.toList()

    /** 换号 / 登出：名单跟着会话变，本地什么都不留 */
    fun reset() {
        server.clear()
        added.clear()
        removed.clear()
        writes.clear()
        settledAt.clear()
        fakeMemory.clear()
        fakeTracked.clear()
        loaded = false
        loading = false
        failed = false
        notice = null
    }
}

/** 他人主页头部右端的那一个按钮与它下面的一行（主页与样本页共用一份） */
@Composable
fun UserBlockButtons(block: BlockControl, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.End) {
        TextButton(
            onClick = block.onTap,
            enabled = block.write !is BlockWrite.Submitting,
            modifier = Modifier.testTag("user_block_button"),
        ) {
            Text(BlacklistLogic.label(block.blocked, block.write))
        }
        BlacklistLogic.userStatus(block.write, block.notice)?.let { s ->
            Text(
                s.text,
                style = MaterialTheme.typography.labelSmall,
                color = if (s.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("user_block_status"),
            )
        }
    }
}

/** 黑名单页的一行：头像、名字（点进用户主页）、「解除拉黑」（名单页与样本页共用一份） */
@Composable
fun BlacklistRowContent(
    row: ProfileRepository.PersonItem,
    write: BlockWrite,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().testTag("blacklist_row_${row.userId}")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable { onOpen() }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                UserAvatar(url = row.head, name = row.name, sizeDp = 40.dp, uid = row.userId)
                Spacer(Modifier.width(12.dp))
                Text(
                    row.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = onRemove,
                enabled = write !is BlockWrite.Submitting,
                modifier = Modifier.testTag("blacklist_remove_${row.userId}"),
            ) {
                Text(BlacklistLogic.rowLabel(write))
            }
        }
        BlacklistLogic.rowStatus(write)?.let { s ->
            Text(
                s.text,
                style = MaterialTheme.typography.labelSmall,
                color = if (s.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("blacklist_row_status"),
            )
        }
    }
}

/**
 * 黑名单页：只管画（状态在路由里的 [BlacklistStore]）。四张脸见 [BlacklistLogic.face]：名单、等待、失败、空；
 * 手里有名单、这一趟刷新失败时名单照旧、顶上一条说明；游客 = 「需要登录」那张脸。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlacklistPage(
    rows: List<ProfileRepository.PersonItem>,
    writeOf: (Long) -> BlockWrite,
    loading: Boolean,
    failed: Boolean,
    loaded: Boolean,
    loggedIn: Boolean,
    /** 刚移出黑名单的那一句（成功之后写在顶上，下一次写之前一直在） */
    notice: String?,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
    onOpenUser: (Long) -> Unit,
    onRemove: (ProfileRepository.PersonItem) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("黑名单") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        if (!loggedIn) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                StateFace(StateKind.AUTH_REQUIRED, "需要登录", actionLabel = "去登录", onAction = onLogin)
            }
            return@Scaffold
        }
        when (BlacklistLogic.face(rows.size, loading, failed, loaded)) {
            BlacklistLogic.Face.LOADING -> Column(
                Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) { Text("加载中…", style = MaterialTheme.typography.bodyLarge) }
            BlacklistLogic.Face.FAILED -> Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                StateFace(
                    StateKind.FAILED, BlacklistLogic.FAILED_TEXT,
                    actionLabel = "重试", onAction = onRetry,
                )
            }
            BlacklistLogic.Face.EMPTY -> Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // 刚移出的那一句在名单空了的时候也要看得见（只有一行的时候解除掉，页面就从名单变成了空态）
                notice?.let { text -> BlacklistNotice(text) }
                StateFace(StateKind.EMPTY, BlacklistLogic.EMPTY_TEXT)
            }
            BlacklistLogic.Face.LIST -> {
                val keys = remember(rows) { ListKeys.of(rows) { it.userId.toString() } }
                LazyColumn(
                    Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    notice?.let { text ->
                        item(key = "notice") { BlacklistNotice(text) }
                    }
                    if (failed) {
                        item(key = "stale") {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    BlacklistLogic.STALE_TEXT,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f).testTag("blacklist_stale"),
                                )
                                TextButton(onClick = onRetry) { Text("重试") }
                            }
                        }
                    }
                    itemsIndexed(rows, key = { i, _ -> keys[i] }) { _, row ->
                        BlacklistRowContent(
                            row = row,
                            write = writeOf(row.userId),
                            onOpen = { onOpenUser(row.userId) },
                            onRemove = { onRemove(row) },
                        )
                    }
                }
            }
        }
    }
}

/** 刚移出黑名单的那一句（名单页顶上；有名单时在列表的第一项、空态时在那张脸上面——两处同一个标记） */
@Composable
private fun BlacklistNotice(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp).testTag("blacklist_notice"),
    )
}

/** 拉黑的确认框（官方那两句；[onConfirm] = 「继续拉黑」） */
@Composable
fun BlockAddDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(BlacklistLogic.ADD_TITLE) },
        text = { Text(BlacklistLogic.ADD_TEXT) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("block_add_confirm")) {
                Text(BlacklistLogic.ADD_CONFIRM)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("block_add_cancel")) {
                Text(BlacklistLogic.CANCEL)
            }
        },
    )
}

/** 解除拉黑的确认框 */
@Composable
fun BlockRemoveDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(BlacklistLogic.REMOVE_TEXT) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("block_remove_confirm")) {
                Text(BlacklistLogic.REMOVE_CONFIRM)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("block_remove_cancel")) {
                Text(BlacklistLogic.CANCEL)
            }
        },
    )
}

/** 结果待确认：核对 = 重读一次名单，不重发（[onReread]） */
@Composable
fun BlockVerifyDialog(blocked: Boolean, onReread: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(BlacklistLogic.VERIFY_TITLE) },
        text = { Text(BlacklistLogic.verifyText(blocked)) },
        confirmButton = {
            TextButton(onClick = onReread, modifier = Modifier.testTag("block_verify_confirm")) {
                Text(BlacklistLogic.VERIFY_CONFIRM)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("block_verify_cancel")) {
                Text(BlacklistLogic.CANCEL)
            }
        },
    )
}
