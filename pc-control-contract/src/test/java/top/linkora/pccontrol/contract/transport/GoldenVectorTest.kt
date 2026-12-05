package top.linkora.pccontrol.contract.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.KeyFactory
import java.security.spec.PKCS8EncodedKeySpec

/**
 * Pins this Kotlin implementation to the shared `pct/1` golden vectors in
 * `pc-companion/test/golden-vectors.json`; `pc-companion/test/golden-vectors.test.js`
 * asserts the same file from the PC side. Either side drifting fails here.
 */
class GoldenVectorTest {
    private val vectors: Map<String, String> = load()

    @Test
    fun pairingDerivationMatchesGoldenVectors() {
        val key = PcControlPairing.pairingKey(vectors.getValue("code"))
        assertEquals(vectors.getValue("pairingKeyHex"), PcControlCrypto.hex(key))
        assertEquals(
            vectors.getValue("pairRequestProof"),
            PcControlPairing.requestProof(
                key,
                vectors.getValue("clientId"),
                vectors.getValue("clientName"),
                vectors.getValue("clientPublicSpki"),
                vectors.getValue("timestampMs").toLong(),
                vectors.getValue("nonce"),
            ),
        )
        assertEquals(
            vectors.getValue("pairAckProof"),
            PcControlPairing.ackProof(
                key,
                vectors.getValue("clientId"),
                vectors.getValue("clientPublicSpki"),
                vectors.getValue("serverPublicSpki"),
                vectors.getValue("nonce"),
            ),
        )
    }

    @Test
    fun deviceSecretMatchesGoldenVectors() {
        val privateKey = KeyFactory.getInstance("EC").generatePrivate(
            PKCS8EncodedKeySpec(PcControlCrypto.fromBase64(vectors.getValue("clientPrivatePkcs8"))),
        )
        val peer = PcControlCrypto.decodePublicKey(vectors.getValue("serverPublicSpki"))
        val shared = PcControlCrypto.agree(privateKey, peer)
        val secret = PcControlPairing.deriveDeviceSecret(
            shared,
            vectors.getValue("clientId"),
            vectors.getValue("serverId"),
        )
        assertEquals(vectors.getValue("deviceSecretHex"), PcControlCrypto.hex(secret))
    }

    @Test
    fun requestProofAndEnvelopeMatchGoldenVectors() {
        val secret = secret()
        val request = goldenRequest(secret)
        assertEquals(vectors.getValue("requestProof"), request.proof)
        assertEquals(
            vectors.getValue("requestEnvelopeB64"),
            PcControlCrypto.base64(PcControlEnvelopes.encodeRequest(request).toByteArray()),
        )
        val decoded = PcControlEnvelopes.decodeRequest(
            String(PcControlCrypto.fromBase64(vectors.getValue("requestEnvelopeB64")), Charsets.UTF_8),
        )
        assertEquals(request, decoded)
    }

    @Test
    fun sealedResponseMatchesGoldenVectors() {
        val secret = secret()
        val request = goldenRequest(secret)
        val sealed = PcControlEnvelopes.sealResponse(secret, request, 200, PLAINTEXT)
        assertEquals(vectors.getValue("responseKeyHex"), PcControlCrypto.hex(
            PcControlRequestAuth.responseKey(secret, request.clientId, request.nonce),
        ))
        assertEquals(vectors.getValue("responseIvHex"), PcControlCrypto.hex(
            PcControlRequestAuth.responseIv(secret, request.clientId, request.nonce),
        ))
        assertEquals(vectors.getValue("responseProof"), sealed.serverProof)
        assertEquals(vectors.getValue("responseCipher"), sealed.cipher)
        assertEquals(
            PLAINTEXT,
            PcControlEnvelopes.openResponse(secret, request, 200, sealed.cipher, sealed.serverProof),
        )
        val envelope = PcControlEnvelopes.encodeResponse(
            clientId = request.clientId,
            nonce = request.nonce,
            status = 200,
            error = null,
            sealed = sealed,
        )
        assertEquals(
            vectors.getValue("responseEnvelopeB64"),
            PcControlCrypto.base64(envelope.toByteArray()),
        )
        val fields = PcControlEnvelopeCodec(PcControlTransport.ENVELOPE_HEADER).decode(envelope)
        assertEquals("response", fields["kind"])
        assertEquals(request.clientId, fields["clientId"])
        assertEquals(sealed.serverProof, fields["serverProof"])
    }

    private fun secret(): ByteArray = vectors.getValue("deviceSecretHex").chunked(2)
        .map { it.toInt(16).toByte() }
        .toByteArray()

    private fun goldenRequest(secret: ByteArray): PcControlTransportRequest {
        val timestampMs = vectors.getValue("timestampMs").toLong()
        val nonce = vectors.getValue("nonce")
        val clientId = vectors.getValue("clientId")
        val sessionId = vectors.getValue("sessionId")
        val method = vectors.getValue("method")
        val path = vectors.getValue("path")
        return PcControlTransportRequest(
            clientId = clientId,
            sessionId = sessionId,
            method = method,
            path = path,
            query = mapOf("limit" to vectors.getValue("queryLimit")),
            timestampMs = timestampMs,
            nonce = nonce,
            proof = PcControlRequestAuth.proof(
                secret,
                clientId,
                sessionId,
                method,
                path,
                timestampMs,
                nonce,
            ),
        )
    }

    private fun load(): Map<String, String> {
        val dir = System.getProperty("pccompanion.goldenDir")?.let(::File)
            ?: File("../pc-companion/test")
        val file = File(dir, "golden-vectors.json")
        assertTrue("Missing golden vectors at ${file.absolutePath}", file.isFile)
        val text = file.readText()
        return Regex("\"([A-Za-z0-9_]+)\"\\s*:\\s*\"([^\"]*)\"")
            .findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    private companion object {
        const val PLAINTEXT = "{\"ok\":true}"
    }
}
