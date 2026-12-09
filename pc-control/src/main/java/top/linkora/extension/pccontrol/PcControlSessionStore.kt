package top.linkora.extension.pccontrol

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import top.linkora.pccontrol.contract.PcControlSession
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class PcControlSessionStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val keyAlias = "${appContext.packageName}.pc-control-session"

    fun setActivated(activated: Boolean) {
        // commit(), not apply(): activation runs in a broadcast receiver whose
        // process can be reclaimed as soon as onReceive returns.
        preferences.edit().putBoolean(KEY_ACTIVATED, activated).commit()
        if (!activated) clearSession()
    }

    fun isActivated(): Boolean = preferences.getBoolean(KEY_ACTIVATED, false)

    fun setUseHttps(useHttps: Boolean) {
        preferences.edit().putBoolean(KEY_USE_HTTPS, useHttps).commit()
    }

    /** Defaults to true (HTTPS enabled) unless the user explicitly disables it. */
    fun isUseHttps(): Boolean = preferences.getBoolean(KEY_USE_HTTPS, true)

    fun save(session: PcControlSession) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
        val encrypted = cipher.doFinal(session.token.toByteArray(Charsets.UTF_8))
        preferences.edit()
            .putString(KEY_TOKEN, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putLong(KEY_EXPIRES_AT, session.expiresAtEpochMs)
            .apply()
    }

    fun read(): PcControlSession? {
        val expiry = preferences.getLong(KEY_EXPIRES_AT, 0L)
        if (expiry <= System.currentTimeMillis()) {
            clearSession()
            return null
        }
        return runCatching {
            val encrypted = Base64.decode(preferences.getString(KEY_TOKEN, null), Base64.NO_WRAP)
            val iv = Base64.decode(preferences.getString(KEY_IV, null), Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(128, iv))
            PcControlSession(cipher.doFinal(encrypted).toString(Charsets.UTF_8), expiry)
        }.getOrNull()
    }

    fun clearSession() {
        preferences.edit().remove(KEY_TOKEN).remove(KEY_IV).remove(KEY_EXPIRES_AT).apply()
    }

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

    private companion object {
        const val PREFERENCES = "pc_control_extension"
        const val KEY_ACTIVATED = "activated"
        const val KEY_USE_HTTPS = "use_https"
        const val KEY_TOKEN = "token"
        const val KEY_IV = "iv"
        const val KEY_EXPIRES_AT = "expires_at"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
