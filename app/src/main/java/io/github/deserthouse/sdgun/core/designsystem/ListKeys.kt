package io.github.deserthouse.sdgun.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * 给懒列表的每一行配一个不重复的 key（2026-12-10，独立复审 R7-01）。
 *
 * Compose 的列表要求同一份列表里 key 不重复，重复即抛异常——而接口给的行不保证唯一：两篇同标题的收藏、
 * 两条同标题同摘要的通知、两个同名的圈子。原来的 key 直接取自数据字段，撞上就崩。
 *
 * 重复的 key 后面加「#下标」：第一条留原名，第二条起是「原名#1」「原名#2」……。加了后缀还撞的
 * （数据里本来就有叫「原名#1」的）再加一撇，直到不重复。没有重复的列表原样返回。
 * 纯函数，JVM 反例见 ListKeysTest。
 */
object ListKeys {
    fun <T> of(items: List<T>, keyOf: (T) -> String): List<String> {
        val base = items.map(keyOf)
        val given = HashMap<String, Int>() // 每个原名到这一行为止给出去几次
        val used = HashSet<String>(base.size)
        return base.mapIndexed { i, k ->
            val nth = (given[k] ?: 0) + 1 // 到这一行为止这个原名出现了几次
            given[k] = nth
            var candidate = if (nth == 1) k else "$k#$i"
            while (!used.add(candidate)) candidate += "'"
            candidate
        }
    }
}

/** [ListKeys.of] 的组合侧写法：列表没换就不重算（key 稳定，滚动的位置才认得出来） */
@Composable
fun <T> rememberListKeys(items: List<T>, keyOf: (T) -> String): List<String> =
    remember(items) { ListKeys.of(items, keyOf) }
