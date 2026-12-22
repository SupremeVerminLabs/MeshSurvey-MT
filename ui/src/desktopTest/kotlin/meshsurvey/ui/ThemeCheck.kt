package meshsurvey.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/**
 * Theme checks for the new views: each one is drawn in the stable app's Dark and Light themes and in Field Edition's Ranger,
 * and the pictures are saved to build/network-captures/themes for review on CI.
 */
@OptIn(ExperimentalTestApi::class)
object ThemeCheck {
    val themes = listOf(ThemeMode.DARK, ThemeMode.LIGHT, ThemeMode.RANGER)
    private val out = File(System.getProperty("user.dir"), "build/network-captures/themes").apply { mkdirs() }

    /** Draws [content] once per theme, saves `<name>-<theme>.png` of the node tagged [tag] (null: the whole window), and returns the pictures. */
    fun ComposeUiTest.renderInThemes(name: String, tag: String?, content: @Composable () -> Unit): Map<ThemeMode, BufferedImage> {
        var mode by mutableStateOf(themes.first())
        setContent { MeshSurveyTheme(mode, systemDark = true) { content() } }
        return themes.associateWith { t ->
            mode = t
            waitForIdle()
            val img = (if (tag == null) onRoot() else onNodeWithTag(tag)).captureToImage().toAwtImage()
            ImageIO.write(img, "png", File(out, "$name-${t.name.lowercase()}.png"))
            img
        }
    }

    /** Share (0..1) of pixels that differ noticeably between two pictures; a different size counts as all of them. */
    fun changed(a: BufferedImage, b: BufferedImage): Double {
        if (a.width != b.width || a.height != b.height) return 1.0
        var n = 0
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getRGB(x, y); val q = b.getRGB(x, y)
            val d = maxOf(abs((p shr 16 and 255) - (q shr 16 and 255)), abs((p shr 8 and 255) - (q shr 8 and 255)), abs((p and 255) - (q and 255)))
            if (d > 24) n++
        }
        return n.toDouble() / (a.width * a.height)
    }

    /** For a view with its own fixed design: every theme must draw it the same (nothing picks up theme colours). */
    fun sameInEveryTheme(name: String, shots: Map<ThemeMode, BufferedImage>, limit: Double = 0.001) {
        val base = shots.getValue(ThemeMode.DARK)
        for ((t, img) in shots) {
            val c = changed(base, img)
            println("THEME-CHECK: $name ${t.name.lowercase()} differs from dark on ${"%.3f".format(c * 100)}% of pixels")
            kotlin.test.assertTrue(c <= limit, "$name draws differently in ${t.label} (${"%.2f".format(c * 100)}% of pixels): a part follows the app theme")
        }
    }
}
