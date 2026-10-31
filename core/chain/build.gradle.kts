plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.gallium.wallet.core.chain"
    compileSdk = 37
    defaultConfig { minSdk = 31 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:crypto"))

    testImplementation(libs.junit)
}
