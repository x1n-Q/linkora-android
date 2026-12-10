plugins {
    id("com.android.application")
}

android {
    namespace = "top.linkora.extension.pccontrol"
    compileSdk = 37
    testBuildType = "qa"

    defaultConfig {
        applicationId = "top.linkora.extension.pccontrol"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "0.9.0"

        testInstrumentationRunner = "top.linkora.extension.pccontrol.probe.PcControlHandshakeInstrumentation"
        buildConfigField("String", "PC_CONTROL_BROKER_ACTION", "\"top.linkora.pccontrol.BROKER\"")
        buildConfigField("String", "PC_CONTROL_BROKER_PACKAGE", "\"top.linkora.mobile\"")
        buildConfigField("String", "PC_CONTROL_ACTIVATION_ACTION", "\"top.linkora.pccontrol.ACTIVATE\"")
        buildConfigField(
            "String",
            "PC_CONTROL_BROKER_SERVICE_CLASS",
            "\"top.linkora.mobile.pccontrol.PcControlBrokerService\"",
        )
        manifestPlaceholders["pcControlBrokerPackage"] = "top.linkora.mobile"
        manifestPlaceholders["pcControlPermission"] = "top.linkora.permission.PC_CONTROL_BROKER"
        manifestPlaceholders["pcControlActivationAction"] = "top.linkora.pccontrol.ACTIVATE"
        manifestPlaceholders["linkoraModulePermission"] = "top.linkora.permission.BIND_MODULE"
    }

    buildTypes {
        create("qa") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".qa"
            versionNameSuffix = "-qa"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")

            buildConfigField("String", "PC_CONTROL_BROKER_ACTION", "\"top.linkora.pccontrol.BROKER_QA\"")
            buildConfigField("String", "PC_CONTROL_BROKER_PACKAGE", "\"top.linkora.mobile.pccontrolqa\"")
            buildConfigField("String", "PC_CONTROL_ACTIVATION_ACTION", "\"top.linkora.pccontrol.ACTIVATE_QA\"")
            buildConfigField(
                "String",
                "PC_CONTROL_BROKER_SERVICE_CLASS",
                "\"top.linkora.mobile.pccontrol.PcControlBrokerService\"",
            )
            manifestPlaceholders["pcControlBrokerPackage"] = "top.linkora.mobile.pccontrolqa"
            manifestPlaceholders["pcControlPermission"] = "top.linkora.permission.PC_CONTROL_BROKER_QA"
            manifestPlaceholders["pcControlActivationAction"] = "top.linkora.pccontrol.ACTIVATE_QA"
            manifestPlaceholders["linkoraModulePermission"] = "top.linkora.permission.BIND_MODULE_QA"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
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
    }
}

dependencies {
    implementation(project(":module-contract"))
    implementation(project(":pc-control-contract"))
    testImplementation("junit:junit:4.13.2")
}
