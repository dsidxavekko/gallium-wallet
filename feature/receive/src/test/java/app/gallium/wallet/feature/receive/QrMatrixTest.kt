package app.gallium.wallet.feature.receive

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class QrMatrixTest {

    private val address = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"

    /** Renders the matrix like the screen does and reads it back with a real QR decoder. */
    @Test
    fun encodedAddressDecodesBackExactly() {
        val qr = QrMatrix.encode(address)
        val scale = 4
        val side = qr.size * scale
        val pixels = IntArray(side * side) { i ->
            if (qr.isDark((i % side) / scale, (i / side) / scale)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels)))
        assertEquals(address, QRCodeReader().decode(bitmap).text)
    }

    @Test
    fun hasQuietZone() {
        val qr = QrMatrix.encode(address)
        for (i in 0 until qr.size) {
            for (edge in 0 until 4) {
                assertFalse(qr.isDark(i, edge))
                assertFalse(qr.isDark(edge, i))
                assertFalse(qr.isDark(i, qr.size - 1 - edge))
                assertFalse(qr.isDark(qr.size - 1 - edge, i))
            }
        }
    }
}
