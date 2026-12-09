package io.github.deserthouse.sdgun.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 社区页板块行第二行要的东西（批 A2 / A-16）：板块的简介、今日、主题数。
 * 这些字段游客的板块树里全是空的，只在板块详情（forumDetail）里有——所以要逐个板块去取。
 */
data class BoardBrief(
    val description: String?,
    val postToday: String?,
    val threadCount: String?,
)

/**
 * 逐个板块取详情（批 A2 / A-16）。社区页的行滚动到才组合，组合时才来取——不会一进页面就把 19 个板块都请求一遍。
 * - 拿到后十分钟内不再取；
 * - 同一个板块同时在取的合并成一个请求；
 * - 取失败（没回应、应答认不出）马上再试一次；两次都失败，一分钟内不再试（来回滚动时同一行会反复组合）。
 *
 * 取数跑在本对象自己的作用域里，不挂在调用方的协程上：调用方离开（页面关了）只影响它自己，
 * 别的等同一个板块的调用方照常拿到结果。取数函数与时钟可注入，JVM 可测。
 */
class BoardDetailStore(
    private val ttlMs: Long = TTL_MS,
    private val retryAfterMs: Long = RETRY_AFTER_MS,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    /** 一次取数的结果：[brief] 为 null = 没取到 */
    private class Entry(val brief: BoardBrief?, val at: Long)

    private val lock = Mutex()
    private val entries = HashMap<Long, Entry>()
    private val inflight = HashMap<Long, Deferred<BoardBrief?>>()

    suspend fun get(
        fid: Long,
        now: () -> Long = System::currentTimeMillis,
        fetch: suspend (Long) -> BoardBrief? = ::fetchBrief,
    ): BoardBrief? {
        val running = lock.withLock {
            entries[fid]?.let { e ->
                if (e.brief != null) {
                    if (now() - e.at < ttlMs) return e.brief
                } else if (now() - e.at < retryAfterMs) {
                    return null
                }
            }
            inflight[fid] ?: scope.async { load(fid, now, fetch) }.also { inflight[fid] = it }
        }
        // 取数那边的异常不传给调用方：这一行照旧只显示树里有的。调用方自己被取消照常往上抛
        return try {
            running.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun load(fid: Long, now: () -> Long, fetch: suspend (Long) -> BoardBrief?): BoardBrief? {
        var brief: BoardBrief? = null
        try {
            brief = fetch(fid)
            if (brief == null) brief = fetch(fid)
        } finally {
            lock.withLock {
                inflight.remove(fid)
                entries[fid] = Entry(brief, now())
            }
        }
        return brief
    }

    companion object {
        const val TTL_MS = 10 * 60_000L
        const val RETRY_AFTER_MS = 60_000L

        /** 板块详情的地址（与板块页用的是同一个接口） */
        fun detailUrl(fid: Long): String = "${BoardListRepository.BASE}/forumDetail?fid=$fid"

        /** 纯函数：应答 → 简介 / 今日 / 主题数。不是 JSON、没有 data、服务端回失败 = null（没取到） */
        fun parseBrief(json: String): BoardBrief? = try {
            val o = JSONObject(json)
            if (o.has("success") && !o.optBoolean("success")) null
            else o.optJSONObject("data")?.let { d ->
                BoardBrief(
                    description = d.optString("des").takeIf { it.isNotBlank() && it != "null" },
                    postToday = d.optString("post_today").takeIf { it.isNotBlank() && it != "null" },
                    threadCount = d.optString("thread").takeIf { it.isNotBlank() && it != "null" },
                )
            }
        } catch (e: Exception) {
            null
        }

        private suspend fun fetchBrief(fid: Long): BoardBrief? = withContext(Dispatchers.IO) {
            try {
                val conn = URL(detailUrl(fid)).openConnection() as HttpURLConnection
                conn.connectTimeout = 12000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16; Pixel 8)")
                try {
                    parseBrief(conn.inputStream.bufferedReader().readText())
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}

/** 应用里用的那一个 */
val BoardDetails = BoardDetailStore()
