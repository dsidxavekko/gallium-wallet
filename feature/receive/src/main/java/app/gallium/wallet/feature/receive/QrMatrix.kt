package app.gallium.wallet.feature.receive

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** A square QR code: [size]×[size] modules, including the white quiet zone around it. */
class QrMatrix(val size: Int, private val dark: BooleanArray) {
    fun isDark(x: Int, y: Int): Boolean = dark[y * size + x]

    companion object {
        private const val QUIET_ZONE = 4

        fun encode(text: String): QrMatrix {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to QUIET_ZONE,
            )
            // Size 0 asks for one pixel per module.
            val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
            val size = bits.width
            return QrMatrix(size, BooleanArray(size * size) { bits[it % size, it / size] })
        }
    }
}
