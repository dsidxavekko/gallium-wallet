plugins {
    alias(libs.plugins.android.library)
}

// Tap to receive: the phone acts as an NFC tag holding one payment link (see Type4Tag).
android {
    namespace = "app.gallium.wallet.core.nfc"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig { minSdk = 31 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(project(":core:fuzz-testing"))
}
