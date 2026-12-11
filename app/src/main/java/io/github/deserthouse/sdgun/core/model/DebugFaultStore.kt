package io.github.deserthouse.sdgun.core.model

/**
 * debug 构建故障注入的落盘。上机脚本的用法是「先广播注入、再冷启应用」，而 force-stop 会清掉进程内存——
 * 所以广播设好的故障写进一个单独的偏好文件，新进程一起来就取走并删掉。
 * release 构建不注册那个广播，也没有人往这里写。
 */
object DebugFaultStore {
    const val NEWS = "news"
    const val IMAGE = "image"
    /** 网页板块页的列表增强取数（批 A2 ⑪：失败后自动再试一次，上机验证用） */
    const val ENRICH = "enrich"
    /** 「检查更新」的假应答（批 A2 A-13：available = 有新版本，fail = 连不上；上机验证用） */
    const val UPDATE = "update"
    /** 板块帖子列表的接下来几次请求回成什么（2026-12-10：验证「形态不对按失败呈现」「后面某一页被拒绝时出失败行」用） */
    const val BOARD = "board"
    private const val FILE = "debug_faults"

    @Synchronized
    fun save(key: String, value: String?) {
        val ctx = io.github.deserthouse.sdgun.core.network.SdApi.appContext ?: return
        ctx.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE).edit().apply {
            if (value == null) remove(key) else putString(key, value)
        }.commit()
    }

    /** 取走（读到即删）；没有就是 null */
    @Synchronized
    fun take(key: String): String? {
        val ctx = io.github.deserthouse.sdgun.core.network.SdApi.appContext ?: return null
        val prefs = ctx.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE)
        val value = prefs.getString(key, null)
        if (value != null) prefs.edit().remove(key).commit()
        return value
    }
}
