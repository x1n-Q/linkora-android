package top.linkora.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimePackCatalogTest {
    @Test
    fun `sqlite release is pinned to the official arm64 apk`() {
        val release = RuntimePackCatalog.Sqlite
        val artifact = release.artifacts.single()

        assertEquals("top.linkora.runtime.sqlite", release.spec.packageName)
        assertEquals("3.54.1-1", release.spec.runtimeVersion)
        assertEquals("arm64-v8a", artifact.abi)
        assertEquals(
            "https://github.com/x1n-Q/linkora-runtime-packs/releases/download/" +
                "runtime-packs-v0.7.1/linkora-runtime-sqlite-arm64-v8a.apk",
            artifact.downloadUrl,
        )
        assertEquals(932_409L, artifact.estimatedBytes)
        assertEquals(
            "57bdbf512fb3554d69fab6afe9f570e854c7d4441553cee234ce7be3f9a98c85",
            artifact.archiveSha256,
        )
        assertTrue("libsqlite3_runtime.so" in release.spec.nativeLibraryHashes)
    }
}
