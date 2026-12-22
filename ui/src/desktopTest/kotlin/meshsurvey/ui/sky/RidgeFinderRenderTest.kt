package meshsurvey.ui.sky

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import meshsurvey.core.sky.RidgeFinder
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/** Ridge Finder on desktop (no camera): the bearing fan and list, from stored positions only. */
@OptIn(ExperimentalTestApi::class)
class RidgeFinderRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun androidx.compose.ui.semantics.SemanticsNode.allText(): String =
        (config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + children.map { it.allText() }).joinToString(" ")
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString(" | ") { it.allText() }

    private val now = 400_000_000L
    private val placed = RidgeFinder.place(38.9, -120.8, 700.0, listOf(
        RidgeFinder.Target("a", "Heron Heights", 38.92, -120.715, 1100.0, now - 360_000, kind = "saved site"),
        RidgeFinder.Target("b", "Pine Ridge", 38.96, -120.83, null, now - 3_600_000, kind = "REPEATER"),
        RidgeFinder.Target("c", "Valley Base", 38.86, -120.86, null, now - 259_200_000, kind = "CLIENT"),
    ), null, now)

    @Test fun listAndFanWorkWithoutACamera() = runDesktopComposeUiTest(width = 520, height = 1100) {
        setContent { RidgeFinderContent(placed, fromMapCentre = true, onClose = {}, modifier = Modifier.fillMaxSize()) }
        waitForIdle()
        val row0 = text("rf.row.0"); val readout = text("rf.readout")
        println("RIDGE: row0=$row0 readout=$readout nofix=${text("rf.nofix")}")
        assertTrue("Valley Base" in row0, row0)                       // nearest first (6.8 km, then Pine Ridge, then Heron Heights)
        assertTrue("days" in row0, row0)                              // its stored position is old, and says so
        assertTrue("° T" in readout && "km" in readout && "days ago" in readout, readout)
        assertTrue("map centre" in text("rf.nofix"))
        onNodeWithTag("rf.row.2").performClick(); waitForIdle()
        assertTrue("Heron Heights" in text("rf.readout"), text("rf.readout"))
        ImageIO.write(onNodeWithTag("rf").captureToImage().toAwtImage(), "png", File(out, "ridge-fan.png"))
    }

    @Test fun nothingToPointAtSaysWhy() = runDesktopComposeUiTest(width = 520, height = 900) {
        setContent { RidgeFinderContent(emptyList(), fromMapCentre = false, onClose = {}, modifier = Modifier.fillMaxSize()) }
        waitForIdle()
        assertTrue("No saved sites" in text("rf.empty"))
    }
}
