package top.linkora.mobile.module

import org.junit.Assert.assertEquals
import org.junit.Test
import top.linkora.module.contract.LinkoraModuleDescriptor
import top.linkora.module.contract.LinkoraModuleKind

class LinkoraModuleCollisionTest {
    @Test
    fun `community module cannot shadow an official module id`() {
        val official = module("top.linkora.official", LinkoraModuleTrust.Official)
        val community = module("com.example.community", LinkoraModuleTrust.Community)

        val resolved = resolveModuleIdCollisions(listOf(community, official))

        assertEquals(LinkoraModuleState.Invalid, resolved[0].state)
        assertEquals(LinkoraModuleState.Ready, resolved[1].state)
    }

    @Test
    fun `same trust duplicate ids are blocked`() {
        val first = module("com.example.one", LinkoraModuleTrust.Community)
        val second = module("com.example.two", LinkoraModuleTrust.Community)

        val resolved = resolveModuleIdCollisions(listOf(first, second))

        assertEquals(listOf(LinkoraModuleState.Invalid, LinkoraModuleState.Invalid), resolved.map { it.state })
    }

    private fun module(packageName: String, trust: LinkoraModuleTrust) = LinkoraModuleInspection(
        packageName = packageName,
        serviceName = "$packageName.ModuleService",
        descriptor = LinkoraModuleDescriptor(
            id = "top.linkora.extension.example",
            name = "Example",
            kind = LinkoraModuleKind.Extension,
            version = "1.0.0",
            minimumHostApi = 1,
            maximumHostApi = 1,
            capabilities = setOf("network.hostname.provision"),
        ),
        state = LinkoraModuleState.Ready,
        trust = trust,
        message = "Ready",
    )
}
