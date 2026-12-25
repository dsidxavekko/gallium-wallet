import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.BuildConfigField
import org.gradle.api.artifacts.component.ComponentIdentifier
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.process.CommandLineArgumentProvider
import java.security.KeyStore
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// The one place the app version is set. Bump both for every build that goes to a device: versionCode must grow
// or Android refuses to update the installed app. The version shows at the bottom of Settings and in the APK name.
val appVersionName = "0.10.1"
val appVersionCode = 20

// APK files are named gallium-wallet-<version>-<buildType>.apk, so two builds are never mixed up.
base.archivesName = "gallium-wallet-$appVersionName"

// SHA-256 of the certificate every published APK is signed with. Android only installs an update signed with the same one.
val releaseCertificateSha256 = "1eab412abb45789cd7ee89ca7db661a505a966a522d3b31fe34096e21abe6368"

val releaseKeystore: String? = providers.gradleProperty("gallium.keystore").orNull

// The source a build came from: BuildConfig.GIT_COMMIT is the commit, with "-dirty" when the tree had changes, so an
// APK can be tied back to reviewed source. Evaluated only when a release build needs it.
val gitCommit = providers.exec {
    commandLine("git", "rev-parse", "--short=12", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim().ifEmpty { "unknown" } }
val gitDirty = providers.exec {
    commandLine("git", "status", "--porcelain")
    isIgnoreExitValue = true
}.let { git -> git.result.zip(git.standardOutput.asText) { result, changes -> result.exitValue != 0 || changes.isNotBlank() } }

android {
    namespace = "app.gallium.wallet"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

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

    // Release signing data lives in ~/.gradle/gradle.properties, never in the repo. Without it a release build stops
    // (checkReleaseBuild below), unless -Pgallium.unsignedRelease=true asks for an unsigned one (CI does, to run R8).
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.gradleProperty("gallium.keystore.password").get()
                keyAlias = providers.gradleProperty("gallium.key.alias").get()
                keyPassword = providers.gradleProperty("gallium.key.password").get()
                // v3 on top of v2: the same certificate, but a signed record that lets the key be rotated later without
                // a new package name (v2 alone only ever trusts the first key).
                enableV2Signing = true
                enableV3Signing = true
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
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // arm64-only for now, so the ChromeOS x86_64 warning is expected.
    lint { disable += "ChromeOsAbiSupport" }
}

// Every coordinate (group:name:version) in a resolved dependency graph, for the self-check: the reviewed-library and
// no-tracker rules look at what really ships, including transitive dependencies, not only at the version catalog.
abstract class ListResolvedDependencies : DefaultTask() {
    @get:Input
    abstract val rootComponent: Property<ResolvedComponentResult>

    @get:OutputFile
    abstract val output: RegularFileProperty

    @TaskAction
    fun list() {
        val modules = sortedSetOf<String>()
        val seen = mutableSetOf<ComponentIdentifier>()
        val queue = ArrayDeque(listOf(rootComponent.get()))
        while (queue.isNotEmpty()) {
            val component = queue.removeFirst()
            if (!seen.add(component.id)) continue
            (component.id as? ModuleComponentIdentifier)?.let { modules += "${it.group}:${it.module}:${it.version}" }
            component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { queue += it.selected }
        }
        output.get().asFile.apply { parentFile.mkdirs() }.writeText(modules.joinToString("\n", postfix = "\n"))
    }
}

// What the self-check reads from the build itself: the merged release manifest (with every library's components and
// permissions) and the release runtime dependencies. Being inputs, they are built before the tests run.
abstract class SelfCheckInputs : CommandLineArgumentProvider {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val runtimeDependencies: RegularFileProperty

    override fun asArguments() = listOf(
        "-Dgallium.mergedManifest=${mergedManifest.get().asFile.absolutePath}",
        "-Dgallium.runtimeDependencies=${runtimeDependencies.get().asFile.absolutePath}",
    )
}

val selfCheckInputs = objects.newInstance<SelfCheckInputs>()

androidComponents {
    onVariants { variant ->
        val commit = if (variant.buildType == "release") {
            gitCommit.zip(gitDirty) { hash, dirty -> if (dirty) "$hash-dirty" else hash }
        } else {
            provider { "dev" }
        }
        variant.buildConfigFields?.put("GIT_COMMIT", commit.map { BuildConfigField("String", "\"$it\"", "Source commit of this build") })
    }
    onVariants(selector().withBuildType("release")) { variant ->
        val list = tasks.register<ListResolvedDependencies>("listReleaseRuntimeDependencies") {
            rootComponent.set(variant.runtimeConfiguration.incoming.resolutionResult.rootComponent)
            output.set(layout.buildDirectory.file("self-check/release-runtime-dependencies.txt"))
        }
        selfCheckInputs.mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
        selfCheckInputs.runtimeDependencies.set(list.flatMap { it.output })
    }
}

// Publisher (PGP) signatures of the key dependencies, checked by the standalone build in gradle/signatures. A signed
// release runs it by itself; CI runs it as its own step, before the Android plugins are loaded.
val verifyPublisherSignatures by tasks.registering(Exec::class) {
    description = "Runs the publisher signature check of gradle/signatures."
    workingDir = rootDir
    commandLine(listOf("./gradlew", "-p", "gradle/signatures", "verifySignatures", "--console=plain") + if (gradle.startParameter.isOffline) listOf("--offline") else emptyList())
}

// A release must be signed with the published key, come from a clean tree and talk to its server over https. Checked when the APK or bundle
// is packaged, so lint and unit tests of the release variant still work without the signing key.
// -Pgallium.unsignedRelease=true: allow an unsigned release (CI, to build the R8 output without the key).
// -Pgallium.allowDirtyRelease=true: allow uncommitted or untracked files (BuildConfig.GIT_COMMIT then ends in -dirty).
val checkReleaseBuild by tasks.registering {
    description = "Refuses a release build that would be unsigned or signed with another key, from a dirty tree, or with a non-https server."
    val signed = releaseKeystore != null
    if (signed) dependsOn(verifyPublisherSignatures)
    val keystoreFile = releaseKeystore?.let { file(it) }
    val keystorePassword = providers.gradleProperty("gallium.keystore.password")
    val keyAlias = providers.gradleProperty("gallium.key.alias")
    val expectedCertificate = releaseCertificateSha256
    val allowUnsigned = providers.gradleProperty("gallium.unsignedRelease").map { it.toBoolean() }.orElse(false)
    val allowDirty = providers.gradleProperty("gallium.allowDirtyRelease").map { it.toBoolean() }.orElse(false)
    val server = providers.gradleProperty("gallium.server").orElse(providers.environmentVariable("GALLIUM_SERVER")).orElse("")
    val dirty = gitDirty
    doLast {
        if (!signed && !allowUnsigned.get()) {
            throw GradleException("gallium.keystore is not set, so this release would be unsigned (pass -Pgallium.unsignedRelease=true if that is intended)")
        }
        if (keystoreFile != null) {
            val certificate = KeyStore.getInstance(keystoreFile, keystorePassword.get().toCharArray()).getCertificate(keyAlias.get())
                ?: throw GradleException("gallium.keystore has no certificate named by gallium.key.alias")
            val actual = MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) }
            if (actual != expectedCertificate) {
                throw GradleException("gallium.keystore holds another key than the published APKs are signed with: expected certificate $expectedCertificate, found $actual")
            }
        }
        if (dirty.get() && !allowDirty.get()) {
            throw GradleException("the working tree has uncommitted or untracked files (git status), or git is unavailable: commit or remove them, or pass -Pgallium.allowDirtyRelease=true")
        }
        val url = server.get().trim()
        if (url.isNotEmpty() && !url.startsWith("https://")) throw GradleException("gallium.server must be https:// in a release build")
    }
}
tasks.configureEach {
    if (name == "packageRelease" || name == "packageReleaseBundle") dependsOn(checkReleaseBuild)
}

// The security self-check (SecuritySelfCheckTest) reads files from the whole repository, so it has to run again
// whenever any of them changes, not only when this module does.
tasks.withType<Test>().configureEach {
    systemProperty("gallium.repoRoot", rootDir.absolutePath)
    jvmArgumentProviders.add(selfCheckInputs)
    inputs.files(
        fileTree(rootDir) {
            exclude(
                "**/build/**", "docs/**", ".git/**", ".gradle/**", ".claude/**", ".kotlin/**", ".idea/**", ".audit/**",
                "local.properties", "**/*.png", "**/*.webp", "**/*.jpg", "**/*.aar", "**/*.jar", "**/.DS_Store",
            )
        },
    ).withPropertyName("repositoryFiles").withPathSensitivity(PathSensitivity.RELATIVE)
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
    androidTestImplementation(files("../core/data/libs/duress-android-0.1.0-alpha.10.aar"))
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit)
}
