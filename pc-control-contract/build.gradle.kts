plugins {
    id("com.android.library")
}

android {
    namespace = "top.linkora.pccontrol.contract"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        aidl = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// The PC companion shares the checked-in golden vectors; both sides assert
// the same file so a drift in either implementation fails loudly.
tasks.withType<Test>().configureEach {
    systemProperty("pccompanion.goldenDir", rootProject.file("pc-companion/test").absolutePath)
}
