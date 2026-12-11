package io.github.deserthouse.sdgun.feature.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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

    /** 上一件没成的事的说明；null = 没有 */
    var error by mutableStateOf<String?>(null)
        private set

    private var loadJob: Job? = null

    /** 页面刚打开、或者点了重试 */
    fun load() {
        loadJob?.cancel()
        loading = true
        loadFailed = false
        loadJob = scope.launch {
            val s = loadSettings()
            if (s != null) {
                settings = s
                loadFailed = false
            } else {
                loadFailed = true
            }
            loading = false
        }
    }

    /** 点了第 [type] 项的开关，要去 [turnOn]。同一时间只提交一项：在提交时再点，什么都不做。 */
    fun toggle(type: Int, turnOn: Boolean) {
        if (pendingType != null) return
        pendingType = type
        pendingOn = turnOn
        error = null
        scope.launch {
            val result = when (type) {
                1 -> setPrivacy(1, if (turnOn) 1 else -1)
                2 -> setPrivacy(2, if (turnOn) 1 else -1)
                // 官方发的是分级（jadx PrivacySettingActivity：1 所有人 / 2 仅自己 …）。「不可见」按仅自己可见发
                else -> setHomeVisible(if (turnOn) PrivacySettings.HOME_ALL else PrivacySettings.HOME_SELF)
            }
            when (result) {
                is MutationResult.Confirmed -> settings = (settings ?: PrivacySettings(null, null, null)).let {
                    when (type) {
                        1 -> it.copy(hideActive = turnOn)
                        2 -> it.copy(hideDistance = turnOn)
                        else -> it.copy(
                            homePrivacy = if (turnOn) PrivacySettings.HOME_ALL else PrivacySettings.HOME_SELF,
                        )
                    }
                }
                is MutationResult.Rejected -> error = result.msg.ifBlank { "设置没有成功" }
                MutationResult.OutcomeUnknown -> {
                    // 站方没有明确答复：再读一次，开关显示现在的真实位置
                    val s = loadSettings()
                    if (s != null) settings = s
                    error = "这次设置站方没有明确答复，请看开关现在的位置" +
                        if (s == null) "（重进页面可以再核对）" else ""
                }
            }
            pendingType = null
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
 * 改密码（RSA+短信链）不在本页——端点在册但多步链未勘定，如实不含。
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
                subtitle = describe("开启后其他用户看不到你的在线时间", cur?.hideActive),
                shown = if (owner.pendingType == 1) owner.pendingOn else cur?.hideActive,
                enabled = idle && cur?.hideActive != null,
                onToggle = { owner.toggle(1, it) },
            )
            SecurityRow(
                title = "隐藏距离",
                subtitle = describe("开启后不向他人展示你的位置距离", cur?.hideDistance),
                shown = if (owner.pendingType == 2) owner.pendingOn else cur?.hideDistance,
                enabled = idle && cur?.hideDistance != null,
                onToggle = { owner.toggle(2, it) },
            )
            // 主页：官方是五档单选，这里收成一个开关——「所有人可见」和其它几档之间切换；
            // 现在是别的档（在官方 App 里设的）就在说明里写出来
            SecurityRow(
                title = "主页对外可见",
                subtitle = describe(
                    when (cur?.homeVisibleToAll) {
                        // 没设置过也算所有人可见，说明里不用再解释
                        true, null -> "打开后所有人都能访问你的主页；关掉后只有你自己能看"
                        else -> "现在是「${PrivacySettings.levelText(cur?.homePrivacy) ?: "别的档"}」可见。" +
                            "打开 = 改成所有人可见；关掉 = 只有自己能看（要设成别的档请用官方 App）"
                    },
                    cur?.homeVisibleToAll,
                ),
                shown = if (owner.pendingType == 3) owner.pendingOn else cur?.homeVisibleToAll,
                enabled = idle && cur?.homeVisibleToAll != null,
                onToggle = { owner.toggle(3, it) },
            )
            owner.error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                "修改账号密码需通过官方渠道（本客户端暂不支持）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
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
