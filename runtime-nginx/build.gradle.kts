plugins {
    id("com.android.application")
}

val runtimeBuildConfig = groovy.json.JsonSlurper().parse(rootProject.file("runtime-build-config.json")) as Map<*, *>
val runtimeConfig = (runtimeBuildConfig["runtimes"] as Map<*, *>)["nginx"] as Map<*, *>
val nginxVersion = runtimeConfig["version"] as String
val parsedNginxVersion = Regex("^(\\d+)\\.(\\d+)\\.(\\d+)$")
    .matchEntire(nginxVersion)
    ?: error("NGINX version must use numeric major.minor.patch form: $nginxVersion")
val versionParts = parsedNginxVersion.groupValues.drop(1).map(String::toLong)
require(versionParts[0] >= 1 && versionParts[1] in 0L..999L && versionParts[2] in 0L..999L) {
    "NGINX version components cannot be encoded as a monotonic Android versionCode: $nginxVersion"
}
val derivedVersionCode = versionParts[0] * 1_000_000L +
    versionParts[1] * 1_000L +
    versionParts[2]
require(derivedVersionCode in 1L..2_100_000_000L) { "Derived Android versionCode is out of range" }
val nginxVersionCode = (runtimeConfig["apkVersionCode"] as Number).toInt()
require(nginxVersionCode in 1..2_100_000_000) { "Invalid Android APK versionCode: $nginxVersionCode" }
val runtimePayloadRoot = providers.gradleProperty("linkoraRuntimePayloadRoot")
    .orElse(layout.buildDirectory.dir("runtime-payloads").get().asFile.absolutePath)
    .get()

android {
    namespace = "top.linkora.runtime.nginx"
    compileSdk = 37

    defaultConfig {
        applicationId = "top.linkora.runtime.nginx"
        minSdk = 26
        targetSdk = 36
        versionCode = nginxVersionCode
        versionName = "$nginxVersion-$nginxVersionCode"
        manifestPlaceholders["nginxVersion"] = nginxVersion

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    sourceSets {
        getByName("main") {
            assets.directories.add("src/main/assets")
            jniLibs.directories.add("$runtimePayloadRoot/nginx/jniLibs")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libnginx_runtime.so"
        }
    }
}
