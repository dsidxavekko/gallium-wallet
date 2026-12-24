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
        val everything = repo.everything()
        assertTrue("only ${everything.size} files found", everything.size > 800)
        assertTrue(everything.any { it.path.startsWith("scripts/") } && everything.any { it.path.startsWith("site/") })
    }

    @Test
    fun theScanCoversEverySourceSetAndScriptThatCanShip() {
        listOf("app/src/main/java/A.kt", "app/src/release/java/A.kt", "core/data/src/play/res/values/a.xml", "src/main/A.kt")
            .forEach { assertTrue("ships: $it", Rules.isShippedSource(it)) }
        listOf("app/src/test/java/A.kt", "app/src/androidTest/java/A.kt", "app/src/testRelease/A.kt", "app/src/debug/AndroidManifest.xml", "site/index.html")
            .forEach { assertTrue("never ships: $it", !Rules.isShippedSource(it)) }
        listOf("build.gradle.kts", "build.gradle", "extra.gradle").forEach { assertTrue("a build script: $it", Rules.isBuildScript(it)) }
        assertTrue(!Rules.isBuildScript("gradle.properties"))
        assertTrue(Rules.FILE_DEPENDENCY.containsMatchIn("implementation(files('libs/x.jar'))"))
        assertTrue(Rules.hasFileTreeDependency("dependencies {\n    implementation(fileTree(\"libs\") { include(\"*.jar\") })\n}"))
        assertTrue(Rules.hasFileTreeDependency("dependencies {\n    implementation fileTree(dir: 'libs', include: ['*.aar'])\n}"))
        assertTrue(!Rules.hasFileTreeDependency("val pins = fileTree(libs)\ndependencies {\n    implementation(libs.okhttp)\n}"))
    }

    @Test
    fun theRulesRecognizeWhatTheyAreMeantToCatch() {
        fun bad(pattern: Regex, line: String) = assertTrue("should catch: $line", pattern.containsMatchIn(line))
        fun fine(pattern: Regex, line: String) = assertTrue("should allow: $line", !pattern.containsMatchIn(line))
        listOf("Log.d(\"x\", seed)", "println(phrase)", "e.printStackTrace()", "Timber.d(x)", "import android.util.Log").forEach { bad(Rules.LOGGING, it) }
        fine(Rules.LOGGING, "val dialog = Dialog(this)")
        listOf("val x: Double = 1.0", "amount.toDouble()", "val y = 1.5f", "Float", "val xs = FloatArray(1)", "DoubleArray(2)").forEach { bad(Rules.FLOATING_POINT, it) }
        fine(Rules.FLOATING_POINT, "val units = BigInteger.ONE")
        fine(Rules.FLOATING_POINT, "FloatingActionButton(onClick = {})")
        listOf("clipboard.setPrimaryClip(clip)", "ClipData.newPlainText(label, words)", "LocalClipboardManager.current.setText(x)", "scope.launch { clipboard.setClipEntry(entry) }").forEach { bad(Rules.CLIPBOARD_WRITE, it) }
        fine(Rules.CLIPBOARD_WRITE, "clipboard.clearPrimaryClip()")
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
        // The features that move or show money: their view models and helpers (not the Compose UI, where dp, alpha and
        // animation progress are floats by nature).
        val moneyFeatures = listOf("feature/send/", "feature/swap/", "feature/split/", "feature/receive/", "feature/history/", "feature/home/", "feature/permissions/")
        val files = code.filter { file ->
            moneyModules.any { file.path.startsWith(it) } || file.path.endsWith("/PaymentQr.kt") || file.path.endsWith("/PaymentLink.kt") ||
                (moneyFeatures.any { file.path.startsWith(it) } && "@Composable" !in file.text)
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
    private val phraseAllowed = listOf("core/crypto/", "core/data/", "feature/onboarding/", "feature/backup/", "feature/settings/src/main/java/app/gallium/wallet/feature/settings/Decoy", "feature/settings/src/main/java/app/gallium/wallet/feature/settings/RecoveryPhrase")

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

    /**
     * A screen file that handles the phrase, a PIN or a backup password: it blocks screenshots, reads the phrase,
     * lives where the phrase may be read, or draws the PIN pad. Derived from the code, so a new phrase screen is
     * covered without being listed here.
     */
    private fun handlesSecrets(file: Repo.SourceFile): Boolean =
        file.path.startsWith("feature/") && (
            "SecureWindow" in file.text || "PinPad(" in file.text || Regex("""\.words\b|\.reveal\(\)|SeedPhrase""").containsMatchIn(file.text) ||
                phraseAllowed.filter { it.startsWith("feature/") }.any { file.path.startsWith(it) } || file.path.startsWith("feature/lock/")
            )

    @Test
    fun theRecoveryPhraseIsNeverPutOnTheClipboardByThePhraseScreens() {
        val files = code.filter(::handlesSecrets)
        assertTrue("found only ${files.size} files that handle the phrase or a PIN", files.size >= 10)
        assertTrue(files.any { it.path.endsWith("/DecoyScreen.kt") })
        // Such a screen may copy an address (the decoy wallet's own, for example), nothing else: the copied value has to
        // be an EvmAddress's checksummed text, on the same line.
        val findings = files.flatMap { file ->
            file.lines.mapIndexedNotNull { index, line ->
                if (!Rules.isComment(line) && Rules.CLIPBOARD_WRITE.containsMatchIn(line) && !Regex("""ClipData\.newPlainText\(.*,\s*[\w.]+\.checksummed\)""").containsMatchIn(line)) {
                    Finding("${file.path}:${index + 1}", "clipboard write of something other than an address: ${line.trim().take(100)}")
                } else {
                    null
                }
            }
        }
        assertNone("copying to the clipboard on a screen that handles the phrase", findings)
    }

    // --- FLAG_SECURE on every screen that shows the phrase or takes a PIN ---

    /** Camel-case words in a step name that mean the step shows the phrase or takes a PIN or a password. */
    private val secretWords = setOf("phrase", "pin", "password", "passphrase", "verify", "import", "question", "quiz", "seed", "words", "mnemonic", "recovery", "reveal")

    /** Steps whose name sounds secret but that show nothing secret. Each needs a reason. */
    private val notSecretSteps = emptyMap<String, String>()

    /** Composables that block screenshots themselves (asserted below). */
    private val secureComposables = setOf("SecureWindow", "PinApproval")

    @Test
    fun screensWithThePhraseOrAPinBlockScreenshots() {
        val branch = Regex("""(?:\bis\s+)?\b(\w+Step)\.(\w+)\s*->\s*(\{|[A-Za-z_]\w*)""")
        val checked = mutableListOf<String>()
        val findings = code.filter { it.path.startsWith("feature/") && "@Composable" in it.text }.flatMap { file ->
            branch.findAll(file.text).mapNotNull { match ->
                val (type, step, body) = match.destructured
                val name = "$type.$step"
                val words = step.split(Regex("""(?<=[a-z])(?=[A-Z])""")).map { it.lowercase() }
                if (words.none { it in secretWords } || name in notSecretSteps) return@mapNotNull null
                // Only branches that draw something: a call to a composable (capitalised) or a block.
                val rest = file.text.substring(match.range.last + 1).trimStart()
                val draws = body == "{" || body.first().isUpperCase()
                if (!draws) return@mapNotNull null
                checked += name
                val secure = if (body == "{") secureComposables.any { rest.startsWith(it) } else body in secureComposables
                if (secure) null else Finding("${file.path}:${file.text.take(match.range.first).count { it == '\n' } + 1}", "$name is not wrapped in SecureWindow")
            }.toList()
        }
        assertNone("steps that show the phrase or take a PIN or password without SecureWindow", findings)
        // The derivation must keep seeing the known steps.
        val known = listOf(
            "OnboardingStep.ShowPhrase", "OnboardingStep.Verify", "OnboardingStep.Import", "OnboardingStep.CreatePin", "OnboardingStep.ConfirmPin",
            "OnboardingStep.RestorePassword", "BackupStep.Question", "CloudStep.Password", "DecoyStep.ShowPhrase", "DecoyStep.NewPin",
            "DecoyStep.ConfirmPin", "DecoyStep.CheckPin", "SecurityStep.NewPin", "SecurityStep.ConfirmNewPin", "SecurityStep.CurrentPin",
            "OnboardingStep.ConfirmImport", "PhraseStep.Words",
        )
        assertNone("the step scan no longer sees these steps", (known - checked.toSet()).map { Finding("SecuritySelfCheckTest", it) })

        // Every screen that draws the PIN pad or reads the phrase blocks screenshots somewhere in the same file.
        val pinOrPhrase = code.filter { file ->
            (file.path.startsWith("feature/") || file.path.startsWith("core/ui/")) && "@Composable" in file.text && !file.path.endsWith("/PinPad.kt") &&
                ("PinPad(" in file.text || Regex("""\.words\b|\.reveal\(\)""").containsMatchIn(file.text))
        }
        assertTrue(pinOrPhrase.size >= 5)
        // Step bodies kept in their own file: drawn only from a branch the step scan above has checked.
        val drawnInsideACheckedStep = mapOf(
            "feature/onboarding/src/main/java/app/gallium/wallet/feature/onboarding/ImportSteps.kt" to "only drawn by OnboardingStep.Import",
        )
        drawnInsideACheckedStep.values.forEach { step -> assertTrue(step, step.substringAfter("by ") in checked) }
        assertNone(
            "screens that draw the PIN pad or the phrase without SecureWindow",
            pinOrPhrase.filter { "SecureWindow" !in it.text && it.path !in drawnInsideACheckedStep }.map { Finding(it.path, "uses PinPad or the phrase words without SecureWindow") },
        )

        val approval = repo.file("core/ui/src/main/java/app/gallium/wallet/core/ui/pin/PinApproval.kt").text
        assertTrue("PinApproval takes a PIN and must be SecureWindow itself", Regex("""\)\s*=\s*SecureWindow\s*\{""").containsMatchIn(approval))
        assertTrue("the lock screen takes a PIN", "SecureWindow" in repo.file("feature/lock/src/main/java/app/gallium/wallet/feature/lock/LockScreen.kt").text)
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

    // --- the merged release manifest: what the libraries add ---

    private fun parse(manifest: Repo.SourceFile) =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(manifest.text.byteInputStream())

    /** Components other apps (or the system) can reach in the shipped app, with the permission that guards each. */
    private val reachableInTheRelease = mapOf(
        "app.gallium.wallet.MainActivity" to "",
        // HCE for "Tap to receive": only the system NFC service may bind it
        "app.gallium.wallet.core.nfc.NdefTagService" to "android.permission.BIND_NFC_SERVICE",
        // Glance (home-screen widget): only the launcher's RemoteViews host may bind it
        "androidx.glance.appwidget.GlanceRemoteViewsService" to "android.permission.BIND_REMOTEVIEWS",
        // WorkManager: only the system job scheduler may bind it
        "androidx.work.impl.background.systemjob.SystemJobService" to "android.permission.BIND_JOB_SERVICE",
        // WorkManager and ProfileInstaller diagnostics: only callers holding DUMP (adb shell, the system)
        "androidx.work.impl.diagnostics.DiagnosticsReceiver" to "android.permission.DUMP",
        "androidx.profileinstaller.ProfileInstallReceiver" to "android.permission.DUMP",
    )

    @Test
    fun theShippedManifestExposesOnlyReviewedComponents() {
        val manifest = repo.mergedManifest()
        val all = components(manifest)
        assertTrue("the merged manifest has only ${all.size} components", all.size > 5)
        val reachable = all.filter { e ->
            val flag = e.getAttributeNS(android, "exported")
            flag == "true" || (flag.isEmpty() && e.getElementsByTagName("intent-filter").length > 0)
        }.associate { it.getAttributeNS(android, "name") to it.getAttributeNS(android, "permission") }
        val unexpected = reachable.filter { (name, permission) -> reachableInTheRelease[name] != permission }
        assertNone(
            "an exported component in the release manifest (a library may have added it): review it, then add it with its permission",
            unexpected.map { (name, permission) -> Finding(manifest.path, "$name (permission: ${permission.ifEmpty { "none" }})") },
        )
        // A removal in the source manifest (tools:node="remove") that stops matching would quietly export it again.
        assertTrue(
            "RevocationBoundService must stay removed from the merged manifest",
            all.none { it.getAttributeNS(android, "name").endsWith("RevocationBoundService") },
        )
    }

    @Test
    fun theShippedManifestAsksOnlyForReviewedPermissions() {
        val allowed = setOf(
            "android.permission.INTERNET", "android.permission.CAMERA", "android.permission.NFC",
            "android.permission.HIDE_OVERLAY_WINDOWS", "android.permission.POST_NOTIFICATIONS",
            // androidx.biometric: the fingerprint prompt
            "android.permission.USE_BIOMETRIC", "android.permission.USE_FINGERPRINT",
            // WorkManager (alerts, widget refresh, scheduled-transfer reminders): normal permissions, no prompt
            "android.permission.WAKE_LOCK", "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.RECEIVE_BOOT_COMPLETED", "android.permission.FOREGROUND_SERVICE",
            // generated by AndroidX core for its non-exported dynamic receivers; signature-level, the app's own
            "app.gallium.wallet.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
        )
        val manifest = repo.mergedManifest()
        val doc = parse(manifest)
        val declared = listOf("uses-permission", "uses-permission-sdk-23").flatMap { tag ->
            val nodes = doc.getElementsByTagName(tag)
            (0 until nodes.length).map { (nodes.item(it) as Element).getAttributeNS(android, "name") }
        }
        assertTrue(declared.contains("android.permission.INTERNET"))
        assertNone(
            "a permission in the release manifest that nobody reviewed (a library may have added it)",
            declared.filter { it !in allowed }.map { Finding(manifest.path, it) },
        )
        val app = doc.getElementsByTagName("application").item(0) as Element
        assertEquals("false", app.getAttributeNS(android, "allowBackup"))
        assertTrue(app.getAttributeNS(android, "usesCleartextTraffic") != "true")
        assertTrue(app.getAttributeNS(android, "debuggable") != "true")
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
        // Build scripts and properties too: a server address or a repository could come in from there.
        val files = repo.production("kt", "java", "xml") + repo.buildFiles() +
            repo.everything().filter { it.path.endsWith(".properties") || it.path.endsWith(".pro") }
        assertNone("plain http:// or ws:// URL", files.flatMap { Rules.hits(it, Rules.CLEARTEXT_URL, "cleartext URL") })
    }

    // --- secrets ---

    private fun isTestSource(path: String) = "/src/test/" in "/$path" || "/src/androidTest/" in "/$path"

    @Test
    fun noCredentialsAreCommitted() {
        // The whole repository, not only the app: scripts, the site, README and workflows are where a token gets pasted.
        // Test sources carry published BIP-39 phrases and signing vectors on purpose, so only those two rules skip them.
        val findings = repo.everything().flatMap { file ->
            Rules.SECRETS.filter { (name, _) -> !(isTestSource(file.path) && name in Rules.VECTOR_RULES) }
                .flatMap { (name, pattern) -> Rules.hits(file, pattern, "looks like $name") }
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
        // What really ships, transitive dependencies included.
        val shipped = repo.runtimeDependencies()
        assertNone(
            "a tracking or crash-reporting library in the release runtime classpath",
            shipped.mapNotNull { module -> Rules.TRACKERS.firstOrNull { it in module.lowercase() }?.let { Finding("release runtime classpath", "$module ('$it')") } },
        )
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

    /** Gradle plugins run code during the build and see every source file, so they are reviewed like libraries. */
    private val reviewedPlugins = setOf(
        "com.android.application", "com.android.library", "org.jetbrains.kotlin.plugin.compose", "org.jetbrains.kotlin.plugin.serialization",
        "com.google.devtools.ksp", "com.google.dagger.hilt.android", "io.github.takahirom.roborazzi",
    )

    /**
     * Archives committed to the repository and used as file dependencies (dependency verification does not cover them).
     * Each is pinned by a `<file>.sha256` next to it, checked here and by core:data's verifyLocalLibraries task.
     */
    private val reviewedLocalArchives = setOf(
        // duress-vault 0.1.0-alpha.10: the PIN vault of both wallets (native code through JNA). Release asset of
        // github.com/dsidxavekko/duress-vault, checked against its SHA256SUMS and `gh attestation verify`.
        "core/data/libs/duress-android-0.1.0-alpha.10.aar",
    )

    /**
     * Modules outside AndroidX that the release ships, transitive ones included (group:name). AndroidX is Google's
     * Jetpack and is allowed as a whole; anything else new needs a look first.
     */
    private val reviewedRuntimeModules = setOf(
        // play-services-auth and what it pulls in: the Google sign-in token for the Drive backup
        "com.google.android.gms:play-services-auth", "com.google.android.gms:play-services-auth-api-phone",
        "com.google.android.gms:play-services-auth-base", "com.google.android.gms:play-services-base",
        "com.google.android.gms:play-services-basement", "com.google.android.gms:play-services-fido",
        "com.google.android.gms:play-services-tasks", "org.jetbrains.kotlinx:kotlinx-coroutines-play-services",
        "com.google.android.material:material",
        // Hilt and its annotations
        "com.google.dagger:dagger", "com.google.dagger:dagger-lint-aar", "com.google.dagger:hilt-android", "com.google.dagger:hilt-core",
        "javax.inject:javax.inject", "jakarta.inject:jakarta.inject-api",
        // annotations and Guava (pulled in by CameraX and Media3; version pinned in app/build.gradle.kts)
        "com.google.auto.value:auto-value-annotations", "com.google.code.findbugs:jsr305", "com.google.errorprone:error_prone_annotations",
        "com.google.guava:failureaccess", "com.google.guava:guava", "com.google.guava:listenablefuture", "com.google.j2objc:j2objc-annotations",
        "org.jetbrains:annotations", "org.jspecify:jspecify",
        // keys and signing
        "com.trustwallet:wallet-core", "com.trustwallet:wallet-core-proto", "com.google.protobuf:protobuf-javalite",
        "org.bouncycastle:bcprov-jdk18on", "net.java.dev.jna:jna",
        // network, QR, Kotlin
        "com.squareup.okhttp3:okhttp", "com.squareup.okhttp3:okhttp-android", "com.squareup.okio:okio", "com.squareup.okio:okio-jvm",
        "com.google.zxing:core",
        "org.jetbrains.kotlin:kotlin-bom", "org.jetbrains.kotlin:kotlin-stdlib",
        "org.jetbrains.kotlinx:atomicfu", "org.jetbrains.kotlinx:atomicfu-jvm",
        "org.jetbrains.kotlinx:kotlinx-coroutines-android", "org.jetbrains.kotlinx:kotlinx-coroutines-bom",
        "org.jetbrains.kotlinx:kotlinx-coroutines-core", "org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm",
        "org.jetbrains.kotlinx:kotlinx-serialization-bom", "org.jetbrains.kotlinx:kotlinx-serialization-core",
        "org.jetbrains.kotlinx:kotlinx-serialization-core-jvm", "org.jetbrains.kotlinx:kotlinx-serialization-json",
        "org.jetbrains.kotlinx:kotlinx-serialization-json-jvm",
    )

    @Test
    fun everyLibraryHasBeenReviewed() {
        val catalog = repo.file("gradle/libs.versions.toml").text
        val section = catalog.substringAfter("[libraries]").substringBefore("[plugins]")
        // Both TOML forms: module = "group:name" and group = "group", name = "name".
        val libraries = Regex("""module\s*=\s*"([^"]+)"""").findAll(section).map { it.groupValues[1] }.toSet() +
            Regex("""group\s*=\s*"([^"]+)"\s*,\s*name\s*=\s*"([^"]+)"""").findAll(section).map { "${it.groupValues[1]}:${it.groupValues[2]}" }
        assertTrue("found only ${libraries.size} libraries", libraries.size > 30)
        assertNone(
            "a new dependency: check what it does with keys, signing, the network and user data, then add it to reviewedLibraries",
            (libraries - reviewedLibraries).map { Finding("gradle/libs.versions.toml", it) },
        )

        val plugins = Regex("""\bid\s*=\s*"([^"]+)"""").findAll(catalog.substringAfter("[plugins]")).map { it.groupValues[1] }.toSet()
        assertTrue(plugins.size >= 5)
        assertNone("a new Gradle plugin: review it, then add it to reviewedPlugins", (plugins - reviewedPlugins).map { Finding("gradle/libs.versions.toml", it) })
    }

    @Test
    fun dependenciesComeOnlyFromTheCatalogOrPinnedArchives() {
        val scripts = repo.buildFiles().filter { Rules.isBuildScript(it.path) }
        // An inline "group:name:version" or a plugin id outside the catalog skips the review above.
        val inline = Regex("""\b(implementation|api|compileOnly|runtimeOnly|ksp|kapt|annotationProcessor|\w+Implementation|\w+Api|classpath)\s*\(\s*"[^"]*:[^"]*"""")
        val pluginById = Regex("""^\s*id\s*\(\s*"|^\s*kotlin\s*\(\s*"""")
        assertNone(
            "dependencies and plugins must come from gradle/libs.versions.toml",
            scripts.flatMap { Rules.hits(it, inline, "inline coordinate") + Rules.hits(it, pluginById, "plugin outside the catalog") },
        )
        // File dependencies: only reviewed archives, each pinned by its SHA-256.
        val used = scripts.flatMap { script ->
            val dir = script.path.substringBeforeLast('/', "")
            Rules.FILE_DEPENDENCY.findAll(script.text).map { java.io.File(if (dir.isEmpty()) it.groupValues[1] else "$dir/${it.groupValues[1]}").normalize().invariantSeparatorsPath }.toList()
        }.toSet()
        assertTrue("the duress-vault AAR is a file dependency", used.isNotEmpty())
        assertNone("a file dependency nobody reviewed", (used - reviewedLocalArchives).map { Finding("build scripts", it) })
        assertNone(
            "a fileTree dependency ships whatever is in the folder: name each reviewed archive with files(\"…\")",
            scripts.filter { Rules.hasFileTreeDependency(it.text) }.map { Finding(it.path, "fileTree in dependencies") },
        )
        // Every committed archive (except the Gradle wrapper, which setup-gradle validates) is reviewed and pinned.
        val archives = repo.allPaths().filter { (it.endsWith(".aar") || it.endsWith(".jar")) && it != "gradle/wrapper/gradle-wrapper.jar" }
        assertNone("a committed archive nobody reviewed", (archives.toSet() - reviewedLocalArchives).map { Finding(it, "not in reviewedLocalArchives") })
        for (path in reviewedLocalArchives) {
            val archive = java.io.File(repo.root, path)
            val pin = java.io.File(repo.root, "$path.sha256")
            assertTrue("$path.sha256 is missing", pin.isFile)
            val expected = pin.readText().trim().substringBefore(' ').lowercase()
            val actual = java.security.MessageDigest.getInstance("SHA-256").digest(archive.readBytes()).joinToString("") { "%02x".format(it) }
            assertEquals("$path does not match its pinned SHA-256", expected, actual)
        }
        val verifier = repo.file("core/data/build.gradle.kts").text
        assertTrue("core:data must check its archives before building", "verifyLocalLibraries" in verifier && Regex("""named\("preBuild"\)\s*\{\s*dependsOn\(verifyLocalLibraries\)""").containsMatchIn(verifier))
    }

    @Test
    fun everyModuleTheReleaseShipsHasBeenReviewed() {
        val shipped = repo.runtimeDependencies().map { it.substringBeforeLast(':') }.toSet()
        assertTrue("found only ${shipped.size} modules in the release runtime classpath", shipped.size > 50)
        val unreviewed = shipped.filter { !it.startsWith("androidx.") && it !in reviewedRuntimeModules }
        assertNone(
            "a module the release ships (maybe transitively) that nobody reviewed: look at what it does, then add it to reviewedRuntimeModules",
            unreviewed.map { Finding("release runtime classpath", it) },
        )
    }

    /** Public CA certificates kept as test fixtures (the server pins): certificates only, never a private key. */
    private fun isPublicTestCertificate(path: String): Boolean {
        if (!path.endsWith(".pem") || "/src/test/resources/" !in "/$path") return false
        val text = repo.file(path).text
        return "BEGIN CERTIFICATE" in text && "PRIVATE KEY" !in text && "BEGIN" !in text.replace("BEGIN CERTIFICATE", "")
    }

    @Test
    fun signingPasswordsComeFromTheDevelopersMachineNotTheRepository() {
        val build = repo.file("app/build.gradle.kts").text
        assertTrue("release signing must read gradle properties", "providers.gradleProperty(\"gallium.keystore.password\")" in build)
        val keyFiles = repo.allPaths().filter { path -> listOf(".jks", ".keystore", ".p12", ".pfx", ".pem", ".key").any { path.lowercase().endsWith(it) } }
            .filterNot(::isPublicTestCertificate)
        assertNone("a keystore or key file in the repository", keyFiles.map { Finding(it, "key material") })
    }

    // --- the release build keeps its protections ---

    @Test
    fun theReleaseBuildIsShrunkSignedAndChecked() {
        val build = repo.file("app/build.gradle.kts").text
        val release = Regex("""\n\s*release\s*\{(.*?)\n\s{8}\}""", RegexOption.DOT_MATCHES_ALL).find(build.substringAfter("buildTypes {"))?.groupValues?.get(1)
        checkNotNull(release) { "no release build type in app/build.gradle.kts" }
        assertTrue("release must be minified (R8)", Regex("""isMinifyEnabled\s*=\s*true""").containsMatchIn(release))
        assertTrue("release must shrink resources", Regex("""isShrinkResources\s*=\s*true""").containsMatchIn(release))
        assertTrue("release must use proguard-rules.pro", "\"proguard-rules.pro\"" in release)
        assertTrue("release must use the release signing config", Regex("""signingConfigs\.findByName\("release"\)\?\.let\s*\{\s*signingConfig\s*=\s*it""").containsMatchIn(release))
        assertTrue("release must never be debuggable", !Regex("""isDebuggable\s*=\s*true""").containsMatchIn(release))
        assertTrue("checkReleaseBuild must guard packaging", "checkReleaseBuild" in build && "\"packageRelease\"" in build && "\"packageReleaseBundle\"" in build)
        assertTrue("an unsigned release must be refused unless asked for", "gallium.unsignedRelease" in build && "GradleException" in build)

        val rules = repo.file("app/proguard-rules.pro").lines.map { it.trim() }.filter { !it.startsWith("#") }
        for (keep in listOf(
            "-keep class wallet.core.jni.** { *; }",
            "-keep class wallet.core.java.** { *; }",
            "-keep class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }",
            "-keep class com.sun.jna.** { *; }",
            "-keep class uniffi.duress_ffi.** { *; }",
            "-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }",
        )) {
            assertTrue("app/proguard-rules.pro lost: $keep", keep in rules)
        }
        assertTrue("no rule may switch R8 off", rules.none { it.startsWith("-dontobfuscate") || it.startsWith("-dontshrink") || it.startsWith("-dontoptimize") })
    }

    @Test
    fun theServerAddressCompiledIntoTheAppIsChecked() {
        val chain = repo.file("core/chain/build.gradle.kts").text
        assertTrue("core:chain must reject a non-https gallium.server", "startsWith(\"https://\")" in chain && "require(" in chain)
    }

    @Test
    fun unitTestsNeverTurnUnmockedAndroidCallsIntoDefaults() {
        // isReturnDefaultValues makes android.jar stubs return 0 / false / null, so a test can pass on a value no device gives.
        assertNone(
            "isReturnDefaultValues = true hides unmocked Android calls in tests",
            repo.buildFiles().flatMap { Rules.hits(it, Regex("""isReturnDefaultValues\s*=\s*true"""), "returnDefaultValues") },
        )
    }
}
