package top.linkora.mobile.valkey

import android.content.Context
import java.security.SecureRandom

data class ValkeyCredentials(
    val host: String,
    val port: Int,
    val password: String,
) {
    val endpoint: String
        get() = "$host:$port"

    val connectionUri: String
        get() = "redis://:$password@$host:$port/0"

    val redactedUri: String
        get() = "redis://:••••••••@$host:$port/0"

    fun environmentVariables(): Map<String, String> = mapOf(
        "VALKEY_HOST" to host,
        "VALKEY_PORT" to port.toString(),
        "VALKEY_PASSWORD" to password,
        "VALKEY_URL" to connectionUri,
        "REDIS_HOST" to host,
        "REDIS_PORT" to port.toString(),
        "REDIS_PASSWORD" to password,
        "REDIS_URL" to connectionUri,
    )
}

object ValkeyCredentialStore {
    const val HOST = "127.0.0.1"
    const val PORT = 6379
    private const val PREFERENCES_NAME = "valkey_credentials"
    private const val KEY_PASSWORD = "password"
    private const val PASSWORD_ALPHABET =
        "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"

    fun load(context: Context): ValkeyCredentials {
        val prefs = context.applicationContext.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE,
        )
        val password = prefs.getString(KEY_PASSWORD, null)
            ?.takeIf { it.length >= 24 }
            ?: generateSecret().also { generated ->
                prefs.edit().putString(KEY_PASSWORD, generated).apply()
            }
        return ValkeyCredentials(
            host = HOST,
            port = PORT,
            password = password,
        )
    }

    private fun generateSecret(length: Int = 32): String {
        val random = SecureRandom()
        return buildString(length) {
            repeat(length) {
                append(PASSWORD_ALPHABET[random.nextInt(PASSWORD_ALPHABET.length)])
            }
        }
    }
}
