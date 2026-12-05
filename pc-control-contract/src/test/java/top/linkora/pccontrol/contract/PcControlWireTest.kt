package top.linkora.pccontrol.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcControlWireTest {
    @Test
    fun encodedPayloadStartsWithTheVersionedHeader() {
        val payload = PcControlWire.encode(mapOf("state" to "connected"))

        assertTrue(payload.startsWith("pcc/1\n"))
        assertTrue(payload.contains("state=connected"))
    }

    @Test
    fun valuesWithSeparatorsAndNewlinesRoundTrip() {
        val values = mapOf(
            "text" to "a=b\nc\\d",
            "empty" to "",
            "unicode" to "link\ud83d\udd17",
        )

        val decoded = PcControlWire.decode(PcControlWire.encode(values))

        values.forEach { (key, value) -> assertEquals(value, decoded[key]) }
    }

    @Test
    fun trailingNewlineIsTolerated() {
        val decoded = PcControlWire.decode("pcc/1\nstate=connected\n")

        assertEquals("connected", decoded.requireString("state"))
    }

    @Test
    fun unknownFieldsAreKeptForForwardCompatibility() {
        val decoded = PcControlWire.decode("pcc/1\nstate=connected\nfutureField=42")

        assertEquals("connected", decoded.requireString("state"))
        assertEquals(mapOf("futureField" to "42"), decoded.extras(setOf("state")))
    }

    @Test(expected = PcControlFormatException::class)
    fun missingHeaderIsRejected() {
        PcControlWire.decode("state=connected")
    }

    @Test(expected = PcControlFormatException::class)
    fun unsupportedHeaderIsRejected() {
        PcControlWire.decode("pcc/2\nstate=connected")
    }

    @Test(expected = PcControlFormatException::class)
    fun duplicateFieldIsRejected() {
        PcControlWire.decode("pcc/1\nstate=connected\nstate=disconnected")
    }

    @Test(expected = PcControlFormatException::class)
    fun malformedFieldIsRejected() {
        PcControlWire.decode("pcc/1\nstate")
    }

    @Test(expected = PcControlFormatException::class)
    fun oversizedPayloadIsRejected() {
        val oversized = "pcc/1\nvalue=" + "a".repeat(PcControlContract.MAX_PAYLOAD_CHARS)

        PcControlWire.decode(oversized)
    }

    @Test(expected = PcControlFormatException::class)
    fun danglingEscapeIsRejected() {
        PcControlWire.decode("pcc/1\nvalue=abc\\")
    }

    @Test(expected = PcControlFormatException::class)
    fun requiredIntegerMustParse() {
        PcControlWire.decode("pcc/1\nprotocol=one").requireInt("protocol")
    }
}
