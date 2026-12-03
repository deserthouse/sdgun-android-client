package io.github.deserthouse.sdgun.core.model

/**
 * debug 构建故障注入的落盘。上机脚本的用法是「先广播注入、再冷启应用」，而 force-stop 会清掉进程内存——
 * 所以广播设好的故障写进一个单独的偏好文件，新进程一起来就取走并删掉。
 * release 构建不注册那个广播，也没有人往这里写。
 */
object DebugFaultStore {
    const val NEWS = "news"
    const val IMAGE = "image"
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
