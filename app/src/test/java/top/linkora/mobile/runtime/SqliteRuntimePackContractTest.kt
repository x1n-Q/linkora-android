package top.linkora.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.mobile.BuildConfig

class SqliteRuntimePackContractTest {
    @Test
    fun sqliteSpecPreservesPackageIdentityAndShortDisplayName() {
        val spec = RuntimePacks.Sqlite
        assertEquals("sqlite", spec.id)
        assertEquals("SQLite", spec.displayName)
        assertFalse("Display name should be short", spec.displayName.contains("Runtime"))
        assertEquals("top.linkora.runtime.sqlite", spec.packageName)
        assertEquals("libsqlite3_runtime.so", spec.executableName)
        assertEquals("3.54.1", spec.runtimeVersion)
        assertEquals(setOf("arm64-v8a"), spec.supportedAbis)
        val expectedDexHashes = if (BuildConfig.DEBUG) {
            mapOf(
                "classes.dex" to "5a130aa247aedfcdb4f565418c20b3dd5d6f64a1288374652d4b7ed7084e9d70",
                "classes2.dex" to "01b46268c1bd1fae918452fff54f867035d34a45636b1518499070e15e2395be",
            )
        } else {
            mapOf(
                "classes.dex" to "c5c6ba665d3388cc20aa8159bfef4bb7dcd0b9a34f27fe235595278c964f62ef",
            )
        }
        assertEquals(expectedDexHashes, spec.dexHashes)
    }

    @Test
    fun sqliteCatalogKeepsQaAndPublicArtifactsSeparatelyPinned() {
        val release = RuntimePackCatalog.release("sqlite")
        assertNotNull(release)
        assertEquals(RuntimePacks.Sqlite, release!!.spec)

        val productionArtifact = release.artifacts.single { it.downloadUrl.isNotBlank() }
        assertEquals("arm64-v8a", productionArtifact.abi)
        assertEquals("linkora-runtime-sqlite-arm64-v8a.apk", productionArtifact.fileName)
        assertEquals(
            "https://github.com/x1n-Q/linkora-runtime-packs/releases/download/runtime-packs-v0.7.1/linkora-runtime-sqlite-arm64-v8a.apk",
            productionArtifact.downloadUrl,
        )
        assertEquals(932_409L, productionArtifact.estimatedBytes)
        assertEquals(
            "57bdbf512fb3554d69fab6afe9f570e854c7d4441553cee234ce7be3f9a98c85",
            productionArtifact.archiveSha256,
        )
        assertEquals(
            "6b2ba67d0e9ea8171ceefecab2a894c712a4954781cc7a53f0a6bb0b80254c5e",
            productionArtifact.nativeLibraryHashes?.get("libsqlite3_runtime.so"),
        )
        assertEquals(
            mapOf("classes.dex" to "c5c6ba665d3388cc20aa8159bfef4bb7dcd0b9a34f27fe235595278c964f62ef"),
            productionArtifact.dexHashes,
        )
        assertEquals(
            productionArtifact,
            RuntimePackCatalog.resolve(release, setOf("arm64-v8a")),
        )

        if (BuildConfig.DEBUG && BuildConfig.SQLITE_QA_ARCHIVE_SHA256.isNotBlank()) {
            assertEquals(2, release.artifacts.size)
            val artifact = release.artifacts.single { it.archiveSha256 == BuildConfig.SQLITE_QA_ARCHIVE_SHA256 }
            assertEquals("arm64-v8a", artifact.abi)
            assertEquals("", artifact.downloadUrl)
            assertEquals(BuildConfig.SQLITE_QA_APK_BYTES, artifact.estimatedBytes)
            assertTrue(RuntimePacks.Sqlite.trustedSignerSha256.contains(BuildConfig.SQLITE_QA_SIGNER_SHA256))
            assertEquals(
                BuildConfig.SQLITE_QA_NATIVE_SHA256,
                artifact.nativeLibraryHashes?.get("libsqlite3_runtime.so"),
            )
            assertEquals(RuntimePacks.Sqlite.dexHashes, artifact.dexHashes)
        } else {
            assertEquals(1, release.artifacts.size)
        }
    }
}
