package io.github.deserthouse.sdgun.feature.thread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.model.MutationState

/**
 * 回复编辑器（批 A1b / A-12：可以带图片或视频，可以插表情）。
 * 草稿持久化在路由层（按帖子 + 回复目标隔离，DraftStore）；本组件只管输入与状态呈现。
 * 发出去的 content 是纯文字（表情是 `{:名字:}` 代码，不做链接包装），图片 / 视频靠附件编号
 * （replyAdd 的 image / video 参数，见 [PostContent.replyParams]）。
 *
 * 状态语义（MutationState）：
 * - Submitting：发送钮禁用（防双击，不冒充幂等）
 * - Confirmed：由路由关页（草稿已清）
 * - Rejected：服务端理由原文透出
 * - OutcomeUnknown：结果待确认——明确劝阻盲目重发（人工核对后再操作）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplySheet(
    initialDraft: String,
    state: MutationState,
    onDraftChange: (String) -> Unit,
    /** 发送：文字 + 已换到编号的图片 + 视频（video_aid 与封面 pic_aid） */
    onSend: (text: String, imageAids: List<String>, video: Pair<String, String>?) -> Unit,
    /** 选图 / 选视频的开关（登录态才开；游客不显示入口） */
    canPickMedia: Boolean = false,
    /** 这个账号能不能发视频（与发帖同一条 video_config）；没说 = 能 */
    videoOpen: Boolean = true,
    uploadTasks: List<UploadTaskItem> = emptyList(),
    onPickImages: () -> Unit = {},
    onPickVideo: () -> Unit = {},
    onRetryUpload: (UploadTaskItem) -> Unit = {},
    onRemoveUpload: (UploadTaskItem) -> Unit = {},
    /** @ 选择器入口（null=不显示 @ 钮） */
    onShowUserPicker: (() -> Unit)? = null,
    pendingMentions: List<Pair<Long, String>> = emptyList(),
    /** @ 选了人之后要插进正文的那一下；表单消费后经 onMentionConsumed 清掉 */
    insertMention: Pair<Long, String>? = null,
    onMentionConsumed: () -> Unit = {},
    onDismiss: () -> Unit,
    /** 回复目标代际（root=null / 被引 pid）——换目标时表单态整体重置 */
    replyKey: Long? = null,
    targetLabel: String? = null,
) {
    // key 变化（换目标）时重置本地文本为对应目标草稿
    androidx.compose.runtime.key(replyKey) {
        // 用 TextFieldValue：插表情、插 @ 时要知道光标在哪
        var content by remember { mutableStateOf(TextFieldValue(initialDraft)) }
        // OutcomeUnknown 后发送转两步确认（禁直发重试）
        var verifyAck by remember { mutableStateOf(false) }
        var showFaces by rememberSaveable { mutableStateOf(false) }
        // 批 A2 ①：预览 / 编辑切换（与发帖面板同款：表情显示成图、选了的图显示缩略图）
        var preview by rememberSaveable { mutableStateOf(false) }
        val localError = remember { mutableStateOf<String?>(null) }

        val text = content.text
        val hasMedia = uploadTasks.any { it.usable }
        val hasVideo = uploadTasks.any { it.kind == UploadKind.VIDEO }
        val hasImage = uploadTasks.any { it.kind == UploadKind.IMAGE }

        // 批 A2 ⑥：本地校验提示只在点「发送」的那一刻成立——文字或上传任务的状态一变就清掉（与发帖面板同款）。
        // 此前只在点发送时赋值、从不清：移掉失败的任务之后「有文件上传失败」那条还留在底下
        LaunchedEffect(replyValidationKey(text, uploadTasks)) { localError.value = null }

        LaunchedEffect(insertMention) {
            val m = insertMention ?: return@LaunchedEffect
            content = insertAtCursor(content, "@${m.second} ")
            onDraftChange(content.text)
            onMentionConsumed()
        }

        ModalBottomSheet(onDismissRequest = onDismiss) {
            Column(
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding()
                    // 批 V1-b（审查报告 §二十八.4 第 4 条）：键盘避让，跟在导航栏避让后面——键盘出来时表单的可滚区缩到
                    // 键盘上方，工具行和发送按钮滚得到、点得着
                    .imePadding()
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (targetLabel != null) "回复：$targetLabel" else "回复",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    // 批 V1-b：切到预览时只留预览（工具行、@ 名单、表情面板、上传行都不画）；切回编辑时表情面板是收起的
                    TextButton(onClick = { preview = !preview; showFaces = false }, enabled = state !is MutationState.Submitting) {
                        Text(if (preview) "返回编辑" else "预览")
                    }
                }
                if (preview) {
                    ContentPreview(
                        text = text, tasks = uploadTasks, keyPrefix = "rp",
                        imageLabel = "回复图片", videoLabel = "回复视频",
                    )
                } else {
                    OutlinedTextField(
                        value = content,
                        onValueChange = { content = it; onDraftChange(content.text) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                        placeholder = { Text("说点什么…（草稿自动保存）") },
                        enabled = state !is MutationState.Submitting,
                    )
                    // 工具行：@、表情、选图、选视频（回复里图片和视频只能选一种，所以选了一种另一种就置灰）
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (onShowUserPicker != null) {
                            TextButton(onClick = { onShowUserPicker() }) {
                                Text("@", style = MaterialTheme.typography.titleLarge)
                            }
                        }
                        TextButton(onClick = { showFaces = !showFaces }) {
                            Text(if (showFaces) "收起表情" else "表情")
                        }
                        if (canPickMedia) {
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = onPickImages, enabled = !hasVideo) {
                                Icon(Icons.Filled.Add, contentDescription = null)
                                Text("选图")
                            }
                            if (videoOpen) {
                                TextButton(onClick = onPickVideo, enabled = !hasImage) {
                                    Icon(Icons.Filled.Add, contentDescription = null)
                                    Text("选视频")
                                }
                            }
                        }
                    }
                    // 批 4R-b（审查报告 §二十七 F03）：名单跟正文走——正文里的「@名字」删掉了，这里就不再列他
                    PostContent.liveMentions(text, pendingMentions).forEach { (_, name) ->
                        Text(
                            "@$name",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (showFaces) {
                        SmileyPanel(onPick = { name ->
                            content = insertAtCursor(content, Smilies.code(name))
                            onDraftChange(content.text)
                        })
                    }
                    // 预览里附件是缩略图，不画任务行
                    if (uploadTasks.isNotEmpty()) {
                        Text("图片与视频", style = MaterialTheme.typography.titleSmall)
                    }
                    uploadTasks.forEach { t ->
                        UploadTaskRow(t, onRetry = { onRetryUpload(t) }, onRemove = { onRemoveUpload(t) })
                    }
                }

                when (val s = state) {
                    is MutationState.Submitting -> Text(
                        "提交中…", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    is MutationState.Rejected -> Text(
                        "发送失败：${s.reason}", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    is MutationState.OutcomeUnknown -> Text(
                        "结果待确认：超时或断网，请回到帖子内核对后再决定是否重发",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    else -> {}
                }
                localError.value?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val unknownGate = state is MutationState.OutcomeUnknown && !verifyAck
                    Button(
                        onClick = {
                            if (unknownGate) {
                                verifyAck = true // 第一击=确认已核对；第二击才真正重发
                            } else {
                                localError.value = when {
                                    text.isBlank() && !hasMedia -> "写点什么，或者加一张图"
                                    else -> PostContent.replyMediaIssue(uploadTasks)
                                        ?: uploadBlockedReason(uploadTasks)
                                }
                                if (localError.value == null) {
                                    onDraftChange(text)
                                    verifyAck = false // 票据消费（重发后再 Unknown 须再次核对）
                                    onSend(
                                        text,
                                        UploadQueueLogic.imageAids(uploadTasks),
                                        UploadQueueLogic.videos(uploadTasks).firstOrNull(),
                                    )
                                }
                            }
                        },
                        enabled = (text.isNotBlank() || hasMedia) && state !is MutationState.Submitting,
                    ) {
                        Text(
                            when {
                                state is MutationState.Submitting -> "提交中…"
                                unknownGate -> "核对后重发"
                                state is MutationState.OutcomeUnknown -> "仍要重发"
                                else -> "发送"
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 批 A2 ⑥：本地校验提示的签名——正文、每个上传任务和它的状态。签名一变，上一条提示就不再成立（面板据此把提示清掉）；
 * 同一任务的进度文字变了不算（上传中提示本来就该留着）。
 */
internal fun replyValidationKey(text: String, tasks: List<UploadTaskItem>): List<Any> =
    listOf<Any>(text) + tasks.map { listOf(it.uuid, it.state) }
