package top.linkora.mobile.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.mobile.platform.host.GrantStore
import top.linkora.mobile.platform.host.ModuleGrant
import top.linkora.module.contract.ContractJson
import top.linkora.module.contract.LinkoraTrustTier
import top.linkora.module.contract.RuntimeDescriptor
import top.linkora.module.contract.RuntimeDetectRule
import top.linkora.module.contract.RuntimeKind
import java.io.File
import java.nio.file.Files

class ModularPlatformCoreTest {

    @Test
    fun projectDocumentsProviderBuildsManifestAndBlocksTraversal() {
        val root = Files.createTempDirectory("linkora-proj-provider").toFile()
        try {
            File(root, "index.ts").writeText("console.log('hi')")
            File(root, "src").mkdirs()
            File(root, "src/app.ts").writeText("export const x = 1;")
            File(root, ".git").mkdirs()
            File(root, ".git/config").writeText("ignored")

            val json = ProjectDocumentsProvider.buildManifestJson("proj-1", root)
            val obj = ContractJson.parseObject(json)
            assertEquals("proj-1", obj["projectId"])
            @Suppress("UNCHECKED_CAST")
            val files = obj["files"] as List<Map<String, Any?>>
            assertEquals(listOf("index.ts", "src/app.ts"), files.map { it["path"] })

            val safe = ProjectDocumentsProvider.resolveSafeChild(root, "src/app.ts")
            assertEquals(File(root, "src/app.ts").canonicalFile, safe)

            var blocked = false
            try {
                ProjectDocumentsProvider.resolveSafeChild(root, "../outside.txt")
            } catch (_: IllegalArgumentException) {
                blocked = true
            }
            assertTrue("Expected traversal to be rejected", blocked)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun grantStoreRoundTripsModuleGrantJson() {
        val grant = ModuleGrant(
            moduleId = "community.gh-deploy",
            packageName = "dev.example.ghdeploy",
            signerSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            versionCode = 7L,
            trustTier = LinkoraTrustTier.Community,
            capabilities = setOf("projects.read", "runtime.status"),
            grantedAtEpochMs = 1_796_900_000_000L,
        )
        val decoded = GrantStore.decode(GrantStore.encode(grant))
        assertEquals(grant, decoded)
    }

    @Test
    fun runtimeDetectRulesPreferHigherPriorityAndAbiCompatibleMatch() {
        val bun = DiscoveredGenericRuntime(
            packageName = "top.linkora.runtime.bun",
            serviceName = ".BunRuntimeService",
            versionCode = 1L,
            signerSha256 = "abc",
            trustTier = LinkoraTrustTier.Official,
            descriptor = RuntimeDescriptor(
                id = "official.bun",
                name = "Bun",
                version = "1.4.5",
                kind = RuntimeKind.AppServer,
                detect = RuntimeDetectRule(anyFile = listOf("bun.lockb", "bunfig.toml", "package.json"), priority = 80),
            ),
            abiCompatible = true,
        )
        val genericJs = DiscoveredGenericRuntime(
            packageName = "dev.community.js",
            serviceName = ".JsRuntimeService",
            versionCode = 1L,
            signerSha256 = "def",
            trustTier = LinkoraTrustTier.Community,
            descriptor = RuntimeDescriptor(
                id = "community.js",
                name = "Community JS",
                version = "1.0.0",
                kind = RuntimeKind.AppServer,
                detect = RuntimeDetectRule(anyFile = listOf("package.json"), priority = 40),
            ),
            abiCompatible = true,
        )
        val incompatible = bun.copy(
            descriptor = bun.descriptor.copy(
                id = "official.x86",
                detect = RuntimeDetectRule(anyFile = listOf("package.json"), priority = 100),
            ),
            abiCompatible = false,
        )

        val candidates = listOf(genericJs, incompatible, bun)
        val matched = candidates
            .asSequence()
            .filter { it.abiCompatible }
            .filter { it.descriptor.detect?.matches(setOf("package.json", "index.ts")) == true }
            .sortedWith(
                compareByDescending<DiscoveredGenericRuntime> { it.descriptor.detect?.priority ?: 0 }
                    .thenBy { it.trustTier.ordinal },
            )
            .firstOrNull()
        assertEquals("official.bun", matched?.descriptor?.id)
    }
}
