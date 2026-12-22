package meshsurvey.ui.fieldviews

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
import meshsurvey.core.plan.LinkPlan
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertTrue

/** Clearance Lab on desktop: a synthetic 8 km link over one ridge, the current mast and a raised near end, and a missing tile. */
@OptIn(ExperimentalTestApi::class)
class ClearanceLabRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun androidx.compose.ui.semantics.SemanticsNode.allText(): String =
        (config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + children.map { it.allText() }).joinToString(" ")
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString(" | ") { it.allText() }

    private val a = LinkPlan.End("Base", 38.90, -120.80, "typed")
    private val b = LinkPlan.End("Fixed", 38.90, -120.7077, "typed")
    private fun result(hole: Boolean = false): LinkPlan.Result {
        val req = LinkPlan.Request(a, b, 10.0, 12.0, 915.0)
        val total = LinkPlan.distanceM(a.lat, a.lon, b.lat, b.lon)
        return LinkPlan.run(req, { la, lo ->
            val f = LinkPlan.distanceM(a.lat, a.lon, la, lo) / total
            if (hole && f in 0.3..0.35) null else 600.0 + 40.0 * exp(-((f - 0.5) * 9).let { it * it }) + 8 * kotlin.math.sin(f * 40)
        }, stepM = 30.0)
    }

    @Test fun currentMastThenRaisedNearEnd() = runDesktopComposeUiTest(width = 1280, height = 1500) {
        setContent { ClearanceLabContent(result(), onClose = {}, modifier = Modifier.fillMaxSize(), onSkyline = {}) }
        waitForIdle()
        val before = text("cl.readout")
        println("CLEARANCE before: $before")
        assertTrue("Lowest clearance margin" in before, before)
        assertTrue(" m" in before && "from Base" in before, before)
        ImageIO.write(onNodeWithTag("cl").captureToImage().toAwtImage(), "png", File(out, "clearance-lab-current.png"))
        onNodeWithTag("cl.opt.raise").performClick(); waitForIdle()
        val after = text("cl.readout")
        println("CLEARANCE raised: $after needed=${text("cl.needed")}")
        assertTrue("tightest point gains" in after, after)
        assertTrue("target" in text("cl.needed"))
        ImageIO.write(onNodeWithTag("cl").captureToImage().toAwtImage(), "png", File(out, "clearance-lab-raised.png"))
    }

    @Test fun phoneWidthAndAMissingTile() = runDesktopComposeUiTest(width = 400, height = 1600) {
        setContent { ClearanceLabContent(result(hole = true), onClose = {}, modifier = Modifier.fillMaxSize()) }
        waitForIdle()
        val ro = text("cl.readout")
        println("CLEARANCE hole: $ro")
        assertTrue("Unknown" in ro && "no whole-path answer" in ro, ro)
        assertTrue("Incomplete profile" in text("cl.profile"))
        ImageIO.write(onNodeWithTag("cl").captureToImage().toAwtImage(), "png", File(out, "clearance-lab-phone-missing-tile.png"))
    }
}
