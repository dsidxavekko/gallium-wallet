package app.gallium.wallet.feature.receive

import androidx.compose.material3.SnackbarHostState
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
class ReceiveScreenshotTest {

    @Test
    fun receive() {
        val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
        captureThemes("receive") {
            ReceiveContent(
                state = ReceiveUiState("Arc Testnet", address, QrMatrix.encode(address.checksummed)),
                snackbar = SnackbarHostState(),
                onBack = {},
                onCopy = {},
                onShare = {},
            )
        }
    }
}
