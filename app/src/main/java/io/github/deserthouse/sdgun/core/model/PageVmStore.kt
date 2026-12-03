package io.github.deserthouse.sdgun.core.model

/**
 * 页面 ViewModel 的 Activity 级持有者（A-22）：按编号记住最近打开的 [max] 页。
 * 放在导航图之外——进了下一页再返回时数据、翻页游标、筛选都还在。此前板块页、帖子页每次返回都从头组合，
 * 数据从第 1 页重拉，恢复出来的滚动位置落在不够长的列表上，被挤到第 1 页末尾（Codex 2026-12-01 实测下移 905 px）。
 * 超过 [max] 页时淘汰最久没打开的；被淘汰的那页下次返回会重取，退回旧表现，不会出错。
 */
class PageVmStore<K : Any, V : Any>(private val max: Int) {
    // accessOrder=true：读也算一次访问，淘汰的是最久没打开的
    private val pages = LinkedHashMap<K, V>(16, 0.75f, true)

    @Synchronized
    fun getOrCreate(key: K, create: () -> V): V {
        val vm = pages.getOrPut(key, create)
        while (pages.size > max) {
            pages.remove(pages.keys.first())
        }
        return vm
    }

    @Synchronized
    fun size(): Int = pages.size
}
