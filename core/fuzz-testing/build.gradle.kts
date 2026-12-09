plugins {
    alias(libs.plugins.android.library)
}

// Shared helpers for fuzz tests: feature and core modules add it as testImplementation.
android {
    namespace = "app.gallium.wallet.core.fuzz"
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
    api(libs.junit)
}
