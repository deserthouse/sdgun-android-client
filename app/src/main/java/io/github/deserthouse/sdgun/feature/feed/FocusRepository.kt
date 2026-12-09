package io.github.deserthouse.sdgun.feature.feed

import io.github.deserthouse.sdgun.data.repository.ChannelPage
import io.github.deserthouse.sdgun.data.repository.NewsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 聚焦页频道模型：五个信息流分类（cat_id 1 ~ 5；2026-10-22 游客探针逐项实测有内容，2026-12-09 复核各 20 ~ 24 条）。
 * 频道即 mag1 的信息流分类，与论坛板块（fid）是两套体系，ID 不互换。
 *
 * [label] 是站点在官方客户端里给这个分类起的页签名——`channelConfigById`：频道 6「引导入门」和频道 9「NERF频道」
 * 两个自定义频道的 info_config（上机检查 av18 B1b 拿这个接口对屏上的频道条）。接口自己的分类名（infoListByCatId 的
 * cat_name）更长：无余在用 / 射击娱乐今日新帖 / 玩具交易区 / 卫星 / 新时代软弹发射器。
 * 2026-10 ~ 12-09 这里写的是「最新 / 晒照 / 市场 / 装备 / 求助」——自己起的名字，「求助」那一栏装的是软弹（NERF）讨论
 * （对照官方清单打勾，审查报告 §十七 D1）。
 */
enum class FocusChannel(val catId: Int, val label: String) {
    WUYU(1, "无余"),
    TODAY_NEW(2, "今日新帖"),
    TRADE(3, "玩具交易"),
    SATELLITE(4, "卫星"),
    NERF(5, "NERF讨论");

    companion object {
        fun byCatId(id: Int): FocusChannel = entries.firstOrNull { it.catId == id } ?: WUYU
    }
}

/**
 * 聚焦页 Repository：频道内容流的单一事实源。
 * 失败与合法空页沿 NewsRepository 的 [ChannelPage] 分开（A-18）。
 */
class FocusRepository {

    suspend fun loadChannel(catId: Int, page: Int): ChannelPage =
        withContext(Dispatchers.IO) {
            NewsRepository.fetchPage(catId, page)
        }
}
