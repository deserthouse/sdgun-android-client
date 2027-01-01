package io.github.deserthouse.sdgun.feature.feed

import org.json.JSONArray
import org.json.JSONObject

/** 「板块速览」里的一个板块：编号 + 屏上写的名字 */
data class QuickBoard(val fid: Long, val name: String)

/**
 * 进过的板块（批 5 的「板块速览」，审查报告 §三十八 38.2）：纯本机、不分账号（与浏览器那一端的 recentBoards 一样是设备级的）。
 * 存法与最近浏览（ThreadHistoryStore）同一套：SharedPreferences 里一段 JSON，算法都是纯函数。
 */
object RecentBoardsStore {
    /** 一条记录：板块编号，与进它时的名字（从不带名字的链接进来时名字可能是空的，显示时再从板块树里补） */
    data class Entry(val fid: Long, val name: String)

    /** 最多存多少条 / 这一行最多列几个 */
    const val KEEP = 24
    const val SHOW = 8

    /** 一个板块都没进过时列的：主力讨论板块的七个，与浏览器同一份（nextclient pages.tsx 的 HOME_BOARDS） */
    val DEFAULT_FIDS: List<Long> = listOf(153L, 175L, 176L, 198L, 194L, 190L, 195L)

    /** 记一笔：同一个板块只留一条、挪到最前；新名字是空的就留着原来的。最新的在前，最多 [KEEP] 条 */
    fun add(existing: List<Entry>, fid: Long, name: String): List<Entry> {
        if (fid <= 0) return existing
        val old = existing.firstOrNull { it.fid == fid }
        val fresh = Entry(fid, name.ifBlank { old?.name.orEmpty() })
        return (listOf(fresh) + existing.filter { it.fid != fid }).take(KEEP)
    }

    fun toJson(entries: List<Entry>): String =
        JSONArray().apply {
            entries.forEach { put(JSONObject().put("fid", it.fid).put("name", it.name)) }
        }.toString()

    fun fromJson(json: String?): List<Entry> = try {
        val arr = JSONArray(json ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { o -> o.optLong("fid").takeIf { it > 0 }?.let { Entry(it, o.optString("name")) } }
        }
    } catch (e: Exception) {
        emptyList()
    }

    // ── Context 便捷函数（装机侧；与最近浏览同一个偏好文件，各用各的键）──
    private const val FILE = "sdgun_prefs"
    private const val KEY = "recent_boards"

    fun record(context: android.content.Context, fid: Long, name: String) {
        val sp = context.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE)
        sp.edit().putString(KEY, toJson(add(fromJson(sp.getString(KEY, null)), fid, name))).apply()
    }

    fun load(context: android.content.Context): List<Entry> =
        fromJson(context.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE).getString(KEY, null))
}

/**
 * 这一行列哪些（纯函数，JVM 可测）：最近进过的板块，最新的在前，最多 [RecentBoardsStore.SHOW] 个——名字取记录里的，
 * 没有就问 [nameOf]（板块树里的名字），都不知道的不列（板块没了）；一个都没有时列缺省的七个，同样只列知道名字的。
 */
internal fun quickBoards(recent: List<RecentBoardsStore.Entry>, nameOf: (Long) -> String?): List<QuickBoard> {
    fun name(fid: Long, recorded: String): String? =
        (recorded.ifBlank { nameOf(fid).orEmpty() }).trim().takeIf { it.isNotEmpty() }

    val fromRecent = recent.distinctBy { it.fid }.mapNotNull { e ->
        name(e.fid, e.name)?.let { QuickBoard(e.fid, it) }
    }.take(RecentBoardsStore.SHOW)
    if (fromRecent.isNotEmpty()) return fromRecent
    return RecentBoardsStore.DEFAULT_FIDS.mapNotNull { fid -> name(fid, "")?.let { QuickBoard(fid, it) } }
}
