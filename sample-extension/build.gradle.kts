plugins {
    id("com.android.application")
}

android {
    namespace = "top.linkora.extension.sample.monitor"
    compileSdk = 37

    defaultConfig {
        applicationId = "top.linkora.extension.sample.monitor"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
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
}

dependencies {
    implementation(project(":extension-sdk"))
}
