package meshsurvey.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** QR modules (true = dark), one per module, no quiet zone. Null when the text can't be encoded. */
actual fun qrMatrix(text: String): List<BooleanArray>? = runCatching {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
    (0 until m.height).map { y -> BooleanArray(m.width) { x -> m.get(x, y) } }
}.getOrNull()
