package io.github.deserthouse.sdgun.core.image

/**
 * 图片地址的安全形态（纯函数，JVM 可测）。
 *
 * 应用默认禁止明文请求。明文地址只在这两处升级为 HTTPS——都是逐个实测过的：
 * - 站点自己的域名（`*.sdgun.com.cn`）：2026-11-25 老帖三张图换成 https 字节完全相同；
 *   2026-11-30 头像（`uc_server/avatar.php`）、板块图标、图片代理（`magmobileapi.php`）都是 200。
 * - 图床 `picapp.sdgun.net`：2026-11-30 抽样 http / https 都是 200。
 * 别的主机的明文地址原样保留（不替没验证过的主机做主）。`sdgun.ymgames.com.cn` 的 HTTPS 不通，
 * 它在安全配置里按明文放行，所以不在升级之列。
 *
 * 这一步原先只在帖子正文图上做（A-4），头像、板块图标、封面各自直接拿原始地址去取，
 * 于是 `http://bbs.sdgun.com.cn/…` 全被应用自己拦掉——2026-11-30 用户真机验收打回的就是这个。
 */
private val HTTP_PREFIX = Regex("^http://([^/?#]+)(.*)$", RegexOption.IGNORE_CASE)
private val HTTPS_VERIFIED_SUFFIXES = listOf("sdgun.com.cn", "picapp.sdgun.net")

/** 明文地址升级为 HTTPS（端口、路径、参数都保留）；其余原样返回 */
fun resolveSecureImageUrl(raw: String): String {
    val m = HTTP_PREFIX.find(raw) ?: return raw
    val authority = m.groupValues[1]
    val host = authority.substringBefore(':').lowercase()
    val verified = HTTPS_VERIFIED_SUFFIXES.any { host == it || host.endsWith(".$it") }
    return if (verified) "https://$authority${m.groupValues[2]}" else raw
}

/**
 * 任意图片字段的规范化：空白返回 null；协议相对地址（`//host/x`）按 https 补全；不是 http(s) 的返回 null；
 * 其余按 [resolveSecureImageUrl] 升级。
 */
fun normalizeImageUrl(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val t = raw.trim()
    val full = if (t.startsWith("//")) "https:$t" else t
    if (!full.startsWith("http://", ignoreCase = true) && !full.startsWith("https://", ignoreCase = true)) return null
    return resolveSecureImageUrl(full)
}

private const val UCENTER_AVATAR = "https://bbs.sdgun.com.cn/uc_server/avatar.php?uid=%d&size=middle"

/**
 * 头像地址：接口给了就用它；没给（或不是 http 地址）时按用户编号向论坛的头像接口取——
 * 这个接口对谁都会回一张图（没上传过头像的给默认头像；2026-11-30 实测 uid 不存在也是 200 的 gif）。
 * 聚焦里四个板块频道的条目只带 user_id、不带头像和昵称，靠它才有头像。
 */
fun avatarUrlFor(raw: String?, uid: Long): String? {
    normalizeImageUrl(raw)?.let { return it }
    return if (uid > 0) UCENTER_AVATAR.format(uid) else null
}
