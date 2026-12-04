package app.gallium.wallet.selfcheck

import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * A checklist the build runs on every change: the security rules from CLAUDE.md / SECURITY.md that a machine
 * can check by reading the sources. It does not replace an audit; it keeps the simple promises from breaking
 * quietly ("never logged", "no floats for money", "nothing exported", "no trackers").
 *
 * When one fails, fix the code. If the new thing is truly fine, change the allowlist in this file, in a commit
 * that says why: the allowlists are the record of what has been reviewed.
 */
class SecuritySelfCheckTest {

    private val repo = Repo.find()

    private fun assertNone(what: String, findings: List<Finding>) {
        assertTrue(
            "$what — ${findings.size} problem(s):\n" + findings.joinToString("\n") { "  $it" },
            findings.isEmpty(),
        )
    }

    private val code get() = repo.production("kt", "java")

    // --- the checker itself must be able to see things ---

    @Test
    fun theScanActuallyReadsTheProject() {
        assertTrue("only ${code.size} source files found", code.size > 100)
        assertTrue(repo.manifests().size >= 2)
        assertTrue(repo.buildFiles().any { it.path == "gradle/libs.versions.toml" })
    }

    @Test
    fun theRulesRecognizeWhatTheyAreMeantToCatch() {
        fun bad(pattern: Regex, line: String) = assertTrue("should catch: $line", pattern.containsMatchIn(line))
        fun fine(pattern: Regex, line: String) = assertTrue("should allow: $line", !pattern.containsMatchIn(line))
        listOf("Log.d(\"x\", seed)", "println(phrase)", "e.printStackTrace()", "Timber.d(x)", "import android.util.Log").forEach { bad(Rules.LOGGING, it) }
        fine(Rules.LOGGING, "val dialog = Dialog(this)")
        listOf("val x: Double = 1.0", "amount.toDouble()", "val y = 1.5f", "Float").forEach { bad(Rules.FLOATING_POINT, it) }
        fine(Rules.FLOATING_POINT, "val units = BigInteger.ONE")
        bad(Rules.CLEARTEXT_URL, "val url = \"http://rpc.example.com\"")
        bad(Rules.CLEARTEXT_URL, "val url = \"ws://rpc.example.com\"")
        fine(Rules.CLEARTEXT_URL, "xmlns:android=\"http://schemas.android.com/apk/res/android\"")
        fine(Rules.CLEARTEXT_URL, "https://rpc.mainnet.arc.io")
        val secrets = Rules.SECRETS.toMap()
        bad(secrets.getValue("a GitHub token"), "ghp_" + "a".repeat(36))
        bad(secrets.getValue("a hard-coded credential"), "val apiKey = \"abcdef0123456789abcdef\"")
        bad(secrets.getValue("a hard-coded private key or seed"), "val privateKey = \"0x" + "ab".repeat(32) + "\"")
        bad(secrets.getValue("a recovery phrase"), "\"test test test test test test test test test test test junk\"")
        fine(secrets.getValue("a hard-coded credential"), "val token = tokenOf(asset)")
        assertTrue(Rules.isComment("   * never log the seed (println)"))
        // A published test phrase in a preview is fine; any other phrase is not.
        val phrase = Repo.SourceFile("X.kt", "val a = \"abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about\"\nval b = \"one two three four five six seven eight nine ten eleven twelve\"")
        assertEquals(1, Rules.hits(phrase, Rules.SECRETS.toMap().getValue("a recovery phrase"), "x").size)
    }

    // --- "never logged": the phrase and keys must not reach logs, files or crash reports ---

    @Test
    fun nothingInTheAppWritesToLogsOrTheConsole() {
        assertNone("logging in production code", code.flatMap { Rules.hits(it, Rules.LOGGING, "logging") })
    }

    // --- "amounts are BigInteger / BigDecimal, never Float or Double" ---

    @Test
    fun moneyCodeNeverUsesFloatingPoint() {
        // core:scan also draws the camera frame, where floats are normal: only its readers of payment codes count.
        val moneyModules = listOf("core/chain/", "core/crypto/", "core/data/")
        val files = code.filter { file ->
            moneyModules.any { file.path.startsWith(it) } || file.path.endsWith("/PaymentQr.kt") || file.path.endsWith("/PaymentLink.kt")
        }
        assertTrue(files.size > 40)
        assertNone("floating point in money code", files.flatMap { Rules.hits(it, Rules.FLOATING_POINT, "Float/Double") })
    }

    @Test
    fun noApi33OnlyBigIntegerConstant() {
        assertNone("BigInteger.TWO (API 33, the app supports 31)", code.flatMap { Rules.hits(it, Rules.BIG_INTEGER_TWO, "BigInteger.TWO") })
    }

    // --- a second wallet must not be named as one on the device ---

    @Test
    fun filesStoresAndKeyAliasesDoNotGiveAwayAHiddenWallet() {
        val named = Rules.REVEALING_NAME
        val storage = Rules.STORAGE_NAMING
        // Identifiers inside string templates ("$DECOY_SUFFIX.x") are code, not part of the name.
        fun line(text: String) = text.replace(Regex("""\$\{[^}]*\}|\$\w+"""), "").let { named.containsMatchIn(it) && storage.containsMatchIn(it) }
        assertTrue(line("File(dir, \"decoy.enc\")"))
        assertTrue(line("const val ALIAS = \"gallium_duress_key\""))
        assertTrue(line("preferencesDataStore(name = \"fake_wallet\")"))
        assertTrue(!line("File(dir, \"${'$'}DECOY_SUFFIX.enc\")"))
        assertTrue(!line("const val DECOY_DIR = \"w2\""))
        assertTrue(!line("class DecoyWallet // Keystore alias is neutral"))
        val findings = code.flatMap { file ->
            file.lines.mapIndexedNotNull { index, text ->
                if (!Rules.isComment(text) && line(text)) Finding("${file.path}:${index + 1}", "names a hidden wallet: ${text.trim().take(100)}") else null
            }
        }
        assertNone("file, DataStore or Keystore names that mention a decoy", findings)
    }

    // --- the phrase stays where it belongs ---

    /** Where a phrase may be turned into one piece of text or a list of words. Anything new here needs a review. */
    private val phraseAllowed = listOf("core/crypto/", "core/data/", "feature/onboarding/", "feature/backup/", "feature/settings/src/main/java/app/gallium/wallet/feature/settings/Decoy")

    @Test
    fun theRecoveryPhraseIsOnlyReadInTheModulesThatNeedIt() {
        val readers = code.filter { Regex("""\.reveal\(\)|\.words\b""").containsMatchIn(it.text) }
            .filter { file -> phraseAllowed.none { file.path.startsWith(it) } }
        assertNone("reads the phrase outside the reviewed modules", readers.map { Finding(it.path, "uses SeedPhrase.words / reveal()") })
    }

    @Test
    fun revealIsOnlyCalledByKeyAndStorageCode() {
        val callers = code.filter { ".reveal()" in it.text }.filter { !it.path.startsWith("core/crypto/") && !it.path.startsWith("core/data/") }
        assertNone("SeedPhrase.reveal() outside core:crypto and core:data", callers.map { Finding(it.path, "calls reveal()") })
    }

    @Test
    fun networkCodeNeverTouchesThePhrase() {
        val files = code.filter { it.path.startsWith("core/chain/") || it.path.startsWith("core/scan/") }
        assertNone(
            "the chain and scanner modules must not handle the phrase",
            files.filter { "SeedPhrase" in it.text }.map { Finding(it.path, "mentions SeedPhrase") },
        )
    }

    @Test
    fun theRecoveryPhraseIsNeverPutOnTheClipboardByThePhraseScreens() {
        val files = code.filter { it.path.startsWith("feature/onboarding/") || it.path.startsWith("feature/backup/") || it.path.startsWith("feature/lock/") }
        assertNone(
            "copying to the clipboard on a screen that handles the phrase",
            files.flatMap { Rules.hits(it, Regex("""setPrimaryClip|ClipData\.newPlainText"""), "clipboard write") },
        )
    }

    // --- FLAG_SECURE on every screen that shows the phrase or takes a PIN ---

    @Test
    fun screensWithThePhraseOrAPinBlockScreenshots() {
        val onboarding = repo.file("feature/onboarding/src/main/java/app/gallium/wallet/feature/onboarding/OnboardingScreen.kt").text
        val protectedSteps = listOf("ShowPhrase", "Verify", "Import", "CreatePin", "ConfirmPin")
        val missing = protectedSteps.filter { !Regex("""is OnboardingStep\.$it\s*->\s*SecureWindow""").containsMatchIn(onboarding) }
        assertNone("onboarding steps without SecureWindow", missing.map { Finding("OnboardingScreen.kt", "$it is not wrapped in SecureWindow") })

        val backup = repo.file("feature/backup/src/main/java/app/gallium/wallet/feature/backup/BackupCheckScreen.kt").text
        assertTrue("the backup quiz shows words of the phrase", Regex("""is BackupStep\.Question\s*->\s*SecureWindow""").containsMatchIn(backup))

        for (path in listOf(
            "core/ui/src/main/java/app/gallium/wallet/core/ui/pin/PinApproval.kt",
            "feature/lock/src/main/java/app/gallium/wallet/feature/lock/LockScreen.kt",
            "feature/settings/src/main/java/app/gallium/wallet/feature/settings/SecurityScreen.kt",
        )) {
            assertTrue("$path takes a PIN and must use SecureWindow", "SecureWindow" in repo.file(path).text)
        }
    }

    @Test
    fun secureWindowReallySetsTheFlag() {
        val text = repo.file("core/ui/src/main/java/app/gallium/wallet/core/ui/SecureWindow.kt").text
        assertTrue("FLAG_SECURE" in text && "addFlags" in text && "clearFlags" in text)
    }

    // --- the manifest: what other apps can reach, and what the app may do ---

    private fun components(manifest: Repo.SourceFile): List<Element> {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(manifest.text.byteInputStream())
        val app = doc.getElementsByTagName("application").item(0) as? Element ?: return emptyList()
        return listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { tag ->
            val nodes = app.getElementsByTagName(tag)
            (0 until nodes.length).map { nodes.item(it) as Element }
        }
    }

    private val android = "http://schemas.android.com/apk/res/android"

    @Test
    fun theBalanceWidgetStaysOffTheLockScreen() {
        // A widget on the lock screen would show the balance to anyone holding the locked phone.
        val info = repo.file("app/src/main/res/xml/balance_widget_info.xml").text
        val category = Regex("""android:widgetCategory="([^"]*)"""").find(info)?.groupValues?.get(1)
        assertEquals("the widget may only be placed on the home screen", "home_screen", category)
    }

    /** A service only the system can bind: the NFC service (BIND_NFC_SERVICE) has to be exported for "Tap to receive" to work. */
    private fun systemOnly(e: Element) = e.getAttributeNS(android, "permission") == "android.permission.BIND_NFC_SERVICE"

    private fun reachable(e: Element): Boolean {
        val flag = e.getAttributeNS(android, "exported")
        return (flag == "true" || (flag.isEmpty() && e.getElementsByTagName("intent-filter").length > 0)) && !systemOnly(e)
    }

    @Test
    fun onlyTheMainActivityCanBeStartedByOtherApps() {
        assertEquals(
            "exactly one entry point: the launcher activity (it also opens ethereum: payment links)",
            listOf(".MainActivity"),
            repo.manifests().flatMap { manifest -> components(manifest).filter(::reachable).map { it.getAttributeNS(android, "name") } },
        )
    }

    @Test
    fun theNfcServiceIsProtectedAndTheOnlyOneOfItsKind() {
        // HCE needs an exported service. It is safe only because just the system may bind it, and it serves a payment link
        // (public address and amount) only while the Receive screen is open (NfcPayload).
        val services = repo.manifests().flatMap { manifest ->
            components(manifest).filter { it.getAttributeNS(android, "exported") == "true" && it.tagName == "service" }
                .map { it.getAttributeNS(android, "name") to it.getAttributeNS(android, "permission") }
        }
        assertEquals(listOf(".NdefTagService" to "android.permission.BIND_NFC_SERVICE"), services)
    }

    private fun element(e: Element) = "${e.tagName} ${e.getAttributeNS(android, "name")}"

    @Test
    fun theAppDeclaresOnlyThePermissionsItNeeds() {
        val allowed = mapOf(
            "android.permission.INTERNET" to "talk to the Arc node and the explorer",
            "android.permission.CAMERA" to "scan QR codes (core:scan)",
            "android.permission.NFC" to "tap to receive: show a payment link to a phone held against this one (core:nfc); a normal permission, no prompt",
            "android.permission.HIDE_OVERLAY_WINDOWS" to "hide other apps' overlays over the wallet (tapjacking); a normal permission, no prompt",
            "android.permission.POST_NOTIFICATIONS" to "incoming money and suspicious activity alerts (only if switched on in Settings) and reminders for payments the person scheduled",
        )
        val declared = repo.manifests().flatMap { manifest ->
            val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(manifest.text.byteInputStream())
            val nodes = doc.getElementsByTagName("uses-permission")
            (0 until nodes.length).map { manifest.path to (nodes.item(it) as Element).getAttributeNS(android, "name") }
        }
        assertNone(
            "a new permission needs a reason (add it to the allowlist with one)",
            declared.filter { it.second !in allowed }.map { Finding(it.first, "${it.second} is not on the allowlist") },
        )
        assertTrue(declared.map { it.second }.containsAll(listOf("android.permission.INTERNET", "android.permission.CAMERA")))
    }

    @Test
    fun theApplicationOptsOutOfBackupsAndCleartextAndDebugging() {
        val app = repo.manifests().first { it.path == "app/src/main/AndroidManifest.xml" }
        val node = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(app.text.byteInputStream()).getElementsByTagName("application").item(0) as Element
        assertEquals("the encrypted seed must not be copied to cloud backups", "false", node.getAttributeNS(android, "allowBackup"))
        assertTrue("data extraction rules are declared", node.getAttributeNS(android, "dataExtractionRules").isNotEmpty())
        assertTrue(node.getAttributeNS(android, "usesCleartextTraffic") != "true")
        assertTrue(node.getAttributeNS(android, "debuggable") != "true")
        for (manifest in repo.manifests()) {
            assertTrue("${manifest.path} allows cleartext", "usesCleartextTraffic=\"true\"" !in manifest.text)
            assertTrue("${manifest.path} is debuggable", "debuggable=\"true\"" !in manifest.text)
        }
    }

    @Test
    fun cleartextIsAllowedOnlyForTheEmulatorHostAndOnlyInDebugBuilds() {
        for (file in repo.production("xml")) {
            assertTrue("${file.path} permits cleartext in release builds", "cleartextTrafficPermitted=\"true\"" !in file.text)
        }
        val domain = Regex("""<domain[^>]*>([^<]+)</domain>""")
        for (file in repo.debugOnly("xml")) {
            assertTrue("${file.path} sets a base config", "base-config" !in file.text)
            val domains = domain.findAll(file.text).map { it.groupValues[1].trim() }.toList()
            assertTrue("${file.path} opens cleartext to $domains", domains.all { it == "10.0.2.2" })
        }
    }

    @Test
    fun backupAndTransferRulesExcludeEverything() {
        val rules = repo.production("xml").filter { it.path.endsWith("data_extraction_rules.xml") }
        assertTrue("data_extraction_rules.xml is missing", rules.isNotEmpty())
        for (file in rules) {
            assertTrue("${file.path} must exclude the app's data from cloud backup and device transfer", file.text.count { it == '<' } > 0 && "exclude" in file.text)
        }
    }

    // --- network ---

    @Test
    fun everyAddressTheAppConnectsToIsEncrypted() {
        val files = repo.production("kt", "java", "xml")
        assertNone("plain http:// or ws:// URL", files.flatMap { Rules.hits(it, Rules.CLEARTEXT_URL, "cleartext URL") })
    }

    // --- secrets ---

    @Test
    fun noCredentialsAreCommitted() {
        val files = repo.production("kt", "java", "xml", "properties") + repo.buildFiles()
        val findings = files.flatMap { file ->
            Rules.SECRETS.flatMap { (name, pattern) -> Rules.hits(file, pattern, "looks like $name") }
        }
        assertNone("secrets in the repository", findings)
    }

    // --- dependencies ---

    @Test
    fun noAnalyticsAdsOrTrackingLibraries() {
        val findings = repo.buildFiles().flatMap { file ->
            file.lines.mapIndexedNotNull { i, line ->
                val hit = Rules.TRACKERS.firstOrNull { it in line.lowercase() }
                if (hit != null && !Rules.isComment(line) && !line.trim().startsWith("#")) Finding("${file.path}:${i + 1}", "mentions '$hit'") else null
            }
        }
        assertNone("tracking or crash-reporting libraries (none are used)", findings)
    }

    /** Every library in the version catalog, each looked at once. A new line here is a decision, so it shows up in review. */
    private val reviewedLibraries = setOf(
        // AndroidX and Jetpack
        "androidx.core:core-ktx", "androidx.activity:activity-compose", "androidx.navigation:navigation-compose",
        "androidx.lifecycle:lifecycle-runtime-compose", "androidx.lifecycle:lifecycle-process", "androidx.lifecycle:lifecycle-viewmodel-compose",
        "androidx.biometric:biometric", "androidx.fragment:fragment-ktx", "androidx.datastore:datastore-preferences",
        "androidx.camera:camera-camera2", "androidx.camera:camera-lifecycle", "androidx.camera:camera-view",
        "androidx.compose:compose-bom", "androidx.compose.ui:ui", "androidx.compose.ui:ui-tooling", "androidx.compose.ui:ui-tooling-preview",
        "androidx.compose.material3:material3", "com.google.android.material:material", "androidx.hilt:hilt-lifecycle-viewmodel-compose",
        // background work for the optional incoming-money alerts: reads balances, holds no keys
        "androidx.work:work-runtime-ktx",
        // the home-screen widget: draws the balance text the app hands it, holds no keys. It adds its own
        // non-exported helper components, plus a RemoteViews service only the system may bind (BIND_REMOTEVIEWS)
        "androidx.glance:glance-appwidget", "androidx.glance:glance-material3",
        // injection, coroutines, JSON, HTTP, QR
        "com.google.dagger:hilt-android", "com.google.dagger:hilt-android-compiler", "org.jetbrains.kotlinx:kotlinx-coroutines-core",
        "org.jetbrains.kotlinx:kotlinx-serialization-json", "com.squareup.okhttp3:okhttp", "com.google.zxing:core",
        // keys and signing: changing this one needs a talk first (CLAUDE.md)
        "com.trustwallet:wallet-core",
        // the PIN vault (duress-vault, a local AAR in core/data/libs) calls its native library through JNA; JNA itself
        // only loads and calls native code, it has no network or storage of its own
        "net.java.dev.jna:jna",
        // payment notes: secp256k1 ECDH and public-key recovery inside core:crypto only (Android's providers lack the curve)
        "org.bouncycastle:bcprov-jdk18on",
        // cloud backup: only asks Google for a short-lived token with the drive.appdata scope; it never sees the phrase
        // (the encrypted file goes to Drive over our own OkHttp calls)
        "com.google.android.gms:play-services-auth",
        // version constraints only: newer, fixed releases of transitive dependencies (no new code path of ours)
        "com.google.guava:guava", "com.google.protobuf:protobuf-javalite",
        // tests only
        "junit:junit", "org.jetbrains.kotlinx:kotlinx-coroutines-test", "com.squareup.okhttp3:mockwebserver3",
        "androidx.test:runner", "androidx.test.ext:junit", "androidx.compose.ui:ui-test-junit4", "androidx.compose.ui:ui-test-manifest",
        "org.robolectric:robolectric", "io.github.takahirom.roborazzi:roborazzi", "io.github.takahirom.roborazzi:roborazzi-compose",
        "io.github.takahirom.roborazzi:roborazzi-junit-rule",
    )

    @Test
    fun everyLibraryHasBeenReviewed() {
        val catalog = repo.file("gradle/libs.versions.toml").text
        val libraries = Regex("""module\s*=\s*"([^"]+)"""").findAll(catalog.substringAfter("[libraries]").substringBefore("[plugins]")).map { it.groupValues[1] }.toSet()
        assertTrue("found only ${libraries.size} libraries", libraries.size > 30)
        val unreviewed = libraries - reviewedLibraries
        assertNone(
            "a new dependency: check what it does with keys, signing, the network and user data, then add it to reviewedLibraries",
            unreviewed.map { Finding("gradle/libs.versions.toml", it) },
        )
    }

    @Test
    fun signingPasswordsComeFromTheDevelopersMachineNotTheRepository() {
        val build = repo.file("app/build.gradle.kts").text
        assertTrue("release signing must read gradle properties", "providers.gradleProperty(\"gallium.keystore.password\")" in build)
        assertTrue("a keystore must never be committed", repo.production("jks", "keystore", "p12").isEmpty())
    }
}
