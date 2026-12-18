package meshsurvey.ui.instruments

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import meshsurvey.core.analysis.DualLeader
import meshsurvey.core.analysis.DualPoint
import meshsurvey.core.analysis.DualScore
import meshsurvey.core.analysis.PairClass
import meshsurvey.core.model.DeliveryMode
import meshsurvey.core.model.Source
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TxStatus
import meshsurvey.ui.DualColors
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Show more GUI and Layers on both screens, with a sample run, the way DualScreen and TestScreen host them. */
@OptIn(ExperimentalTestApi::class)
class LayersRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun ComposeUiTest.exists(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.shot(name: String) =
        ImageIO.write(onNodeWithTag("host").captureToImage().toAwtImage(), "png", File(out, "layers-$name.png"))

    private val points = (0 until 24).map { i ->
        val a = i % 5 != 3; val b = i % 4 != 1
        DualPoint(1_000L * i, if (a && b) PairClass.BOTH else if (a) PairClass.MOBILE_ONLY else PairClass.REFERENCE_ONLY, 0x1234L,
            null, null, if (a) -6.0 + (i % 7) else null, if (b) -9.0 + (i % 5) else null, 0, heardA = a, heardB = b)
    }
    private val score = DualScore(aOnly = points.count { it.heardA && !it.heardB }, bOnly = points.count { it.heardB && !it.heardA },
        both = points.count { it.heardA && it.heardB }, excludedLinkGaps = 2, excludedOther = 1, points = points, pValue = 0.38,
        leader = DualLeader.NONE, dependsOnOneSender = null, verdict = "No clear leader yet", needsCoLocation = true, excludedRelayed = 3)
    private val txs = listOf(TxStatus.DELIVERED, TxStatus.DELIVERED, TxStatus.RELAY_OBSERVED, TxStatus.NO_ACK, TxStatus.DELIVERED, TxStatus.SENT)
        .mapIndexed { i, s -> TestTx(testSessionId = "s", seq = i + 1, sentMs = 60_000L * i, packetId = 0xA000L + i, toNode = 0x5e6f7081, fromNode = null,
            lat = null, lon = null, accuracyM = null, fixAgeMs = null, wantAck = true, status = s, statusMs = null,
            routingError = if (s == TxStatus.NO_ACK) "MAX_RETRANSMIT" else null, source = Source.LOCAL_RF, deliveryMode = DeliveryMode.ACKED, hopLimit = 3) }
    private val cards = listOf(RadioCard("A", "!1a2b3c4d", "TBEAM", "2.6.11", "LONG_FAST · US", "906.875 MHz (calculated, slot 20 of 104)", 30, "Bluetooth LE"),
        RadioCard("B", "!5e6f7081", null, null, null, null, null, null, note = "as this radio last heard it"))

    @Test fun showMoreGuiAddsOnlyChosenLayersOnBothScreens() = runDesktopComposeUiTest(900, 1500) {
        var settings by mutableStateOf(VisualSettings())
        setContent {
            Surface(Modifier.fillMaxSize().testTag("host")) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                    Text("Run: 24 packets · standard counts", Modifier.testTag("standard"))
                    LayerPicker(settings, Panel.COMPARE) { settings = it }
                    OptionalLayers(settings.effective(Panel.COMPARE),
                        devices = { RadioCards(cards, listOf(DualColors.a, DualColors.b)) },
                        history = { PairHistory(points.map(::heardOf), trend = false) },
                        trend = { PairHistory(points.map(::heardOf), trend = true) },
                        detail = { PairingDetails(score) })
                }
            }
        }
        // Standard: the switch is off and no layer is drawn; the run's own counts are there either way
        assertFalse(exists("layer.events")); assertTrue(exists("standard"))
        shot("compare-standard")
        onNodeWithTag("more.COMPARE").performClick(); waitForIdle()
        assertEquals(Detail.CUSTOM, settings.level)
        for (t in listOf("layer.devices", "layer.events", "layer.trend", "layer.detail")) assertTrue(exists(t), "$t shows with Show more GUI on")
        onNodeWithText("Pairing details").assertExists()
        shot("compare-more")
        // untick one layer: only it goes, and the choice is kept for the next start
        onNodeWithTag("layers.COMPARE").performClick(); waitForIdle()
        onNodeWithTag("layer.COMPARE.trend").performClick(); waitForIdle()
        assertFalse(exists("layer.trend")); assertTrue(exists("layer.events")); assertTrue(exists("standard"))
        val restarted = VisualSettings.load(settings.text())
        assertFalse(restarted.effective(Panel.COMPARE).visible(Extra.TREND))
        assertTrue(restarted.effective(Panel.COMPARE).visible(Extra.DETAIL))
        shot("compare-layers")
        // switching off hides every layer but keeps the ticks
        onNodeWithTag("more.COMPARE").performClick(); waitForIdle()
        assertFalse(exists("layer.devices")); assertFalse(settings.compare.chosen(Extra.TREND))
        assertTrue(settings.compare.chosen(Extra.DETAIL))
        println("LAYERS-RENDER: Compare: Show more GUI adds the chosen layers only, unticked layer stays off after restart")
    }

    @Test fun linkTestLayersDrawTheSessionAndWaitWithoutOne() = runDesktopComposeUiTest(900, 1300) {
        var settings by mutableStateOf(VisualSettings(level = Detail.ENHANCED))
        var session by mutableStateOf(emptyList<TestTx>())
        setContent {
            Surface(Modifier.fillMaxSize().testTag("host")) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                    LayerPicker(settings, Panel.LINK_TEST) { settings = it }
                    OptionalLayers(settings.effective(Panel.LINK_TEST),
                        devices = { RadioCards(cards, listOf(DualColors.a, DualColors.b)) },
                        history = { AckHistory(session.map { deliveryOf(it.status) }, trend = false) },
                        trend = { AckHistory(session.map { deliveryOf(it.status) }, trend = true) },
                        detail = { DeliveryDetails(session) { "12:0${it / 60_000}" } })
                }
            }
        }
        assertEquals(2, onAllNodesWithText("Waiting for test requests in this session", substring = true).fetchSemanticsNodes().size, "history and trend both wait")
        shot("linktest-empty")
        session = txs; waitForIdle()
        onNodeWithText("Destination ACKs · 3 of 6 recent requests").assertExists()
        onNodeWithText("#4 12:03 id a003 · unknown (no ack) · MAX_RETRANSMIT · hop limit 3").assertExists()
        onNodeWithText("#6 12:05 id a005 · pending · hop limit 3").assertExists()
        shot("linktest-more")
        println("LAYERS-RENDER: Link test: waiting text with no session; ACK history, trend and delivery rows from the session's requests")
    }
}
