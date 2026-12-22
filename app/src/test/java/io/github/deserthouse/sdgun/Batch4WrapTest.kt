package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import io.github.deserthouse.sdgun.feature.messages.messageGroupsFor
import io.github.deserthouse.sdgun.feature.messages.notificationChips
import io.github.deserthouse.sdgun.feature.thread.ImagePickPlan
import io.github.deserthouse.sdgun.feature.thread.UploadQueueOwner
import io.github.deserthouse.sdgun.feature.thread.imagePickPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 批 4 收尾（审查报告 §二十七）安卓那一段的 JVM 反例：F05 第 9 张图、F06 消息加载失败被画成「暂无消息」、
 * F07 通知中心的「全部」。每条先对着批 4 收尾之前的判法红。
 */
class Batch4WrapTest {

    private val groups = listOf(
        ProfileRepository.MessageGroup("g1", "甲", 2),
        ProfileRepository.MessageGroup("g2", "乙", 0),
    )

    // ── F05：已选 8 张再点「选图」必崩——剩一个名额时仍走多选契约、maxItems = 1 ──

    @Test
    fun `F05 只剩一个名额 走单选契约`() {
        assertEquals(ImagePickPlan.Single, imagePickPlan(1))
    }

    @Test
    fun `F05 两个名额起走多选 最多就是剩下的名额`() {
        assertEquals(ImagePickPlan.Many(2), imagePickPlan(2))
        assertEquals(ImagePickPlan.Many(UploadQueueOwner.MAX_IMAGES), imagePickPlan(UploadQueueOwner.MAX_IMAGES))
    }

    @Test
    fun `F05 没有名额不开`() {
        assertNull(imagePickPlan(0))
        assertNull(imagePickPlan(-1))
    }

    // ── F06：消息加载失败显示成「暂无消息」——页面凭 groups == null 画错误面，接线却给了空列表 ──

    @Test
    fun `F06 加载失败 给 null 页面才画得出错误面和重试`() {
        assertNull(messageGroupsFor(UiState.RetryableError("消息加载失败，可重试")))
    }

    @Test
    fun `F06 要登录 给 null（页面给「去登录」）`() {
        assertNull(messageGroupsFor(UiState.AuthRequired))
    }

    @Test
    fun `F06 真的没有会话 给空列表 不是 null`() {
        assertEquals(emptyList<ProfileRepository.MessageGroup>(), messageGroupsFor(UiState.Empty("暂无消息")))
    }

    @Test
    fun `F06 取到了 原样给`() {
        assertEquals(groups, messageGroupsFor(UiState.Data(groups)))
    }

    // ── F07：通知中心的「全部」点进去没有结果——接口按分类取，没有「全部分类」这一路 ──

    @Test
    fun `F07 分类条里没有「全部」`() {
        val cats = listOf("at" to "@我的", "focus" to "关注", "applaud" to "点赞", "comment" to "评论")
        val chips = notificationChips(cats)
        assertTrue("没有空 code 的项", chips.none { it.first == "" })
        assertEquals(cats, chips)
    }
}
