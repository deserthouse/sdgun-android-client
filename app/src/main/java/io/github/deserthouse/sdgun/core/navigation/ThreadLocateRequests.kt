package io.github.deserthouse.sdgun.core.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 帖子楼层定位请求（A-20 / Codex AND-05）：带 pid 的深链和站内帖子链接每来一条就是一个新序号，
 * 导航发生后绑到它落到的那一个栈项；该栈项只为这个序号定位一次。
 *
 * 不用路由参数 `?pid=` 推导「这条深链还没处理过」：帖子已在栈顶时再来一条深链，Navigation Compose 的
 * `launchSingleTop` 就地换一个新的栈项对象（id 不变），页面内容销毁重建，`rememberSaveable` 里的值原样恢复、
 * 不跟新参数比对——按参数复位「已处理」标记在这里不成立。2026-12-03 上机实测（临时日志）：
 * 参数已经是新楼层，标记仍是「已处理」，深链等于没消费。
 */
class ThreadLocateRequests {
    data class Request(val tid: Long, val pid: Long, val seq: Int, val entryId: String? = null)

    /** 最新一条请求；它触发的导航发生后 entryId 才有值 */
    var current by mutableStateOf<Request?>(null)
        private set
    private var seq = 0

    fun request(tid: Long, pid: Long): Request {
        seq++
        return Request(tid, pid, seq).also { current = it }
    }

    /**
     * 导航刚发生：把还没绑过的请求绑到落到的栈项上。
     * 已经绑过的不动——这次导航不是它触发的（例如之后不带楼层再进同一帖），绑过去就成了旧请求跟着新栈项走
     */
    fun bind(entryId: String?) {
        val req = current ?: return
        if (req.entryId == null) current = req.copy(entryId = entryId)
    }

    companion object {
        /** 这个栈项还没为任何请求定位过 */
        const val NONE = -1

        /**
         * 栈项 entryId（帖子 tid）要不要为这条请求定位：请求绑在本栈项上，且本栈项还没处理过这个序号。
         * 进作者页再返回、进程重建：处理过的序号跟着返回栈恢复，等于请求的序号，不再定位。
         * 离开后重新进同一帖：新栈项，旧请求不跟过来。
         */
        fun shouldLocate(req: Request?, tid: Long, entryId: String, handledSeq: Int): Boolean =
            req != null && req.tid == tid && req.entryId == entryId && req.seq != handledSeq
    }
}
