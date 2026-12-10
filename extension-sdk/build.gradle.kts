plugins {
    id("com.android.library")
}

android {
    namespace = "top.linkora.extension.sdk"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":module-contract"))
    testImplementation("junit:junit:4.13.2")
}
