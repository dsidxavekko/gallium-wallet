package app.gallium.wallet.feature.tutorial

import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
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
class TutorialScreenshotTest {

    private val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private fun usdc(text: String) = TokenAmount.parse(text, Usdc.NATIVE_DECIMALS)!!

    private fun tutorial(name: String, step: TutorialStep) = captureThemes("tutorial_$name") { TutorialScreen(step = step, onClose = {}) }

    @Test fun intro() = tutorial("intro", TutorialStep.Intro)

    @Test fun receive() = tutorial("receive", TutorialStep.Receive(address, usdc("0")))

    @Test fun receiveWithEnough() = tutorial("receive_enough", TutorialStep.Receive(address, usdc("12.4")))

    @Test fun received() = tutorial("received", TutorialStep.Received(usdc("10"), usdc("10")))

    @Test fun send() = tutorial("send", TutorialStep.Send(address, usdc("10"), ready = true))

    @Test fun sendNotEnough() = tutorial("send_not_enough", TutorialStep.Send(address, usdc("0.5"), ready = true))

    @Test fun finished() = tutorial("finished", TutorialStep.Finished)
}
