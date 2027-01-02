package io.github.deserthouse.sdgun.feature.debug

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.designsystem.PinnedStaleNote
import io.github.deserthouse.sdgun.core.designsystem.RetryBanner
import io.github.deserthouse.sdgun.core.designsystem.SdShape
import io.github.deserthouse.sdgun.core.designsystem.SdShapes
import io.github.deserthouse.sdgun.core.designsystem.SkeletonList
import io.github.deserthouse.sdgun.core.designsystem.StateFace
import io.github.deserthouse.sdgun.core.designsystem.StateKind
import io.github.deserthouse.sdgun.core.image.SampleImages
import io.github.deserthouse.sdgun.data.repository.NewsItem
import io.github.deserthouse.sdgun.feature.community.ThreadMetaLine
import io.github.deserthouse.sdgun.feature.feed.FeedCard

/**
 * 设计样本页（批 V2 的 T0，审查报告 §三十四 34.7）——**只有调试包进得来**（路由在 MainActivity 里按 `BuildConfig.DEBUG` 注册，
 * 入口在设置页的「开发者」卡）。
 *
 * 用假数据把设计系统与这一批改到的样式各画一份，图是本地的色块（地址以 `sample://` 开头，见 [SampleImages]），不出网。
 * 来由：界面改完要有人读图，而读论坛真实内容的截图会触发内容安全拦截——读图验收只读这一页和合成数据的截图。
 * 每个样本带一个 testTag（界面树里的 resource-id 是 `sample_<名字>`），上机脚本按它量矩形。
 * 各批往这里加样本：V2-0 令牌与整面的状态、聚焦卡片；V2-1 社区目录、帖子行、帖子页首屏、看图器；V2-2 全屏写帖。
 */
@Composable
fun SamplePage(modifier: Modifier = Modifier) {
    // 看图器的样本：点按钮才开（它是一个盖满的对话框）
    var galleryOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    // 外链对话框（-1 = 没开）、最近浏览的样本页开没开、它的三条假记录与刚移除的那一条
    var linkSample by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    var historyOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var historyEntries by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(SampleData.history)
    }
    var historyRemoved by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.Entry?>(null)
    }
    var historyTick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // 批 5：「全部工具」面板、点了官方客户端独有功能的那句说明（说明里写的是点的那一项的名字；批 6 ① 起面板接上了）
    var moduleSheetOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var moduleNoteName by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    // 批 6 ②：修改密码面板的样本（0 = 没开；1 = 第一步；2 = 第二步）。面板里的按钮点了会「成功」——发请求那一层换成样本自己的
    var pwdSample by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val sampleScope = androidx.compose.runtime.rememberCoroutineScope()
    if (pwdSample > 0) {
        val owner = androidx.compose.runtime.remember(pwdSample) {
            io.github.deserthouse.sdgun.feature.account.PasswordOwner(
                scope = sampleScope,
                send = {
                    kotlinx.coroutines.delay(800)
                    io.github.deserthouse.sdgun.core.model.MutationState.Confirmed("样本")
                },
                encrypt = { it },
                initialStep = if (pwdSample == 2) io.github.deserthouse.sdgun.feature.account.PasswordFlow.Step.RESET
                else io.github.deserthouse.sdgun.feature.account.PasswordFlow.Step.CODE,
            )
        }
        androidx.compose.runtime.LaunchedEffect(owner) { owner.load { "13800001234" } }
        io.github.deserthouse.sdgun.feature.account.PasswordChangeSheet(
            owner = owner, token = "sample-token",
            onDismiss = { pwdSample = 0 }, onDone = { pwdSample = 0 },
        )
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "h_tokens") { SampleHeading("形状与颜色", "heading_tokens") }
        item(key = "shapes") { ShapeSwatches() }
        item(key = "colours") { ColourSwatches() }

        item(key = "h_state") { SampleHeading("整面的状态", "heading_states") }
        item(key = "face_empty") {
            Sample("空", "face_empty") {
                StateFace(StateKind.EMPTY, "这个分类最近没有帖子", actionLabel = "重试", onAction = {})
            }
        }
        item(key = "face_failed") {
            Sample("失败", "face_failed") {
                StateFace(
                    StateKind.FAILED, "网络连接失败，请检查网络后重试",
                    actionLabel = "重试", onAction = {},
                    detail = "java.net.UnknownHostException: Unable to resolve host \"mag1.sdgun.net\"",
                )
            }
        }
        item(key = "face_auth") {
            Sample("要登录", "face_auth") {
                StateFace(StateKind.AUTH_REQUIRED, "需要登录", actionLabel = "去登录", onAction = {})
            }
        }
        item(key = "face_denied") {
            Sample("无权限", "face_denied") { StateFace(StateKind.NO_PERMISSION, "当前账号无权限") }
        }
        item(key = "face_unsupported") {
            Sample("未开放", "face_unsupported") { StateFace(StateKind.UNSUPPORTED, "此功能尚未开放") }
        }
        item(key = "notes") {
            Sample("手里有内容的提示", "notes") {
                Column(Modifier.padding(12.dp)) {
                    // 一直在显示的一条：[PinnedStaleNote] 的出现 / 收起是状态切换的动效
                    PinnedStaleNote("刷新失败，正在显示上次的内容", onRetry = {})
                    RetryBanner("下一页没有加载出来", onRetry = {})
                }
            }
        }
        item(key = "skeleton") {
            Sample("等待（骨架）", "skeleton") { SkeletonList(rows = 2, withMedia = true) }
        }

        item(key = "h_cards") { SampleHeading("聚焦卡片", "heading_cards") }
        item(key = "card_three") { Sample("三张图", "card_three") { FeedCard(SampleData.three, enabled = true, onClick = {}) } }
        item(key = "card_more") { Sample("三张图、还有没显示的", "card_more") { FeedCard(SampleData.more, enabled = true, onClick = {}) } }
        item(key = "card_single") { Sample("一张图", "card_single") { FeedCard(SampleData.single, enabled = true, onClick = {}) } }
        item(key = "card_text") { Sample("纯文字", "card_text") { FeedCard(SampleData.text, enabled = true, onClick = {}) } }

        // ── 批 V2-1（审查报告 §三十四 34.3）的样本 ──
        item(key = "h_meta") { SampleHeading("帖子行的说明行", "heading_meta") }
        item(key = "meta_long") {
            Sample("作者名长：它省略，回复数 / 阅读 / 时间都在", "meta_long") {
                ThreadMetaLine(
                    authorName = "这是一个特别特别长的作者名字用来挤后面几段的", authorId = 0, onOpenAuthor = {},
                    replyCount = "128", viewCount = "3.4万阅读", lastReplyTime = "2026-12-23 08:12",
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        item(key = "meta_short") {
            Sample("作者名短", "meta_short") {
                ThreadMetaLine("某人", 0, {}, "3", "12 阅读", "5 分钟前", Modifier.padding(12.dp))
            }
        }

        item(key = "h_group") { SampleHeading("社区目录连组", "heading_group") }
        item(key = "group") {
            Sample("同一组的三行：组内行距 2、连组的轮廓", "group") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
                    val names = listOf("卫星区", "玩具交易区", "NERF讨论")
                    names.forEachIndexed { index, name ->
                        io.github.deserthouse.sdgun.feature.community.BoardRowContent(
                            name = name,
                            secondLine = "今日 ${12 - index * 3} · 主题 ${400 - index * 80}",
                            iconUrl = "sample://board/$index",
                            joined = index == 1,
                            connected = true,
                            shape = SdShape.connected(index, names.size),
                            modifier = Modifier
                                .padding(bottom = if (index == names.lastIndex) 0.dp else 2.dp)
                                .testTag("sample_group_$index"),
                        ) {}
                    }
                }
            }
        }

        // ── 批 6 ①（审查报告 §三十九）：板块行的加入按钮，五种样子 ──
        item(key = "h_join") { SampleHeading("板块行的加入 / 退出", "heading_join") }
        item(key = "group_join") {
            Sample("没加入 / 已加入 / 在途 / 待核对 / 驳回（理由写在行里）", "group_join") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
                    val names = listOf("卫星区", "玩具交易区", "NERF讨论", "水弹竞技", "模型制作")
                    val joined = listOf(false, true, true, true, false)
                    val writes = listOf(
                        io.github.deserthouse.sdgun.feature.community.JoinWrite.Idle,
                        io.github.deserthouse.sdgun.feature.community.JoinWrite.Idle,
                        io.github.deserthouse.sdgun.feature.community.JoinWrite.Submitting,
                        io.github.deserthouse.sdgun.feature.community.JoinWrite.Verify(target = true),
                        io.github.deserthouse.sdgun.feature.community.JoinWrite.Rejected(true, "假服务：权限不足（模拟）"),
                    )
                    names.forEachIndexed { index, name ->
                        io.github.deserthouse.sdgun.feature.community.BoardRowContent(
                            name = name,
                            secondLine = "今日 ${12 - index * 3} · 主题 ${400 - index * 80}",
                            iconUrl = "sample://board/$index",
                            joined = joined[index],
                            connected = true,
                            shape = SdShape.connected(index, names.size),
                            join = io.github.deserthouse.sdgun.feature.community.JoinControl(
                                joined = joined[index], write = writes[index], onToggle = {}, onVerify = {},
                            ),
                            modifier = Modifier
                                .padding(bottom = if (index == names.lastIndex) 0.dp else 2.dp)
                                .testTag("sample_join_$index"),
                        ) {}
                    }
                }
            }
        }

        // ── 批 6 ②（审查报告 §四十二）：楼层头的置顶标签、主楼作者行的关注按钮、修改密码面板 ──
        item(key = "h_pin") { SampleHeading("楼层置顶与作者关注", "heading_pin") }
        item(key = "floor_pin") {
            Sample("楼层头：站方置顶的楼层带「置顶」标签（第三色）——楼层号故意不挨着，像站方排的那样；下一张是普通的", "floor_pin") {
                Column(Modifier.fillMaxWidth()) {
                    io.github.deserthouse.sdgun.feature.thread.FloorCard(
                        floor = SampleData.floorPinned,
                        applaudState = io.github.deserthouse.sdgun.core.model.WriteUi(), applauded = false,
                        onApplaud = {}, onOpenImage = { _, _ -> },
                        modifier = Modifier.testTag("sample_floor_pinned"),
                    )
                    io.github.deserthouse.sdgun.feature.thread.FloorCard(
                        floor = SampleData.floorPlain,
                        applaudState = io.github.deserthouse.sdgun.core.model.WriteUi(), applauded = false,
                        onApplaud = {}, onOpenImage = { _, _ -> },
                        modifier = Modifier.testTag("sample_floor_plain"),
                    )
                }
            }
        }
        item(key = "op_follow") {
            Sample("主楼作者行右端的关注按钮：关注 / 取消关注 / 待核对 / 驳回（原因写在作者行下面）", "op_follow") {
                Column(Modifier.fillMaxWidth()) {
                    val follows = listOf(
                        io.github.deserthouse.sdgun.feature.thread.FollowControl(false, io.github.deserthouse.sdgun.feature.thread.FollowWrite.Idle, {}, {}),
                        io.github.deserthouse.sdgun.feature.thread.FollowControl(true, io.github.deserthouse.sdgun.feature.thread.FollowWrite.Idle, {}, {}),
                        io.github.deserthouse.sdgun.feature.thread.FollowControl(true, io.github.deserthouse.sdgun.feature.thread.FollowWrite.Verify, {}, {}),
                        io.github.deserthouse.sdgun.feature.thread.FollowControl(
                            false, io.github.deserthouse.sdgun.feature.thread.FollowWrite.Rejected("假服务：权限不足（模拟）"), {}, {}),
                    )
                    follows.forEachIndexed { index, f ->
                        io.github.deserthouse.sdgun.feature.thread.OpHeader(
                            SampleData.threadOp.copy(title = "样本 ${index + 1}：${listOf("没关注", "已关注", "待核对", "驳回")[index]}"),
                            applaudPhase = io.github.deserthouse.sdgun.core.model.WriteUiPhase.Idle,
                            collectPhase = io.github.deserthouse.sdgun.core.model.WriteUiPhase.Idle,
                            follow = f,
                            modifier = Modifier.testTag("sample_op_follow_$index"),
                        )
                    }
                }
            }
        }
        item(key = "password_open") {
            Sample("修改密码面板：第一步（手机号打码）/ 第二步（验证码 + 新密码）——点按钮打开", "password_open") {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.Button(
                        onClick = { pwdSample = 1 }, modifier = Modifier.testTag("sample_password_code"),
                    ) { Text("第一步") }
                    androidx.compose.material3.Button(
                        onClick = { pwdSample = 2 }, modifier = Modifier.testTag("sample_password_reset"),
                    ) { Text("第二步") }
                }
            }
        }

        // ── 批 6 ④（审查报告 §四十三）：他人主页头部的拉黑按钮、黑名单页的行与空态 ──
        item(key = "h_block") { SampleHeading("拉黑与黑名单", "heading_block") }
        item(key = "user_block") {
            Sample("他人主页头部：关注按钮右边的拉黑——没拉黑 / 已拉黑（刚做成，带着站方的那句）/ 在途 / 待核对 / 驳回（理由写在下面）", "user_block") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    val blocked = listOf(false, true, true, false, false)
                    val writes = listOf(
                        io.github.deserthouse.sdgun.feature.profile.BlockWrite.Idle,
                        io.github.deserthouse.sdgun.feature.profile.BlockWrite.Idle,
                        io.github.deserthouse.sdgun.feature.profile.BlockWrite.Submitting,
                        io.github.deserthouse.sdgun.feature.profile.BlockWrite.Verify,
                        io.github.deserthouse.sdgun.feature.profile.BlockWrite.Rejected(false, "假服务：权限不足（模拟）"),
                    )
                    val notices = listOf(null, io.github.deserthouse.sdgun.feature.profile.BlacklistLogic.ADDED_NOTICE, null, null, null)
                    listOf("没拉黑", "已拉黑", "在途", "待核对", "驳回").forEachIndexed { index, name ->
                        Row(
                            Modifier.fillMaxWidth().testTag("sample_user_block_$index"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.material3.Button(onClick = {}, enabled = false) {
                                Text(if (index == 1) "取消关注" else "关注")
                            }
                            Spacer(Modifier.weight(1f))
                            io.github.deserthouse.sdgun.feature.profile.UserBlockButtons(
                                io.github.deserthouse.sdgun.feature.profile.BlockControl(
                                    blocked[index], writes[index], {}, notices[index],
                                ),
                            )
                        }
                    }
                }
            }
        }
        item(key = "blacklist_rows") {
            Sample("黑名单页：一行普通、一行驳回（理由写在行下面）；空态", "blacklist_rows") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    io.github.deserthouse.sdgun.feature.profile.BlacklistRowContent(
                        io.github.deserthouse.sdgun.data.repository.ProfileRepository.PersonItem(
                            9001, "样本用户甲", io.github.deserthouse.sdgun.core.image.SampleImages.SCHEME + "avatar/1", null),
                        io.github.deserthouse.sdgun.feature.profile.BlockWrite.Idle, {}, {},
                        modifier = Modifier.testTag("sample_blacklist_row_0"),
                    )
                    io.github.deserthouse.sdgun.feature.profile.BlacklistRowContent(
                        io.github.deserthouse.sdgun.data.repository.ProfileRepository.PersonItem(
                            9002, "样本用户乙", io.github.deserthouse.sdgun.core.image.SampleImages.SCHEME + "avatar/2", null),
                        io.github.deserthouse.sdgun.feature.profile.BlockWrite.Rejected(true, "假服务：权限不足（模拟）"), {}, {},
                        modifier = Modifier.testTag("sample_blacklist_row_1"),
                    )
                    StateFace(
                        StateKind.EMPTY, io.github.deserthouse.sdgun.feature.profile.BlacklistLogic.EMPTY_TEXT,
                        modifier = Modifier.testTag("sample_blacklist_empty"),
                    )
                }
            }
        }

        item(key = "h_thread") { SampleHeading("帖子页首屏", "heading_thread") }
        item(key = "thread_top") {
            Sample("顶栏（主楼还在屏上）：版块名 · 收藏 · 更多", "thread_top") {
                io.github.deserthouse.sdgun.feature.thread.ThreadTopBar(
                    boardTitle = "卫星区", threadTitle = SampleData.threadOp.title, opHeaderGone = false,
                    isCollected = false, collectEnabled = true,
                    onBack = {}, onCollect = {}, onShare = {}, onReport = {},
                    insets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                )
            }
        }
        item(key = "thread_top_gone") {
            Sample("顶栏（主楼滚出去了）：帖子标题；已收藏", "thread_top_gone") {
                io.github.deserthouse.sdgun.feature.thread.ThreadTopBar(
                    boardTitle = "卫星区", threadTitle = SampleData.threadOp.title, opHeaderGone = true,
                    isCollected = true, collectEnabled = false,
                    onBack = {}, onCollect = {}, onShare = {}, onReport = {},
                    insets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                )
            }
        }
        item(key = "thread_op") {
            Sample("主楼头：作者行里没有赞、分享、举报", "thread_op") {
                io.github.deserthouse.sdgun.feature.thread.OpHeader(
                    SampleData.threadOp, applaudPhase = io.github.deserthouse.sdgun.core.model.WriteUiPhase.Idle,
                    collectPhase = io.github.deserthouse.sdgun.core.model.WriteUiPhase.Idle,
                )
            }
        }
        item(key = "thread_op_status") {
            Sample("主楼头：进行中 / 失败的时候作者行下面写一行", "thread_op_status") {
                io.github.deserthouse.sdgun.feature.thread.OpHeader(
                    SampleData.threadOp, applaudPhase = io.github.deserthouse.sdgun.core.model.WriteUiPhase.Pending,
                    collectPhase = io.github.deserthouse.sdgun.core.model.WriteUiPhase.Failed,
                )
            }
        }
        item(key = "thread_bottom") {
            Sample("底栏：赞只有这一份", "thread_bottom") {
                io.github.deserthouse.sdgun.feature.thread.ThreadBottomBar(
                    loggedIn = true, replyEnabled = true, onReply = {},
                    pageText = "2/9", pagePending = false, visiblePage = 2, totalPages = 9, descending = false, onPage = {},
                    showApplaud = true, applauded = false, applaudEnabled = true, onApplaud = {},
                    navigationBarInset = false,
                )
            }
        }

        item(key = "h_gallery") { SampleHeading("看图器", "heading_gallery") }
        item(key = "gallery_open") {
            Sample("单击切换控件组；长图右缘有进度标记（滑动或缩放时出现）", "gallery_open") {
                androidx.compose.material3.Button(
                    onClick = { galleryOpen = true },
                    modifier = Modifier.padding(12.dp).testTag("sample_gallery_open"),
                ) { Text("打开看图器（假图库，不出网）") }
            }
        }

        item(key = "gallery_mark") {
            Sample("长图右缘的进度标记（放大之后的样子：亮的一段是正在看的）", "gallery_mark") {
                // 衬底用黑的：标记是给看图器的黑底画的（白的轨道、白的亮段），浅色底上看不见
                Row(
                    Modifier.fillMaxWidth().height(132.dp).background(Color.Black, MaterialTheme.shapes.small).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.weight(1f).height(108.dp)
                            .background(Color(0xFF30343C), MaterialTheme.shapes.extraSmall),
                    )
                    Spacer(Modifier.width(10.dp))
                    io.github.deserthouse.sdgun.feature.media.LongImageMark(
                        io.github.deserthouse.sdgun.feature.media.ImageProgress(top = 0.25f, height = 0.5f),
                        Modifier.testTag("sample_gallery_mark_bar"),
                    )
                }
            }
        }

        item(key = "h_link") { SampleHeading("外链对话框", "heading_link") }
        item(key = "link_open") {
            Sample("先写主机名、下面是整条链接；没有能打开它的应用时对话框不关、写一句说明", "link_open") {
                Column(Modifier.padding(12.dp)) {
                    androidx.compose.material3.Button(
                        onClick = { linkSample = 0 }, modifier = Modifier.testTag("sample_link_open"),
                    ) { Text("打开外链对话框（样本，不出网）") }
                    androidx.compose.material3.Button(
                        onClick = { linkSample = 1 }, modifier = Modifier.testTag("sample_link_unopen"),
                    ) { Text("没有应用能打开的那一种") }
                }
            }
        }

        item(key = "h_history") { SampleHeading("最近浏览的移除与撤销", "heading_history") }
        item(key = "history_open") {
            Sample("移除一条：底部「已移除 · 撤销」停 5 秒；撤销把那一条按原来的时间写回去", "history_open") {
                androidx.compose.material3.Button(
                    onClick = { historyOpen = true }, modifier = Modifier.padding(12.dp).testTag("sample_history_open"),
                ) { Text("打开「最近浏览」（样本，三条假记录）") }
            }
        }

        // ── 批 V2-2（审查报告 §三十四 34.4 C4）的样本 ──
        item(key = "h_tips") { SampleHeading("版块说明：折成一行、展开", "heading_tips") }
        item(key = "tips") {
            Sample("折起的那块只有第一段、「展开」看全文；展开的那块三段都在、「收起」", "tips") {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    io.github.deserthouse.sdgun.feature.thread.PublishTipsCard(
                        SampleData.TIPS_LONG, open = false, onToggle = {}, modifier = Modifier.testTag("sample_tips_closed"),
                    )
                    io.github.deserthouse.sdgun.feature.thread.PublishTipsCard(
                    SampleData.TIPS_LONG, open = true, onToggle = {}, modifier = Modifier.testTag("sample_tips_open"),
                    )
                }
            }
        }

        // ── 批 5（审查报告 §三十八 38.3）的样本：聚焦页的官方模块，合成数据、图是本地色块 ──
        item(key = "h_modules") { SampleHeading("聚焦页的官方模块", "heading_modules") }
        item(key = "module_carousel") {
            Sample("轮播：三张、每 3 秒翻一页；链接在站外的那两张右上角写「广告」", "module_carousel") {
                io.github.deserthouse.sdgun.feature.feed.FocusCarousel(SampleData.carousel, onOpenLink = { _, _ -> })
            }
        }
        item(key = "module_tools") {
            Sample("常用工具：四个 +「全部」（点开是面板）", "module_tools") {
                io.github.deserthouse.sdgun.feature.feed.FocusTools(
                    SampleData.tools, loggedIn = false, onOpenLink = { _, _ -> }, onOpenAllTools = { moduleSheetOpen = true },
                )
            }
        }
        item(key = "module_banner") {
            Sample("横幅：一条图，高是宽的 1/5（style 5）", "module_banner") {
                io.github.deserthouse.sdgun.feature.feed.FocusBanner(SampleData.banner) {}
            }
        }
        item(key = "module_notice") {
            Sample("公告：一条一行，三条轮着每 3 秒上滚", "module_notice") {
                io.github.deserthouse.sdgun.feature.feed.FocusNotice(SampleData.notice) {}
            }
        }
        item(key = "module_boards") {
            Sample("板块速览：一行板块 chips", "module_boards") {
                io.github.deserthouse.sdgun.feature.feed.FocusQuickBoards(SampleData.quickBoards) {}
            }
        }
        item(key = "module_note") {
            Sample("点了官方客户端独有的功能：一句说明", "module_note") {
                androidx.compose.material3.Button(
                    onClick = { moduleNoteName = "关注动态" }, modifier = Modifier.padding(12.dp).testTag("sample_module_note_open"),
                ) { Text("打开说明（样本）") }
            }
        }
    }
    if (galleryOpen) {
        io.github.deserthouse.sdgun.feature.media.GalleryScreen(
            data = io.github.deserthouse.sdgun.web.GalleryData(listOf("sample://gallery/tall", "sample://gallery/1", "sample://gallery/2"), 0),
            onClose = { galleryOpen = false },
        )
    }
    // 批 V2-1 的 A8：外链对话框（不出网——「浏览器打开」点的是一个没有应用认的地址）与最近浏览的移除 / 撤销（假记录）
    if (linkSample >= 0) {
        io.github.deserthouse.sdgun.compat.web.ExternalLinkDialog(
            url = if (linkSample == 0) SampleData.LINK_SAMPLE else SampleData.LINK_UNOPENABLE,
            onDismiss = { linkSample = -1 },
        )
    }
    if (historyOpen) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { historyOpen = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            io.github.deserthouse.sdgun.feature.profile.LocalHistoryPage(
                entries = historyEntries,
                onBack = { historyOpen = false },
                onOpenThread = {},
                onRemove = { tid ->
                    historyRemoved = historyEntries.firstOrNull { it.tid == tid }
                    historyEntries = historyEntries.filter { it.tid != tid }
                    historyTick++
                },
                onUndoRemove = {
                    historyRemoved?.let { historyEntries = io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.restoreEntry(historyEntries, it) }
                    historyRemoved = null
                },
                undoTick = historyTick,
            )
        }
    }
    // 批 5：「全部工具」面板（13 项假工具，其中「关注动态」是官方客户端独有的）与点了它的说明。
    // 批 6 ① 顺手接上（38.6 第 7 条留的）：面板里点官方客户端独有的那一项 = 收面板、出说明，与实网页同一条路；
    // 其余的项样本页不接（点了只收面板）
    if (moduleSheetOpen) {
        io.github.deserthouse.sdgun.feature.feed.FocusToolsSheet(
            load = { SampleData.toolsAll }, loggedIn = false,
            onOpenLink = { name, link ->
                val target = io.github.deserthouse.sdgun.feature.feed.ModuleLinks.classify(link, false, name)
                if (target is io.github.deserthouse.sdgun.feature.feed.ModuleLink.AppOnly) moduleNoteName = target.name
            },
            onDismiss = { moduleSheetOpen = false },
        )
    }
    if (moduleNoteName != null) {
        io.github.deserthouse.sdgun.feature.feed.FocusModuleNote(moduleNoteName!!) { moduleNoteName = null }
    }
}

/** 假数据（纯函数）：标题有短有长，作者一个有名字、一个只有出处 */
internal object SampleData {
    private fun item(id: Long, title: String, summary: String, pics: List<String>, picCount: Int = pics.size, name: String? = "示例作者") = NewsItem(
        id = id, title = title, summary = summary, coverUrl = pics.firstOrNull(), source = "示例频道",
        timeText = "12 分钟前", comments = 7, link = "",
        authorId = 1, authorName = name, authorAvatar = if (name != null) "sample://avatar/1" else null,
        pics = pics, picCount = picCount,
    )

    val three = item(
        1, "三张图的条目：标题短", "", listOf("sample://tile/1", "sample://tile/2", "sample://tile/3"),
    )
    val more = item(
        2, "三张图、还有四张没显示的条目：标题写到第二行，再看它省略的样子", "",
        listOf("sample://tile/4", "sample://tile/5", "sample://tile/6"), picCount = 7,
    )
    val single = item(
        3, "一张图的条目：标题长的时候在这里折成两行，右边的图照旧是那一张缩略图", "摘要只在没有图的条目上显示，所以这里是空的",
        listOf("sample://tile/7"),
    )
    val text = item(
        4, "没有图的条目：标题下面是两行摘要", "这是摘要的第一行。摘要最多两行，写满了就在这里省略，后面的字不再显示。再补一句让它超过两行。",
        emptyList(), name = null,
    )

    /** 帖子页首屏的主楼（批 V2-1 的 A3） */
    val threadOp = io.github.deserthouse.sdgun.data.repository.ThreadRepository.ThreadOP(
        tid = 4430255, pid = 4430255, fid = 153,
        title = "主楼滚出去之后顶栏写这个很长很长的帖子标题，长了在中间省略",
        contentHtml = "", authorName = "示例作者", authorId = 0, avatarUrl = "sample://avatar/1",
        createTime = "1793284436", viewCount = "128", replyCount = "36", pics = emptyList(), forumName = "卫星区",
    )

    private fun floor(pid: Long, floorNo: Int, pinned: Boolean, publisher: Boolean) =
        io.github.deserthouse.sdgun.data.repository.ThreadRepository.Floor(
            pid = pid, floor = floorNo, authorName = "示例作者", authorId = 0, avatarUrl = null,
            contentHtml = "这是楼层的正文：一段话，没有图。", pics = emptyList(),
            createTime = "1793284436", applaudCount = 3, isPublisher = publisher, pinned = pinned,
        )

    /** 楼层卡的两个样本（批 6 ②）：一张站方置顶的（楼层号故意不挨着，像站方排在第 1 页最前面的那样）、一张普通的楼主回复 */
    val floorPinned = floor(9001, 92, pinned = true, publisher = false)
    val floorPlain = floor(9002, 2, pinned = false, publisher = true)

    /** 外链对话框的两个样本：一个普通的地址；一个没有应用认的协议——点「浏览器打开」走的是「打不开」那条路，不出网 */
    const val LINK_SAMPLE = "https://www.example.com/some/long/path/to/a/page?query=1&another=2&more=3"
    const val LINK_UNOPENABLE = "sdgun-sample://www.example.com/nothing"

    /** 版块说明的样本（批 V2-2 的 C4）：三段，折起只露第一段 */
    const val TIPS_LONG = "第一段说明：本版只收成品，发之前请先读置顶的索引。\n第二段说明：半成品、求购、转让都请到对应的板块去发。\n第三段说明：标题写清楚型号和状态，正文里把事情说清楚。"

    /** 最近浏览的三条假记录（A8 的移除与撤销）：次序按时间，新的在上 */
    val history = listOf(
        io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.Entry(9003, "样本三：最新看过的一帖", 1793284400L),
        io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.Entry(9002, "样本二：中间看过的那一帖", 1793284300L),
        io.github.deserthouse.sdgun.data.repository.ThreadHistoryStore.Entry(9001, "样本一：最早看过的那一帖", 1793284200L),
    )

    /** 聚焦页官方模块的样本（批 5）：合成数据，图是本地色块；链接的几种形态照 2027-01-01 从站点取到的那几份 */
    private fun slide(id: Int, title: String, link: String) =
        io.github.deserthouse.sdgun.feature.feed.CarouselItem(id.toString(), title, "sample://carousel/$id", link)

    /** 轮播位：style 2、show_type_select 1 → 5:16（ratio 是宽比高）。第二、三张的链接在站外，要写「广告」 */
    val carousel = io.github.deserthouse.sdgun.feature.feed.FocusModule.Carousel(
        0, "sample_place", 16f / 5f, listOf(
            slide(1, "站内的一张：链到帖子", "https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=4430255"),
            slide(2, "站外的一张：写「广告」", "https://www.example.com/shop"),
            slide(3, "第三张：也是站外", "https://s.wsxc.cn/j2QmY4"),
        ),
    )

    /** 常用工具的四个：两种要登录的、一种站内的网页（都没登录） */
    val tools = io.github.deserthouse.sdgun.feature.feed.FocusModule.Tools(
        1, listOf(
            io.github.deserthouse.sdgun.feature.feed.ModuleTool("打卡签到", "sample://tool/1", "https://shuidan.app1.magcloud.net/mag/addon/v1/sign/signView?needlogin=1"),
            io.github.deserthouse.sdgun.feature.feed.ModuleTool("每日任务", "sample://tool/2", "/mag/user/v1/user/task?needlogin=1"),
            io.github.deserthouse.sdgun.feature.feed.ModuleTool("歼敌删帖", "sample://tool/3", "http://bbs.sdgun.com.cn/plugin.php?id=zimucms_shantie"),
            io.github.deserthouse.sdgun.feature.feed.ModuleTool("歼敌商城", "sample://tool/4", "/mag/addon/v1/mall/home?needlogin=1"),
        ),
    )

    /** 横幅：style 5 → 高是宽的 1/5 */
    val banner = io.github.deserthouse.sdgun.feature.feed.FocusModule.Banner(
        2, "sample://banner/1", 5f, "/mag/circle/v1/forum/threadViewPage?tid=1505390",
    )

    /** 公告：三条，第二条的标题长（一行里省略） */
    val notice = io.github.deserthouse.sdgun.feature.feed.FocusModule.Notice(
        3, "sample://notice/icon", listOf(
            io.github.deserthouse.sdgun.feature.feed.NoticeItem("1", "第一条公告的标题：站点维护通知", "https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=4558253"),
            io.github.deserthouse.sdgun.feature.feed.NoticeItem("2", "第二条：这是一个特别长的公告标题，看它在一行里省略的样子", "https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=4464004"),
            io.github.deserthouse.sdgun.feature.feed.NoticeItem("3", "第三条公告", "https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=3965204"),
        ),
    )

    /** 板块速览的七个（名字是编的，只看版式） */
    val quickBoards = (1..7).map { i ->
        io.github.deserthouse.sdgun.feature.feed.QuickBoard(150L + i, "板块示例" + "一二三四五六七"[i - 1])
    }

    /** 「全部工具」面板的 13 项：站点 14 项去掉「全部工具」自己的样子；四项是官方客户端独有的（shuidan:// 的其余形态） */
    val toolsAll: List<io.github.deserthouse.sdgun.feature.feed.ModuleTool> = listOf(
        "版规" to "https://mag1.sdgun.net/mag/circle/v1/forum/threadViewPage?tid=51231&needlogin=1",
        "歼敌删帖" to "http://bbs.sdgun.com.cn/plugin.php?id=zimucms_shantie",
        "关注动态" to "shuidan://friendTimeline?needlogin=1",
        "改用户名" to "http://bbs.sdgun.com.cn/plugin.php?id=zimucms_gaiming",
        "名人榜" to "http://bbs.sdgun.com.cn/plugin.php?id=fn_ranking&m=list&rid=6",
        "打卡签到" to "https://shuidan.app1.magcloud.net/mag/addon/v1/sign/signView?needlogin=1",
        "萌新入坑" to "/mag/circle/v1/forum/threadViewPage?tid=1505390",
        "附近频道" to "shuidan://nearby?needlogin=1",
        "每日任务" to "/mag/user/v1/user/task?needlogin=1",
        "官方群聊" to "shuidan://channelList?channel_id=10&needlogin=1",
        "歼敌充值" to "/mag/user/v1/gradeScore/scoreTopUp?needlogin=1",
        "歼敌商城" to "/mag/addon/v1/mall/home?needlogin=1",
        "卡包" to "shuidan://cardwallet?needlogin=1",
    ).mapIndexed { i, (title, link) -> io.github.deserthouse.sdgun.feature.feed.ModuleTool(title, "sample://toolall/$i", link) }
}

@Composable
private fun SampleHeading(text: String, tag: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 8.dp).testTag("sample_" + tag),
    )
}

/** 一个样本：上面一行小字说明，下面是样本本身（一圈细边框，看得出边界） */
@Composable
private fun Sample(caption: String, tag: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("sample_" + tag)) {
        Text(
            caption,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
        )
        Box(
            Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
        ) { content() }
    }
}

/** 形状角色（表 1）：M3 的五档、小图、连组的三行、一排图片格。testTag 只能用小写字母、数字、下划线（报成 resource-id）。
 *  十三个 44 dp 放不进一排（屏宽 411 dp），折成两三行——上机脚本竖着翻一遍要见得到每一个 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShapeSwatches() {
    val shapes: List<Triple<String, String, Shape>> = listOf(
        Triple("shape_thumb", "小图 6", SdShape.thumb),
        Triple("shape_extra_small", "extraSmall 8", SdShapes.extraSmall),
        Triple("shape_small", "卡片 12", SdShapes.small),
        Triple("shape_medium", "medium 16", SdShapes.medium),
        Triple("shape_large", "large 20", SdShapes.large),
        Triple("shape_extra_large", "面板 28", SdShapes.extraLarge),
        Triple("shape_group_first", "连组 首行", SdShape.connected(0, 3)),
        Triple("shape_group_middle", "连组 中间", SdShape.connected(1, 3)),
        Triple("shape_group_last", "连组 末行", SdShape.connected(2, 3)),
        Triple("shape_tile_left", "图片格 左", SdShape.tile(0, 3)),
        Triple("shape_tile_middle", "图片格 中", SdShape.tile(1, 3)),
        Triple("shape_tile_right", "图片格 右", SdShape.tile(2, 3)),
        Triple("shape_pill", "胶囊", CircleShape),
    )
    FlowRow(
        Modifier.fillMaxWidth().testTag("sample_shape_swatches"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        shapes.forEach { (tag, name, shape) ->
            Box(
                Modifier.size(44.dp).clip(shape)
                    .background(SampleImages.colorFor("sample://swatch/" + tag))
                    .border(1.dp, MaterialTheme.colorScheme.outline, shape)
                    .testTag(tag)
                    .semantics { contentDescription = "形状 " + name },
            )
        }
    }
}

/** 颜色角色（表 2）：主操作、选中、几层底色、失败与它的字 */
@Composable
private fun ColourSwatches() {
    val c = MaterialTheme.colorScheme
    val swatches: List<Triple<String, String, Color>> = listOf(
        Triple("colour_primary", "primary", c.primary),
        Triple("colour_on_primary", "onPrimary", c.onPrimary),
        Triple("colour_secondary_container", "选中 secondaryContainer", c.secondaryContainer),
        Triple("colour_on_secondary_container", "选中的字", c.onSecondaryContainer),
        Triple("colour_surface", "页面 surface", c.surface),
        Triple("colour_surface_container_high", "surfaceContainerHigh", c.surfaceContainerHigh),
        Triple("colour_surface_variant", "surfaceVariant", c.surfaceVariant),
        Triple("colour_on_surface", "正文 onSurface", c.onSurface),
        Triple("colour_on_surface_variant", "次要文字", c.onSurfaceVariant),
        Triple("colour_outline", "outline", c.outline),
        Triple("colour_outline_variant", "细边 outlineVariant", c.outlineVariant),
        Triple("colour_error_container", "失败 errorContainer", c.errorContainer),
        Triple("colour_on_error_container", "失败里的字", c.onErrorContainer),
    )
    Row(Modifier.fillMaxWidth().testTag("sample_colour_swatches"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        swatches.forEach { (tag, name, colour) ->
            Box(
                Modifier.weight(1f).height(32.dp).clip(MaterialTheme.shapes.extraSmall)
                    .background(colour)
                    .border(1.dp, c.outlineVariant, MaterialTheme.shapes.extraSmall)
                    .testTag(tag)
                    .semantics { contentDescription = "颜色 " + name },
            )
        }
    }
}
