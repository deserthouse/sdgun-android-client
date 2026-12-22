package io.github.deserthouse.sdgun.feature.feed

import io.github.deserthouse.sdgun.data.repository.ChannelPage
import io.github.deserthouse.sdgun.data.repository.FeedApi
import io.github.deserthouse.sdgun.data.repository.NewsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 聚焦页的一级页签：官方客户端首页的四个，次序同 `index/v2/index/pages` 的 index_fragment（2026-12-09、12-13 两遍取的都是
 * 这四个）。「聚焦」「聚焦NERF」是带分类的自定义频道（`channelConfigById` 的频道 6、9），「今日热议」「本周最热」各自就是一路信息流。
 * 批 4：两端频道一比一对齐官方（审查报告 §二十五）。
 *
 * [label] 是站点给的页签名，写成常量、不在运行时取配置接口（首屏不多一个请求）；上机检查 av26 A 组拿活的接口对屏上，
 * 不拿这里的常量对界面。
 */
enum class FocusTab(val label: String) {
    FOCUS("聚焦"),
    NERF("聚焦NERF"),
    HOT_TODAY("今日热议"),
    HOT_WEEK("本周最热");

    /** 进到这个页签时先看的那一路：带分类的是第一个分类，其余是它自己那一路 */
    val firstFeed: FocusChannel get() = FocusChannel.entries.first { it.tab == this }
}

/**
 * 聚焦页的九路信息流。频道即 mag1 的信息流分类，与论坛板块（fid）是两套体系，ID 不互换。
 *
 * - [tab]：这一路在哪个一级页签下面。
 * - [catId]：信息流分类。1 ~ 7 是分类（2026-10-22 游客探针逐项实测有内容，2026-12-13 复核首页各 20 ~ 24 条，引导入门 1 条）；
 *   106、79 是今日热议、本周最热，只走 v3 的接口（[FeedApi]）。
 * - [label]：站点在官方客户端里给这一路起的页签名——分类是 `channelConfigById`（频道 6、9）的 `cat_name`，两个单列表的页签
 *   取 `index/pages` 的页签名（上机检查 av18 B1b、av26 A 组拿这些接口对屏上的页签）。接口自己的分类名（infoListByCatId 的
 *   cat_name）更长：无余在用 / 射击娱乐今日新帖 / 玩具交易区 / 卫星 / 新时代软弹发射器。
 *
 * 沿革：2026-10 ~ 12-09 这里写的是「最新 / 晒照 / 市场 / 装备 / 求助」——自己起的名字；12-09（安卓 2.6.1）换成站点的页签名；
 * 12-13（批 4）按官方的结构重排——「聚焦」的第五个分类由 NERF讨论 换成 引导入门，NERF讨论与 NERF交易 归「聚焦NERF」，
 * 再加「今日热议」「本周最热」两个单列表的页签。
 */
enum class FocusChannel(val tab: FocusTab, val catId: Int, val label: String) {
    // 聚焦：频道 6 的五个分类
    WUYU(FocusTab.FOCUS, 1, "无余"),
    TODAY_NEW(FocusTab.FOCUS, 2, "今日新帖"),
    TRADE(FocusTab.FOCUS, 3, "玩具交易"),
    SATELLITE(FocusTab.FOCUS, 4, "卫星"),
    GUIDE(FocusTab.FOCUS, 7, "引导入门"),
    // 聚焦NERF：频道 9 的两个分类
    NERF(FocusTab.NERF, 5, "NERF讨论"),
    NERF_TRADE(FocusTab.NERF, 6, "NERF交易"),
    // 单列表的页签
    HOT_TODAY(FocusTab.HOT_TODAY, 106, "今日热议"),
    HOT_WEEK(FocusTab.HOT_WEEK, 79, "本周最热");

    /** 这一路走哪个版本的信息流接口 */
    val api: FeedApi = FeedApi.forCat(catId)

    /** 同一个一级页签下面的各路（次序同上）；单列表的页签只有它自己。写成取值时才算：枚举值初始化的时候 entries 还没建好 */
    val siblings: List<FocusChannel> get() = entries.filter { it.tab == tab }

    companion object {
        fun byCatId(id: Int): FocusChannel = entries.firstOrNull { it.catId == id } ?: WUYU
    }
}

/**
 * 点一个一级页签之后该看哪一路（纯函数，界面照这个执行）：这个页签上回看过的那一路还在，就回到它；没看过（或不属于这个页签了）
 * 从第一路开始。
 *
 * | 上回看过的 | 点的页签 | 结果 |
 * | --- | --- | --- |
 * | 卫星（聚焦） | 聚焦NERF | NERF讨论（这个页签的第一路） |
 * | NERF交易（聚焦NERF） | 聚焦NERF | NERF交易（回到上回那一路） |
 * | null（第一次进） | 今日热议 | 今日热议 |
 * | 卫星（聚焦） | 聚焦 | 卫星 |
 */
internal fun nextFeedOnTab(lastSeen: FocusChannel?, tab: FocusTab): FocusChannel =
    lastSeen?.takeIf { it.tab == tab } ?: tab.firstFeed

/**
 * 聚焦页 Repository：频道内容流的单一事实源。
 * 失败与合法空页沿 NewsRepository 的 [ChannelPage] 分开（A-18）。
 * 走 v2 还是 v3 由 [FeedApi] 按 catId 定（今日热议、本周最热在 v3）。
 */
class FocusRepository {

    suspend fun loadChannel(catId: Int, page: Int): ChannelPage =
        withContext(Dispatchers.IO) {
            NewsRepository.fetchPage(catId, page)
        }
}
