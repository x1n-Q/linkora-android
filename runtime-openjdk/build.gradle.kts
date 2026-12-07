plugins {
    id("com.android.application")
}

val config = groovy.json.JsonSlurper().parse(rootProject.file("runtime-build-config.json")) as Map<*, *>
val runtime = (config["runtimes"] as Map<*, *>)["openjdk"] as Map<*, *>
val version = runtime["version"] as String
val apkCode = (runtime["apkVersionCode"] as Number).toInt()
val apkName = runtime["apkVersionName"] as String
val payloadRoot = providers.gradleProperty("linkoraRuntimePayloadRoot")
    .orElse(rootProject.file("runtime-payloads").absolutePath)
    .get()
val launcherSha256 = System.getenv("LINKORA_OPENJDK_RUNTIME_SHA256") ?: ""
val assetSha256 = System.getenv("LINKORA_OPENJDK_RUNTIME_ASSET_SHA256") ?: ""

android {
    namespace = "top.linkora.runtime.openjdk"
    compileSdk = 37
    testBuildType = "qa"

    defaultConfig {
        applicationId = "top.linkora.runtime.openjdk"
        minSdk = 26
        targetSdk = 36
        versionCode = apkCode
        versionName = apkName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["linkoraModulePermission"] = "top.linkora.permission.BIND_MODULE"
        manifestPlaceholders["openJdkVersion"] = version
        buildConfigField("String", "LINKORA_MODULE_PERMISSION", "\"top.linkora.permission.BIND_MODULE\"")
        buildConfigField("String", "OPENJDK_VERSION", "\"$version\"")
        buildConfigField("String", "OPENJDK_RUNTIME_ASSET", "\"openjdk-runtime.zip\"")
        buildConfigField("String", "OPENJDK_LAUNCHER_SHA256", "\"$launcherSha256\"")
        buildConfigField("String", "OPENJDK_ASSET_SHA256", "\"$assetSha256\"")
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        create("qa") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".qa"
            versionNameSuffix = "-qa"
            matchingFallbacks += listOf("debug")
            manifestPlaceholders["linkoraModulePermission"] = "top.linkora.permission.BIND_MODULE_QA"
            buildConfigField("String", "LINKORA_MODULE_PERMISSION", "\"top.linkora.permission.BIND_MODULE_QA\"")
        }
        release { isMinifyEnabled = false }
    }

    buildFeatures { buildConfig = true }

    sourceSets {
        getByName("main") {
            assets.directories.add("$payloadRoot/openjdk/assets")
            jniLibs.directories.add("$payloadRoot/openjdk/jniLibs")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libjava_runtime.so"
        }
    }
}

dependencies {
    implementation(project(":module-contract"))
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.4.10")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("junit:junit:4.13.2")
}
