package meshsurvey.ui.network

import androidx.compose.ui.graphics.ImageBitmap

/** An image from non-premultiplied 0xAARRGGBB pixels, row by row (the terrain relief). */
expect fun imageFromArgb(width: Int, height: Int, pixels: IntArray): ImageBitmap
