package io.github.deserthouse.sdgun.core.designsystem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

private data class TabSpec(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

/** 一级导航固定四项（A70-02：设置不进底栏——设置属于"我的"，入口在个人中心工具栏） */
private val TABS = listOf(
    TabSpec("聚焦", Icons.Filled.Article, Icons.Outlined.Article),
    TabSpec("社区", Icons.Filled.Forum, Icons.Outlined.Forum),
    TabSpec("消息", Icons.Filled.Chat, Icons.Outlined.Chat),
    TabSpec("我的", Icons.Filled.Person, Icons.Outlined.Person),
)

/** 底栏上「消息」这一项的位置（[TABS] 里的下标）——未读角标只挂在它上面 */
const val MESSAGES_TAB = 2

/** 底栏（A70-02 单一选中源）：activeIdx 由导航当前 route 推导，
 *  -1=无选中（兼容 WebView 页等不在 tab 模型内的目的地）；
 *  设置页传 3（设置属于"我的"），保证任意时刻恰好一个选中项。 */
@Composable
fun AppBottomBar(
    activeIdx: Int,
    onTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** A-09：「消息」上的未读数；0 = 没有未读通知（或不知道） */
    unreadCount: Int = 0,
    /** A-09：有未读私信时「消息」图标上的红点（官方的做法：通知计数字、私信点红点） */
    unreadDot: Boolean = false,
) {
    NavigationBar(modifier = modifier) {
        TABS.forEachIndexed { i, tab ->
            NavigationBarItem(
                selected = activeIdx == i,
                onClick = { onTab(i) },
                icon = {
                    TabIcon(
                        selected = activeIdx == i, tab = tab,
                        count = if (i == MESSAGES_TAB) unreadCount else 0,
                        dot = i == MESSAGES_TAB && unreadDot,
                    )
                },
                label = { Text(tab.label) },
            )
        }
    }
}

/** tab 图标；「消息」那一项按需套角标（数字 > 99 写 99+；没有数字但有未读私信时是一个红点） */
@Composable
private fun TabIcon(selected: Boolean, tab: TabSpec, count: Int, dot: Boolean) {
    val icon = @Composable {
        Icon(
            if (selected) tab.selectedIcon else tab.unselectedIcon,
            contentDescription = tab.label,
        )
    }
    val text = io.github.deserthouse.sdgun.feature.messages.badgeText(count)
    when {
        text.isNotEmpty() -> androidx.compose.material3.BadgedBox(
            badge = {
                androidx.compose.material3.Badge(
                    // 无障碍说明「未读消息 5」；上机脚本靠它核角标上的数
                    modifier = Modifier.semantics {
                        this.contentDescription = "未读消息 $text"
                    },
                ) { Text(text) }
            },
        ) { icon() }
        dot -> androidx.compose.material3.BadgedBox(
            badge = {
                androidx.compose.material3.Badge(
                    modifier = Modifier.semantics {
                        this.contentDescription = "未读消息"
                    },
                )
            },
        ) { icon() }
        else -> icon()
    }
}

// ── U4 补真实现（A-R3 主片）：宽屏三档 ─────────────────────────────
// v1.11.0 曾以纯声明发布本功能（提交仅版本号、零代码——2026-10-28 U4 实测揭穿，
// 勘误随 v2.0.0 披露）。以下为真实实现，档位边界锁定于 WidthTierTest。

/** 宽度档位（A-R3 任务卡边界：<600 底栏 / 600~839 rail / ≥840 rail+内容约束） */
enum class NavTier { COMPACT, MEDIUM, EXPANDED }

fun widthTier(screenWidthDp: Int): NavTier = when {
    screenWidthDp >= 840 -> NavTier.EXPANDED
    screenWidthDp >= 600 -> NavTier.MEDIUM
    else -> NavTier.COMPACT
}

/** 宽档侧栏（替代底栏）：与 AppBottomBar 同源 TABS/选中语义；「消息」的未读角标同款 */
@Composable
fun AppSideRail(
    activeIdx: Int,
    onTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
    unreadCount: Int = 0,
    unreadDot: Boolean = false,
) {
    androidx.compose.material3.NavigationRail(modifier = modifier) {
        TABS.forEachIndexed { i, tab ->
            androidx.compose.material3.NavigationRailItem(
                selected = activeIdx == i,
                onClick = { onTab(i) },
                icon = {
                    TabIcon(
                        selected = activeIdx == i, tab = tab,
                        count = if (i == MESSAGES_TAB) unreadCount else 0,
                        dot = i == MESSAGES_TAB && unreadDot,
                    )
                },
                label = { Text(tab.label) },
            )
        }
    }
}
