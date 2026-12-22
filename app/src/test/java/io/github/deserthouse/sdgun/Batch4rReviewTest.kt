package io.github.deserthouse.sdgun

import io.github.deserthouse.sdgun.core.model.MutationResult
import io.github.deserthouse.sdgun.core.model.MutationState
import io.github.deserthouse.sdgun.core.model.WriteUi
import io.github.deserthouse.sdgun.core.model.WriteUiPhase
import io.github.deserthouse.sdgun.core.mutation.reopenResetsToDraft
import io.github.deserthouse.sdgun.data.repository.BoardListRepository
import io.github.deserthouse.sdgun.data.repository.ProfileRepository
import io.github.deserthouse.sdgun.feature.account.PrivacyOwner
import io.github.deserthouse.sdgun.feature.account.PrivacySettings
import io.github.deserthouse.sdgun.feature.community.SearchOwner
import io.github.deserthouse.sdgun.feature.messages.ConversationPages
import io.github.deserthouse.sdgun.feature.messages.MessageSend
import io.github.deserthouse.sdgun.feature.profile.CollectTail
import io.github.deserthouse.sdgun.feature.thread.PostContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 批 4R-b（审查报告 §二十七 安卓的功能项）的 JVM 反例：F01 主页可见的档位、F02 面板关开、F03 @ 名单跟正文走、
 * F04 私信核对与发送分开、F06 会话翻页、F08 收藏尾部、F09 跨分类搜索、SL-08 ~ 10 随包网页脚本。
 * 每条先对着批 4R-b 之前的代码红（接口不存在的编译不过；判法变了的断言红）。
 */
class Batch4rReviewTest {

    // ── F01：主页谁能看是五档，此前收成一个开关——从仅粉丝到仅自己得先经过「所有人」 ──

    private class FakePrivacy(
        var current: PrivacySettings = PrivacySettings(true, false, PrivacySettings.HOME_FANS),
        var result: MutationResult = MutationResult.Confirmed("ok"),
        var readable: Boolean = true,
    ) {
        val sent = mutableListOf<Int>()
        /** 不为 null 时，写入口挂在这里等（模拟请求在途） */
        var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
        suspend fun load(): PrivacySettings? = if (readable) current else null
        suspend fun setPrivacy(type: Int, privacy: Int) = MutationResult.Confirmed("ok")
        suspend fun setHomeVisible(level: Int): MutationResult {
            sent.add(level)
            gate?.await()
            if (result is MutationResult.Confirmed) current = current.copy(homePrivacy = level)
            return result
        }
    }

    private fun owner(f: FakePrivacy) = PrivacyOwner(
        CoroutineScope(Dispatchers.Unconfined), f::setPrivacy, f::setHomeVisible, f::load,
    )

    @Test
    fun `F01 从仅粉丝到仅自己 只发一次 2`() = runBlocking {
        val f = FakePrivacy()
        val o = owner(f)
        o.setHomeLevel(PrivacySettings.HOME_SELF)
        assertEquals(listOf(2), f.sent)
        assertEquals(PrivacySettings.HOME_SELF, o.settings?.homePrivacy)
        assertEquals("仅自己", o.settings?.homeLevelText)
    }

    @Test
    fun `F01 驳回 保持读到的那个值`() = runBlocking {
        val f = FakePrivacy(result = MutationResult.Rejected(403, "权限不足"))
        val o = owner(f)
        o.setHomeLevel(PrivacySettings.HOME_ALL)
        assertEquals(listOf(1), f.sent)
        assertNull("没确认就不改", o.settings)
        assertEquals("权限不足", o.error)
        assertNull(o.pendingType)
    }

    @Test
    fun `F01 超时且回读失败 标成待核对 重新读到才解除`() = runBlocking {
        val f = FakePrivacy(result = MutationResult.OutcomeUnknown, readable = false)
        val o = owner(f)
        o.setHomeLevel(PrivacySettings.HOME_SELF)
        assertTrue("这一项要标成待核对", 3 in o.staleTypes)
        f.readable = true
        o.load()
        assertFalse(o.staleTypes.isNotEmpty())
        assertEquals(PrivacySettings.HOME_FANS, o.settings?.homePrivacy)
    }

    @Test
    fun `F01 在提交时再点 不发第二次`() = runBlocking {
        val f = FakePrivacy()
        val o = owner(f)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        f.gate = gate
        o.setHomeLevel(PrivacySettings.HOME_SELF)      // 发出去、停在途上
        o.setHomeLevel(PrivacySettings.HOME_ALL)       // 这一下要被吞掉
        assertEquals(listOf(PrivacySettings.HOME_SELF), f.sent)
        gate.complete(Unit)
        assertEquals(PrivacySettings.HOME_SELF, o.settings?.homePrivacy)
    }

    @Test
    fun `F01 范围变大还是变小`() {
        assertFalse(PrivacySettings.widens(PrivacySettings.HOME_ALL, PrivacySettings.HOME_SELF))
        assertFalse(PrivacySettings.widens(PrivacySettings.HOME_FANS, PrivacySettings.HOME_SELF))
        assertFalse(PrivacySettings.widens(null, PrivacySettings.HOME_ALL))
        assertTrue(PrivacySettings.widens(PrivacySettings.HOME_SELF, PrivacySettings.HOME_FANS))
        assertTrue(PrivacySettings.widens(PrivacySettings.HOME_EACHOTHER, PrivacySettings.HOME_ALL))
        assertFalse(PrivacySettings.widens(PrivacySettings.HOME_UNSET, PrivacySettings.HOME_EACHOTHER))
        assertTrue(PrivacySettings.widens(PrivacySettings.HOME_FANS, PrivacySettings.HOME_ATTENTION))
    }

    @Test
    fun `F01 五档各有名字 没设置过算所有人`() {
        val texts = (1..5).map { PrivacySettings.levelText(it) }
        assertEquals(listOf("所有人", "仅自己", "仅粉丝", "仅我关注的人", "仅互相关注的人"), texts)
        assertEquals("所有人", PrivacySettings.levelText(PrivacySettings.HOME_UNSET))
        assertNull(PrivacySettings.levelText(9))
    }

    // ── F03：正文里删掉了 @，提交时名单还在 ──

    @Test
    fun `F03 正文里没有的名字 不进名单`() {
        val picked = listOf(518907L to "弓手甲", 286344L to "弓手乙")
        assertEquals(listOf(286344L to "弓手乙"), PostContent.liveMentions("弓手甲 你好 @弓手乙", picked))
        assertEquals(emptyList<Pair<Long, String>>(), PostContent.liveMentions("你们好", picked))
        assertEquals(picked, PostContent.liveMentions("@弓手甲 @弓手乙 在吗", picked))
    }

    @Test
    fun `F03 同一个人只算一次 顺序照选的先后来`() {
        val picked = listOf(2L to "乙", 1L to "甲", 2L to "乙")
        assertEquals(listOf(2L to "乙", 1L to "甲"), PostContent.liveMentions("@甲 @乙", picked))
    }

    @Test
    fun `F03 users 参数只带还在正文里的`() {
        val picked = listOf(518907L to "弓手甲", 286344L to "弓手乙")
        val form = PostContent.replyParams(1, null, 153, "弓手甲 你好 @弓手乙",
            userIds = PostContent.liveMentions("弓手甲 你好 @弓手乙", picked).map { it.first })
        assertEquals("286344,", form["users"])
        val none = PostContent.replyParams(1, null, 153, "弓手甲 你好",
            userIds = PostContent.liveMentions("弓手甲 你好", picked).map { it.first })
        assertFalse("最后一个 @ 删掉之后不带 users", none.containsKey("users"))
    }

    // ── F02：面板关了再开，在途的那一次被赋回 Draft，同一次提交可以再发一遍 ──

    @Test
    fun `F02 在途时重新打开 不赋回 Draft`() {
        assertFalse(reopenResetsToDraft(MutationState.Submitting))
        assertFalse(reopenResetsToDraft(MutationState.OutcomeUnknown))
        assertTrue(reopenResetsToDraft(MutationState.Draft))
        assertTrue(reopenResetsToDraft(MutationState.Confirmed("ok")))
        assertTrue(reopenResetsToDraft(MutationState.Rejected("x")))
    }

    // ── F04：私信「核对后重发」发的是旧文本；发送成功把新输入清掉 ──

    @Test
    fun `F04 发送成功 只清与那一次提交相同修订的输入`() {
        assertTrue(MessageSend.shouldClearInput("A", "A"))
        assertFalse("提交之后又改了字，不清", MessageSend.shouldClearInput("A", "AB"))
        assertFalse("没有确认的那一条，不清", MessageSend.shouldClearInput(null, "A"))
    }

    @Test
    fun `F04 上一条结果未知时 新草稿照发 只在提交中才拦`() {
        assertTrue(MessageSend.canSend(WriteUiPhase.Verify))
        assertTrue(MessageSend.canSend(WriteUiPhase.Failed))
        assertFalse(MessageSend.canSend(WriteUiPhase.Pending))
    }

    @Test
    fun `F04 核对栏写的是上一条的预览`() {
        assertNull(MessageSend.verifyMessage(null))
        val msg = MessageSend.verifyMessage("这是一条很长的旧消息内容用来截断显示的")!!
        assertTrue(msg, msg.contains("这是一条很长的旧消息内容"))
        assertFalse("长的只留开头 16 个字", msg.contains("显示的"))
        assertTrue(msg, msg.contains("用来截断…」"))
        assertEquals("上一条「短」没确定发出去没有", MessageSend.verifyMessage("短"))
    }

    // ── F06：会话页「加载更多」只改了行，气泡是旧列表的快照 ──

    private fun row(mid: String) = ProfileRepository.MessageRow(mid, 7, "甲", null, null, "内容 $mid", "10-01")

    @Test
    fun `F06 更早的一页接在最前面 重复的不接`() {
        val rows = mutableListOf(row("21"), row("22"))
        val added = ConversationPages.prepend(rows, listOf(row("19"), row("20"), row("22")))
        assertEquals(2, added)
        assertEquals(listOf("19", "20", "21", "22"), rows.map { it.mid })
    }

    @Test
    fun `F06 一页不空就当还有 取回来都是重复的算到底`() {
        assertTrue(ConversationPages.hasMore(fetched = 20, added = 20))
        assertTrue(ConversationPages.hasMore(fetched = 12, added = 12))
        assertFalse(ConversationPages.hasMore(fetched = 20, added = 0))
        assertFalse(ConversationPages.hasMore(fetched = 0, added = 0))
    }

    // ── F08：收藏尾部的恢复动作 ──

    @Test
    fun `F08 最后一项移除之后 还有下一页就去取 没有就回空态`() {
        assertEquals(CollectTail.After.LOAD_MORE, CollectTail.afterRemove(rowsLeft = 0, hasMore = true))
        assertEquals(CollectTail.After.EMPTY, CollectTail.afterRemove(rowsLeft = 0, hasMore = false))
        assertEquals(CollectTail.After.KEEP, CollectTail.afterRemove(rowsLeft = 2, hasMore = false))
    }

    @Test
    fun `F08 行上的按钮文字 待核对不再当成移除中`() {
        assertEquals("…", CollectTail.rowLabel(WriteUi(WriteUiPhase.Pending)))
        assertEquals("待核对", CollectTail.rowLabel(WriteUi(WriteUiPhase.Verify)))
        assertEquals("取消收藏", CollectTail.rowLabel(WriteUi(WriteUiPhase.Failed, "x")))
        assertEquals("取消收藏", CollectTail.rowLabel(null))
        assertTrue(CollectTail.busy(WriteUi(WriteUiPhase.Pending)))
        assertFalse("待核对要能点（点了重新打开核对）", CollectTail.busy(WriteUi(WriteUiPhase.Verify)))
    }

    // ── F09：跨分类搜索——输入框是 B 的词，圈子页签留着 A 的结果 ──

    @Test
    fun `F09 两个页签各记各的已提交的词`() = runBlocking {
        val owner = SearchOwner(CoroutineScope(Dispatchers.Unconfined))
        owner.mode = 0
        owner.query = "甲"
        owner.search({ listOf(BoardListRepository.TopicSearchRow("甲圈", null, null)) }, { emptyList() })
        owner.mode = 1
        owner.query = "乙"
        owner.search({ emptyList() }, { emptyList() })
        owner.mode = 0
        val topics = owner.topics as io.github.deserthouse.sdgun.core.model.UiState.Data<*>
        assertEquals("圈子的结果还是「甲」的", "甲圈",
            (topics.value as List<BoardListRepository.TopicSearchRow>).first().name)
        assertEquals("圈子页签：结果属于「甲」，输入框里是「乙」", "甲", owner.resultWordFor(0))
        assertEquals("用户页签：刚搜过「乙」", "乙", owner.resultWordFor(1))
        val note = owner.staleNoteFor(0)
        assertTrue("圈子页签要写明结果是「甲」的", note != null && note.contains("「甲」"))
        assertNull("用户页签：输入框的词就是刚搜的，不用写", owner.staleNoteFor(1))
        owner.query = "甲"
        assertNull("输入框改回了结果用的那个词，不用写", owner.staleNoteFor(0))
        owner.query = ""
        assertNull(owner.resultWordFor(0))
        assertNull(owner.resultWordFor(1))
        assertNull("清空之后回到初始提示，没有可写的", owner.staleNoteFor(0))
    }
}
