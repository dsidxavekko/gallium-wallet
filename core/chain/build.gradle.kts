plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "app.gallium.wallet.core.chain"
    compileSdk = 37
    defaultConfig {
        minSdk = 31
        // The user's own server (`gallium.server` in ~/.gradle/gradle.properties or the GALLIUM_SERVER env var). Not a secret.
        val galliumServer = providers.gradleProperty("gallium.server")
            .orElse(providers.environmentVariable("GALLIUM_SERVER")).orElse("").get()
        buildConfigField("String", "GALLIUM_SERVER_URL", "\"${galliumServer.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // OkHttp detects Android through android.jar stubs and calls android.util.Log in JVM tests.
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    api(project(":core:crypto"))
    api(libs.kotlinx.coroutines.core)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit)
    testImplementation(project(":core:fuzz-testing"))
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
}

// Live checks against Arc testnet run only on request: ./gradlew :core:chain:testDebugUnitTest -ParcLive
tasks.withType<Test>().configureEach {
    systemProperty("arc.live", providers.gradleProperty("arcLive").isPresent.toString())
}
