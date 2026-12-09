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

    /**
     * Builds a client [SSLContext] that accepts ONLY a server presenting the
     * exact SHA-256 certificate fingerprint [expectedFingerprintHex] (used by
     * tests and pinned clients).
     */
    fun pinnedClientSslContext(expectedFingerprintHex: String): SSLContext {
        require(isValidFingerprint(expectedFingerprintHex)) { "Invalid expected TLS fingerprint." }
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                throw java.security.cert.CertificateException("Client certs not supported.")
            }

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val leaf = chain.firstOrNull()
                    ?: throw java.security.cert.CertificateException("Empty server certificate chain.")
                val actual = sha256Fingerprint(leaf)
                if (!PcControlCrypto.constantTimeEquals(actual, expectedFingerprintHex)) {
                    throw java.security.cert.CertificateException(
                        "Server TLS fingerprint mismatch: expected=$expectedFingerprintHex actual=$actual",
                    )
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }
    }

    private fun buildMaterial(
        privateKey: PrivateKey,
        certificate: X509Certificate,
        ipAddress: Inet4Address,
    ): PcControlTlsMaterial {
        val ephemeralPassword = PcControlCrypto.randomToken(SecureRandom(), 16).toCharArray()
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, ephemeralPassword)
            setKeyEntry(KEYSTORE_ALIAS, privateKey, ephemeralPassword, arrayOf(certificate))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, ephemeralPassword)
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, SecureRandom())
        }
        ephemeralPassword.fill('\u0000')
        val fingerprint = sha256Fingerprint(certificate)
        return PcControlTlsMaterial(
            privateKey = privateKey,
            certificate = certificate,
            sslContext = sslContext,
            sha256FingerprintHex = fingerprint,
            formattedFingerprint = formatFingerprint(fingerprint),
            ipAddress = ipAddress.hostAddress.orEmpty(),
            notAfterEpochMs = certificate.notAfter.time,
        )
    }

    private fun hasMatchingIpSan(cert: X509Certificate, expectedIp: String): Boolean {
        val sans = cert.subjectAlternativeNames ?: return false
        return sans.any { entry ->
            entry.size >= 2 && (entry[0] as? Int) == 7 && (entry[1] as? String) == expectedIp
        }
    }

    // --------------------------------------------------------- RFC 5280 DER X.509 v3

    private fun buildSignedX509Certificate(
        keyPair: KeyPair,
        ipAddress: Inet4Address,
        notBefore: Date,
        notAfter: Date,
        random: SecureRandom,
    ): X509Certificate {
        // Positive 128-bit serial number
        val serialBytes = ByteArray(16).also(random::nextBytes)
        serialBytes[0] = (serialBytes[0].toInt() and 0x7F).toByte()
        if (serialBytes.all { it == 0.toByte() }) serialBytes[15] = 1
        val serial = BigInteger(1, serialBytes)

        val sigAlgId = derSequence(derOid(intArrayOf(1, 2, 840, 10045, 4, 3, 2))) // ecdsa-with-SHA256
        val name = derSequence(
            derSet(
                derSequence(
                    derOid(intArrayOf(2, 5, 4, 10)), // organizationName
                    derUtf8String("Linkora"),
                ),
            ),
            derSet(
                derSequence(
                    derOid(intArrayOf(2, 5, 4, 3)), // commonName
                    derUtf8String("Linkora Server Management"),
                ),
            ),
        )
        val validity = derSequence(derTime(notBefore), derTime(notAfter))
        val spki = keyPair.public.encoded

        // Extensions: BasicConstraints (CA=false), KeyUsage (digitalSignature), EKU (serverAuth), SAN (IPv4)
        val basicConstraintsExt = derExtension(
            oid = intArrayOf(2, 5, 29, 19),
            critical = true,
            value = derSequence(),
        )
        // digitalSignature = bit 0 -> unusedBits=7, byte=0x80
        val keyUsageExt = derExtension(
            oid = intArrayOf(2, 5, 29, 15),
            critical = true,
            value = derBitString(byteArrayOf(0x80.toByte()), unusedBits = 7),
        )
        val extKeyUsageExt = derExtension(
            oid = intArrayOf(2, 5, 29, 37),
            critical = false,
            value = derSequence(derOid(intArrayOf(1, 3, 6, 1, 5, 5, 7, 3, 1))), // id-kp-serverAuth
        )
        val sanExt = derExtension(
            oid = intArrayOf(2, 5, 29, 17),
            critical = false,
            value = derSequence(derContextPrimitive(7, ipAddress.address)), // iPAddress [7] IMPLICIT OCTET STRING
        )
        val extensions = derExplicitTag(
            3,
            derSequence(basicConstraintsExt, keyUsageExt, extKeyUsageExt, sanExt),
        )

        val tbsCert = derSequence(
            derExplicitTag(0, derInteger(BigInteger.valueOf(2))), // v3
            derInteger(serial),
            sigAlgId,
            name,
            validity,
            name,
            spki,
            extensions,
        )

        val signatureBytes = Signature.getInstance("SHA256withECDSA").apply {
            initSign(keyPair.private, random)
            update(tbsCert)
        }.sign()

        val fullCertDer = derSequence(
            tbsCert,
            sigAlgId,
            derBitString(signatureBytes, unusedBits = 0),
        )
        return CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(fullCertDer)) as X509Certificate
    }

    private fun derExtension(oid: IntArray, critical: Boolean, value: ByteArray): ByteArray =
        if (critical) {
            derSequence(derOid(oid), byteArrayOf(0x01, 0x01, 0xFF.toByte()), derOctetString(value))
        } else {
            derSequence(derOid(oid), derOctetString(value))
        }

    private fun derSequence(vararg elements: ByteArray): ByteArray =
        derWrap(0x30, concat(*elements))

    private fun derSet(vararg elements: ByteArray): ByteArray =
        derWrap(0x31, concat(*elements))

    private fun derExplicitTag(tagNumber: Int, inner: ByteArray): ByteArray =
        derWrap(0xA0 or tagNumber, inner)

    private fun derContextPrimitive(tagNumber: Int, value: ByteArray): ByteArray =
        derWrap(0x80 or tagNumber, value)

    private fun derInteger(value: BigInteger): ByteArray =
        derWrap(0x02, value.toByteArray())

    private fun derOctetString(bytes: ByteArray): ByteArray =
        derWrap(0x04, bytes)

    private fun derUtf8String(text: String): ByteArray =
        derWrap(0x0C, text.toByteArray(Charsets.UTF_8))

    private fun derBitString(bytes: ByteArray, unusedBits: Int): ByteArray {
        val out = ByteArray(bytes.size + 1)
        out[0] = unusedBits.toByte()
        bytes.copyInto(out, 1)
        return derWrap(0x03, out)
    }

    private fun derTime(date: Date): ByteArray {
        val utc = TimeZone.getTimeZone("UTC")
        val yearFormat = SimpleDateFormat("yyyy", Locale.US).apply { timeZone = utc }
        val year = yearFormat.format(date).toInt()
        return if (year in 1950..2049) {
            val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = utc }
            derWrap(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
        } else {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply { timeZone = utc }
            derWrap(0x18, fmt.format(date).toByteArray(Charsets.US_ASCII))
        }
    }

    private fun derOid(arcs: IntArray): ByteArray {
        require(arcs.size >= 2)
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        for (i in 2 until arcs.size) {
            var v = arcs[i]
            val stack = IntArray(5)
            var len = 0
            stack[len++] = v and 0x7F
            v = v ushr 7
            while (v > 0) {
                stack[len++] = (v and 0x7F) or 0x80
                v = v ushr 7
            }
            for (j in len - 1 downTo 0) out.write(stack[j])
        }
        return derWrap(0x06, out.toByteArray())
    }

    private fun derWrap(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag)
        val len = content.size
        when {
            len < 0x80 -> out.write(len)
            len <= 0xFF -> {
                out.write(0x81)
                out.write(len)
            }
            len <= 0xFFFF -> {
                out.write(0x82)
                out.write(len ushr 8)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write(len ushr 16)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val total = parts.sumOf { it.size }
        val out = ByteArray(total)
        var offset = 0
        for (part in parts) {
            part.copyInto(out, offset)
            offset += part.size
        }
        return out
    }
}
