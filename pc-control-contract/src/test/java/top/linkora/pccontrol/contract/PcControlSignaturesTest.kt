package top.linkora.pccontrol.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PcControlSignaturesTest {
    private val digest = "ab".repeat(32)

    @Test
    fun uppercaseColonSeparatedDigestIsNormalized() {
        val formatted = digest.uppercase().chunked(2).joinToString(":")

        assertEquals(digest, PcControlSignatures.normalizeDigest(formatted))
    }

    @Test
    fun whitespaceIsIgnored() {
        assertEquals(digest, PcControlSignatures.normalizeDigest("  $digest  "))
    }

    @Test
    fun invalidDigestsAreRejected() {
        assertNull(PcControlSignatures.normalizeDigest(null))
        assertNull(PcControlSignatures.normalizeDigest(""))
        assertNull(PcControlSignatures.normalizeDigest("not-a-certificate"))
        assertNull(PcControlSignatures.normalizeDigest("ab".repeat(31)))
    }

    @Test
    fun digestSetsAreDeduplicatedAndSorted() {
        val other = "cd".repeat(32)

        assertEquals(
            listOf(digest, other),
            PcControlSignatures.normalizeDigests(listOf(other.uppercase(), digest, "$digest", "bad")),
        )
    }

    @Test
    fun sameSignerSetIgnoresOrderAndFormatting() {
        val formatted = digest.uppercase().chunked(2).joinToString(":")

        assertTrue(PcControlSignatures.sameSignerSet(listOf(formatted), listOf(digest)))
        assertFalse(PcControlSignatures.sameSignerSet(listOf(digest), listOf("cd".repeat(32))))
    }

    @Test
    fun emptySignerSetsNeverMatch() {
        assertFalse(PcControlSignatures.sameSignerSet(emptyList(), emptyList()))
        assertFalse(PcControlSignatures.sameSignerSet(listOf("bad"), listOf("bad")))
    }
}
