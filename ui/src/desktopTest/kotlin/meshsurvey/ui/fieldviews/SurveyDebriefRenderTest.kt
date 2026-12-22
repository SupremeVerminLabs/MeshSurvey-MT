package meshsurvey.ui.fieldviews

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import meshsurvey.core.map.Grid
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.toolkit.SurveyDebrief
import meshsurvey.core.toolkit.TripReview
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/** The survey debrief on desktop for a synthetic 20-minute drive with one radio gap. */
@OptIn(ExperimentalTestApi::class)
class SurveyDebriefRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun androidx.compose.ui.semantics.SemanticsNode.allText(): String =
        (config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + children.map { it.allText() }).joinToString(" ")
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString(" | ") { it.allText() }

    private val grid = Grid(250.0)
    private fun tp(i: Int, ready: Boolean = true): TrackPoint = TrackPoint(sessionId = "s", ms = i * 10_000L, lat = 38.90 + i * 0.0006,
        lon = -120.80 + 0.002 * sin(i / 9.0), accuracyM = 5.0, radioReady = ready, source = Source.LOCAL_RF)
    private val track: List<TrackPoint> = (0 until 120).map { tp(it, ready = it !in 60..80) }
    private fun o(i: Int, snr: Double, from: Long = 0xabcd): Observation = Observation(sessionId = "s", receiverNode = 1, rxMs = i * 10_000L + 1, nodeRxTime = null,
        lat = track[i].lat, lon = track[i].lon, accuracyM = 5.0, fixAgeMs = 0, rssi = -100, snr = snr, packetId = i.toLong(), fromNode = from,
        toNode = 0xffffffffL, channel = 0, portnum = 3, type = PacketType.POSITION, status = RxStatus.DECODED, hopStart = 3, hopLimit = 3,
        hopsAway = 0, relayByte = 0xcd, payloadLen = 10, preset = "LONG_FAST", region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF)
    private val obs: List<Observation> = (0 until 120).filter { it !in 60..80 && it % 2 == 0 }.map { o(it, 6 - it / 8.0) } + o(100, 22.0, from = 0x77)

    @Test fun debriefShowsTheParts() = runDesktopComposeUiTest(width = 1280, height = 1900) {
        val review = TripReview.review(grid, 0, 1_200_000, track, obs, emptyList(), emptyList())
        val d = SurveyDebrief.build(grid, review, track, obs, emptyList(), emptyList())
        setContent { SurveyDebriefContent(d, "2026-12-22 06:00 · LONG_FAST", track, 250, false, true, {}, { _, _ -> }, {}, Modifier.fillMaxSize()) }
        waitForIdle()
        val ro = text("db.readout"); val follow = text("db.follow"); val gaps = text("db.gaps")
        println("DEBRIEF: $ro || $gaps || $follow || ${text("db.events")}")
        assertTrue("receptions" in ro, ro)
        assertTrue("Radio not ready" in gaps, gaps)
        assertTrue("Drive the stretch" in follow, follow)
        ImageIO.write(onNodeWithTag("db").captureToImage().toAwtImage(), "png", File(out, "survey-debrief.png"))
    }

    @Test fun phoneWithNothingReceived() = runDesktopComposeUiTest(width = 400, height = 1500) {
        val review = TripReview.review(grid, 0, 1_200_000, track, emptyList(), emptyList(), emptyList())
        val d = SurveyDebrief.build(grid, review, track, emptyList(), emptyList(), emptyList())
        setContent { SurveyDebriefContent(d, "", track, 250, false, false, {}, { _, _ -> }, {}, Modifier.fillMaxSize()) }
        waitForIdle()
        assertTrue("Nothing was received" in text("db.readout"))
        ImageIO.write(onNodeWithTag("db").captureToImage().toAwtImage(), "png", File(out, "survey-debrief-phone-empty.png"))
    }
}
