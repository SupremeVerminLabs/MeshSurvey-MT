package meshsurvey.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import meshsurvey.core.map.CoverageHistory
import meshsurvey.core.map.Grid
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue
import meshsurvey.ui.ThemeCheck.renderInThemes

/** The coverage time machine with four made-up survey days. */
@OptIn(ExperimentalTestApi::class)
class TimeMachineRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun SemanticsNode.allText(): String =
        (config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + children.map { it.allText() }).joinToString(" ")
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString(" | ") { it.allText() }

    private val day = 86_400_000L
    private val history = CoverageHistory.build((0 until 4).flatMap { d ->
        (0 until 40 + d * 25).map { i ->
            val t = i / 100.0
            CoverageHistory.Sample(d * 3 * day + i * 1000L, 38.9 + t * .03 + d * .004, -120.8 + sin(t * 9 + d) * .01, (-12.0 + (i % 17) + d * 1.5))
        }
    }, Grid(250.0)) { it / day * day }

    @Test fun stepsBackAndPlaysForward() = runDesktopComposeUiTest(width = 900, height = 760) {
        setContent { TimeMachineBody(history, { "day ${it / day}" }, Modifier.fillMaxSize()) }
        waitForIdle()
        val lastDay = text("tm.day")
        println("TIME-MACHINE: $lastDay / ${text("tm.summary")}")
        assertTrue("Day 4 of 4" in lastDay, lastDay)
        ImageIO.write(onNodeWithTag("tm").captureToImage().toAwtImage(), "png", File(out, "time-machine-last.png"))
        mainClock.autoAdvance = false
        onNodeWithTag("tm.play").performClick()          // at the end, Play starts again from day 1
        mainClock.advanceTimeBy(100)
        assertTrue("Day 1 of 4" in text("tm.day"), text("tm.day"))
        mainClock.advanceTimeBy(950)
        assertTrue("Day 2 of 4" in text("tm.day"), text("tm.day"))
        assertTrue("new square" in text("tm.summary"))
        onNodeWithTag("tm.play").performClick()          // pause
        mainClock.autoAdvance = true; waitForIdle()
        ImageIO.write(onNodeWithTag("tm").captureToImage().toAwtImage(), "png", File(out, "time-machine-day2.png"))
    }

    @Test fun nothingYetSaysSo() = runDesktopComposeUiTest(width = 600, height = 400) {
        setContent { TimeMachineBody(CoverageHistory.build(emptyList(), Grid(250.0)) { it }, { "" }, Modifier.fillMaxSize()) }
        waitForIdle()
        assertTrue("No measured squares" in text("tm.empty"))
    }

    /** Themed dialog body around a fixed dark map: pictures in every theme for review, and the words are all there in each. */
    @Test fun drawsInEveryTheme() = runDesktopComposeUiTest(width = 900, height = 760) {
        val shots = renderInThemes("time-machine", "tm") { androidx.compose.material3.Surface { TimeMachineBody(history, { "day ${it / day}" }, Modifier.fillMaxSize()) } }
        kotlin.test.assertEquals(ThemeCheck.themes.size, shots.size)
        ThemeCheck.report("Time machine", shots)
        assertTrue("Day 4 of 4" in text("tm.day"))
    }
}
