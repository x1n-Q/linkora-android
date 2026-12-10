plugins {
    id("com.android.application")
}

val runtimePayloadRoot = providers.gradleProperty("linkoraRuntimePayloadRoot")
    .orElse(layout.buildDirectory.dir("bun-payload").get().asFile.absolutePath)
    .get()

android {
    namespace = "top.linkora.runtime.bun.modular"
    compileSdk = 37

    defaultConfig {
        applicationId = "top.linkora.runtime.bun.modular"
        minSdk = 28
        targetSdk = 36
        versionCode = providers.gradleProperty("linkoraRuntimeVersionCode").map(String::toInt).orElse(10405).get()
        versionName = providers.gradleProperty("linkoraRuntimeVersionName").orElse("1.4.5").get()

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        getByName("main") {
            jniLibs.directories.add("$runtimePayloadRoot/bun/jniLibs")
            assets.directories.add("src/main/assets")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libbun_runtime.so"
        }
    }
}

dependencies {
    implementation(project(":runtime-sdk"))
}
