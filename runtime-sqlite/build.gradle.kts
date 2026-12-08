plugins {
    id("com.android.application")
}

val buildConfig = groovy.json.JsonSlurper().parse(rootProject.file("runtime-build-config.json")) as Map<*, *>
val runtimeConfig = (buildConfig["runtimes"] as Map<*, *>)["sqlite"] as Map<*, *>
val runtimeVersion = runtimeConfig["version"] as String
val runtimeVersionCode = providers.gradleProperty("linkoraRuntimeVersionCode")
    .map { it.toInt() }
    .orElse((runtimeConfig["apkVersionCode"] as Number).toInt())
    .get()
val runtimePayloadRoot = providers.gradleProperty("linkoraRuntimePayloadRoot")
    .orElse(rootProject.file("runtime-payloads").absolutePath)
    .get()

android {
    namespace = "top.linkora.runtime.sqlite"
    compileSdk = 37

    defaultConfig {
        applicationId = "top.linkora.runtime.sqlite"
        minSdk = 26
        targetSdk = 36
        versionCode = runtimeVersionCode
        versionName = "$runtimeVersion-$runtimeVersionCode"
        manifestPlaceholders["sqliteVersion"] = runtimeVersion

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
            jniLibs.directories.add("$runtimePayloadRoot/sqlite/jniLibs")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libsqlite3_runtime.so"
        }
    }
}
