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

    val releaseSigningEnvironment = mapOf(
        "storeFile" to System.getenv("LINKORA_KEYSTORE_PATH"),
        "storePassword" to System.getenv("LINKORA_STORE_PASSWORD"),
        "keyAlias" to System.getenv("LINKORA_KEY_ALIAS"),
        "keyPassword" to System.getenv("LINKORA_KEY_PASSWORD"),
    )
    val hasReleaseSigning = releaseSigningEnvironment.values.all { !it.isNullOrBlank() }

    if (hasReleaseSigning) {
        signingConfigs {
            create("production") {
                storeFile = file(checkNotNull(releaseSigningEnvironment["storeFile"]))
                storePassword = releaseSigningEnvironment["storePassword"]
                keyAlias = releaseSigningEnvironment["keyAlias"]
                keyPassword = releaseSigningEnvironment["keyPassword"]
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("production")
            }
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
