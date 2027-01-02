package io.github.deserthouse.sdgun.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * circleTree/板块发现只读客户端（G2-A03，2026-10-21/22 游客探针实测）。
 *
 * - circleTree (mag1 v1)：5 分组全树，circle_list[].type_value = 论坛 fid，
 *   id = mag1 内部 circleId（两套 ID 严格分存，fid 才是论坛路由键）。
 * - userCircleList (mag1)：登录态"我的板块"（isjoined/new_content）。
 * - 板块排序/详情走 app 域 forumView/forumDetail（ForumRepository 已有）。
 *
 * 游客可用（登录态同端点带 token 即可，个人化字段由服务端按会话返回）。
 */
object BoardRepository {

    const val TREE_URL = "https://mag1.sdgun.net/mag/circle/v1/Circle/circleTree"
    const val MY_CIRCLES_URL = "https://mag1.sdgun.net/mag/circle/v1/circle/userCircleList"

    /** 分组树节点：name=分组名，boards=组内板块（fid 才是论坛路由键） */
    data class Group(val id: Long, val name: String, val boards: List<Board>)

    data class Board(
        val circleId: Long,
        val fid: Long,
        val name: String,
        val iconUrl: String?,
        val description: String?,
        val postToday: String?,
        val isJoined: Boolean,
    )

    /** 解析 circleTree JSON → 分组列表（纯函数，JVM 可测） */
    fun parseTree(json: String): List<Group> {
        return try {
            val obj = JSONObject(json)
            val arr = obj.optJSONArray("list") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val g = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = g.optLong("id", 0L)
                val name = g.optString("name")
                if (id <= 0 || name.isBlank()) return@mapNotNull null
                val boards = mutableListOf<Board>()
                val bl = g.optJSONArray("circle_list")
                if (bl != null) {
                    for (j in 0 until bl.length()) {
                        val b = bl.optJSONObject(j) ?: continue
                        val cid = b.optLong("id", 0L)
                        val bname = b.optString("name")
                        val tv = b.optString("type_value").toLongOrNull() ?: continue
                        if (cid <= 0 || bname.isBlank()) continue
                        boards.add(
                            Board(
                                circleId = cid, fid = tv, name = bname,
                                iconUrl = b.optString("icon_url").takeIf { it.startsWith("http") },
                                description = b.optString("des").takeIf { it.isNotBlank() },
                                postToday = b.optString("post_today").takeIf { it.isNotBlank() },
                                isJoined = b.optBoolean("isjoined"),
                            ),
                        )
                    }
                }
                Group(id, name, boards)
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ── 批 A2 / A-16：「我的板块」与「已加入」──

    /**
     * 每一行「我的板块」对应哪个能打开的板块（要板块编号 fid 才进得去）。行里带板块编号的用它；
     * 没带的按圈子编号在树里找；都对不上的行丢掉；同一个板块只留一个。对上树的那一块用树里的（图标地址是全的）。
     */
    fun resolveMyBoards(rows: List<Board>, groups: List<Group>): List<Board> {
        val tree = groups.asSequence().flatMap { it.boards.asSequence() }
        val out = LinkedHashMap<Long, Board>()
        for (r in rows) {
            val hit = tree.firstOrNull { (r.fid > 0 && it.fid == r.fid) || it.circleId == r.circleId }
            val fid = hit?.fid ?: r.fid
            if (fid <= 0) continue
            if (hit != null) out.putIfAbsent(fid, hit) else out.putIfAbsent(fid, r.copy(fid = fid))
        }
        return out.values.toList()
    }

    /**
     * 页首「我的板块」显示的板块。以接口的行（[resolveMyBoards]）为准；[rows] 是 null（没取到）或者空表时，
     * 退到树里标着已加入的板块——否则页首写「还没有加入」，下面的行却标着「已加入」。都没有 = 空表。
     */
    fun stripBoards(rows: List<Board>?, groups: List<Group>): List<Board> {
        val mine = rows?.let { resolveMyBoards(it, groups) }.orEmpty()
        if (mine.isNotEmpty()) return mine
        return groups.flatMap { it.boards }.filter { it.isJoined }
    }

    /** 已加入的板块编号：树里标了的，加上「我的板块」里对得上的 */
    fun joinedFids(rows: List<Board>?, groups: List<Group>): Set<Long> {
        val out = groups.flatMap { it.boards }.filter { it.isJoined }.map { it.fid }.toMutableSet()
        out.addAll(resolveMyBoards(rows.orEmpty(), groups).map { it.fid })
        return out
    }

    /**
     * 批 6 ①（审查报告 §三十九）：叠上本地的加入 / 退出之后，哪些板块算已加入。[overrides]：板块编号 → 加入与否，
     * 乐观的与站方确认了的都是同一种覆盖（确认之后「我的板块」重取回来才撤掉）；true 加进去、false 去掉。
     */
    fun effectiveJoinedFids(rows: List<Board>?, groups: List<Group>, overrides: Map<Long, Boolean>): Set<Long> {
        val out = joinedFids(rows, groups).toMutableSet()
        overrides.forEach { (fid, joined) -> if (joined) out.add(fid) else out.remove(fid) }
        return out
    }

    /**
     * 批 6 ①：页首「我的板块」以接口的行为准，叠上本地的覆盖——刚加入的当场多一个（树里的那一行，图标地址是全的），
     * 刚退出的少一个；接口一行都没有时原来退到树里标着已加入的板块，退掉的不留。
     */
    fun myBoardsWith(rows: List<Board>?, groups: List<Group>, overrides: Map<Long, Boolean>): List<Board> {
        val base = stripBoards(rows, groups).filter { overrides[it.fid] != false }
        val tree = groups.flatMap { it.boards }
        val have = base.map { it.fid }.toSet()
        val added = tree.filter { overrides[it.fid] == true && it.fid !in have }
        return base + added
    }

    /** 解析 userCircleList JSON → 我的板块列表（纯函数，JVM 可测） */
    fun parseMyCircles(json: String): List<Board> {
        return try {
            val obj = JSONObject(json)
            val arr = obj.optJSONArray("list") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val b = arr.optJSONObject(i) ?: return@mapNotNull null
                val cid = b.optLong("id", 0L)
                val name = b.optString("name")
                val tv = b.optString("type_value").toLongOrNull()
                if (cid <= 0 || name.isBlank()) return@mapNotNull null
                Board(
                    circleId = cid, fid = tv ?: 0, name = name,
                    iconUrl = b.optString("icon_url").takeIf { it.startsWith("http") },
                    description = b.optString("simple_des").takeIf { it.isNotBlank() },
                    postToday = null,
                    isJoined = true,
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * A-12：发帖要的 circle_id——板块树里这个 fid 对应节点的 id（与 fid 是两套编号：实测「卫星区」fid=153、id=162，
     * 节点的 link 里就写着 `fid=153&circleId=162`；官方客户端把节点的 id 传给发帖页）。树里没有这个板块 = null。
     */
    fun circleIdFor(groups: List<Group>, fid: Long): Long? {
        if (fid <= 0) return null
        return groups.asSequence().flatMap { it.boards.asSequence() }.firstOrNull { it.fid == fid }?.circleId
    }

    private const val TREE_CACHE_MS = 10 * 60_000L
    @Volatile
    private var treeCache: Pair<List<Group>, Long>? = null

    /** 带缓存的取树（游客可用）：十分钟内重复要同一棵树不再请求。取不到返回缓存或空表 */
    suspend fun fetchTreeCached(now: () -> Long = { System.currentTimeMillis() }): List<Group> {
        treeCache?.let { (groups, at) -> if (now() - at < TREE_CACHE_MS && groups.isNotEmpty()) return groups }
        val fresh = fetchTree()
        if (fresh.isNotEmpty()) treeCache = fresh to now()
        return fresh.ifEmpty { treeCache?.first.orEmpty() }
    }

    /**
     * 取板块树。带 token（MAGAPPX UA 的第 8 段）时服务端按身份返回，板块上多一个 `isjoined`（2026-10-21 真实登录的采样里
     * 是布尔值；游客的树里没有这个键）。[token] 为空 = 游客。
     */
    suspend fun fetchTree(token: String? = null): List<Group> = withContext(Dispatchers.IO) {
        try {
            val conn = URL(TREE_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 12000
            conn.readTimeout = 15000
            conn.setRequestProperty("User-Agent", ua(token))
            try {
                parseTree(conn.inputStream.bufferedReader().readText())
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * 登录态的「我的板块」。返回 null = 没取到（断网、被拒、应答认不出）；空表 = 取到了、一个都没加入。
     * 游客请求同一个地址回的是空表（2026-12-08 实测），所以这一组只给登录态看。
     */
    suspend fun fetchMyCircles(token: String? = null): List<Board>? = withContext(Dispatchers.IO) {
        try {
            val conn = URL(MY_CIRCLES_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 12000
            conn.readTimeout = 15000
            conn.setRequestProperty("User-Agent", ua(token))
            try {
                parseMyCirclesResult(conn.inputStream.bufferedReader().readText())
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    /** 应答 → 行；服务端明确回失败、或不是 JSON = null（没取到）。合法的空表还是空表 */
    fun parseMyCirclesResult(json: String): List<Board>? {
        val ok = try {
            JSONObject(json).optBoolean("success", true)
        } catch (e: Exception) {
            return null
        }
        return if (ok) parseMyCircles(json) else null
    }

    /** 请求头里的 UA：带 token 时是 MAGAPPX 串（token 永远是第 8 段），服务端按它认身份。串只有一处（SdApi.identityUa，批 F） */
    private fun ua(token: String?) =
        if (!token.isNullOrBlank()) io.github.deserthouse.sdgun.core.network.SdApi.identityUa(token)
        else "Mozilla/5.0 (Linux; Android 16; Pixel 8)"
}
