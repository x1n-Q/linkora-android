plugins {
    id("com.android.application")
}

val runtimeBuildConfig = groovy.json.JsonSlurper().parse(rootProject.file("runtime-build-config.json")) as Map<*, *>
val runtimeConfig = (runtimeBuildConfig["runtimes"] as Map<*, *>)["node"] as Map<*, *>
val runtimeVersion = runtimeConfig["version"] as String
val runtimeVersionCode = (runtimeConfig["apkVersionCode"] as Number).toInt()
val runtimePayloadRoot = providers.gradleProperty("linkoraRuntimePayloadRoot")
    .orElse(rootProject.file("runtime-payloads").absolutePath)
    .get()

android {
    namespace = "top.linkora.runtime.node"
    compileSdk = 37

    defaultConfig {
        applicationId = "top.linkora.runtime.node"
        minSdk = 26
        targetSdk = 36
        versionCode = runtimeVersionCode
        versionName = "$runtimeVersion-$runtimeVersionCode"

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
            assets.directories.add("../runtime-payloads/node/assets")
            assets.directories.add("../app/src/main/assets/licenses")
            jniLibs.directories.add("$runtimePayloadRoot/node/jniLibs")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libnode_runtime.so"
        }
    }
}
