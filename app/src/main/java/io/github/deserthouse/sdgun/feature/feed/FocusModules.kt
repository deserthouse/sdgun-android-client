package io.github.deserthouse.sdgun.feature.feed

import io.github.deserthouse.sdgun.core.navigation.Target
import io.github.deserthouse.sdgun.core.navigation.TargetParser
import io.github.deserthouse.sdgun.web.UrlRules
import io.github.deserthouse.sdgun.core.network.SdApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 聚焦页的官方模块（批 5，审查报告 §三十八 38.2）：官方客户端在「聚焦」「聚焦NERF」两个页签上、信息流上面画的那几块。
 * 运行时按站点的频道配置（`channelConfigById` 的 `operative_config`）决定有哪几块、什么次序——站点换了轮播位、加了横幅，
 * 客户端不用改。这里画得来的四种：图片轮播、常用工具、横幅、公告；其余类型跳过。哪一块取不到内容就不画
 * （空着的轮播位、没有项的横幅），别的照画。
 */
sealed class FocusModule {
    /** 在站点配置里的次序：列表项的 key 与画的次序都用它 */
    abstract val order: Int

    /** 图片轮播。[ratio] 是宽比高，按官方给这个槽位定的（PicSlide 的 style 与 show_type_select，见 [FocusModuleParser.carouselHeightOverWidth]），不按图 */
    data class Carousel(override val order: Int, val place: String, val ratio: Float, val items: List<CarouselItem>) : FocusModule()

    /** 常用工具：一排四个 +「全部」 */
    data class Tools(override val order: Int, val tools: List<ModuleTool>) : FocusModule()

    /** 横幅：只画第一项的图，不写后台的名字（那一项的 name 是「横幅组件」） */
    data class Banner(override val order: Int, val pic: String, val ratio: Float, val link: String) : FocusModule()

    /** 公告：一条一行，[items] 轮着上滚 */
    data class Notice(override val order: Int, val icon: String?, val items: List<NoticeItem>) : FocusModule()
}

/** 轮播的一张。[pic] 是图床上原图的地址（pic_arr 第一项的 url） */
data class CarouselItem(val id: String, val title: String, val pic: String?, val link: String)

/** 一项工具（常用工具与「全部」面板同一个形状） */
data class ModuleTool(val title: String, val pic: String?, val link: String)

/** 一条公告：标题 + 进帖子的地址 */
data class NoticeItem(val id: String, val title: String, val link: String)

/** 带官方模块的页签 → 它的频道。官方首页就是这么配的（`index/pages`，2027-01-01 取的）：聚焦 = 频道 6、聚焦NERF = 频道 9；
 *  今日热议、本周最热各自就是一路信息流（106、79），没有模块 */
internal val FocusTab.moduleChannelId: Int?
    get() = when (this) {
        FocusTab.FOCUS -> 6
        FocusTab.NERF -> 9
        else -> null
    }

/** 配置里挑出来的模块（内容还没取）。[how] 是高÷宽，照官方的算法 */
internal sealed class ModuleSpec {
    abstract val order: Int

    data class Carousel(override val order: Int, val place: String, val how: Float) : ModuleSpec()
    data class Tools(override val order: Int) : ModuleSpec()
    data class Banner(override val order: Int, val pic: String, val how: Float, val link: String) : ModuleSpec()
    data class Notice(override val order: Int, val icon: String?, val source: Int, val limit: Int) : ModuleSpec()
}

/**
 * 模块这一族的解析与尺寸算法，全部是纯函数（JVM 可测）。字段的形态是 2027-01-01 以游客身份取的那几份回答
 * （审查报告 §三十八 38.1）：配置的 `data.operative_config` 是数组；轮播的图在 `list[].pic_arr[0].url`
 * （`pic` 字段是附件编号，不是地址）；工具的 `link` 有绝对地址、`/mag/…` 相对地址、`shuidan://` 三种。
 */
internal object FocusModuleParser {
    private const val HOST = "https://mag1.sdgun.net"
    const val CONFIG_URL = "$HOST/mag/info/v3/channel/channelConfigById?channel_id="
    const val CAROUSEL_URL = "$HOST/mag/operative/v1/ad/listNotEndByPlace?place="
    const val NOTICE_URL = "$HOST/mag/info/v3/info/infoListByCatId?cat_id="
    const val TOOLS_DEFAULT_URL = "$HOST/mag/config/v1/Tools/toolsDefaultGetFour"
    const val TOOLS_ALL_URL = "$HOST/mag/config/v1/Tools/toolsAllGet"

    /** 「全部工具」那一项（`magapp://toollist`）在官方里是打开这一页的入口，面板里不列它自己 */
    const val TOOL_LIST_LINK = "magapp://toollist"

    private fun json(body: String): JSONObject? = runCatching { JSONObject(body) }.getOrNull()

    /** 字符串字段：空的、站点写「null」的、缺的都算没有 */
    private fun str(o: JSONObject, key: String): String? =
        o.optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }

    /** 数字字段：站点把空值写成空串（配置里 `sh = ''`）时取不成，连同缺的一律当 0 */
    private fun int(o: JSONObject, key: String): Int = runCatching { o.optInt(key) }.getOrNull() ?: 0

    /**
     * 配置正文 → 要画的模块（次序照配置）。`show=false` 的不画；不认识的类型跳过；缺关键字段的（轮播没有 place、
     * 公告没有 source、横幅没有图）也跳过。正文不是 JSON、或没有 `operative_config` 数组回 null——那是「没取到」，不是「没有模块」。
     */
    fun specs(configBody: String): List<ModuleSpec>? {
        val arr = json(configBody)?.optJSONObject("data")?.optJSONArray("operative_config") ?: return null
        val out = ArrayList<ModuleSpec>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            if (!m.optBoolean("show", true)) continue
            when (str(m, "_type")) {
                "pic_slide" -> {
                    val place = str(m, "place") ?: continue
                    val how = carouselHeightOverWidth(
                        int(m, "show_type_select"), int(m, "style"), int(m, "sh"), int(m, "sw"),
                    )
                    out += ModuleSpec.Carousel(i, place, how)
                }
                "user_tool" -> out += ModuleSpec.Tools(i)
                "banner_component" -> {
                    val first = m.optJSONArray("items")?.optJSONObject(0) ?: continue
                    val pic = str(first, "pic") ?: continue
                    out += ModuleSpec.Banner(
                        i, pic,
                        bannerHeightOverWidth(str(m, "style"), int(m, "custom_width_ratio"), int(m, "custom_height_ratio")),
                        str(first, "link") ?: "",
                    )
                }
                "rolling_notice" -> {
                    val source = int(m, "source")
                    if (source <= 0) continue
                    out += ModuleSpec.Notice(i, str(m, "pic_tburl"), source, int(m, "limit").coerceAtLeast(1))
                }
                // 官方的别的组件这里不画
                else -> {}
            }
        }
        return out
    }

    /**
     * 轮播槽位的高÷宽，照官方 `PicSlideColorDataView.setViewStyle` 的表（jadx 源码，2027-01-01 读的）：
     * `show_type_select` 为 3 时 style 1 / 2 / 3 / 5 = 156/328、111/328、68/328、自定（sh/sw，缺省同 style 1）；
     * 为 2 时 164/345、117/345、67/345、自定；其余（含 1）7/16、5/16、3/16、自定。style 是别的数按 1 算。
     * 眼下站点的两个轮播位是 style 2 与 3、`show_type_select` 1 → 5:16 与 3:16。
     */
    fun carouselHeightOverWidth(showTypeSelect: Int, style: Int, sh: Int, sw: Int): Float {
        val (h, w) = when (showTypeSelect) {
            3 -> when (style) {
                2 -> 111 to 328
                3 -> 68 to 328
                5 -> if (sh > 0 && sw > 0) sh to sw else 156 to 328
                else -> 156 to 328
            }
            2 -> when (style) {
                2 -> 117 to 345
                3 -> 67 to 345
                5 -> if (sh > 0 && sw > 0) sh to sw else 164 to 345
                else -> 164 to 345
            }
            else -> when (style) {
                2 -> 5 to 16
                3 -> 3 to 16
                5 -> if (sh > 0 && sw > 0) sh to sw else 7 to 16
                else -> 7 to 16
            }
        }
        return if (w <= 0) 7f / 16f else h.toFloat() / w
    }

    /**
     * 横幅的高÷宽，照官方 `BannerDataView`（同上）：style "1" = 1:1、"2" = 3:4、"3" = 9:16、"4" = 1:4、"5" = 1:5、
     * "6" = 自定（custom_height_ratio ÷ custom_width_ratio，缺一个按 1:4）；别的、空的按 1:4。眼下站点的是 "5"。
     */
    fun bannerHeightOverWidth(style: String?, widthRatio: Int, heightRatio: Int): Float = when (style) {
        "1" -> 1f
        "2" -> 3f / 4f
        "3" -> 9f / 16f
        "4" -> 1f / 4f
        "5" -> 1f / 5f
        "6" -> if (widthRatio > 0 && heightRatio > 0) heightRatio.toFloat() / widthRatio else 1f / 4f
        else -> 1f / 4f
    }

    /** 轮播位的回答（`list` 数组）→ 要画的几张：没有图的那几张不画（`pic_arr` 空的，站点没给地址）。不是 JSON 回 null */
    fun carouselItems(body: String): List<CarouselItem>? {
        val arr = json(body)?.optJSONArray("list") ?: return null
        val out = ArrayList<CarouselItem>()
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            val pic = it.optJSONArray("pic_arr")?.optJSONObject(0)?.let { p -> str(p, "url") } ?: continue
            out += CarouselItem(str(it, "id") ?: "", str(it, "title") ?: "", pic, str(it, "link") ?: "")
        }
        return out
    }

    /** 公告的回答（信息流那一族的 `list`）→ 前 [limit] 条：没有标题的不算。不是 JSON 回 null */
    fun noticeItems(body: String, limit: Int): List<NoticeItem>? {
        val arr = json(body)?.optJSONArray("list") ?: return null
        val out = ArrayList<NoticeItem>()
        for (i in 0 until arr.length()) {
            val n = arr.optJSONObject(i) ?: continue
            val title = str(n, "title") ?: continue
            out += NoticeItem(str(n, "id") ?: "", title, str(n, "link") ?: "")
        }
        return out.take(limit.coerceAtLeast(1))
    }

    /** 常用工具（`toolsDefaultGetFour` 的 `list`）：没有标题的不算。不是 JSON 回 null */
    fun defaultTools(body: String): List<ModuleTool>? = toolsOf(json(body)?.optJSONArray("list"))

    /**
     * 全部工具（`toolsAllGet` 的 `data.all[].items`，各组接起来）：没有标题的不算，「全部工具」自己那一项不列
     * （2027-01-01：接口 14 项 → 13 项）。不是 JSON、没有 all 回 null
     */
    fun allTools(body: String): List<ModuleTool>? {
        val groups = json(body)?.optJSONObject("data")?.optJSONArray("all") ?: return null
        val out = ArrayList<ModuleTool>()
        for (g in 0 until groups.length()) {
            groups.optJSONObject(g)?.optJSONArray("items")?.let { toolsOf(it) }?.let { out += it.filterNot { t -> t.link.trim().equals(TOOL_LIST_LINK, ignoreCase = true) } }
        }
        return out
    }

    private fun toolsOf(arr: JSONArray?): List<ModuleTool>? {
        if (arr == null) return null
        val out = ArrayList<ModuleTool>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val title = str(t, "title") ?: continue
            out += ModuleTool(title, str(t, "pic"), str(t, "link") ?: "")
        }
        return out
    }
}

/**
 * 模块里的一个链接去哪（纯函数；审查报告 38.2「链接怎么走」那张表）。判的次序：
 * 1. 空的 → [ModuleLink.None]；`magapp://` → [ModuleLink.AppOnly]。
 * 2. `shuidan://`：帖子 / 板块 / 用户三种站点自己也给的形态走应用里的页面（与深链同一个解析器 [TargetParser]）；其余（关注动态、
 *    附近频道、官方群聊、卡包）是官方客户端里的功能 → [ModuleLink.AppOnly]——**先于 needlogin 判**：登了也开不了，不把人送去登录面。
 * 3. 以 `/` 开头的相对地址补成 `https://mag1.sdgun.net` + 路径。
 * 4. http(s)：帖子 / 板块 / 用户（forum.php 的两种、官方接口域的 threadViewPage）走应用里的页面，不带 needlogin 的判断——帖子页自己有「要登录」的脸。
 * 5. 站方的主机（sdgun.com.cn、sdgun.net 两个域，加 *.magcloud.net——打卡签到在那上面）上带 `needlogin=1` 而现在没登录 →
 *    [ModuleLink.Login]（先进登录面；登录后进兼容壳）；站方的主机 → [ModuleLink.SiteWeb]；其余 → [ModuleLink.External]（站外）。
 * 6. 别的协议 → [ModuleLink.None]。
 */
sealed class ModuleLink {
    data class Thread(val tid: Long, val pid: Long?) : ModuleLink()
    data class Board(val fid: Long) : ModuleLink()
    data class User(val uid: Long) : ModuleLink()
    /** 站内的网页：安卓的兼容壳 */
    data class SiteWeb(val url: String) : ModuleLink()
    /** 地址上带 needlogin=1、而现在没登录：先进登录面 */
    data class Login(val url: String) : ModuleLink()
    /** 站外：安卓弹「外部链接」对话框 */
    data class External(val url: String) : ModuleLink()
    /** 官方客户端里的功能，这里打不开；[name] 是那一项的名字，给说明用 */
    data class AppOnly(val name: String) : ModuleLink()
    data object None : ModuleLink()
}

internal object ModuleLinks {
    /** 站方的主机：论坛这一族与接口 / 图床的两个域，加上 magcloud（站点的 H5 功能页挂在它的子域上） */
    val SITE_DOMAINS: List<String> = UrlRules.SITE_DOMAINS + "magcloud.net"

    private val NEED_LOGIN = Regex("[?&]needlogin=(1|true)(?=&|$)", RegexOption.IGNORE_CASE)

    /** 地址上有没有 `needlogin=1`（参数名不分大小写；只认 1 / true） */
    fun needsLogin(url: String): Boolean = NEED_LOGIN.containsMatchIn(url)

    fun classify(raw: String?, loggedIn: Boolean, name: String = ""): ModuleLink {
        val link = raw?.trim().orEmpty()
        if (link.isEmpty()) return ModuleLink.None
        val lower = link.lowercase()
        if (lower.startsWith("magapp://")) return ModuleLink.AppOnly(name)
        if (lower.startsWith("shuidan://")) return native(TargetParser.parse(link)) ?: ModuleLink.AppOnly(name)
        val url = if (link.startsWith("/")) "https://mag1.sdgun.net$link" else link
        if (!url.lowercase().startsWith("http://") && !url.lowercase().startsWith("https://")) return ModuleLink.None
        native(TargetParser.parse(url))?.let { return it }
        val host = runCatching { UrlRules.urlHost(url) }.getOrNull()
        if (!UrlRules.hostInDomains(host, SITE_DOMAINS)) return ModuleLink.External(url)
        // needlogin 只对站内的页面有意义：站外的地址带着它也还是站外
        return if (needsLogin(url) && !loggedIn) ModuleLink.Login(url) else ModuleLink.SiteWeb(url)
    }

    /** 解析器认得的站内形态 → 应用里的页面；其余 null */
    private fun native(t: Target?): ModuleLink? = when (t) {
        is Target.Thread -> ModuleLink.Thread(t.tid, t.pid)
        is Target.Board -> ModuleLink.Board(t.fid)
        is Target.User -> ModuleLink.User(t.uid)
        else -> null
    }
}

/**
 * 一个频道的模块（先取配置、按配置取各块的内容）。配置取不到、或不是配置的形态回 null（调用方留旧的那份）；
 * 某一块的内容取不到或是空的，那一块不画、别的照画。各块的内容并行取。
 */
internal suspend fun loadFocusModules(channelId: Int, fetch: suspend (String) -> String?): List<FocusModule>? {
    val config = withContext(Dispatchers.IO) { fetch(FocusModuleParser.CONFIG_URL + channelId) } ?: return null
    val specs = FocusModuleParser.specs(config) ?: return null
    return coroutineScope {
        specs.map { spec -> async(Dispatchers.IO) { contentOf(spec, fetch) } }.awaitAll().filterNotNull()
    }
}

private suspend fun contentOf(spec: ModuleSpec, fetch: suspend (String) -> String?): FocusModule? = when (spec) {
    is ModuleSpec.Carousel -> fetch(FocusModuleParser.CAROUSEL_URL + java.net.URLEncoder.encode(spec.place, "UTF-8"))
        ?.let { FocusModuleParser.carouselItems(it) }
        ?.takeIf { it.isNotEmpty() }
        ?.let { FocusModule.Carousel(spec.order, spec.place, ratioOf(spec.how), it) }

    is ModuleSpec.Tools -> fetch(FocusModuleParser.TOOLS_DEFAULT_URL)
        ?.let { FocusModuleParser.defaultTools(it) }
        ?.takeIf { it.isNotEmpty() }
        ?.let { FocusModule.Tools(spec.order, it) }

    is ModuleSpec.Banner -> FocusModule.Banner(spec.order, spec.pic, ratioOf(spec.how), spec.link)

    is ModuleSpec.Notice -> fetch(FocusModuleParser.NOTICE_URL + spec.source + "&is_insert_ad=-1")
        ?.let { FocusModuleParser.noticeItems(it, spec.limit) }
        ?.takeIf { it.isNotEmpty() }
        ?.let { FocusModule.Notice(spec.order, spec.icon, it) }
}

/** 高÷宽 → 宽比高（Modifier.aspectRatio 要的那个）；高是 0 的按官方缺省的 7:16 */
private fun ratioOf(how: Float): Float = if (how > 0f) 1f / how else 16f / 7f

/**
 * 聚焦页模块的取数与缓存（批 5，审查报告 38.2「缓存与刷新」）：一个页签第一次看到时取一次，之后留在内存里；
 * 下拉刷新信息流时模块一起重取（[refresh]）。取失败不影响信息流——有旧数据留旧的，没有就不画。
 * 与 [FocusViewModel] 分开：视图模型的构造与 JVM 用例不动。
 */
class FocusModulesStore(
    private val scope: CoroutineScope,
    private val fetch: suspend (String) -> String? = { SdApi.readBody(it) },
) {
    private val flows = FocusTab.entries.associateWith { MutableStateFlow<List<FocusModule>>(emptyList()) }
    private val tried = FocusTab.entries.associateWith { AtomicBoolean(false) }
    private val busy = FocusTab.entries.associateWith { AtomicBoolean(false) }
    // 第一次取数落定了没有（到了、空了、取不到都算）；没有模块的页签（今日热议、本周最热）一开始就是落定的
    private val settled = FocusTab.entries.associateWith { MutableStateFlow(it.moduleChannelId == null) }

    private val toolsMutex = Mutex()

    @Volatile
    private var toolsAll: List<ModuleTool>? = null

    /** 这个页签的模块；没有模块的页签（今日热议、本周最热）恒为空 */
    fun modules(tab: FocusTab): StateFlow<List<FocusModule>> = flows.getValue(tab)

    /** 这个页签的模块第一次取数落定了没有——信息流的卡片等它（先出卡、后出模块会把整列推下去，FocusPage 的 waitForModules） */
    fun settled(tab: FocusTab): StateFlow<Boolean> = settled.getValue(tab)

    /** 这个页签有没有一次取数在途（JVM 用例等它落定） */
    internal fun isBusy(tab: FocusTab): Boolean = busy.getValue(tab).get()

    /** 第一次看到这个页签时取一次；已经取过（或在取）就什么都不做 */
    fun ensureLoaded(tab: FocusTab) {
        if (tried.getValue(tab).compareAndSet(false, true)) load(tab)
    }

    /** 重取（下拉刷新 / 失败后的重试）：与信息流一起重取；「全部工具」的清单作废，下次开面板再取。
     *  取到一半时又刷新（上一回还没取完）：在途的那一回取完照旧记下——它也是刚刚取的 */
    fun refresh(tab: FocusTab) {
        tried.getValue(tab).set(true)
        toolsAll = null
        load(tab)
    }

    private fun load(tab: FocusTab) {
        val channelId = tab.moduleChannelId ?: return
        if (!busy.getValue(tab).compareAndSet(false, true)) return
        scope.launch {
            val fresh = runCatching { loadFocusModules(channelId, fetch) }.getOrNull()
            if (fresh != null) flows.getValue(tab).value = fresh
            // 调试包：每取完一次记一行（上机检查靠它数「下拉刷新之后模块重取了没有」；正式包不记）。
            // JVM 单测里没有 android.util.Log，包一层（FocusViewModel.load 同样的写法）
            if (io.github.deserthouse.sdgun.BuildConfig.DEBUG) {
                runCatching {
                    android.util.Log.d("SDFocusMods", "load tab=$tab channelId=$channelId ok=${fresh != null} modules=${fresh?.size ?: 0}")
                }
            }
            busy.getValue(tab).set(false)
            settled.getValue(tab).value = true
        }
    }

    /** 「全部工具」面板的清单：取一次留在内存里（[refresh] 之后下一次再取）。取不到回 null */
    suspend fun allTools(): List<ModuleTool>? = toolsMutex.withLock {
        toolsAll?.let { return it }
        val fresh = runCatching {
            withContext(Dispatchers.IO) { fetch(FocusModuleParser.TOOLS_ALL_URL) }?.let { FocusModuleParser.allTools(it) }
        }.getOrNull() ?: return null
        toolsAll = fresh
        fresh
    }
}
