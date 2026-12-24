package io.github.deserthouse.sdgun.data.repository

import org.json.JSONArray
import org.json.JSONObject

/**
 * N1/A2-4：本地帖子阅读历史（纯本机 SharedPreferences，与 myViewUser「访问过的用户」分模型——
 * A31-S05 认定两者不可混称）。纯函数 JVM 可测：去重按 tid、最新在前、封顶截断。
 *
 * 批 4R-c（审查报告 §二十八，R7-20）：按身份隔离——每个账号一份、游客一份，换号之后看不到别的号的。
 * 升级之前那一份不分身份的（键 [LEGACY_KEY]）归升级后第一次用到它的那个身份（游客，或当时登录的账号），
 * 归过之后旧键就删掉。浏览器端 lib/history.ts 是同一套规则。
 */
object ThreadHistoryStore {

    data class Entry(val tid: Long, val title: String, val at: Long)

    const val MAX = 50

    /** 存储的最小接口：装机是 SharedPreferences，JVM 里是内存版 */
    interface KV {
        fun get(key: String): String?
        fun put(key: String, value: String)
        fun remove(key: String)
    }

    /** 升级之前的那一份（不分身份） */
    const val LEGACY_KEY = "thread_history"
    private const val PREFIX = "thread_history."

    /** 这一份历史是谁的：登录了 = 账号编号，没登录 = 游客 */
    fun bucketFor(uid: Long): String = if (uid > 0) "u$uid" else "guest"

    fun keyFor(uid: Long): String = PREFIX + bucketFor(uid)

    /**
     * 不分身份的旧键归 [uid]：自己名下已经有一份的并进去（自己的在前、按 tid 去重），然后删掉旧键。
     * 旧键不在就什么都不做——所以每个身份只会有第一次碰到它的时候拿得到。
     */
    fun claimLegacy(kv: KV, uid: Long) {
        val legacy = kv.get(LEGACY_KEY) ?: return
        kv.remove(LEGACY_KEY)
        val key = keyFor(uid)
        val own = fromJson(kv.get(key) ?: "[]")
        val seen = own.map { it.tid }.toHashSet()
        val merged = (own + fromJson(legacy).filter { it.tid !in seen }).take(MAX)
        kv.put(key, toJson(merged))
    }

    /** 追加一条阅读记录：同 tid 去重（旧位置移除）、新条置顶、超 MAX 截尾 */
    fun addEntry(
        existing: List<Entry>,
        tid: Long,
        title: String,
        at: Long,
        max: Int = MAX,
    ): List<Entry> {
        if (tid <= 0 || title.isBlank()) return existing
        val rest = existing.filter { it.tid != tid }
        return (listOf(Entry(tid, title, at)) + rest).take(max)
    }

    fun toJson(entries: List<Entry>): String {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(JSONObject().put("tid", e.tid).put("title", e.title).put("at", e.at))
        }
        return arr.toString()
    }

    fun fromJson(json: String): List<Entry> = try {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val tid = o.optLong("tid", 0L)
            val title = o.optString("title")
            if (tid <= 0 || title.isBlank()) return@mapNotNull null
            Entry(tid, title, o.optLong("at", 0L))
        }
    } catch (e: Exception) {
        emptyList()
    }

    // ── 带存储的三个入口（纯函数：[kv] 在装机侧是 SharedPreferences，JVM 里是内存版）──

    /** 记一次阅读：记在 [uid] 名下（0 = 游客）；[now] = 这一条的时间 */
    fun record(kv: KV, uid: Long, tid: Long, title: String, now: Long) {
        claimLegacy(kv, uid)
        val key = keyFor(uid)
        kv.put(key, toJson(addEntry(fromJson(kv.get(key) ?: "[]"), tid, title, now)))
    }

    fun load(kv: KV, uid: Long): List<Entry> {
        claimLegacy(kv, uid)
        return fromJson(kv.get(keyFor(uid)) ?: "[]")
    }

    fun remove(kv: KV, uid: Long, tid: Long) {
        claimLegacy(kv, uid)
        val key = keyFor(uid)
        kv.put(key, toJson(fromJson(kv.get(key) ?: "[]").filter { it.tid != tid }))
    }

    /**
     * 撤销一次移除（批 V2，审查报告 §三十四 34.3 A8）：把 [entry] 按它原来的时间写回 [existing]——列表还是最新在前，
     * 撤销之后与移除之前逐条相同。这一条已经在列表里了（连点两下撤销）就不动。
     */
    fun restoreEntry(existing: List<Entry>, entry: Entry): List<Entry> {
        if (existing.any { it.tid == entry.tid }) return existing
        val at = existing.indexOfFirst { it.at <= entry.at }
        val back = if (at < 0) existing + entry else existing.subList(0, at) + entry + existing.subList(at, existing.size)
        return back.take(MAX)
    }

    fun restore(kv: KV, uid: Long, entry: Entry) {
        claimLegacy(kv, uid)
        val key = keyFor(uid)
        kv.put(key, toJson(restoreEntry(fromJson(kv.get(key) ?: "[]"), entry)))
    }

// ── Context 便捷函数（装机侧）──
private const val FILE = "sdgun_prefs"

    private class PrefsKV(context: android.content.Context) : KV {
        private val sp = context.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE)
        override fun get(key: String): String? = sp.getString(key, null)
        override fun put(key: String, value: String) {
            sp.edit().putString(key, value).apply()
        }
        override fun remove(key: String) {
            sp.edit().remove(key).apply()
        }
    }

    /** 记录一次阅读（apply 异步落盘；A28-01 家族注意：进程被杀极端下可能丢最后一次，可接受）。
     *  [uid] = 这一份是谁的（账号编号；0 = 游客） */
    fun record(context: android.content.Context, uid: Long, tid: Long, title: String) =
        record(PrefsKV(context), uid, tid, title, System.currentTimeMillis())

    fun load(context: android.content.Context, uid: Long): List<Entry> = load(PrefsKV(context), uid)

    fun remove(context: android.content.Context, uid: Long, tid: Long) = remove(PrefsKV(context), uid, tid)

    /** 撤销一次移除：把这一条按原来的时间写回去（[uid] = 这一份是谁的；账号编号，0 = 游客） */
    fun restore(context: android.content.Context, uid: Long, entry: Entry) = restore(PrefsKV(context), uid, entry)
}
