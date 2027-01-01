package io.github.deserthouse.sdgun.feature.community
import android.view.ViewGroup
import io.github.deserthouse.sdgun.core.designsystem.prettyTitle
import io.github.deserthouse.sdgun.core.designsystem.ErrorOverlay
import io.github.deserthouse.sdgun.core.designsystem.AppBottomBar
import io.github.deserthouse.sdgun.data.repository.AppPrefs
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import io.github.deserthouse.sdgun.web.UrlRules
import io.github.deserthouse.sdgun.web.WebState

/** 剥掉 Discuz 标题的模板长尾，只留页面主体（含 "-  手机版" 双空格变体，见 PrettyTitleTest） */

/** 底栏选中态由当前 URL 反推（页内导航也能正确高亮；消息/我的之外一律视为首页）。
 *  登录页（member.php）无 tab URL 特征——未登录进消息/我的都会 302 到那里，
 *  此时按用户最近点击的 tab 高亮（F6，intendedTab 在点 tab 时更新）。
 *  AV-06a：个人中心族子页（收藏/我的主题/提醒/资料，home.php?mod=space&do=*）
 *  从"我的"进入后仍归属"我的"，不再回落首页高亮。 */
internal fun activeTab(currentUrl: String, intendedTab: Int = 0): Int = when {
    currentUrl.contains("do=pm") -> 1
    currentUrl.contains("mycenter=1") -> 2
    currentUrl.contains("mod=space") -> 2
    currentUrl.contains("member.php") -> if (intendedTab in 0..2) intendedTab else 0
    else -> 0
}

/**
 * 批 V1-b（审查报告 §二十八.4 第 7 条）：兼容壳顶栏的标题。原来写网页自己的标题（「损耗员 的资料」「卫星区」），和页面里
 * 那一行重复；现在只标这一页是哪一类 +「· 网页」。认不出页面类型的（站方的杂项页）照旧用网页标题；标题也没有就写「SDGun 社区」。
 * 纯函数，JVM 可测
 */
internal fun webShellTitle(url: String, pageTitle: String): String {
    val u = url.substringBefore('#')
    if (u.endsWith("sdgun.com.cn/")) return "SDGun 社区"       // 站点根地址（门户首页）：照旧写社区名
    val kind = when {
        u.contains("mod=viewthread") -> "帖子"
        u.contains("mod=forumdisplay") -> "板块"
        u.contains("mod=space") && u.contains("do=pm") -> "私信"
        u.contains("mod=space") && Regex("[?&]uid=\\d+").containsMatchIn(u) -> "用户主页"
        u.contains("mod=space") -> "个人中心"
        // 导读是 mod=guide；forumlist=1 强制显示的是板块列表（论坛首页）——第一版包上机时把它写成了「论坛导读」，读图才看出来
        u.contains("mod=guide") -> "论坛导读"
        u.contains("search.php") || u.contains("mod=forumsearch") -> "搜索"
        u.contains("member.php") -> "登录"
        u.contains("portal.php") -> "门户"
        u.contains("forumlist=1") || u.contains("mod=index") || (u.contains("forum.php") && !u.contains("mod=")) -> "论坛首页"
        else -> return prettyTitle(pageTitle).ifBlank { "SDGun 社区" }
    }
    return "$kind · 网页"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    prefs: AppPrefs,
    state: WebState,
    webView: WebView,
    onOpenNews: () -> Unit,
    onNavigateTab: (Int) -> Unit,
) {
    val context = LocalContext.current
    val primaryArgb = MaterialTheme.colorScheme.primary.toArgb()

    // 返回手势：事件到来时实时读历史——Discuz 触屏版的 AJAX/pushState 导航
    // 不触发 onPageFinished，任何基于加载回调的 canGoBack 缓存都会过期
    BackHandler {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            (context as? android.app.Activity)?.moveTaskToBack(true)
        }
    }

    // 外链对话框和图片查看器在根部画（AppRoot 里挂的 feature.h5.WebOverlayHosts）；离开这里时把它们清掉
    io.github.deserthouse.sdgun.feature.h5.ClearWebOverlaysOnExit(state)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            webShellTitle(state.currentUrl, state.title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    actions = {
                        IconButton(onClick = onOpenNews) {
                            Icon(Icons.Filled.Article, contentDescription = "资讯")
                        }
                        IconButton(onClick = { webView.loadUrl(UrlRules.SEARCH) }) {
                            Icon(Icons.Filled.Search, contentDescription = "搜索")
                        }
                        IconButton(onClick = { webView.reload() }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                )
                AnimatedVisibility(
                    visible = state.progress < 1f,
                    enter = io.github.deserthouse.sdgun.core.designsystem.sdStateEnter(), exit = io.github.deserthouse.sdgun.core.designsystem.sdStateExit(),
                ) {
                    LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        bottomBar = {
            Column {
                if (state.currentUrl.contains("mod=viewthread")) {
                    // AF-07：分享方式选择——帖子页且有 tid 时提供 H5 链接（手机浏览器可开）
                    var shareOpen by remember { mutableStateOf(false) }
                    if (shareOpen) {
                        ShareSheet(
                            forumUrl = state.currentUrl,
                            h5Url = UrlRules.threadH5Url(state.currentUrl),
                            onDismiss = { shareOpen = false },
                            onShare = { url ->
                                shareOpen = false
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, url)
                                    putExtra(Intent.EXTRA_TITLE, prettyTitle(state.title))
                                }
                                context.startActivity(Intent.createChooser(send, "分享帖子"))
                            },
                        )
                    }
                    ThreadActionsRow(
                        onShare = {
                            if (UrlRules.threadH5Url(state.currentUrl) != null) {
                                shareOpen = true
                            } else {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, state.currentUrl)
                                    putExtra(Intent.EXTRA_TITLE, prettyTitle(state.title))
                                }
                                context.startActivity(Intent.createChooser(send, "分享帖子"))
                            }
                        },
                        onTop = {
                            webView.evaluateJavascript(
                                "window.scrollTo({top:0,behavior:'smooth'})", null,
                            )
                        },
                    )
                }
                AppBottomBar(
                    // A70-02：兼容 WebView 页不在 tab 模型内，不反推全局选中（-1=无选中）；
                    // 网页 URL 只描述本页内部状态，全局 tab 由导航 route 推导
                    activeIdx = -1,
                    onTab = onNavigateTab,
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                // 键盘修复：edge-to-edge 下 adjustResize 失效（API 30+），必须自行消费 IME insets，
                // 否则键盘盖住 WebView 底部的回复框/登录表单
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

            state.loadError?.let { err ->
                ErrorOverlay(
                    err = err,
                    raw = state.loadErrorRaw,
                    onRetry = { webView.reload() },
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
    }
}


/** 帖子页原生操作行：分享 / 回顶（纯客户端功能；点赞收藏仍走页面内真实链接） */
@Composable
private fun ThreadActionsRow(
    onShare: () -> Unit,
    onTop: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        TextButton(onClick = onShare) {
            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("分享")
        }
        TextButton(onClick = onTop) {
            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("回顶")
        }
    }
}


/** 分享方式选择（AF-07）：论坛链接与 H5 链接（手机浏览器可打开）二选一。
 *  C11：图标行语义（M3 列表项形态），触达目标=整行。 */
@Composable
private fun ShareSheet(forumUrl: String, h5Url: String?, onDismiss: () -> Unit, onShare: (String) -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = {},
        title = { Text("分享帖子") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onDismiss(); onShare(forumUrl) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Article, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("论坛链接")
                }
                if (h5Url != null) {
                    TextButton(onClick = { onDismiss(); onShare(h5Url) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Language, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            // A-9（AD10）：「H5」是技术用语，改说「网页链接」
                            Text("网页链接（手机浏览器可打开）")
                            Text(
                                "适合分享到手机；电脑浏览器可能打不开",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
    )
}
