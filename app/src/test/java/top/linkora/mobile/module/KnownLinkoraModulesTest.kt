package top.linkora.mobile.module

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.linkora.module.contract.LinkoraModuleDescriptor
import top.linkora.module.contract.LinkoraModuleKind

class KnownLinkoraModulesTest {
    @Test
    fun `server management is visible only for a ready matching module`() {
        assertTrue(listOf(module(LinkoraModuleState.Ready)).hasReadyModule(MODULE_ID))
        assertTrue(
            listOf(module(LinkoraModuleState.Ready, trust = LinkoraModuleTrust.Verified))
                .hasReadyModule(MODULE_ID),
        )
        assertFalse(
            listOf(module(LinkoraModuleState.Ready, trust = LinkoraModuleTrust.Community))
                .hasReadyModule(MODULE_ID),
        )
        assertFalse(listOf(module(LinkoraModuleState.Incompatible)).hasReadyModule(MODULE_ID))
        assertFalse(listOf(module(LinkoraModuleState.Invalid)).hasReadyModule(MODULE_ID))
        assertFalse(emptyList<LinkoraModuleInspection>().hasReadyModule(MODULE_ID))
    }

    @Test
    fun `unrelated ready modules do not expose server management`() {
        assertFalse(
            listOf(module(LinkoraModuleState.Ready, id = "top.linkora.extension.editor"))
                .hasReadyModule(MODULE_ID),
        )
    }

    private fun module(
        state: LinkoraModuleState,
        id: String = MODULE_ID,
        trust: LinkoraModuleTrust = LinkoraModuleTrust.Official,
    ) = LinkoraModuleInspection(
        packageName = "top.linkora.extension.test",
        serviceName = "ModuleService",
        descriptor = LinkoraModuleDescriptor(
            id = id,
            name = "Test module",
            kind = LinkoraModuleKind.Extension,
            version = "1.0.0",
            minimumHostApi = 1,
            maximumHostApi = 1,
            capabilities = setOf("panel.serve"),
        ),
        state = state,
        trust = trust,
        message = "Test state",
    )

    private companion object {
        const val MODULE_ID = KnownLinkoraModules.SERVER_MANAGEMENT
    }
}
