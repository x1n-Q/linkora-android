package top.linkora.pccontrol.contract.transport

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.Inet4Address
import java.net.InetAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Persisted or freshly generated TLS identity for the private LAN panel.
 *
 * Uses standard platform JCA/JSSE primitives only: ECDSA P-256 (`secp256r1`),
 * `SHA256withECDSA`, X.509 v3 with an IPv4 Subject Alternative Name matching
 * the bound private LAN address, and JSSE TLS 1.2/1.3 (`SSLContext`).
 */
data class PcControlTlsMaterial(
    val privateKey: PrivateKey,
    val certificate: X509Certificate,
    val sslContext: SSLContext,
    val sha256FingerprintHex: String,
    val formattedFingerprint: String,
    val ipAddress: String,
    val notAfterEpochMs: Long,
)

object PcControlTls {
    private const val KEYSTORE_ALIAS = "linkora-panel-tls"
    private const val MIN_REMAINING_VALIDITY_MS = 7L * 24L * 60L * 60L * 1_000L
    private const val CLOCK_SKEW_GRACE_MS = 5L * 60L * 1_000L
    private const val DEFAULT_VALIDITY_DAYS = 365L
    private val HEX_64 = Regex("^[0-9a-f]{64}$")

    fun isValidFingerprint(hex: String?): Boolean =
        !hex.isNullOrBlank() && HEX_64.matches(hex)

    fun sha256Fingerprint(certificate: X509Certificate): String =
        PcControlCrypto.hex(PcControlCrypto.sha256(certificate.encoded))

    fun formatFingerprint(hex: String): String {
        val clean = hex.trim().lowercase(Locale.US)
        if (!HEX_64.matches(clean)) return ""
        return clean.uppercase(Locale.US).chunked(2).joinToString(":")
    }

    /**
     * Generates a fresh ECDSA P-256 keypair and RFC 5280 X.509 v3 server
     * certificate bound to [ipAddress] via its IPv4 Subject Alternative Name.
     */
    fun generate(
        ipAddress: InetAddress,
        nowMs: Long = System.currentTimeMillis(),
        validityDays: Long = DEFAULT_VALIDITY_DAYS,
        random: SecureRandom = SecureRandom(),
    ): PcControlTlsMaterial {
        require(ipAddress is Inet4Address) { "TLS LAN certificate requires an IPv4 address." }
        val keyPair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"), random)
        }.generateKeyPair()
        val notBefore = Date(nowMs - CLOCK_SKEW_GRACE_MS)
        val notAfter = Date(nowMs + validityDays * 24L * 60L * 60L * 1_000L)
        val cert = buildSignedX509Certificate(
            keyPair = keyPair,
            ipAddress = ipAddress,
            notBefore = notBefore,
            notAfter = notAfter,
            random = random,
        )
        // Verify with platform X.509 parser and signature verifier before accepting.
        cert.verify(keyPair.public)
        return buildMaterial(
            privateKey = keyPair.private,
            certificate = cert,
            ipAddress = ipAddress,
        )
    }

    /** Saves [material] to a password-protected PKCS#12 archive. */
    fun saveToPkcs12(material: PcControlTlsMaterial, password: CharArray): ByteArray {
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, password)
            setKeyEntry(KEYSTORE_ALIAS, material.privateKey, password, arrayOf(material.certificate))
        }
        return ByteArrayOutputStream().use { output ->
            keyStore.store(output, password)
            output.toByteArray()
        }
    }

    /**
     * Loads a persisted PKCS#12 TLS identity if and only if it decrypts cleanly,
     * is valid for [nowMs], has at least 7 days of remaining validity, and its
     * IPv4 Subject Alternative Name matches [expectedIp].
     */
    fun loadFromPkcs12(
        pkcs12Bytes: ByteArray,
        password: CharArray,
        expectedIp: InetAddress,
        nowMs: Long = System.currentTimeMillis(),
    ): PcControlTlsMaterial? {
        if (expectedIp !is Inet4Address || pkcs12Bytes.isEmpty()) return null
        return runCatching {
            val keyStore = KeyStore.getInstance("PKCS12").apply {
                load(ByteArrayInputStream(pkcs12Bytes), password)
            }
            val privateKey = keyStore.getKey(KEYSTORE_ALIAS, password) as? PrivateKey ?: return null
            val cert = keyStore.getCertificate(KEYSTORE_ALIAS) as? X509Certificate ?: return null
            cert.checkValidity(Date(nowMs))
            if (cert.notAfter.time - nowMs < MIN_REMAINING_VALIDITY_MS) return null
            if (!hasMatchingIpSan(cert, expectedIp.hostAddress.orEmpty())) return null
            cert.verify(cert.publicKey)
            buildMaterial(privateKey, cert, expectedIp)
        }.getOrNull()
    }

