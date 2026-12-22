package meshsurvey.ui.instruments

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import meshsurvey.core.toolkit.BearingSweep
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PolarRenderTest {
    private fun sweep(peak: Int, drop: Double, gap: IntRange? = null) = (0 until BearingSweep.BINS).map { i ->
        val off = minOf((i - peak + 24) % 24, (peak - i + 24) % 24)
        if (gap != null && i in gap) BearingSweep.Bin(i, null, 0) else BearingSweep.Bin(i, 6.0 - drop * off, if (i % 5 == 0) 3 else 7)
    }

    @Test fun runsLeaveUnsampledHeadingsOpen() {
        assertEquals(listOf((0 until 24).toList()), sampledRuns(List(24) { 1.0 }))
        val v = List(24) { i -> if (i in 3..4 || i == 10) null else 1.0 }
        val runs = sampledRuns(v)
        assertEquals(2, runs.size)
        assertEquals((5..9).toList(), runs[0])
        assertEquals(((11..23) + (0..2)).toList(), runs[1])
        assertTrue(sampledRuns(List(24) { null }).isEmpty())
    }

    @Test fun overlaidPatternsRender() = runDesktopComposeUiTest(width = 480, height = 900) {
        val traces = listOf(
            PolarTrace("Live sweep", sweep(6, 1.5, 15..18), Color(0xFF5FD3B0), live = true),
            PolarTrace("Yagi 9 element, vertical", sweep(6, 2.5), polarColors[0]),
            PolarTrace("Whip, roof", sweep(0, 0.2), polarColors[1]),
        )
        setContent {
            Surface(Modifier.testTag("host").width(460.dp)) { Column { PolarStudy(traces, relative = true); PolarKey(traces) } }
        }
        waitForIdle()
        val k1 = onNodeWithTag("polar.key.1", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
        assertTrue("peak 090°" in k1 && "front-to-back" in k1, k1)
        val k0 = onNodeWithTag("polar.key.0", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
        assertTrue("behind not sampled" in k0, k0)
        val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
        ImageIO.write(onNodeWithTag("host").captureToImage().toAwtImage(), "png", File(out, "polar-overlay.png"))
    }
}
