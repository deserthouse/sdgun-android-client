package io.github.deserthouse.sdgun.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 关于的文案只维护这一份（批 V1-b，审查报告 §二十八.4 第 6 条）：关于页与设置页的「关于」卡都从这里取——
 * 此前两处各写一套，设置页写「AI 辅助编写」、关于页写「全部由 AI 编写」；设置页写「不上传任何数据」，同页又列着用户主动上传要经过的主机。
 * 主机清单对着源码逐个核过（2026-12-08）；以后接入新的主机，这里同步写。
 */
internal object AboutCopy {
    /** AI 使用声明 */
    const val AI_STATEMENT =
        "本客户端的代码全部由 AI 编写，人类负责需求提出、方案审批与验收。本项目不含任何人类编写的代码成分。"

    /** 关于本应用（不含 AI 那一句，见 [AI_STATEMENT]）。原来这页另有一张「数据源」卡，说的是同一件事——并了进来 */
    const val ABOUT_APP =
        "SDGun 论坛的第三方客户端，不是官方应用，与 SDGun 及其运营方没有关联。" +
            "列表、帖子、消息等页面由应用自己绘制，通过论坛的官方接口读取和提交数据——登录、发帖、回复、点赞与官方 App " +
            "用的是同一套接口，只在你主动操作时发出；" +
            "论坛的其它网页（个人空间、搜索等）和站内 H5 页面直接显示论坛网页。" +
            "按现状提供（AS IS），开发者不承担任何责任。"

    /** 数据说明：应用自己不收集；用户主动发的内容直接交给论坛 */
    const val DATA_NOTE =
        "本应用没有自己的服务器，自己不收集、不主动上传任何数据；登录凭据只保存在本机。" +
            "你主动发帖、回复、点赞、上传时，内容直接提交给论坛（图片和视频经七牛云转存）。" +
            "应用会连接的主机：\n" +
            "· app.sdgun.com.cn、mag1.sdgun.net：论坛接口（列表、帖子、发帖与回复、用户、消息、资讯）与站内的网页（公告、每日任务这一类）\n" +
            "· bbs.sdgun.com.cn：论坛网页与帖子里的附件\n" +
            "· shuidan.app1.magcloud.net：站方放在 magcloud 上的 H5 页面（聚焦页「常用工具」里的打卡签到等），在应用内的网页里打开\n" +
            "· picapp.sdgun.net、sdgun.ymgames.com.cn：图片（图片地址由接口给出，也可能来自别的图床）\n" +
            "· uc.qbox.me、upload.qiniup.com：发帖、回复时上传图片和视频要经过七牛云\n" +
            "· api.github.com：只在你点「检查更新」时发一次不带任何信息的请求\n" +
            "「商城」（vmall.hhg365.cn）是官方的外链，交给系统浏览器打开，应用自己不连接它。" +
            "最近访问的板块、阅读记录、草稿只保存在本机，「清缓存」不动它们。"

    /** 设置页「关于」卡里的两句：全文在关于页。第一版包把全文也搬到了设置卡上，同一句话在两处各印一遍（2026-12-22 上机看页面） */
    const val ABOUT_BRIEF = "第三方客户端，不是官方应用。数据怎么走、开源许可见「关于此客户端」。"
    const val DATA_BRIEF = "没有自己的服务器，不收集、不主动上传数据。会连接的主机清单见「关于此客户端」。"
}

/**
 * A3-5/X5-2：关于页（版本 + AI 使用声明 + 关于本应用 + 数据说明 + 许可）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutPage(
    onBack: () -> Unit,
    versionName: String,
    versionCode: Int,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("关于") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        // 批 4R-b（审查报告 §二十七 F10）：页面要能滚——此前是一个不滚动的 Column，小屏 / 大字号下最后两段看不到
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("SDGun 客户端", style = MaterialTheme.typography.headlineSmall)
            Text(
                "版本 $versionName (code $versionCode)",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            // 「数据源」那张卡（「本客户端通过 SDGun 社区官方接口读取内容，不是官方出品……」）2026-12-22 并进「关于本应用」：
            // 两张卡说的是同一件事，批 A2 / A-13 改过的那句「只在你主动操作时发出」保留在那里
            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("AI 使用声明", style = MaterialTheme.typography.titleSmall)
                    Text(AboutCopy.AI_STATEMENT, style = MaterialTheme.typography.bodySmall)
                }
            }

            // 批 V1-b：这两段原来只在设置页的「关于」卡里；全文收进 AboutCopy 放在这里，设置页只留一句话的摘要
            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("关于本应用", style = MaterialTheme.typography.titleSmall)
                    Text(AboutCopy.ABOUT_APP, style = MaterialTheme.typography.bodySmall)
                }
            }

            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("数据说明", style = MaterialTheme.typography.titleSmall)
                    Text(AboutCopy.DATA_NOTE, style = MaterialTheme.typography.bodySmall)
                }
            }

            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("开源许可", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "• Kotlin / Jetpack Compose / Material 3 (Apache 2.0)\n" +
                            "• Media3 ExoPlayer (Apache 2.0)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            Text(
                "本项目仅为个人学习用途，与 SDGun 社区官方无关。\n" +
                    "所有内容版权归原网站及作者所有。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
