package meshsurvey.ui.terrain3d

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
import meshsurvey.core.view3d.HeightGrid
import meshsurvey.core.view3d.LocalFrame
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/** The Relief Atlas with a made-up hill and route (no terrain store, no radio). */
@OptIn(ExperimentalTestApi::class)
class ReliefAtlasRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
        .joinToString(" | ") { n -> n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString(" ") { it.text } }
    private fun ComposeUiTest.shot(name: String) =
        ImageIO.write(onNodeWithTag("relief").captureToImage().toAwtImage(), "png", File(out, "relief-$name.png"))

    private val lat0 = 38.9; private val lon0 = -120.8
    private val frame = LocalFrame(lat0, lon0)
    private val grid = HeightGrid.sample(frame, 56, 3000.0) { la, lo ->
        val x = frame.x(lo) / 3000; val y = frame.y(la) / 3000
        600 + 420 * exp(-((x - .2) * (x - .2) + (y - .3) * (y - .3)) * 4) + 160 * sin(x * 5) * cos(y * 4) - 90 * y
    }
    private val track = (0..60).map { i -> val t = i / 60.0; frame.lat(-2400 + 4800 * t) to frame.lon(-2200 + 3600 * t + 700 * sin(t * 7)) }
    private val cells = track.filterIndexed { i, _ -> i % 2 == 0 }.mapIndexed { i, (la, lo) ->
        ReliefCell(i.toLong(), la, lo, listOf(4.0, 1.5, -2.0, -4.5, -8.5, -11.0, null)[i % 7], 8, 9)
    }
    private val scene = ReliefScene(lat0, lon0, 3000.0, cells,
        listOf(ReliefNode("mt:!0d000003", "Heron Heights", frame.lat(900.0), frame.lon(600.0), true),
            ReliefNode("mt:!0d000004", "Valley base", frame.lat(-2000.0), frame.lon(-1800.0), false)), track)

    @Test fun drawsTheMeasuredSquaresOnTheHillAndPicksTheWeakestFirst() = runDesktopComposeUiTest(width = 1100, height = 640) {
        var closed = false
        setContent { ReliefAtlasView(scene, grid, "", { closed = true }, Modifier.fillMaxSize()) }
        waitForIdle()
        val first = text("relief.value")
        println("RELIEF: first=$first inspector=${text("relief.inspector").take(160)}")
        assertTrue("−11.0 dB" in first, first)
        shot("wide")
        onNodeWithTag("relief.height").performClick(); onNodeWithTag("relief.in").performClick(); waitForIdle()
        shot("zoomed")
        onNodeWithTag("relief.close").performClick(); waitForIdle()
        assertTrue(closed)
    }

    @Test fun phoneLayoutAndFlatGroundNote() = runDesktopComposeUiTest(width = 400, height = 820) {
        val flat = HeightGrid.sample(frame, 20, 3000.0) { _, _ -> null }
        setContent { ReliefAtlasView(scene, flat, "No terrain on this device for this area, so the ground is flat.", {}, Modifier.fillMaxSize()) }
        waitForIdle()
        println("RELIEF-PHONE: note=${text("relief.note")}")
        assertTrue("flat" in text("relief.note"))
        shot("phone-flat")
    }

    @Test fun noSquaresStillShowsTerrainAndSays() = runDesktopComposeUiTest(width = 1100, height = 640) {
        setContent { ReliefAtlasView(ReliefScene(lat0, lon0, 3000.0, emptyList(), scene.nodes, emptyList()), grid, "", {}, Modifier.fillMaxSize()) }
        waitForIdle()
        assertTrue("No measured squares" in text("relief.inspector"), text("relief.inspector"))
        shot("empty")
    }
}
