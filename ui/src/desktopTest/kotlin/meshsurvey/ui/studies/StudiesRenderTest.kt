package meshsurvey.ui.studies

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.plan.LinkPlan
import meshsurvey.core.toolkit.CompareFeed
import meshsurvey.core.toolkit.NetSim
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Each moving study, drawn from fixed sample records: it moves when playing, stands still with reduced motion, and Play / Pause
 * works. A frame of each is saved so the build log shows what it looks like.
 */
@OptIn(ExperimentalTestApi::class)
class StudiesRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun ImageBitmap.px() = IntArray(width * height).also { readPixels(it) }
    private fun ComposeUiTest.step(ms: Long) { mainClock.advanceTimeBy(ms); waitForIdle() }

    /** Draws [content] playing: two moments must differ; Pause freezes it; with [stillToo] the reduced-motion copy never moves. */
    private fun check(name: String, tag: String, content: @Composable (still: Boolean) -> Unit) {
        runDesktopComposeUiTest(900, 760) {
            mainClock.autoAdvance = false
            setContent { Box(Modifier.fillMaxWidth().padding(8.dp)) { content(false) } }
            step(1_200)
            val a = onNodeWithTag("$tag.canvas").captureToImage()
            step(1_700)
            val frame = onNodeWithTag(tag).captureToImage()
            ImageIO.write(frame.toAwtImage(), "png", File(out, "study-$name.png"))
            val b = onNodeWithTag("$tag.canvas").captureToImage()
            assertFalse(a.px().contentEquals(b.px()), "$name moves while playing")
            onNodeWithTag("$tag.play").performClick()
            step(100)
            val p1 = onNodeWithTag("$tag.canvas").captureToImage().px()
            step(1_500)
            assertTrue(p1.contentEquals(onNodeWithTag("$tag.canvas").captureToImage().px()), "$name stops on Pause")
        }
        runDesktopComposeUiTest(900, 760) {
            mainClock.autoAdvance = false
            setContent { Box(Modifier.fillMaxWidth().padding(8.dp)) { content(true) } }
            step(300)
            val s1 = onNodeWithTag("$tag.canvas").captureToImage().px()
            step(2_000)
            assertTrue(s1.contentEquals(onNodeWithTag("$tag.canvas").captureToImage().px()), "$name stays still with reduced motion")
            onNodeWithTag("$tag.play").performClick()                 // Play still works for someone who wants it
            step(100)
            val m1 = onNodeWithTag("$tag.canvas").captureToImage().px()
            step(1_500)
            assertFalse(m1.contentEquals(onNodeWithTag("$tag.canvas").captureToImage().px()), "$name plays on request")
        }
        println("STUDY-RENDER $name: moves, pauses, still for reduced motion, plays on request")
    }

    private fun obs(rx: Long, snr: Double?, direct: Boolean = true) =
        Observation(sessionId = "s", receiverNode = 1, rxMs = rx, nodeRxTime = null, lat = 45.0, lon = -75.0, accuracyM = 5.0, fixAgeMs = 0,
            rssi = -100, snr = snr, packetId = rx, fromNode = 0xabcd + (rx % 7), toNode = 0xffffffffL, channel = 0, portnum = 3,
            type = PacketType.POSITION, status = RxStatus.DECODED, hopStart = 3, hopLimit = if (direct) 3 else 1, hopsAway = null, relayByte = null,
            payloadLen = 20, preset = "LONG_FAST", region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF)

    @Test fun waterfall() {
        val now = 50_000_000L
        val list = (0 until 400).map { i -> obs(now - i * 2_200L, -4.0 + 6 * sin(i / 9.0) + (i % 5), direct = i % 6 != 0) }
        val w = Waterfall.build(list, now)
        check("waterfall", "studyWaterfall") { still -> WaterfallStudy(w, still) }
    }

    @Test fun outage() {
        fun n(id: Int, lat: Double, lon: Double) = NetSim.Node(id, "Hill $id", lat, lon)
        val nodes = listOf(n(1, 45.00, -75.00), n(2, 45.02, -74.97), n(3, 45.00, -74.93), n(4, 44.97, -74.90), n(5, 44.99, -74.86),
            n(6, 44.96, -74.95), n(7, 45.03, -74.88))
        fun l(a: Int, b: Int, m: Double = 8.0) = NetSim.Link(a, b, 3.0, 120.0, m, m, false)
        val links = listOf(l(1, 2), l(2, 3), l(3, 4), l(4, 5), l(1, 6, 2.0), l(6, 4, 2.0), l(3, 7), l(7, 5, 1.0))
        val r = Outage.run(nodes, links, 1, 7, removed = 3)
        check("outage", "studyOutage") { still -> OutageStudy(nodes, links, r, still) }
    }

    @Test fun split() {
        val ev = (0 until 24).map { i ->
            when (i % 5) {
                0, 1 -> CompareFeed.Event(i * 1000L, a = true, b = true, snrA = 2.0, snrB = 1.0)
                2 -> CompareFeed.Event(i * 1000L, a = true, b = false, snrA = -3.0, snrB = null)
                3 -> CompareFeed.Event(i * 1000L, a = false, b = true, snrA = null, snrB = -6.0)
                else -> CompareFeed.Event(i * 1000L, a = true, b = false, snrA = 1.0, snrB = null, leftOut = meshsurvey.core.analysis.PairClass.entries.first())
            }
        }
        val cells = Split.cells(ev)
        check("split", "studySplit") { still -> SplitStudy(cells, "A · RAK", "B · Heltec", still, downtime = "A 0 drop(s), 0 stall(s); B 1 drop(s), 1 stall(s) for 40 s") }
    }

    @Test fun ridge() {
        val a = LinkPlan.End("Home", 45.0, -75.0, "test"); val b = LinkPlan.End("Ridge site", 45.0, -74.94, "test")
        val r = LinkPlan.run(LinkPlan.Request(a, b, 6.0, 4.0, 915.0), meshsurvey.core.plan.Elevation { _, lon ->
            300.0 + 70.0 * maxOf(0.0, 1 - abs(lon + 74.965) / 0.012) + 10 * sin(lon * 900)
        })
        val need = RidgeSweep.neededHeightB(r)
        val frames = RidgeSweep.heights(r, need).map { RidgeSweep.at(r, it) }
        check("ridge", "studyRidge") { still -> RidgeStudy(r, frames, need, still) }
    }

    @Test fun winterSun() {
        val d = WinterDay.run(3.0, 0.6, 2.2, 2.4, 9.0, 38.9, false)
        check("winter-sun", "studyWinterSun") { still -> WinterSunStudy(d, still) }
    }

    @Test fun skyline() {
        val t = Skyline.targets(45.0, -75.0, listOf("S1" to (45.05 to -74.95), "S2" to (44.97 to -75.08), "S3" to (45.02 to -75.1)), listOf(1L, 2L, 3L))
        check("skyline", "studySkyline") { still -> SkylineStudy(t, heading = null, fixAgeS = 12, still = still) }
    }

    @Test fun trailSeeksWhereItIsTappedAndShowsGpsGaps() = runDesktopComposeUiTest(900, 200) {
        val from = 0L; val to = 3_600_000L
        val track = (0..3_600 step 20).filter { it !in 1_200..1_900 }.map { TrackPoint(sessionId = "s", ms = it * 1000L, lat = 45.0, lon = -75.0,
            accuracyM = 5.0, radioReady = true, source = Source.LOCAL_RF) }
        val r = Trail.build(track, (0 until 120).map { obs(it * 30_000L, -6.0 + (it % 13)) }, from, to)
        var seek = -1L
        setContent { Box(Modifier.fillMaxWidth().padding(8.dp)) { TrailStrip(r, 1_000_000L, { seek = it }) } }
        waitForIdle()
        ImageIO.write(onNodeWithTag("studyTrail").captureToImage().toAwtImage(), "png", File(out, "study-trail.png"))
        onNodeWithTag("studyTrail").performClick()                    // the middle of the strip: half way through the day
        waitForIdle()
        assertTrue(abs(seek - to / 2) < to / 20, "tapping the middle seeks to the middle: $seek")
        assertTrue(r.gaps.any { it.fromMs <= 1_500_000L && it.toMs >= 1_500_000L })
        println("STUDY-RENDER trail: tap seeks the replay; GPS gap present")
    }
}
