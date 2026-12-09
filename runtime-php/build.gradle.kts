plugins {
    id("com.android.application")
}

val runtimeBuildConfig = groovy.json.JsonSlurper().parse(rootProject.file("runtime-build-config.json")) as Map<*, *>
val runtimeConfig = (runtimeBuildConfig["runtimes"] as Map<*, *>)["php"] as Map<*, *>
val runtimeVersion = runtimeConfig["version"] as String
val runtimeVersionCode = (runtimeConfig["apkVersionCode"] as Number).toInt()
val runtimePayloadRoot = providers.gradleProperty("linkoraRuntimePayloadRoot")
    .orElse(rootProject.file("runtime-payloads").absolutePath)
    .get()

android {
    namespace = "top.linkora.runtime.php"
    compileSdk = 37

    defaultConfig {
        applicationId = "top.linkora.runtime.php"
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
            assets.directories.add("../app/src/main/assets/licenses")
            jniLibs.directories.add("$runtimePayloadRoot/php/jniLibs")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libphp_runtime.so"
        }
    }
}
