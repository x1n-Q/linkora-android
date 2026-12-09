plugins {
    id("com.android.application") version "9.4.1"
}

val linkoraPayloadRoot = providers.gradleProperty("linkoraRuntimePayloadRoot")
    .orNull
    ?.let { file(it) }
val linkoraRuntimeVersion = providers.gradleProperty("linkoraRuntimeVersion").get()
val linkoraRuntimeVersionCode = providers.gradleProperty("linkoraRuntimeVersionCode").get().toInt()
val linkoraRuntimeVersionName = providers.gradleProperty("linkoraRuntimeVersionName").get()

configurations.matching { it.name.endsWith("RuntimeClasspath") }.configureEach {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
}

android {
    namespace = "top.linkora.runtime.valkey"
    compileSdk = 37

    defaultConfig {
        applicationId = "top.linkora.runtime.valkey"
        minSdk = 26
        targetSdk = 36
        versionCode = linkoraRuntimeVersionCode
        versionName = linkoraRuntimeVersionName
        manifestPlaceholders["linkoraRuntimeVersion"] = linkoraRuntimeVersion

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
            jniLibs.directories.add(
                linkoraPayloadRoot?.resolve("valkey/jniLibs")?.absolutePath
                    ?: layout.buildDirectory.dir("generated/valkey/jniLibs").get().asFile.absolutePath,
            )
            assets.directories.add("src/main/assets")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libvalkey_runtime.so"
        }
    }
}
