plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "top.linkora.mobile"
    compileSdk = 37
    testBuildType = "runtimeQa"

    defaultConfig {
        applicationId = "top.linkora.mobile"
        minSdk = 26
        targetSdk = 36
        versionCode = 15
        versionName = "0.9.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "PC_CONTROL_BROKER_ACTION", "\"top.linkora.pccontrol.BROKER\"")
        buildConfigField("String", "PC_CONTROL_BROKER_PACKAGE", "\"top.linkora.mobile\"")
        buildConfigField("String", "PC_CONTROL_EXTENSION_PACKAGE", "\"top.linkora.extension.pccontrol\"")
        buildConfigField("String", "PC_CONTROL_ACTIVATION_ACTION", "\"top.linkora.pccontrol.ACTIVATE\"")
        buildConfigField("String", "PC_CONTROL_PERMISSION", "\"top.linkora.permission.PC_CONTROL_BROKER\"")
        buildConfigField("String", "LINKORA_MODULE_PERMISSION", "\"top.linkora.permission.BIND_MODULE\"")
        buildConfigField("String", "SQLITE_QA_SIGNER_SHA256", "\"\"")
        buildConfigField("String", "SQLITE_QA_ARCHIVE_SHA256", "\"\"")
        buildConfigField("String", "SQLITE_QA_NATIVE_SHA256", "\"\"")
        buildConfigField("long", "SQLITE_QA_APK_BYTES", "0L")
        manifestPlaceholders["pcControlBrokerAction"] = "top.linkora.pccontrol.BROKER"
        manifestPlaceholders["pcControlExtensionPackage"] = "top.linkora.extension.pccontrol"
        manifestPlaceholders["pcControlPermission"] = "top.linkora.permission.PC_CONTROL_BROKER"
        manifestPlaceholders["linkoraModulePermission"] = "top.linkora.permission.BIND_MODULE"
    }

    buildTypes {
        create("qa") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".pccontrolqa"
            versionNameSuffix = "-pc-control-qa"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")

            val sqliteQaSigner = providers.gradleProperty("linkoraSqliteQaSignerSha256")
                .orElse("a892cfeaaf6c5e2cdf1f80d4d522af3364fb23985d5bf456400ad9aa1a2c8ea2").get()
            val sqliteQaArchive = providers.gradleProperty("linkoraSqliteQaArchiveSha256")
                .orElse("ade2f57750b7000e14ab1076b1c5eb6aa7200dfec90d96a733a27e8f4179ab41").get()
            val sqliteQaNative = providers.gradleProperty("linkoraSqliteQaNativeSha256")
                .orElse("6b2ba67d0e9ea8171ceefecab2a894c712a4954781cc7a53f0a6bb0b80254c5e").get()
            val sqliteQaBytes = providers.gradleProperty("linkoraSqliteQaApkBytes")
                .orElse("1989651").get().toLong()

            buildConfigField("String", "PC_CONTROL_BROKER_ACTION", "\"top.linkora.pccontrol.BROKER_QA\"")
            buildConfigField("String", "PC_CONTROL_BROKER_PACKAGE", "\"top.linkora.mobile.pccontrolqa\"")
            buildConfigField("String", "PC_CONTROL_EXTENSION_PACKAGE", "\"top.linkora.extension.pccontrol.qa\"")
            buildConfigField("String", "PC_CONTROL_ACTIVATION_ACTION", "\"top.linkora.pccontrol.ACTIVATE_QA\"")
            buildConfigField("String", "PC_CONTROL_PERMISSION", "\"top.linkora.permission.PC_CONTROL_BROKER_QA\"")
            buildConfigField("String", "LINKORA_MODULE_PERMISSION", "\"top.linkora.permission.BIND_MODULE_QA\"")
            buildConfigField("String", "SQLITE_QA_SIGNER_SHA256", "\"$sqliteQaSigner\"")
            buildConfigField("String", "SQLITE_QA_ARCHIVE_SHA256", "\"$sqliteQaArchive\"")
            buildConfigField("String", "SQLITE_QA_NATIVE_SHA256", "\"$sqliteQaNative\"")
            buildConfigField("long", "SQLITE_QA_APK_BYTES", "${sqliteQaBytes}L")
            manifestPlaceholders["pcControlBrokerAction"] = "top.linkora.pccontrol.BROKER_QA"
            manifestPlaceholders["pcControlExtensionPackage"] = "top.linkora.extension.pccontrol.qa"
            manifestPlaceholders["pcControlPermission"] = "top.linkora.permission.PC_CONTROL_BROKER_QA"
            manifestPlaceholders["linkoraModulePermission"] = "top.linkora.permission.BIND_MODULE_QA"
        }
        create("runtimeQa") {
            initWith(getByName("qa"))
            applicationIdSuffix = ".runtimeqa"
            versionNameSuffix = "-runtime-qa"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("qa", "debug")

            buildConfigField("String", "PC_CONTROL_BROKER_ACTION", "\"top.linkora.pccontrol.BROKER_RUNTIME_QA\"")
            buildConfigField("String", "PC_CONTROL_BROKER_PACKAGE", "\"top.linkora.mobile.runtimeqa\"")
            buildConfigField("String", "PC_CONTROL_EXTENSION_PACKAGE", "\"top.linkora.extension.pccontrol.runtimeqa\"")
            buildConfigField("String", "PC_CONTROL_ACTIVATION_ACTION", "\"top.linkora.pccontrol.ACTIVATE_RUNTIME_QA\"")
            buildConfigField("String", "PC_CONTROL_PERMISSION", "\"top.linkora.permission.PC_CONTROL_BROKER_RUNTIME_QA\"")
            buildConfigField("String", "LINKORA_MODULE_PERMISSION", "\"top.linkora.permission.BIND_MODULE_RUNTIME_QA\"")
            manifestPlaceholders["pcControlBrokerAction"] = "top.linkora.pccontrol.BROKER_RUNTIME_QA"
            manifestPlaceholders["pcControlExtensionPackage"] = "top.linkora.extension.pccontrol.runtimeqa"
            manifestPlaceholders["pcControlPermission"] = "top.linkora.permission.PC_CONTROL_BROKER_RUNTIME_QA"
            manifestPlaceholders["linkoraModulePermission"] = "top.linkora.permission.BIND_MODULE_RUNTIME_QA"
        }
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    sourceSets {
        getByName("runtimeQa") {
            manifest.srcFile("src/qa/AndroidManifest.xml")
        }
        getByName("main") {
            // Native executables live in optional runtime packs so the main APK
            // remains installable on every Android CPU architecture.
            jniLibs.directories.clear()
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")

    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.activity:activity-ktx:1.13.0")
    implementation("androidx.browser:browser:1.10.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4")
    implementation("org.mariadb.jdbc:mariadb-java-client:3.5.11")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation(project(":pc-control-contract"))
    implementation(project(":module-contract"))

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
