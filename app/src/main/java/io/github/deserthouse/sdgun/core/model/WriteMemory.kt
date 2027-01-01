package io.github.deserthouse.sdgun.core.model

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 点过赞、收藏过——「已经确认过的」记在这里（批 F，2027-01-01；独立复审 R2-05 / R7-10 / R8-07）。
 *
 * 此前这两样只记在帖子页的组合里（`remember(tid)`）：进作者页再回来、或者重启应用，按钮就回到「点赞」「收藏」。
 * 现在三处合起来：
 * - 站方的回答里带了 `is_applaud` 的（只有登录了的请求才有），以站方为准——帖子页每拿到一批楼层就照它改这里；
 * - 站方没说的（收藏这件事站方在帖子里不说），以这里记的为准；
 * - 本应用里点赞 / 取消赞 / 收藏 / 取消收藏**确认成功**的那一刻写进来；被驳回、结果未知的都不写。
 *
 * 按账号分开（所有者标识与草稿的同一个：登录 = `u<编号>`，游客 = `guest`），放在导航图外面、随进程活着，并且落盘。
 * 退出登录不清：同一个账号再登回来，赞过的还是赞过的。别的账号看不到这一份。
 * [load] 要在界面上读它之前调一次（MainActivity.onCreate）。
 */
class WriteMemory(private val sink: Sink = NoSink) {

    /** 落盘的两下：取一份、存一份。给 JVM 测试换成本地里的一份 */
    interface Sink {
        fun load(kind: String): String?
        fun save(kind: String, value: String)
    }

    private val applauded = mutableStateMapOf<String, Boolean>()   // "所有者:楼层编号" → true
    private val collected = mutableStateMapOf<String, Boolean>()   // "所有者:帖子编号" → true
    private val loaded = AtomicBoolean(false)

    fun load() {
        if (!loaded.compareAndSet(false, true)) return
        applauded.putAll(decode(sink.load(KIND_APPLAUD)))
        collected.putAll(decode(sink.load(KIND_COLLECT)))
    }

    fun isApplauded(owner: String, pid: Long): Boolean {
        load()
        return applauded[key(owner, pid)] == true
    }

    fun setApplauded(owner: String, pid: Long, value: Boolean) {
        load()
        if (value) applauded[key(owner, pid)] = true else applauded.remove(key(owner, pid))
        sink.save(KIND_APPLAUD, encode(applauded.keys))
    }

    fun isCollected(owner: String, tid: Long): Boolean {
        load()
        return collected[key(owner, tid)] == true
    }

    fun setCollected(owner: String, tid: Long, value: Boolean) {
        load()
        if (value) collected[key(owner, tid)] = true else collected.remove(key(owner, tid))
        sink.save(KIND_COLLECT, encode(collected.keys))
    }

    companion object {
        const val KIND_APPLAUD = "applauded"
        const val KIND_COLLECT = "collected"

        /** 一份的键：所有者加编号，中间一个冒号（所有者只有字母数字——`u123` / `guest`） */
        fun key(owner: String, id: Long): String = "$owner:$id"

        /** 存的写法：键与键之间逗号（「u1:12,u1:34」）。空的一份存空串 */
        fun encode(keys: Collection<String>): String = keys.filter { it.contains(':') }.joinToString(",")

        /** 读回来。认不出的片段（没有冒号的、空的）跳过，不让一份坏掉的存档拖死整个功能 */
        fun decode(text: String?): Map<String, Boolean> =
            text.orEmpty().split(',').filter { it.contains(':') }.associate { it to true }

        /**
         * 一批数据到了（主楼和已取到的楼层），按钮该认哪些是赞过的、记下来的跟着改哪些（纯函数，JVM 可测）。
         * [current]：按钮现在认的；[items]：（楼层编号，站方说的 is_applaud——没说是 null）；
         * [remembered]：记下来的；[inFlight]：请求在途的楼层（那一下还没定，不动）。
         * 站方说了的以站方为准（在别的设备上取消过赞，这里跟着改）；没说的以记下来的为准。
         * 返回：按钮该认的集合，和要写进记下来的改动（编号，赞过没有）。
         */
        fun reconcile(
            current: Set<Long>,
            items: List<Pair<Long, Boolean?>>,
            remembered: Set<Long>,
            inFlight: Set<Long>,
        ): Decision {
            val result = current.toMutableSet()
            val writes = mutableListOf<Pair<Long, Boolean>>()
            for ((pid, said) in items) {
                if (pid <= 0L || pid in inFlight) continue
                val truth = said ?: (pid in remembered)
                if (truth) {
                    result += pid
                    if (pid !in remembered) writes += pid to true
                } else {
                    result -= pid
                    if (pid in remembered) writes += pid to false
                }
            }
            return Decision(result, writes)
        }

        data class Decision(val applauded: Set<Long>, val writes: List<Pair<Long, Boolean>>)
    }
}

/** 不落盘的一份（没接上偏好文件之前 / JVM 单测的缺省） */
private object NoSink : WriteMemory.Sink {
    override fun load(kind: String): String? = null
    override fun save(kind: String, value: String) = Unit
}

/** 进程里只有这一份 */
object WriteMemories {
    @Volatile
    private var instance: WriteMemory? = null

    fun get(): WriteMemory = instance ?: WriteMemory().also { it.load(); instance = it }

    /** MainActivity.onCreate 调一次：接上偏好文件 */
    fun init(context: Context) {
        val sp = context.getSharedPreferences("write_memory", Context.MODE_PRIVATE)
        instance = WriteMemory(object : WriteMemory.Sink {
            override fun load(kind: String): String? = sp.getString(kind, null)
            override fun save(kind: String, value: String) { sp.edit().putString(kind, value).apply() }
        }).also { it.load() }
    }
}
