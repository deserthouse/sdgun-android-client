package io.github.deserthouse.sdgun.feature.thread

import android.content.res.Configuration
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.foundation.layout.union
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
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
 *
 * 批 V2（审查报告 §三十四 34.4 C7）：还是底部面板；全高 / 半高两条路——阅读字号 ≥ 130%、横屏或附件 ≥ 3 个的时候
 * 打开就是全高，首行的「展开」也可以升到全高。版面与发帖同款：顶上一行、可滚动的正文、表情面板的位置、底下一条工具条和「发送」。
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
    /** 首行的字（批 V2 起由路由按已加载的楼层算好：「回复 某人 · 第 n 楼」；null = 「回复」） */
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

        // 批 V2（审查报告 §三十四 34.4 C7）：全高 / 半高。阅读字号 ≥ 130%、横屏或附件 ≥ 3 个的时候打开就是全高，
        // 首行的「展开」也可以升到全高。半高的面板最高到屏幕的 46%；键盘弹出来、或者表情面板开着的时候最高到键盘上沿——
        // 不然键盘（面板）之上只剩一条，正文框和「发送」都挤没了
        val density = LocalDensity.current
        val configuration = LocalConfiguration.current
        var full by rememberSaveable {
            mutableStateOf(
                replyStartsFull(
                    density.fontScale,
                    configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
                    uploadTasks.size,
                ),
            )
        }
        val imeDp = with(density) { WindowInsets.ime.getBottom(density).toDp() }
        val statusBarDp = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
        val navDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
        // 半高的时候那一块最高到屏幕的 46%；键盘弹出来、或者表情面板开着的时候最高到键盘上沿——不然键盘（面板）之上只剩一条，
        // 正文框和「发送」都挤没了
        val halfMax = if (imeDp > 0.dp || showFaces) {
            (configuration.screenHeightDp - imeDp.value - statusBarDp.value - navDp.value).coerceAtLeast(160f).dp
        } else {
            (configuration.screenHeightDp * REPLY_PARTIAL_FRACTION).dp
        }
        // 那一块的高度的上限跟着 full 变（状态切换：200 ms 的插值，系统动画关了就直接到位）
        val bodyMax by animateDpAsState(
            if (full) configuration.screenHeightDp.dp else halfMax,
            animationSpec = io.github.deserthouse.sdgun.core.designsystem.sdStateSpec<androidx.compose.ui.unit.Dp>(),
        )
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        // 表情面板（与发帖面板同款，C5）：高度取键盘的高度；打开先收键盘，点正文框面板收起
        val imeHeightPx = remember { mutableStateOf(0) }
        val imeBottom = WindowInsets.ime.getBottom(density)
        if (imeBottom > 0) imeHeightPx.value = imeBottom
        val panelHeight = with(density) {
            (if (imeHeightPx.value > 0) imeHeightPx.value.toFloat() else 300.dp.toPx()).toDp()
        }
        val contentInteraction = remember { MutableInteractionSource() }
        LaunchedEffect(contentInteraction) {
            contentInteraction.interactions.collect { if (it is FocusInteraction.Focus) showFaces = false }
        }

        // 壳全程撑满、透明：M3 的锚点按内容的尺寸算，内容从半截长到全高时它会吸到「藏起来」；壳的尺寸不变，锚点就不动
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            dragHandle = null,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
        ) {
            // 键盘控制器与焦点管理器在面板的内容里读：面板是单独的对话框窗口，在外面读到的是主窗口的，收不掉这里的键盘
            val keyboard = LocalSoftwareKeyboardController.current
            val focusManager = LocalFocusManager.current
            // 上头露出来的是底下压暗的页面，点那一片关面板（壳挡住了压暗层，得自己接）；往下拖照旧是壳自己的拖动。
            // 不用 clickable：它会把底下的节点并成一个（读屏与界面树里标题、按钮、输入框都不再是各自的一个）
            Box(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .imePadding()
                    .pointerInput(Unit) { detectTapGestures { onDismiss() } }
                    .semantics { contentDescription = "收起回复面板"; onClick { onDismiss(); true } },
            ) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .heightIn(max = bodyMax)
                        // 面板自己点着不该关：空白处也把点按接住，不给底下那一层
                        .pointerInput(Unit) { detectTapGestures { } },
                    shape = BottomSheetDefaults.ExpandedShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 0.dp,
                    shadowElevation = 6.dp,
                ) {
            // 全高：顶上一行在状态栏下面；半高：只让开导航栏
            Column(
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        if (full) WindowInsets.navigationBars.union(WindowInsets.statusBars) else WindowInsets.navigationBars
                    ),
            ) {
                // 顶上一行：「回复 某人 · 第 n 楼」（C7，路由算好传进来）· 展开 / 收起（C7）· 预览 / 返回编辑
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        targetLabel ?: "回复",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { full = !full }, modifier = Modifier.testTag("reply_expand")) {
                        Text(if (full) "收起" else "展开")
                    }
                    // 批 V1-b：切到预览时只留预览（工具行、@ 名单、表情面板、上传行都不画）；切回编辑时表情面板是收起的
                    TextButton(onClick = { preview = !preview; showFaces = false }, enabled = state !is MutationState.Submitting) {
                        Text(if (preview) "返回编辑" else "预览")
                    }
                }
                // 正文（可滚动；键盘弹出来的时候这一段变矮）
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = full)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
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
                            interactionSource = contentInteraction,
                        )
                        // 批 4R-b（审查报告 §二十七 F03）：名单跟正文走——正文里的「@名字」删掉了，这里就不再列他
                        PostContent.liveMentions(text, pendingMentions).forEach { (_, name) ->
                            Text(
                                "@$name",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        // 预览里附件是缩略图，不画任务行
                        if (uploadTasks.isNotEmpty()) {
                            Text("图片与视频", style = MaterialTheme.typography.titleSmall)
                        }
                        uploadTasks.forEach { t ->
                            UploadTaskRow(t, onRetry = { onRetryUpload(t) }, onRemove = { onRemoveUpload(t) })
                        }
                    }
                }
                if (showFaces && !preview) {
                    Box(Modifier.fillMaxWidth().height(panelHeight).padding(horizontal = 12.dp)) {
                        SmileyPanel(onPick = { name ->
                            content = insertAtCursor(content, Smilies.code(name))
                            onDraftChange(content.text)
                        }, gridHeight = (panelHeight - SMILEY_PANEL_FIXED_HEIGHT).coerceAtLeast(120.dp))
                    }
                }
                // 底下一条：工具行 + 状态 + 「发送」
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!preview) {
                        // 工具行：@、表情、选图、选视频（回复里图片和视频只能选一种，所以选了一种另一种就置灰）
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (onShowUserPicker != null) {
                                TextButton(onClick = { onShowUserPicker() }) {
                                    Text("@", style = MaterialTheme.typography.titleLarge)
                                }
                            }
                            TextButton(onClick = {
                                showFaces = !showFaces
                                if (showFaces) {
                                    keyboard?.hide()
                                    focusManager.clearFocus(force = true)
                                }
                            }) {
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
        }
    }
}

/**
 * 批 A2 ⑥：本地校验提示的签名——正文、每个上传任务和它的状态。签名一变，上一条提示就不再成立（面板据此把提示清掉）；
 * 同一任务的进度文字变了不算（上传中提示本来就该留着）。
 */
internal fun replyValidationKey(text: String, tasks: List<UploadTaskItem>): List<Any> =
    listOf<Any>(text) + tasks.map { listOf(it.uuid, it.state) }
