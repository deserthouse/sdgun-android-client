package io.github.deserthouse.sdgun.feature.community

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.model.UiState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.deserthouse.sdgun.data.repository.BoardRepository

/**
 * 社区页（G2-A03）：板块树全渲染（分组卡+板块行：图标/名称/统计）+我的板块横滑。
 * circleTree + userCircleList 数据（G2-A03 实测：5 组/板块 fid=type_value）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommunityPage(
    state: UiState<List<BoardRepository.Group>>,
    myBoards: List<BoardRepository.Board>,
    onOpenBoard: (Long, String) -> Unit,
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
            is UiState.InitialLoading -> Column(
                Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) { Text("加载中…", style = MaterialTheme.typography.bodyLarge) }

            is UiState.RetryableError -> Column(
                Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(state.error, style = MaterialTheme.typography.bodyLarge)
            }

            else -> {
                val groups = (state as? UiState.Data<*>)?.let {
                    @Suppress("UNCHECKED_CAST")
                    (it as UiState.Data<List<BoardRepository.Group>>).value
                } ?: emptyList()
                LazyColumn(
                    Modifier.fillMaxSize().padding(padding),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp),
                ) {
                    groups.forEach { group ->
                        item(key = "gh_${group.id}") {
                            Text(
                                group.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        if (columns == 1) {
                            items(group.boards, key = { "b_${it.circleId}" }) { board ->
                                BoardRow(board) { onOpenBoard(board.fid, board.name) }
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
                                                horizontalPadding = 0.dp,
                                                modifier = Modifier.weight(1f),
                                            ) { onOpenBoard(board.fid, board.name) }
                                        }
                                        repeat(columns - chunk.size) {
                                            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoardRow(
    board: BoardRepository.Board,
    modifier: Modifier = Modifier,
    /** Q7：多列网格由外层 Row 管水平留白，卡自身让 0（单列默认 12dp 维持原布局） */
    horizontalPadding: androidx.compose.ui.unit.Dp = 12.dp,
    /** 函数类型参数置末尾（trailing lambda 语义；教训条 5） */
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 3.dp),
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A24-07 板块行真实化：icon_url 有则加载真图，否则保留语义占位
            BoardIcon(url = board.iconUrl, fallbackName = board.name)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(board.name, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                board.description?.let {
                    Spacer(Modifier.height(2.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            board.postToday?.let {
                Text("今日 $it", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * 板块图标：取到真图就画；没给地址、或取不到（个别图标在服务器上本来就是 404）才退回板块名首字。
 * 地址规范化与缓存在 core.image——此前直接拿原始地址去取，站点域名下的明文地址全被应用自己拦掉（A-02）。
 */
@Composable
fun BoardIcon(url: String?, fallbackName: String = "") {
    val shape = RoundedCornerShape(10.dp)
    io.github.deserthouse.sdgun.core.image.RemoteImage(
        url = url,
        modifier = Modifier.size(48.dp).background(MaterialTheme.colorScheme.surfaceVariant, shape),
        shape = shape,
        contentDescription = "板块图标",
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