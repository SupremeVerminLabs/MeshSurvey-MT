package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

expect fun qrMatrix(text: String): List<BooleanArray>?

/** A QR code of [text], black on white with a quiet zone, so any phone camera or QR reader can read it. */
@Composable
fun QrCode(text: String, size: Dp = 140.dp, modifier: Modifier = Modifier) {
    val m = remember(text) { qrMatrix(text) } ?: return
    Canvas(modifier.size(size).semantics { contentDescription = "QR code for $text" }) {
        val n = m.size + 8
        val cell = this.size.minDimension / n
        drawRect(Color.White)
        m.forEachIndexed { y, row -> row.forEachIndexed { x, dark -> if (dark) drawRect(Color.Black, Offset((x + 4) * cell, (y + 4) * cell), Size(cell + 0.5f, cell + 0.5f)) } }
    }
}

/** A printable PNG of the QR code with the text's modules [scale] pixels wide; null when it can't be made. */
fun qrPng(text: String, scale: Int = 12): ByteArray? {
    val m = qrMatrix(text) ?: return null
    val n = m.size + 8
    val img = ImageBitmap(n * scale, n * scale)
    val c = androidx.compose.ui.graphics.Canvas(img)
    c.drawRect(Rect(0f, 0f, (n * scale).toFloat(), (n * scale).toFloat()), Paint().apply { color = Color.White })
    val black = Paint().apply { color = Color.Black }
    m.forEachIndexed { y, row -> row.forEachIndexed { x, dark -> if (dark) c.drawRect(Rect(((x + 4) * scale).toFloat(), ((y + 4) * scale).toFloat(), ((x + 5) * scale).toFloat(), ((y + 5) * scale).toFloat()), black) } }
    return encodePng(img)
}
