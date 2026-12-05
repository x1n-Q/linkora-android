package top.linkora.pccontrol.contract

/**
 * Normalization for SHA-256 signing-certificate digests.
 *
 * Android returns certificate bytes in DER form; the broker and the extension
 * compare digests instead of raw bytes so ordering, letter case and the
 * `AA:BB:...` formatting used by tooling cannot create false mismatches.
 */
object PcControlSignatures {
    private val SHA256_HEX = Regex("[0-9a-f]{64}")

    /** Returns a lowercase, unseparated SHA-256 hex digest or `null` when invalid. */
    fun normalizeDigest(raw: String?): String? {
        val compact = raw
            ?.trim()
            ?.replace(":", "")
            ?.replace(" ", "")
            ?.lowercase()
            ?: return null
        return compact.takeIf(SHA256_HEX::matches)
    }

    /** Normalizes, de-duplicates and sorts a set of digests; invalid entries are dropped. */
    fun normalizeDigests(raw: Iterable<String?>): List<String> =
        raw.mapNotNull(::normalizeDigest).distinct().sorted()

    /** True when both sides have the same non-empty normalized signer set. */
    fun sameSignerSet(left: Iterable<String?>, right: Iterable<String?>): Boolean {
        val normalizedLeft = normalizeDigests(left)
        return normalizedLeft.isNotEmpty() && normalizedLeft == normalizeDigests(right)
    }
}
