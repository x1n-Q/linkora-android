package top.linkora.pccontrol.contract.transport

import java.security.KeyPair
import java.security.SecureRandom

/**
 * Pairing transcript shared by the phone, the extension relay and the PC
 * companion.
 *
 * The pairing code is a short-lived, single-use, human-typed secret. It never
 * travels over the network: both sides derive a key from it and prove
 * knowledge of that key inside the transcript. The long-term device secret is
 * an ECDH result, so no secret is ever transmitted and a passive LAN observer
 * who records the exchange cannot derive it without the code.
 */
object PcControlPairing {
    const val PAIR_REQUEST_KIND = "pair"
    const val PAIR_ACK_KIND = "pairAck"
    const val PROTOCOL_TAG = "pct/pair/1"
    const val ACK_TAG = "pct/pairAck/1"
    const val KEY_DERIVATION_TAG = "linkora-pc-pairing-v1"
    const val SESSION_DERIVATION_TAG = "linkora-pc-session-v1"

    /** Uppercases, strips separators and validates a user-typed pairing code. */
    fun normalizeCode(input: String): String =
        input.uppercase().filter { it.isLetterOrDigit() }

    fun isValidCode(code: String): Boolean =
        code.length == PcControlTransport.PAIRING_CODE_LENGTH && code.all { character ->
            PcControlTransport.PAIRING_CODE_ALPHABET.indexOf(character) >= 0
        }

    fun isValidClientName(name: String): Boolean =
        name.isNotBlank() &&
            name.length <= PcControlTransport.MAX_CLIENT_NAME_CHARS &&
            name.none { it.isISOControl() }

    /** Generates a pairing code that avoids look-alike characters. */
    fun generateCode(random: SecureRandom): String {
        val alphabet = PcControlTransport.PAIRING_CODE_ALPHABET
        return buildString(PcControlTransport.PAIRING_CODE_LENGTH) {
            repeat(PcControlTransport.PAIRING_CODE_LENGTH) {
                append(alphabet[random.nextInt(alphabet.length)])
            }
        }
    }

    fun pairingKey(code: String): ByteArray = PcControlCrypto.hmac(
        KEY_DERIVATION_TAG.toByteArray(Charsets.UTF_8),
        normalizeCode(code).toByteArray(Charsets.UTF_8),
    )

    fun requestCanonical(
        clientId: String,
        clientName: String,
        clientPublic: String,
        timestampMs: Long,
        nonce: String,
    ): String = listOf(
        PROTOCOL_TAG,
        clientId,
        clientName,
        clientPublic,
        timestampMs.toString(),
        nonce,
    ).joinToString("\n")

    fun requestProof(
        pairingKey: ByteArray,
        clientId: String,
        clientName: String,
        clientPublic: String,
        timestampMs: Long,
        nonce: String,
    ): String = PcControlCrypto.hmacBase64(
        pairingKey,
        requestCanonical(clientId, clientName, clientPublic, timestampMs, nonce),
    )

    fun ackCanonical(
        clientId: String,
        clientPublic: String,
        serverPublic: String,
        nonce: String,
    ): String = listOf(ACK_TAG, clientId, clientPublic, serverPublic, nonce).joinToString("\n")

    fun ackProof(
        pairingKey: ByteArray,
        clientId: String,
        clientPublic: String,
        serverPublic: String,
        nonce: String,
    ): String = PcControlCrypto.hmacBase64(
        pairingKey,
        ackCanonical(clientId, clientPublic, serverPublic, nonce),
    )

    /**
     * Derives the device secret from the ECDH result. The salt binds the
     * secret to this exact client and this exact pairing exchange.
     */
    fun deriveDeviceSecret(
        sharedSecret: ByteArray,
        clientId: String,
        serverId: String,
    ): ByteArray = PcControlCrypto.hkdf(
        inputKeyMaterial = sharedSecret,
        salt = "$SESSION_DERIVATION_TAG\n$clientId\n$serverId".toByteArray(Charsets.UTF_8),
        info = "device-secret".toByteArray(Charsets.UTF_8),
    )

    /** The phone half of the exchange: fresh key pair, ack proof, device secret. */
    fun phoneHandshake(
        random: SecureRandom,
        code: String,
        clientId: String,
        clientPublic: String,
        nonce: String,
    ): PhonePairingResult {
        val pairingKey = pairingKey(code)
        val keyPair: KeyPair = PcControlCrypto.newKeyPair(random)
        val peer = PcControlCrypto.decodePublicKey(clientPublic)
        val serverId = PcControlCrypto.randomToken(random, 12)
        val shared = PcControlCrypto.agree(keyPair.private, peer)
        val secret = deriveDeviceSecret(shared, clientId, serverId)
        return PhonePairingResult(
            serverId = serverId,
            serverPublic = PcControlCrypto.encodePublicKey(keyPair.public),
            ackProof = ackProof(
                pairingKey,
                clientId,
                clientPublic,
                PcControlCrypto.encodePublicKey(keyPair.public),
                nonce,
            ),
            deviceSecret = secret,
        )
    }

    class PhonePairingResult(
        val serverId: String,
        val serverPublic: String,
        val ackProof: String,
        val deviceSecret: ByteArray,
    )
}
