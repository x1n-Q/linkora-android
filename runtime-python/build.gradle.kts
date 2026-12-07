plugins {
    id("com.android.application")
}

val runtimeBuildConfig = groovy.json.JsonSlurper().parse(rootProject.file("runtime-build-config.json")) as Map<*, *>
val runtimeConfig = (runtimeBuildConfig["runtimes"] as Map<*, *>)["python"] as Map<*, *>
val runtimeVersion = runtimeConfig["version"] as String
val runtimeVersionCode = (runtimeConfig["apkVersionCode"] as Number).toInt()
val runtimeAbi = (runtimeConfig["android"] as Map<*, *>)["abi"] as String
val runtimePayloadRoot = providers.gradleProperty("linkoraRuntimePayloadRoot")
    .orElse(rootProject.file("runtime-payloads").absolutePath)
    .get()

android {
    namespace = "top.linkora.runtime.python"
    compileSdk = 37

    defaultConfig {
        applicationId = "top.linkora.runtime.python"
        minSdk = 26
        targetSdk = 36
        versionCode = runtimeVersionCode
        versionName = "$runtimeVersion-$runtimeVersionCode"
        manifestPlaceholders["pythonRuntimeVersion"] = runtimeVersion
        manifestPlaceholders["pythonRuntimeAbi"] = runtimeAbi

        ndk {
            abiFilters += runtimeAbi
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    sourceSets {
        getByName("main") {
            assets.directories.add("$runtimePayloadRoot/python/assets")
            jniLibs.directories.add("$runtimePayloadRoot/python/jniLibs")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }
}
