package app.gallium.wallet.feature.lock

import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.screenshot.captureThemes
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class LockScreenshotTest {

    private fun lock(name: String, state: LockUiState) = captureThemes("lock_$name") {
        LockContent(state = state, onDigit = {}, onBackspace = {}, onBiometrics = {})
    }

    @Test fun enterPin() = lock("enter", LockUiState(entered = 2, biometricsEnabled = true))

    @Test fun wrongPin() = lock("wrong", LockUiState(message = LockMessage.WrongPin(freeAttemptsLeft = 2)))

    @Test fun waitAfterTooManyTries() = lock("wait", LockUiState(message = LockMessage.Wait(seconds = 30)))

    @Test fun unreadableWallet() = lock("unreadable", LockUiState(message = LockMessage.Unreadable))
}
