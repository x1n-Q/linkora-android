package top.linkora.mobile.marketplace

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledRuntimeListingsTest {
    @Test
    fun `sqlite and python are official installable runtime releases`() {
        val catalogFile = sequenceOf(
            File("app/src/main/assets/marketplace/catalog-v1.json"),
            File("src/main/assets/marketplace/catalog-v1.json"),
        ).firstOrNull(File::isFile)
        assertNotNull("Bundled Marketplace catalog was not found", catalogFile)
        val catalog = MarketplaceCatalogParser.parse(catalogFile!!.readText())
        val modules = catalog.modules.associateBy { it.id }

        val sqlite = checkNotNull(modules["top.linkora.runtime.sqlite"])
        val python = checkNotNull(modules["top.linkora.runtime.python"])

        listOf(sqlite, python).forEach { listing ->
            assertEquals(MarketplaceTrust.Official, listing.trust)
            assertTrue(listing.published)
            assertEquals("Linkora", listing.publisher)
            assertNotNull(listing.distribution)
            assertTrue(listing.description.contains("Official Linkora", ignoreCase = true))
            assertTrue(listing.description.contains("have not been tested", ignoreCase = true))
        }
        assertEquals("top.linkora.runtime.sqlite", sqlite.id)
        assertEquals("top.linkora.runtime.python", python.packageName)
        assertEquals("top.linkora.runtime.python.OPEN", python.openAction)
        assertEquals(2, python.contractVersion)
    }
}
