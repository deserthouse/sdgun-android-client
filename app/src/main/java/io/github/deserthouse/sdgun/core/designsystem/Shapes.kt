package io.github.deserthouse.sdgun.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * 形状角色（批 V2，审查报告 §三十四 34.2 表 1）。
 *
 * M3 的五档之外还有三种「看它在组里的位置」才定得下来的形状，写成纯函数（JVM 可测）：
 * - [thumb]：引用块、回复的缩略图、表情格、骨架格这类内容里的小图，6 dp；
 * - [connected]：连组的一行——同一组的行挨着排，首尾是外角、相邻处是小角；
 * - [tile]：一排图片格里的一格——最左和最右的角是外角，中间的是小角。
 * 胶囊一律用 `CircleShape`。
 */
object SdShape {

    /** 内容里的小图：引用块、缩略图、表情格、骨架格 */
    val thumb = RoundedCornerShape(6.dp)

    /** 连组轮廓的外角与相邻角 */
    val GROUP_OUTER = 20.dp
    val GROUP_INNER = 4.dp

    /** 一排图片格的外角与内角 */
    val TILE_OUTER = 12.dp
    val TILE_INNER = 4.dp

    /**
     * 连组的一行：[position] 从 0 数，[size] 是这一组有几行。
     * 首行的上两个角、末行的下两个角是外角，其余是相邻角；只有一行时四个角都是外角。
     * 越界的下标按两头算（-1 当第一行，超出当末行），组里没有行时按一行算。
     */
    fun connected(position: Int, size: Int): RoundedCornerShape {
        val n = size.coerceAtLeast(1)
        val i = position.coerceIn(0, n - 1)
        val top = if (i == 0) GROUP_OUTER else GROUP_INNER
        val bottom = if (i == n - 1) GROUP_OUTER else GROUP_INNER
        return RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom)
    }

    /** 一排图片格里的一格：[position] 从 0 数，[count] 是这一排有几格。首格的左边、末格的右边是外角，其余是内角 */
    fun tile(position: Int, count: Int): RoundedCornerShape {
        val n = count.coerceAtLeast(1)
        val i = position.coerceIn(0, n - 1)
        val left = if (i == 0) TILE_OUTER else TILE_INNER
        val right = if (i == n - 1) TILE_OUTER else TILE_INNER
        return RoundedCornerShape(topStart = left, topEnd = right, bottomEnd = right, bottomStart = left)
    }
}
