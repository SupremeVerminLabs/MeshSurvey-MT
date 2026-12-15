package meshsurvey.ui

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontWeight

actual fun bundledFont(path: String, weight: FontWeight): Font? =
    bundledBytes(path)?.let { androidx.compose.ui.text.platform.Font("meshsurvey:$path", it, weight) }
