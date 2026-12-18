package meshsurvey.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import meshsurvey.core.plan.Route
import meshsurvey.core.plan.RoutePoint
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** "Check along the route" as Routes and Offline maps host it, with a lookup that only answers from a fixed list. */
@OptIn(ExperimentalTestApi::class)
class RouteCheckRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun ComposeUiTest.exists(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes()
        .joinToString(" | ") { n -> n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString(" ") { it.text } }
    private fun ComposeUiTest.shot(name: String) =
        ImageIO.write(onNodeWithTag("host").captureToImage().toAwtImage(), "png", File(out, "routecheck-$name.png"))
    private fun ComposeUiTest.run() { onNodeWithTag("rc.run").performClick(); waitUntil(timeoutMillis = 10_000) { exists("rc.summary") }; waitForIdle() }

    private val route = Route(1, "Ridge road", listOf(RoutePoint(38.9, -120.95), RoutePoint(38.9, -120.70)))

    @Test
    fun findsTheMissingStretchAndShowsIt() = runDesktopComposeUiTest(width = 420, height = 1000) {
        val asked = ArrayList<String>()
        var shown: Triple<Double, Double, Int>? = null
        setContent {
            Surface(Modifier.testTag("host").width(412.dp)) {
                Column(Modifier.padding(8.dp)) {
                    RouteCheckCard(route, false, { url -> synchronized(asked) { asked += url }; !url.endsWith("/672") }) { la, lo, z -> shown = Triple(la, lo, z) }
                }
            }
        }
        onNodeWithTag("rc.zoom.12").performClick(); waitForIdle()
        run()
        println("ROUTECHECK-RENDER: summary=${text("rc.summary")} gaps=${text("rc.gap.0")} asked=${asked.size}")
        assertTrue(asked.all { it.startsWith("https://") && "/12/" in it }, "only z12 tile addresses are looked up")
        assertTrue("not saved" in text("rc.summary"), text("rc.summary"))
        assertTrue(exists("rc.gap.0") && !exists("rc.gap.1"), "one gap: tile 672")
        assertTrue(exists("rc.strip"))
        shot("gap")
        onNodeWithTag("rc.show.0").performClick(); waitForIdle()
        val s = shown!!
        assertEquals(12, s.third)
        assertTrue(s.first in 38.85..38.95 && s.second in -120.9375..-120.8496, "gap centre $s")
        println("ROUTECHECK-RENDER: show=$s")

        onNodeWithTag("rc.zoom.14").performClick(); waitForIdle()
        assertTrue(exists("rc.note"), "an old result isn't passed off as the new zoom's")
    }

    @Test
    fun unknownDemoAndRefused() = runDesktopComposeUiTest(width = 420, height = 1000) {
        val far = Route(2, "Too far north", listOf(RoutePoint(86.0, 0.0), RoutePoint(86.0, 1.0)))
        var shownRoute by mutableStateOf(route)
        setContent {
            Surface(Modifier.testTag("host").width(412.dp)) {
                Column(Modifier.padding(8.dp)) { RouteCheckCard(shownRoute, false, { null }) { _, _, _ -> } }
            }
        }
        run()
        assertTrue("can't tell" in text("rc.summary"), text("rc.summary"))
        println("ROUTECHECK-RENDER: unknown=${text("rc.summary")}")
        shownRoute = far; waitForIdle()
        assertTrue(!exists("rc.summary"), "a new route starts with no result")
        run()
        assertTrue("outside the map" in text("rc.summary"), text("rc.summary"))
    }

    @Test
    fun demoPatternIsLabelledAndHasGaps() = runDesktopComposeUiTest(width = 420, height = 1400) {
        val long = Route(-3, "Demo drive", listOf(RoutePoint(38.9, -121.2), RoutePoint(39.05, -120.6)))
        setContent {
            Surface(Modifier.testTag("host").width(412.dp)) {
                Column(Modifier.padding(8.dp)) { RouteCheckCard(long, true, { error("the demo never looks anything up") }) { _, _, _ -> } }
            }
        }
        assertTrue(onAllNodesWithTag("rc").fetchSemanticsNodes().isNotEmpty())
        run()
        println("ROUTECHECK-RENDER: demo=${text("rc.summary")} | ${text("rc.gap.0")}")
        assertTrue(exists("rc.gap.0"))
        shot("demo")
    }
}
