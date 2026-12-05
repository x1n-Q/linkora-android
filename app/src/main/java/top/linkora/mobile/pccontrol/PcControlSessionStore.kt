package top.linkora.mobile.pccontrol

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import top.linkora.pccontrol.contract.PcControlCapability
import top.linkora.pccontrol.contract.PcControlCapabilityIds
import top.linkora.pccontrol.contract.PcControlClientInfo
import top.linkora.pccontrol.contract.PcControlContract
import top.linkora.pccontrol.contract.PcControlSession
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class PcControlSessionSnapshot(
    val enabled: Boolean,
    val session: PcControlSession?,
    val lastHandshakeAtEpochMs: Long?,
    val clientVersion: String?,
)

/** Stores approval and the current credential locally; the plaintext token never enters preferences. */
class PcControlSessionStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val keyAlias = "${appContext.packageName}.pc-control-session"
    private val lock = Any()

    fun setEnabled(enabled: Boolean) = synchronized(lock) {
        if (enabled) {
            preferences.edit().putBoolean(KEY_ENABLED, true).apply()
            ensureSessionLocked()
        } else {
            revokeLocked()
        }
    }

    fun access(): PcControlAccess = synchronized(lock) {
        if (!preferences.getBoolean(KEY_ENABLED, false)) return@synchronized PcControlAccess.Disabled
        // This method is reachable only through the signature-verified Binder
        // broker. Rotate an expired internal extension credential while the
        // user-facing Server Management switch remains enabled.
        val session = ensureSessionLocked()
        PcControlAccess.Enabled(
            session = session,
            capabilities = listOf(
                PcControlCapability(
                    id = PcControlCapabilityIds.LOCAL_SESSION,
                    protocolVersion = PcControlContract.PROTOCOL_VERSION,
                    granted = true,
                ),
                PcControlCapability(
                    id = PcControlCapabilityIds.READ_ONLY_STATUS,
                    protocolVersion = PcControlContract.PROTOCOL_VERSION,
                    granted = true,
                ),
            ),
        )
    }

    fun recordHandshake(clientInfo: PcControlClientInfo) {
        preferences.edit()
            .putLong(KEY_LAST_HANDSHAKE, System.currentTimeMillis())
            .putString(KEY_CLIENT_VERSION, clientInfo.clientVersion)
            .apply()
    }

    fun snapshot(): PcControlSessionSnapshot = synchronized(lock) {
        val enabled = preferences.getBoolean(KEY_ENABLED, false)
        val expiry = preferences.getLong(KEY_EXPIRES_AT, 0L)
        val session = if (enabled && expiry > System.currentTimeMillis()) {
            decryptToken()?.let { PcControlSession(it, expiry) }
        } else {
            null
        }
        PcControlSessionSnapshot(
            enabled = enabled,
            session = session,
            lastHandshakeAtEpochMs = preferences.getLong(KEY_LAST_HANDSHAKE, 0L).takeIf { it > 0L },
            clientVersion = preferences.getString(KEY_CLIENT_VERSION, null),
        )
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        preferences.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
    }

    private fun ensureSessionLocked(): PcControlSession {
        val now = System.currentTimeMillis()
        val expiry = preferences.getLong(KEY_EXPIRES_AT, 0L)
        val existing = if (expiry > now) decryptToken() else null
        if (existing != null) return PcControlSession(existing, expiry)

        val tokenBytes = ByteArray(32).also(SecureRandom()::nextBytes)
        val token = Base64.encodeToString(tokenBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val newExpiry = now + SESSION_DURATION_MS
        encryptToken(token)
        preferences.edit().putLong(KEY_EXPIRES_AT, newExpiry).apply()
        return PcControlSession(token, newExpiry)
    }

    private fun revokeLocked() {
        preferences.edit()
            .putBoolean(KEY_ENABLED, false)
            .remove(KEY_TOKEN)
            .remove(KEY_IV)
            .remove(KEY_EXPIRES_AT)
            .remove(KEY_LAST_HANDSHAKE)
            .remove(KEY_CLIENT_VERSION)
            .apply()
    }

    private fun encryptToken(token: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        preferences.edit()
            .putString(KEY_TOKEN, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    private fun decryptToken(): String? = runCatching {
        val encrypted = Base64.decode(preferences.getString(KEY_TOKEN, null), Base64.NO_WRAP)
        val iv = Base64.decode(preferences.getString(KEY_IV, null), Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(128, iv))
        cipher.doFinal(encrypted).toString(Charsets.UTF_8)
    }.getOrNull()

    private fun encryptionKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    keyAlias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    companion object {
        private const val PREFERENCES = "pc_control"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_TOKEN = "token"
        private const val KEY_IV = "iv"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_LAST_HANDSHAKE = "last_handshake"
        private const val KEY_CLIENT_VERSION = "client_version"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val SESSION_DURATION_MS = 30L * 60L * 1000L
        const val SESSION_DURATION_MINUTES = 30
    }
}
