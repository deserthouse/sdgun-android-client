package io.github.deserthouse.sdgun.core.designsystem

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.BoxScope

/** B1-1：M3 下拉刷新统一封装（isRefreshing=true 时显示指示器不可再拉）。
 *  批 A2：图取不到时自动重试几次就停，列表和卡片里也不摆「点击重试」——下拉刷新就是它们的手动重试。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun B1PullToRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    PullToRefreshBox(
        isRefreshing = refreshing,
        // 先清掉取图的失败记录（屏上空着的图跟着重取，见 SdImages.retryEpoch），再让页面重取列表
        onRefresh = {
            io.github.deserthouse.sdgun.core.image.SdImages.resetFailures()
            onRefresh()
        },
        modifier = modifier,
        content = content,
    )
}
