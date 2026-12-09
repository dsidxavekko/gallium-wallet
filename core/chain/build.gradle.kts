plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "app.gallium.wallet.core.chain"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        minSdk = 31
        // The user's own server (`gallium.server` in ~/.gradle/gradle.properties or the GALLIUM_SERVER env var). Not a secret.
        val galliumServer = providers.gradleProperty("gallium.server")
            .orElse(providers.environmentVariable("GALLIUM_SERVER")).orElse("").get().trim().trimEnd('/')
        // The release manifest forbids cleartext, so anything but https:// would silently switch the server features off.
        // Plain http is accepted only for the emulator's host (debug builds allow it there); app's checkReleaseBuild
        // refuses it for a release.
        require(galliumServer.isEmpty() || galliumServer.startsWith("https://") || galliumServer.startsWith("http://10.0.2.2:")) {
            "gallium.server must be empty or an https:// URL (http://10.0.2.2:<port> for the emulator), not '$galliumServer'"
        }
        require(galliumServer.none { it.isWhitespace() || it == '"' || it == '\\' }) { "gallium.server contains whitespace or quotes" }
        buildConfigField("String", "GALLIUM_SERVER_URL", "\"${galliumServer.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // No isReturnDefaultValues: an unmocked android.jar call must fail a test loudly, not return 0 / null.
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
