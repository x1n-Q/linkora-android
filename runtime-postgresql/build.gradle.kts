plugins {
    id("com.android.application")
}

val config = groovy.json.JsonSlurper().parse(rootProject.file("runtime-build-config.json")) as Map<*, *>
val runtime = (config["runtimes"] as Map<*, *>)["postgresql"] as Map<*, *>
val version = runtime["version"] as String
val apkCode = (runtime["apkVersionCode"] as Number).toInt()
val payloadRoot = providers.gradleProperty("linkoraRuntimePayloadRoot")
    .orElse(rootProject.file("runtime-payloads").absolutePath)
    .get()

android {
    namespace = "top.linkora.runtime.postgresql"
    compileSdk = 37
    testBuildType = "qa"

    defaultConfig {
        applicationId = "top.linkora.runtime.postgresql"
        minSdk = 26
        targetSdk = 36
        versionCode = apkCode
        versionName = "$version-$apkCode"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["linkoraModulePermission"] = "top.linkora.permission.BIND_MODULE"
        manifestPlaceholders["postgresqlVersion"] = version
        buildConfigField("String", "LINKORA_MODULE_PERMISSION", "\"top.linkora.permission.BIND_MODULE\"")
        buildConfigField("String", "POSTGRESQL_VERSION", "\"$version\"")
        buildConfigField("String", "POSTGRESQL_ASSET", "\"postgresql-runtime.zip\"")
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
            assets.directories.add("$payloadRoot/postgresql/assets")
            jniLibs.directories.add("$payloadRoot/postgresql/jniLibs")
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
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("junit:junit:4.13.2")
    androidTestImplementation("org.jetbrains.kotlin:kotlin-stdlib:2.4.10")
}
