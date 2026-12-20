import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "app.gallium.wallet.core.data"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        minSdk = 31
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:crypto"))
    api(project(":core:chain"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.okhttp)
    // duress-vault (MIT OR Apache-2.0): the PIN vault for the real and decoy wallets. The release AAR from
    // github.com/dsidxavekko/duress-vault, checked with SHA256SUMS and `gh attestation verify` before it was added.
    // Dependency verification does not cover file dependencies: verifyLocalLibraries (below) pins its SHA-256.
    implementation(files("libs/duress-android-0.1.0-alpha.10.aar"))
    implementation(libs.jna) { artifact { type = "aar" } }
    api(libs.kotlinx.coroutines.core)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit)
    testImplementation(project(":core:fuzz-testing"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

// Gradle's dependency verification skips file dependencies, so every archive in libs/ is pinned here instead: it must
// have a "<name>.sha256" file next to it, and the build stops before anything is compiled if the bytes differ.
// Updating the AAR means updating that file in the same commit, after checking the upstream SHA256SUMS and attestation.
val verifyLocalLibraries by tasks.registering {
    description = "Checks the SHA-256 of every archive in libs/ against the pinned .sha256 file next to it."
    val libs = layout.projectDirectory.dir("libs")
    val archives = fileTree(libs) { include("*.aar", "*.jar") }
    val pins = fileTree(libs) { include("*.sha256") }
    inputs.files(archives).withPropertyName("archives").withPathSensitivity(PathSensitivity.NAME_ONLY)
    inputs.files(pins).withPropertyName("pins").withPathSensitivity(PathSensitivity.NAME_ONLY)
    val report = layout.buildDirectory.file("verified/local-libraries.txt")
    outputs.file(report)
    doLast {
        val checked = archives.files.sortedBy { it.name }.map { archive ->
            val pin = File(archive.path + ".sha256")
            if (!pin.isFile) throw GradleException("${archive.name} has no ${pin.name}: pin its SHA-256 before using it")
            val expected = pin.readText().trim().substringBefore(' ').lowercase()
            val actual = MessageDigest.getInstance("SHA-256").digest(archive.readBytes()).joinToString("") { "%02x".format(it) }
            if (actual != expected) throw GradleException("${archive.name} does not match ${pin.name}: expected $expected, found $actual")
            "$actual  ${archive.name}"
        }
        if (checked.isEmpty()) throw GradleException("no archives found in libs/")
        report.get().asFile.apply { parentFile.mkdirs() }.writeText(checked.joinToString("\n", postfix = "\n"))
    }
}
tasks.named("preBuild") { dependsOn(verifyLocalLibraries) }
