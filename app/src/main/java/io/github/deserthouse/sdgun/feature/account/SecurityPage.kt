package io.github.deserthouse.sdgun.feature.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.model.MutationResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 三项隐私设置的当前值。[hideActive]=隐藏在线状态，[hideDistance]=隐藏距离，
 * [homePrivacy]=主页谁能看（官方的分级，见 [homeVisibleToAll]）。哪一项是 null = 响应里没有这个字段、或者值认不出，不猜。
 */
data class PrivacySettings(
    val hideActive: Boolean?,
    val hideDistance: Boolean?,
    val homePrivacy: Int?,
) {
    /** 「主页对外可见」开关的位置：所有人可见、或者没设置过（站方按所有人可见处理）= 开；别的分级 = 关；认不出 = null */
    val homeVisibleToAll: Boolean?
        get() = when (homePrivacy) {
            HOME_ALL, HOME_UNSET -> true
            HOME_SELF, HOME_FANS, HOME_ATTENTION, HOME_EACHOTHER -> false
            else -> null
        }

    /** 「主页谁能看」现在的那一档，说成人话；认不出 = null */
    val homeLevelText: String? get() = levelText(homePrivacy)

    companion object {
        /** 主页谁能看的分级（jadx PrivacySettingActivity：ALL / SELF / FANS / ATTENTION / EACHOTHER） */
        const val HOME_ALL = 1
        const val HOME_SELF = 2
        const val HOME_FANS = 3
        const val HOME_ATTENTION = 4
        const val HOME_EACHOTHER = 5
        /** 没设置过。官方在别处（UserhomeManagerPolicyActivity）把它当「所有人可见」显示 */
        const val HOME_UNSET = -1

        /** [level] 这一档说成人话；认不出 = null */
        fun levelText(level: Int?): String? = when (level) {
            HOME_ALL, HOME_UNSET -> "所有人"
            HOME_SELF -> "仅自己"
            HOME_FANS -> "仅粉丝"
            HOME_ATTENTION -> "仅我关注的人"
            HOME_EACHOTHER -> "仅互相关注的人"
            else -> null
        }

        /** 范围从宽到窄：所有人（含没设置过）> 仅互相关注 > 仅我关注 > 仅粉丝 > 仅自己 */
        private fun breadth(level: Int): Int = when (level) {
            HOME_ALL, HOME_UNSET -> 5
            HOME_EACHOTHER -> 4
            HOME_ATTENTION -> 3
            HOME_FANS -> 2
            HOME_SELF -> 1
            else -> 0
        }

        /**
         * 批 4R-b（审查报告 §二十七 F01）：主页可见范围从 [from] 改成 [to] 是不是变大了——变大的那一下在面板里
         * 写明目标、按钮上带目标（扩大范围要确认）。当前值认不出就不说（那一行本来不能改）。
         */
        fun widens(from: Int?, to: Int): Boolean = from != null && breadth(to) > breadth(from)

        /** 单选面板里的档位，照官方 PrivacySettingActivity 的先后 */
        val LEVELS = listOf(HOME_ALL, HOME_SELF, HOME_FANS, HOME_ATTENTION, HOME_EACHOTHER)
    }
}

/**
 * 安全与隐私页的状态所有者（JVM 可测）。三项：1 隐藏在线状态 / 2 隐藏距离 / 3 主页对外可见。
 *
 * 2026-12-10（独立复审 R7-03 / R7-04 / R7-18、R8-01 / R8-02）重做，三条：
 * - 进页面先读当前设置（[load]）——和官方 App 同一个来源：取用户资料那份返回里的 hide_active / hide_distance / privacy。
 *   读不到就是读不到（[loadFailed]），不拿写死的初值冒充当前状态。
 * - 站方确认了才改 [settings]。没确认（[MutationResult.Rejected]）值不动，开关自然弹回原来的位置；
 *   结果未知（[MutationResult.OutcomeUnknown]）再读一次，开关显示站方现在的真实位置。
 * - 三个写入口和读取都是挂起函数，在协程里等（[toggle] 立刻返回），不在主线程上阻塞。
 * 反例见 ReviewBatchTest。
 */
class PrivacyOwner(
    private val scope: CoroutineScope,
    private val setPrivacy: suspend (Int, Int) -> MutationResult,
    private val setHomeVisible: suspend (Int) -> MutationResult,
    private val loadSettings: suspend () -> PrivacySettings?,
) {
    var settings by mutableStateOf<PrivacySettings?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var loadFailed by mutableStateOf(false)
        private set

    /** 正在提交的那一项（1 / 2 / 3）；null = 没有在提交的 */
    var pendingType by mutableStateOf<Int?>(null)
        private set

    /** 正在提交的那一项要去的方向（开关先按它显示）；[pendingType] 为 null 时没有意义 */
    var pendingOn by mutableStateOf(false)
        private set

    /** 第三项（主页谁能看）正在提交去的那一档；不是第三项在提交时没有意义 */
    var pendingLevel by mutableStateOf<Int?>(null)
        private set

    /** 上一件没成的事的说明；null = 没有 */
    var error by mutableStateOf<String?>(null)
        private set

    /**
     * 回读也没读到的那几项（批 4R-b，F01）：结果未知之后想再读一次当前设置、没读到——这一项的当前值不可信了，
     * 页面标成「当前范围待核对」、不能改，旁边给「重新读取」；重新读到才解除。不拿旧值推断成功。
     */
    var staleTypes by mutableStateOf<Set<Int>>(emptySet())
        private set

    private var loadJob: Job? = null

    /** 页面刚打开、或者点了重试 / 重新读取 */
    fun load() {
        loadJob?.cancel()
        loading = true
        loadFailed = false
        loadJob = scope.launch {
            val s = loadSettings()
            if (s != null) {
                settings = s
                loadFailed = false
                staleTypes = emptySet()
            } else {
                loadFailed = true
            }
            loading = false
        }
    }

    /** 点了第 [type] 项的开关，要去 [turnOn]。同一时间只提交一项：在提交时再点，什么都不做。 */
    fun toggle(type: Int, turnOn: Boolean) {
        // 官方发的是分级（jadx PrivacySettingActivity：1 所有人 / 2 仅自己 …）。「不可见」按仅自己可见发
        val target = when (type) {
            1, 2 -> if (turnOn) 1 else -1
            else -> if (turnOn) PrivacySettings.HOME_ALL else PrivacySettings.HOME_SELF
        }
        commit(type, target)
    }

    /**
     * 批 4R-b（审查报告 §二十七 F01）：主页谁能看，直接去 [level] 这一档（官方的五档）——
     * 此前只有一个开关，从「仅粉丝」到「仅自己」得先打开成「所有人」、写成功、再关成「仅自己」。同一时间只提交一项。
     */
    fun setHomeLevel(level: Int) = commit(3, level)

    private fun commit(type: Int, target: Int) {
        if (pendingType != null) return
        pendingType = type
        when (type) {
            1, 2 -> pendingOn = target == 1
            else -> { pendingOn = target == PrivacySettings.HOME_ALL; pendingLevel = target }
        }
        error = null
        scope.launch {
            val result = when (type) {
                1 -> setPrivacy(1, target)
                2 -> setPrivacy(2, target)
                else -> setHomeVisible(target)
            }
            when (result) {
                is MutationResult.Confirmed -> settings = (settings ?: PrivacySettings(null, null, null)).let {
                    when (type) {
                        1 -> it.copy(hideActive = target == 1)
                        2 -> it.copy(hideDistance = target == 1)
                        else -> it.copy(homePrivacy = target)
                    }
                }
                is MutationResult.Rejected -> error = result.msg.ifBlank { "设置没有成功" }
                MutationResult.OutcomeUnknown -> {
                    // 站方没有明确答复：再读一次，开关显示现在的真实位置；没读到就标成待核对，不拿旧值当现在的
                    val s = loadSettings()
                    if (s != null) {
                        settings = s
                        staleTypes = staleTypes - type
                    } else {
                        staleTypes = staleTypes + type
                    }
                    error = "这次设置站方没有明确答复，请看现在的位置" +
                        if (s == null) "（没能重新读到当前设置，这一项先不能改）" else ""
                }
            }
            pendingType = null
            pendingLevel = null
        }
    }
}

/**
 * 调试包的假服务（零触网）：装机走查「失败弹回」「结果未知再读」用。读出来的是一份固定的设置；
 * 写按「写操作假服务」的同一个开关回——confirm 确认、reject 拒绝、timeout 结果未知。确认了的改记下来，再读能读到。
 */
class FakePrivacyService(
    private val branch: () -> String,
    initial: PrivacySettings = PrivacySettings(
        hideActive = true, hideDistance = false, homePrivacy = PrivacySettings.HOME_FANS,
    ),
) {
    private var current = initial

    suspend fun load(): PrivacySettings? {
        delay(200)
        return current
    }

    suspend fun setPrivacy(type: Int, privacy: Int): MutationResult = commit {
        current = when (type) {
            1 -> current.copy(hideActive = privacy == 1)
            else -> current.copy(hideDistance = privacy == 1)
        }
    }

    suspend fun setHomeVisible(type: Int): MutationResult = commit { current = current.copy(homePrivacy = type) }

    private suspend fun commit(change: () -> Unit): MutationResult {
        delay(600) // 看得见「先按点的那一边显示」
        return when (branch()) {
            "reject" -> MutationResult.Rejected(403, "假服务：权限不足（模拟）")
            "timeout" -> MutationResult.OutcomeUnknown
            else -> {
                change()
                MutationResult.Confirmed("假服务受理")
            }
        }
    }
}

/**
 * X1-3/A1104-F28：安全与隐私（jadx PrivacySettingActivity 同构）。状态在 [PrivacyOwner]，这里只管画：
 * 开关的位置 = 当前值；正在提交的那一项先按要去的方向显示，回来之后回到当前值（确认了是新位置，没确认是原来的位置）。
 * 改密码（批 6 ②，审查报告 §四十二）：入口一行「修改密码 ›」，面板在 [PasswordChangeSheet]（路由持有）；路由不给入口时那一行不画。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecurityPage(
    onBack: () -> Unit,
    token: String,
    setPrivacy: suspend (Int, Int) -> MutationResult,
    setHomeVisible: suspend (Int) -> MutationResult,
    /** 读当前的隐私设置（取用户资料）；null = 没取到 */
    loadSettings: suspend () -> PrivacySettings?,
    /** 点「修改密码」那一行（批 6 ②）；null = 不画那一行 */
    onOpenPassword: (() -> Unit)? = null,
    /** 点「黑名单」那一行（批 6 ④，审查报告 §四十三）；null = 不画那一行 */
    onOpenBlacklist: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val owner = remember(token) { PrivacyOwner(scope, setPrivacy, setHomeVisible, loadSettings) }
    LaunchedEffect(owner) { owner.load() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("安全与隐私") },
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
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // A-9（AD10）：去掉「同源端点」这类技术用语
            Text(
                "这些设置与官方 App 通用，在哪边改都一样",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            when {
                owner.loading -> Text(
                    "正在读取当前的设置…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                owner.loadFailed -> Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "没能读到当前的设置，暂时不能改",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { owner.load() }) { Text("重试") }
                }
            }
            val cur = owner.settings
            // 读到了才能改；读到了、可这一项响应里没有的，也不能改（不知道现在是什么，就不乱动）
            val ready = !owner.loading && !owner.loadFailed && cur != null
            val idle = ready && owner.pendingType == null
            // 读到了、可这一项响应里没有：说明里写出来
            fun describe(text: String, known: Boolean?): String =
                if (ready && known == null) "$text（没能读到这一项的当前状态）" else text

            SecurityRow(
                title = "隐藏在线状态",
                subtitle = if (1 in owner.staleTypes) "当前状态待核对——上一次设置没有明确答复，也没能重新读到" else
                    describe("开启后其他用户看不到你的在线时间", cur?.hideActive),
                shown = if (owner.pendingType == 1) owner.pendingOn else cur?.hideActive,
                enabled = idle && cur?.hideActive != null && 1 !in owner.staleTypes,
                onToggle = { owner.toggle(1, it) },
            )
            SecurityRow(
                title = "隐藏距离",
                subtitle = if (2 in owner.staleTypes) "当前状态待核对——上一次设置没有明确答复，也没能重新读到" else
                    describe("开启后不向他人展示你的位置距离", cur?.hideDistance),
                shown = if (owner.pendingType == 2) owner.pendingOn else cur?.hideDistance,
                enabled = idle && cur?.hideDistance != null && 2 !in owner.staleTypes,
                onToggle = { owner.toggle(2, it) },
            )
            // 主页：官方是五档单选。批 4R-b（审查报告 §二十七 F01）：此前收成一个开关，从「仅粉丝」到「仅自己」
            // 得先打开成「所有人」、写成功、再关成「仅自己」。现在一行显示当前是哪一档，点开单选面板，点保存才提交
            HomeVisibilityRow(
                current = cur?.homePrivacy,
                pending = if (owner.pendingType == 3) owner.pendingLevel else null,
                stale = 3 in owner.staleTypes,
                enabled = idle && cur?.homePrivacy != null && PrivacySettings.levelText(cur.homePrivacy) != null,
                onPick = { owner.setHomeLevel(it) },
                onReread = { owner.load() },
            )
            if (owner.staleTypes.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "有哪一项标成了「待核对」，说明上一次设置站方没有明确答复、也没能重新读到当前的值。" +
                            "核对之前那一项不能改。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { owner.load() }, enabled = !owner.loading) { Text("重新读取") }
                }
            }
            owner.error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            // 批 6 ②（审查报告 §四十二）：改密按官方的两步走（验证码 + 新密码），入口从一句「暂不支持」换成一行；
            // 路由没给入口（[onOpenPassword] 为 null）时整行不画——不留一个点了没反应的行
            if (onOpenPassword != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpenPassword() }
                        .padding(vertical = 8.dp)
                        .testTag("security_password_row"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("修改密码", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "给绑定的手机号发验证码，用验证码设置新密码",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("更改 ›", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
            // 批 6 ④（审查报告 §四十三）：黑名单的入口。官方从隐私设置进——安卓的隐私设置就在这一页，入口放在末尾；
            // 游客点了照旧进黑名单页（那一页上是「需要登录」）；路由没给入口时整行不画
            if (onOpenBlacklist != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpenBlacklist() }
                        .padding(vertical = 8.dp)
                        .testTag("security_blacklist_row"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("黑名单", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "拉黑过的用户在这里，可以解除",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("查看 ›", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/**
 * 「谁能看我的主页」一行（批 4R-b，F01）：左边写当前是哪一档，点开单选面板；面板里点保存才提交。
 * 扩大范围的那一下，面板里写明「范围比现在大」、按钮上带目标。[stale] = 回读也失败了，当前值不可信：不能改，只能重新读取。
 */
@Composable
private fun HomeVisibilityRow(
    current: Int?,
    pending: Int?,
    stale: Boolean,
    enabled: Boolean,
    onPick: (Int) -> Unit,
    onReread: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Int?>(null) }
    val shown = pending ?: current
    Row(
        Modifier.fillMaxWidth()
            .padding(vertical = 8.dp)
            .then(if (enabled) Modifier.clickable { picked = current; open = true } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("谁能看我的主页", style = MaterialTheme.typography.bodyLarge)
            Text(
                when {
                    stale -> "当前范围待核对——上一次设置没有明确答复，也没能重新读到"
                    shown == null -> "（没能读到这一项的当前状态）"
                    else -> PrivacySettings.levelText(shown) ?: "别的档"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (stale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when {
            stale -> TextButton(onClick = onReread) { Text("重新读取") }
            enabled -> Text(
                if (pending != null) "保存中…" else "更改 ›",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
    if (open) {
        val target = picked
        val widening = current != null && target != null && target != current && PrivacySettings.widens(current, target)
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("谁能看我的主页") },
            text = {
                Column {
                    PrivacySettings.LEVELS.forEach { level ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { picked = level }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = target == level, onClick = { picked = level })
                            Spacer(Modifier.width(8.dp))
                            Text(PrivacySettings.levelText(level) ?: "")
                        }
                    }
                    if (widening) {
                        Text(
                            "范围比现在大：改成之后，能看到你主页的人会变多。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = target != null && target != current,
                    onClick = {
                        open = false
                        if (target != null) onPick(target)
                    },
                ) {
                    Text(
                        if (widening) "改成「${PrivacySettings.levelText(target)}」" else "保存",
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) { Text("取消") }
            },
        )
    }
}

/** 一行开关。[shown] = 现在画的位置（null = 读不到，画成关着、不能点） */
@Composable
private fun SecurityRow(
    title: String,
    subtitle: String,
    shown: Boolean?,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = shown ?: false,
            enabled = enabled,
            onCheckedChange = onToggle,
        )
    }
}
