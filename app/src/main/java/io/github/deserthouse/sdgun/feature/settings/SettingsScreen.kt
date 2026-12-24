package io.github.deserthouse.sdgun.feature.settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.PaddingValues
import io.github.deserthouse.sdgun.BuildConfig
import io.github.deserthouse.sdgun.data.repository.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    prefs: AppPrefs,
    onBack: () -> Unit,
    onClearLoginState: (onDone: () -> Unit) -> Unit,
    onTab: (Int) -> Unit,
    /** 批 A2 / A-13：「清除缓存」的第一步——让网页组件自己清 HTTP 缓存（主线程调）。内存里的图片和缓存目录由本页自己清 */
    onClearWebViewCache: () -> Unit = {},
    /** X1-3/A1104-F28：安全与隐私页入口（仅登录态可达） */
    onOpenSecurity: (() -> Unit)? = null,
    /** A3-5：关于页入口 */
    onOpenAbout: (() -> Unit)? = null,
    /** 批 V2 T0（审查报告 §三十四 34.7）：设计样本页入口——只有调试包给（假数据、不出网，给读图验收用） */
    onOpenSample: (() -> Unit)? = null,
    /** 批 4R-b（审查报告 §二十七 F10）：「消息」上的未读——底栏 / 侧轨与根页同一份状态（此前设置页自己建了一个不带角标的底栏） */
    unreadCount: Int = 0,
    unreadDot: Boolean = false,
) {
    val dynamicColor by prefs.dynamicColor.collectAsStateCompat()
    val webTheme by prefs.webTheme.collectAsStateCompat()
    val textZoom by prefs.textZoom.collectAsStateCompat()

    // C-5：设置页底栏常驻；A70-02：设置属于"我的"，高亮 3（恰好一个选中项）。
    // 批 4R-b（F10）：改用根页同一个壳——宽屏是侧轨、窄屏是底栏，角标跟着同一份未读；带返回钮
    io.github.deserthouse.sdgun.TabShell(
        activeIdx = 3,
        onTab = onTab,
        unreadCount = unreadCount,
        unreadDot = unreadDot,
        title = "设置",
        onBack = onBack,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsCard(title = "外观") {
                SwitchRow(
                    title = "动态取色",
                    subtitle = "Android 12+ 跟随系统壁纸配色（Material You）；开启后品牌红让位系统色板",
                    checked = dynamicColor,
                    onCheckedChange = prefs::setDynamicColor,
                )
                SwitchRow(
                    title = "网页主题注入",
                    subtitle = "将论坛页面配色/圆角与客户端设计对齐",
                    checked = webTheme,
                    onCheckedChange = prefs::setWebTheme,
                )
            }

            SettingsCard(title = "阅读") {
                // 批 V1-b（审查报告 §二十八.4 第 6 条）：两根滑杆各带一段随值变的样本和「还原」——此前相邻两根都只写「100%」，
                // 调的是哪一段文字、调到多少看不出来。拖动只更新本地态，松手才落盘（避免一次拖动写几十次 SP + WebView 设置）
                var zoomLocal by remember(textZoom) { mutableFloatStateOf(textZoom.toFloat()) }
                FontScaleSlider(
                    title = "网页文字大小",
                    note = "仅影响论坛页面文字；100% 为网页默认",
                    value = zoomLocal,
                    onDrag = { zoomLocal = it },
                    onCommit = { snapped -> zoomLocal = snapped.toFloat(); prefs.setTextZoom(snapped) },
                    onReset = { zoomLocal = 100f; prefs.setTextZoom(100) },
                )
                // U4 补真实现（A-R3）：原生阅读字号（v1.11.0 纯声明勘误后兑现）
                val nativeScale by prefs.nativeFontScale.collectAsStateCompat()
                var nativeLocal by remember(nativeScale) { mutableFloatStateOf(nativeScale.toFloat()) }
                FontScaleSlider(
                    title = "原生阅读字号",
                    note = "作用于聚焦/帖子等原生页正文；与网页文字大小独立",
                    value = nativeLocal,
                    onDrag = { nativeLocal = it },
                    onCommit = { snapped -> nativeLocal = snapped.toFloat(); prefs.setNativeFontScale(snapped) },
                    onReset = { nativeLocal = 100f; prefs.setNativeFontScale(100) },
                )
            }

            // C6：调试桥只在 debug 构建存在（release 永不注册接收器，开关是无效摆设）
            if (BuildConfig.DEBUG) {
                SettingsCard(title = "开发者") {
                    val debugBridge by prefs.debugBridge.collectAsStateCompat()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("调试桥", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "允许本机自动化工具注入 JS 到页面（仅调试构建有效）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = debugBridge,
                            onCheckedChange = { prefs.setDebugBridge(it) },
                        )
                    }

                    // G4 假服务分支（零触网）：装机验证写操作 UI 状态机用；
                    // 真实写入验收=用户本人 MANUAL，红线不变
                    val fakeModes = listOf("off", "confirm", "reject", "timeout")
                    val mutationFake by prefs.mutationFake.collectAsStateCompat()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("写操作假服务", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "回复/点赞/收藏走离线假端点（零触网），验证提交状态机；off=真端点",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = {
                            val next = fakeModes[((fakeModes.indexOf(mutationFake) + 1) % fakeModes.size)]
                            prefs.setMutationFake(next)
                        }) {
                            Text(mutationFake)
                        }
                    }

                    // X1-3/A1104-F28「安全与隐私」入口 2026-12-10 挪到「账户」卡（独立复审 R7-02：它原来包在调试卡里，
                    // 正式包进不去）

                    // U3-b 合成个人数据（零触网）：访客/历史/关注/收藏/消息/通知页
                    // 无凭据装机的三态走查用；off=真端点（真实读链需登录）
                    val profileFakeModes = listOf("off", "data", "empty", "error")
                    val profileFake by prefs.profileFake.collectAsStateCompat()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("合成个人数据", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "访客/历史/关注/收藏/消息/通知走合成夹具（零触网）；off=真端点",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = {
                            val next = profileFakeModes[
                                ((profileFakeModes.indexOf(profileFake) + 1) % profileFakeModes.size)]
                            prefs.setProfileFake(next)
                        }) {
                            Text(profileFake)
                        }
                    }

                    // 批 V2 T0（审查报告 §三十四 34.7）：设计样本页——假数据、不出网，界面改完的读图验收只读它
                    if (onOpenSample != null) {
                        TextButton(onClick = onOpenSample) { Text("设计样本页（假数据，不出网）") }
                    }
                }
            }

            // 批 A2 / A-13 ①：缓存大小 = 缓存目录下的全部文件（网页组件的 HTTP 缓存、分享图片时放的那一份）。
            // 清除分三步：网页组件自己清 HTTP 缓存（主线程）→ 后台删缓存目录里的内容 → 丢掉内存里的图片。
            // 不动登录态、设置、草稿、阅读记录——它们在偏好文件里，不在缓存目录。
            // 还在被写的文件删不掉就如实留着，大小按删剩下的报
            SettingsCard(title = "存储") {
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                var cacheBytes by remember { mutableStateOf<Long?>(null) }
                var clearing by remember { mutableStateOf(false) }
                var freed by remember { mutableStateOf<Long?>(null) }
                LaunchedEffect(Unit) {
                    cacheBytes = withContext(Dispatchers.IO) { AppCache.measure(context.cacheDir).bytes }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("缓存", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            when {
                                clearing -> "清除中…"
                                freed != null -> "已释放 ${AppCache.formatSize(freed!!)}" +
                                    (if ((cacheBytes ?: 0) > 0) "，还有 ${AppCache.formatSize(cacheBytes!!)} 正在使用、删不掉" else "")
                                cacheBytes == null -> "正在计算大小…"
                                else -> "现在占 ${AppCache.formatSize(cacheBytes!!)}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "网页和图片的缓存。不清登录态、设置、草稿和阅读记录",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // 批 V1-b（审查报告 §二十八.4 第 6 条）：两个「清除」各叫各的名字——缓存这一张卡叫「清缓存」，
                    // 下面「账户」卡里清网页登录的那一个叫「清网页登录」（原来两个按钮都只写「清除」）
                    TextButton(
                        enabled = !clearing && cacheBytes != null,
                        onClick = {
                            clearing = true
                            freed = null
                            onClearWebViewCache()
                            scope.launch(Dispatchers.IO) {
                                val before = AppCache.measure(context.cacheDir).bytes
                                AppCache.clear(context.cacheDir)
                                clearImageCaches()
                                val after = AppCache.measure(context.cacheDir).bytes
                                withContext(Dispatchers.Main) {
                                    cacheBytes = after
                                    freed = before - after
                                    clearing = false
                                }
                            }
                        },
                    ) { Text(if (clearing) "清除中" else "清缓存") }
                }
            }

            SettingsCard(title = "账户") {
                // 批 A2 / A-13 ③：应用没有推送通道，不做开关（开关只会是摆设），如实说明
                Column(Modifier.padding(vertical = 6.dp)) {
                    Text("消息提醒", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "应用没有推送通道，收不到离线通知；未读数在应用打开时更新。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // X1-3/A1104-F28：安全与隐私（在线状态 / 距离 / 主页谁能看，与官方 App 通用）。
                // 2026-12-10 从「开发者」卡挪到这里——原来包在调试卡里，正式包进不去（独立复审 R7-02）。
                // 三项都是账号上的设置，登录后才进得去；游客看到的是怎么进
                if (onOpenSecurity != null) {
                    val apiToken by prefs.apiToken.collectAsStateCompat()
                    androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("安全与隐私", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (apiToken.isNotBlank()) "隐藏在线状态、隐藏距离、主页谁能看"
                                else "登录后可以设置：隐藏在线状态、隐藏距离、主页谁能看",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (apiToken.isNotBlank()) {
                            TextButton(onClick = { onOpenSecurity() }) { Text("进入") }
                        }
                    }
                }
                // A-04：清除中禁重复点击；完成回调（Cookie 实际删完）才显示成功。
                // 这一项只清应用内网页保存的论坛登录信息，不动本应用的登录——要退出登录，用「我的」页的「退出登录」
                // （2026-12-10，独立复审 R7-16 / R8-03：原来的完成文案写「本应用已退出登录状态」，实际没有）
                var clearing by remember { mutableStateOf(false) }
                var done by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("清除网页的登录信息", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            when {
                                clearing -> "清除中…"
                                done -> "已清除网页的登录信息；本应用的登录没有变"
                                else -> "只清除应用内网页（论坛网页版）保存的登录信息，不动本应用的登录；" +
                                    "要退出登录，用「我的」页的「退出登录」"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        enabled = !clearing,
                        onClick = { clearing = true; onClearLoginState { done = true; clearing = false } },
                    ) { Text(if (clearing) "清除中" else "清网页登录") }
                }
            }

            SettingsCard(title = "关于") {
                AboutRow("版本", BuildConfig.VERSION_NAME + "（第三方客户端）")
                AboutRow("数据来源", "SDGun 论坛的官方接口与网页版")

                // 批 4R-b（审查报告 §二十七 F10）：关于页的入口。此前 onOpenAbout 传了进来、这一张卡里没有一行去用它，
                // 「开源许可」「AI 使用声明」只在那一个到不了的页面上。文案与排法的合并归 V1-b
                if (onOpenAbout != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenAbout)
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("关于此客户端", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "AI 使用声明、数据说明、开源许可",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "打开关于页",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // 批 A2 / A-13 ②：只在你点「检查」时才向 GitHub 发一次不带任何信息的请求，不自动检查
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                var update by remember { mutableStateOf<UpdateCheck.State>(UpdateCheck.State.Idle) }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("检查更新", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            updateSummary(update),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (update is UpdateCheck.State.Failed) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val current = update
                    if (current is UpdateCheck.State.Available) {
                        TextButton(onClick = {
                            val url = UpdateCheck.downloadUrl(current.release)
                            val ok = runCatching {
                                context.startActivity(
                                    android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }.isSuccess
                            if (!ok) update = UpdateCheck.State.Failed(UpdateCheck.FailReason.NO_BROWSER)
                        }) { Text("去下载") }
                    } else {
                        TextButton(
                            enabled = current !is UpdateCheck.State.Checking,
                            onClick = {
                                update = UpdateCheck.State.Checking
                                scope.launch { update = UpdateCheck.check(BuildConfig.VERSION_NAME ?: "") }
                            },
                        ) { Text(if (current is UpdateCheck.State.Failed) "重试" else "检查") }
                    }
                }

                // 批 V1-b（审查报告 §二十八.4 第 6 条）：文案与关于页同一份（AboutCopy）——此前两处各写一套（「AI 辅助编写」对
                // 「全部由 AI 编写」）。这里只放一句话的摘要，全文（主机清单那一长段）在关于页：第一版包把全文也搬到了这张卡上，
                // 设置页最后一屏全是和关于页一字不差的字（2026-12-22 上机看页面读出来的）
                AboutRow("关于本应用", AboutCopy.ABOUT_BRIEF)
                AboutRow("数据说明", AboutCopy.DATA_BRIEF)
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                // 分组标题不用强调色（批 V2，审查报告 §三十四 34.2 表 2）
                color = MaterialTheme.colorScheme.onSurface,
            )
            content()
        }
    }
}

/** 滑杆样本用的那一段字：中文、英文、数字都有，行高跟着字号一起变才看得出效果 */
internal const val FONT_SAMPLE_TEXT = "样本：水弹玩具的讨论 The quick brown fox 0123"

/**
 * 阅读字号的一根滑杆（批 V1-b，审查报告 §二十八.4 第 6 条）：标题与当前值一行、滑杆、一段随值变的样本；
 * 不是 100% 时右下出「还原」。拖动只改本地态（[onDrag]），松手才取整落盘（[onCommit]）。
 */
@Composable
private fun FontScaleSlider(
    title: String,
    note: String,
    value: Float,
    onDrag: (Float) -> Unit,
    onCommit: (Int) -> Unit,
    onReset: () -> Unit,
) {
    Column(modifier = Modifier.padding(vertical = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                "${value.toInt()}%",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        // C10：连续滑条（steps 的末端 tick 在满值时与拇指并成"杂线"），松手取整 10
        Slider(
            value = value,
            onValueChange = onDrag,
            onValueChangeFinished = { onCommit(snapTen(value)) },
            valueRange = 100f..140f,
        )
        Text(
            FONT_SAMPLE_TEXT,
            fontSize = 16.sp * (value / 100f),
            lineHeight = 24.sp * (value / 100f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (snapTen(value) != 100) {
                TextButton(
                    onClick = onReset,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) { Text("还原") }
            }
        }
    }
}

/** 松手取整到 10（纯函数，JVM 可测）：与 2.7.0 之前两根滑杆各写一遍的式子同一个结果 */
internal fun snapTen(v: Float): Int =
    (v / 10f).let { it.toInt() + if (it % 1 >= 0.5f) 1 else 0 } * 10

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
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
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun AboutRow(key: String, value: String) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Text(key, style = MaterialTheme.typography.bodyLarge)
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** StateFlow -> Compose 状态（避免为三个布尔再引 lifecycle-compose） */
@Composable
private fun <T> StateFlow<T>.collectAsStateCompat() = this.collectAsState()
