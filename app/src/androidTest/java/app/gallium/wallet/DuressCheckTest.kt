package app.gallium.wallet

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.gallium.wallet.core.data.PinCheck
import app.gallium.wallet.core.data.ProfilePaths
import dagger.hilt.android.EntryPointAccessors
import io.duress.check.ScenarioScreen
import io.duress.check.measureUnlockTiming
import io.duress.check.runPinScenario
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.duress_ffi.ProfileKind
import uniffi.duress_ffi.Vault
import uniffi.duress_ffi.VaultConfig

/**
 * The duress-vault integration check (io.duress.check from the duress-vault AAR), run through the app's own lock
 * screen: the PIN scenario (each PIN opens the right wallet, the decoy looks like the real one, after a panic the real
 * PIN is rejected like a wrong one, nothing outside the vault depends on the open wallet) and the unlock timing test.
 *
 * Needs an install with no wallet (a fresh emulator or `adb shell pm clear app.gallium.wallet`; the screen lock of the
 * device must be off). It creates a real wallet and a decoy through the app's own SeedVault, and adds a panic PIN
 * directly in the vault, because the app does not offer panic PINs yet: the check shows what a panic would leave
 * behind. The balance comes from Arc testnet, so the device needs the network. About 5 minutes.
 *
 * ```
 * ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
 * adb install -r app/build/outputs/apk/debug/gallium-wallet-<version>-debug.apk
 * adb install -r app/build/outputs/apk/androidTest/debug/gallium-wallet-<version>-debug-androidTest.apk
 * RUN_ID=$(date +%s)-$RANDOM; adb logcat -c
 * adb shell am instrument -w -e duressCheckRunId $RUN_ID -e class app.gallium.wallet.DuressCheckTest \
 *     app.gallium.wallet.test/androidx.test.runner.AndroidJUnitRunner
 * adb logcat -d -s DuressCheck:I > device.log
 * python3 <duress-vault>/tools/duress-check/duress_check.py --all --run-id $RUN_ID --device-report device.log .
 * ```
 *
 * Not `connectedDebugAndroidTest`: it uninstalls the app afterwards, for every user on the device.
 */
@RunWith(AndroidJUnit4::class)
class DuressCheckTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val hooks = EntryPointAccessors.fromApplication(context, DuressCheckHooks::class.java)
    private val runId: String? = InstrumentationRegistry.getArguments().getString("duressCheckRunId")
    private lateinit var vaultCopy: ByteArray

    @Before
    fun setUp() {
        assertFalse("Run this check on a fresh install (a throw-away user): a wallet exists", hooks.seedVault().hasWallet())
        val factory = hooks.walletFactory()
        val real = factory.generate()
        hooks.seedVault().save(real, factory.address(real), REAL.toCharArray())
        val decoy = factory.generate()
        val created = hooks.decoyWallet().createDecoy(decoy, factory.address(decoy), REAL.toCharArray(), DURESS.toCharArray())
        assertTrue("decoy not created: $created", created is PinCheck.Ok)
        addPanicPin()
        vaultCopy = vaultFile().readBytes()
        // AppLock was made before the wallet existed (with the app process), so it starts unlocked.
        hooks.appLock().lock()
        // Not ActivityScenario.launch: it waits for the main thread to go idle, but the splash screen stays up until
        // the first composition, which the test's frame clock only runs once the test waits on Compose (deadlock).
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor(lockScreen)
    }

    @After
    fun tearDown() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { resumedActivity()?.finish() }
    }

    private fun resumedActivity(): Activity? =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()

    @Test
    fun pinScenarioAndTiming() {
        val pins = runPinScenario(
            realPin = REAL,
            duressPin = DURESS,
            panicPin = PANIC,
            wrongPin = WRONG,
            unlock = { pin -> typeAndWait(pin, pin.length); describeScreen() },
            lock = ::lockFromHome,
            persistentState = ::appFiles,
            log = { Log.i(TAG, it) },
        )
        Log.i(TAG, pins.format())
        Log.i(TAG, pins.toReportLine(device = "android", runId = runId))
        assertTrue(pins.format(), pins.passed)
        // `-e skipTiming true`: the PIN scenario alone (about a minute instead of five).
        if (InstrumentationRegistry.getArguments().getString("skipTiming") == "true") return

        val timing = measureUnlockTiming(
            pins = linkedMapOf("real" to REAL, "duress" to DURESS, "panic" to PANIC, "wrong" to WRONG),
            reset = ::restoreTestVault,
            // From the last digit to the result on screen: the earlier digits are typed before the clock starts.
            prepare = { pin -> type(pin.dropLast(1)) },
            unlock = { pin -> typeAndWait(pin.takeLast(1), pin.length) },
            onSample = { label, index, total, ms -> Log.i(TAG, "sample ${index + 1}/$total $label ${"%.0f".format(ms)} ms") },
        )
        Log.i(TAG, timing.format())
        Log.i(TAG, timing.toReportLine(device = "android", runId = runId))

        assertTrue(timing.format(), timing.passed)
    }

    // --- Setup ---

    /** A panic PIN that opens the decoy and wipes the real wallet, added with the vault's own management calls. */
    private fun addPanicPin() {
        Vault.withFile(vaultFile().path, VaultConfig(deviceSecret = deviceSecret())).use { vault ->
            vault.openAdmin(REAL.encodeToByteArray()).use { admin ->
                val decoyId = admin.profiles().single { it.kind == ProfileKind.DECOY }.id
                admin.addPanic(PANIC.encodeToByteArray(), decoyId, emptyList())
                assertEquals(2, admin.profiles().size)
            }
        }
    }

    /**
     * The app's device secret (core:data's internal DeviceSecret), so the test opens the same vault as the app. The
     * vault already exists here (setUp saved the wallets), so the secret must be the one it was made with.
     */
    private fun deviceSecret(): ByteArray {
        val type = Class.forName("app.gallium.wallet.core.data.DeviceSecret")
        val get = type.getMethod("get", Context::class.java, Boolean::class.javaPrimitiveType)
        return get.invoke(type.getField("INSTANCE").get(null), context, true) as ByteArray
    }

    private fun vaultFile(): File = hooks.profilePaths().vaultFile()

    /** Back to the state right after setUp, on the lock screen: the timing test needs the real slot after a panic. */
    private fun restoreTestVault() {
        if (isOpen()) {
            hooks.appLock().lock()
            compose.waitUntil(TIMEOUT) { exists(lockScreen) && !exists(homeLockButton) }
        }
        vaultFile().writeBytes(vaultCopy)
        // The app's wrong-PIN counter: without this the wrong-PIN samples would run into its pauses.
        File(File(context.noBackupFilesDir, ProfilePaths.REAL_DIR), "attempts").delete()
    }

    // --- Driving the lock screen ---

    private fun type(digits: String) {
        for (digit in digits) {
            compose.onNode(hasText(digit.toString()) and hasClickAction()).performClick()
        }
    }

    /** Types [digits], the last of a [length]-digit PIN, and waits for the result: the wallet or a wrong-PIN message. */
    private fun typeAndWait(digits: String, length: Int) {
        check(length == PIN_LENGTH)
        type(digits)
        // Observe both outcomes in one semantics snapshot. Two queries add a second
        // Compose synchronization to the wrong-PIN path inside the timed interval.
        waitFor(homeLockButton or wrongPinMessage)
    }

    private fun lockFromHome() {
        compose.onNode(homeLockButton).performClick()
        compose.waitUntil(TIMEOUT) { exists(lockScreen) && !exists(homeLockButton) }
    }

    // --- Describing the screen ---

    private fun describeScreen(): ScenarioScreen {
        if (!isOpen()) {
            val message = compose.onAllNodes(wrongPinMessage, useUnmergedTree = true).fetchSemanticsNodes()
                .firstOrNull()?.texts()
                // "Wrong PIN. 4 tries left": the count follows the app's wrong-PIN counter, the same for every PIN.
                ?.replace(Regex("\\d+"), "#")
            return ScenarioScreen(wallet = null, layout = signatureOfRootWith(lockScreen), message = message)
        }
        settle()
        val layout = signatureOfRootWith(homeLockButton)
        useTheWallet()
        return ScenarioScreen(wallet = openAddress(), layout = layout)
    }

    /**
     * The same small action in every wallet that opens: Receive and back. The app remembers which actions were used,
     * so this is a write a person causes, not the unlock; the state checks then cover use as well as unlocking.
     */
    private fun useTheWallet() {
        compose.onNode(hasText("Receive") and hasClickAction()).performClick()
        compose.waitUntil(TIMEOUT) { !exists(homeLockButton) }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            (resumedActivity() as MainActivity).onBackPressedDispatcher.onBackPressed()
        }
        waitFor(homeLockButton)
        compose.waitForIdle()
    }

    /**
     * The open wallet's address, as the app holds it (Home shows no address).
     */
    private fun openAddress(): String = checkNotNull(hooks.seedVault().address()) { "no open wallet" }.checksummed

    /**
     * Waits (up to [SETTLE]) until nothing is loading, so both wallets are compared in the same state: the balance
     * comes from the network, and a wallet caught mid-load would differ from one that has loaded.
     */
    private fun settle() {
        runCatching {
            compose.waitUntil(SETTLE) { !exists(spinner) && !exists(skeleton) }
        }
    }

    /**
     * The shape of the window that holds [matcher]: every node's role, test tag and actions, and which nodes carry
     * text, but no text itself (that is profile data).
     */
    private fun signatureOfRootWith(matcher: SemanticsMatcher): String {
        var node = compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().first()
        while (true) node = node.parent ?: break
        return StringBuilder().also { node.describeInto(it) }.toString()
    }

    private fun SemanticsNode.describeInto(out: StringBuilder) {
        val c = config
        out.append('(')
        c.getOrNull(SemanticsProperties.Role)?.let { out.append(it) }
        c.getOrNull(SemanticsProperties.TestTag)?.let { out.append('#').append(it) }
        if (c.getOrNull(SemanticsProperties.Text) != null) out.append('T')
        if (c.getOrNull(SemanticsProperties.ContentDescription) != null) out.append('D')
        if (c.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null) out.append('P')
        c.forEach { (key, _) -> if (key.name.startsWith("On") || key.name.startsWith("Scroll")) out.append(':').append(key.name) }
        children.forEach { it.describeInto(out) }
        out.append(')')
    }

    /** Names and sizes of the app's files outside the vault and the caches. */
    private fun appFiles(): Map<String, String> {
        val base = context.dataDir
        return listOf("files", "no_backup", "shared_prefs", "databases")
            .map { File(base, it) }
            .flatMap { dir -> dir.walkTopDown().filter(File::isFile).toList() }
            // Written once by androidx.profileinstaller a few seconds after the first start, whatever is open.
            .filterNot { it.name == "profileInstalled" }
            .associate { it.relativeTo(base).path to it.length().toString() }
            .toSortedMap()
    }

    // --- Helpers ---

    /**
     * A wallet is open: Home's controls are reachable. While locked the app clears the semantics of everything under
     * the lock (they stay in the unmerged tree), so this turns true the moment the PIN is accepted, before the lock
     * screen has faded out.
     */
    private fun isOpen(): Boolean = exists(homeLockButton)

    /** In the merged tree, as accessibility services see it. */
    private fun exists(matcher: SemanticsMatcher): Boolean =
        compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(matcher: SemanticsMatcher) = compose.waitUntil(TIMEOUT) { exists(matcher) }

    private fun SemanticsNode.texts(): String =
        config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()

    private companion object {
        const val TAG = "DuressCheck"
        const val PIN_LENGTH = 6
        // Not weak by the app's rules (no runs, repeats or dates), all different.
        const val REAL = "482915"
        const val DURESS = "135791"
        const val PANIC = "739164"
        const val WRONG = "958372"
        const val TIMEOUT = 20_000L
        const val SETTLE = 15_000L

        val lockScreen = hasText("Enter your PIN")
        val homeLockButton = hasContentDescription("Lock wallet")
        val wrongPinMessage = hasText("Wrong PIN", substring = true)
        val skeleton = hasContentDescription("Loading")
        val spinner = SemanticsMatcher("spinner") {
            it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) == ProgressBarRangeInfo.Indeterminate
        }
    }
}
