package meshsurvey.ui

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontWeight

/** Android can only load a font from a file: the bundled bytes are copied once into the app's cache folder. */
actual fun bundledFont(path: String, weight: FontWeight): Font? = runCatching {
    val dir = java.io.File(System.getProperty("java.io.tmpdir") ?: return null, "meshsurvey-fonts").apply { mkdirs() }
    val f = java.io.File(dir, path.substringAfterLast('/'))
    if (!f.exists() || f.length() == 0L) {
        val bytes = bundledBytes(path) ?: return null
        val tmp = java.io.File(dir, f.name + ".part"); tmp.writeBytes(bytes); tmp.renameTo(f)
    }
    Font(f, weight)
}.getOrNull()
