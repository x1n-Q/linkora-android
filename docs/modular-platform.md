# Linkora Modular Platform — Developer Guide

Linkora's Modular Platform lets **anyone** build and ship a custom **Runtime APK** (e.g. Bun, Go, Ruby, Rust, Deno, custom server) or **Extension APK** (e.g. GitHub Deploy, Tunnel tools, Backup, Monitoring) with **zero code changes in Linkora Core**.

---

## Architecture Overview

1. **Generic Runtime Protocol (`top.linkora.runtime.v3.BIND`, `:runtime-sdk`):**
   - Core discovers any installed runtime APK via intent query (`top.linkora.runtime.v3.BIND`) and reads `assets/linkora-runtime.json` without binding.
   - Core renders the runtime's status, settings form (`string`, `int`, `bool`, `choice`, `env`, `file`, `secret`), action buttons, and logs generically.
   - Runtimes run under their own Android UID sandbox with automatic caller verification, incremental project sync from `ProjectDocumentsProvider`, foreground service notifications, VmRSS memory telemetry, and safe orphan-process reclamation.
   - Legacy v2 runtimes (`top.linkora.runtime.v2.BIND`) remain 100% compatible alongside v3.

2. **Extension Host API (`top.linkora.host.v2.BIND`, `:extension-sdk`):**
   - Extensions bind `ILinkoraHost` via `LinkoraHostClient` and call capability-gated methods (`runtimes.list`, `runtime.start`, `runtime.stop`, `runtime.restart`, `runtime.invoke`, etc.) and subscribe to capability-filtered events.
   - Every Binder call is authorized per calling UID + signer SHA-256 + `GrantStore` grant.
   - Extensions declare `assets/linkora-extension.json` (`linkora-extension/1`) and implement `LinkoraExtensionService` (`top.linkora.extension.v3.BIND`) for declarative UI contributions (`shelfTile`, `projectActions`, `statusCard`, `settingsPage`).

---

## Build a Community Runtime in ~30 Lines

### 1. Gradle
```kotlin
dependencies {
    implementation(project(":runtime-sdk")) // or published top.linkora:runtime-sdk
}

android {
    defaultConfig { applicationId = "dev.example.linkora.myruntime" }
    packaging { jniLibs { useLegacyPackaging = true } }
}
```

### 2. AndroidManifest.xml
```xml
<service
    android:name=".MyRuntimeService"
    android:exported="true"
    android:foregroundServiceType="specialUse">
    <intent-filter>
        <action android:name="top.linkora.runtime.v3.BIND" />
    </intent-filter>
</service>
```

### 3. `src/main/assets/linkora-runtime.json`
```json
{
  "schema": "linkora-runtime/1",
  "id": "community.myruntime",
  "name": "My Runtime",
  "version": "1.0.0",
  "kind": "app-server",
  "abis": ["arm64-v8a"],
  "detect": {
    "anyFile": ["myruntime.toml"],
    "priority": 60
  },
  "defaultEntry": "main.js",
  "needsPort": true,
  "defaultPort": 18080,
  "healthCheck": { "type": "http", "path": "/", "timeoutMs": 15000 },
  "settings": [
    { "key": "mode", "type": "choice", "label": "Mode", "options": ["development", "production"], "default": "production" },
    { "key": "workers", "type": "int", "label": "Workers", "default": 2, "min": 1, "max": 8 }
  ],
  "actions": [
    { "id": "installDeps", "label": "Install dependencies", "longRunning": true }
  ],
  "provides": ["runtime.myruntime", "http.server"]
}
```

### 4. Implement `LinkoraRuntimeService`
```kotlin
class MyRuntimeService : LinkoraRuntimeService() {
    override fun onStart(spec: StartSpec, workDir: File): Process {
        val binary = File(applicationInfo.nativeLibraryDir, "libmyruntime.so")
        return ProcessBuilder(
            binary.absolutePath,
            "--host", spec.bindHost,
            "--port", (spec.port ?: 18080).toString(),
            spec.entry ?: "main.js",
        )
            .directory(workDir)
            .apply { environment().putAll(spec.env) }
            .redirectErrorStream(true)
            .start()
    }

    override fun onInvoke(action: String, args: Map<String, String>, workDir: File): InvokeResult =
        when (action) {
            "installDeps" -> runLongTask("Installing dependencies") {
                exec(workDir, File(applicationInfo.nativeLibraryDir, "libmyruntime.so").absolutePath, "install")
            }
            else -> InvokeResult.unsupported(action)
        }
}
```

---

## Build a Community Extension

### 1. Call Linkora Core with `LinkoraHostClient`
```kotlin
val host = LinkoraHostClient(applicationContext)
val hello = host.connect()
if (host.hasCapability(LinkoraModuleCapabilities.RUNTIME_STATUS)) {
    val runtimes = host.call("runtimes.list")
}
```

### 2. Declare `src/main/assets/linkora-extension.json` and extend `LinkoraExtensionService`
```kotlin
class MyExtensionService : LinkoraExtensionService() {
    override fun onAction(actionId: String, context: ActionContext): ActionResult =
        when (actionId) {
            "status" -> ActionResult.card(mapOf("State" to "Ready"))
            else -> ActionResult.unsupported(actionId)
        }
}
```

---

## Validate & Submit

Validate your descriptor or built APK locally before opening a PR to `x1n-Q/linkora-module-registry`:

```bash
python3 scripts/validate-linkora-module.py path/to/my-runtime-release.apk
```
