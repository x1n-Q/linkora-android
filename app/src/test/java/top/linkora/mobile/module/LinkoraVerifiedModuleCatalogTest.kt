package top.linkora.mobile.module

import org.junit.Assert.assertFalse
import org.junit.Test

class LinkoraVerifiedModuleCatalogTest {
    @Test
    fun `a module cannot verify itself without a catalog entry`() {
        assertFalse(
            LinkoraVerifiedModuleCatalog.isVerified(
                packageName = "com.example.subdomain",
                moduleId = "com.example.extension.subdomain",
                signerDigests = setOf("a".repeat(64)),
            ),
        )
    }
}
