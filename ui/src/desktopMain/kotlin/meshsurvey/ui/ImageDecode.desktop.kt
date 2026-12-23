package meshsurvey.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    try { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() } catch (_: Throwable) { null }

actual fun encodePng(img: ImageBitmap): ByteArray? = try {
    org.jetbrains.skia.Image.makeFromBitmap(img.asSkiaBitmap())
        .encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes
} catch (_: Exception) { null }

actual fun encodeJpeg(img: ImageBitmap): ByteArray? = try {
    org.jetbrains.skia.Image.makeFromBitmap(img.asSkiaBitmap())
        .encodeToData(org.jetbrains.skia.EncodedImageFormat.JPEG, 85)?.bytes
} catch (_: Exception) { null }
