package io.github.deserthouse.sdgun.data.repository

import android.content.Context

/**
 * 回复草稿（G4/A24-03）：按 所有者+帖子+回复目标 三元隔离。
 * - owner=guest | u<userId>：换号/登出不互见（A 的草稿对 B 隐藏）
 * - replyPid：引用楼层 id；根回复为空
 * - 旧版无主键（draft_reply_<tid>）**有意不迁移**——静默归给首个新账号即 A24-03 反例，
 *   旧草稿保留在库但不再读取（历史草稿量少，丢失影响可接受；如需找回可经 run-as 手工取）
 */
object DraftStore {

    private const val FILE = "sdgun_drafts"

    private fun sp(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** 纯函数（JVM 可测）：草稿存储键 */
    fun key(owner: String, tid: Long, replyPid: Long?): String =
        "draft_${owner}_${tid}_${replyPid ?: "root"}"

    /** R2/A3-4：投稿草稿键（owner+板块维度；tid 取 -fid 负值域与回复草稿零冲突） */
    fun postKey(owner: String, fid: Long): String =
        "draft_${owner}_post_${fid}"

    /** 会话态 → 所有者标识（登录=u<id>；游客=guest） */
    fun ownerOf(userId: Long): String = if (userId > 0L) "u$userId" else "guest"

    fun load(context: Context, owner: String, tid: Long, replyPid: Long? = null): String =
        sp(context).getString(key(owner, tid, replyPid), "") ?: ""

    fun save(context: Context, owner: String, tid: Long, text: String, replyPid: Long? = null) {
        sp(context).edit().putString(key(owner, tid, replyPid), text).apply()
    }

    fun clear(context: Context, owner: String, tid: Long, replyPid: Long? = null) {
        sp(context).edit().remove(key(owner, tid, replyPid)).apply()
    }

    /**
     * 投稿草稿里标题和正文之间的分隔符（U+0001，输入框里打不出来）。源码里写成转义：原来存的是一个原始控制字符，
     * 读工具显示不出来，独立复审（2026-12-10，R2-01）把它读成了空串。值没有变，旧草稿照常读得回。
     */
    private const val POST_SEP = "\u0001"

    /** 投稿草稿 → 存下来的那一串（纯函数，JVM 可测） */
    fun encodePost(title: String, content: String): String = title + POST_SEP + content

    /** [encodePost] 的反向：没有分隔符 = 没有草稿，回 ("", "") */
    fun decodePost(raw: String): Pair<String, String> {
        val i = raw.indexOf(POST_SEP)
        return if (i < 0) "" to "" else raw.take(i) to raw.substring(i + 1)
    }

    private const val GUEST_PREFIX = "draft_guest_"

    /**
     * 游客写的草稿转给刚登录的账号（2026-12-10，独立复审 R7-05）。草稿按所有者存：登录前是 guest，登录后是这个账号——
     * 游客时写的内容原来登完就读不回，发帖面板上却写着「当前输入已自动保存」。
     * 规则在 [adoptGuestDraftsPlan]（纯函数），这里把它落到文件上；[userId] 不大于 0（没有账号）什么都不做。
     */
    fun adoptGuestDrafts(context: Context, userId: Long) {
        val p = sp(context)
        val plan = adoptGuestDraftsPlan(p.all.mapValues { it.value as? String }, userId)
        if (plan.isEmpty()) return
        val editor = p.edit()
        for ((k, v) in plan) {
            if (v == null) editor.remove(k) else editor.putString(k, v)
        }
        editor.apply()
    }

    /**
     * [all] = 草稿文件里的全部键值。返回要做的改动：键 → 新值（null = 删掉这一条）。
     * 只动「draft_guest_」开头的键，并且只在目标键（draft_u<userId>_…）还没有的时候搬：账号自己写过的草稿不被游客的盖掉，
     * 这时游客那份原样留着。空的草稿不搬。
     */
    fun adoptGuestDraftsPlan(all: Map<String, String?>, userId: Long): Map<String, String?> {
        if (userId <= 0L) return emptyMap()
        val targetPrefix = "draft_u${userId}_"
        val out = LinkedHashMap<String, String?>()
        for ((k, v) in all) {
            if (!k.startsWith(GUEST_PREFIX) || v.isNullOrEmpty()) continue
            val target = targetPrefix + k.removePrefix(GUEST_PREFIX)
            if (all.containsKey(target)) continue
            out[target] = v
            out[k] = null
        }
        return out
    }

    /** R2/A3-4：投稿草稿读/写/清（键=postKey(owner, fid)） */
    fun loadPost(context: Context, owner: String, fid: Long): Pair<String, String> {
        val sp = sp(context)
        val raw = sp.getString(postKey(owner, fid), "") ?: ""
        return decodePost(raw)
    }

    fun savePost(context: Context, owner: String, fid: Long, title: String, content: String) {
        sp(context).edit()
            .putString(postKey(owner, fid), encodePost(title, content)).apply()
    }

    fun clearPost(context: Context, owner: String, fid: Long) {
        sp(context).edit().remove(postKey(owner, fid)).apply()
    }
}
