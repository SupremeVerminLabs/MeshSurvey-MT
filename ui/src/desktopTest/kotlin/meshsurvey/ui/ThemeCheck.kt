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
 * and the pictures are saved (half size) to build/network-captures/theme-*.png for review on CI.
 */
@OptIn(ExperimentalTestApi::class)
object ThemeCheck {
    val themes = listOf(ThemeMode.DARK, ThemeMode.LIGHT, ThemeMode.RANGER)
    // top level of network-captures: CI prints those pictures into the job log as well as the artifact
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }

    /** Draws [content] once per theme, saves `<name>-<theme>.png` of the node tagged [tag] (null: the whole window), and returns the pictures. */
    fun ComposeUiTest.renderInThemes(name: String, tag: String?, content: @Composable () -> Unit): Map<ThemeMode, BufferedImage> {
        var mode by mutableStateOf(themes.first())
        setContent { MeshSurveyTheme(mode, systemDark = true) { content() } }
        return themes.associateWith { t ->
            mode = t
            waitForIdle()
            val img = (if (tag == null) onRoot() else onNodeWithTag(tag)).captureToImage().toAwtImage()
            ImageIO.write(half(img), "png", File(out, "theme-$name-${t.name.lowercase()}.png"))
            img
        }
    }

    private fun half(img: BufferedImage): BufferedImage {
        if (img.width <= 700) return img
        val h = BufferedImage(img.width / 2, img.height / 2, BufferedImage.TYPE_INT_RGB)
        h.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(img, 0, 0, h.width, h.height, null); dispose()
        }
        return h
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

    /** For a themed view: prints how much each theme changes it (proof the theme switch reaches the picture). */
    fun report(name: String, shots: Map<ThemeMode, BufferedImage>) {
        val base = shots.getValue(ThemeMode.DARK)
        for ((t, img) in shots) println("THEME-CHECK: $name ${t.name.lowercase()} vs dark: ${"%.3f".format(changed(base, img) * 100)}% of pixels (themed)")
    }

    /** For a view with its own fixed design: every theme must draw it the same (nothing picks up theme colours). */
    fun sameInEveryTheme(name: String, shots: Map<ThemeMode, BufferedImage>, limit: Double = 0.001) {
        val base = shots.getValue(ThemeMode.DARK)
        for ((t, img) in shots) {
            val c = changed(base, img)
            println("THEME-CHECK: $name ${t.name.lowercase()} vs dark: ${"%.3f".format(c * 100)}% of pixels")
            kotlin.test.assertTrue(c <= limit, "$name draws differently in ${t.label} (${"%.2f".format(c * 100)}% of pixels): a part follows the app theme")
        }
    }
}
