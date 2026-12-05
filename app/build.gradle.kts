plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// The one place the app version is set. Bump both for every build that goes to a device: versionCode must grow
// or Android refuses to update the installed app. The version shows at the bottom of Settings and in the APK name.
val appVersionName = "0.9.0"
val appVersionCode = 16

// APK files are named gallium-wallet-<version>-<buildType>.apk, so two builds are never mixed up.
base.archivesName = "gallium-wallet-$appVersionName"

android {
    namespace = "app.gallium.wallet"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.gallium.wallet"
        minSdk = 31
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // arm64 only for now: smaller APK, matches real phones and the gallium_test emulator.
        ndk { abiFilters += "arm64-v8a" }
    }

    // Release signing data lives in ~/.gradle/gradle.properties, never in the repo.
    // Without it the release build stays unsigned (CI never builds release).
    val releaseKeystore = providers.gradleProperty("gallium.keystore").orNull
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.gradleProperty("gallium.keystore.password").get()
                keyAlias = providers.gradleProperty("gallium.key.alias").get()
                keyPassword = providers.gradleProperty("gallium.key.password").get()
            }
        }
    }

    buildTypes {
        debug {
            // Settings shows "0.3.0-debug", so a debug build is never taken for the release one.
            versionNameSuffix = "-debug"
        }
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    // arm64-only for now, so the ChromeOS x86_64 warning is expected.
    lint { disable += "ChromeOsAbiSupport" }
}

// The security self-check (SecuritySelfCheckTest) reads source files from the whole repository, so it has to
// run again whenever any of them changes, not only when this module does.
tasks.withType<Test>().configureEach {
    systemProperty("gallium.repoRoot", rootDir.absolutePath)
    inputs.files(
        fileTree(rootDir) {
            include("**/src/main/**", "**/*.gradle.kts", "gradle/libs.versions.toml", "gradle.properties", ".github/**")
            exclude("**/build/**", "docs/**", ".git/**", ".gradle/**", ".claude/**")
        },
    ).withPropertyName("repositorySources").withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    // Fixed versions of vulnerable transitive dependencies (CameraX/Media3 pull Guava, Wallet Core pulls protobuf)
    constraints {
        implementation(libs.guava) { because("fixes vulnerabilities in the 33.3.1 pulled in by CameraX/Media3") }
        implementation(libs.protobuf.javalite) { because("fixes vulnerabilities in the 3.22.3 pulled in by Wallet Core") }
    }
    implementation(project(":core:ui"))
    implementation(project(":core:data"))
    implementation(project(":core:scan"))
    implementation(project(":core:nfc"))
    implementation(project(":feature:home"))
    implementation(project(":feature:onboarding"))
    implementation(project(":feature:lock"))
    implementation(project(":feature:receive"))
    implementation(project(":feature:send"))
    implementation(project(":feature:permissions"))
    implementation(project(":feature:backup"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:contacts"))
    implementation(project(":feature:history"))
    implementation(project(":feature:tutorial"))
    implementation(project(":feature:tokens"))
    implementation(project(":feature:swap"))
    implementation(project(":feature:split"))
    implementation(project(":feature:glossary"))
    implementation(project(":feature:access"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.datastore.preferences)
    // The home-screen widget.
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit)

    // The duress-vault integration check (DuressCheckTest): drives the lock screen like a person would.
    // io.duress.check and the vault bindings come from the same AAR core:data uses.
    androidTestImplementation(files("../core/data/libs/duress-android-0.1.0-alpha.4.aar"))
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit)
}
