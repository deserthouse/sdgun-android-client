package io.github.deserthouse.sdgun.feature.h5

import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import android.view.ViewGroup
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import io.github.deserthouse.sdgun.core.designsystem.ErrorOverlay
import io.github.deserthouse.sdgun.web.UrlRules
import io.github.deserthouse.sdgun.web.WebState

/**
 * U3-c（F23~27）：H5 容器 + 服务入口（配置驱动）。
 * URL 契约 2026-10-25 经代理实采（状态码 200 只说明地址通，不说明页面对——见下面签到那条的教训）；
 * 商城=官方外链 mall（域外→系统浏览器，AR-01 域外不进带桥 WebView）；
 * 发现/附近=官方原生功能，原生实现前诚实占位不开放。
 * 「注册账号」「找回密码」两行 2026-12-10 撤掉：那两个地址是死路（手机版、电脑版都只回「未定义操作」，
 * register0526 只写「请下载APP后注册」），官方在 App 里办。登录页留一句说明。
 */

enum class H5Mode { BRIDGED, EXTERNAL, PLACEHOLDER }

data class H5Entry(
    val title: String,
    val subtitle: String,
    val url: String,
    val mode: H5Mode,
)

object H5Catalog {
    const val BASE = "https://bbs.sdgun.com.cn/"

    /** 调试包里那一行的标题：上机核「外站地址不进应用内的网页组件」用（2026-12-12，独立复审 R7-14） */
    const val DEBUG_EXTERNAL_TITLE = "（调试）外站地址进容器"

    val entries: List<H5Entry> = buildList {
        add(
            H5Entry("论坛导读", "站方触屏版首页", "${BASE}forum.php?forumlist=1&mobile=2", H5Mode.BRIDGED),
        )
        // 签到行撤回（2026-10-25 装机实拍反例）：dsu_paulsign 插件不存在于本站
        // （HTTP 200 实为 Discuz"插件不存在"错误页——状态码探测≠内容在）；
        // mag1 原生签到端点未在静态编目（clockIncommentDel 为其删评论），真实签到=待测绘
        add(H5Entry("商城", "官方外链商城，系统浏览器打开", "https://vmall.hhg365.cn/", H5Mode.EXTERNAL))
        add(H5Entry("发现", "官方原生功能——原生实现前不开放", "", H5Mode.PLACEHOLDER))
        add(H5Entry("附近", "需定位权限——原生实现前不开放", "", H5Mode.PLACEHOLDER))
        // 只在调试包：地址里带着站方的域名、主机是外站（用源码里本来就写着的那一个外站主机——说明页的那条一致性检查
        // 要求源码里的主机逐个写在说明里，这里不新增主机名）。2.6.2 会把它在应用内的网页组件里打开；现在容器把它挡回去、
        // 当外链显示地址（h5AllowedHere）。正式包没有这一行，所以也从不去连它
        if (io.github.deserthouse.sdgun.BuildConfig.DEBUG) {
            add(
                H5Entry(
                    DEBUG_EXTERNAL_TITLE, "上机检查用：应被挡回、显示地址",
                    "https://vmall.hhg365.cn/page?ref=sdgun.net", H5Mode.BRIDGED,
                ),
            )
        }
    }
}

/** 服务列表页（配置驱动；EXTERNAL 标注外开、PLACEHOLDER 禁用行） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServicesPage(
    onBack: () -> Unit,
    onOpenEntry: (H5Entry) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("社区服务") },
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
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            items(H5Catalog.entries, key = { it.title }) { e ->
                val open = e.mode != H5Mode.PLACEHOLDER
                ListItem(
                    headlineContent = {
                        Text(
                            e.title,
                            color = if (open) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    supportingContent = { Text(e.subtitle) },
                    // 批 V1-b（审查报告 §二十八.4 第 7 条）：三类各有一个结尾图标——应用内打开是「进入」、系统浏览器打开是「外开」、
                    // 没开放是「锁」。原来只靠字淡一点和说明文字区分（[entryTrailing]）
                    trailingContent = {
                        val tail = entryTail(e.mode)
                        Icon(
                            when (tail) {
                                EntryTail.ENTER -> Icons.AutoMirrored.Filled.ArrowRight
                                EntryTail.EXTERNAL -> Icons.AutoMirrored.Filled.OpenInNew
                                EntryTail.LOCKED -> Icons.Outlined.Lock
                            },
                            contentDescription = tail.label,
                            tint = if (open) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = open) { onOpenEntry(e) },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

/** 服务目录里一行的结尾是哪一种（图标与读屏说明见 [EntryTail.label]）。纯函数，JVM 可测 */
internal enum class EntryTail(val label: String) { ENTER("在应用内打开"), EXTERNAL("用系统浏览器打开"), LOCKED("还没开放") }

internal fun entryTail(mode: H5Mode): EntryTail = when (mode) {
    H5Mode.BRIDGED -> EntryTail.ENTER
    H5Mode.EXTERNAL -> EntryTail.EXTERNAL
    H5Mode.PLACEHOLDER -> EntryTail.LOCKED
}

/**
 * H5 容器能不能接这个地址（纯函数，JVM 可测；2026-12-12，独立复审 R7-14）：只有站方自己的主机才在应用内的网页组件里打开
 * （它带着论坛 Cookie）。别的地址交给外链对话框——显示地址，确认之后才交给系统——这一页退回去。
 * 资讯卡片的链接在解析时已经按主机分过流（NewsRepository.parseItem），这里是第二道：`h5/…?url=` 这条路由还有别的来处。
 */
internal fun h5AllowedHere(url: String): Boolean = UrlRules.isSiteHost(url)

/**
 * H5 容器：共享 WebView 重挂（HomeScreen 同模式）+ 原生顶栏（返回/刷新/外部打开）
 * + 失败覆盖层重试。进入即 loadUrl；swipe 下拉刷新。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun H5Container(
    title: String,
    url: String,
    state: WebState,
    webView: android.webkit.WebView,
    onBack: () -> Unit,
    onOpenExternal: (String) -> Unit,
) {
    if (!h5AllowedHere(url)) {
        // 不在应用内的网页组件里加载这个地址：退回去，再把它当外链显示出来
        androidx.compose.runtime.LaunchedEffect(url) {
            onBack()
            state.externalLink = url
        }
        return
    }
    val primaryArgb = MaterialTheme.colorScheme.primary.toArgb()
    // 网页里的图片点了开查看器、站外链接点了弹对话框——浮层在根部画（AppRoot 里的 WebOverlayHosts），
    // 这个容器和兼容壳一样置位即出；离开时清掉
    ClearWebOverlaysOnExit(state)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { webView.loadUrl(url) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                    }
                    IconButton(onClick = { onOpenExternal(url) }) {
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "系统浏览器打开",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            // 批 F：webView 是键——渲染进程退出之后 Activity 换了实例（WebState.webView），这里跟着换一个新的挂载
            androidx.compose.runtime.key(webView) {
            AndroidView(
                factory = { ctx ->
                    SwipeRefreshLayout(ctx).apply {
                        (webView.parent as? ViewGroup)?.removeView(webView)
                        addView(
                            webView,
                            ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            ),
                        )
                        setColorSchemeColors(primaryArgb)
                        setOnRefreshListener { webView.reload() }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            }
            LaunchedEffect(url) { webView.loadUrl(url) }
            state.loadError?.let { err ->
                ErrorOverlay(
                    err = err,
                    raw = state.loadErrorRaw,
                    onRetry = { webView.loadUrl(url) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
