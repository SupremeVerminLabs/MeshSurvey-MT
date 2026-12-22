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
import androidx.compose.ui.test.runDesktopComposeUiTest
import meshsurvey.core.plan.SiteCompare
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Repeater site comparison on desktop with three made-up spots. */
@OptIn(ExperimentalTestApi::class)
class SiteCompareRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun androidx.compose.ui.semantics.SemanticsNode.allText(): String =
        (config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + children.map { it.allText() }).joinToString(" ")
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString(" | ") { it.allText() }

    private val a = SiteCompare.Candidate("site:1", "Site S1", 38.92, -120.71, 10.0, 4_200_000.0)
    private val b = SiteCompare.Candidate("site:2", "Site S2", 38.95, -120.75, 10.0, 2_100_000.0, partialScan = true)
    private val c = SiteCompare.Candidate("pin:0:38.9:-120.8", "Pin 1", 38.90, -120.80, 10.0)
    private val t1 = SiteCompare.Target("Heron Heights", 38.97, -120.70); private val t2 = SiteCompare.Target("Pine Ridge", 38.88, -120.66)
    private val rows = listOf(
        SiteCompare.Row(a, 1120.0, listOf(t1 to SiteCompare.Link.CLEAR, t2 to SiteCompare.Link.FRESNEL), 210, false, 6400.0, 420.0, SiteCompare.Evidence(14, 3.5)),
        SiteCompare.Row(b, 980.0, listOf(t1 to SiteCompare.Link.CLEAR, t2 to SiteCompare.Link.BLOCKED), 300, true, 3100.0, 280.0, SiteCompare.Evidence(0, null)),
        SiteCompare.Row(c, null, listOf(t1 to SiteCompare.Link.UNKNOWN, t2 to SiteCompare.Link.UNKNOWN), null, true, 900.0, null, SiteCompare.Evidence(3, -9.0)),
    )

    @Test fun threeSpotsSideBySide() = runDesktopComposeUiTest(width = 1280, height = 1500) {
        setContent { SiteCompareContent(listOf(a, b, c), setOf(a.id, b.id, c.id), rows, 2, 915.0, true, {}, {}, {}, {}, Modifier.fillMaxSize()) }
        waitForIdle()
        val links = text("sc.links"); val ground = text("sc.ground"); val ev = text("sc.evidence")
        println("COMPARE: $ground || $links || ${text("sc.sun")} || ${text("sc.access")} || $ev")
        assertTrue("Site S1  ·  LEADS" in links, links)          // two usable links
        assertTrue("No terrain here" in ground, ground)
        assertTrue("PREDICTED" in links && "MEASURED" in ev, ev)
        assertTrue("flat horizon assumed" in text("sc.sun"))
        ImageIO.write(onNodeWithTag("sc").captureToImage().toAwtImage(), "png", File(out, "site-compare.png"))
    }

    @Test fun pinsRoundTripAndEmptyState() = runDesktopComposeUiTest(width = 400, height = 900) {
        val pins = decodePins(encodePins(listOf(c.copy(name = "Lookout, north"))))
        assertEquals("Lookout, north", pins.single().name)
        setContent { SiteCompareContent(emptyList(), emptySet(), null, 0, 915.0, false, {}, {}, {}, {}, Modifier.fillMaxSize()) }
        waitForIdle()
        assertTrue("Nothing to compare" in text("sc.empty"))
    }
}
