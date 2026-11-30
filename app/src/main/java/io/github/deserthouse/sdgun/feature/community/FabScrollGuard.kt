package io.github.deserthouse.sdgun.feature.community

/**
 * 发帖浮动按钮随滚动收起 / 回来（A-8，账本 AD09）：列表往下翻时收起，往回翻时出现；
 * 列表停在顶上时始终在。只在同一次滚动里比较方向（滚停之后重新取基准），方向判定留 48 px 的余量，
 * 手指的小抖动不会让按钮闪进闪出。
 * 位置刻度 = 行号 × [SCALE] + 行内偏移——行高有差别没关系，只要在同一个列表里单调就行。
 * 纯逻辑，不碰 Compose 状态；JVM 回归见 UserReviewAndroidFixesTest。
 */
internal class FabScrollGuard(private val threshold: Int = 48) {
    var hidden: Boolean = false
        private set
    private var anchor: Int? = null

    /** 列表位置每变一次调一次；[scrolling] 为 false 表示这一刻没有在滚动 */
    fun onScroll(firstVisibleIndex: Int, offsetInFirst: Int, scrolling: Boolean) {
        if (!scrolling) {
            anchor = null
            return
        }
        val pos = firstVisibleIndex * SCALE + offsetInFirst
        if (firstVisibleIndex == 0 && offsetInFirst == 0) {     // 列表在最顶上：按钮始终在
            hidden = false
            anchor = pos
            return
        }
        val a = anchor ?: run {
            anchor = pos
            return
        }
        val delta = pos - a
        if (delta > threshold) {            // 往下翻了一截：收起
            hidden = true
            anchor = pos
        } else if (delta < -threshold) {    // 往回翻了一截：出现
            hidden = false
            anchor = pos
        }
    }

    companion object {
        const val SCALE = 100000
    }
}
