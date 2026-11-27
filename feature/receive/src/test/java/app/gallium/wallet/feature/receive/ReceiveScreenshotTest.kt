package app.gallium.wallet.feature.receive

import androidx.compose.material3.SnackbarHostState
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.qr.QrMatrix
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

    @Test
    fun tapPhones() {
        val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
        val request = buildRequest(app.gallium.wallet.core.chain.ArcNetwork.TESTNET, address, RequestEntry(Asset.USDC, "25"))!!
        captureThemes("receive_tap") {
            ReceiveContent(
                state = ReceiveUiState("Arc Testnet", address, QrMatrix.encode(address.checksummed), request = request, tap = true),
                snackbar = SnackbarHostState(),
                onBack = {},
                onCopy = {},
                onShare = {},
                nfc = app.gallium.wallet.core.nfc.NfcState.READY,
            )
        }
    }

    @Test
    fun tapPhonesWithNfcOff() {
        val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
        captureThemes("receive_tap_off") {
            ReceiveContent(
                state = ReceiveUiState("Arc Testnet", address, QrMatrix.encode(address.checksummed), tap = true),
                snackbar = SnackbarHostState(),
                onBack = {},
                onCopy = {},
                onShare = {},
                nfc = app.gallium.wallet.core.nfc.NfcState.OFF,
            )
        }
    }

    @Test
    fun requestAmount() {
        val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
        captureThemes("receive_amount") {
            ReceiveContent(
                state = ReceiveUiState(
                    "Arc Testnet", address, QrMatrix.encode(address.checksummed),
                    entry = RequestEntry(Asset.EURC, "12.5"),
                ),
                snackbar = SnackbarHostState(),
                onBack = {},
                onCopy = {},
                onShare = {},
            )
        }
    }

    @Test
    fun requestWithAmount() {
        val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
        val request = buildRequest(app.gallium.wallet.core.chain.ArcNetwork.TESTNET, address, RequestEntry(Asset.USDC, "25"))!!
        captureThemes("receive_request") {
            ReceiveContent(
                state = ReceiveUiState("Arc Testnet", address, QrMatrix.encode(address.checksummed), request = request),
                snackbar = SnackbarHostState(),
                onBack = {},
                onCopy = {},
                onShare = {},
            )
        }
    }
}
