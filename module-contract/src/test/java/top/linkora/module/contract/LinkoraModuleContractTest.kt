package top.linkora.module.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkoraModuleContractTest {
    private val descriptor = LinkoraModuleDescriptor(
        id = "top.linkora.extension.pc-control",
        name = "Server Management",
        kind = LinkoraModuleKind.Extension,
        version = "0.1.0",
        minimumHostApi = 1,
        maximumHostApi = 1,
        capabilities = setOf(
            LinkoraModuleCapabilities.PANEL_SERVE,
            LinkoraModuleCapabilities.RUNTIME_CONTROL,
        ),
    )

    @Test
    fun descriptorRoundTrips() {
        assertEquals(descriptor, LinkoraModuleWire.decodeDescriptor(LinkoraModuleWire.encodeDescriptor(descriptor)))
    }

    @Test
    fun compatibilityUsesInclusiveApiRange() {
        assertTrue(descriptor.supportsHost(1))
        assertFalse(descriptor.supportsHost(2))
    }

    @Test
    fun invalidCapabilitiesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            descriptor.copy(capabilities = setOf("shell;rm"))
        }
    }

    @Test
    fun duplicateWireFieldsAreRejected() {
        assertThrows(LinkoraModuleFormatException::class.java) {
            LinkoraModuleWire.decode("linkora-module/1\nid=a\nid=b")
        }
    }

    @Test
    fun modularPlatformUsesSeparateDiscoveryActions() {
        assertTrue(LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION.isNotBlank())
        assertTrue(LinkoraPlatformContract.EXTENSION_DISCOVERY_ACTION.isNotBlank())
        assertTrue(
            LinkoraPlatformContract.RUNTIME_DISCOVERY_ACTION !=
                LinkoraPlatformContract.EXTENSION_DISCOVERY_ACTION,
        )
    }
}
