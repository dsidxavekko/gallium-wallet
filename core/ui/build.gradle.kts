plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.gallium.wallet.core.ui"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig { minSdk = 31 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}

dependencies {
    implementation(project(":core:chain"))
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.material3)
    api(libs.androidx.compose.ui.tooling.preview)
    debugApi(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.biometric)
    // MaterialColors.harmonize: tints the success green towards the wallpaper palette.
    implementation(libs.material)
    // QR codes of addresses and payment requests.
    implementation(libs.zxing.core)
    // Asks Google for a short-lived Drive app-folder token (cloud backup and restore). Never sees the phrase.
    implementation(libs.play.services.auth)

    testImplementation(libs.junit)
}
