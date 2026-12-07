plugins {
    id("com.android.application") version "9.4.1"
}

val buildConfigFile = rootProject.projectDir.parentFile.resolve("runtime-build-config.json")
val buildConfig = groovy.json.JsonSlurper().parse(buildConfigFile) as Map<*, *>
val runtimeConfig = (buildConfig["runtimes"] as Map<*, *>)["go"] as Map<*, *>
val goVersion = runtimeConfig["version"] as String
val apkVersionCode = (runtimeConfig["apkVersionCode"] as Number).toInt()
val apkVersionName = runtimeConfig["apkVersionName"] as String
val runtimePayloadRoot = providers.gradleProperty("linkoraRuntimePayloadRoot")
    .orElse(layout.buildDirectory.dir("runtime-payloads").get().asFile.absolutePath)
    .get()

android {
    namespace = "top.linkora.runtime.go"
    compileSdk = 37

    defaultConfig {
        applicationId = "top.linkora.runtime.go"
        minSdk = 26
        targetSdk = 36
        versionCode = apkVersionCode
        versionName = apkVersionName
        manifestPlaceholders["goVersion"] = goVersion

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
            jniLibs.directories.add("$runtimePayloadRoot/go/jniLibs")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libgo_runtime.so"
        }
    }
}
