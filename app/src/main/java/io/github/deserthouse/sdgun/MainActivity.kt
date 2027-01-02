package io.github.deserthouse.sdgun

import android.content.BroadcastReceiver
import io.github.deserthouse.sdgun.feature.settings.SettingsScreen
import io.github.deserthouse.sdgun.feature.feed.NewsScreen
import io.github.deserthouse.sdgun.feature.feed.FocusPage
import io.github.deserthouse.sdgun.feature.feed.FocusChannel
import io.github.deserthouse.sdgun.feature.feed.focusShellTitle
import io.github.deserthouse.sdgun.feature.feed.FocusTab
import io.github.deserthouse.sdgun.feature.feed.FocusRepository
import io.github.deserthouse.sdgun.feature.feed.FocusViewModel
import io.github.deserthouse.sdgun.feature.profile.COLLECT_EMPTY_TEXT
import io.github.deserthouse.sdgun.feature.profile.collectFirstPageState
import io.github.deserthouse.sdgun.feature.community.HomeScreen
import io.github.deserthouse.sdgun.feature.community.CommunityPage
import io.github.deserthouse.sdgun.feature.community.BoardPage
import io.github.deserthouse.sdgun.feature.community.BoardViewModel
import io.github.deserthouse.sdgun.feature.thread.ReplySheet
import io.github.deserthouse.sdgun.feature.thread.SYNTHETIC_POST_INFO
import io.github.deserthouse.sdgun.feature.thread.HttpUploadTransport
import io.github.deserthouse.sdgun.feature.thread.PostContent
import io.github.deserthouse.sdgun.feature.thread.ThreadPostForm
import io.github.deserthouse.sdgun.feature.thread.ThreadPostSheet
import io.github.deserthouse.sdgun.feature.thread.UploadKind
import io.github.deserthouse.sdgun.feature.thread.UploadQueueLogic
import io.github.deserthouse.sdgun.feature.thread.UploadQueueOwner
import io.github.deserthouse.sdgun.feature.thread.UploadState
import io.github.deserthouse.sdgun.feature.thread.UploadTaskItem
import io.github.deserthouse.sdgun.feature.thread.UploadTasksSaver
import io.github.deserthouse.sdgun.feature.thread.UploadTransport
import io.github.deserthouse.sdgun.feature.thread.ImagePickPlan
import io.github.deserthouse.sdgun.feature.thread.imagePickPlan
import io.github.deserthouse.sdgun.feature.thread.UserPickerSheet
import io.github.deserthouse.sdgun.feature.thread.ThreadPage
import io.github.deserthouse.sdgun.feature.thread.ThreadViewModel
import io.github.deserthouse.sdgun.feature.thread.uploadTransportFor
import io.github.deserthouse.sdgun.feature.account.LoginScreen
import io.github.deserthouse.sdgun.feature.account.ProfilePage
import io.github.deserthouse.sdgun.feature.messages.MessagesPage
import io.github.deserthouse.sdgun.feature.messages.messageGroupsFor
import io.github.deserthouse.sdgun.feature.messages.withData
import io.github.deserthouse.sdgun.core.designsystem.AppBottomBar
import io.github.deserthouse.sdgun.core.mutation.FakeMutationGateway
import io.github.deserthouse.sdgun.core.mutation.HttpMutationGateway
import io.github.deserthouse.sdgun.core.mutation.MutationGateway
import io.github.deserthouse.sdgun.core.mutation.MutationKind
import io.github.deserthouse.sdgun.core.mutation.MutationRequest
import io.github.deserthouse.sdgun.core.mutation.MutationRunner
import io.github.deserthouse.sdgun.core.model.MutationState
import io.github.deserthouse.sdgun.core.model.WriteUi
import io.github.deserthouse.sdgun.core.model.WriteUiPhase
import io.github.deserthouse.sdgun.data.repository.DraftStore
import io.github.deserthouse.sdgun.BuildConfig
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.BoardRepository
import io.github.deserthouse.sdgun.data.repository.BoardListRepository
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import io.github.deserthouse.sdgun.data.repository.ThreadRepository
import io.github.deserthouse.sdgun.core.network.SdApi
import io.github.deserthouse.sdgun.data.repository.AppPrefs
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.lifecycle.repeatOnLifecycle
import io.github.deserthouse.sdgun.core.designsystem.SDGunTheme
import kotlinx.coroutines.launch
import io.github.deserthouse.sdgun.web.ThemeInjector
import io.github.deserthouse.sdgun.web.UrlRules
import io.github.deserthouse.sdgun.web.WebState
import io.github.deserthouse.sdgun.web.createForumWebView

class MainActivity : ComponentActivity() {

    // Activity 级持有：后台冻结导致的 relaunch 用 saveState/restoreState 保住 WebView 历史
    private lateinit var state: WebState
    private lateinit var webView: WebView

    // 仅 debug 构建注册：b64→JS 求值桥，供 AVD 自动化驱动 WebView 表单
    // （release 不编译进签名产物；导出范围=本机模拟器调试面）
    private var debugJsReceiver: BroadcastReceiver? = null
    private var debugFaultReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        io.github.deserthouse.sdgun.core.network.SdApi.appContext = applicationContext
        state = WebState()
        val restored = savedInstanceState?.getBundle(KEY_WEB_STATE)
        // AV-01：WebView 必须 Activity Context——applicationContext 构建的实例缺窗口 token，
        // 站方原生 select 弹层（SelectPopup.show）全部 BadTokenException
        webView = createForumWebView(this, state, startUrl = null)
        state.webView = webView
        // 批 F（2027-01-01；独立复审 R7-23）：网页的渲染进程退出了（onRenderProcessGone，ForumWebView 里接的）——
        // 原来没处理，系统会把整个应用结束。现在换一个新实例、接着显示原来那一页。
        // 旧的不能再用：先停掉它上面的桥，从界面上摘下来销毁；网页的后退历史跟它一起没了
        state.onRendererGone = {
            val old = webView
            val url = state.currentUrl.takeIf { it.startsWith("http") } ?: UrlRules.HOME
            state.onCleared?.invoke()
            runCatching { (old.parent as? android.view.ViewGroup)?.removeView(old) }
            runCatching { old.stopLoading(); old.destroy() }
            webView = createForumWebView(this, state, startUrl = null)
            state.webView = webView
            webView.loadUrl(url)
        }
        restored?.let { webView.restoreState(it) }
        if (webView.copyBackForwardList().size == 0) {
            if (!handleViewIntent(intent)) {
                webView.loadUrl(UrlRules.HOME)
            }
        }
        // 进程被系统结束之后带着存下来的状态重建、这时外部又送来一条链接（独立复审 R8-04「链接会被丢」）：2027-01-01 在设备上
        // 量过（Android 16，`am kill` 之后分别点 https 与 shuidan:// 两种形态各两趟）——系统重建这个实例之后照样经 onNewIntent
        // 把新链接送进来，两种都开了，没有丢。这里不需要另处理（在 onCreate 里再处理一遍会与 onNewIntent 重复）

        // S1-9：调试桥可经设置页关闭（默认开）；release 构建永不注册
        val prefs = AppPrefs(applicationContext)
        // A70-03：会话单入口初始化（登录/退出唯一写路=SessionStore.onLogin/onLogout）
        io.github.deserthouse.sdgun.core.session.SessionManager.init(prefs)
        // 批 F：赞过 / 收藏过的记录接上偏好文件（WriteMemory）
        io.github.deserthouse.sdgun.core.model.WriteMemories.init(applicationContext)
        val debugBridgeEnabled = prefs.debugBridge.value
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 && debugBridgeEnabled) {
            debugJsReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, i: Intent) {
                    val b64 = i.getStringExtra("b64") ?: return
                    android.util.Log.d("JsBridge", "recv ${b64.length} chars")
                    runCatching {
                        val js = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
                        webView.evaluateJavascript(js, null)
                    }.onFailure { android.util.Log.w("JsBridge", "eval fail", it) }
                }
            }
            val filter = IntentFilter("io.github.deserthouse.sdgun.JS")
            if (Build.VERSION.SDK_INT >= 33) {
                // A-03 收窄实验结论（2026-10-15 实测）：RECEIVER_NOT_EXPORTED 连 adb shell
                // 广播一并拦截，自动化探针（tests/jsprobe.py）整体失效。保持 EXPORTED——
                // 威胁面=与 debug 构建同设备的第三方 app（release 不注册本 receiver），
                // 实际风险极小；正式收窄走"开发者选项开关"方案，见 android_work_plan。
                registerReceiver(debugJsReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(debugJsReceiver, filter)
            }
            // A-18 / A-23：故障注入，上机脚本验证失败态用（同样只在 debug 构建、调试桥开着时注册）。
            // target=news（默认）：聚焦接口接下来 count 次请求回成 kind；target=image：接下来 count 次取图直接当失败。
            // kind: transport（没回应）/ business（success:false）/ malformed（HTML 错误页）/ off
            debugFaultReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, i: Intent) {
                    // 自测（图片链路）：跑完写一行 logcat；kind = resize / avatar / thumb，uri 是应用自己目录里的 file://
                    if (i.action == SELFTEST_ACTION) {
                        val kind = i.getStringExtra("kind") ?: ""
                        val uri = i.getStringExtra("uri") ?: ""
                        val line = if (kind == "thumb") {
                            io.github.deserthouse.sdgun.feature.thread.videoThumbSelfTest(
                                context, uri, i.getIntExtra("edge", 720),
                            )
                        } else {
                            io.github.deserthouse.sdgun.core.image.ImageSelfTest.run(
                                context, kind, uri,
                                i.getIntExtra("edge", 0), i.getIntExtra("maxBytes", 0),
                                i.getBooleanExtra("square", false),
                            )
                        }
                        io.github.deserthouse.sdgun.core.image.ImageSelfTest.log(line)
                        return
                    }
                    val kind = i.getStringExtra("kind")
                    val count = i.getIntExtra("count", 1)
                    val left = if (kind == null || kind == "off") 0 else count
                    when (i.getStringExtra("target")) {
                        "image" -> io.github.deserthouse.sdgun.core.image.SdImages.setDebugFault(left)
                        // 批 A2 ⑪：接下来 count 次列表增强取数直接当失败
                        "enrich" -> io.github.deserthouse.sdgun.web.EnrichBridge.setDebugFault(left)
                        // 批 A2 A-13：「检查更新」的假应答。kind: available（有新版本）/ fail（连不上）/ off
                        "update" -> io.github.deserthouse.sdgun.feature.settings.UpdateCheck.setDebugFixture(kind)
                        // 2026-12-10：板块帖子列表接下来 count 次请求回成 kind（transport / rejected / malformed）
                        "board" -> io.github.deserthouse.sdgun.data.repository.BoardListRepository.setFault(kind, count)
                        // 2026-12-12：合成数据的私有列表页下一次按登录失效呈现（上机核「登录过期时的去处」用；off 撤掉）
                        "auth" -> io.github.deserthouse.sdgun.core.model.DebugFaultStore.save(
                            io.github.deserthouse.sdgun.core.model.DebugFaultStore.AUTH,
                            if (kind == null || kind == "off") null else "1",
                        )
                        // 2026-12-10：接下来 count 次帖子图片换成长图夹具（上机核「长图压住下面的内容」用）；off 撤掉。
                        // kind 填 fill = 夹具按 2.6.1 及以前的画法画（上机检查的反例）
                        "tallimage" -> io.github.deserthouse.sdgun.feature.thread.TallImageFixture
                            .set(if (kind == null || kind == "off") 0 else count, legacyDraw = kind == "fill")
                        // 批 F：让网页的渲染进程退出（加载 chrome://crash，调试包里 ForumWebView 放行它）——
                        // 上机检查「渲染进程退出后应用不关、换实例接着用」用
                        "renderer" -> runOnUiThread { state.webView?.loadUrl("chrome://crash") }
                        else -> io.github.deserthouse.sdgun.data.repository.NewsRepository.setFault(kind, count)
                    }
                }
            }
            val faultFilter = IntentFilter("io.github.deserthouse.sdgun.FAULT").apply { addAction(SELFTEST_ACTION) }
            if (Build.VERSION.SDK_INT >= 33) {
                // 和上面的调试桥同口径：adb shell 的广播也要能送到（RECEIVER_NOT_EXPORTED 会拦掉）
                registerReceiver(debugFaultReceiver, faultFilter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(debugFaultReceiver, faultFilter)
            }
            // 上机脚本先注入、再冷启：把上一次进程落盘的故障装回来
            io.github.deserthouse.sdgun.data.repository.NewsRepository.restoreFault()
            io.github.deserthouse.sdgun.data.repository.BoardListRepository.restoreFault()
            io.github.deserthouse.sdgun.feature.thread.TallImageFixture.restore()
            io.github.deserthouse.sdgun.core.image.SdImages.restoreDebugFault()
            io.github.deserthouse.sdgun.web.EnrichBridge.restoreDebugFault()
            io.github.deserthouse.sdgun.feature.settings.UpdateCheck.restoreDebugFixture()
        }

        setContent {
            val dynamicColor by prefs.dynamicColor.collectAsState()
            SDGunTheme(dynamicColor = dynamicColor) {
                // 批 4（2.7.0）：testTag 报成界面树里的 resource-id（uiautomator dump 才看得到）。上机检查按它认页签
                // （av26、av18 的 focus_tab_n / focus_feed_n），不按位置猜；读屏软件不读 resource-id，对用户没有可见的变化
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.semantics { testTagsAsResourceId = true },
                ) {
                    // 批 F：组合里读 state.webView——渲染进程退出之后 Activity 换了实例，下面的都跟着换
                    state.webView?.let { AppRoot(prefs, state, it) }
                }
            }
        }
    }

    override fun onDestroy() {
        debugJsReceiver?.let { runCatching { unregisterReceiver(it) } }
        debugFaultReceiver?.let { runCatching { unregisterReceiver(it) } }
        state.destroyed = true
        state.onCleared?.invoke()
        // A-06 残余：销毁时完成挂起的文件选择回调（恰好一次，取消=null）
        state.consumeFileChooserResult(null)
        CookieManager.getInstance().flush()
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleViewIntent(intent)
    }

    /** 处理论坛链接唤起；返回是否消费了 URL */
    private fun handleViewIntent(intent: android.content.Intent): Boolean {
        val uri = intent.data ?: return false
        // Q1（A1-8）：shuidan:// typed Target——forumThreadList/forumThread/user 三形态原生直达；
        // 未知 shuidan host=可恢复回退（回聚焦 tab），不吞死链也不外漏浏览器
        if (uri.scheme == "shuidan") {
            when (val t = io.github.deserthouse.sdgun.core.navigation.TargetParser.parse(uri.toString())) {
                is io.github.deserthouse.sdgun.core.navigation.Target.Board ->
                    state.pendingNativeRoute = "board/${t.fid}"
                is io.github.deserthouse.sdgun.core.navigation.Target.Thread -> {
                    state.pendingNativeRoute =
                        "thread/${t.tid}/0" + (t.pid?.let { "?pid=$it" } ?: "")
                    // A-20：带楼层的深链记一条定位请求；落到哪个栈项由 AppRoot 在导航后绑定
                    if (t.pid != null) state.threadLocate.request(t.tid, t.pid)
                }
                is io.github.deserthouse.sdgun.core.navigation.Target.User ->
                    state.pendingNativeRoute = "user/${t.uid}"
                else -> state.pendingNativeRoute = "focus"
            }
            state.nativeRouteTick++
            return true
        }
        val url = uri.toString()
        return if (UrlRules.classify(url) is UrlRules.Verdict.Internal) {
            webView.loadUrl(UrlRules.normalizeInternal(url))
            // A-08：深链可能发生在设置页路由上——通知 UI 把路由切回 home，
            // 否则目标内容已在 WebView 里加载而用户还看着设置页
            state.deepLinkTick++
            true
        } else false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val webBundle = Bundle().also { webView.saveState(it) }
        outState.putBundle(KEY_WEB_STATE, webBundle)
    }

    private companion object {
        const val KEY_WEB_STATE = "webview_state"
        /** 调试包自测入口（图片缩图 / 头像裁剪 / 视频封面）：这些代码只能用在设备的图形环境里验 */
        const val SELFTEST_ACTION = "io.github.deserthouse.sdgun.SELFTEST"
    }
}

@Composable
private fun AppRoot(prefs: AppPrefs, state: WebState, webView: WebView) {
    val navController = rememberNavController()

    // A70-02：根目的地=四 tab 本身（聚焦/社区/消息/我的），全局选中由 route 单源推导；
    // 网页 URL 只描述兼容 WebView 页内部状态，不再反推 tab。
    // launchSingleTop=重选当前 tab 不重复入栈（不重载）；saveState/restoreState 保各 tab 状态
    // Q5（A1-10）：搜索入口——原生搜索页（圈子+用户双通道；帖子全文搜索=页内 H5 桥接）
    fun openSearch() {
        navController.navigate("search") { launchSingleTop = true }
    }

    /** 进兼容壳的落点（论坛深链 / 站内其它网页链接）：先把当前 tab 的页面栈原样收起（popUpTo("focus") +
     *  saveState），再把兼容壳压到「聚焦」上面——兼容壳不属于任何一个 tab 的页面栈。
     *  已经在兼容壳里（换网页）就什么都不做。
     *
     *  此前是直接压在当前 tab 上面（2026-12-05 实测）：在「我的」页收到深链，栈= 聚焦 > 我的 > 兼容壳；
     *  这时点底栏「我的」，navigateTab 的 popUpTo(saveState) 把「我的 + 兼容壳」整条存下（NavController
     *  存的是整条被弹出的栈，按栈里每个页面的 id 各存一份），restoreState 再按「我的」的 id 把整条还原，
     *  兼容壳仍在最上面——点了没反应；兼容壳的返回键又是网页内后退 / 回桌面，弹不下去，
     *  这个 tab 之后每次选中都还原出兼容壳，重启应用前一直回不去。
     *  shuidan:// 落到原生板块 / 帖子页时不走这里：原生页没有底栏、返回键照常弹栈，保持压在当前页上面，
     *  返回时能回到跳转前那一页 */
    fun openShell() {
        if (navController.currentBackStackEntry?.destination?.route == "home") return
        navController.navigate("home") {
            popUpTo("focus") { saveState = true }
            launchSingleTop = true
        }
    }

    /** 站内打开帖子。带楼层：进页面后定位到那一楼（A-20，与深链走同一条定位请求） */
    fun openThread(tid: Long, pid: Long?) {
        if (pid != null) state.threadLocate.request(tid, pid)
        navController.navigate("thread/$tid/0" + (pid?.let { "?pid=$it" } ?: "")) {
            launchSingleTop = true
        }
        state.threadLocate.bind(navController.currentBackStackEntry?.id)
    }

    fun navigateTab(index: Int) {
        val route = when (index) {
            0 -> "focus"
            1 -> "community"
            2 -> "messages"
            3 -> "profile"
            else -> return
        }
        navController.navigate(route) {
            popUpTo("focus") { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    // A-06：按网页声明的契约选系统选择器——多选契约与任意 MIME 直传
    val singlePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> state.consumeFileChooserResult(uri?.let { listOf(it) }) }
    val multiPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris -> state.consumeFileChooserResult(uris.toList()) }
    LaunchedEffect(Unit) {
        state.requestImagePick = { req ->
            if (req.multiple) multiPicker.launch(req.mimeType) else singlePicker.launch(req.mimeType)
        }
    }

    // A29：shuidan:// 等命中原生路由时跳转（板块/帖子参数路由）
    LaunchedEffect(state.nativeRouteTick) {
        val route = state.pendingNativeRoute
        if (state.nativeRouteTick > 0 && route != null) {
            navController.navigate(route) { launchSingleTop = true }
            state.threadLocate.bind(navController.currentBackStackEntry?.id)
            state.pendingNativeRoute = null
        }
    }

    // A-08：论坛深链发生时切到兼容壳路由（WebView 已加载目标内容）。
    // A70：home 不再是 startDestination——栈上没有 home 可回退，改用 navigate 入栈
    // （冷启深链：起始在 focus，效果触发后落到兼容壳；Back 再回 tab）
    LaunchedEffect(state.deepLinkTick) {
        if (state.deepLinkTick > 0) openShell()
    }

    // 设置快照同步进 WebState（WebView 回调读取的是这里的最新值）；
    // 主题/注入开关变更时对当前页即时生效（SDG_APPLY 只重发变量层 / 或移除全部节点）
    val webTheme by prefs.webTheme.collectAsState()
    val textZoom by prefs.textZoom.collectAsState()
    val colorScheme = MaterialTheme.colorScheme
    val rootView = LocalView.current
    val appContext = LocalContext.current
    // 批 F：webView 也是键——渲染进程退出之后换了实例，底色和页面脚本要给新实例再来一遍
    LaunchedEffect(colorScheme, webTheme, webView) {
        state.webThemeEnabled = webTheme
        webView.setBackgroundColor(colorScheme.background.toArgb())
        // 主题开关关着时页面里也要有脚本的定义：相册点击、裂图处理不随开关停用（批 A2 ⑨）
        state.pageBaseJs = ThemeInjector.applyScript(appContext)
        state.pageThemeJs = state.pageBaseJs + "\n" + ThemeInjector.applyCall(colorScheme)
        // AR-05：earlyBg 受开关门控——关闭后 onPageStarted 不再注入底色
        state.earlyBgJs = if (webTheme) ThemeInjector.earlyBgJs(colorScheme) else ""
        state.earlyApplyJs = if (webTheme) ThemeInjector.earlyApplyScript(appContext, colorScheme) else ""
        val js = if (webTheme) state.pageThemeJs else ThemeInjector.removeCall()
        webView.evaluateJavascript(js, null)
        // AV-09：uiMode 在 configChanges（Activity 不重建），enableEdgeToEdge 只在
        // onCreate 决定一次栏图标明暗——明暗热切换后必须随实际色板更新，
        // 否则深→浅后状态栏白图标融进浅背景。亮度公式与 ThemeInjector.variableCss 一致。
        (rootView.context as? android.app.Activity)?.window?.insetsController?.let { ctrl ->
            val argb = colorScheme.surface.toArgb()
            val lum = 0.299 * ((argb shr 16) and 0xFF) +
                0.587 * ((argb shr 8) and 0xFF) + 0.114 * (argb and 0xFF)
            val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            ctrl.setSystemBarsAppearance(if (lum >= 128) mask else 0, mask)
        }
    }
    LaunchedEffect(textZoom, webView) { webView.settings.textZoom = textZoom }

    // 批 5：点了聚焦页官方模块里「官方客户端独有的功能」时那一句说明开着没开（名字）；在导航图之外持有，
    // 说明画在聚焦页的路由里（openModuleLink 在下面用到它，所以声明在前面）
    var moduleNote by remember { mutableStateOf<String?>(null) }
    // 聚焦/资讯卡链接分流（AR-01 同源）：bbs 域内→兼容 WebView 壳内浏览；域外→系统浏览器
    // Q1（A4-5/深链统一）：可识别的站方 web 形态（viewthread/forumdisplay/space-uid）升级为
    // 原生路由（通知行/正文链接块/媒体外开共用此入口）；其余仍走 WebView 壳
    fun openLink(url: String) {
        val t = io.github.deserthouse.sdgun.core.navigation.TargetParser.parse(url)
        if (t is io.github.deserthouse.sdgun.core.navigation.Target.Board) {
            navController.navigate("board/${t.fid}") { launchSingleTop = true }; return
        }
        if (t is io.github.deserthouse.sdgun.core.navigation.Target.Thread) {
            openThread(t.tid, t.pid)
            return
        }
        if (t is io.github.deserthouse.sdgun.core.navigation.Target.User) {
            navController.navigate("user/${t.uid}") { launchSingleTop = true }; return
        }
        // Web/null：站内→兼容壳；域外→系统浏览器
        when (UrlRules.classify(url)) {
            is UrlRules.Verdict.Internal -> {
                webView.loadUrl(UrlRules.normalizeInternal(url))
                openShell()
            }
            else -> runCatching {
                appContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        }
    }

    /**
     * 批 5（2027-01-01，审查报告 §三十八 38.2「链接怎么走」）：聚焦页官方模块里的一个链接去哪。判法是 ModuleLinks.classify
     * （纯函数、有真值表），这里只做分流：帖子 / 板块 / 用户走应用里的页面；站内的网页进兼容壳；要登录而没登录的先进登录面；
     * 站外的弹「外部链接」对话框（与网页里点站外链接同一个状态、同一张脸）；官方客户端独有的功能给一句说明。
     * 登没登录与聚焦页拿到的是同一个来源（prefs.apiToken）。
     */
    fun openModuleLink(name: String, link: String) {
        val loggedIn = prefs.apiToken.value.isNotBlank()
        when (val t = io.github.deserthouse.sdgun.feature.feed.ModuleLinks.classify(link, loggedIn, name)) {
            is io.github.deserthouse.sdgun.feature.feed.ModuleLink.Thread -> openThread(t.tid, t.pid)
            is io.github.deserthouse.sdgun.feature.feed.ModuleLink.Board ->
                navController.navigate("board/${t.fid}") { launchSingleTop = true }
            is io.github.deserthouse.sdgun.feature.feed.ModuleLink.User ->
                navController.navigate("user/${t.uid}") { launchSingleTop = true }
            is io.github.deserthouse.sdgun.feature.feed.ModuleLink.SiteWeb -> {
                webView.loadUrl(UrlRules.normalizeInternal(t.url))
                openShell()
            }
            is io.github.deserthouse.sdgun.feature.feed.ModuleLink.Login -> navController.navigate("login")
            is io.github.deserthouse.sdgun.feature.feed.ModuleLink.External -> state.externalLink = t.url
            is io.github.deserthouse.sdgun.feature.feed.ModuleLink.AppOnly -> moduleNote = t.name
            io.github.deserthouse.sdgun.feature.feed.ModuleLink.None -> {}
        }
    }

    /**
     * 批 5：板块速览列哪些——进过的板块（本机记的）+ 板块树里的名字（没带名字进来的板块要靠它补；缺省的七个的名字也从它来）。
     * 每一条记录都有名字时不动板块树；动的话用取过一次的那份（BoardRepository 的缓存），取不到就只列有名字的
     */
    suspend fun quickBoardsNow(): List<io.github.deserthouse.sdgun.feature.feed.QuickBoard> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val recent = io.github.deserthouse.sdgun.feature.feed.RecentBoardsStore.load(appContext)
            val names: Map<Long, String> =
                if (recent.isNotEmpty() && recent.all { it.name.isNotBlank() }) emptyMap()
                else runCatching {
                    io.github.deserthouse.sdgun.data.repository.BoardRepository.fetchTreeCached()
                }.getOrDefault(emptyList()).flatMap { it.boards }.associate { it.fid to it.name }
            io.github.deserthouse.sdgun.feature.feed.quickBoards(recent) { names[it] }
        }

    /**
     * 退出登录：撤掉本应用的登录，一并清掉应用内网页的登录信息。
     * 2026-12-10（独立复审 R7-15 / R8-18）：原来只清本应用的登录，网页组件里论坛域的 Cookie 原样留着——
     * 在网页里登录过、或者点过「同步网页会话」的人，换号之后应用内打开的论坛网页还是前一个账号的身份。
     * 按钮上写的「清除本机会话」现在名副其实。清完让网页组件回到游客首页，下次进网页壳不是一张登录态的旧页面。
     */
    fun signOut() {
        io.github.deserthouse.sdgun.core.session.SessionManager.store.onLogout()
        runCatching {
            val cookies = android.webkit.CookieManager.getInstance()
            cookies.removeAllCookies(null)
            cookies.flush()
            webView.loadUrl(UrlRules.HOME)
        }
    }

    /** A1-3：附件下载（系统 DownloadManager；带 WebView Cookie 供站方附件鉴权） */
    fun downloadAttachment(url: String, name: String) {
        runCatching {
            val req = android.app.DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(name.ifBlank { "附件" })
                setDescription("SDGun 附件下载")
                setNotificationVisibility(
                    android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                android.webkit.CookieManager.getInstance().getCookie(url)?.let {
                    addRequestHeader("Cookie", it)
                }
                setDestinationInExternalPublicDir(
                    android.os.Environment.DIRECTORY_DOWNLOADS,
                    name.ifBlank { "attachment_${System.currentTimeMillis()}" },
                )
            }
            (appContext.getSystemService(android.content.Context.DOWNLOAD_SERVICE)
                as android.app.DownloadManager).enqueue(req)
        }
    }

    // A70-01：新原生页全部接入真实导航；"home"（WebView 兼容壳）保留为设置分支/深链落点
    // Q2：写网关上提到 NavHost 级——thread/收藏/用户/会话四处写面共用同一 fake 门控
    val mutFakeMode by prefs.mutationFake.collectAsState()
    val mutGateway: MutationGateway =
        if (BuildConfig.DEBUG && mutFakeMode != "off") FakeMutationGateway(mutFakeMode)
        else HttpMutationGateway()
    // 安全与隐私页在调试包上的假服务（零触网）：进程里只有这一份，放在导航图之外持有——
    // 进了页面、改了、退出来再进，读到的还是改过的值（跟着页面 remember 的话退出来就丢了）
    val secFakeService = remember {
        if (BuildConfig.DEBUG) {
            io.github.deserthouse.sdgun.feature.account.FakePrivacyService(branch = { mutFakeMode })
        } else null
    }
    // A-5（AD06）：聚焦页的数据、当前频道和各频道的滚动位置提到导航图之外持有。
    // 进帖子再返回时 composable("focus") 会从头组合，页内 remember 的东西全部重建——此前因此回到第 1 页、
    // 刚才点的那张卡片不见了。频道、已加载的页、翻页游标、滚动位置都跟着 Activity 活着，返回时原样接上；
    // 下拉刷新照旧回第 1 页
    val focusScope = rememberCoroutineScope()
    val focusVm = remember { FocusViewModel(FocusRepository(), focusScope) }
    var focusChannel by remember { mutableStateOf(FocusChannel.WUYU) }
    // 批 5（2027-01-01，审查报告 §三十八）：聚焦页的官方模块（轮播、常用工具、横幅、公告），同样提到导航图之外持有——
    // 从帖子 / 作者页回来时模块还在，不重取
    val moduleStore = remember { io.github.deserthouse.sdgun.feature.feed.FocusModulesStore(focusScope) }
    // 板块速览：进过一个板块记一笔之后让聚焦页重算（记在板块页的路由里）
    var recentBoardsTick by remember { mutableIntStateOf(0) }
    // 批 4（频道一比一对齐官方）：一级页签各自记住最后看的那一路——换到别的页签再回来还是它；没看过的从第一路开始
    // （判法是 nextFeedOnTab，纯函数、有真值表）。也提到导航图之外持有：进帖子再返回时不复位
    val focusLastFeed = remember { androidx.compose.runtime.mutableStateMapOf<FocusTab, FocusChannel>() }
    val focusListStates = FocusChannel.entries.associateWith {
        androidx.compose.foundation.lazy.rememberLazyListState()
    }
    // 批 F（2027-01-01）：页签行收尽了没有，跟着每个频道的滚动位置一起放在导航图之外（与上面同一个地方）——
    // 从帖子 / 作者页回来时列表接着原来的位置，页签行也接着原来的收放。详规里原来写的是「回来时是放开的」，
    // 结果列表位置留着、页签行放开，内容整体下移一个页签区（82 dp），贴着屏底点进去的那张卡回来就看不见了
    val focusFoldStates = FocusChannel.entries.associateWith {
        androidx.compose.runtime.saveable.rememberSaveable(saver = io.github.deserthouse.sdgun.feature.feed.FocusFoldState.Saver) {
            io.github.deserthouse.sdgun.feature.feed.FocusFoldState()
        }
    }
    // A-22（Codex 2026-12-01 审查）：板块页、帖子页的数据同样提到导航图之外持有。
    // 此前这两页进了帖子 / 作者页再返回时从头组合，数据从第 1 页重拉——板块翻过第 1 页的话，
    // 恢复出来的滚动位置落在只有第 1 页的列表上，被挤到第 1 页末尾（实测目标行下移 905 px）
    val pageScope = rememberCoroutineScope()
    val boardVms = remember { io.github.deserthouse.sdgun.core.model.PageVmStore<Long, BoardViewModel>(12) }
    val threadVms = remember { io.github.deserthouse.sdgun.core.model.PageVmStore<Long, ThreadViewModel>(6) }
    // 批 6 ①（审查报告 §三十九）：加入 / 退出的状态与「我的板块」的行，同样提到导航图之外持有——社区页与板块页
    // 两处共用，进帖子再回来、换页签再回来都还在；换号 / 登出跟着会话清空
    val joinStore = remember {
        io.github.deserthouse.sdgun.feature.community.BoardJoinStore(
            pageScope,
            { io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value },
            { c -> io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.isCurrent(c) },
        )
    }
    val joinSession by io.github.deserthouse.sdgun.core.session.SessionManager.store.session.collectAsState()
    LaunchedEffect(joinSession) { joinStore.reset() }
    // 待核对的那一句对话框开着的是哪个板块（两个路由共用一份）
    var joinVerifyFid by remember { mutableStateOf<Long?>(null) }
    // 点「+ 加入」/「已加入」：游客去登录页、不发请求；其余交给 joinStore（先换样子再发）。假服务模式下让 store 记着
    // 站方确认了的那一下（合成会话重取「我的板块」时要它）
    val joinFake = { BuildConfig.DEBUG && prefs.mutationFake.value != "off" }
    fun joinToggle(fid: Long) {
        val t = prefs.apiToken.value
        if (t.isBlank()) {
            navController.navigate("login")
            return
        }
        joinStore.toggle(fid, t, mutGateway, rememberFake = joinFake())
    }
    // 批 6 ②（审查报告 §四十二）：主楼作者的关注——状态与写按作者编号存在导航图之外，进作者页再回来还在；换号 / 登出清空
    val threadFollows = remember {
        io.github.deserthouse.sdgun.feature.thread.ThreadFollowStore(
            pageScope,
            { io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value },
            { c -> io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.isCurrent(c) },
        )
    }
    LaunchedEffect(joinSession) { threadFollows.reset() }
    // 批 6 ④（审查报告 §四十三）：黑名单——名单与写同样提到导航图之外持有：他人主页的「拉黑 / 已拉黑」与黑名单页两处共用，
    // 进谁的主页都知道在不在名单里；换号 / 登出清空
    val blacklist = remember {
        io.github.deserthouse.sdgun.feature.profile.BlacklistStore(
            pageScope,
            { io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value },
            { c -> io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.isCurrent(c) },
        )
    }
    LaunchedEffect(joinSession) { blacklist.reset() }
    /** 待核对的对话框开着的是哪一位作者 */
    var followVerifyUid by remember { mutableStateOf<Long?>(null) }
    /** 关注状态要不要重读（每次核对 +1） */
    var followReadTick by remember { mutableIntStateOf(0) }
    // A-11：「我的回复」的分页状态也提到导航图之外——点进一条回复再返回，已加载的页和位置还在
    val repliesVms = remember {
        io.github.deserthouse.sdgun.core.model.PageVmStore<String, io.github.deserthouse.sdgun.feature.profile.MyRepliesPager>(2)
    }
    // ── A-09：「消息」的未读（四个一级页共用一份）。合成模式下不请求，直接给夹具 ──
    val unreadToken by prefs.apiToken.collectAsState()
    val unreadFakeRaw by prefs.profileFake.collectAsState()
    val unreadFake = androidx.compose.runtime.rememberUpdatedState(unreadFakeRaw)
    val unreadOwner = remember {
        io.github.deserthouse.sdgun.feature.messages.UnreadOwner(pageScope) { t ->
            when (unreadFake.value) {
                "data" -> ProfileRepository.PrivateResult.Ok(ProfileRepository.Unread(count = 5, hasLetter = true))
                "empty" -> ProfileRepository.PrivateResult.Ok(ProfileRepository.Unread(count = 0, hasLetter = false))
                "error" -> ProfileRepository.PrivateResult.Failed
                else -> ProfileRepository.fetchUnread(t)
            }
        }
    }
    LaunchedEffect(unreadToken, unreadFakeRaw) {
        // 登录态变了，onSession 自己已经取过一次；没变（只是换了合成模式）就再取一次让角标跟着变
        if (!unreadOwner.onSession(unreadToken)) unreadOwner.refresh(force = true)
    }
    // 回到前台就刷新一次，前台期间每 3 分钟一次；切到后台停
    val unreadLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(unreadLifecycle, unreadToken, unreadFakeRaw) {
        if (unreadToken.isBlank()) return@LaunchedEffect
        unreadLifecycle.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            unreadOwner.refresh(force = true)
            while (true) {
                kotlinx.coroutines.delay(
                    io.github.deserthouse.sdgun.feature.messages.UnreadOwner.PERIOD_MS,
                )
                unreadOwner.refresh()
            }
        }
    }
    // 页面切换之后刷新（看完消息、通知回来，角标要跟着变）；间隔不短于 10 秒
    val unreadStack by navController.currentBackStackEntryAsState()
    LaunchedEffect(unreadStack?.id, unreadToken, unreadFakeRaw) { unreadOwner.refresh() }
    val unreadNow = unreadOwner.value
    val unreadCount = unreadNow?.count ?: 0
    val unreadDot = unreadNow?.hasLetter == true
    NavHost(navController = navController, startDestination = "focus") {
        // ── 一级 tab 0：聚焦（G2-A02 原生资讯流，频道条+内容卡）──
        composable("focus") {
            val vm = focusVm
            val channel = focusChannel
            // select 只在该频道还没加载过时取数（回来时数据还在，不会再取第 1 页）；批 5：模块同样只在第一次看到这个页签时取
            LaunchedEffect(Unit) {
                vm.select(channel)
                moduleStore.ensureLoaded(channel.tab)
            }
            val focusStatus by vm.status(channel).collectAsState()
            // 批 5：这个页签的官方模块、登没登录（模块里 needlogin 的链接先去登录面）、板块速览
            val focusModules by moduleStore.modules(channel.tab).collectAsState()
            val focusModulesSettled by moduleStore.settled(channel.tab).collectAsState()
            val focusToken by prefs.apiToken.collectAsState()
            var quickBoards by remember(channel.tab) {
                mutableStateOf<List<io.github.deserthouse.sdgun.feature.feed.QuickBoard>>(emptyList())
            }
            LaunchedEffect(channel.tab, recentBoardsTick) {
                // 板块速览只在「聚焦」上（审查报告 38.2）
                if (channel.tab == io.github.deserthouse.sdgun.feature.feed.FocusTab.FOCUS) quickBoards = quickBoardsNow()
            }
            // 批 V2（A2）：页签行收尽时顶栏写「页签名 · 分类名」（focusShellTitle）。
            // 批 F：进页面 / 回来时的初值取自这个频道记着的收放（与列表位置同一处），回来那一帧标题就是对的
            var focusCollapsed by remember(channel) {
                mutableStateOf(focusFoldStates[channel]?.folded == true)
            }
            TabShell(activeIdx = 0, onTab = { navigateTab(it) }, onSearch = { openSearch() },
                unreadCount = unreadCount, unreadDot = unreadDot,
                title = if (focusCollapsed) focusShellTitle(
                    channel.tab.label, channel.label,
                    singleRow = FocusChannel.entries.count { it.tab == channel.tab } <= 1,
                ) else "SDGun") {
                val nfs by prefs.nativeFontScale.collectAsState()
                io.github.deserthouse.sdgun.core.designsystem.ReadingTheme(nfs) {
                FocusPage(
                    state = vm.state(channel),
                    // 批 4：一级页签是官方首页的四个；分类页签只列当前一级页签下面的那几路
                    tabs = FocusTab.entries.toList(),
                    currentTab = channel.tab,
                    onTabSelect = { tab ->
                        val feed = io.github.deserthouse.sdgun.feature.feed.nextFeedOnTab(focusLastFeed[tab], tab)
                        focusChannel = feed
                        vm.select(feed)
                        moduleStore.ensureLoaded(tab)
                    },
                    channels = FocusChannel.entries.filter { it.tab == channel.tab },
                    currentChannel = channel,
                    onChannelSelect = { ch ->
                        focusChannel = ch
                        focusLastFeed[ch.tab] = ch
                        vm.select(ch)
                        moduleStore.ensureLoaded(ch.tab)
                    },
                    onOpenTarget = { target ->
                    when (target) {
                        is io.github.deserthouse.sdgun.data.repository.FeedTarget.Thread ->
                            navController.navigate(
                                "thread/${target.tid}/0" + (target.pid?.let { "?pid=$it" } ?: "")) {
                                launchSingleTop = true
                            }
                        is io.github.deserthouse.sdgun.data.repository.FeedTarget.Article ->
                            navController.navigate(
                                "h5/${Uri.encode("文章")}?url=${Uri.encode(target.url)}")
                        is io.github.deserthouse.sdgun.data.repository.FeedTarget.External ->
                            runCatching {
                                appContext.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(target.url)))
                            }
                        null -> {}
                    }
                },
                    // 下拉刷新 / 失败后的重试：信息流与模块一起重取（批 5，审查报告 38.2「缓存与刷新」）
                    onRetry = {
                        vm.load(channel)
                        moduleStore.refresh(channel.tab)
                    },
                    hasMore = focusStatus.hasMore,
                    loadingMore = focusStatus.appending,
                    onLoadMore = { vm.loadMore(channel) },
                    // A0-6：卡片上点作者头像或名字 → 这位作者的资料页
                    onOpenAuthor = { uid -> if (uid > 0) navController.navigate("user/$uid") },
                    // A-5（AD06）：各频道的滚动位置由导航图之外持有，返回时回到原来那张卡
                    listStates = focusListStates,
                    // A-18 / A-19：下拉指示器、追加失败的原因
                    refreshing = focusStatus.refreshing,
                    appendError = focusStatus.appendError,
                    firstPageGen = focusStatus.firstPageGen,
                    onCollapsedChange = { focusCollapsed = it },
                    foldStates = focusFoldStates,
                    // 批 5：官方模块、板块速览、模块里链接的分流
                    modules = focusModules,
                    quickBoards = quickBoards,
                    loggedIn = focusToken.isNotBlank(),
                    onOpenModuleLink = { name, link -> openModuleLink(name, link) },
                    onOpenQuickBoard = { b -> navController.navigate("board/${b.fid}?name=${Uri.encode(b.name)}") },
                    loadAllTools = { moduleStore.allTools() },
                    modulesSettled = focusModulesSettled,
                    modifier = Modifier.fillMaxSize(),
                )
                }
                // 批 5：点了官方客户端独有的功能的那一句说明
                moduleNote?.let { name ->
                    io.github.deserthouse.sdgun.feature.feed.FocusModuleNote(name) { moduleNote = null }
                }
            }
        }
        // ── 一级 tab 1：社区（G2-A03 板块树）──
        composable("community") {
            val scope = rememberCoroutineScope()
            var treeState by remember {
                mutableStateOf<UiState<List<BoardRepository.Group>>>(UiState.InitialLoading)
            }
            // 批 A2 / A-16：null = 游客（页首不显示「我的板块」）；空表 = 登录了但一个都没加入；
            // 取不到也是 null（页面退到树里标着已加入的板块，见 BoardRepository.stripBoards）
            // 批 6 ①：行挪进 joinStore（板块页的加入按钮也读它）；加入 / 退出确认一次就以 refreshTick 为键重取一次
            val myToken by prefs.apiToken.collectAsState()
            val profileFake by prefs.profileFake.collectAsState()
            // 批 V2：整面的失败那一回「重试」——重跑一次取树
            var treeTick by remember { mutableStateOf(0) }
            LaunchedEffect(myToken, profileFake, treeTick) {
                // A1-7：token 进 key——换号/登出重取我的板块（归属随会话变）
                val token = myToken.ifBlank { null }
                // 调试包的假服务模式（合成会话）：令牌是假的，不打带身份的真实接口——树按游客取，「我的板块」用夹具
                val real = token != null && profileFake != "data"
                // 实测游客 circleTree 返回完整 5 组树：空返回不可能是成功态，按失败呈现。
                // 登录态带着 token 取：板块上才有「已加入」标记（isjoined）
                val tree = BoardRepository.fetchTree(if (real) token else null)
                treeState = if (tree.isEmpty()) {
                    UiState.RetryableError("板块树拉取失败，请检查网络后重进本页")
                } else {
                    UiState.Data(tree)
                }
                if (tree.isNotEmpty()) joinStore.tree = tree
            }
            LaunchedEffect(myToken, profileFake, treeTick, joinStore.refreshTick) {
                val token = myToken.ifBlank { null }
                // 这一趟开跑时的代：回来只处理这一代之前落定的加入 / 退出
                val forGen = joinStore.gen
                val rows = when {
                    token == null -> null
                    profileFake == "data" -> {
                        // 夹具叠着本地的加入 / 退出（假服务「记得」刚做的那一下）；本地加入的板块名字从树里取，所以等树到
                        // （取树最多十几秒；等不到就用空树——夹具里带板块编号的那一行照旧在）
                        var waited = 0
                        while (joinStore.tree.isEmpty() && waited < 200) {
                            kotlinx.coroutines.delay(100)
                            waited++
                        }
                        io.github.deserthouse.sdgun.feature.community.syntheticMyBoards(joinStore.fakeMemorySnapshot(), joinStore.tree)
                    }
                    else -> BoardRepository.fetchMyCircles(token)
                }
                joinStore.settleRows(rows)
                joinStore.reconcile(rows, forGen)
            }
            TabShell(activeIdx = 1, onTab = { navigateTab(it) }, onSearch = { openSearch() },
                unreadCount = unreadCount, unreadDot = unreadDot, title = "社区") {
                CommunityPage(
                    state = treeState,
                    myBoards = joinStore.rows,
                    onOpenBoard = { fid, name ->
                        navController.navigate("board/$fid?name=${Uri.encode(name)}")
                    },
                    onRetry = { treeTick++ },
                    // 批 6 ①：登录了而「我的板块」还没落定——先画骨架（页首那一组要在列表的第一次组合里，CommunityPage.myBoardsPending）
                    myBoardsPending = myToken.isNotBlank() && !joinStore.rowsSettled,
                    join = joinStore,
                    onJoinToggle = { fid -> joinToggle(fid) },
                    onJoinVerify = { fid -> joinVerifyFid = fid },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // 待核对的对话框：开着的那一块板不再是「待核对」了（重取回来了）就收起
            LaunchedEffect(joinVerifyFid, joinStore.refreshTick) {
                val vf = joinVerifyFid ?: return@LaunchedEffect
                if (joinStore.write(vf) !is io.github.deserthouse.sdgun.feature.community.JoinWrite.Verify) joinVerifyFid = null
            }
            val joinVerify = joinVerifyFid?.let { vf ->
                joinStore.write(vf) as? io.github.deserthouse.sdgun.feature.community.JoinWrite.Verify
            }
            if (joinVerify != null) {
                io.github.deserthouse.sdgun.feature.community.JoinVerifyDialog(
                    write = joinVerify,
                    onRefetch = { joinStore.requestRefresh() },
                    onDismiss = { joinVerifyFid = null },
                )
            }
        }
        // ── 二级：板块（G2-A04）——挂社区栈，底栏隐藏，返回钮回社区 ──
        composable("board/{fid}?name={name}") { entry ->
            val fid = entry.arguments?.getString("fid")?.toLongOrNull() ?: 0L
            // 没带名字（深链、站内不带名字的链接）就是「板块」，不留空（2026-12-12；见 boardDisplayName）
            val fallbackName = io.github.deserthouse.sdgun.feature.community.boardDisplayName(
                entry.arguments?.getString("name"))
            // A24-06：状态迁入 BoardViewModel（代际+互斥+空尾页原子；MainActivity 只留路由接线）
            // A-22：ViewModel 由导航图之外的 boardVms 持有——进帖子 / 作者页再返回时行、翻页、筛选都还在。
            // 新打开（新的返回栈条目）照旧从头取：默认排序、第 1 页；只有「返回到已经在看的那一页」才接上
            val bvm = boardVms.getOrCreate(fid) { BoardViewModel(pageScope) }
            var boardVisited by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(fid) {
                if (fid > 0L) {
                    if (boardVisited) bvm.ensureStarted(fid) else bvm.start(fid)
                    boardVisited = true
                    // 批 5：进过这个板块记一笔（聚焦页的板块速览用）。没带名字的链接进来时名字记空的，显示时从板块树里补
                    io.github.deserthouse.sdgun.feature.feed.RecentBoardsStore.record(
                        appContext, fid, entry.arguments?.getString("name").orEmpty(),
                    )
                    recentBoardsTick++
                }
            }
            if (fid <= 0L) {
                LaunchedEffect(Unit) { navController.popBackStack() }
            } else {
                // ── 发帖（批 A1b / A-12 重做链路）：circle_id 取板块树节点的 id，分类取 threadAddColumnInfoV2；
                // 正文是内容块的 JSON，图片 / 视频走七牛三步上传换附件编号 ──
                val postToken by prefs.apiToken.collectAsState()
                val mutUserId by prefs.apiUserId.collectAsState()
                val mutContext = LocalContext.current
                val postFake by prefs.mutationFake.collectAsState()
                val postGateway: MutationGateway =
                    if (BuildConfig.DEBUG && postFake != "off") FakeMutationGateway(postFake)
                    else HttpMutationGateway()
                val postScope = rememberCoroutineScope()
                // ── 批 6 ①（审查报告 §三十九）：加入 / 退出（顶栏的按钮）。编号从板块树里取（与发帖同一个来源，游客也取得到）；
                // 登录了而「我的板块」还没取过（没进过社区页就到了这里，或者刚在社区页加入过——以 refreshTick 为键）就取一次 ──
                val joinProfileFake by prefs.profileFake.collectAsState()
                var joinCircleId by remember(fid) { mutableStateOf<Long?>(null) }
                LaunchedEffect(fid, postToken, joinProfileFake, joinStore.refreshTick) {
                    val tree = BoardRepository.fetchTreeCached().ifEmpty { BoardRepository.fetchTree() }
                    if (tree.isNotEmpty()) joinStore.tree = tree
                    joinCircleId = BoardRepository.circleIdFor(tree, fid)
                    if (postToken.isBlank()) return@LaunchedEffect
                    val forGen = joinStore.gen
                    val rows = if (joinProfileFake == "data") {
                        io.github.deserthouse.sdgun.feature.community.syntheticMyBoards(joinStore.fakeMemorySnapshot(), joinStore.tree)
                    } else {
                        BoardRepository.fetchMyCircles(postToken)
                    }
                    joinStore.settleRows(rows)
                    joinStore.reconcile(rows, forGen)
                }
                // 待核对的对话框：开着的那一块板不再是「待核对」了（重取回来了）就收起
                LaunchedEffect(joinVerifyFid, joinStore.refreshTick) {
                    val vf = joinVerifyFid ?: return@LaunchedEffect
                    if (joinStore.write(vf) !is io.github.deserthouse.sdgun.feature.community.JoinWrite.Verify) joinVerifyFid = null
                }
                val joinVerify = joinVerifyFid?.let { vf ->
                    joinStore.write(vf) as? io.github.deserthouse.sdgun.feature.community.JoinWrite.Verify
                }
                if (joinVerify != null) {
                    io.github.deserthouse.sdgun.feature.community.JoinVerifyDialog(
                        write = joinVerify,
                        onRefetch = { joinStore.requestRefresh() },
                        onDismiss = { joinVerifyFid = null },
                    )
                }
                // 面板开没开随返回栈保存（2026-12-10，独立复审 R7-05）：游客在面板里点「去登录」，登录完回到这一页时
                // 面板重新打开，内容是刚转给这个账号的草稿（原来面板关着，草稿按所有者存、登完就读不回了）
                var postOpen by androidx.compose.runtime.saveable.rememberSaveable(fid) {
                    mutableStateOf(false)
                }
                var postState by remember(fid) {
                    mutableStateOf<MutationState>(MutationState.Draft)
                }
                // 草稿修订号（在途期间新键入使 rev 前移→成功不清洗新输入）
                var postDraftRev by remember(fid) { mutableIntStateOf(0) }
                // 投稿 @ 状态
                var postShowPicker by remember(fid) { mutableStateOf(false) }
                var postMentions by remember(fid) {
                    mutableStateOf<List<Pair<Long, String>>>(emptyList()) }
                // 选中的人要插进正文的那一下（表单消费后清掉）
                var postMentionToInsert by remember(fid) {
                    mutableStateOf<Pair<Long, String>?>(null) }
                val uploadTasks = androidx.compose.runtime.saveable.rememberSaveable(
                    fid, saver = UploadTasksSaver,
                ) {
                    mutableStateListOf<UploadTaskItem>()
                }
                // 板块参数之一：分类与版块说明（threadAddColumnInfoV2）。取不到不算致命——只是选不了分类
                var colInfoState by remember(fid) {
                    mutableStateOf<UiState<ThreadRepository.PostColumnInfo>>(UiState.InitialLoading)
                }
                // 板块参数之二：circle_id——板块树里这个板块节点的 id（fid ≠ circle_id；实测 fid=153 的 id 是 162）。
                // 旧实现等 threadAddColumnInfoV2 下发 circle_id，而那个响应里根本没有这个键，所以真实登录下发帖一直是坏的
                var circleIdState by remember(fid) {
                    mutableStateOf<UiState<Long>>(UiState.InitialLoading)
                }
                var boardParamsRetry by remember(fid) { mutableIntStateOf(0) }
                LaunchedEffect(postOpen, postToken, boardParamsRetry) {
                    if (!postOpen) return@LaunchedEffect
                    if (postToken.isBlank()) {
                        colInfoState = UiState.AuthRequired
                        circleIdState = UiState.AuthRequired
                        return@LaunchedEffect
                    }
                    colInfoState = UiState.InitialLoading
                    circleIdState = UiState.InitialLoading
                    val circleId = BoardRepository.circleIdFor(BoardRepository.fetchTreeCached(), fid)
                    circleIdState = if (circleId == null || circleId <= 0) {
                        UiState.RetryableError("取不到这个板块的编号，暂时发不了帖")
                    } else UiState.Data(circleId)
                    // 调试包的假服务模式：分类与版块说明用夹具，不打真实接口（合成会话的令牌打不通它）；
                    // circle_id 上面取的仍是真实的板块树——装机走查要核对的就是它
                    colInfoState = if (BuildConfig.DEBUG && postFake != "off") {
                        UiState.Data(SYNTHETIC_POST_INFO)
                    } else {
                        val info = ThreadRepository.fetchPostColumnInfo(postToken, fid)
                        if (info == null) {
                            UiState.RetryableError("分类没有取到：可以不选分类直接发布，或重试")
                        } else UiState.Data(info)
                    }
                }
                // 传输：调试包假服务模式=假传输（合成会话零触网；uploadfail = 让它失败，上机验证用）；登录=真实七牛三步
                // （带上站方的视频限制）；游客=诚实不可用
                val boardVideo = ((colInfoState as? UiState.Data<*>)?.value
                    as? ThreadRepository.PostColumnInfo)?.video
                val uploadTransport: UploadTransport = uploadTransportFor(
                    fakeMode = BuildConfig.DEBUG && postFake != "off",
                    authed = postToken.isNotBlank(),
                    fail = postFake == "uploadfail",
                ) { HttpUploadTransport(mutContext, postToken, videoRule = boardVideo) }
                // 队列所有者（选完即上传；transport 随登录态 / 假服务开关 / 视频规则重建）
                val uploadOwner = remember(fid, postToken, postFake, boardVideo) {
                    UploadQueueOwner(postScope, uploadTasks, uploadTransport)
                }
                // 页面重建后恢复的任务：没传完的启动起来
                LaunchedEffect(uploadOwner) { uploadOwner.startPending() }
                val addImage: (android.net.Uri, Int) -> Unit = { u, n ->
                    uploadOwner.enqueue(
                        UploadTaskItem(
                            uuid = java.util.UUID.randomUUID().toString(),
                            name = io.github.deserthouse.sdgun.feature.thread.pickedName(
                                mutContext, u, UploadKind.IMAGE, n),
                            state = UploadState.WAITING,
                            uri = u.toString(),
                            kind = UploadKind.IMAGE,
                        ),
                    )
                }
                val pickImages = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(
                        UploadQueueOwner.MAX_IMAGES),
                ) { uris ->
                    uris.forEachIndexed { i, u -> addImage(u, i + 1) }
                }
                // 只剩一个名额时走单选契约（批 4 收尾，F05：多选契约的「最多几张」不能是 1，传 1 在启动时就崩）
                val pickImageOne = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
                ) { u ->
                    if (u != null) addImage(u, 1)
                }
                val pickVideo = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
                ) { u ->
                    if (u != null) {
                        uploadOwner.enqueue(
                            UploadTaskItem(
                                uuid = java.util.UUID.randomUUID().toString(),
                                name = io.github.deserthouse.sdgun.feature.thread.pickedName(
                                    mutContext, u, UploadKind.VIDEO, 1),
                                state = UploadState.WAITING,
                                uri = u.toString(),
                                kind = UploadKind.VIDEO,
                            ),
                        )
                    }
                }
                BoardPage(
                    state = bvm.listState,
                    meta = bvm.meta ?: BoardListRepository.BoardMeta(
                        fid = fid, name = fallbackName, iconUrl = null, postToday = null,
                        threadCount = null, postCount = null,
                        orders = emptyList(), threadTypes = emptyList(),
                    ),
                    onOpenThread = { tid, _ -> navController.navigate("thread/$tid/$fid") },
                    // A0-6：列表行里点头像或作者名 → 这位作者的资料页
                    onOpenAuthor = { uid -> if (uid > 0) navController.navigate("user/$uid") },
                    onBack = { navController.popBackStack() },
                    onLoadMore = { bvm.loadMore(fid) },
                    currentOrder = bvm.order,
                    currentTypeId = bvm.typeId,
                    onFilterChange = { o, t -> bvm.setFilter(fid, o, t) },
                    onRefresh = { bvm.refresh(fid) },
                    isLoadingMore = bvm.paging,
                    // A-21：首屏没取到时的「重试」、追加失败的原因
                    onRetry = { bvm.refresh(fid) },
                    appendError = bvm.appendError,
                    firstPageGen = bvm.firstPageGen,
                    onPostThread = {
                        // 批 4R-b（审查报告 §二十七 F02）：在途 / 待核对时不赋回 Draft——面板关了再开，同一次提交还在路上，
                        // 赋回 Draft 等于放行第二次提交
                        if (io.github.deserthouse.sdgun.core.mutation.reopenResetsToDraft(postState)) {
                            postState = MutationState.Draft
                        }
                        postOpen = true
                    },
                    // 批 6 ①：顶栏的加入 / 退出。游客照画（点了去登录页）；登录了而树里没有这个板块（拿不到编号）不画
                    join = if (postToken.isBlank() || joinCircleId != null) {
                        io.github.deserthouse.sdgun.feature.community.JoinControl(
                            joined = joinStore.displayJoined(fid),
                            write = joinStore.write(fid),
                            onToggle = { joinToggle(fid) },
                            onVerify = { joinVerifyFid = fid },
                        )
                    } else null,
                )
                if (postShowPicker) {
                    UserPickerSheet(
                        onDismiss = { postShowPicker = false },
                        onPick = { uid, name ->
                            postMentions = postMentions + (uid to name)
                            postMentionToInsert = uid to name
                        },
                        searchUsers = { kw -> ProfileRepository.searchUsers(postToken, kw) },
                    )
                }
                if (postOpen) {
                    val draftOwner = DraftStore.ownerOf(mutUserId)
                    // 调试包的假服务模式下板块参数不拦发布（全合成语义，装机走查才走得通）
                    val fakeActive = BuildConfig.DEBUG && postFake != "off"
                    val colInfo = (colInfoState as? UiState.Data<*>)?.value
                        as? ThreadRepository.PostColumnInfo
                    val resolvedCircleId = (circleIdState as? UiState.Data<*>)?.value as? Long
                    ThreadPostSheet(
                        boardName = bvm.meta?.name ?: fallbackName,
                        authed = postToken.isNotBlank(),
                        // 游客 CTA 接回
                        onLogin = { navController.navigate("login") },
                        onShowUserPicker = { postShowPicker = true },
                        pendingMentions = postMentions,
                        insertMention = postMentionToInsert,
                        onMentionConsumed = { postMentionToInsert = null },
                        submitting = postState is MutationState.Submitting,
                        mutationState = postState,
                        initialTitle = DraftStore.loadPost(mutContext, draftOwner, fid).first,
                        initialContent = DraftStore.loadPost(mutContext, draftOwner, fid).second,
                        onDraftChange = { t, c ->
                            DraftStore.savePost(mutContext, draftOwner, fid, t, c)
                            postDraftRev++
                        },
                        onDismiss = { postOpen = false },
                        onSubmit = { title, text, typeId ->
                            // 在途互斥（双击 / 键盘触发 / 关开面板请求 = 1）
                            if (postState is MutationState.Submitting) {
                                // 吞掉
                            } else {
                                val token = postToken
                                val submittedRev = postDraftRev
                                when {
                                    token.isBlank() -> postState = MutationState.Rejected("请先登录")
                                    // circle_id 只来自板块树；取不到就不发（不拿 fid 冒充）
                                    !fakeActive && (resolvedCircleId == null || resolvedCircleId <= 0) ->
                                        postState = MutationState.Rejected("板块参数未就绪，请重试获取")
                                    else -> postScope.launch {
                                        val draft = PostContent.Draft(
                                            text = text,
                                            imageAids = UploadQueueLogic.imageAids(uploadTasks.toList()),
                                            videos = UploadQueueLogic.videos(uploadTasks.toList()),
                                        )
                                        val form = ThreadPostForm(
                                            title = title, content = PostContent.threadBody(draft),
                                            fid = fid,
                                            circleId = resolvedCircleId ?: fid,
                                            typeId = typeId,
                                            // 批 4R-b（F03）：正文里还留着的 @ 才带（名单另记，删掉了正文里的「@名字」名单里还有他）
                                            userIds = PostContent.liveMentions(text, postMentions).map { it.first },
                                        )
                                        // 同步占位 Submitting
                                        postState = MutationState.Submitting
                                        val epoch = io.github.deserthouse.sdgun.core.session
                                            .SessionManager.store.epoch.value
                                        val st = MutationRunner.submit(
                                            MutationRequest(
                                                kind = MutationKind.THREAD_POST,
                                                params = form.toParams(),
                                                token = token,
                                            ),
                                            postGateway, epoch,
                                            { captured -> io.github.deserthouse.sdgun.core.session
                                                .SessionManager.store.epoch.isCurrent(captured) },
                                            onState = { s -> postState = s },
                                        )
                                        postState = st
                                        if (st is MutationState.Confirmed) {
                                            // 关面板 + 刷新板块 +（响应含 tid 时）直达新帖；清稿按修订锁
                                            if (postDraftRev == submittedRev) {
                                                DraftStore.clearPost(mutContext, draftOwner, fid)
                                                uploadTasks.clear()
                                                postMentions = emptyList()
                                            }
                                            postOpen = false
                                            bvm.refresh(fid)
                                            val newTid = ThreadRepository.parseThreadAddTid(st.payload)
                                            if (newTid != null && newTid > 0) {
                                                navController.navigate("thread/$newTid/$fid")
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        onPickImages = {
                            when (val plan = imagePickPlan(
                                UploadQueueOwner.MAX_IMAGES - uploadTasks.count { it.kind == UploadKind.IMAGE })) {
                                null -> {}
                                ImagePickPlan.Single -> pickImageOne.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                                is ImagePickPlan.Many -> pickImages.launch(
                                    PickVisualMediaRequest(
                                        ActivityResultContracts.PickVisualMedia.ImageOnly,
                                        maxItems = plan.max,
                                    ),
                                )
                            }
                        },
                        onPickVideo = {
                            pickVideo.launch(
                                androidx.activity.result.PickVisualMediaRequest(
                                    androidx.activity.result.contract
                                        .ActivityResultContracts.PickVisualMedia.VideoOnly,
                                ),
                            )
                        },
                        onRetryUpload = { t -> uploadOwner.retry(t.uuid) },
                        onRemoveUpload = { t -> uploadOwner.remove(t.uuid) },
                        uploadTasks = uploadTasks.toList(),
                        // 分类 chips、版块说明、circle_id 就绪门、板块参数失败重试
                        postTypes = colInfo?.types ?: emptyList(),
                        typeRequire = colInfo?.typeRequire == true,
                        publishTips = colInfo?.publishTips,
                        videoOpen = colInfo?.video?.open ?: true,
                        circleIdReady = fakeActive || (resolvedCircleId != null && resolvedCircleId > 0),
                        columnInfoError = if (fakeActive) null else when (val c = circleIdState) {
                            is UiState.RetryableError -> c.error
                            else -> (colInfoState as? UiState.RetryableError)?.error
                        },
                        onRetryColumnInfo = { boardParamsRetry++ },
                    )
                }
            }
        }
        // ── 二级：帖子（G2-A05）——主楼+楼层流，返回钮回板块；Q1：可选 pid=楼层定位深链 ──
        composable("thread/{tid}/{fid}?pid={pid}") { entry ->
            val tid = entry.arguments?.getString("tid")?.toLongOrNull() ?: 0L
            val fid = entry.arguments?.getString("fid")?.toLongOrNull() ?: 0L
            // A-20（Codex AND-05）：深链 / 站内链接的楼层定位按「请求序号」消费（ThreadLocateRequests），不看路由参数。
            // 处理过的序号跟着返回栈保存：进作者页再返回、进程重建，页面从头组合也不重放定位
            var handledLocateSeq by androidx.compose.runtime.saveable.rememberSaveable(tid) {
                mutableIntStateOf(io.github.deserthouse.sdgun.core.navigation.ThreadLocateRequests.NONE)
            }
            val scope = rememberCoroutineScope()
            // ── G4 写操作（真实写入验收=用户 MANUAL；AVD 走查用 debug 假服务，零触网）──
            // Q2：网关上提 NavHost 级（mutGateway）——thread/收藏/用户/会话四处共用
            val mutContext = LocalContext.current
            val mutToken by prefs.apiToken.collectAsState()
            var replyOpen by remember(tid) { mutableStateOf(false) }
            var replyState by remember(tid) { mutableStateOf<MutationState>(MutationState.Draft) }
            // A1-5（AF29-03）：回复目标——null=根回复；被引楼层 pid=quote 回复
            // （草稿键 owner+tid+replyPid 已在 DraftStore 支持，此前 UI 只用 root）
            var replyTargetPid by remember(tid) { mutableStateOf<Long?>(null) }
            fun openReply(targetPid: Long?) {
                if (mutToken.isBlank()) { navigateTab(3) } else {
                    replyTargetPid = targetPid
                    // WP4-A/S09：Unknown 事实不降格（关开面板后仍须核对才能重发）；
                    // 终态（Confirmed/Rejected）与新打开仍重置 Draft（旧目标失败态不串）。
                    // 批 4R-b（F02）：在途（Submitting）也不降格——赋回 Draft 等于放行第二次提交
                    if (io.github.deserthouse.sdgun.core.mutation.reopenResetsToDraft(replyState)) {
                        replyState = MutationState.Draft
                    }
                    replyOpen = true
                }
            }
            // 批 4R-b（F02）：回复草稿的修订号——每次落稿加一；提交时记下，确认回来只清与那次提交同一修订的草稿
            var replyDraftRev by remember(tid) { mutableIntStateOf(0) }
            // A24-02：WriteUi 相位模型（Pending 保留乐观态 / Verify 禁直发需核对）
            val applaudStates = remember(tid) { mutableStateMapOf<Long, WriteUi>() }
            val applaudedIds = remember(tid) { mutableStateOf(setOf<Long>()) }
            val verifyAcked = remember(tid) { mutableStateOf(setOf<Long>()) }
            var verifyDialogFor by remember(tid) { mutableStateOf<Long?>(null) }
            // A3-4/X4：@ 实体状态
            var showUserPicker by remember(tid) { mutableStateOf(false) }
            var replyMentions by remember(tid) { mutableStateOf<List<Pair<Long, String>>>(emptyList()) }
            // A-12：@ 选了人之后要插进回复正文的那一下（表单消费后清掉）
            var replyMentionToInsert by remember(tid) { mutableStateOf<Pair<Long, String>?>(null) }
            // A24-03：草稿按 所有者+帖+回复目标 隔离
            val mutUserId by prefs.apiUserId.collectAsState()
            val draftOwner = DraftStore.ownerOf(mutUserId)
            // 批 F（独立复审 R8-07）：收藏过没有先看记下来的（按账号，WriteMemory）——原来进页面一律是「没收藏」
            var collected by remember(tid, draftOwner) {
                mutableStateOf(io.github.deserthouse.sdgun.core.model.WriteMemories.get().isCollected(draftOwner, tid))
            }
            var collectUi by remember(tid) { mutableStateOf(WriteUi()) }
            var collectVerifyAcked by remember(tid) { mutableStateOf(false) }

            // 这里只拿回调渲染。用 submitRendering 不用 submit（2026-12-12，独立复审 R7-21）：请求在途时退出登录 / 换号，
            // runner 那一支只返回 Draft、不走回调，点赞和收藏的「进行中」就没人清——按钮一直不能点
            fun submitMutation(kind: MutationKind, params: Map<String, String>, onState: (MutationState) -> Unit) {
                val t = mutToken
                if (t.isBlank()) return
                val cap = io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value
                scope.launch {
                    MutationRunner.submitRendering(
                        MutationRequest(kind, params, t), mutGateway, cap,
                        { captured -> io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.isCurrent(captured) },
                    ) { st -> onState(st) }
                }
            }
            // A24-06：读态迁入 ThreadViewModel（代际+取消+互斥+空尾页原子）
            // A-22：ViewModel 由导航图之外的 threadVms 持有——读到后面的楼层再进作者页 / 图集，返回时楼层和位置都在
            // （此前返回时楼层从第 1 页重拉：实测读到第 76~80 楼、返回落回第 49~52 楼）
            val tvm = threadVms.getOrCreate(tid) { ThreadViewModel(pageScope) }
            val opState = tvm.opState
            val floorsState = tvm.floorsState
            // 批 6 ②（审查报告 §四十二）：主楼作者的关注。登录了、作者不是本人 → 读一次 relation_status（getUserInfo，与个人页同路）；
            // 合成会话（合成个人数据开着）不碰真接口：读假服务记得的那一份，没记过 = 没关注。
            // 读到的以站方为准（settleRead 只处理这一趟开跑之前落定的）；核对 = followReadTick + 1 重读，不重发
            val followProfileFake by prefs.profileFake.collectAsState()
            val followOp = (opState as? UiState.Data<*>)?.value as? ThreadRepository.ThreadOP
            val followAuthorId = followOp?.authorId ?: 0L
            LaunchedEffect(followAuthorId, mutToken, mutUserId, followReadTick, followProfileFake) {
                if (!io.github.deserthouse.sdgun.feature.thread.ThreadFollowLogic
                        .shouldRead(mutToken.isNotBlank(), followAuthorId, mutUserId)
                ) return@LaunchedEffect
                val forGen = threadFollows.gen
                val following: Boolean? = if (followProfileFake == "data") {
                    threadFollows.fakeMemoryOf(followAuthorId) ?: false
                } else {
                    when (val r = io.github.deserthouse.sdgun.data.repository.ProfileRepository
                        .fetchMyInfo(mutToken, followAuthorId)) {
                        is io.github.deserthouse.sdgun.data.repository.ProfileRepository.PrivateResult.Ok ->
                            r.value.relationStatus?.let { it == 1 }
                        else -> null
                    }
                }
                threadFollows.settleRead(followAuthorId, following, forGen)
            }
            fun doFollowToggle() {
                if (mutToken.isBlank()) { navigateTab(3); return }
                threadFollows.toggle(followAuthorId, mutToken, mutGateway, rememberFake = joinFake())
            }
            // 批 F（独立复审 R2-05 / R7-10）：赞过没有——站方说了听站方的（is_applaud，登录了的回答里才有），没说听记下来的
            // （WriteMemory，按账号）。每拿到一批（主楼、每一页楼层）对一遍；请求在途的那一下不动。
            // 判法是纯函数 WriteMemory.reconcile，这里只接线
            LaunchedEffect(opState, floorsState, draftOwner) {
                val op = (opState as? UiState.Data<*>)?.value as? ThreadRepository.ThreadOP
                val floors = ((floorsState as? UiState.Data<*>)?.value as? ThreadRepository.FloorsPage)
                    ?.floors.orEmpty()
                val items = listOfNotNull(op?.let { it.pid to it.applauded }) +
                    floors.map { it.pid to it.applauded }
                val memory = io.github.deserthouse.sdgun.core.model.WriteMemories.get()
                val remembered = items.map { it.first }.filter { memory.isApplauded(draftOwner, it) }.toSet()
                val inFlight = applaudStates.filterValues { it.phase == WriteUiPhase.Pending }.keys.toSet()
                val d = io.github.deserthouse.sdgun.core.model.WriteMemory.reconcile(
                    applaudedIds.value, items, remembered, inFlight)
                d.writes.forEach { (pid, v) -> memory.setApplauded(draftOwner, pid, v) }
                if (d.applauded != applaudedIds.value) applaudedIds.value = d.applauded
            }
            fun doApplaud(pid: Long) {
                if (mutToken.isBlank()) { navigateTab(3); return }
                val ui = applaudStates[pid]
                // R0-1（A31-S03）：在途禁重复；Verify 未核对→核对对话框（A24-02 禁直发重试）
                // Q2：决策收敛到 WriteOps.decideApplaud（toggle：已赞再点=取消赞， Done 不再是终态）
                val acked = pid in verifyAcked.value
                when (io.github.deserthouse.sdgun.core.model.WriteOps
                    .decideApplaud(ui?.phase ?: WriteUiPhase.Idle, pid in applaudedIds.value, acked)) {
                    io.github.deserthouse.sdgun.core.model.WriteOps.Op.NONE -> {
                        if (ui?.phase == WriteUiPhase.Verify) verifyDialogFor = pid
                        return
                    }
                    io.github.deserthouse.sdgun.core.model.WriteOps.Op.ADD -> {
                        // 核对后重发=消费该次核对（再 Unknown 须再核对，不得一点即连环重发）
                        verifyAcked.value = verifyAcked.value - pid
                        applaudedIds.value = applaudedIds.value + pid  // 乐观 +1（Pending 保留）
                        applaudStates[pid] = WriteUi(WriteUiPhase.Pending)
                        submitMutation(MutationKind.APPLAUD, mapOf("content_id" to "$pid")) { st ->
                            when (st) {
                                is MutationState.Confirmed -> {
                                    applaudStates[pid] = WriteUi(WriteUiPhase.Done)
                                    // 批 F：确认成功了才记下来（按账号，重启还在）；被驳回、结果未知的都不记
                                    io.github.deserthouse.sdgun.core.model.WriteMemories.get().setApplauded(draftOwner, pid, true)
                                }
                                is MutationState.Rejected -> {
                                    applaudStates[pid] = WriteUi(WriteUiPhase.Failed, st.reason)
                                    applaudedIds.value = applaudedIds.value - pid  // 回滚
                                    io.github.deserthouse.sdgun.core.model.WriteMemories.get().setApplauded(draftOwner, pid, false)
                                }
                                is MutationState.OutcomeUnknown -> {
                                    // 结果未知：回滚乐观显示 + Verify（核对后经对话框才可重发）
                                    applaudStates[pid] = WriteUi(WriteUiPhase.Verify)
                                    applaudedIds.value = applaudedIds.value - pid
                                }
                                // 请求在途时退出登录 / 换了号，这一下被作废（2026-12-12，R7-21）：乐观加上的赞撤掉，按钮不再停在「进行中」
                                MutationState.Draft -> {
                                    applaudStates[pid] = WriteUi(WriteUiPhase.Idle)
                                    applaudedIds.value = applaudedIds.value - pid
                                }
                                else -> {}
                            }
                        }
                    }
                    io.github.deserthouse.sdgun.core.model.WriteOps.Op.CANCEL -> {
                        // Q2 取消赞（jadx FroumDataView.addApplaud toggle 后半）：失败/未知
                        // **不回滚归属**——取消失败=仍视为已赞，与 Add 失败的回滚方向相反
                        verifyAcked.value = verifyAcked.value - pid
                        applaudStates[pid] = WriteUi(WriteUiPhase.Pending)
                        submitMutation(MutationKind.APPLAUD_CANCEL, mapOf("content_id" to "$pid")) { st ->
                            when (st) {
                                is MutationState.Confirmed -> {
                                    applaudedIds.value = applaudedIds.value - pid
                                    applaudStates[pid] = WriteUi(WriteUiPhase.Idle)
                                    io.github.deserthouse.sdgun.core.model.WriteMemories.get().setApplauded(draftOwner, pid, false)
                                }
                                is MutationState.Rejected ->
                                    applaudStates[pid] = WriteUi(WriteUiPhase.Failed, st.reason)
                                is MutationState.OutcomeUnknown ->
                                    applaudStates[pid] = WriteUi(WriteUiPhase.Verify)
                                // 同上：被作废的那一下不留「进行中」（归属不动）
                                MutationState.Draft -> applaudStates[pid] = WriteUi(WriteUiPhase.Idle)
                                else -> {}
                            }
                        }
                    }
                }
            }

            // R0-1（A31-S03）：收藏 Unknown 的显式核对对话框（旧实现点一下=自动当核对完成并重发）
            var collectVerifyDialog by remember(tid) { mutableStateOf(false) }
            // 批 F：「举报」的那句说明开着没有
            var reportNote by remember(tid) { mutableStateOf(false) }
            fun doCollect() {
                if (mutToken.isBlank()) { navigateTab(3); return }
                // 在途/已确认禁重复 Add（取消收藏属 A3-6，未实现前 Done=终态）
                if (collectUi.phase == WriteUiPhase.Pending || collectUi.phase == WriteUiPhase.Done) return
                if (collectUi.phase == WriteUiPhase.Verify && !collectVerifyAcked) {
                    collectVerifyDialog = true  // 显式核对动作，不自动 ack、不继续提交
                    return
                }
                collectVerifyAcked = false  // 重发消费核对（再 Unknown 须再核对）
                val op = (opState as? UiState.Data<ThreadRepository.ThreadOP>)?.value
                collectUi = WriteUi(WriteUiPhase.Pending)
                submitMutation(
                    MutationKind.COLLECT,
                    mapOf(
                        "title" to (op?.title ?: ""),
                        "url" to "https://bbs.sdgun.com.cn/forum.php?mod=viewthread&tid=$tid",
                        "content_type" to "thread",
                        "id" to "$fid",
                        "content_id" to "$tid",
                    ),
                ) { st ->
                    when (st) {
                        is MutationState.Confirmed -> {
                            collectUi = WriteUi(WriteUiPhase.Done)
                            collected = true
                            // 批 F（独立复审 R8-07）：确认收藏了才记下来（按账号）——下次进这个帖子按钮还是「已收藏」
                            io.github.deserthouse.sdgun.core.model.WriteMemories.get().setCollected(draftOwner, tid, true)
                        }
                        is MutationState.Rejected ->
                            collectUi = WriteUi(WriteUiPhase.Failed, st.reason)
                        is MutationState.OutcomeUnknown ->
                            collectUi = WriteUi(WriteUiPhase.Verify)
                        // 请求在途时退出登录 / 换了号，这一下被作废（2026-12-12，R7-21）：收藏按钮不再停在「进行中」
                        MutationState.Draft -> collectUi = WriteUi(WriteUiPhase.Idle)
                        else -> {}
                    }
                }
            }

            // A-22：返回时不重取（数据还在 threadVms 里）；新打开（新的返回栈条目）照旧从头取
            var threadVisited by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(tid) {
                if (tid > 0L) {
                    if (threadVisited) tvm.ensureStarted(tid, fid) else tvm.start(tid, fid)
                    threadVisited = true
                }
            }
            // N1/A2-4：帖打开即记录本地阅读历史（标题随 opState Data 后补记/更新）。
            // 批 4R-c（R7-20）：记在当前身份名下（登录 = 那个账号，没登录 = 游客）
            LaunchedEffect(opState) {
                val op = (opState as? UiState.Data<*>)?.value as? ThreadRepository.ThreadOP
                if (op != null && op.tid > 0) {
                    io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.record(
                        mutContext, prefs.apiUserId.value, op.tid, op.title,
                    )
                }
            }

            val nfs2 by prefs.nativeFontScale.collectAsState()
            io.github.deserthouse.sdgun.core.designsystem.ReadingTheme(nfs2) {
            ThreadPage(
                // AF29-04（A1-2）：视频/附件/链接块外开分流（域内→壳内浏览，域外→系统浏览器）
                onOpenUrl = { url -> openLink(url) },
                // A1-3：附件块=系统下载器（带 WebView Cookie）
                onDownloadAttachment = { url, name -> downloadAttachment(url, name) },
                // WP5/S06：尾行状态机（FooterTailRow 唯一渲染）
                footer = tvm.footer,
                // A3-3：底部赞钮
                opPid = (opState as? UiState.Data<*>)?.value
                    ?.let { it as? ThreadRepository.ThreadOP }?.pid ?: 0L,
                opApplauded = (opState as? UiState.Data<*>)?.value
                    ?.let { it as? ThreadRepository.ThreadOP }?.pid
                    ?.let { it in applaudedIds.value } ?: false,
                opApplaudState = (opState as? UiState.Data<*>)?.value
                    ?.let { it as? ThreadRepository.ThreadOP }?.pid
                    ?.let { applaudStates[it] } ?: WriteUi(),
                // 举报（批 F，2027-01-01；独立复审 R2-06）：原来打开站方的举报页——那个地址不在站内名单里，丢给了系统浏览器，
                // 浏览器里没有论坛的登录；而且站方那个页面已经不存在（见 ReportNote）。现在应用里给一句如实说明，不跳出应用
                onReport = { reportNote = true },
                // A1-9：标准文本分享（系统分享面板）
                onShare = { text ->
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    runCatching { mutContext.startActivity(Intent.createChooser(intent, "分享")) }
                },
                opState = opState,
                floorsState = floorsState,
                descending = tvm.descending,
                posterOnly = tvm.posterOnly,
                onToggleOrder = { tvm.toggleOrder(tid) },
                onTogglePoster = { tvm.togglePoster(tid) },
                onLoadMore = { tvm.loadMore(tid) },
                onRetryFloors = { tvm.retryFloors(tid) },
                // 尾行的重试只重取失败的那一页（2026-12-10，R2-03）
                onRetryFooter = { tvm.retryFooter(tid) },
                onRetryOp = { tvm.start(tid, fid) },
                onBack = { navController.popBackStack() },
                isLoggedIn = mutToken.isNotBlank(),
                applaudStates = applaudStates,
                applaudedIds = applaudedIds.value,
                verifyDialogFor = verifyDialogFor,
                onVerifyAck = { pid ->
                    verifyDialogFor = null
                    verifyAcked.value = verifyAcked.value + pid
                    doApplaud(pid)  // 用户显式核对后允许重发（A24-02）
                },
                onVerifyDismiss = { verifyDialogFor = null },
                onApplaud = { pid -> doApplaud(pid) },
                isCollected = collected,
                collectState = collectUi,
                onCollect = { doCollect() },
                onReply = { openReply(null) },
onReplyToQuote = { pid -> openReply(pid) },
                // Q1：定位/跳楼统一走 VM（引用点击=pid 定位[已加载即时/未加载跨页扫描]；
                // 深链 pid 经 route ?pid= 同通路；楼层号输入=楼层号匹配）
                onLocateQuote = { pid -> tvm.jumpTo(tid, targetPid = pid) },
                jumpState = tvm.jumpState,
                onJumpToFloor = { n -> tvm.jumpTo(tid, targetFloor = n) },
                // A-17：底部页码「n/N」；点一下翻到第 n 页（按当前的排序 / 只看楼主加载到那一页并定位）
                totalPages = tvm.floorTotal,
                onJumpToPage = { n -> tvm.jumpToPage(tid, n) },
                locateRequest = tvm.pendingLocate,
                onLocateHandled = { tvm.clearLocate() },
                // A-2（AD02）：点楼主 / 楼层作者进资料页（Android 的资料页不用返回密文昵称的那个接口）
                onOpenUser = { uid -> if (uid > 0) navController.navigate("user/$uid") },
                // A-07：点板块名进所在板块。帖子本来就是从这个板块点进来的（它在返回栈的下一层），
                // 就直接退回去——那个页面的行、筛选、滚动位置都还在；别的来路（聚焦、深链）才新开一个
                onOpenBoard = { fid, name ->
                    val prev = navController.previousBackStackEntry
                    val prevFid = prev?.arguments?.getString("fid")?.toLongOrNull()
                    if (prev?.destination?.route?.startsWith("board/") == true && prevFid == fid) {
                        navController.popBackStack()
                    } else {
                        navController.navigate("board/$fid?name=${Uri.encode(name)}") {
                            launchSingleTop = true
                        }
                    }
                },
                // 批 6 ②：登录了、作者不是本人、关注状态读到了才给按钮（判法 ThreadFollowLogic.shows，纯函数）
                follow = if (io.github.deserthouse.sdgun.feature.thread.ThreadFollowLogic.shows(
                        mutToken.isNotBlank(), followAuthorId, mutUserId, threadFollows.state(followAuthorId),
                    )
                ) {
                    io.github.deserthouse.sdgun.feature.thread.FollowControl(
                        following = threadFollows.state(followAuthorId)?.following == true,
                        write = threadFollows.write(followAuthorId),
                        onToggle = { doFollowToggle() },
                        onVerify = { followVerifyUid = followAuthorId },
                    )
                } else null,
            )
            // Q1 / A-20：这条定位请求绑在本栈项上、本栈项还没处理过——楼层到了就定位一次。
            // 帖子已在栈顶时再来一条深链，栈项对象被就地换掉、这段内容销毁重建：请求是新的序号，照常定位；
            // 进作者页再返回：序号处理过，不重放
            val locateReq = state.threadLocate.current
            LaunchedEffect(locateReq, floorsState, tid, entry.id) {
                // 读实时值：这次组合时捕获的 floorsState 可能是上一个栈项留下的旧数据态（start 复位发生在效果里）
                val fs = tvm.floorsState
                if (fs !is UiState.Data<*>) return@LaunchedEffect
                val req = locateReq ?: return@LaunchedEffect
                if (!io.github.deserthouse.sdgun.core.navigation.ThreadLocateRequests.shouldLocate(
                        req, tid, entry.id, handledLocateSeq)) return@LaunchedEffect
                handledLocateSeq = req.seq
                tvm.jumpTo(tid, targetPid = req.pid)
            }
            if (collectVerifyDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { collectVerifyDialog = false },
                    title = { Text("结果待确认") },
                    text = {
                        Text("上次收藏请求超时，结果未知。请先到收藏列表核对是否已收藏，确认未收藏后才重发。")
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            collectVerifyDialog = false
                            collectVerifyAcked = true
                            doCollect()
                        }) { Text("已核对，重发") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            collectVerifyDialog = false
                        }) { Text("取消") }
                    },
                )
            }
            // 批 6 ②（审查报告 §四十二）：关注的「结果待确认」——核对 = 重读一次以站方为准（followReadTick + 1），不重发；
            // 重读回来、写不再是「待核对」，这个对话框自己收
            if (followVerifyUid == followAuthorId &&
                threadFollows.write(followAuthorId) is io.github.deserthouse.sdgun.feature.thread.FollowWrite.Verify
            ) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { followVerifyUid = null },
                    title = { Text(io.github.deserthouse.sdgun.feature.thread.ThreadFollowLogic.VERIFY_TITLE) },
                    text = { Text(io.github.deserthouse.sdgun.feature.thread.ThreadFollowLogic.VERIFY_TEXT) },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            followVerifyUid = null
                            followReadTick++
                        }) { Text(io.github.deserthouse.sdgun.feature.thread.ThreadFollowLogic.VERIFY_CONFIRM) }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { followVerifyUid = null }) { Text("取消") }
                    },
                )
            }
            if (reportNote) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { reportNote = false },
                    title = {
                        Text(io.github.deserthouse.sdgun.feature.thread.REPORT_NOTE_TITLE)
                    },
                    text = {
                        Text(io.github.deserthouse.sdgun.feature.thread.REPORT_NOTE_TEXT)
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = { reportNote = false }) {
                            Text(io.github.deserthouse.sdgun.feature.thread.REPORT_NOTE_OK)
                        }
                    },
                )
            }
            if (showUserPicker) {
                UserPickerSheet(
                    onDismiss = { showUserPicker = false },
                    onPick = { uid, name ->
                        replyMentions = replyMentions + (uid to name)
                        replyMentionToInsert = uid to name
                    },
                    searchUsers = { kw -> ProfileRepository.searchUsers(mutToken, kw) },
                )
            }
            if (replyOpen) {
                val target = replyTargetPid
                // A1-5：草稿按实际目标（root vs 被引 pid 各自独立）；A-12：图片 / 视频同样按目标各一份
                val replyUploads = androidx.compose.runtime.saveable.rememberSaveable(
                    tid, target, saver = UploadTasksSaver,
                ) {
                    mutableStateListOf<UploadTaskItem>()
                }
                // 回复里发视频的限制与发帖同一条（threadAddColumnInfoV2 的 video_config）；合成模式与游客不取
                val opFidNow = ((opState as? UiState.Data<*>)?.value as? ThreadRepository.ThreadOP)?.fid ?: 0L
                val replyFidNow = if (fid > 0) fid else opFidNow
                var replyVideoRule by remember(tid) { mutableStateOf<ThreadRepository.VideoRule?>(null) }
                LaunchedEffect(replyOpen, replyFidNow, mutToken) {
                    val fake = BuildConfig.DEBUG && mutFakeMode != "off"
                    if (replyOpen && !fake && mutToken.isNotBlank() && replyFidNow > 0) {
                        replyVideoRule = ThreadRepository.fetchPostColumnInfo(mutToken, replyFidNow)?.video
                    }
                }
                // 传输与发帖同一口径：调试包假服务模式=假传输（合成会话零触网；uploadfail = 让它失败，上机验证用）；
                // 登录=真实七牛三步；游客=诚实不可用
                val replyTransport: UploadTransport = uploadTransportFor(
                    fakeMode = BuildConfig.DEBUG && mutFakeMode != "off",
                    authed = mutToken.isNotBlank(),
                    fail = mutFakeMode == "uploadfail",
                ) { HttpUploadTransport(mutContext, mutToken, videoRule = replyVideoRule) }
                val replyUploadOwner = remember(tid, target, mutToken, mutFakeMode, replyVideoRule) {
                    UploadQueueOwner(scope, replyUploads, replyTransport)
                }
                LaunchedEffect(replyUploadOwner) { replyUploadOwner.startPending() }
                val addReplyImage: (android.net.Uri, Int) -> Unit = { u, n ->
                    replyUploadOwner.enqueue(
                        UploadTaskItem(
                            uuid = java.util.UUID.randomUUID().toString(),
                            name = io.github.deserthouse.sdgun.feature.thread.pickedName(
                                mutContext, u, UploadKind.IMAGE, n),
                            state = UploadState.WAITING,
                            uri = u.toString(),
                            kind = UploadKind.IMAGE,
                        ),
                    )
                }
                val pickReplyImages = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(
                        UploadQueueOwner.MAX_IMAGES),
                ) { uris ->
                    uris.forEachIndexed { i, u -> addReplyImage(u, i + 1) }
                }
                // 只剩一个名额时走单选契约（批 4 收尾，F05）
                val pickReplyImageOne = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
                ) { u ->
                    if (u != null) addReplyImage(u, 1)
                }
                val pickReplyVideo = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
                ) { u ->
                    if (u != null) {
                        replyUploadOwner.enqueue(
                            UploadTaskItem(
                                uuid = java.util.UUID.randomUUID().toString(),
                                name = io.github.deserthouse.sdgun.feature.thread.pickedName(
                                    mutContext, u, UploadKind.VIDEO, 1),
                                state = UploadState.WAITING,
                                uri = u.toString(),
                                kind = UploadKind.VIDEO,
                            ),
                        )
                    }
                }
                // 批 V2（审查报告 §三十四 34.4 C7）：回复面板的首行写「回复 某人 · 第 n 楼」——从已加载的楼层里按 pid 找
                val replyFloors = when (val fs = floorsState) {
                    is io.github.deserthouse.sdgun.core.model.UiState.Data -> fs.value.floors
                    is io.github.deserthouse.sdgun.core.model.UiState.Refreshing -> fs.stale.floors
                    is io.github.deserthouse.sdgun.core.model.UiState.Stale -> fs.stale.floors
                    else -> emptyList()
                }
                ReplySheet(
                    onShowUserPicker = { showUserPicker = true },
                    pendingMentions = replyMentions,
                    insertMention = replyMentionToInsert,
                    onMentionConsumed = { replyMentionToInsert = null },
                    replyKey = target,
                    initialDraft = DraftStore.load(mutContext, draftOwner, tid, target),
                    targetLabel = io.github.deserthouse.sdgun.feature.thread.replyTitle(replyFloors, target),
                    state = replyState,
                    onDraftChange = {
                        DraftStore.save(mutContext, draftOwner, tid, it, target)
                        replyDraftRev++
                    },
                    canPickMedia = mutToken.isNotBlank(),
                    videoOpen = replyVideoRule?.open ?: true,
                    uploadTasks = replyUploads.toList(),
                    onPickImages = {
                        when (val plan = imagePickPlan(
                            UploadQueueOwner.MAX_IMAGES - replyUploads.count { it.kind == UploadKind.IMAGE })) {
                            null -> {}
                            ImagePickPlan.Single -> pickReplyImageOne.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                            is ImagePickPlan.Many -> pickReplyImages.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                                    maxItems = plan.max,
                                ),
                            )
                        }
                    },
                    onPickVideo = {
                        pickReplyVideo.launch(
                            androidx.activity.result.PickVisualMediaRequest(
                                androidx.activity.result.contract
                                    .ActivityResultContracts.PickVisualMedia.VideoOnly,
                            ),
                        )
                    },
                    onRetryUpload = { t -> replyUploadOwner.retry(t.uuid) },
                    onRemoveUpload = { t -> replyUploadOwner.remove(t.uuid) },
                    onSend = { text, imageAids, video ->
                        // 在途互斥（面板关开不再把状态赋回 Draft 了，这里再守一道——批 4R-b，F02）
                        if (replyState is MutationState.Submitting) return@ReplySheet
                        // 参数照官方（CommonCommentActivity → FroumFriendsDataView，2026-12-05 反编译核对）：
                        // circle_id = 帖子所在板块的 fid（路由里的 fid 可能是 0，那就用主楼带的板块）；
                        // 不带空的 video / auth。旧实现发的 circle_id 是空串
                        val opFid = ((opState as? UiState.Data<*>)?.value as? ThreadRepository.ThreadOP)?.fid ?: 0L
                        val replyFid = if (fid > 0) fid else opFid
                        val submittedRev = replyDraftRev
                        submitMutation(
                            MutationKind.REPLY,
                            PostContent.replyParams(
                                tid = tid, replyId = target, fid = replyFid, text = text,
                                imageAids = imageAids, video = video,
                                // 批 4R-b（F03）：正文里还留着的 @ 才带
                                userIds = PostContent.liveMentions(text, replyMentions).map { it.first },
                            ),
                        ) { st ->
                            replyState = st
                            if (st is MutationState.Confirmed) {
                                // 只清与这次提交同一修订的草稿、附件、名单，并关面板；提交之后又改了字的，
                                // 新稿留着、面板不关（批 4R-b，F02：旧结果不再清新稿）
                                if (replyDraftRev == submittedRev) {
                                    DraftStore.clear(mutContext, draftOwner, tid, target)
                                    replyUploads.clear()
                                    replyMentions = emptyList()
                                    replyOpen = false
                                }
                                // 回复成功刷新楼层（当前筛选代际）。批 F（独立复审 R2-15）：倒序回第 1 页，正序落到最后一页的最后一楼——
                                // 原来一律 retryFloors，正序长帖里发完回到第 1 页、回复「没了」
                                tvm.afterReply(tid)
                            }
                        }
                    },
                    onDismiss = { replyOpen = false },
                )
            }
            }
        }
        // ── 一级 tab 2：消息（G3）——游客态 tab 内嵌登录面（门禁不跳路由，选中态不漂移）──
        composable("messages") {
            val token by prefs.apiToken.collectAsState()
            TabShell(activeIdx = 2, onTab = { navigateTab(it) }, onSearch = { openSearch() },
                unreadCount = unreadCount, unreadDot = unreadDot, title = "消息") {
                if (token.isBlank()) {
                    LoginScreen(
                        prefs = prefs,
                        onBack = { navController.popBackStack() },
                        onLoggedIn = { /* token 翻转自动切到消息面 */ },
                        onOpenSettings = { navController.navigate("settings") },
                        embedded = true,
                        purpose = "登录后查看消息",
                    )
                } else {
                    val profileFake by prefs.profileFake.collectAsState()
                    // WP6/S07：完整 UiState（AuthRequired=重登引导；Failed=可重试；不串私有数据）
                    var groupsState by remember(token, profileFake) {
                        mutableStateOf<UiState<List<ProfileRepository.MessageGroup>>>(
                            UiState.InitialLoading)
                    }
                    var groupsRetry by remember(token) { mutableIntStateOf(0) }
                    LaunchedEffect(token, profileFake, groupsRetry) {
                        groupsState = if (profileFake == "data") {
                            UiState.Data(listOf(
                                ProfileRepository.MessageGroup("g1", "（合成）私信：弓友A", 2),
                                ProfileRepository.MessageGroup("g2", "（合成）私信：皮筋交流群", 5),
                            ))
                        } else if (profileFake == "empty") {
                            UiState.Empty("暂无消息")
                        } else if (profileFake == "error") {
                            UiState.RetryableError("（合成）加载失败，可重试")
                        } else if (token.isBlank()) {
                            UiState.AuthRequired
                        } else when (val r = ProfileRepository.fetchMessageGroups(token)) {
                            is ProfileRepository.PrivateResult.Ok -> when {
                                r.value.isEmpty() -> UiState.Empty("暂无消息")
                                else -> UiState.Data(r.value)
                            }
                            ProfileRepository.PrivateResult.AuthExpired -> UiState.AuthRequired
                            ProfileRepository.PrivateResult.Failed ->
                                UiState.RetryableError("消息加载失败，可重试")
                        }
                    }
                    MessagesPage(
                        groups = messageGroupsFor(groupsState),
                        isLoading = groupsState is UiState.InitialLoading,
                        onOpenGroup = { g ->
                            navController.navigate(
                                "messages/conversation/${g.id}?name=${Uri.encode(g.name)}&uid=${g.uid}")
                        },
                        onOpenNotifications = { navController.navigate("notifications") },
                        // WP6/S07：失败/鉴权态给可执行恢复（重试/重登）
                        onRetry = { groupsRetry++ },
                        onGoLogin = { navController.navigate("login") },
                        errorText = when (val gs = groupsState) {
                            is UiState.RetryableError -> gs.error
                            UiState.AuthRequired -> "登录后可查看消息"
                            else -> null
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        // ── 一级 tab 3：我的（G3）——游客态内嵌登录面；齿轮=设置（设置属于"我的"）──
        composable("profile") {
            val token by prefs.apiToken.collectAsState()
            val userId by prefs.apiUserId.collectAsState()
            TabShell(activeIdx = 3, onTab = { navigateTab(it) }, onSearch = { openSearch() },
                unreadCount = unreadCount, unreadDot = unreadDot,
                title = "我的",
                actions = {
                    IconButton(onClick = { navController.navigate("settings") }) {
                        Icon(Icons.Outlined.Settings, contentDescription = "设置")
                    }
                }) {
                if (token.isBlank()) {
                    LoginScreen(
                        prefs = prefs,
                        onBack = { navController.popBackStack() },
                        onLoggedIn = { /* token 翻转自动切到个人面 */ },
                        onOpenSettings = { navController.navigate("settings") },
                        // 批 4R-c（用户 2026-12-21 定）：游客的「我的」页也给「最近浏览」的入口
                        onOpenLocalHistory = { navController.navigate("profile/local_history") },
                        embedded = true,
                        purpose = "登录后管理个人资料",
                    )
                } else {
                    val profileFake by prefs.profileFake.collectAsState()
                    val editFake by prefs.mutationFake.collectAsState()
                    var pState by remember(token) {
                        mutableStateOf<UiState<ProfileRepository.UserProfile>>(UiState.InitialLoading)
                    }
                    // A-11：改签名 / 换头像之后结果未知时，重读一次资料（+1 让下面的取数再跑一遍）
                    var profileReload by remember(token) { mutableIntStateOf(0) }
                    LaunchedEffect(token, userId, profileFake, profileReload) {
                        // A70-05：POST {id:userId} 官方契约；旧残留会话无 id → null=失败引导重登
                        // U3-b：合成模式给夹具资料（零触网走查）
                        pState = if (profileFake == "data") {
                            UiState.Data(ProfileRepository.UserProfile(
                                userId = 99999L, name = "sdgfake（合成）", head = null,
                                groupName = "合成用户组", groupLevel = null, score = "0",
                                sex = null, sign = "合成模式：设置→开发者→合成个人数据",
                                hasPhone = false, isVip = 0,
                            ))
                        } else {
                            when (val r = ProfileRepository.fetchMyInfo(token, userId)) {
                                // Q4：token 失效→AuthRequired 引导重登（不冒充可重试）
                                is ProfileRepository.PrivateResult.Ok -> UiState.Data(r.value)
                                ProfileRepository.PrivateResult.AuthExpired -> UiState.AuthRequired
                                ProfileRepository.PrivateResult.Failed ->
                                    UiState.RetryableError("个人资料拉取失败，请退出后重新登录")
                            }
                        }
                    }
                    // ── A-11：改签名 / 换头像（写面只做不测：真实实现按 jadx 契约，装机走查走调试包假服务）──
                    val editWriter: ProfileRepository.ProfileWriter =
                        if (BuildConfig.DEBUG && editFake != "off") ProfileRepository.FakeProfileWriter(editFake)
                        else ProfileRepository.HttpProfileWriter()
                    val edits = remember(editWriter) { io.github.deserthouse.sdgun.feature.account.ProfileEdits(editWriter) }
                    var signOpen by remember(token) { mutableStateOf(false) }
                    var signBusy by remember(token) { mutableStateOf(false) }
                    var signError by remember(token) { mutableStateOf<String?>(null) }
                    var avatarPending by remember(token) { mutableStateOf<ByteArray?>(null) }
                    var avatarBusy by remember(token) { mutableStateOf(false) }
                    var avatarError by remember(token) { mutableStateOf<String?>(null) }
                    var editNotice by remember(token) { mutableStateOf<String?>(null) }
                    val pickAvatar = io.github.deserthouse.sdgun.feature.account.rememberAvatarPicker(
                        onReady = { avatarPending = it; avatarError = null },
                        onError = { editNotice = it },
                    )
                    fun submitSign(text: String) {
                        if (signBusy) return
                        signBusy = true
                        signError = null
                        val cap = io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value
                        // 用页面之外的作用域：提交途中离开本页，请求照常做完；结果按登录代际核对后才落到页面上
                        pageScope.launch {
                            val o = edits.saveSign(token, userId, text)
                            signBusy = false
                            val cur = pState as? UiState.Data<*>
                            if (!io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch
                                    .isCurrent(cap) || cur == null) return@launch
                            when (o) {
                                io.github.deserthouse.sdgun.feature.account.EditOutcome.Done -> {
                                    signOpen = false
                                    editNotice = io.github.deserthouse.sdgun.feature.account.signNotice(o)
                                    pState = UiState.Data(
                                        (cur.value as ProfileRepository.UserProfile).copy(sign = text))
                                }
                                is io.github.deserthouse.sdgun.feature.account.EditOutcome.Refused ->
                                    signError = o.reason          // 对话框留着，改成能过的再提交
                                io.github.deserthouse.sdgun.feature.account.EditOutcome.Unknown -> {
                                    signOpen = false
                                    editNotice = io.github.deserthouse.sdgun.feature.account.signNotice(o)
                                    profileReload++
                                }
                                is io.github.deserthouse.sdgun.feature.account.EditOutcome.AvatarDone -> {}
                            }
                        }
                    }
                    fun uploadAvatar(bytes: ByteArray) {
                        if (avatarBusy) return
                        avatarBusy = true
                        avatarError = null
                        val cap = io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value
                        pageScope.launch {
                            val o = edits.changeAvatar(token, userId, bytes, "image/jpeg")
                            avatarBusy = false
                            val cur = pState as? UiState.Data<*>
                            if (!io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch
                                    .isCurrent(cap) || cur == null) return@launch
                            when (o) {
                                is io.github.deserthouse.sdgun.feature.account.EditOutcome.AvatarDone -> {
                                    avatarPending = null
                                    editNotice = io.github.deserthouse.sdgun.feature.account.avatarNotice(o)
                                    val old = cur.value as ProfileRepository.UserProfile
                                    if (o.effective && o.head != null) {
                                        pState = UiState.Data(old.copy(head = o.head))
                                        // 图是按地址缓存的：新旧两个地址都清掉，页面上画的一定是重新取的
                                        io.github.deserthouse.sdgun.core.image.SdImages.evict(old.head)
                                        io.github.deserthouse.sdgun.core.image.SdImages.evict(
                                            io.github.deserthouse.sdgun.core.image.avatarUrlFor(o.head, old.userId))
                                    }
                                }
                                is io.github.deserthouse.sdgun.feature.account.EditOutcome.Refused ->
                                    avatarError = o.reason       // 确认框留着，可以取消或再试
                                io.github.deserthouse.sdgun.feature.account.EditOutcome.Unknown -> {
                                    avatarPending = null
                                    editNotice = io.github.deserthouse.sdgun.feature.account.avatarNotice(o)
                                    profileReload++
                                }
                                io.github.deserthouse.sdgun.feature.account.EditOutcome.Done -> {}
                            }
                        }
                    }
                    val avatarPreviewBmp = avatarPending?.let { bytes ->
                        remember(bytes) { io.github.deserthouse.sdgun.feature.account.avatarPreview(bytes) }
                    }
                    ProfilePage(
                        state = pState,
                        onBack = {},
                        onLogout = { signOut() },
                        onOpenPeople = { kind ->
                            // A-3（AD03）：本人的粉丝 / 关注要带上当前登录身份的用户编号——此前没带，列表页拿到 0 去请求，直接报错
                            navController.navigate(
                                io.github.deserthouse.sdgun.feature.profile.selfPeopleRoute(kind, userId))
                        },
                        onOpenCollect = { navController.navigate("profile/collect") },
                        onOpenServices = { navController.navigate("services") },
                        onOpenLocalHistory = { navController.navigate("profile/local_history") },
                        // A5-2：手动网页会话同步（桥 URL 一次性，WebView 加载即完成 Cookie 写入）
                        webSessionUrl = (pState as? UiState.Data<*>)?.let {
                            (it.value as? ProfileRepository.UserProfile)?.webSessionUrl
                        },
                        onOpenWebSession = { url -> openLink(url) },
                        notice = editNotice,
                        onOpenReplies = { navController.navigate("profile/replies") },
                        onEditSign = { signError = null; signOpen = true },
                        onChangeAvatar = { pickAvatar() },
                        onDismissNotice = { editNotice = null },
                    )
                    if (signOpen) {
                        io.github.deserthouse.sdgun.feature.account.SignEditDialog(
                            initial = ((pState as? UiState.Data<*>)?.value as? ProfileRepository.UserProfile)
                                ?.sign.orEmpty(),
                            busy = signBusy,
                            error = signError,
                            onDismiss = { signOpen = false },
                            onSubmit = { submitSign(it) },
                        )
                    }
                    if (avatarPending != null) {
                        // 批 V2（A8）：确认框里左边是现在的头像、右边是要换的那张，并排两张
                        val me = (pState as? UiState.Data<*>)?.value as? ProfileRepository.UserProfile
                        io.github.deserthouse.sdgun.feature.account.AvatarConfirmDialog(
                            preview = avatarPreviewBmp,
                            busy = avatarBusy,
                            error = avatarError,
                            onDismiss = { avatarPending = null },
                            onConfirm = { uploadAvatar(avatarPending!!) },
                            currentUrl = me?.head,
                            currentName = me?.name,
                        )
                    }
                }
            }
        }
        // ── A-11：我的回复（userReplyList 分页；合成三态与其它个人页同一套开关）──
        composable("profile/replies") {
            val token by prefs.apiToken.collectAsState()
            val profileFake by prefs.profileFake.collectAsState()
            val pager = repliesVms.getOrCreate("$token|$profileFake") {
                io.github.deserthouse.sdgun.feature.profile.MyRepliesPager(pageScope) { page ->
                    when (profileFake) {
                        "data" -> if (page == 1 && io.github.deserthouse.sdgun.core.model.DebugFaultStore.takeAuthExpiry()) {
                            ProfileRepository.PrivateResult.AuthExpired
                        } else {
                            ProfileRepository.PrivateResult.Ok(io.github.deserthouse.sdgun.feature.profile.syntheticMyReplies(page))
                        }
                        "empty" -> ProfileRepository.PrivateResult.Ok(emptyList())
                        "error" -> ProfileRepository.PrivateResult.Failed
                        else -> if (token.isBlank()) ProfileRepository.PrivateResult.AuthExpired
                        else ProfileRepository.fetchMyReplies(token, page)
                    }
                }
            }
            LaunchedEffect(pager) { pager.ensureStarted() }
            io.github.deserthouse.sdgun.feature.profile.MyRepliesPage(
                state = pager.state,
                loading = pager.loading,
                hasMore = pager.hasMore,
                onBack = { navController.popBackStack() },
                // 点一行进帖子并定位到那条回复（接口的 id 就是楼层号）；没有楼层号的只进帖子
                onOpen = { row -> openThread(row.tid, row.pid.takeIf { it > 0 }) },
                onRetry = { pager.retry() },
                onLoadMore = { pager.loadMore() },
                // 登录过期时真的去登录页（2026-12-12，独立复审 R8-12）；登录成功回到这一页，按新的令牌重取
                onLogin = { navController.navigate("login") },
            )
        }
        // ── U3-b（F18/19）：访客/历史/关注/收藏（合成先行，off=真实读链）──
        composable("profile/people/{kind}?uid={uid}") { entry ->
            val kindName = entry.arguments?.getString("kind") ?: ""
            val kind = io.github.deserthouse.sdgun.feature.profile.PeopleKind.entries
                .firstOrNull { it.name == kindName }
            if (kind == null) {
                LaunchedEffect(Unit) { navController.popBackStack() }
            } else {
                val viewUid = entry.arguments?.getString("uid")?.toLongOrNull() ?: 0L
                val token by prefs.apiToken.collectAsState()
                val profileFake by prefs.profileFake.collectAsState()
                // kind 决定真实读链（loader 工厂按 kind 分流三端点）
                val loader = remember(kind, token, profileFake) {
                    io.github.deserthouse.sdgun.feature.profile.peopleLoader(
                        kind, token.ifBlank { null }, profileFake,
                    ) { t ->
                        when (kind) {
                            io.github.deserthouse.sdgun.feature.profile.PeopleKind.VISITORS ->
                                ProfileRepository.fetchVisitors(t)
                            io.github.deserthouse.sdgun.feature.profile.PeopleKind.HISTORY ->
                                ProfileRepository.fetchViewUsers(t)
                            io.github.deserthouse.sdgun.feature.profile.PeopleKind.FOLLOWS ->
                                ProfileRepository.fetchFollows(t)
                            // A3/A1104-F13：粉丝/关注列表（v3 userFansList/userFollowList，
                            // 端点已在 ProfileRepository.fetchUserFansOrFollows）
                            io.github.deserthouse.sdgun.feature.profile.PeopleKind.FANS ->
                                ProfileRepository.fetchUserFansOrFollows(t, viewUid, fans = true)
                            io.github.deserthouse.sdgun.feature.profile.PeopleKind.FOLLOWING ->
                                ProfileRepository.fetchUserFansOrFollows(t, viewUid, fans = false)
                        }  // Q4：PrivateResult 直传，peopleLoader 内分型
                    }
                }
                var peopleState by remember(kind, token, profileFake) {
                    mutableStateOf<UiState<io.github.deserthouse.sdgun.feature.profile.PeoplePageData>>(
                        UiState.InitialLoading)
                }
                // A28-01：retry 必须重启加载 effect——只赋 InitialLoading 时
                // LaunchedEffect(key 不变)不会重跑，页面永久转圈（AF29 复审实锤）
                var peopleRetry by remember(kind) { mutableIntStateOf(0) }
                LaunchedEffect(kind, token, profileFake, peopleRetry) {
                    peopleState = UiState.InitialLoading
                    peopleState = loader()
                }
                io.github.deserthouse.sdgun.feature.profile.PeopleScaffold(
                    title = kind.title,
                    state = peopleState,
                    onBack = { navController.popBackStack() },
                    onRetry = { peopleRetry++ },
                    onLogin = { navController.navigate("login") },
                    listContent = {
                        io.github.deserthouse.sdgun.feature.profile.PeopleListBody(
                            it,
                            onOpenUser = { uid ->
                                if (uid > 0) navController.navigate("user/$uid")
                            },
                        )
                    },
                )
            }
        }
        composable("profile/collect") {
            val token by prefs.apiToken.collectAsState()
            val profileFake by prefs.profileFake.collectAsState()
            val collectScope = rememberCoroutineScope()
            // R1/A2-1：真链累积分页（rows/page 状态持有；S05 口径 null=失败）
            var collectState by remember(token, profileFake) {
                mutableStateOf<UiState<io.github.deserthouse.sdgun.feature.profile.CollectPageData>>(
                    UiState.InitialLoading)
            }
            var collectPage by remember(token, profileFake) { mutableIntStateOf(1) }
            var collectRows = remember(token, profileFake) {
                mutableStateListOf<io.github.deserthouse.sdgun.feature.profile.CollectItem>()
            }
            var collectHasMore by remember(token, profileFake) { mutableStateOf(true) }
            var collectLoading by remember(token, profileFake) { mutableStateOf(false) }
            var collectRetry by remember { mutableIntStateOf(0) }
            // 批 F（独立复审 R8-07）：收藏列表取到了 = 这些帖子是收藏过的，记到当前账号名下（帖子页的「已收藏」从这里对；
            // 真链的行才记——假数据里的行不是这个账号的收藏）
            val collectOwner = DraftStore.ownerOf(prefs.apiUserId.value)
            fun rememberCollects(rows: List<ProfileRepository.CollectRow>) {
                val memory = io.github.deserthouse.sdgun.core.model.WriteMemories.get()
                rows.forEach { r ->
                    ProfileRepository.collectTid(r.link).takeIf { it > 0L }
                        ?.let { memory.setCollected(collectOwner, it, true) }
                }
            }

            LaunchedEffect(token, profileFake, collectRetry) {
                if (profileFake == "data") {
                    // 调试包注入过「登录过期」：这一次按登录失效呈现（上机核「登录过期时的去处」用）
                    collectState = if (io.github.deserthouse.sdgun.core.model.DebugFaultStore.takeAuthExpiry()) {
                        UiState.AuthRequired
                    } else UiState.Data(io.github.deserthouse.sdgun.feature.profile.CollectPageData(
                        listOf(
                            io.github.deserthouse.sdgun.feature.profile.CollectItem(
                                0, "（合成）原载便携弓制作分享", "收藏于 2026-10-21"),
                            io.github.deserthouse.sdgun.feature.profile.CollectItem(
                                0, "（合成）新手入门：皮筋选购指南", "收藏于 2026-10-22"),
                        )))
                } else if (profileFake == "empty") {
                    collectState = UiState.Empty(COLLECT_EMPTY_TEXT)                } else if (profileFake == "error") {
                    collectState = UiState.RetryableError("（合成）加载失败，可重试")
                } else if (token.isBlank()) {
                    collectState = UiState.AuthRequired
                } else {
                    // 真链（userCollectList，GET p 分页；Q4：鉴权失效→AuthRequired 分型）
                    collectPage = 1; collectRows.clear(); collectHasMore = true
                    collectLoading = true
                    val r = ProfileRepository.fetchCollectList(token, 1)
                    collectLoading = false
                    collectState = when (r) {
                        is ProfileRepository.PrivateResult.Ok -> {
                            val rows = r.value
                            // A-3（AD03）：第一页就是空的 → 空态卡（此前照旧当成「有数据」，页面上只剩一个标题）
                            collectHasMore = rows.isNotEmpty()
                            collectRows.addAll(rows.map {
                                io.github.deserthouse.sdgun.feature.profile.CollectItem(
                                    ProfileRepository.collectTid(it.link), it.title, it.timeText, it.link, it.key)
                            })
                            rememberCollects(rows)
                            collectFirstPageState(collectRows.toList())
                        }
                        ProfileRepository.PrivateResult.AuthExpired -> UiState.AuthRequired
                        ProfileRepository.PrivateResult.Failed ->
                            UiState.RetryableError("收藏加载失败，可重试")
                    }
                }
            }
            // ── 下一页（批 4R-b，F08：入口挪进列表尾项之后由尾项调；移掉最后一行、还有下一页时也走这里）──
            fun collectLoadMore() {
                if (collectLoading || !collectHasMore) return
                collectLoading = true
                val next = collectPage + 1
                collectScope.launch {
                    val r = ProfileRepository.fetchCollectList(token, next)
                    collectLoading = false
                    // WP6/S07：一次性归约（AuthRequired 后不再被 Data 覆盖）；
                    // Failed 保旧行+Stale 重试；Ok 才推进
                    when (r) {
                        is ProfileRepository.PrivateResult.Ok -> {
                            val fetched = r.value
                            if (fetched.isNotEmpty()) {
                                collectPage = next
                                collectRows.addAll(fetched.map {
                                    io.github.deserthouse.sdgun.feature.profile.CollectItem(
                                        ProfileRepository.collectTid(it.link), it.title, it.timeText, it.link, it.key)
                                })
                                rememberCollects(fetched)
                                collectHasMore = true
                            } else {
                                collectHasMore = false
                            }
                            collectState = io.github.deserthouse.sdgun.feature.profile
                                .collectFirstPageState(collectRows.toList())
                        }
                        ProfileRepository.PrivateResult.AuthExpired ->
                            collectState = UiState.AuthRequired
                        ProfileRepository.PrivateResult.Failed ->
                            collectState = UiState.Stale(
                                io.github.deserthouse.sdgun.feature.profile.CollectPageData(
                                    collectRows.toList()),
                                "下一页加载失败，可重试",
                            )
                    }
                }
            }
            // ── Q2：取消收藏（collectDelete GET id，jadx OperationHelper.collectDelete）──
            // S03 纪律：破坏性动作先确认对话框；Unknown→Verify 核对后重发；Confirmed 才移行
            val collectRemoveUi = remember(token, profileFake) {
                mutableStateMapOf<String, WriteUi>()
            }
            var collectRemoveConfirmFor by remember(token, profileFake) {
                mutableStateOf<io.github.deserthouse.sdgun.feature.profile.CollectItem?>(null)
            }
            var collectRemoveVerifyFor by remember(token, profileFake) { mutableStateOf<String?>(null) }
            fun doCollectRemove(item: io.github.deserthouse.sdgun.feature.profile.CollectItem) {
                val t = token
                // 没有记录编号的行不能删（编号是空的，站方不知道删哪一条）
                if (t.isBlank() || item.recordId.isBlank()) return
                val cap = io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value
                collectRemoveUi[item.recordId] = WriteUi(WriteUiPhase.Pending)
                collectScope.launch {
                    val st = MutationRunner.submit(
                        MutationRequest(
                            MutationKind.COLLECT_DELETE, mapOf("id" to item.recordId), t,
                            method = "GET",
                        ),
                        mutGateway, cap,
                        { c -> io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.isCurrent(c) },
                    )
                    when (st) {
                        is MutationState.Confirmed -> {
                            collectRemoveUi.remove(item.recordId)
                            collectRows.removeAll { it.recordId == item.recordId }
                            // 批 F（独立复审 R8-07）：取消收藏确认了，帖子页的按钮跟着回到「收藏」
                            if (item.tid > 0L) {
                                io.github.deserthouse.sdgun.core.model.WriteMemories.get()
                                    .setCollected(collectOwner, item.tid, false)
                            }
                            // 批 4R-b（F08）：移掉最后一行——还有下一页就去取，没有就回到统一的空态（此前留下一份空的 Data）
                            when (io.github.deserthouse.sdgun.feature.profile.CollectTail.afterRemove(
                                collectRows.size, collectHasMore)) {
                                io.github.deserthouse.sdgun.feature.profile.CollectTail.After.KEEP ->
                                    collectState = UiState.Data(
                                        io.github.deserthouse.sdgun.feature.profile.CollectPageData(
                                            collectRows.toList()))
                                io.github.deserthouse.sdgun.feature.profile.CollectTail.After.EMPTY ->
                                    collectState = UiState.Empty(
                                        io.github.deserthouse.sdgun.feature.profile.COLLECT_EMPTY_TEXT)
                                io.github.deserthouse.sdgun.feature.profile.CollectTail.After.LOAD_MORE ->
                                    collectLoadMore()
                            }
                        }
                        is MutationState.Rejected ->
                            collectRemoveUi[item.recordId] = WriteUi(WriteUiPhase.Failed, st.reason)
                        is MutationState.OutcomeUnknown -> {
                            collectRemoveUi[item.recordId] = WriteUi(WriteUiPhase.Verify)
                            collectRemoveVerifyFor = item.recordId
                        }
                        else -> {}
                    }
                }
            }
            io.github.deserthouse.sdgun.feature.profile.PeopleScaffold(
                title = "收藏",
                state = collectState,
                onBack = { navController.popBackStack() },
                onRetry = { collectRetry++ },
                onLogin = { navController.navigate("login") },
                listContent = {
                    // 批 4R-b（F08）：「加载更多」与下一页失败的重试在列表的尾项里（CollectListBody），
                    // 不再是列表的同级兄弟（列表占满高度时它分不到地方）；行上的状态按记录编号逐行给
                    io.github.deserthouse.sdgun.feature.profile.CollectListBody(
                        it,
                        onOpenThread = { tid -> navController.navigate("thread/$tid/0") },
                        onOpenUrl = { url -> openLink(url) },
                        onRemove = { item -> collectRemoveConfirmFor = item },
                        removeUi = collectRemoveUi.toMap(),
                        onVerify = { item -> collectRemoveVerifyFor = item.recordId },
                        hasMore = profileFake == "off" && collectHasMore && token.isNotBlank(),
                        loadingMore = collectLoading,
                        appendError = (collectState as? UiState.Stale<*>)?.error,
                        onLoadMore = { collectLoadMore() },
                    )
                },
            )
            // Q2：取消收藏确认（破坏性动作显式核对，不自动执行）
            collectRemoveConfirmFor?.let { item ->
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { collectRemoveConfirmFor = null },
                    title = { Text("取消收藏") },
                    text = { Text("确定取消收藏「${item.title}」？") },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            collectRemoveConfirmFor = null
                            doCollectRemove(item)
                        }) { Text("确定") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            collectRemoveConfirmFor = null
                        }) { Text("取消") }
                    },
                )
            }
            // Q2：取消收藏 Unknown 核对对话框（S03：不自动当核对完成）
            if (collectRemoveVerifyFor != null) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { collectRemoveVerifyFor = null },
                    title = { Text("结果待确认") },
                    text = { Text("上次取消收藏请求超时，结果未知。请刷新列表核对后重试。") },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            val rid = collectRemoveVerifyFor
                            collectRemoveVerifyFor = null
                            val item = collectRows.firstOrNull { it.recordId == rid }
                            if (item != null) doCollectRemove(item)
                        }) { Text("已核对，重发") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            collectRemoveVerifyFor = null
                        }) { Text("取消") }
                    },
                )
            }
        }
        // ── U3-b（F20）：会话详情。批 4R-b（审查报告 §二十七 F04 / F06 后半）：
        // ①气泡从行列表现算（此前存的是快照，「加载更多」接进去的行画不出来）；②更早的一页接在列表前面；
        // ③「核对上一条」与「发送当前草稿」分开——此前点发送先弹核对框、核对框的「重发」发的是上一条的文本，
        //   发送成功又不问是哪一条就清输入框 ──
        composable("messages/conversation/{id}?name={name}&uid={uid}") { entry ->
            val name = entry.arguments?.getString("name") ?: "会话"
            val peerUid = entry.arguments?.getString("uid")?.toLongOrNull() ?: 0L
            val mutUserId by prefs.apiUserId.collectAsState()
            val profileFake by prefs.profileFake.collectAsState()
            val convToken by prefs.apiToken.collectAsState()
            // A3-2/A1104-F20：会话分页（累积+去重+加载更多）
            var convPage by remember(name, profileFake) { mutableIntStateOf(1) }
            var convRows = remember(name, profileFake) {
                mutableStateListOf<ProfileRepository.MessageRow>()
            }
            var convHasMore by remember(name, profileFake) { mutableStateOf(false) }
            var convConvLoading by remember(name, profileFake) { mutableStateOf(false) }
            var convLoadMoreTick by remember(name, profileFake) { mutableIntStateOf(0) }
            var convAppendError by remember(name, profileFake) { mutableStateOf<String?>(null) }
            // 读这一页的状态（不含数据：数据在 convRows 里，组合时现算气泡）
            var convLoad by remember(name, profileFake) {
                mutableStateOf<UiState<Unit>>(UiState.InitialLoading)
            }
            var convRetry by remember { mutableIntStateOf(0) }  // A28-01
            LaunchedEffect(name, profileFake, convRetry, peerUid, convToken) {
                convLoad = if (profileFake == "data") {
                    convRows.clear()
                    UiState.Data(Unit)
                } else if (profileFake == "empty") {
                    UiState.Empty("暂无消息")
                } else if (profileFake == "error") {
                    UiState.RetryableError("（合成）加载失败，可重试")
                } else if (peerUid <= 0 || convToken.isBlank()) {
                    // R3：组行无 uid（合成/旧缓存）→诚实未接入；游客走不到（消息面门禁）
                    UiState.RetryableError("会话详情读取待接口接入")
                } else {
                    // R3/A4-2：真链（userMessageList GET uid+p；⚠️ read-may-mutate——
                    // 新口径不安排真探，生产接线保留供登录态用户自然使用）
                    when (val r = ProfileRepository.fetchMessageList(convToken, peerUid, 1)) {
                        is ProfileRepository.PrivateResult.Ok -> {
                            convPage = 1
                            convRows.clear()
                            convRows.addAll(r.value)
                            convHasMore = io.github.deserthouse.sdgun.feature.messages.ConversationPages
                                .hasMore(r.value.size, r.value.size)
                            if (r.value.isEmpty()) UiState.Empty("暂无消息") else UiState.Data(Unit)
                        }
                        ProfileRepository.PrivateResult.AuthExpired -> UiState.AuthRequired
                        ProfileRepository.PrivateResult.Failed ->
                            UiState.RetryableError("会话加载失败，可重试")
                    }
                }
            }
            // A3-2：加载更多（tick 触发）。更早的一页接在列表前面（接口第 1 页是最新的、列表里最早的在上），按编号去重
            LaunchedEffect(convLoadMoreTick) {
                if (convLoadMoreTick > 0 && convHasMore && !convConvLoading && profileFake == "off") {
                    convConvLoading = true
                    convAppendError = null
                    val next = convPage + 1
                    val r = ProfileRepository.fetchMessageList(convToken, peerUid, next)
                    convConvLoading = false
                    when (r) {
                        is ProfileRepository.PrivateResult.Ok -> {
                            val added = io.github.deserthouse.sdgun.feature.messages.ConversationPages
                                .prepend(convRows, r.value)
                            if (added > 0) {
                                convPage = next
                                convHasMore = io.github.deserthouse.sdgun.feature.messages.ConversationPages
                                    .hasMore(r.value.size, added)
                            } else {
                                convHasMore = false
                            }
                        }
                        ProfileRepository.PrivateResult.AuthExpired -> convLoad = UiState.AuthRequired
                        else -> convAppendError = "更早的消息没取到"
                    }
                }
            }
            // 组合时现算气泡：convRows 一变，这里就重算（此前 convState 里存的是一份快照）；合成会话照旧给夹具那几条
            val convDataNow = if (profileFake == "data") {
                io.github.deserthouse.sdgun.feature.messages.syntheticConversation(name)
            } else {
                convBubbles(convRows.toList(), mutUserId)
            }
            val convState: UiState<io.github.deserthouse.sdgun.feature.messages.ConversationData> =
                convLoad.withData(convDataNow)
// A28-01 补充修正：state 整体传入（旧 nullable data/isLoading 消费把
// Empty/RetryableError 压成空白/无反馈——AF29 复审点名）
// Q2：私信发送（userMessageSendMsg POST uid+content；Confirmed 后重拉会话=
// 官方 500ms refresh 同构语义）
            var sendState by remember(name, profileFake) { mutableStateOf(WriteUi()) }
            var sendVerify by remember(name, profileFake) { mutableStateOf(false) }
            var sendTick by remember(name, profileFake) { mutableIntStateOf(0) }
            // 批 4R-b（F04）：结果未知的那一条的文本（核对栏写它、重发重发它）；站方确认发出去的那一条的文本（输入框只清与它相同修订的）
            var pendingUnknown by remember(name, profileFake) { mutableStateOf<String?>(null) }
            var confirmedText by remember(name, profileFake) { mutableStateOf<String?>(null) }
            val convScope = rememberCoroutineScope()
            fun doSend(text: String) {
                val t = convToken
                if (t.isBlank() || peerUid <= 0 || text.isBlank()) return
                // 上一条待核对不拦这一条：新草稿是新的一条，照发；上一条的核对在核对栏里另行处理（批 4R-b，F04）
                if (!io.github.deserthouse.sdgun.feature.messages.MessageSend.canSend(sendState.phase)) return
                val cap = io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value
                sendState = WriteUi(WriteUiPhase.Pending)
                convScope.launch {
                    val st = MutationRunner.submit(
                        MutationRequest(
                            MutationKind.MESSAGE_SEND,
                            mapOf("uid" to "$peerUid", "content" to text), t,
                        ),
                        mutGateway, cap,
                        { c -> io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.isCurrent(c) },
                    )
                    when (st) {
                        is MutationState.Confirmed -> {
                            sendState = WriteUi(WriteUiPhase.Done)
                            confirmedText = text
                            sendTick++  // 触发会话重拉（LaunchedEffect key 含 sendTick）
                        }
                        is MutationState.Rejected -> sendState = WriteUi(WriteUiPhase.Failed, st.reason)
                        is MutationState.OutcomeUnknown -> {
                            sendState = WriteUi(WriteUiPhase.Verify)
                            pendingUnknown = text
                            sendVerify = true
                        }
                        else -> {}
                    }
                }
            }
            /** 核对过了，重发上一条（只重发 [pendingUnknown] 那一条，不碰输入框里的草稿） */
            fun resendPending() {
                val p = pendingUnknown ?: return
                sendVerify = false
                pendingUnknown = null
                sendState = WriteUi()
                doSend(p)
            }
            LaunchedEffect(sendTick) {
                if (sendTick > 0 && peerUid > 0 && convToken.isNotBlank() && profileFake == "off") {
                    // 发送成功重拉（读端点 read-may-mutate 披露在案；仅 Confirmed 后触发）
                    when (val r = ProfileRepository.fetchMessageList(convToken, peerUid, 1)) {
                        is ProfileRepository.PrivateResult.Ok -> {
                            convPage = 1
                            convRows.clear()
                            convRows.addAll(r.value)
                            convHasMore = io.github.deserthouse.sdgun.feature.messages.ConversationPages
                                .hasMore(r.value.size, r.value.size)
                            convLoad = if (r.value.isEmpty()) UiState.Empty("暂无消息") else UiState.Data(Unit)
                        }
                        ProfileRepository.PrivateResult.AuthExpired -> convLoad = UiState.AuthRequired
                        ProfileRepository.PrivateResult.Failed ->
                            convLoad = UiState.RetryableError("会话加载失败，可重试")
                    }
                }
            }
            io.github.deserthouse.sdgun.feature.messages.ConversationDetailPage(
                groupName = name,
                state = convState,
                onBack = { navController.popBackStack() },
                onRetry = { convRetry++ },
                onLogin = { navController.navigate("login") },
                canSend = peerUid > 0 && convToken.isNotBlank() && profileFake == "off" &&
                    convLoad !is UiState.AuthRequired,
                sendState = sendState,
                onSend = { text -> doSend(text) },
                confirmedText = confirmedText,
                onConfirmHandled = { confirmedText = null },
                pendingUnknown = pendingUnknown,
                onResendPending = { resendPending() },
                onDismissPending = { pendingUnknown = null; sendState = WriteUi() },
                hasMore = convHasMore,
                loadingMore = convConvLoading,
                appendError = convAppendError,
                onLoadMore = { convLoadMoreTick++ },
                peerUid = peerUid,
                synthetic = profileFake == "data",
                // A-08：消息里的链接走站内分流（域内→壳内浏览，域外→系统浏览器）
                onOpenUrl = { url -> openLink(url) },
            )
            if (sendVerify) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { sendVerify = false },
                    title = { Text("上一条没确定发出去没有") },
                    text = {
                        Text(
                            "「${io.github.deserthouse.sdgun.feature.messages.MessageSend.preview(pendingUnknown ?: "")}」" +
                                "这条发送后没有收到明确答复。先在会话记录里核对：" +
                                "「查看记录」重新拉一次记录；确认没发出去再重发这一条。输入框里的草稿不受影响。",
                        )
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = { resendPending() }) { Text("已核对，重发上一条") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { sendTick++ }) { Text("查看记录") }
                    },
                )
            }
        }
        // ── U3-b（F21）：通知中心（合成先行+权限拒绝态）──
        composable("notifications") {
            val token by prefs.apiToken.collectAsState()
            val profileFake by prefs.profileFake.collectAsState()
            var notifyState by remember(token, profileFake) {
                mutableStateOf<UiState<io.github.deserthouse.sdgun.feature.messages.NotifyData>>(
                    UiState.InitialLoading)
            }
            var notifyRetry by remember { mutableIntStateOf(0) }  // A28-01
            val ctx = LocalContext.current
            // R3/A4-4：真链行（NotifyRow→分类行形态复用）；link 消费=行点击外开
            var notifyRows = remember(token, profileFake) {
                mutableStateListOf<ProfileRepository.NotifyRow>()
            }
            // X1-1/A1104-S08：分类驱动（code=at/focus/applaud/comment，jadx 实证；
            // ⚠️ read-may-mutate 披露不变——不安排真探，登录态用户自然使用即真实路径）
            var notifyCat by remember(token, profileFake) {
                mutableStateOf<ProfileRepository.NotifyCategoryCode?>(
                    ProfileRepository.NotifyCategoryCode.AT)
            }
            LaunchedEffect(token, profileFake, notifyRetry, notifyCat) {
                notifyState = if (profileFake == "data") {
                    UiState.Data(io.github.deserthouse.sdgun.feature.messages.syntheticNotify())
                } else if (profileFake == "empty") {
                    UiState.Empty("暂无通知")
                } else if (profileFake == "error") {
                    UiState.RetryableError("（合成）加载失败，可重试")
                } else if (token.isBlank()) {
                    UiState.AuthRequired
                } else if (notifyCat == null) {
                    UiState.Empty("选择分类查看通知历史")
                } else {
                    // 真链（notifyList v3 POST query p+code）
                    when (val r = ProfileRepository.fetchNotifyList(token, 1, code = notifyCat!!.code)) {
                        is ProfileRepository.PrivateResult.Ok -> when {
                            r.value.isEmpty() -> UiState.Empty("暂无通知")
                            else -> {
                                notifyRows.clear(); notifyRows.addAll(r.value)
                                UiState.Data(io.github.deserthouse.sdgun.feature.messages.NotifyData(
                                    r.value.map { row ->
                                        io.github.deserthouse.sdgun.feature.messages.NotifyCategory(
                                            name = row.title,
                                            summary = row.content.ifBlank { row.time ?: "" },
                                            route = row.link ?: "",
                                        )
                                    }
                                ))
                            }
                        }
                        // Q4：token 失效→AuthRequired
                        ProfileRepository.PrivateResult.AuthExpired -> UiState.AuthRequired
                        ProfileRepository.PrivateResult.Failed ->
                            UiState.RetryableError("通知加载失败，可重试")
                    }
                }
            }
            // A4-6：本地投递验证通道（debug 专属——渠道创建/点击深链/去重全链实测；
            // release 只保留渠道注册，投递由真实事件触发[推送服务端=外部依赖不在范围]）
            if (io.github.deserthouse.sdgun.BuildConfig.DEBUG && notifyRows.isNotEmpty()) {
                androidx.compose.runtime.LaunchedEffect(notifyRows.size) {
                    val first = notifyRows.first()
                    io.github.deserthouse.sdgun.feature.notifications.LocalNotifier.post(
                        ctx, 1001,
                        first.title, first.content, first.link,
                    )
                }
            }
            io.github.deserthouse.sdgun.feature.messages.NotificationPage(
                state = notifyState,
                onBack = { navController.popBackStack() },
                onRetry = { notifyRetry++ },
                onOpenLink = { url -> openLink(url) },
                // X1-1：分类 chips（jadx ConversationFragment 实证 4 code）
                categories = ProfileRepository.NotifyCategoryCode.entries.map {
                    it.code to it.label
                },
                selectedCategory = notifyCat?.code,
                onCategorySelect = { code ->
                    notifyCat = code?.let { ProfileRepository.NotifyCategoryCode.fromCode(it) }
                },
            )
        }
        // ── N1/A2-3：他人主页（getUserInfo POST id= 官方契约复用）──
        composable("user/{uid}") { entry ->
            val uid = entry.arguments?.getString("uid")?.toLongOrNull() ?: 0L
            val userToken by prefs.apiToken.collectAsState()
            val userScope = rememberCoroutineScope()
            var userState by remember(uid) {
                mutableStateOf<UiState<ProfileRepository.UserProfile>>(UiState.InitialLoading)
            }
            var userRetry by remember(uid) { mutableIntStateOf(0) }
            val userFake by prefs.profileFake.collectAsState()
            // A-2 装机走查用（调试版合成模式，U3-b 同款，零账号风险）：本人资料的合成夹具扩展到他人主页——
            // 昵称带着用户编号，点楼主 / 点楼层作者到达的是不是两个不同的人，界面上看得出来
            val userSynthetic = BuildConfig.DEBUG && userFake == "data"
            // Q2：关注/取消关注（fansAdd GET user_id / removeRelation GET user_id+remove_his，
            // jadx UserHomeFragment.attentionToNet 同构；S03 相位纪律同款）
            var followState by remember(uid) { mutableStateOf(WriteUi()) }
            var followOverride by remember(uid) { mutableStateOf<Boolean?>(null) }
            var followVerify by remember(uid) { mutableStateOf(false) }
            var followVerifyAcked by remember(uid) { mutableStateOf(false) }
            LaunchedEffect(uid, userToken, userRetry, userSynthetic) {
                if (uid <= 0) { userState = UiState.RetryableError("无效用户"); return@LaunchedEffect }
                followOverride = null; followState = WriteUi()  // 重取资料=关注态回到响应口径
                userState = UiState.InitialLoading
                // WP3/A1104-S01：结果必须写回 userState（旧 when 丢弃=永久加载）；
                // 映射收敛 ProfileRepository.mapUserProfileResult（JVM 反例在案）
                userState = if (userSynthetic) {
                    UiState.Data(ProfileRepository.UserProfile(
                        userId = uid, name = "合成用户$uid", head = null,
                        groupName = "合成用户组", groupLevel = null, score = "0",
                        sex = null, sign = "合成模式：设置→开发者→合成个人数据",
                        hasPhone = false, isVip = 0,
                    ))
                } else {
                    ProfileRepository.mapUserProfileResult(ProfileRepository.fetchMyInfo(userToken, uid))
                }
            }
            fun doFollowToggle() {
                val t = userToken
                if (t.isBlank()) { navController.navigate("login"); return }
                if (followState.phase == WriteUiPhase.Pending) return
                if (followState.phase == WriteUiPhase.Verify && !followVerifyAcked) {
                    followVerify = true  // S03：显式核对动作，不自动当核对完成
                    return
                }
                followVerifyAcked = false  // 核对消费（再 Unknown 须再核对）
                val parsed = (userState as? UiState.Data<*>)?.value as? ProfileRepository.UserProfile
                val cur = followOverride ?: parsed?.relationStatus?.let { it == 1 } ?: return
                val cap = io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value
                followState = WriteUi(WriteUiPhase.Pending)
                userScope.launch {
                    val (kind, params) = if (cur) {
                        MutationKind.FOLLOW_REMOVE to mapOf("user_id" to "$uid", "remove_his" to "0")
                    } else {
                        MutationKind.FOLLOW_ADD to mapOf("user_id" to "$uid")
                    }
                    val st = MutationRunner.submit(
                        MutationRequest(kind, params, t), mutGateway, cap,
                        { c -> io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.isCurrent(c) },
                    )
                    when (st) {
                        is MutationState.Confirmed -> {
                            followOverride = !cur
                            followState = WriteUi(WriteUiPhase.Done)
                        }
                        is MutationState.Rejected ->
                            followState = WriteUi(WriteUiPhase.Failed, st.reason)
                        is MutationState.OutcomeUnknown -> {
                            // 不翻转本地态：现状未知保持显示，核对后按当前归属重发
                            followState = WriteUi(WriteUiPhase.Verify)
                            followVerify = true
                        }
                        else -> {}
                    }
                }
            }
            val followDisplay: Boolean? = followOverride ?: (userState as? UiState.Data<*>)?.let {
                (it.value as? ProfileRepository.UserProfile)?.relationStatus?.let { rs -> rs == 1 }
            }
            // A0-7：帖 / 粉丝 / 关注 计数（userHome v5，登录态才有；单独取，不挡资料本体）
            var userCounts by remember(uid) {
                mutableStateOf<ProfileRepository.UserCounts?>(null)
            }
            LaunchedEffect(uid, userToken, userRetry) {
                userCounts = ProfileRepository.fetchUserCounts(userToken, uid)
            }
            // 批 6 ④（审查报告 §四十三）：拉黑。名单登录之后第一次用到时取一次（合成会话读假服务记得的那一份，不碰真接口）；
            // 按钮登录了、不是本人、名单读到了才画；点了：出确认框 / 去黑名单页 / 待核对的对话框
            val userMutationFake by prefs.mutationFake.collectAsState()
            val userMyUid by prefs.apiUserId.collectAsState()
            val blockSynthetic = BuildConfig.DEBUG && (userFake == "data" || userMutationFake != "off")
            LaunchedEffect(uid, userToken, blockSynthetic) {
                if (userToken.isNotBlank() && uid > 0) blacklist.ensureLoaded(userToken, blockSynthetic)
            }
            var blockConfirm by remember(uid) { mutableStateOf(false) }
            var blockVerify by remember(uid) { mutableStateOf(false) }
            val userProfileNow = (userState as? UiState.Data<*>)?.value as? ProfileRepository.UserProfile
            val blockBlocked = blacklist.blocked(uid)
            val blockShown = io.github.deserthouse.sdgun.feature.profile.BlacklistLogic.showsButton(
                userToken.isNotBlank(), uid, userMyUid, blacklist.loaded,
            )
            fun doBlockTap() {
                when (io.github.deserthouse.sdgun.feature.profile.BlacklistLogic.tap(
                    blockBlocked == true, blacklist.write(uid),
                )) {
                    io.github.deserthouse.sdgun.feature.profile.BlacklistLogic.Tap.CONFIRM_ADD -> blockConfirm = true
                    io.github.deserthouse.sdgun.feature.profile.BlacklistLogic.Tap.OPEN_LIST ->
                        navController.navigate("blacklist")
                    io.github.deserthouse.sdgun.feature.profile.BlacklistLogic.Tap.VERIFY -> blockVerify = true
                    io.github.deserthouse.sdgun.feature.profile.BlacklistLogic.Tap.NONE -> {}
                }
            }
            // 拉黑的那一行带着这个人主页上的名字与头像：名单页画它
            fun doBlockAdd() {
                val p = userProfileNow ?: return
                blacklist.add(
                    ProfileRepository.PersonItem(uid, p.name, p.head, null), userToken, mutGateway,
                    rememberFake = joinFake(),
                )
            }
            io.github.deserthouse.sdgun.feature.profile.UserProfilePage(
                uid = uid,
                state = userState,
                counts = userCounts,
                // A0-6：游客 → 论坛网页的公开个人空间（内置网页容器）
                onOpenWebProfile = {
                    navController.navigate(
                        "h5/${Uri.encode("用户主页")}?url=" +
                            Uri.encode("https://bbs.sdgun.com.cn/space-uid-$uid.html?mobile=2"))
                },
                onBack = { navController.popBackStack() },
                onRetry = { userRetry++ },
                // WP3/A1104-S01：AuthRequired 相位的去登录动作
                onLogin = { navController.navigate("login") },
                // X2/A1104-F18：用户帖子行点击→原生帖页
                onOpenThread = { tid -> navController.navigate("thread/$tid/0") },
                apiToken = userToken,
                onOpenPeople = { kind -> navController.navigate("profile/people/${kind.name}?uid=$uid") },
                following = followDisplay,
                followState = followState,
                onFollowToggle = { doFollowToggle() },
                // 合成模式下「TA 的帖子」列两篇真实存在的老帖：点进去是原生帖页，返回两次回到原帖原楼层
                syntheticThreads = if (userSynthetic) listOf(
                    ProfileRepository.UserThreadRow(1505390L, "（合成）【2023】SDGun 社区引导入门总集引导帖", "0", "0", ""),
                    ProfileRepository.UserThreadRow(135639L, "（合成）带三张老图的帖子", "0", "0", ""),
                ) else null,
                block = if (blockShown) io.github.deserthouse.sdgun.feature.profile.BlockControl(
                    blocked = blockBlocked == true,
                    write = blacklist.write(uid),
                    onTap = { doBlockTap() },
                    notice = blacklist.noticeFor(uid),
                ) else null,
            )
            if (followVerify) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { followVerify = false },
                    title = { Text("结果待确认") },
                    text = { Text("上次关注请求超时，结果未知。请核对当前关注状态后重试。") },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            followVerify = false
                            followVerifyAcked = true
                            doFollowToggle()
                        }) { Text("已核对，重发") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            followVerify = false
                        }) { Text("取消") }
                    },
                )
            }
            // 批 6 ④：拉黑的确认框（官方那两句）与结果待确认的对话框（核对 = 重读名单，不重发）
            if (blockConfirm) {
                io.github.deserthouse.sdgun.feature.profile.BlockAddDialog(
                    onConfirm = { blockConfirm = false; doBlockAdd() },
                    onDismiss = { blockConfirm = false },
                )
            }
            if (blockVerify) {
                io.github.deserthouse.sdgun.feature.profile.BlockVerifyDialog(
                    blocked = blockBlocked == true,
                    onReread = { blockVerify = false; blacklist.load(userToken, blockSynthetic) },
                    onDismiss = { blockVerify = false },
                )
            }
        }
        // ── N1/A2-4：本地帖阅读历史（纯本机 SharedPreferences）。批 4R-c（R7-20）：读的是当前身份名下那一份（游客也进得来）──
        composable("profile/local_history") {
            val ctx = LocalContext.current
            val historyUid by prefs.apiUserId.collectAsState()
            var entries by remember(historyUid) {
                mutableStateOf(io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.load(ctx, historyUid))
            }
            // 批 V2（A8，审查报告 §三十四 34.3）：移除之后底部一条「已移除 · 撤销」（5 秒）；撤销把刚移除的那一条按原来的时间写回去
            var removed by remember(historyUid) { mutableStateOf<io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.Entry?>(null) }
            var undoTick by remember(historyUid) { androidx.compose.runtime.mutableIntStateOf(0) }
            io.github.deserthouse.sdgun.feature.profile.LocalHistoryPage(
                entries = entries,
                onBack = { navController.popBackStack() },
                onOpenThread = { tid -> navController.navigate("thread/$tid/0") },
                onRemove = { tid ->
                    removed = entries.firstOrNull { it.tid == tid }
                    io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.remove(ctx, historyUid, tid)
                    entries = io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.load(ctx, historyUid)
                    undoTick++
                },
                onUndoRemove = {
                    removed?.let { e ->
                        io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.restore(ctx, historyUid, e)
                        entries = io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.load(ctx, historyUid)
                    }
                    removed = null
                },
                undoTick = undoTick,
            )
        }
        // ── Q5（A1-10）：搜索原生页（圈子 allTopicSearch + 用户 userSearch；帖子=H5 桥接）──
        composable("search") {
            val searchToken by prefs.apiToken.collectAsState()
            // A-10：合成模式下用户搜索给合成结果（两个带头像地址、一个没有），只为上机核对头像显示
            val searchFake by prefs.profileFake.collectAsState()
            io.github.deserthouse.sdgun.feature.community.SearchPage(
                onBack = { navController.popBackStack() },
                onOpenUrl = { url -> openLink(url) },
                onOpenUser = { uid -> if (uid > 0) navController.navigate("user/$uid") },
                searchTopics = { kw ->
                    // 先按板块名在板块树里找（游客也行）——站方的圈子搜索对真实关键词都回 0 条，这个页签原来永远
                    // 「未找到相关圈子」（对照官方清单打勾，审查报告 §十七 D3）；站方的圈子结果接在后面，两边都取不到才算失败
                    val repo = io.github.deserthouse.sdgun.data.repository.BoardListRepository
                    val boards = repo.searchBoardsByName(
                        io.github.deserthouse.sdgun.data.repository.BoardRepository.fetchTreeCached(), kw,
                    ).map { (group, board) -> repo.boardSearchRow(group, board) }
                    val topics = repo.searchTopics(searchToken, kw)
                    if (topics == null && boards.isEmpty()) null else boards + topics.orEmpty()
                },
                searchUsers = { kw ->
                    if (BuildConfig.DEBUG && searchFake == "data") {
                        io.github.deserthouse.sdgun.feature.community.syntheticSearchUsers()
                    } else {
                        io.github.deserthouse.sdgun.data.repository.ProfileRepository
                            .searchUsers(searchToken, kw)
                    }
                },
            )
        }
        // ── U3-c（F23~27）：H5 服务（配置驱动）+ 容器 ──
        composable("services") {
            val ctx = LocalContext.current
            io.github.deserthouse.sdgun.feature.h5.ServicesPage(
                onBack = { navController.popBackStack() },
                onOpenEntry = { e ->
                    when (e.mode) {
                        // AR-01 域外分流：EXTERNAL 交系统浏览器，不进带桥 WebView
                        io.github.deserthouse.sdgun.feature.h5.H5Mode.EXTERNAL ->
                            ctx.startActivity(android.content.Intent(
                                android.content.Intent.ACTION_VIEW, android.net.Uri.parse(e.url)))
                        else -> navController.navigate(
                            "h5/${Uri.encode(e.title)}?url=${Uri.encode(e.url)}")
                    }
                },
            )
        }
        composable("h5/{title}?url={url}") { entry ->
            val title = entry.arguments?.getString("title") ?: "H5"
            val url = entry.arguments?.getString("url") ?: return@composable
            val ctx = LocalContext.current
            io.github.deserthouse.sdgun.feature.h5.H5Container(
                title = title,
                url = url,
                state = state,
                webView = webView,
                onBack = { navController.popBackStack() },
                onOpenExternal = { u ->
                    ctx.startActivity(android.content.Intent(
                        android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u)))
                },
            )
        }
        composable("news") {
            val context = LocalContext.current
            NewsScreen(
                onBack = { navController.popBackStack() },
                onOpenThread = { tid, pid ->
                    navController.navigate(
                        "thread/$tid/0" + (pid?.let { "?pid=$it" } ?: "")) {
                        launchSingleTop = true
                    }
                },
                onOpenLink = { url ->
                    navController.popBackStack()
                    // AR-01：资讯详情与其他 loadUrl 入口同一分流——bbs 域内壳内浏览，
                    // 域外（mag1 等）交系统浏览器，不进带桥的 WebView
                    when (UrlRules.classify(url)) {
                        is UrlRules.Verdict.Internal ->
                            webView.loadUrl(UrlRules.normalizeInternal(url))
                        else -> state.externalLink = url
                    }
                },
            )
        }
        // ── 兼容壳（A70-01 保留分支）：WebView 域内深链/资讯卡链接落点；不在 tab 模型内 ──
        composable("home") {
            HomeScreen(
                prefs = prefs,
                state = state,
                webView = webView,
                onOpenNews = { navController.navigate("news") },
                onNavigateTab = { navigateTab(it) },
            )
        }
        composable("settings") {
            SettingsScreen(
                prefs = prefs,
                onBack = { navController.popBackStack() },
                // A-04：清除完成（回调）才反馈成功、才回首页——避免带着未删完的
                // Cookie 发出首页请求（服务器可能按登录态响应，观感"清了又登回"）
                onClearLoginState = { onDone ->
                    CookieManager.getInstance().removeAllCookies { _ ->
                        runCatching {
                            CookieManager.getInstance().flush()
                            webView.loadUrl(UrlRules.HOME)
                        }
                        onDone()
                    }
                },
                onTab = { i ->
                    navController.popBackStack()
                    navigateTab(i)
                },
                // 批 A2 / A-13：清缓存的第一步在主线程让网页组件自己清 HTTP 缓存；其余步骤设置页自己做
                onClearWebViewCache = { webView.clearCache(true) },
                onOpenSecurity = { navController.navigate("security") },
                onOpenAbout = { navController.navigate("about") },
                // 批 V2 T0：设计样本页只有调试包有（路由也只在调试包注册）
                onOpenSample = if (BuildConfig.DEBUG) ({ navController.navigate("sample") }) else null,
                // 批 4R-b（F10）：底栏 / 侧轨与根页同一份未读状态
                unreadCount = unreadCount,
                unreadDot = unreadDot,
            )
        }
        // 批 V2 T0（审查报告 §三十四 34.7）：设计样本页——只有调试包注册这一条路由；假数据、不出网，
        // 界面改完的读图验收只读这一页和合成数据的截图
        if (BuildConfig.DEBUG) {
            composable("sample") {
                TabShell(
                    activeIdx = 3,
                    onTab = { i ->
                        navController.popBackStack()
                        navigateTab(i)
                    },
                    title = "设计样本",
                    onBack = { navController.popBackStack() },
                ) {
                    io.github.deserthouse.sdgun.feature.debug.SamplePage(Modifier.fillMaxSize())
                }
            }
        }
        composable("about") {
            io.github.deserthouse.sdgun.feature.settings.AboutPage(
                onBack = { navController.popBackStack() },
                versionName = io.github.deserthouse.sdgun.BuildConfig.VERSION_NAME ?: "?",
                versionCode = io.github.deserthouse.sdgun.BuildConfig.VERSION_CODE,
            )
        }
        composable("security") {
            val secToken by prefs.apiToken.collectAsState()
            val secUserId by prefs.apiUserId.collectAsState()
            // 调试包的假服务（零触网）：「写操作假服务」或「合成个人数据」任一打开就走它，装机走查失败弹回用
            val secMutationFake by prefs.mutationFake.collectAsState()
            val secProfileFake by prefs.profileFake.collectAsState()
            val secFake =
                secFakeService?.takeIf { secMutationFake != "off" || secProfileFake != "off" }
            // 批 6 ②（审查报告 §四十二）：修改密码面板开没开、它的状态所有者（跟着一次打开；关掉就丢）
            val secScope = rememberCoroutineScope()
            var pwdOpen by remember { mutableStateOf(false) }
            var pwdOwner by remember {
                mutableStateOf<io.github.deserthouse.sdgun.feature.account.PasswordOwner?>(null)
            }
            fun openPassword() {
                val owner = io.github.deserthouse.sdgun.feature.account.PasswordOwner(
                    scope = secScope,
                    send = { req ->
                        val cap = io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.value
                        io.github.deserthouse.sdgun.core.mutation.MutationRunner.submit(
                            req, mutGateway, cap,
                            { c -> io.github.deserthouse.sdgun.core.session.SessionManager.store.epoch.isCurrent(c) },
                        )
                    },
                    encrypt = { io.github.deserthouse.sdgun.core.network.SdApi.encryptPassword(it) },
                )
                pwdOwner = owner
                pwdOpen = true
                // 手机号：假服务 / 合成数据下给一个明显是假的；真账号取用户资料里的（getUserInfo 的 phone）
                owner.load {
                    if (secFake != null) "13800001234"
                    else when (val r = io.github.deserthouse.sdgun.data.repository.ProfileRepository
                        .fetchMyInfo(secToken, secUserId)) {
                        is io.github.deserthouse.sdgun.data.repository.ProfileRepository.PrivateResult.Ok -> r.value.phone
                        else -> null
                    }
                }
            }
            io.github.deserthouse.sdgun.feature.account.SecurityPage(
                onBack = { navController.popBackStack() },
                token = secToken,
                setPrivacy = { type, privacy ->
                    secFake?.setPrivacy(type, privacy)
                        ?: io.github.deserthouse.sdgun.data.repository.ProfileRepository
                            .setPrivacy(secToken, type, privacy)
                },
                setHomeVisible = { type ->
                    secFake?.setHomeVisible(type)
                        ?: io.github.deserthouse.sdgun.data.repository.ProfileRepository
                            .setHomeVisible(secToken, type)
                },
                // 当前的设置和官方 App 同一个来源：取用户资料那份返回里的 hide_active / hide_distance / privacy
                // （2026-12-10，独立复审 R7-04 / R8-02：此前三个开关的初值是写死的）
                loadSettings = {
                    val fake = secFake
                    if (fake != null) {
                        fake.load()
                    } else {
                        when (val r = io.github.deserthouse.sdgun.data.repository.ProfileRepository
                            .fetchMyInfo(secToken, secUserId)) {
                            is io.github.deserthouse.sdgun.data.repository.ProfileRepository.PrivateResult.Ok ->
                                io.github.deserthouse.sdgun.feature.account.PrivacySettings(
                                    r.value.hideActive, r.value.hideDistance, r.value.homePrivacy,
                                )
                            else -> null
                        }
                    }
                },
                // 批 6 ②（审查报告 §四十二）：修改密码。状态所有者跟着面板的一次打开（关掉再开从头来）；
                // 发请求经导航图级的网关（假服务模式走假服务），新密码用 SdApi.encryptPassword 加密（与登录同一套）
                onOpenPassword = { openPassword() },
                // 批 6 ④（审查报告 §四十三）：黑名单的入口（官方从隐私设置进——安卓的隐私设置就在这一页）
                onOpenBlacklist = { navController.navigate("blacklist") },
            )
            if (pwdOpen) {
                pwdOwner?.let { owner ->
                    io.github.deserthouse.sdgun.feature.account.PasswordChangeSheet(
                        owner = owner,
                        token = secToken,
                        onDismiss = { pwdOpen = false; pwdOwner = null },
                        // 改成了（官方：改完即登出）、「结果未知」下点了「去重新登录」：登出、回「我的」页。
                        // 回「我的」用弹栈不用 navigateTab：底栏那一套会按页签恢复上次的栈（我的 → 设置 → 安全与隐私），
                        // 人又被放回这一页（2027-01-02 上机 av31 C9 抓到）；这一页不在「我的」的栈上时才退回 navigateTab
                        onDone = {
                            pwdOpen = false; pwdOwner = null; signOut()
                            if (!navController.popBackStack("profile", inclusive = false)) navigateTab(3)
                        },
                    )
                }
            }
        }
        // ── 批 6 ④（审查报告 §四十三）：黑名单页。每次进来重取一次（名单短），「待核对」的核对也走它；写经导航图级的网关 ──
        composable("blacklist") {
            val blToken by prefs.apiToken.collectAsState()
            val blProfileFake by prefs.profileFake.collectAsState()
            val blMutationFake by prefs.mutationFake.collectAsState()
            // 合成会话（合成个人数据或写操作假服务任一打开）下名单读假服务记得的那一份，不碰真接口
            val blSynthetic = BuildConfig.DEBUG && (blProfileFake == "data" || blMutationFake != "off")
            fun blReload() {
                if (blToken.isNotBlank()) blacklist.load(blToken, synthetic = blSynthetic)
            }
            LaunchedEffect(blToken, blProfileFake, blMutationFake) { blReload() }
            /** 解除的确认框开着的是哪一行；待核对的对话框开着的是哪一位 */
            var blRemove by remember { mutableStateOf<ProfileRepository.PersonItem?>(null) }
            var blVerify by remember { mutableStateOf<Long?>(null) }
            io.github.deserthouse.sdgun.feature.profile.BlacklistPage(
                rows = blacklist.rows(),
                writeOf = { blacklist.write(it) },
                loading = blacklist.loading,
                failed = blacklist.failed,
                loaded = blacklist.loaded,
                loggedIn = blToken.isNotBlank(),
                notice = blacklist.removalNotice(),
                onBack = { navController.popBackStack() },
                onRetry = { blReload() },
                onLogin = { navController.navigate("login") },
                onOpenUser = { id -> navController.navigate("user/$id") },
                onRemove = { row ->
                    when (io.github.deserthouse.sdgun.feature.profile.BlacklistLogic.rowTap(blacklist.write(row.userId))) {
                        io.github.deserthouse.sdgun.feature.profile.BlacklistLogic.RowTap.CONFIRM_REMOVE -> blRemove = row
                        io.github.deserthouse.sdgun.feature.profile.BlacklistLogic.RowTap.VERIFY -> blVerify = row.userId
                        io.github.deserthouse.sdgun.feature.profile.BlacklistLogic.RowTap.NONE -> {}
                    }
                },
            )
            blRemove?.let { row ->
                io.github.deserthouse.sdgun.feature.profile.BlockRemoveDialog(
                    onConfirm = {
                        blRemove = null
                        blacklist.remove(row.userId, blToken, mutGateway, rememberFake = joinFake())
                    },
                    onDismiss = { blRemove = null },
                )
            }
            blVerify?.let { id ->
                io.github.deserthouse.sdgun.feature.profile.BlockVerifyDialog(
                    blocked = blacklist.blocked(id) == true,
                    onReread = { blVerify = null; blReload() },
                    onDismiss = { blVerify = null },
                )
            }
        }
        composable("login") {
            LoginScreen(
                prefs = prefs,
                onBack = { navController.popBackStack() },
                // 登录成功回到来的那一页（2026-12-10，独立复审 R7-05 / R8-05）。原来写的是 popBackStack("home") 再进账号页：
                // 栈上多半没有 home，这句什么都不弹，登录页留在栈里——从账号页按返回会落回登录表单；发帖面板里点「登录后发布」
                // 的人也回不到原来那一页，面板上写着「当前输入已自动保存」的内容登完就找不到了。
                // 游客写的草稿在登录成功的那一下转给新账号（LoginScreen 里，回到这一页之前）。原来的「我的账号」页
                // （只剩一个退出登录）随之撤掉，退出登录在「我的」页
                onLoggedIn = { navController.popBackStack() },
            )
        }
    }
    // 网页的两个浮层（外链对话框、图片查看器）在根部画，全应用只画这一份：状态从哪个页面置位（兼容壳、H5 容器、
    // 资讯页的站外链接），对话框就当场出来。2026-12-10 之前只有兼容壳画，别的页面置了位没人画，要等下次进兼容壳才冒出来
    // （独立复审 R2-02 / R2-04 / R7-22）。见 feature.h5.WebOverlayHosts
    io.github.deserthouse.sdgun.feature.h5.WebOverlayHosts(state)
}

/** 一级 tab 壳（A70-01）：底栏唯一挂载点——四个根路由共用；detail/兼容页不挂底栏，
 *  保证任何时刻底栏可见时恰好一个选中项（A70-02）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TabShell(
    activeIdx: Int,
    onTab: (Int) -> Unit,
    onSearch: () -> Unit = {},
    // A-09：「消息」上的未读（底栏 / 宽屏侧栏同一份）
    unreadCount: Int = 0,
    unreadDot: Boolean = false,
    // A28-03 单一壳契约：顶栏只此一层——页级标题/动作经此槽传入，
    // 页内 Scaffold 一律不再持有 TopAppBar（双顶栏曾在此叠出）
    title: String = "SDGun",
    /** 返回钮（二级页也用这个壳时给；批 4R-b，F10：设置页改用同一份导航状态） */
    onBack: (() -> Unit)? = null,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    // U4 补真实现（A-R3）：宽屏三档——≥600dp 底栏换 NavigationRail（U2 声明兑现）
    val tier = io.github.deserthouse.sdgun.core.designsystem.widthTier(
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp)
    if (tier == io.github.deserthouse.sdgun.core.designsystem.NavTier.COMPACT) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.surface,
            topBar = {
                // R4：原生导航搜索入口——落兼容壳搜索页（mag1 无帖子搜索 API，搜索永久岛）
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                        }
                    },
                    actions = {
                        actions()
                        IconButton(onClick = onSearch) {
                            Icon(Icons.Filled.Search, contentDescription = "搜索")
                        }
                    },
                )
            },
            bottomBar = {
                AppBottomBar(activeIdx = activeIdx, onTab = onTab,
                    unreadCount = unreadCount, unreadDot = unreadDot)
            },
        ) { padding ->
            // R0-4（A31-S08）单一 inset 所有者：TabShell 顶栏是根页唯一 topBar，
            // content 消费完整 padding（旧只消费 bottom=根页首行被顶栏盖，审查实锤）。
            // 详情页不经 TabShell，自带完整壳不受影响。
            Box(Modifier.fillMaxSize().padding(padding)) { content() }
        }
    } else {
        Row(Modifier.fillMaxSize()) {
            io.github.deserthouse.sdgun.core.designsystem.AppSideRail(
                activeIdx = activeIdx, onTab = onTab,
                unreadCount = unreadCount, unreadDot = unreadDot)
            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.surface,
                topBar = {
                    TopAppBar(
                        title = { Text(title) },
                        navigationIcon = {
                            if (onBack != null) {
                                IconButton(onClick = onBack) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                                }
                            }
                        },
                        actions = {
                            actions()
                            IconButton(onClick = onSearch) {
                                Icon(Icons.Filled.Search, contentDescription = "搜索")
                            }
                        },
                    )
                },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) { content() }  // R0-4 同 compact
            }
        }
    }

}

/**
 * A3-2/A1104-F20：MessageRow 列表→ChatBubble（uid 对比方向判定；
 * 合成/旧缓存 uid=0→对方）
 */
fun convBubbles(
    rows: List<ProfileRepository.MessageRow>,
    myUid: Long,
): io.github.deserthouse.sdgun.feature.messages.ConversationData =
    io.github.deserthouse.sdgun.feature.messages.ConversationData(
        rows.map { row ->
            io.github.deserthouse.sdgun.feature.messages.ChatBubble(
                text = row.content,
                time = row.timeText ?: "",
                me = row.uid > 0 && row.uid == myUid,
                id = row.mid,
            )
        }
    )
