plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "top.linkora.mobile"
    compileSdk = 37
    testBuildType = "qa"

    defaultConfig {
        applicationId = "top.linkora.mobile"
        minSdk = 26
        targetSdk = 36
        versionCode = 12
        versionName = "0.7.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "PC_CONTROL_BROKER_ACTION", "\"top.linkora.pccontrol.BROKER\"")
        buildConfigField("String", "PC_CONTROL_BROKER_PACKAGE", "\"top.linkora.mobile\"")
        buildConfigField("String", "PC_CONTROL_EXTENSION_PACKAGE", "\"top.linkora.extension.pccontrol\"")
        buildConfigField("String", "PC_CONTROL_ACTIVATION_ACTION", "\"top.linkora.pccontrol.ACTIVATE\"")
        buildConfigField("String", "PC_CONTROL_PERMISSION", "\"top.linkora.permission.PC_CONTROL_BROKER\"")
        buildConfigField("String", "LINKORA_MODULE_PERMISSION", "\"top.linkora.permission.BIND_MODULE\"")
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

            buildConfigField("String", "PC_CONTROL_BROKER_ACTION", "\"top.linkora.pccontrol.BROKER_QA\"")
            buildConfigField("String", "PC_CONTROL_BROKER_PACKAGE", "\"top.linkora.mobile.pccontrolqa\"")
            buildConfigField("String", "PC_CONTROL_EXTENSION_PACKAGE", "\"top.linkora.extension.pccontrol.qa\"")
            buildConfigField("String", "PC_CONTROL_ACTIVATION_ACTION", "\"top.linkora.pccontrol.ACTIVATE_QA\"")
            buildConfigField("String", "PC_CONTROL_PERMISSION", "\"top.linkora.permission.PC_CONTROL_BROKER_QA\"")
            buildConfigField("String", "LINKORA_MODULE_PERMISSION", "\"top.linkora.permission.BIND_MODULE_QA\"")
            manifestPlaceholders["pcControlBrokerAction"] = "top.linkora.pccontrol.BROKER_QA"
            manifestPlaceholders["pcControlExtensionPackage"] = "top.linkora.extension.pccontrol.qa"
            manifestPlaceholders["pcControlPermission"] = "top.linkora.permission.PC_CONTROL_BROKER_QA"
            manifestPlaceholders["linkoraModulePermission"] = "top.linkora.permission.BIND_MODULE_QA"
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
