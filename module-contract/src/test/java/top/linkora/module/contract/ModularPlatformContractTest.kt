package top.linkora.module.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModularPlatformContractTest {

    @Test
    fun runtimeDescriptorParsesGoldenExampleAndIgnoresUnknownFields() {
        val raw = """
            {
              "schema": "linkora-runtime/1",
              "id": "community.ruby",
              "name": "Ruby 3.4",
              "version": "3.4.2",
              "kind": "app-server",
              "abis": ["arm64-v8a"],
              "detect": {
                "anyFile": ["Gemfile", "config.ru"],
                "priority": 50
              },
              "defaultEntry": "config.ru",
              "needsPort": true,
              "healthCheck": { "type": "http", "path": "/", "timeoutMs": 15000 },
              "settings": [
                { "key": "workers", "type": "int", "label": "Workers", "default": 2, "min": 1, "max": 8 },
                { "key": "mode", "type": "choice", "label": "Mode", "options": ["development", "production"], "default": "production" },
                { "key": "extraEnv", "type": "env", "label": "Environment variables" }
              ],
              "actions": [
                { "id": "bundleInstall", "label": "Install gems", "longRunning": true }
              ],
              "templates": [
                { "id": "sinatra-hello", "label": "Sinatra Hello World", "asset": "templates/sinatra.zip" }
              ],
              "provides": ["runtime.ruby", "http.server"],
              "openAction": "com.example.ruby.SETTINGS",
              "futureFieldV2": { "nested": [1, 2, 3] }
            }
        """.trimIndent()

        val parsed = RuntimeDescriptor.fromJson(raw)
        assertEquals("community.ruby", parsed.id)
        assertEquals(RuntimeKind.AppServer, parsed.kind)
        assertEquals("config.ru", parsed.defaultEntry)
        assertTrue(parsed.needsPort)
        assertEquals(RuntimeHealthCheckType.Http, parsed.healthCheck?.type)
        assertEquals(3, parsed.settings.size)
        assertEquals(RuntimeSettingType.IntType, parsed.settings[0].type)
        assertEquals("2", parsed.settings[0].defaultValue)
        assertEquals(1, parsed.actions.size)
        assertTrue(parsed.actions[0].longRunning)
        assertEquals(1, parsed.templates.size)

        // Round-trip
        val reparsed = RuntimeDescriptor.fromJson(parsed.toJson())
        assertEquals(parsed, reparsed)

        // Detect rule matching
        assertTrue(parsed.detect!!.matches(setOf("Gemfile", "app.rb")))
        assertTrue(parsed.detect!!.matches(setOf("CONFIG.RU")))
        assertFalse(parsed.detect!!.matches(setOf("package.json", "index.js")))
    }

    @Test
    fun extensionDescriptorParsesGoldenExampleAndRoundTrips() {
        val raw = """
            {
              "schema": "linkora-extension/1",
              "id": "community.gh-deploy",
              "name": "GitHub Pages Deploy",
              "version": "1.2.0",
              "requires": ["projects.read", "runtime.status"],
              "optional": ["network.publish"],
              "contributes": {
                "shelfTile": { "label": "GH Deploy", "icon": "ic_tile", "action": "openMain" },
                "projectActions": [
                  { "id": "deploy", "label": "Deploy to GitHub Pages", "when": "runtime.kind == 'static'" }
                ],
                "statusCard": { "title": "Last deploy", "refreshOn": ["project.changed"] },
                "settingsPage": { "openAction": "com.example.ghdeploy.SETTINGS" }
              },
              "events": ["project.changed", "runtime.state"],
              "unknownFutureKey": true
            }
        """.trimIndent()

        val parsed = ExtensionDescriptor.fromJson(raw)
        assertEquals("community.gh-deploy", parsed.id)
        assertEquals(setOf("projects.read", "runtime.status", "network.publish"), parsed.allDeclaredCapabilities())
        assertEquals("GH Deploy", parsed.contributes.shelfTile?.label)
        assertEquals("deploy", parsed.contributes.projectActions.single().id)
        assertEquals("Last deploy", parsed.contributes.statusCard?.title)
        assertEquals("com.example.ghdeploy.SETTINGS", parsed.contributes.settingsPage?.openAction)

        val reparsed = ExtensionDescriptor.fromJson(parsed.toJson())
        assertEquals(parsed, reparsed)
    }

    @Test
    fun runtimeWireModelsRoundTripAndComputeMemoryMb() {
        val start = RuntimeStartRequest(
            projectId = "proj-1",
            entry = "server.ts",
            port = 18080,
            bindHost = "127.0.0.1",
            env = mapOf("PORT" to "18080", "NODE_ENV" to "production"),
            settings = mapOf("workers" to "2"),
        )
        assertEquals(start, RuntimeStartRequest.fromJson(start.toJson()))

        val status = RuntimeStatusResponse(
            ok = true,
            sessionId = "sess-42",
            projectId = "proj-1",
            state = GenericRuntimeState.Running,
            pid = 12345,
            port = 18080,
            bindHost = "127.0.0.1",
            uptimeMs = 12_500L,
            rssKb = 4096L,
            message = "Running on 127.0.0.1:18080",
        )
        val decodedStatus = RuntimeStatusResponse.fromJson(status.toJson())
        assertEquals(status, decodedStatus)
        assertEquals(4, decodedStatus.memoryMb)

        val logs = RuntimeLogsResponse(ok = true, lines = listOf("boot", "listening on :18080"), nextCursor = 2L)
        assertEquals(logs, RuntimeLogsResponse.fromJson(logs.toJson()))

        val err = ContractJson.parseObject(
            ContractErrorEnvelope.encode(LinkoraErrorCode.UnsupportedVerb, "Unknown verb 'foo'."),
        )
        assertEquals(false, err["ok"])
        assertEquals("unsupported_verb", err["error"])
    }

    @Test(expected = LinkoraModuleFormatException::class)
    fun oversizedJsonPayloadIsRejected() {
        val huge = "{\"a\":\"" + "x".repeat(LinkoraModularContract.MAX_PAYLOAD_CHARS) + "\"}"
        ContractJson.parseObject(huge)
    }

    @Test
    fun allCapabilityMappingsResolveToDefinedCapabilities() {
        val mapped = LinkoraHostCapabilities.methodToCapability.values +
            LinkoraHostCapabilities.streamToCapability.values +
            LinkoraHostCapabilities.eventToCapability.values
        assertTrue(mapped.isNotEmpty())
        mapped.forEach { cap ->
            assertNotNull("Missing metadata for capability '$cap'", LinkoraHostCapabilities.metadata(cap))
        }
        assertEquals(LinkoraModuleCapabilities.PROJECTS_READ, LinkoraHostCapabilities.requiredForMethod("projects.list"))
        assertEquals(LinkoraModuleCapabilities.RUNTIME_CONTROL, LinkoraHostCapabilities.requiredForMethod("runtime.restart"))
        assertEquals(LinkoraModuleCapabilities.RUNTIME_STATUS, LinkoraHostCapabilities.requiredForStream("runtime.logs"))
        assertEquals(LinkoraModuleCapabilities.NETWORK_TUNNEL_CONTROL, LinkoraHostCapabilities.requiredForEvent("tunnel.state"))
    }
}
