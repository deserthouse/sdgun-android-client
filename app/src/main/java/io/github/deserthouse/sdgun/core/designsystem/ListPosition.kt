package io.github.deserthouse.sdgun.core.designsystem

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable

/**
 * 首页被整个换掉之后，列表原来停在第 0 项上就从新的第一项看（2026-12-09，批 A2 收尾读证据截图时发现）。
 *
 * Compose 的列表按「原来第一项的编号」认位置：刷新成功、重新进页面、换排序之后，原来那一项还停在顶上，
 * 新顺序里排到它前面的项被顶到屏幕上面看不见，只露出一条边——按最后回复排的板块上下拉一次刷新就是这样，
 * 刚刷出来的那几行反而看不见。
 *
 * [pageKey] 每换一次首页变一次（追加下一页不变）。两种情况不动：列表停在第 0 项之外（保住阅读位置）、
 * 这个页面第一次组合进来的那一次（新开的页面——位置本来就是从最上面开始）。
 * 从帖子返回时页面是重新组合的，「上次看到的 pageKey」随返回栈保存下来：在帖子里的那段时间首页换了，
 * 回来照这条规则办。换排序时要一律回到最上面，由调用方把列表状态跟排序 / 类型走（板块页 BoardPage 那样），
 * 这里管不到「停在第 3 项时换排序」。
 *
 * 判定本身是纯函数 [showNewFirstPageFromTop]，JVM 反例见 ListPositionTest；上机反例见 av09。
 */
@Composable
fun NewFirstPageFromTop(listState: LazyListState, pageKey: Any?) {
    val seen = rememberSaveable(saver = PageKeySeen.Saver) { PageKeySeen() }
    // 放在 SideEffect 里：组合刚应用、还没量新数据之前读 firstVisibleItemIndex，读到的才是换之前的位置
    // （LaunchedEffect 的协程排在量测之后才跑，那时位置已经被挪走了）。这里读状态不订阅，滚动不会触发重组
    SideEffect {
        if (showNewFirstPageFromTop(seen.ready, seen.key, pageKey, listState.firstVisibleItemIndex)) {
            listState.requestScrollToItem(0)
        }
        seen.key = pageKey
        seen.ready = true
    }
}

/** 纯函数：这次首页换掉之后要不要回到最上面 */
internal fun showNewFirstPageFromTop(
    seenReady: Boolean,
    seenKey: Any?,
    pageKey: Any?,
    firstVisibleIndex: Int,
): Boolean = seenReady && seenKey != pageKey && firstVisibleIndex == 0

/** 这个页面上次组合时看到的 [pageKey]；[ready] 为 false = 这个页面才第一次组合 */
internal class PageKeySeen(var key: Any? = null, var ready: Boolean = false) {
    companion object {
        /** 随返回栈保存：(是不是已经看过, 上次的 key)；key 存成字符串，回来时能转回数字的还是数字 */
        val Saver: Saver<PageKeySeen, Any> = Saver(save = { savePageKey(it) }, restore = { restorePageKey(it) })
    }
}

/** 存成 Bundle 收得下的东西：两个字符串的 ArrayList */
internal fun savePageKey(seen: PageKeySeen): List<String> =
    arrayListOf(if (seen.ready) "1" else "0", seen.key?.toString() ?: "")

/** [savePageKey] 存下的东西还原；不是它存的（含 null）还原成 null，不抛 */
internal fun restorePageKey(saved: Any?): PageKeySeen? {
    val parts = saved as? List<*> ?: return null
    val key = parts.getOrNull(1) as? String ?: ""
    return PageKeySeen(key.toIntOrNull() ?: key.ifEmpty { null }, parts.getOrNull(0) == "1")
}
