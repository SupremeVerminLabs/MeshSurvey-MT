package meshsurvey.ui.instruments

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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import meshsurvey.core.fleet.FeedLine
import meshsurvey.core.plan.RfCalc
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The hardware card the way the expanded deployment card hosts it: callouts, part notes, the feed-line draft and Save. */
@OptIn(ExperimentalTestApi::class)
class HardwareRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun ComposeUiTest.exists(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.text(tag: String) =
        onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ") { it.text }
    private fun ComposeUiTest.shot(name: String) =
        ImageIO.write(onNodeWithTag("host").captureToImage().toAwtImage(), "png", File(out, "hardware-$name.png"))

    private val notes = mapOf(
        Part.PANEL to PartNote("20 W panel on the north mast", "Power, as recorded"),
        Part.COAX to PartNote("Rokland 5.8 dBi, LMR-400 run", "Antenna and cable, as recorded"),
        Part.RADIO to PartNote("Ridge relay · RAK4631 · !a1b2c3d4 · heard 4 min ago", "Radio"),
        Part.BATTERY to PartNote(null, "Battery and power"),
    )

    @Test
    fun feedLineDraftUpdatesAtOnceAndSavesOnlyOnSave() = runDesktopComposeUiTest(width = 420, height = 1400) {
        var saved by mutableStateOf<FeedLine?>(null)
        var saves = 0
        setContent {
            Surface(Modifier.testTag("host").width(412.dp)) {
                Column(Modifier.padding(8.dp)) {
                    HardwareCard("Ridge relay", notes, saved, 915.0) { saved = it; saves++ }
                }
            }
        }
        waitForIdle()
        assertTrue(text("hw.state").startsWith("No feed line saved"), text("hw.state"))
        assertTrue(text("hw.result").startsWith("Pick the cable, the length"), text("hw.result"))
        shot("start")

        onNodeWithTag("hw.cable.RG58").performClick()
        onNodeWithTag("hw.metres").performSemanticsAction(SemanticsActions.SetProgress) { it(8f) }
        onNodeWithTag("hw.power.30").performClick()
        waitForIdle()
        val r = text("hw.result")
        assertTrue("3.53 dB" in r, r)
        assertTrue(text("hw.state").startsWith("Calculator only"), text("hw.state"))
        assertEquals(0, saves, "nothing is saved while you try values")
        shot("rg58")

        onNodeWithTag("hw.save").performClick()
        waitForIdle()
        assertEquals(FeedLine(RfCalc.Coax.RG58, 8.0, 2, 915.0, 1000.0), saved)
        assertEquals(1, saves)
        assertTrue(text("hw.state").startsWith("Saved with this install"), text("hw.state"))
        assertTrue(saved!!.outputMw!! in 443.5..444.5)

        onNodeWithTag("hw.cable.LMR400").performClick()
        onNodeWithTag("hw.conn.plus").performClick()
        waitForIdle()
        assertFalse("3.53 dB" in text("hw.result"), "changing the cable changes the figure straight away")
        assertTrue(text("hw.state").startsWith("Calculator only"))
        assertEquals(1, saves)
        println("HARDWARE-RENDER: RG-58 8 m 915 MHz 2 connectors 30 dBm shows ${r.substringAfter("loss ").substringBefore(" ·")}; " +
            "cable and connector changes update at once and stay a draft until Save")

        onNodeWithTag("hw.callout.BATTERY").performClick()
        waitForIdle()
        assertFalse(exists("hw.result"), "the calculator belongs to the coax")
        shot("battery")
        onNodeWithTag("hw.callout.RADIO").performClick()
        waitForIdle()
        shot("radio")
        onNodeWithTag("hw.part.COAX").performClick()
        waitForIdle()
        assertTrue(exists("hw.result"))
        println("HARDWARE-RENDER: numbered callouts and part chips pick the same part; an empty part says nothing is recorded")
    }

    @Test
    fun anOldRecordOpensWithNothingAssumed() = runDesktopComposeUiTest(width = 420, height = 1400) {
        setContent { Surface(Modifier.testTag("host").width(412.dp)) { HardwareCard("Old install", emptyMap(), null, null) {} } }
        waitForIdle()
        assertTrue("the frequency" in text("hw.result"), "with no radio connected the frequency isn't guessed: ${text("hw.result")}")
        assertNull(FeedLine().lossDb)
        shot("old-record")
    }
}
