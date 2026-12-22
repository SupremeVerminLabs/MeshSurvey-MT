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
import meshsurvey.ui.ThemeCheck.renderInThemes
import meshsurvey.ui.ThemeCheck.sameInEveryTheme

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
    private val demo = ReliefScene(lat0, lon0, 3000.0, cells,
        listOf(ReliefNode("mt:!0d000003", "Heron Heights", frame.lat(900.0), frame.lon(600.0), true),
            ReliefNode("mt:!0d000004", "Valley base", frame.lat(-2000.0), frame.lon(-1800.0), false)), track)

    @Test fun drawsTheMeasuredSquaresOnTheHillAndPicksTheWeakestFirst() = runDesktopComposeUiTest(width = 1100, height = 640) {
        var closed = false
        setContent { ReliefAtlasView(demo, grid, "", { closed = true }, Modifier.fillMaxSize()) }
        waitForIdle()
        val first = text("relief.value")
        println("RELIEF: first=$first title=${text("relief.title")}")
        assertTrue("−11.0 dB" in first, first)
        shot("wide")
        onNodeWithTag("relief.height").performClick(); onNodeWithTag("relief.in").performClick(); waitForIdle()
        shot("zoomed")
        onNodeWithTag("relief.close").performClick(); waitForIdle()
        assertTrue(closed)
    }

    /** The recorded route with times (one point every 20 s) and receptions along it, for the flythrough. */
    private val flyScene = ReliefScene(lat0, lon0, 3000.0, cells, demo.nodes, track,
        track.mapIndexed { i, (la, lo) -> ReliefFix(1_700_000_000_000L + i * 20_000L, la, lo) },
        track.mapIndexedNotNull { i, (la, lo) -> if (i % 3 == 0) ReliefEvent(1_700_000_000_000L + i * 20_000L, la, lo, listOf(5.0, -3.0, -9.0)[i % 3]) else null })

    @Test fun viewsColumnsAndFlythrough() = runDesktopComposeUiTest(width = 1100, height = 640) {
        setContent { ReliefAtlasView(flyScene, grid, "", {}, Modifier.fillMaxSize()) }
        waitForIdle()
        onNodeWithTag("relief.view.top").performClick(); onNodeWithTag("relief.columns").performClick(); waitForIdle()
        shot("top-columns")
        onNodeWithTag("relief.view.low").performClick(); waitForIdle()
        shot("low-columns")
        mainClock.autoAdvance = false                                    // let the replay run a few seconds, not all forty
        onNodeWithTag("relief.fly").performClick()
        mainClock.advanceTimeBy(6_000)
        onNodeWithTag("relief.fly.play").performClick()                  // pause
        mainClock.advanceTimeBy(100)
        mainClock.autoAdvance = true; waitForIdle()
        shot("fly")
        assertTrue(onAllNodesWithTag("relief.fly.slider").fetchSemanticsNodes().isNotEmpty())
        assertTrue(onAllNodesWithTag("relief.tilt").fetchSemanticsNodes().isEmpty())   // the scrubber takes the tilt slider's place
        val start = text("relief.fly.readout")
        println("RELIEF-FLY: start=$start")
        assertTrue("receptions so far" in start && "recorded, replayed" in start, start)
        onNodeWithTag("relief.fly").performClick(); waitForIdle()   // END FLY brings the orbit controls back
        assertTrue(onAllNodesWithTag("relief.tilt").fetchSemanticsNodes().isNotEmpty())
        assertTrue(onAllNodesWithTag("relief.fly.readout").fetchSemanticsNodes().isEmpty())
    }

    @Test fun cinemaHidesTheControlsAndExitBringsThemBack() = runDesktopComposeUiTest(width = 1100, height = 640) {
        setContent { ReliefAtlasView(flyScene, grid, "", {}, Modifier.fillMaxSize()) }
        waitForIdle()
        mainClock.autoAdvance = false                                    // cinema turns the view; don't run it forever
        onNodeWithTag("relief.cinema").performClick(); mainClock.advanceTimeBy(500)
        assertTrue(onAllNodesWithTag("relief.inspector").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithTag("relief.close").fetchSemanticsNodes().isEmpty())
        shot("cinema")
        onNodeWithTag("relief.cinema.exit").performClick(); mainClock.advanceTimeBy(100)
        mainClock.autoAdvance = true; waitForIdle()
        assertTrue(onAllNodesWithTag("relief.inspector").fetchSemanticsNodes().isNotEmpty())
        assertTrue(onAllNodesWithTag("relief.close").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun noTimedRouteMeansNoFlyButton() = runDesktopComposeUiTest(width = 1100, height = 640) {
        setContent { ReliefAtlasView(demo, grid, "", {}, Modifier.fillMaxSize()) }
        waitForIdle()
        assertTrue(onAllNodesWithTag("relief.fly").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithTag("relief.columns").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun phoneLayoutAndFlatGroundNote() = runDesktopComposeUiTest(width = 400, height = 820) {
        val flat = HeightGrid.sample(frame, 20, 3000.0) { _, _ -> null }
        setContent { ReliefAtlasView(demo, flat, "No terrain on this device for this area, so the ground is flat.", {}, Modifier.fillMaxSize()) }
        waitForIdle()
        println("RELIEF-PHONE: note=${text("relief.note")}")
        assertTrue("flat" in text("relief.note"))
        shot("phone-flat")
    }

    @Test fun noSquaresStillShowsTerrainAndSays() = runDesktopComposeUiTest(width = 1100, height = 640) {
        setContent { ReliefAtlasView(ReliefScene(lat0, lon0, 3000.0, emptyList(), demo.nodes, emptyList()), grid, "", {}, Modifier.fillMaxSize()) }
        waitForIdle()
        assertTrue("No measured squares" in text("relief.title"), text("relief.title"))
        shot("empty")
    }

    @Test fun looksTheSameInEveryTheme() = runDesktopComposeUiTest(width = 1100, height = 640) {
        val shots = renderInThemes("relief", "relief") { ReliefAtlasView(flyScene, grid, "", {}, Modifier.fillMaxSize()) }
        sameInEveryTheme("3D terrain", shots)
    }
}
