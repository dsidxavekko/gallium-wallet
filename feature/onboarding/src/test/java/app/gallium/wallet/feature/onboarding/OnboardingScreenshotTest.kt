package app.gallium.wallet.feature.onboarding

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.screenshot.captureThemes
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Uses the public BIP-39 test vector phrase, never a real one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class OnboardingScreenshotTest {

    private val testPhrase = "legal winner thank year wave sausage worth useful legal winner thank yellow"

    @Test fun welcome() = captureThemes("onboarding_welcome") { WelcomeStep(onCreate = {}, onImport = {}, onRestore = {}) }

    @Test
    fun oldWallet() = captureThemes("onboarding_old_wallet") {
        OldWalletStep(EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25"), onImport = {}, onRestore = {}, onCreate = {})
    }

    @Test fun restoreIntro() = captureThemes("onboarding_restore_intro") { RestoreIntroStep(onContinue = {}) }

    @Test fun restorePasswordWrong() = captureThemes("onboarding_restore_password") { RestorePasswordStep(wrong = true, onSubmit = {}) }

    @Test fun restoreFailed() = captureThemes("onboarding_restore_failed") { RestoreFailedStep(RestoreFailure.NoBackup, onBack = {}) }

    @Test fun phrase() = captureThemes("onboarding_phrase") { PhraseStep(words = testPhrase.split(" "), retry = false, onDone = {}) }

    @Test
    fun createPin() = captureThemes("onboarding_pin") {
        PinStep(
            title = "Create a PIN",
            body = "6 digits. You'll use it to open your wallet and approve payments.",
            entered = 3,
            error = null,
            onDigit = {},
            onBackspace = {},
        )
    }

    @Test
    fun import() = captureThemes("onboarding_import") {
        val entry = PhraseEntry.empty().paste("legal winner thank year wave sausag").select(5)
        ImportStep(
            step = OnboardingStep.Import(entry, listOf("sausage"), invalid = emptySet(), badChecksum = false),
            actions = ImportActions({}, {}, {}, {}, {}, {}, {}, {}),
        )
    }

    @Test
    fun confirmImport() = captureThemes("onboarding_confirm_import") {
        ConfirmImportStep(EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25"), onImport = {}, onEdit = {})
    }
}
