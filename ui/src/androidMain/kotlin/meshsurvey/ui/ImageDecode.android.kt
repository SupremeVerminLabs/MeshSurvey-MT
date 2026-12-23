package meshsurvey.ui

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Reads the picture's size first and decodes it shrunk (by a power of two) so its longer side is at most [MAX_DECODE_PX]:
 * a small file can still hold a huge picture that would run out of memory. Every caller shows or stores pictures well under
 * that size. Any failure, out-of-memory included, gives null.
 */
actual fun decodeImage(bytes: ByteArray): ImageBitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    if (longest <= 0) null else {
        var sample = 1
        while (longest / sample > MAX_DECODE_PX) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }
} catch (_: Throwable) { null }

private const val MAX_DECODE_PX = 1024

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
