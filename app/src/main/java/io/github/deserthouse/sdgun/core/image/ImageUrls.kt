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

/**
 * 安全配置里按明文放行的主机（`app/src/main/res/xml/network_security_config.xml`；JVM 测试核对两处一致）。
 * 跳转的下一站如果还是明文，只对这些主机照常跟。
 */
val CLEARTEXT_PERMITTED_HOSTS = listOf("picapp.sdgun.net", "sdgun.ymgames.com.cn")

/** 图片连接最多跟几次跳转（与 HttpURLConnection 的内置上限相同） */
const val MAX_IMAGE_REDIRECTS = 20

/**
 * 跳转的下一站（纯函数，JVM 可测）。[location] 是 Location 响应头（可以是相对地址），按 [base] 补全。
 * 明文地址先按 [resolveSecureImageUrl] 升级：站点把一部分缩略图地址 302 到
 * `http://bbs.sdgun.com.cn/./data/attachment/image/…`，应用禁止明文，跟过去就被自己拦掉；
 * 而同一个地址走 https 是 200、字节相同（2026-12-03 实测「最新」前两页 40 张封面里 3 张如此，它们一直是留白框）。
 * 升级后仍是明文：主机在 [CLEARTEXT_PERMITTED_HOSTS] 里就照常跟，否则返回 null（跟过去也取不到）。
 */
fun resolveRedirectUrl(base: String, location: String?): String? {
    if (location.isNullOrBlank()) return null
    val resolved = java.net.URL(java.net.URL(base), location.trim()).toString()
    // 去掉路径里的「./」；地址里有 URI 装不下的字符就按原样用
    val absolute = try {
        java.net.URI(resolved).normalize().toString()
    } catch (e: java.net.URISyntaxException) {
        resolved
    }
    val next = resolveSecureImageUrl(absolute)
    if (next.startsWith("https://", ignoreCase = true)) return next
    val host = HTTP_PREFIX.find(next)?.groupValues?.get(1)?.substringBefore(':')?.lowercase() ?: return null
    // 安全配置里这两个主机都是 includeSubdomains="false"：只认主机本身
    return next.takeIf { host in CLEARTEXT_PERMITTED_HOSTS }
}

private const val UCENTER_AVATAR = "https://bbs.sdgun.com.cn/uc_server/avatar.php?uid=%d&size=middle"

/**
 * 头像地址：接口给了就用它；没给（或不是 http 地址）时按用户编号向论坛的头像接口取——
 * 这个接口对谁都会回一张图（没上传过头像的给默认头像；2026-11-30 实测 uid 不存在也是 200 的 gif）。
 * 聚焦里四个板块频道的条目只带 user_id、不带头像和昵称，靠它才有头像。
 */
fun avatarUrlFor(raw: String?, uid: Long): String? {
    // 调试包的设计样本页：本地的色块原样过去，不按用户编号去换真头像（2026-12-24 读样本页的截图读出来的——
    // 样本卡片的作者编号是 1，这里照样去论坛头像接口换了一张真图，样本页「不出网」的约定被破了）
    if (raw != null && raw.startsWith(SampleImages.SCHEME)) return raw
    normalizeImageUrl(raw)?.let { return it }
    return if (uid > 0) UCENTER_AVATAR.format(uid) else null
}
