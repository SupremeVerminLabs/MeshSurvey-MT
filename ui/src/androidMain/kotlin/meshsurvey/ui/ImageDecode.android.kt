package meshsurvey.ui

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()

actual fun encodePng(img: ImageBitmap): ByteArray? = try {
    java.io.ByteArrayOutputStream().also { out ->
        img.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()
} catch (_: Exception) { null }

actual fun encodeJpeg(img: ImageBitmap): ByteArray? = try {
    java.io.ByteArrayOutputStream().also { out ->
        img.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
    }.toByteArray()
} catch (_: Exception) { null }
