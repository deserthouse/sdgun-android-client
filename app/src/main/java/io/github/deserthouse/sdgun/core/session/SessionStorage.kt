package io.github.deserthouse.sdgun.core.session

import org.json.JSONObject
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 会话落盘（2026-12-12，独立复审 R7-24）：令牌、账号、用户编号不再明文放进普通 SharedPreferences。
 * 三样打成一份，用系统密钥库（Android Keystore）里的一把 AES-GCM 密钥包一层再落盘，密钥不出密钥库。
 *
 * - **包不了的时候不比原来差**：加密这一步失败，就照 2.6.2 及以前的样子明文落盘（[LEGACY_TOKEN] 那三个键）；读的时候两种形态都认。
 * - **升级**：2.6.2 及以前装过的，第一次启动读到明文；能包就当场迁成包起来的一份、把明文删掉。
 * - **解不开**（密钥库里的密钥没了、这份数据被拷到了别的设备上）就当没有登录，把解不开的那一份删掉。不崩，不留在半个状态。
 *
 * 落盘只经过 [SessionKv] 这一个最小接口（SharedPreferences 的几个用法），JVM 测试给内存实现；加密换成 [SecretCipher]。
 */
internal interface SessionKv {
    fun getString(key: String): String?
    fun getLong(key: String): Long?

    /** 一次提交：先写 [puts]（值是 String 或 Long），再删 [removes] */
    fun commit(puts: Map<String, Any>, removes: Set<String>)
}

/** 包一层 / 拆开。回 null = 这台设备上包不了 / 这一份解不开 */
internal interface SecretCipher {
    fun seal(plain: String): String?
    fun open(boxed: String): String?
}

/**
 * AES-GCM。一份 = 12 字节的随机 IV + 密文（带 16 字节的认证标签），外面套一层 Base64。
 * [key] 每次用时再取（取不到、失效了都回 null，由调用方退回明文）；任何一步抛异常都按「包不了 / 解不开」处理。
 * 加密这一段与密钥从哪来无关：JVM 测试给一把普通的 AES 密钥，设备上是密钥库里的（见 [keystoreAesKey]）。
 */
internal class AesGcmCipher(private val key: () -> SecretKey?) : SecretCipher {

    override fun seal(plain: String): String? {
        val k = key() ?: return null
        return runCatching {
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.ENCRYPT_MODE, k)
            val iv = c.iv
            if (iv.size != IV_LEN) return null
            val sealed = iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
            Base64.getEncoder().encodeToString(sealed)
        }.getOrNull()
    }

    override fun open(boxed: String): String? {
        return runCatching {
            val all = Base64.getDecoder().decode(boxed.trim())
            if (all.size <= IV_LEN + TAG_LEN) return null
            val k = key() ?: return null
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_LEN * 8, all, 0, IV_LEN))
            String(c.doFinal(all, IV_LEN, all.size - IV_LEN), Charsets.UTF_8)
        }.getOrNull()
    }

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_LEN = 12
        const val TAG_LEN = 16
    }
}

/**
 * 系统密钥库里的一把 AES-256 密钥：别名 [alias] 下没有就生成一把。取不到、生成不了都回 null（调用方退回明文，不崩）。
 * 不绑锁屏凭据（解密不要求解锁），所以改锁屏不会让它失效；密钥绑定这台设备的这枚密钥库，数据拷到别处解不开。
 */
internal fun keystoreAesKey(alias: String = "sdgun_session_v1"): SecretKey? = runCatching {
    val ks = java.security.KeyStore.getInstance(PROVIDER).apply { load(null) }
    (ks.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance(ALGORITHM, PROVIDER).run {
        init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                alias,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }
}.getOrNull()

private const val PROVIDER = "AndroidKeyStore"
private const val ALGORITHM = "AES"

/** 会话落盘的读写与迁移。逻辑只有这一份，JVM 直测。 */
internal class SessionStorage(private val kv: SessionKv, private val cipher: SecretCipher) {

    data class Stored(val token: String, val account: String, val userId: Long)

    /**
     * 读出会话；没有（或者解不开）就是 null。
     * 先看包起来的那一份：解得开、里面有令牌，就是它。解不开或者里面没有令牌，把那一份删掉，再看明文。
     * 明文在：读出来，能包就当场迁走（写包起来的一份、删明文）。
     */
    fun load(): Stored? {
        kv.getString(BOX)?.let { boxed ->
            val stored = runCatching { cipher.open(boxed) }.getOrNull()?.let { parse(it) }
            if (stored != null) return stored
            kv.commit(emptyMap(), setOf(BOX))
        }
        val token = kv.getString(LEGACY_TOKEN)?.takeIf { it.isNotBlank() } ?: return null
        val legacy = Stored(token, kv.getString(LEGACY_ACCOUNT) ?: "", kv.getLong(LEGACY_USER_ID) ?: 0L)
        if (runCatching { cipher.seal(format(legacy)) }.getOrNull() != null) save(legacy)
        return legacy
    }

    /** 写入会话。包得了就只留包起来的一份；包不了就明文（并把上一次包起来的那一份清掉，两份不并存） */
    fun save(s: Stored) {
        val boxed = runCatching { cipher.seal(format(s)) }.getOrNull()
        if (boxed != null) {
            kv.commit(mapOf(BOX to boxed), setOf(LEGACY_TOKEN, LEGACY_ACCOUNT, LEGACY_USER_ID))
        } else {
            kv.commit(
                mapOf(LEGACY_TOKEN to s.token, LEGACY_ACCOUNT to s.account, LEGACY_USER_ID to s.userId),
                setOf(BOX),
            )
        }
    }

    /** 两种形态一起清 */
    fun clear() {
        kv.commit(emptyMap(), setOf(BOX, LEGACY_TOKEN, LEGACY_ACCOUNT, LEGACY_USER_ID))
    }

    private fun format(s: Stored): String =
        JSONObject().put("t", s.token).put("a", s.account).put("u", s.userId).toString()

    private fun parse(plain: String): Stored? = runCatching {
        val o = JSONObject(plain)
        Stored(o.getString("t"), o.optString("a"), o.optLong("u", 0L)).takeIf { it.token.isNotBlank() }
    }.getOrNull()

    companion object {
        /** 包起来的那一份（Base64） */
        const val BOX = "api_session_box"

        /** 2.6.2 及以前的三个明文键，键名不变（包不了的时候仍然这么存） */
        const val LEGACY_TOKEN = "api_token"
        const val LEGACY_ACCOUNT = "api_account"
        const val LEGACY_USER_ID = "api_user_id"
    }
}
