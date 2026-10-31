package app.gallium.wallet.feature.send

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Renders QR codes the way other wallets show them and feeds them to the camera decoder. */
class QrAnalyzerTest {

    private val text = "ethereum:0x70997970C51812dc3A010C7d01b50e0d17dc79C8@5042002"

    /** A camera-like frame: the code in the middle of a bigger grey image, [scale] pixels per module. */
    private fun frame(inverted: Boolean = false, logo: Boolean = false, scale: Int = 6): Triple<ByteArray, Int, Int> {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H, EncodeHintType.MARGIN to 4)
        val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        val codeSide = bits.width * scale
        val side = codeSide + 200
        val dark: Byte = if (inverted) 0xF0.toByte() else 0x10
        val light: Byte = if (inverted) 0x10 else 0xF0.toByte()
        val pixels = ByteArray(side * side) { 0x80.toByte() }
        for (y in 0 until codeSide) for (x in 0 until codeSide) {
            pixels[(y + 100) * side + x + 100] = if (bits[x / scale, y / scale]) dark else light
        }
        if (logo) {
            // A solid square a quarter of the code wide (~6% of its area), the size wallets put their logo at.
            val logoSide = (codeSide * 0.25).toInt()
            val start = 100 + (codeSide - logoSide) / 2
            for (y in start until start + logoSide) for (x in start until start + logoSide) pixels[y * side + x] = light
        }
        return Triple(pixels, side, side)
    }

    private fun decode(f: Triple<ByteArray, Int, Int>) = QrAnalyzer {}.decode(f.first, f.second, f.second, f.third)

    @Test
    fun plainCode() = assertEquals(text, decode(frame()))

    @Test
    fun invertedCode() = assertEquals(text, decode(frame(inverted = true)))

    @Test
    fun codeWithALogo() = assertEquals(text, decode(frame(logo = true)))

    @Test
    fun noCode() = assertNull(QrAnalyzer {}.decode(ByteArray(300 * 300) { 0x80.toByte() }, 300, 300, 300))
}
