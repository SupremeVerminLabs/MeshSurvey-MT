package meshsurvey.ui.network

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

actual fun imageFromArgb(width: Int, height: Int, pixels: IntArray): ImageBitmap {
    val bytes = ByteArray(width * height * 4)
    for (i in pixels.indices) {
        val c = pixels[i]; val o = i * 4
        bytes[o] = c.toByte(); bytes[o + 1] = (c ushr 8).toByte(); bytes[o + 2] = (c ushr 16).toByte(); bytes[o + 3] = (c ushr 24).toByte()
    }
    val bmp = Bitmap()
    check(bmp.installPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL), bytes, width * 4)) { "relief pixels" }
    bmp.setImmutable()
    return bmp.asComposeImageBitmap()
}
