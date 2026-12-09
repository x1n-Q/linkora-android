package top.linkora.extension.pccontrol

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import top.linkora.pccontrol.contract.transport.PcControlCrypto
import top.linkora.pccontrol.contract.transport.PcControlTls
import top.linkora.pccontrol.contract.transport.PcControlTlsMaterial
import java.io.File
import java.net.InetAddress
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Persists the LAN panel's ECDSA P-256 TLS keypair and X.509 v3 certificate
 * in private app storage as a PKCS#12 archive whose random passphrase is sealed
 * with AndroidKeyStore AES-GCM.
 *
 * Keeping the certificate stable for the same private LAN IPv4 address lets the
 * user verify the SHA-256 fingerprint once on the phone and recognize unexpected
 * certificate changes, while [clear] / [rotate] forces a brand-new TLS identity
 * and triggers panel session revocation on the main app.
 */
class PcControlTlsIdentityStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val keyAlias = "${appContext.packageName}.pc-control-tls-pass"
    private val pkcs12File = File(appContext.filesDir, FILE_NAME)
    private val lock = Any()

    fun loadOrCreate(address: InetAddress, nowMs: Long = System.currentTimeMillis()): PcControlTlsMaterial? =
        synchronized(lock) {
            val password = getOrCreatePassphraseLocked() ?: return@synchronized null
            if (pkcs12File.isFile) {
                val existingBytes = runCatching { pkcs12File.readBytes() }.getOrNull()
                if (existingBytes != null) {
                    val loaded = PcControlTls.loadFromPkcs12(
                        pkcs12Bytes = existingBytes,
                        password = password,
                        expectedIp = address,
                        nowMs = nowMs,
                    )
                    if (loaded != null) {
                        password.fill('\u0000')
                        return@synchronized loaded
                    }
                }
            }
            val generated = runCatching {
                PcControlTls.generate(ipAddress = address, nowMs = nowMs)
            }.onFailure {
                Log.e(TAG, "Failed to generate LAN TLS identity: ${it.message}")
            }.getOrNull() ?: run {
                password.fill('\u0000')
                return@synchronized null
            }
            val persisted = runCatching {
                val archive = PcControlTls.saveToPkcs12(generated, password)
                val tmp = File(appContext.filesDir, "$FILE_NAME.tmp")
                tmp.writeBytes(archive)
                if (!tmp.renameTo(pkcs12File)) {
                    pkcs12File.writeBytes(archive)
                    tmp.delete()
                }
            }.isSuccess
            password.fill('\u0000')
            if (!persisted) {
                Log.w(TAG, "TLS certificate generated but could not be persisted to disk.")
            }
            generated
        }

    fun clear() = synchronized(lock) {
        runCatching { pkcs12File.delete() }
        runCatching { File(appContext.filesDir, "$FILE_NAME.tmp").delete() }
    }

    private fun getOrCreatePassphraseLocked(): CharArray? {
        val existing = decryptPassphraseLocked()
        if (existing != null && existing.isNotEmpty()) return existing
        val fresh = PcControlCrypto.randomToken(SecureRandom(), 32)
        val sealed = encryptLocked(fresh.toByteArray(Charsets.UTF_8)) ?: return null
        val saved = preferences.edit()
            .putString(KEY_PASS, sealed.first)
            .putString(KEY_PASS_IV, sealed.second)
            .commit()
        if (!saved) return null
        return fresh.toCharArray()
    }

    private fun encryptLocked(plaintext: ByteArray): Pair<String, String>? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ciphertext = Base64.encodeToString(cipher.doFinal(plaintext), Base64.NO_WRAP)
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        ciphertext to iv
    }.onFailure {
        Log.e(TAG, "Could not seal TLS keystore passphrase: ${it.message}")
    }.getOrNull()

    private fun decryptPassphraseLocked(): CharArray? {
        val ciphertext = preferences.getString(KEY_PASS, null) ?: return null
        val iv = preferences.getString(KEY_PASS_IV, null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)),
            )
            cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP))
                .toString(Charsets.UTF_8)
                .toCharArray()
        }.getOrNull()
    }

    private fun secretKey(): SecretKey {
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
        const val TAG = "PcControlTlsStore"
        const val PREFERENCES = "pc_control_tls_identity"
        const val FILE_NAME = "panel-tls.p12"
        const val KEY_PASS = "pass"
        const val KEY_PASS_IV = "pass_iv"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
