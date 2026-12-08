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
val launcherSha256 = System.getenv("LINKORA_PYTHON_RUNTIME_SHA256") ?: ""
val assetSha256 = System.getenv("LINKORA_PYTHON_RUNTIME_ASSET_SHA256") ?: ""

android {
    namespace = "top.linkora.runtime.python"
    compileSdk = 37
    testBuildType = "qa"

    defaultConfig {
        applicationId = "top.linkora.runtime.python"
        minSdk = 26
        targetSdk = 36
        versionCode = runtimeVersionCode
        versionName = "$runtimeVersion-$runtimeVersionCode"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["linkoraModulePermission"] = "top.linkora.permission.BIND_MODULE"
        manifestPlaceholders["pythonRuntimeVersion"] = runtimeVersion
        manifestPlaceholders["pythonRuntimeAbi"] = runtimeAbi
        buildConfigField("String", "LINKORA_MODULE_PERMISSION", "\"top.linkora.permission.BIND_MODULE\"")
        buildConfigField("String", "PYTHON_VERSION", "\"$runtimeVersion\"")
        buildConfigField("String", "PYTHON_RUNTIME_ASSET", "\"python-runtime.zip\"")
        buildConfigField("String", "PYTHON_LAUNCHER_SHA256", "\"$launcherSha256\"")
        buildConfigField("String", "PYTHON_ASSET_SHA256", "\"$assetSha256\"")

        ndk {
            abiFilters += runtimeAbi
        }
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
        create("runtimeQa") {
            initWith(getByName("qa"))
            applicationIdSuffix = ".runtimeqa"
            versionNameSuffix = "-runtime-qa"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("qa", "debug")
            manifestPlaceholders["linkoraModulePermission"] = "top.linkora.permission.BIND_MODULE_RUNTIME_QA"
            buildConfigField("String", "LINKORA_MODULE_PERMISSION", "\"top.linkora.permission.BIND_MODULE_RUNTIME_QA\"")
        }
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        buildConfig = true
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

dependencies {
    implementation(project(":module-contract"))
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.4.10")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("junit:junit:4.13.2")
}
