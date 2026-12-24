package io.github.deserthouse.sdgun.feature.community

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.designsystem.SdShape
import io.github.deserthouse.sdgun.core.designsystem.groupTitle
import io.github.deserthouse.sdgun.core.model.UiState
import io.github.deserthouse.sdgun.data.repository.BoardBrief
import io.github.deserthouse.sdgun.data.repository.BoardDetails
import io.github.deserthouse.sdgun.data.repository.BoardRepository

/**
 * 社区页（G2-A03）：板块树全渲染（分组标题 + 板块行：图标 / 名称 / 第二行）+ 页首「我的板块」横滑一组。
 * circleTree + userCircleList 数据（G2-A03 实测：5 组/板块 fid=type_value）。
 *
 * 批 A2 / A-16：此前只画得出板块名——游客的板块树里简介和「今日」全是空的，这两样在板块详情（forumDetail）里，
 * 所以每个板块行滚动到时自己去取（见 BoardDetailStore）。「我的板块」只给登录态看，游客不显示这一组。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommunityPage(
    state: UiState<List<BoardRepository.Group>>,
    /** 「我的板块」接口的行。null = 游客（不显示页首那一组）；空表 = 登录了但一个都没加入 */
    myBoards: List<BoardRepository.Board>?,
    onOpenBoard: (Long, String) -> Unit,
    /** 整面的失败那一回「重试」（批 V2：失败面有下一步才给动作）。函数类型参数不放末尾 */
    onRetry: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // Q7（Expanded 多列）：布局矩阵 1 列 <600dp / 2 列 600-839 / 3 列 >=840
    val widthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val columns = communityColumns(widthDp)
    // R0-4（A31-S08）：顶栏归 TabShell（title="社区"），页内不再持有——双 topBar 结构根除
    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
    ) { padding ->
        when (state) {
            // 整面的状态走同一张脸（批 V2，审查报告 §三十四 34.2 表 2）：等待是骨架，失败是「原因 + 重试」
            is UiState.InitialLoading -> io.github.deserthouse.sdgun.core.designsystem.SkeletonList(
                rows = 6, modifier = Modifier.fillMaxSize().padding(padding),
            )

            is UiState.RetryableError -> Column(
                Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                io.github.deserthouse.sdgun.core.designsystem.StateFace(
                    io.github.deserthouse.sdgun.core.designsystem.StateKind.FAILED,
                    state.error,
                    actionLabel = "重试", onAction = onRetry,
                )
            }

            else -> {
                val groups = (state as? UiState.Data<*>)?.let {
                    @Suppress("UNCHECKED_CAST")
                    (it as UiState.Data<List<BoardRepository.Group>>).value
                } ?: emptyList()
                val mine = BoardRepository.stripBoards(myBoards, groups)
                val joined = BoardRepository.joinedFids(myBoards, groups)
                LazyColumn(
                    Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(vertical = 6.dp),
                ) {
                    // 批 A2 / A-16：登录态才有这一组（游客不显示）。整行宽，多列布局下也不拆
                    if (myBoards != null) {
                        item(key = "mine") { MyBoardsHeader(mine, onOpenBoard) }
                    }
                    groups.forEach { group ->
                        item(key = "gh_${group.id}") {
                            SectionTitle(group.name)
                        }
                        if (columns == 1) {
                            // 批 V2（A5，审查报告 §三十四 34.3）：同一组的行连成一组——连组的轮廓（外角 20、相邻角 4），
                            // 组内行距 2 dp、组间 20 dp；卡片不带高度、一圈细边。次序不变（没有真实的计数就不排热度）
                            itemsIndexed(group.boards, key = { _, b -> "b_${group.id}_${b.circleId}" }) { index, board ->
                                BoardRow(
                                    board,
                                    joined = board.fid in joined,
                                    connected = true,
                                    shape = SdShape.connected(index, group.boards.size),
                                    horizontalPadding = 12.dp,
                                    modifier = Modifier.padding(bottom = if (index == group.boards.lastIndex) 20.dp else 2.dp),
                                ) { onOpenBoard(board.fid, board.name) }
                            }
                        } else {
                            // Q7：宽屏多列（chunk 行布局；尾行占位补齐等宽）
                            group.boards.chunked(columns).forEachIndexed { ci, chunk ->
                                item(key = "gc_${group.id}_$ci") {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        chunk.forEach { board ->
                                            BoardRow(
                                                board,
                                                joined = board.fid in joined,
                                                horizontalPadding = 0.dp,
                                                modifier = Modifier.weight(1f),
                                            ) { onOpenBoard(board.fid, board.name) }
                                        }
                                        repeat(columns - chunk.size) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Q7：社区目录列数矩阵（纯函数，JVM 可测） */
fun communityColumns(widthDp: Int): Int = when {
    widthDp >= 840 -> 3
    widthDp >= 600 -> 2
    else -> 1
}

/**
 * 板块行第二行的文字（纯函数）：简介优先——详情里的，没有再用树里的；都没有显示「今日 N · 主题 M」。
 * 详情还没到、树里也是空的时候是空行：不编数字。2026-12-08 实测游客的板块树 19 个板块简介与今日全空，
 * 详情里 6 个有简介（如「本板块仅管理员可发帖」），其余有今日与主题数。
 */
internal fun boardSecondLine(tree: BoardRepository.Board, brief: BoardBrief?): String {
    val desc = brief?.description?.takeIf { it.isNotBlank() } ?: tree.description?.takeIf { it.isNotBlank() }
    if (desc != null) return desc
    val today = brief?.postToday?.takeIf { it.isNotBlank() } ?: tree.postToday?.takeIf { it.isNotBlank() }
    val threads = brief?.threadCount?.takeIf { it.isNotBlank() }
    return listOfNotNull(today?.let { "今日 $it" }, threads?.let { "主题 $it" }).joinToString(" · ")
}

/** 合成会话（调试包的假服务模式）的「我的板块」夹具：两个真实存在的板块，点得进去。
 *  第二行故意不带板块编号、只带圈子编号——按圈子编号在树里找得到（见 BoardRepository.resolveMyBoards） */
internal fun syntheticMyBoards(): List<BoardRepository.Board> = listOf(
    BoardRepository.Board(circleId = 162, fid = 153, name = "卫星区", iconUrl = null, description = null, postToday = null, isJoined = true),
    BoardRepository.Board(circleId = 185, fid = 0, name = "玩具交易区", iconUrl = null, description = null, postToday = null, isJoined = true),
)

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.groupTitle,
        // 分组标题不用强调色（批 V2，审查报告 §三十四 34.2 表 2）
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** 页首「我的板块」：板块图标横滑；一个都没有时如实写一句 */
@Composable
private fun MyBoardsHeader(mine: List<BoardRepository.Board>, onOpenBoard: (Long, String) -> Unit) {
    Column {
        SectionTitle("我的板块")
        if (mine.isEmpty()) {
            Text(
                "还没有加入的板块",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(mine, key = { "m_${it.fid}" }) { board ->
                    Column(
                        Modifier
                            .width(72.dp)
                            .clickable { onOpenBoard(board.fid, board.name) }
                            .padding(vertical = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        BoardIcon(url = board.iconUrl, fallbackName = board.name, description = "我的板块图标")
                        Spacer(Modifier.height(4.dp))
                        Text(
                            board.name,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoardRow(
    board: BoardRepository.Board,
    /** 已加入的板块行右侧标「已加入」（批 A2 / A-16） */
    joined: Boolean,
    modifier: Modifier = Modifier,
    /** Q7：多列网格由外层 Row 管水平留白，卡自身让 0（单列默认 12dp 维持原布局） */
    horizontalPadding: Dp = 12.dp,
    /** 批 V2（A5）：单列时同一组的行连成一组（轮廓由调用方给），行距由调用方给、卡片自己不再留上下边距 */
    connected: Boolean = false,
    shape: Shape = MaterialTheme.shapes.small,
    /** 函数类型参数置末尾（trailing lambda 语义；教训条 5） */
    onClick: () -> Unit,
) {
    // 批 A2 / A-16：第二行要的简介 / 统计在板块详情里，滚动到这一行才取；十分钟内不重取
    var brief by remember(board.fid) { mutableStateOf<BoardBrief?>(null) }
    LaunchedEffect(board.fid) { brief = BoardDetails.get(board.fid) }
    BoardRowContent(
        name = board.name, secondLine = boardSecondLine(board, brief), iconUrl = board.iconUrl, joined = joined,
        modifier = modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = if (connected) 0.dp else 3.dp),
        connected = connected, shape = shape, onClick = onClick,
    )
}

/**
 * 板块行本身，不取数（批 V2 起与取数的那一层分开）：社区目录的行与调试包的设计样本页共用。
 * [connected]：连组里的一行——不带高度、一圈 1 dp 的细边；网格里的卡照旧
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BoardRowContent(
    name: String,
    secondLine: String,
    iconUrl: String?,
    joined: Boolean,
    modifier: Modifier = Modifier,
    connected: Boolean = false,
    shape: Shape = MaterialTheme.shapes.small,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = shape,
        elevation = CardDefaults.cardElevation(defaultElevation = if (connected) 0.dp else 1.dp),
        border = if (connected) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A24-07 板块行真实化：icon_url 有则加载真图，否则保留语义占位
            BoardIcon(url = iconUrl, fallbackName = name)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                // 第二行始终占一行高：详情到了行高不跳
                Text(secondLine, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    minLines = 1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (joined) {
                Spacer(Modifier.width(8.dp))
                Text("已加入", style = MaterialTheme.typography.labelSmall,
                    // 状态标签不用强调色（批 V2，审查报告 §三十四 34.2 表 2）
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * 板块图标（批 V2 起是 40 dp，原 48；角是卡片的 12）：取到真图就画；没给地址、或取不到（个别图标在服务器上本来就是 404）才退回板块名首字。
 * 地址规范化与缓存在 core.image——此前直接拿原始地址去取，站点域名下的明文地址全被应用自己拦掉（A-02）。
 */
@Composable
fun BoardIcon(url: String?, fallbackName: String = "", description: String = "板块图标") {
    val shape = MaterialTheme.shapes.small
    io.github.deserthouse.sdgun.core.image.RemoteImage(
        url = url,
        modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceVariant, shape),
        shape = shape,
        contentDescription = description,
        maxEdge = 256,
    ) {
        Text(
            // R5（V01/N5）：占位=板块名首字符（语义化，替换重复「板块」二字）
            fallbackName.take(1).ifBlank { "版" },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
