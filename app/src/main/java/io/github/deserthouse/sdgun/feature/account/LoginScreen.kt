package io.github.deserthouse.sdgun.feature.account
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import io.github.deserthouse.sdgun.core.network.SdApi
import io.github.deserthouse.sdgun.data.repository.AppPrefs
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.feature.media.GalleryBitmapLoader
import kotlinx.coroutines.launch

/**
 * 原生登录页（R-A1）：magapp 协议登录（RSA 密码加密+token 会话），独立于 WebView 的
 * Cookie 登录。1009=图形验证码时追加 security_code 输入；限速提示原文透出
 * （服务端 3 次失败暂时受限，客户端绝不重试凭据）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    prefs: AppPrefs,
    onBack: () -> Unit,
    onLoggedIn: () -> Unit,
    /** tab 内嵌（消息/我的游客面）时给设置入口——A70 接线后设置不再在底栏，
     *  游客的唯一设置路径经此齿轮；独立登录路由不传=不显示 */
    onOpenSettings: (() -> Unit)? = null,
    /** tab 内嵌=true：不渲染自带顶栏——嵌套 Scaffold 的两根顶栏同位重叠互覆盖，
     *  齿轮/返回被 TabShell 顶栏盖死（av11 视觉实证，U1/R4 起游客设置入口不可达）；
     *  内嵌时设置齿轮移入表单头行 */
    embedded: Boolean = false,
    /** A5-1：注册/找回密码走 H5 容器（站方 member 页；null=不显示） */
    onOpenUrl: ((String) -> Unit)? = null,
) {
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var securityCode by remember { mutableStateOf("") }
    var codeNeeded by remember { mutableStateOf(false) }
    // F01：验证码图刷新纪元（时间戳防缓存）；刷新同时清掉已输入的旧码
    var captchaEpoch by remember { mutableStateOf(System.currentTimeMillis()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showPwd by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            if (!embedded) {
                TopAppBar(
                    title = { Text("登录") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        if (onOpenSettings != null) {
                            IconButton(onClick = onOpenSettings) {
                                Icon(Icons.Outlined.Settings, contentDescription = "设置")
                            }
                        }
                    },
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // WP9/V01（A1104-V01）：embedded 内齿轮退役——TabShell 顶栏齿轮已为
            // 唯一设置入口（双齿轮=设置动作重复），空间让给内容
            Spacer(Modifier.height(12.dp))
            Text(
                "登录 SDGun 社区账号",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            // A-9（AD10）：去掉「同源接口」这类技术用语，说清楚和官方 App 是同一个账号
            Text(
                "和官方 App 用的是同一个论坛账号；密码在本机加密后才发送，不保存明文。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = account,
                onValueChange = { account = it.trim() },
                label = { Text("用户名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("密码") },
                singleLine = true,
                visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    TextButton(onClick = { showPwd = !showPwd }) {
                        Text(if (showPwd) "隐藏" else "显示")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (codeNeeded) {
                OutlinedTextField(
                    value = securityCode,
                    onValueChange = { securityCode = it.trim() },
                    label = { Text("图形验证码") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                // F01：1009 挑战必须展示真实验证码图（设计红线：只给输入框不算关闭）
                CaptchaImage(
                    epoch = captchaEpoch,
                    onRefresh = {
                        captchaEpoch = System.currentTimeMillis()
                        securityCode = ""
                    },
                )
            }
            error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(
                onClick = {
                    if (account.isBlank() || password.isBlank()) {
                        error = "请输入用户名和密码"
                        return@Button
                    }
                    busy = true
                    error = null
                    scope.launch {
                        // F01 合成走查通道（仅 debug，账号名 sdgcaptcha 触发，零触网零会话写入）：
                        // 首次提交=1009 出码 → 空码/0000=过期刷新 → 其他非空=通过（停在登录页）
                        if (io.github.deserthouse.sdgun.BuildConfig.DEBUG && account == "sdgcaptcha") {
                            kotlinx.coroutines.delay(300)
                            when {
                                !codeNeeded -> {
                                    codeNeeded = true
                                    captchaEpoch = System.currentTimeMillis()
                                    error = "（合成）1009：需要图形验证码"
                                }
                                securityCode.isBlank() -> {
                                    captchaEpoch = System.currentTimeMillis()
                                    error = "（合成）验证码不能为空，图已刷新"
                                }
                                securityCode == "0000" -> {
                                    captchaEpoch = System.currentTimeMillis()
                                    securityCode = ""  // 刷图即作废旧码（与真 1009 分支同语义）
                                    error = "（合成）验证码已过期，图已刷新"
                                }
                                else -> {
                                    codeNeeded = false
                                    securityCode = ""
                                    error = "（合成）验证码通过——演示未创建会话"
                                }
                            }
                            busy = false
                            return@launch
                        }
                        // U3-b 合成会话通道（仅 debug，账号 sdgfake 触发，零触网）：
                        // 写入本机假会话解锁"我的/消息"已登录面走查；合成数据另由
                        // 设置页 profileFake 控制；退出登录即清。真实凭据路径不受影响。
                        if (io.github.deserthouse.sdgun.BuildConfig.DEBUG && account == "sdgfake") {
                            kotlinx.coroutines.delay(200)
                            io.github.deserthouse.sdgun.core.session.SessionManager.store
                                .onLogin("fake-debug-token-u3b", "sdgfake", 99999L)
                            onLoggedIn()
                            busy = false
                            return@launch
                        }
                        when (val r = SdApi.login(account, password, prefs.utdid, securityCode)) {
                            is SdApi.LoginResult.Ok -> {
                                // A70-03：登录唯一写路=SessionManager（epoch 推进+prefs 持久化一体）
                                io.github.deserthouse.sdgun.core.session.SessionManager.store
                                    .onLogin(r.token, account, r.userId)
                                onLoggedIn()
                            }
                            is SdApi.LoginResult.CaptchaRequired -> {
                                codeNeeded = true
                                captchaEpoch = System.currentTimeMillis()
                                securityCode = ""
                                error = r.msg ?: "需要图形验证码"
                            }
                            is SdApi.LoginResult.Failed -> error = r.msg
                            is SdApi.LoginResult.NetworkError -> {
                                // 三态里的「网络」态：只可能是连接层问题（断网、超时、证书）。
                                // 异常类名只进调试日志，不摆给用户看——工单 01 用户看到的就是
                                // 「IllegalArgumentException」这类类名。服务端拒绝与密码错误走 Failed。
                                if (io.github.deserthouse.sdgun.BuildConfig.DEBUG) {
                                    android.util.Log.d(
                                        "SDGunLogin",
                                        "login network error: ${r.throwable.javaClass.name}: ${r.throwable.message}",
                                    )
                                }
                                error = "网络异常，请检查网络后重试"
                            }
                        }
                        busy = false
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.height(22.dp), strokeWidth = 2.dp)
                } else {
                    Text("登录")
                }
            }
            // A5-1：游客认证入口（注册/找回=站方 H5；webview 壳承载，零账号红线不变）。
            // 2026-11-02 装机实读修正：首版 Row 被插进 Button 内容作用域（渲染进胶囊内
            // 不可辨）——A1-9「replace 落点语义」家族，装机读图抓出后移出 Button 块。
            if (onOpenUrl != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    TextButton(onClick = {
                        onOpenUrl?.invoke(
                            "https://bbs.sdgun.com.cn/member.php?mod=register&mobile=2")
                    }) { Text("注册账号") }
                    TextButton(onClick = {
                        onOpenUrl?.invoke(
                            "https://bbs.sdgun.com.cn/member.php?mod=logging" +
                                "&action=lostpasswd&mobile=2")
                    }) { Text("找回密码") }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

/**
 * F01 验证码图（官方 piccode 同源）：epoch 变化即重载；点击整块=刷新（换图并清码）。
 * 复用 GalleryBitmapLoader（有界采样/取消随组合）；logcat SDGCaptcha 行供装机走查断言。
 */
@Composable
private fun CaptchaImage(epoch: Long, onRefresh: () -> Unit) {
    val url = remember(epoch) { SdApi.captchaUrl(epoch) }
    var bmp by remember(epoch) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var failed by remember(epoch) { mutableStateOf(false) }
    android.util.Log.d("SDGCaptcha", "load epoch=$epoch")
    DisposableEffect(epoch) {
        val reqId = epoch.hashCode()
        GalleryBitmapLoader.load(
            url, reqId, target = 512,
            onReady = { b -> bmp = b },
            onError = { failed = true },
        )
        onDispose { GalleryBitmapLoader.cancel(url, reqId, target = 512) }
    }
    // B1-10（V8）：验证码图自带白底——容器不再垫 surfaceVariant 灰底（信箱拼贴感），
    // 改 1dp 描边+白底贴合；高度提到 88dp 让 3 字符图更饱满
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(88.dp)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surface)
            .border(
                1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small,
            )
            .clickable(onClick = onRefresh),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        when {
            b != null -> Image(
                bitmap = b.asImageBitmap(),
                contentDescription = "图形验证码（点击刷新）",
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            )
            failed -> Text(
                "验证码加载失败，点击重试",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> CircularProgressIndicator(
                modifier = Modifier.height(22.dp), strokeWidth = 2.dp,
            )
        }
    }
}

/**
 * 账号页（R-A1 简版）：已登录态展示+退出。完整原生个人中心（myInfo）属 R-A2。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(
    prefs: AppPrefs,
    onBack: () -> Unit,
) {
    val account by prefs.apiAccount.collectAsState()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("我的账号") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("已登录", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary)
                    Text(account, style = MaterialTheme.typography.titleMedium)
                    // A-9（AD10）：旧文案说「个人中心、消息与收藏将在后续版本接入」——这些功能早就在了；换成不带技术用语的说法
                    Text(
                        "这里的登录和网页版互不影响。消息、收藏、个人中心都可以直接在这里用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(
                onClick = { io.github.deserthouse.sdgun.core.session.SessionManager.store.onLogout() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("退出登录（清除本机会话）")
            }
        }
    }
}