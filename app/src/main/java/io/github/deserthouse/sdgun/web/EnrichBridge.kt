package io.github.deserthouse.sdgun.web

import android.os.Handler
import io.github.deserthouse.sdgun.data.repository.ForumRepository
import io.github.deserthouse.sdgun.data.repository.ThreadSummary
import android.os.Looper
import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * 列表增强通道（AF-02 方案 A）：网页列表行上报 fid+tids，原生拉取 forumView
 * 游客数据后回调注入侧回填（头像/封面/点赞）。
 * 与 GalleryBridge 同纪律：单方法、只解析有界 JSON、无凭据读取、不写 Cookie。
 */
class EnrichBridge(
    private val state: WebState,
    private val evaluateOnUi: (String) -> Unit,
) {

    // lazy：JVM 单测构造实例时不触碰 android.os.Looper stub
    private val main: Handler by lazy { Handler(Looper.getMainLooper()) }
    private val pool: java.util.concurrent.ExecutorService by lazy { Executors.newSingleThreadExecutor() }

    /** 同 fid 在途去重（AV-08）：首个请求是持有者，后到的挂回调队列。持有者取完后，每个请求按自己的编号拿结果——
     *  编号持有者都问过的直接用持有者的结果，有没问过的按自己的编号再取（见 [answerFor]） */
    private val inFlight = HashMap<Long, MutableList<Pair<EnrichRequest, (Map<Long, ThreadSummary>) -> Unit>>>()

    /** SV-2：Activity 销毁时释放线程池（回调侧有 destroyed/页面校验兜底，仅止资源泄漏） */
    fun dispose() {
        synchronized(inFlight) { inFlight.clear() }
        pool.shutdown()
    }

    /** 取证日志（2026-12-06）：一键套件第十轮里 av04 红过一回——板块页的增强回填两分钟没下来，
     *  事后查不出是取数失败、结果被丢弃、还是页面没加载完（这条路上原来一行日志都没有）。
     *  现在请求、取数、回填或丢弃的原因各留一行；logcat 过滤 SdEnrich / SdWeb 就能还原时序 */
    private fun log(s: String) {
        runCatching { android.util.Log.d("SdEnrich", s) }
    }

    @JavascriptInterface
    fun enrich(payload: String?, themeEnabled: Boolean, pageUrl: String?) {
        val req = parseRequest(payload) ?: return
        val page = pageUrl ?: return
        // AV-08：themeEnabled 是 JS 传入的不可信快照（注入侧传字面 true），不作判据；
        // 权威状态=原生 WebState。入队捕获导航代次，回写前全量校验：
        // 销毁 / 代次已变（页面切换或重载）/ 主题已关 / 页面 URL 已变，一律丢弃旧结果。
        val gen = state.navGeneration
        val deliver: (Map<Long, ThreadSummary>) -> Unit = deliver@{ matched ->
            if (matched.isEmpty()) {
                log("nothing to deliver fid=${req.fid} gen=$gen")
                return@deliver
            }
            val payloadOut = buildEnrichJson(matched)
            main.post {
                val why = when {
                    state.destroyed -> "destroyed"
                    state.navGeneration != gen -> "generation moved ${state.navGeneration} != $gen"
                    !state.webThemeEnabled -> "theme off"
                    state.currentUrl != page -> "page url changed"
                    else -> ""
                }
                if (why.isNotEmpty()) {
                    log("drop fid=${req.fid} n=${matched.size} gen=$gen: $why")
                    return@post
                }
                log("deliver fid=${req.fid} n=${matched.size} gen=$gen")
                evaluateOnUi("if (window.SDG_ENRICH_APPLY) SDG_ENRICH_APPLY($payloadOut)")
            }
        }
        val isLeader = synchronized(inFlight) {
            val queue = inFlight[req.fid]
            if (queue == null) {
                inFlight[req.fid] = mutableListOf(req to deliver)
                true
            } else {
                queue.add(req to deliver)
                false
            }
        }
        log("request fid=${req.fid} tids=${req.tids.size} gen=$gen ${if (isLeader) "leader" else "joins in-flight"}")
        if (!isLeader) return
        pool.execute {
            val result = runCatching { loadMatches(req) }
                .onFailure { log("load threw fid=${req.fid}: $it") }
                .getOrDefault(emptyMap())
            val waiters = synchronized(inFlight) { inFlight.remove(req.fid) } ?: emptyList()
            // 并进来的请求各按自己的编号拿结果；要补取的在同一个线程上顺序取完，再一起回写
            waiters.map { (other, callback) ->
                val matched = runCatching { answerFor(req, result, other, ::loadMatches) }
                    .onFailure { log("load threw fid=${other.fid}: $it") }
                    .getOrDefault(emptyMap())
                callback to matched
            }.forEach { (callback, matched) -> callback(matched) }
        }
    }

    /** AR-06：全命中零请求；部分命中从服务端下一页续拉。
     *  ⑪（2026-12-08，批 A2）：某一页传输失败不再立刻放弃——隔一会儿自动再试一次（见 [getPageWithRetry]）；
     *  仍失败照旧只回填已经取到的部分，留日志。 */
    private fun loadMatches(req: EnrichRequest): Map<Long, ThreadSummary> = gather(
        req, cached = ForumRepository.cached(req.fid),
        getPage = { url -> getPageWithRetry(url, this::fetch, { Thread.sleep(it) }, this::log) },
        remember = { fid, map -> ForumRepository.putCache(fid, map) },
        log = this::log,
    )

    /** 取一页。先看调试包的故障注入（上机脚本验证「失败后再试一次」用），再走网络 */
    internal fun fetch(url: String): String? {
        if (debugFailNext > 0) {
            debugFailNext--
            // 这份故障已经在活着的进程里用上了，落盘的那份只留给「注入后冷启」的情况，用掉就删
            io.github.deserthouse.sdgun.core.model.DebugFaultStore.save(
                io.github.deserthouse.sdgun.core.model.DebugFaultStore.ENRICH, null,
            )
            log("fetch failed $url: debug fault")
            return null
        }
        return runCatching {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 12000
            conn.readTimeout = 15000
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36",
            )
            conn.inputStream.use { it.bufferedReader().readText() }
        }.onFailure { log("fetch error $url: $it") }.getOrNull()
    }

    internal data class EnrichRequest(val fid: Long, val tids: List<Long>)

    companion object {
        /** 传输失败后隔多久自动再试一次 */
        const val RETRY_DELAY_MS = 1_000L

        /** 同一页最多请求几次（首次 + 自动重试） */
        const val MAX_ATTEMPTS = 2

        /** 调试包的故障注入：接下来这么多次取数直接当失败（广播 target=enrich）。写完落盘，供「先注入、再冷启」 */
        @Volatile
        private var debugFailNext = 0

        fun setDebugFault(count: Int) {
            debugFailNext = count.coerceAtLeast(0)
            io.github.deserthouse.sdgun.core.model.DebugFaultStore.save(
                io.github.deserthouse.sdgun.core.model.DebugFaultStore.ENRICH,
                debugFailNext.takeIf { it > 0 }?.toString(),
            )
        }

        /** 进程起来时取回落盘的故障（只在 debug 构建调用，见 MainActivity） */
        fun restoreDebugFault() {
            if (debugFailNext != 0) return
            debugFailNext = io.github.deserthouse.sdgun.core.model.DebugFaultStore.take(
                io.github.deserthouse.sdgun.core.model.DebugFaultStore.ENRICH,
            )?.toIntOrNull() ?: 0
        }

        /**
         * 取一页：没拿到回应就隔 [RETRY_DELAY_MS] 再试，同一页最多 [MAX_ATTEMPTS] 次；都没拿到返回 null。
         * [get] 是取数函数，[pause] 是等待（JVM 测试记下时长而不真等）。纯逻辑。
         */
        internal fun getPageWithRetry(
            url: String,
            get: (String) -> String?,
            pause: (Long) -> Unit,
            log: (String) -> Unit,
        ): String? {
            repeat(MAX_ATTEMPTS) { attempt ->
                val body = get(url)
                if (body != null) return body
                log("fetch failed $url attempt ${attempt + 1}/$MAX_ATTEMPTS")
                if (attempt < MAX_ATTEMPTS - 1) pause(RETRY_DELAY_MS)
            }
            return null
        }

        /**
         * 为一批帖子取摘要（读写都经参数，JVM 可测）：缓存里全都有就不请求；缺的从服务端取，缓存里已有的话从第 2 页续拉，
         * 翻到服务端说的末页、或要的都找到了就停；某一页两次都没回应也停，只用已经取到的。
         * 返回「要的编号 → 摘要」里取到的那部分。取到过东西才经 [remember] 写缓存。
         */
        internal fun gather(
            req: EnrichRequest,
            cached: Map<Long, ThreadSummary>?,
            getPage: (String) -> String?,
            remember: (Long, Map<Long, ThreadSummary>) -> Unit,
            log: (String) -> Unit = {},
        ): Map<Long, ThreadSummary> {
            val allHit = cached != null && req.tids.all { cached.containsKey(it) }
            log("load fid=${req.fid} cached=${cached?.size ?: 0} allHit=$allHit")
            val merged = HashMap(cached ?: emptyMap())
            if (!allHit) {
                val startPage = if (cached != null) 2 else 1
                for (url in ForumRepository.pageUrls(req.fid, startPage, ForumRepository.MAX_PAGES_PER_REQUEST)) {
                    val body = getPage(url)
                    if (body == null) break
                    val (parsed, totalPages) = ForumRepository.parseForumView(body)
                    merged.putAll(parsed)
                    // 分页终点以服务端 total_page 为准（不按 rows.length 猜）
                    val page = Regex("[?&]p=(\\d+)").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 1
                    log("fetched fid=${req.fid} page=$page rows=${parsed.size} totalPages=$totalPages")
                    if (totalPages in 1 until page) break
                    if (req.tids.all { merged.containsKey(it) }) break
                }
                if (merged.isNotEmpty()) remember(req.fid, merged)
            }
            val out = req.tids.mapNotNull { t -> merged[t]?.let { t to it } }.toMap()
            log("matched ${out.size} of ${req.tids.size} fid=${req.fid}")
            return out
        }

        /**
         * 持有者取完之后，并进来的一个请求拿到什么（纯逻辑）。它的编号持有者都问过了 → 用持有者的结果（结果里没有的，
         * 前几页里确实没有）；它有持有者没问过的编号 → 按自己的编号再取一遍 [load]。
         * 2026-12-09 上机抓到（av23 S1，清缓存之后重新打开板块页，整页头像封面都没回填）：页面还在解析时先发了一个只带一行
         * （置顶帖）的请求，它成了持有者；解析完带整页的请求并进来，只拿到置顶帖那一行的结果——置顶帖不在按最后回复排的
         * 前几页里，两份都是空的。页面脚本那一头也改了（列表没解析完不发，见 inject.js），这里是兜底。
         */
        internal fun answerFor(
            leader: EnrichRequest,
            result: Map<Long, ThreadSummary>,
            other: EnrichRequest,
            load: (EnrichRequest) -> Map<Long, ThreadSummary>,
        ): Map<Long, ThreadSummary> =
            if (other.tids.all { it in leader.tids }) result.filterKeys { it in other.tids } else load(other)

        private fun jsonEscape(s: String): String =
            s.replace("\\", "\\\\").replace("\"", "\\\"")

        internal fun parseRequest(payload: String?): EnrichRequest? = runCatching {
            val o = JSONObject(payload ?: return null)
            val fid = o.optLong("fid", 0L)
            if (fid <= 0) return null
            val arr = o.optJSONArray("tids") ?: return null
            val tids = ArrayList<Long>()
            for (i in 0 until arr.length()) {
                if (tids.size >= 60) break
                val t = arr.optLong(i, 0L)
                if (t > 0) tids.add(t)
            }
            if (tids.isEmpty()) return null
            EnrichRequest(fid, tids)
        }.getOrNull()

        /** 输出注入侧可 eval 的 JSON 对象字面量（tid → {a:avatar, c:cover, z:applause}） */
        internal fun buildEnrichJson(map: Map<Long, ThreadSummary>): String {
            val sb = StringBuilder("{\"threads\":{")
            var first = true
            for ((tid, s) in map) {
                if (!first) sb.append(',')
                first = false
                sb.append('"').append(tid).append("\":{")
                sb.append("\"a\":\"").append(jsonEscape(s.avatarUrl ?: "")).append("\",")
                sb.append("\"c\":\"").append(jsonEscape(s.coverUrls.firstOrNull() ?: "")).append("\",")
                sb.append("\"z\":").append(s.applauseCount ?: -1).append('}')
            }
            sb.append("}}")
            return sb.toString()
        }
    }
}