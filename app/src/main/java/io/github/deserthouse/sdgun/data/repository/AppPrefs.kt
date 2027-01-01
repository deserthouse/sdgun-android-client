package io.github.deserthouse.sdgun.data.repository
import android.content.Context
import io.github.deserthouse.sdgun.core.network.SdApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 应用设置：SharedPreferences 持久化 + StateFlow 供 Compose 收集。
 */
class AppPrefs(context: Context) {

    private val sp = context.getSharedPreferences("sdgun_prefs", Context.MODE_PRIVATE)

    private val _dynamicColor = MutableStateFlow(sp.getBoolean(KEY_DYNAMIC_COLOR, true))
    val dynamicColor: StateFlow<Boolean> = _dynamicColor

    private val _webTheme = MutableStateFlow(sp.getBoolean(KEY_WEB_THEME, true))
    val webTheme: StateFlow<Boolean> = _webTheme

    private val _debugBridge = MutableStateFlow(sp.getBoolean(KEY_DEBUG_BRIDGE, true))
    val debugBridge: StateFlow<Boolean> = _debugBridge

    /** G4 假服务分支（debug 装机验证用）：off/confirm/reject/timeout/audit——off=真端点；
     *  uploadfail（批 A2 ⑥）= 假传输一律失败，发帖 / 回复面板里走「上传失败 → 移掉任务 → 提示消失」 */
    private val _mutationFake = MutableStateFlow(sp.getString(KEY_MUTATION_FAKE, "off") ?: "off")
    val mutationFake: StateFlow<String> = _mutationFake

    /** U3-b 合成个人数据（debug 装机走查用）：off/data/empty/error——off=真端点（需凭据） */
    private val _profileFake = MutableStateFlow(sp.getString(KEY_PROFILE_FAKE, "off") ?: "off")
    val profileFake: StateFlow<String> = _profileFake

    private val _textZoom = MutableStateFlow(sp.getInt(KEY_TEXT_ZOOM, 100))
    val textZoom: StateFlow<Int> = _textZoom

    /** U4 补真实现（A-R3）：原生阅读字号（Compose 正文独立缩放，与 WebView textZoom 分列） */
    private val _nativeFontScale = MutableStateFlow(sp.getInt(KEY_NATIVE_FONT_SCALE, 100))
    val nativeFontScale: StateFlow<Int> = _nativeFontScale

    fun setDynamicColor(v: Boolean) {
        sp.edit().putBoolean(KEY_DYNAMIC_COLOR, v).apply()
        _dynamicColor.value = v
    }

    fun setWebTheme(v: Boolean) {
        sp.edit().putBoolean(KEY_WEB_THEME, v).apply()
        _webTheme.value = v
    }

    fun setDebugBridge(v: Boolean) {
        sp.edit().putBoolean(KEY_DEBUG_BRIDGE, v).apply()
        _debugBridge.value = v
    }

    fun setMutationFake(v: String) {
        sp.edit().putString(KEY_MUTATION_FAKE, v).apply()
        _mutationFake.value = v
    }

    fun setProfileFake(v: String) {
        sp.edit().putString(KEY_PROFILE_FAKE, v).apply()
        _profileFake.value = v
    }

    fun setTextZoom(v: Int) {
        sp.edit().putInt(KEY_TEXT_ZOOM, v).apply()
        _textZoom.value = v
    }

    fun setNativeFontScale(v: Int) {
        sp.edit().putInt(KEY_NATIVE_FONT_SCALE, v).apply()
        _nativeFontScale.value = v
    }

    // ---- API 会话（R-A1）：token/账号/utdid，独立于 WebView Cookie 会话 ----

    // 令牌、账号、用户编号经 SessionStorage 落盘：用系统密钥库里的一把密钥包起来再存，不再明文（2026-12-12，独立复审 R7-24）。
    // 包不了的时候它自己退回原来的三个明文键；升级后第一次启动读到明文会当场迁走。下面三个键名是给上机脚本核对用的
    private val sessionStore = io.github.deserthouse.sdgun.core.session.SessionStorage(
        object : io.github.deserthouse.sdgun.core.session.SessionKv {
            override fun getString(key: String): String? =
                if (sp.contains(key)) sp.getString(key, null) else null

            override fun getLong(key: String): Long? =
                if (sp.contains(key)) sp.getLong(key, 0L) else null

            override fun commit(puts: Map<String, Any>, removes: Set<String>) {
                val e = sp.edit()
                puts.forEach { (k, v) ->
                    when (v) {
                        is String -> e.putString(k, v)
                        is Long -> e.putLong(k, v)
                        else -> throw IllegalArgumentException("unexpected value type: ${v::class.java.name}")
                    }
                }
                removes.forEach { e.remove(it) }
                // 这里用 commit 不用 apply：登录那一下写完要能在磁盘上看到（上机脚本冷启之后读文件核对），失败也只影响这一处
                e.commit()
            }
        },
        io.github.deserthouse.sdgun.core.session.AesGcmCipher {
            io.github.deserthouse.sdgun.core.session.keystoreAesKey()
        },
    )
    private val loadedSession: io.github.deserthouse.sdgun.core.session.SessionStorage.Stored? = sessionStore.load()

    private val _apiToken = MutableStateFlow(loadedSession?.token ?: "")
    val apiToken: StateFlow<String> = _apiToken

    private val _apiAccount = MutableStateFlow(loadedSession?.account ?: "")
    val apiAccount: StateFlow<String> = _apiAccount

    /** 登录用户 id（getUserInfo POST {id} 契约必需，A70-05） */
    private val _apiUserId = MutableStateFlow(loadedSession?.userId ?: 0L)
    val apiUserId: StateFlow<Long> = _apiUserId

    /** 客户端本地的设备身份（utdid）。2027-01-01（批 F，独立复审 R1-02）起只有一个来源：SdApi.utdid——
     *  此前这里写的是 `sp.getString(KEY_UTDID, "") ?: 生成`，缺键时 getString 回的是空串不是 null，那一句生成永远走不到，恒为空串 */
    val utdid: String get() = io.github.deserthouse.sdgun.core.network.SdApi.utdid()

    fun setApiSession(token: String, account: String, userId: Long = 0L) {
        sessionStore.save(io.github.deserthouse.sdgun.core.session.SessionStorage.Stored(token, account, userId))
        _apiToken.value = token
        _apiAccount.value = account
        _apiUserId.value = userId
    }

    fun clearApiSession() {
        sessionStore.clear()
        _apiToken.value = ""
        _apiAccount.value = ""
        _apiUserId.value = 0L
    }

    private companion object {
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_WEB_THEME = "web_theme"
        const val KEY_TEXT_ZOOM = "text_zoom"
        const val KEY_NATIVE_FONT_SCALE = "native_font_scale"

        const val KEY_DEBUG_BRIDGE = "debug_bridge"
        const val KEY_MUTATION_FAKE = "mutation_fake"
        const val KEY_PROFILE_FAKE = "profile_fake"
    }
}
