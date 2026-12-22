package meshsurvey.ui.instruments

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
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The radio rack with two simulated radios: what each unit says, its origin marks, selection and the free bays. */
@OptIn(ExperimentalTestApi::class)
class RackRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun ComposeUiTest.exists(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.text(tag: String) =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ") { it.text }
    private fun ComposeUiTest.shot(name: String) =
        ImageIO.write(onNodeWithTag("host").captureToImage().toAwtImage(), "png", File(out, "rack-$name.png"))

    private val now = 50_000_000L
    private fun units(more: Boolean) = listOf(
        RackUnits.of("1", "Ridge relay", "RAK4631", "MESHTASTIC", "Bluetooth LE", LinkLamp.READY, false, 128, now - 4_000, -88, 7.5,
            92, 4.12, 21.0, 2.1, now - 600_000, "2.6.11", "LONG_FAST", 0, 0, now, more),
        RackUnits.of("2", "Truck MC", "Heltec V3", "MESHCORE", "USB serial", LinkLamp.CONNECTING, true, 0, null, null, null,
            null, null, null, null, null, null, null, 2, 1, now, more),
    )

    @Test
    fun unitsShowTheirReadingsWithOriginMarksAndATapChoosesOne() = runDesktopComposeUiTest(width = 760, height = 1100) {
        var selected by mutableStateOf("1")
        var connects = 0
        var prefs by mutableStateOf(InstrumentPrefs())
        var more by mutableStateOf(false)
        setContent {
            Surface(Modifier.testTag("host").width(740.dp)) {
                RadioRack(units(more), selected, prefs, motion = false, nowMs = now, onSelect = { selected = it.id }, onConnect = { connects++ })
            }
        }
        waitForIdle()
        assertEquals("RACK · 2 OF 4", text("rack.title"))
        assertEquals("◇ 92 %", text("rack.1.batt"))
        assertEquals("● -88 dBm", text("rack.1.rssi"))
        assertEquals("● 4 s ago", text("rack.1.heard"))
        assertEquals("? --", text("rack.2.batt"), "an unknown battery is never shown as a number")
        assertTrue(text("rack.2.state").contains("SENDING"))
        assertTrue(exists("rack.bay.3") && exists("rack.bay.4"))
        assertFalse(exists("rack.1.fw"))
        assertTrue(text("rack.key").contains("measured by this app") && text("rack.key").contains("reported by the radio"))
        shot("standard")

        onNodeWithTag("rack.unit.2").performClick()
        waitForIdle()
        assertEquals("2", selected)
        onNodeWithTag("rack.bay.3").performClick()
        assertEquals(1, connects)

        more = true
        waitForIdle()
        assertEquals("◇ 2.6.11", text("rack.1.fw"))
        assertEquals("● 2 · 1 stalls", text("rack.2.drops"))
        shot("enhanced")

        prefs = prefs.copy(quality = Quality.LOW)
        waitForIdle()
        shot("low-quality")
    }

    @Test
    fun anEmptyRackOffersTheFirstBayOnly() = runDesktopComposeUiTest(width = 420, height = 700) {
        setContent {
            Surface(Modifier.testTag("host").width(400.dp)) {
                RadioRack(emptyList(), null, InstrumentPrefs(), motion = false, nowMs = now, onSelect = {}, onConnect = {})
            }
        }
        waitForIdle()
        assertEquals("RACK · 0 OF 4", text("rack.title"))
        assertTrue(exists("rack.bay.1") && exists("rack.bay.4"))
        shot("empty-phone")
    }
}
