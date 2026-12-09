plugins {
    id("com.android.application") version "9.4.1"
}

val repositoryRoot = rootProject.projectDir.parentFile
val buildConfig = groovy.json.JsonSlurper().parse(repositoryRoot.resolve("runtime-build-config.json")) as Map<*, *>
val runtimeConfig = (buildConfig["runtimes"] as Map<*, *>)["bun"] as Map<*, *>
val bunVersion = runtimeConfig["version"] as String
val apkVersionCode = (runtimeConfig["apkVersionCode"] as Number).toInt()
val apkVersionName = runtimeConfig["apkVersionName"] as String
val runtimePayloadRoot = providers.gradleProperty("linkoraRuntimePayloadRoot")
    .orElse(layout.buildDirectory.dir("runtime-payloads").get().asFile.absolutePath)
    .get()

android {
    namespace = "top.linkora.runtime.bun"
    compileSdk = 37

    defaultConfig {
        applicationId = "top.linkora.runtime.bun"
        minSdk = 28
        targetSdk = 36
        versionCode = apkVersionCode
        versionName = apkVersionName
        manifestPlaceholders["bunVersion"] = bunVersion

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
            jniLibs.directories.add("$runtimePayloadRoot/bun/jniLibs")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libbun_runtime.so"
        }
    }
}
