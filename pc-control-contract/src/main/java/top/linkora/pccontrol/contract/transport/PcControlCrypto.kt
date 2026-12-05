package top.linkora.pccontrol.contract.transport

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Raised when transport material cannot be produced or verified. */
class PcControlCryptoException(message: String) : Exception(message)

/**
 * The cryptographic primitives of the PC Control transport.
 *
 * Everything here is standard JCA/JCE: no provider-specific APIs and no
 * third-party dependency, so the same code runs on Android and in JVM tests.
 * All comparisons of secret-derived values go through [constantTimeEquals].
 */
object PcControlCrypto {
    const val SECRET_BYTES = 32
    const val NONCE_BYTES = 16
    const val GCM_IV_BYTES = 12
    const val GCM_TAG_BITS = 128
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val AES_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val EC_CURVE = "secp256r1"

    private val encoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder: Base64.Decoder = Base64.getUrlDecoder()

    fun randomBytes(random: SecureRandom, size: Int): ByteArray =
        ByteArray(size).also(random::nextBytes)

    fun randomToken(random: SecureRandom, size: Int): String = base64(randomBytes(random, size))

    fun base64(bytes: ByteArray): String = encoder.encodeToString(bytes)

    fun fromBase64(value: String): ByteArray = try {
        decoder.decode(value)
    } catch (error: IllegalArgumentException) {
        throw PcControlCryptoException("Value is not valid base64url.")
    }

    fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        bytes.forEach { byte ->
            val value = byte.toInt() and 0xFF
            append("0123456789abcdef"[value ushr 4])
            append("0123456789abcdef"[value and 0x0F])
        }
    }

    fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    fun sha256Hex(text: String): String = hex(sha256(text.toByteArray(Charsets.UTF_8)))

    fun hmac(key: ByteArray, message: ByteArray): ByteArray =
        Mac.getInstance(HMAC_ALGORITHM).apply {
            init(SecretKeySpec(key, HMAC_ALGORITHM))
        }.doFinal(message)

    fun hmacHex(key: ByteArray, message: String): String =
        hex(hmac(key, message.toByteArray(Charsets.UTF_8)))

    fun hmacBase64(key: ByteArray, message: String): String =
        base64(hmac(key, message.toByteArray(Charsets.UTF_8)))

    /** Compares without leaking the position of the first differing byte. */
    fun constantTimeEquals(left: ByteArray, right: ByteArray): Boolean =
        MessageDigest.isEqual(left, right)

    fun constantTimeEquals(left: String, right: String): Boolean =
        constantTimeEquals(left.toByteArray(Charsets.UTF_8), right.toByteArray(Charsets.UTF_8))

    /** HKDF-SHA256 (RFC 5869) with a fixed 32-byte output length. */
    fun hkdf(
        inputKeyMaterial: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        length: Int = SECRET_BYTES,
    ): ByteArray {
        if (length <= 0 || length > 255 * 32) {
            throw PcControlCryptoException("Unsupported HKDF output length.")
        }
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val pseudoRandomKey = hmac(effectiveSalt, inputKeyMaterial)
        val output = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val block = hmac(
                pseudoRandomKey,
                previous + info + byteArrayOf(counter.toByte()),
            )
            val take = minOf(block.size, length - offset)
            block.copyInto(output, offset, 0, take)
            offset += take
            previous = block
            counter += 1
        }
        return output
    }

    fun seal(key: ByteArray, iv: ByteArray, plaintext: ByteArray): ByteArray {
        if (key.size != SECRET_BYTES) throw PcControlCryptoException("Bad AES key length.")
        if (iv.size != GCM_IV_BYTES) throw PcControlCryptoException("Bad AES-GCM IV length.")
        return Cipher.getInstance(AES_TRANSFORMATION).run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            doFinal(plaintext)
        }
    }

    fun open(key: ByteArray, iv: ByteArray, ciphertext: ByteArray): ByteArray {
        if (key.size != SECRET_BYTES) throw PcControlCryptoException("Bad AES key length.")
        if (iv.size != GCM_IV_BYTES) throw PcControlCryptoException("Bad AES-GCM IV length.")
        return try {
            Cipher.getInstance(AES_TRANSFORMATION).run {
                init(
                    Cipher.DECRYPT_MODE,
                    SecretKeySpec(key, "AES"),
                    GCMParameterSpec(GCM_TAG_BITS, iv),
                )
                doFinal(ciphertext)
            }
        } catch (error: Exception) {
            throw PcControlCryptoException("Encrypted payload could not be opened.")
        }
    }

    /** Generates a fresh P-256 key pair for one pairing exchange. */
    fun newKeyPair(random: SecureRandom): KeyPair =
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec(EC_CURVE), random)
        }.generateKeyPair()

    fun encodePublicKey(key: PublicKey): String = base64(key.encoded)

    fun decodePublicKey(encoded: String): PublicKey = try {
        KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(fromBase64(encoded)))
    } catch (error: Exception) {
        throw PcControlCryptoException("Peer public key could not be decoded.")
    }

    /**
     * ECDH over P-256. The returned secret is the raw x coordinate of the
     * shared point, which is what every standard implementation exports.
     */
    fun agree(privateKey: PrivateKey, peerPublicKey: PublicKey): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH").apply {
            init(privateKey)
            doPhase(peerPublicKey, true)
        }
        val secret = agreement.generateSecret()
        if (secret.size != SECRET_BYTES) {
            throw PcControlCryptoException("Unexpected ECDH secret length.")
        }
        return secret
    }
}
