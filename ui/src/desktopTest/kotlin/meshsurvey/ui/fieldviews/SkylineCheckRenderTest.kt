package meshsurvey.ui.fieldviews

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import meshsurvey.core.sky.Skyline
import meshsurvey.core.sky.SkylineCheck
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/** Skyline Check on desktop with Astra's fixture: target +1.2°, terrain +0.5°, traced canopy +1.6°. */
@OptIn(ExperimentalTestApi::class)
class SkylineCheckRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun androidx.compose.ui.semantics.SemanticsNode.allText(): String =
        (config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + children.map { it.allText() }).joinToString(" ")
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString(" | ") { it.allText() }

    private val skyScene = SkylineScene("Viewpoint 02", "Heron Heights", 38.9, -120.8, 74.0, 8000.0, 3.0, 1.2,
        SkylineCheck.Horizon(0.5, 3100.0), SkylineCheck.fan(74.0).map { b -> b to 0.5 + 0.35 * sin((b - 74.0) / 6) })
    private val canopy = (60..86 step 2).fold(Skyline(38.9, -120.8, 0)) { t, b -> t.with(b.toDouble(), 1.6 + 0.2 * sin(b / 4.0)) }.with(74.0, 1.6)

    @Test fun terrainThenTreeLine() = runDesktopComposeUiTest(width = 1280, height = 1100) {
        setContent {
            var trace by remember { mutableStateOf<Skyline?>(null) }
            var unc by remember { mutableStateOf(0.3) }
            SkylineCheckContent(skyScene, trace, unc, { unc = it }, onMark = { _, _ -> trace = canopy }, onClear = {}, onReset = { trace = null },
                onUndo = null, onNote = {}, onSave = null, message = null, cameraNote = "Camera tracing runs on Android.", camera = null,
                onClose = {}, modifier = Modifier.fillMaxSize())
        }
        waitForIdle()
        val terrain = text("sk.readout")
        println("SKYLINE terrain: $terrain")
        assertTrue("+0.7°" in terrain && "above modeled skyline" in terrain, terrain)
        ImageIO.write(onNodeWithTag("sk").captureToImage().toAwtImage(), "png", File(out, "skyline-check-terrain.png"))
        onNodeWithTag("sk.opt.canopy").performClick(); waitForIdle()
        assertTrue("unavailable" in text("sk.readout"), text("sk.readout"))   // nothing traced yet at 074°
    }

    @Test fun tracedCanopyAndUnresolved() = runDesktopComposeUiTest(width = 400, height = 1700) {
        setContent {
            var unc by remember { mutableStateOf(0.3) }
            SkylineCheckContent(skyScene, canopy, unc, { unc = it }, onMark = { _, _ -> }, onClear = {}, onReset = {}, onUndo = null, onNote = {},
                onSave = {}, message = null, cameraNote = null, camera = null, onClose = {}, modifier = Modifier.fillMaxSize())
        }
        waitForIdle()
        val ro = text("sk.readout")
        println("SKYLINE canopy: $ro")
        assertTrue("−0.4°" in ro && "below traced canopy" in ro, ro)
        ImageIO.write(onNodeWithTag("sk").captureToImage().toAwtImage(), "png", File(out, "skyline-check-phone-canopy.png"))
        onNodeWithTag("sk.unc.0.5").performClick(); waitForIdle()
        assertTrue("Unresolved" in text("sk.readout"), text("sk.readout"))
    }
}
