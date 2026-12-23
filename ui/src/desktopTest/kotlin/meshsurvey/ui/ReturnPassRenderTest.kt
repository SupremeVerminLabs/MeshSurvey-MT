package meshsurvey.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import meshsurvey.core.analysis.ReturnPass
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue
import meshsurvey.ui.ThemeCheck.renderInThemes

@OptIn(ExperimentalTestApi::class)
class ReturnPassRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun SemanticsNode.allText(): String =
        (config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + children.map { it.allText() }).joinToString(" ")
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString(" | ") { it.allText() }

    @Test fun showsTheBendDropAndTheExcludedSquares() = runDesktopComposeUiTest(width = 460, height = 900) {
        val runs = listOf(RunChoice("a", "2026-12-20 10:00", 120), RunChoice("b", "2026-12-21 10:05", 140))
        val r = ReturnPass.Result(listOf(ReturnPass.Cell(1, 2.0, -4.0, 8, 9), ReturnPass.Cell(2, -1.0, 0.5, 5, 6)),
            listOf(ReturnPass.Excluded(3, ReturnPass.Why.COARSE_GPS, 4, 4), ReturnPass.Excluded(4, ReturnPass.Why.ONE_VISIT, 0, 3),
                ReturnPass.Excluded(5, ReturnPass.Why.TOO_FEW, 1, 5)), emptyList())
        setContent { Surface { ReturnPassBody(runs, "a", "b", {}, {}, r, 250, Modifier.fillMaxSize()) } }
        waitForIdle()
        println("RETURN: ${text("rp.summary")} / ${text("rp.excluded")}")
        assertTrue("−6.0 dB" in text("rp.summary"), text("rp.summary"))
        assertTrue("3 squares" in text("rp.excluded"))
        ImageIO.write(onNodeWithTag("rp").captureToImage().toAwtImage(), "png", File(out, "return-pass.png"))
    }

    /** Themed dialog body: pictures in every theme for review. */
    @Test fun drawsInEveryTheme() = runDesktopComposeUiTest(width = 460, height = 900) {
        val runs = listOf(RunChoice("a", "2026-12-20 10:00", 120), RunChoice("b", "2026-12-21 10:05", 140))
        val r = ReturnPass.Result(listOf(ReturnPass.Cell(1, 2.0, -4.0, 8, 9)), emptyList(), emptyList())
        val shots = renderInThemes("return-pass", "rp") { Surface { ReturnPassBody(runs, "a", "b", {}, {}, r, 250, Modifier.fillMaxSize()) } }
        kotlin.test.assertEquals(ThemeCheck.themes.size, shots.size)
        ThemeCheck.report("Return pass", shots)
        val one = text("rp.summary")                                  // one square that got worse: no plural, no "gain"
        assertTrue("1 square compared. Biggest drop −6.0 dB (" in one && "gain" !in one, one)
    }
}
