package meshsurvey.ui.instruments

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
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
import meshsurvey.core.analysis.PositionScatter.Point
import meshsurvey.core.analysis.PositionScatter.Sample
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The position check as Settings > Position source hosts it, fed fixed samples and a fixed clock. */
@OptIn(ExperimentalTestApi::class)
class PositionRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun ComposeUiTest.exists(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.texts(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes()
        .joinToString(" | ") { n -> n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString(" ") { it.text } }
    private fun ComposeUiTest.shot(name: String) =
        ImageIO.write(onNodeWithTag("host").captureToImage().toAwtImage(), "png", File(out, "position-$name.png"))

    private val ref = Point(38.9, -120.8)
    private val now = 1_800_000_000_000L
    private fun at(eastM: Double, northM: Double) =
        Point(ref.lat + northM / 111_320.0, ref.lon + eastM / (111_320.0 * cos(Math.toRadians(ref.lat))))

    private val jitter = listOf(1.0 to 0.0, -1.0 to 0.0, 0.0 to 1.0, 0.0 to -1.0, 0.7 to 0.7, -0.7 to -0.7, 0.7 to -0.7, -0.7 to 0.7)
    private val active = jitter.mapIndexed { i, (e, n) -> Sample(at(4 + e, 1 + n), now - (8 - i) * 1000L, 3.0) }
    private val radio = listOf(Sample(at(-2.0, 0.5), now - 25_000))

    @Test
    fun showsScatterStaleSourceAndWindows() = runDesktopComposeUiTest(width = 420, height = 1300) {
        setContent {
            Surface(Modifier.testTag("host").width(412.dp)) {
                Column(Modifier.padding(8.dp)) {
                    PositionCheck(ref, "the fixed position typed above", listOf(
                        PositionSeries("Phone GPS", active, true),
                        PositionSeries("Radio's reported position", radio, true, "updates only when the radio reports"),
                        PositionSeries("USB GPS", emptyList(), false, "no source in use"),
                    ), now)
                }
            }
        }
        waitForIdle()
        println("POSITION-RENDER: rings=${texts("pos.rings")}")
        println("POSITION-RENDER: selected=${texts("pos.selected")}")
        println("POSITION-RENDER: rows=${texts("pos.row.0")} / ${texts("pos.row.1")} / ${texts("pos.row.2")}")
        assertTrue("rings every" in texts("pos.rings") && "fixed position typed above" in texts("pos.rings"))
        assertTrue("newest fix 1 s old" in texts("pos.selected"), texts("pos.selected"))
        assertTrue("±3.0 m" in texts("pos.selected"))
        assertTrue("8 fixes" in texts("pos.row.0") && "m RMS" in texts("pos.row.0"), texts("pos.row.0"))
        assertTrue("needs two or more fixes" in texts("pos.row.1"))
        assertFalse(exists("pos.stale")); assertFalse(exists("pos.moving"))
        shot("active")

        onNodeWithTag("pos.source.1").performClick(); waitForIdle()
        assertTrue(exists("pos.stale"), "a 25 s old fix should read as quiet")
        assertTrue("unknown (the source didn't say)" in texts("pos.selected"), texts("pos.selected"))
        shot("radio-stale")

        onNodeWithTag("pos.window.10").performClick(); waitForIdle()
        assertTrue("no fix in the last 10 s" in texts("pos.selected"), texts("pos.selected"))
        println("POSITION-RENDER: window10=${texts("pos.selected")}")
    }

    @Test
    fun movementAndWaiting() = runDesktopComposeUiTest(width = 420, height = 1100) {
        val walk = (0 until 10).map { i -> Sample(at(i * 25.0, 0.0), now - (10 - i) * 1000L, 5.0) }
        setContent {
            Surface(Modifier.testTag("host").width(412.dp)) {
                Column(Modifier.padding(8.dp)) {
                    PositionCheck(ref, "the first fix since you opened this", listOf(PositionSeries("Phone GPS", walk, true)), now)
                    PositionCheck(null, "", emptyList(), now)
                }
            }
        }
        waitForIdle()
        assertTrue(exists("pos.moving"), "225 m of fixes should read as movement")
        assertTrue(exists("pos.waiting"))
        println("POSITION-RENDER: moving=${texts("pos.moving")}")
        shot("moving")
    }
}
