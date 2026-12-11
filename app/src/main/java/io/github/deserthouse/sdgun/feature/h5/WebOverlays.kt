package io.github.deserthouse.sdgun.feature.h5

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import io.github.deserthouse.sdgun.compat.web.ExternalLinkDialog
import io.github.deserthouse.sdgun.feature.media.GalleryScreen
import io.github.deserthouse.sdgun.web.WebState

/**
 * 网页的两个浮层：外链对话框、图片查看器。全应用只画这一份，挂在 AppRoot（NavHost 之后）。
 *
 * 应用里只有一个网页组件、一份状态（[WebState]）：论坛网页里的图片被点了一下，页面脚本经桥把 [WebState.gallery] 置位；
 * 站外链接被拦下来，[WebState.externalLink] 置位；资讯页的站外链接也走这一个状态。
 * 2026-12-10 之前只有兼容壳（HomeScreen）画它：H5 容器里（论坛导读点进帖子）点图片毫无反应，站外链接被静默吞掉；
 * 资讯页点了站外链接，对话框要等下次进兼容壳才冒出来（独立复审 R2-02 / R2-04 / R7-22）。
 * 在根部画，状态从哪个页面置位，浮层就当场出来。离开网页容器时用 [ClearWebOverlaysOnExit] 清掉残留。
 */
@Composable
fun WebOverlayHosts(state: WebState) {
    state.externalLink?.let { url ->
        ExternalLinkDialog(url = url, onDismiss = { state.externalLink = null })
    }
    // AF-03：图片查看器（帖子图片点击触发，GalleryBridge 置 state.gallery）
    state.gallery?.let { g ->
        GalleryScreen(data = g, onClose = { state.closeGallery() })
    }
}

/** 离开网页容器时把两个浮层清掉，不让上一页里点的那一下滞留到下次进容器时冒出来 */
@Composable
fun ClearWebOverlaysOnExit(state: WebState) {
    DisposableEffect(Unit) {
        onDispose {
            state.externalLink = null
            state.closeGallery()
        }
    }
}
