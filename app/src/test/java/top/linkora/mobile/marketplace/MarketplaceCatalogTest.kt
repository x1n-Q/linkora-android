package top.linkora.mobile.marketplace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class MarketplaceCatalogTest {
    @Test
    fun `parses a published module with pinned distribution metadata`() {
        val catalog = MarketplaceCatalogParser.parse(catalogJson(moduleJson()))

        assertEquals(1, catalog.schemaVersion)
        assertEquals("top.linkora.runtime.test", catalog.modules.single().id)
        assertEquals(MarketplaceTrust.Official, catalog.modules.single().trust)
        assertEquals("a".repeat(64), catalog.modules.single().distribution?.sha256)
        assertEquals("top.linkora.runtime.test", catalog.modules.single().packageName)
        assertEquals("top.linkora.runtime.test.OPEN", catalog.modules.single().openAction)
        assertEquals("https://example.test/icon.png", catalog.modules.single().iconUrl)
    }

    @Test
    fun `parses optional contributor attribution`() {
        val listing = MarketplaceCatalogParser.parse(catalogJson(moduleJsonWithContributors()))
            .modules.single()

        assertEquals(2, listing.contributors.size)
        assertEquals("x1n-Q", listing.contributors[1].id)
        assertEquals("Daniel Depoar", listing.contributors[1].name)
        assertEquals("https://github.com/x1n-Q", listing.contributors[1].profileUrl)
    }

    @Test
    fun `published module requires a distribution`() {
        val module = moduleJson().replace(
            "\"distribution\": {\"format\": \"apk\", \"url\": \"https://example.test/test.apk\", \"sha256\": \"${"a".repeat(64)}\", \"signerSha256\": \"${"b".repeat(64)}\"},",
            "",
        )

        assertThrows(MarketplaceFormatException::class.java) {
            MarketplaceCatalogParser.parse(catalogJson(module))
        }
    }

    @Test
    fun `icon URL must use HTTPS`() {
        val module = moduleJson().replace(
            "\"iconUrl\": \"https://example.test/icon.png\"",
            "\"iconUrl\": \"http://example.test/icon.png\"",
        )

        assertThrows(MarketplaceFormatException::class.java) {
            MarketplaceCatalogParser.parse(catalogJson(module))
        }
    }

    @Test
    fun `preview module may omit distribution but cannot become published implicitly`() {
        val preview = moduleJson()
            .replace("\"published\": true", "\"published\": false")
            .replace(
                "\"distribution\": {\"format\": \"apk\", \"url\": \"https://example.test/test.apk\", \"sha256\": \"${"a".repeat(64)}\", \"signerSha256\": \"${"b".repeat(64)}\"},",
                "",
            )

        assertFalse(MarketplaceCatalogParser.parse(catalogJson(preview)).modules.single().published)
    }

    @Test
    fun `unpublished preview without license does not hide published modules`() {
        val preview = JSONObject(moduleJson()).apply {
            put("id", "community.linkora.bun-preview")
            put("name", "Bun Runtime Pack (Source Preview)")
            put("packageName", JSONObject.NULL)
            put("openAction", JSONObject.NULL)
            put("published", false)
            remove("distribution")
            getJSONObject("source").remove("license")
        }.toString()

        val catalog = MarketplaceCatalogParser.parse(catalogJson(moduleJson(), preview))

        assertEquals(2, catalog.modules.size)
        assertTrue(catalog.modules.first().published)
        assertFalse(catalog.modules.last().published)
        assertEquals("Not specified", catalog.modules.last().source.license)
    }

    @Test
    fun `published module still requires a license`() {
        val withoutLicense = JSONObject(moduleJson()).apply {
            getJSONObject("source").remove("license")
        }.toString()

        assertThrows(MarketplaceFormatException::class.java) {
            MarketplaceCatalogParser.parse(catalogJson(withoutLicense))
        }
    }

    @Test
    fun `compatibility checks sdk abi and contract independently`() {
        val listing = MarketplaceCatalogParser.parse(catalogJson(moduleJson())).modules.single()

        assertTrue(
            MarketplaceCompatibilityPolicy.evaluate(
                listing,
                sdk = 31,
                supportedAbis = setOf("arm64-v8a"),
                supportedContracts = setOf(2),
            ).compatible,
        )
        assertFalse(
            MarketplaceCompatibilityPolicy.evaluate(
                listing,
                sdk = 25,
                supportedAbis = setOf("arm64-v8a"),
                supportedContracts = setOf(2),
            ).compatible,
        )
        assertFalse(
            MarketplaceCompatibilityPolicy.evaluate(
                listing,
                sdk = 31,
                supportedAbis = setOf("x86_64"),
                supportedContracts = setOf(2),
            ).compatible,
        )
        assertFalse(
            MarketplaceCompatibilityPolicy.evaluate(
                listing,
                sdk = 31,
                supportedAbis = setOf("arm64-v8a"),
                supportedContracts = setOf(1),
            ).compatible,
        )
    }

    private fun catalogJson(vararg modules: String) = """
        {
          "schemaVersion": 1,
          "generatedAt": "2026-12-05T00:00:00Z",
          "modules": [${modules.joinToString(",")}]
        }
    """.trimIndent()

    private fun moduleJson() = """
        {
          "id": "top.linkora.runtime.test",
          "name": "Test Runtime",
          "type": "runtime",
          "packageName": "top.linkora.runtime.test",
          "openAction": "top.linkora.runtime.test.OPEN",
          "iconUrl": "https://example.test/icon.png",
          "publisher": "Linkora",
          "trust": "official",
          "version": "1.0.0",
          "versionCode": 1,
          "contractVersion": 2,
          "minSdk": 26,
          "architectures": ["arm64-v8a"],
          "capabilities": ["test.execute"],
          "dependencies": [],
          "summary": "Test runtime",
          "description": "A test runtime.",
          "featured": true,
          "published": true,
          "distribution": {"format": "apk", "url": "https://example.test/test.apk", "sha256": "${"a".repeat(64)}", "signerSha256": "${"b".repeat(64)}"},
          "source": {"repository": "https://example.test/source", "license": "MIT"}
        }
    """.trimIndent()

    private fun moduleJsonWithContributors() = moduleJson().replace(
        "\"source\": {",
        "\"contributors\": [{\"id\": \"github-actions[bot]\", \"name\": \"github-actions[bot]\"}, {\"id\": \"x1n-Q\", \"name\": \"Daniel Depoar\", \"profileUrl\": \"https://github.com/x1n-Q\"}],\n          \"source\": {",
    )
}
