package meshsurvey.ui.instruments

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WaterfallHudTest {
    private val now = 10_000_000L
    private fun obs(rx: Long, rssi: Int?, snr: Double?, direct: Boolean = true, from: Long = 0xabcd, id: Long = rx, receiver: Long = 1) =
        Observation(sessionId = "s", receiverNode = receiver, rxMs = rx, nodeRxTime = null, lat = 45.0, lon = -75.0, accuracyM = 5.0, fixAgeMs = 0,
            rssi = rssi, snr = snr, packetId = id, fromNode = from, toNode = 0xffffffffL, channel = 0, portnum = 3, type = PacketType.POSITION,
            status = RxStatus.DECODED, hopStart = 3, hopLimit = if (direct) 3 else 1, hopsAway = null, relayByte = null, payloadLen = 20,
            preset = "LONG_FAST", region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF)

    @Test fun waterfallRowsNewestFirstAndOnePacketHeardTwiceCountsOnce() {
        val list = listOf(
            0 to obs(now - 1_000, -90, 5.0),
            1 to obs(now - 1_200, -101, -3.0, id = now - 1_000, receiver = 2),   // same packet, second radio
            0 to obs(now - 7_000, -120, -15.0, direct = false),
            0 to obs(now - 8_000, null, 1.0),                                    // counted, not drawn
            0 to obs(now - 6 * 60_000, -80, 2.0),                                // outside 5 min
        )
        val w = PacketWaterfall.build(list, now, airtime = { 100.0 })
        assertEquals(60, w.rows.size)
        assertEquals(2, w.rows[0].marks.size, "every copy gets a mark")
        assertEquals(1, w.rows[0].packets, "one packet on the air")
        assertEquals(100.0, w.rows[0].airtimeMs)
        assertFalse(w.rows[1].marks.single().direct)
        assertEquals(3, w.packets); assertEquals(1, w.noRssi)
        assertEquals(100.0 * 300 / 300_000, w.busyPct, 1e-9)
        val long = PacketWaterfall.build(list, now, PacketWaterfall.Span.LONG)
        assertEquals(4, long.packets)
        assertEquals(0f, PacketWaterfall.x(-150)); assertEquals(1f, PacketWaterfall.x(-10))
        assertEquals(Color(0xFF8A9A92), PacketWaterfall.snrColor(null))
    }

    private fun fix(t: Long, lat: Double, lon: Double, acc: Double? = 4.0, alt: Double? = 812.0) =
        Fix(lat, lon, acc, alt, t, t, FixSource.GPS)

    @Test fun speedAndCourseComeOnlyFromRealMovement() {
        val a = fix(now, 38.9, -120.8)
        assertEquals(null to null, Hud.motion(null, a))
        assertEquals(0.0 to null, Hud.motion(a, fix(now + 5_000, 38.90001, -120.8)), "about 1 m: stopped")
        val (v, c) = Hud.motion(a, fix(now + 10_000, 38.9009, -120.8))      // ~100 m north in 10 s
        assertTrue(v!! in 9.5..10.5, "$v"); assertTrue(c!! < 1 || c > 359, "$c")
        assertEquals(null to null, Hud.motion(a, fix(now + 120_000, 38.91, -120.8)), "gap too long")
        assertEquals("NE", Hud.compassPoint(40.0)); assertEquals("N", Hud.compassPoint(350.0))
    }

    @Test fun hudReadingsSayWhereEachValueComesFromAndUnknownIsNeverZero() {
        val i = HudInput(compassDeg = 271.6, speedMps = 10.0, courseDeg = 5.0, altitudeM = 812.4, accuracyM = 3.6, fixAgeMs = 2_000,
            radiosReady = 1, radiosTotal = 2, packetsLastMin = 7, lastRssi = -96, lastSnr = 4.25, recording = Recording.ON)
        val r = Hud.readings(i, HudItem.entries.toList()).associateBy { it.key }
        assertEquals("272° W", r["heading"]!!.value); assertEquals("Heading (compass)", r["heading"]!!.label)
        assertEquals("Heading (magnetic, no GPS fix)", Hud.readings(i.copy(compassMagnetic = true), listOf(HudItem.HEADING)).single().label)
        assertEquals("36 km/h", r["speed"]!!.value)
        assertEquals("812 m", r["elevation"]!!.value)
        assertEquals("±4 m", r["gps"]!!.value)
        assertEquals("1 of 2 ready", r["radios"]!!.value)
        assertEquals("-96 dBm · 4.3 dB", r["signal"]!!.value)
        assertEquals("REC", r["recording"]!!.value)
        assertEquals("22 mph", Hud.readings(i.copy(imperial = true), listOf(HudItem.SPEED)).single().value)
        val none = Hud.readings(HudInput(), HudItem.entries.toList()).associateBy { it.key }
        for (k in listOf("heading", "speed", "elevation", "signal")) assertEquals(Origin.UNKNOWN, none[k]!!.origin, k)
        assertEquals("No fix", none["gps"]!!.value)
        val stale = Hud.readings(i.copy(compassDeg = null, fixAgeMs = 40_000), listOf(HudItem.HEADING, HudItem.SPEED, HudItem.GPS))
        assertEquals(Origin.UNKNOWN, stale[0].origin, "a stale GPS track gives no heading")
        assertEquals(Origin.UNKNOWN, stale[1].origin)
        assertEquals("Stale 40 s", stale[2].value)
        assertEquals(Hud.standard, Hud.items(InstrumentPrefs()))
        assertEquals(listOf(HudItem.SPEED), Hud.items(InstrumentPrefs(hudItems = listOf("speed", "nonsense"))))
    }

    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun ComposeUiTest.text(tag: String) =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ") { it.text }
    private fun ComposeUiTest.shot(name: String) =
        ImageIO.write(onNodeWithTag("host").captureToImage().toAwtImage(), "png", File(out, "$name.png"))

    @Test fun waterfallAndHudRender() = runDesktopComposeUiTest(width = 760, height = 1500) {
        val list = (0 until 240).map { k ->
            val r = (k * 37) % 300_000L
            (k % 2) to obs(now - r, -125 + (k * 13) % 80, -18.0 + (k * 7) % 30, direct = k % 3 != 0, id = k.toLong())
        }
        val w = PacketWaterfall.build(list, now)
        val input = HudInput(courseDeg = 92.0, speedMps = 12.0, altitudeM = 790.0, accuracyM = 3.0, fixAgeMs = 1_000,
            radiosReady = 2, radiosTotal = 2, packetsLastMin = 14, lastRssi = -101, lastSnr = -2.5, recording = Recording.ON)
        setContent {
            Surface(Modifier.testTag("host").width(740.dp)) {
                Column {
                    PacketWaterfallView(w, InstrumentPrefs(), {})
                    HudView(input, InstrumentPrefs(), sunlight = true, Color.Black, Color.White, Color.Gray, Color.Green, Color.Red)
                }
            }
        }
        waitForIdle()
        assertEquals("Built from received packets, not a spectrum scan.", text("waterfall.source"))
        assertTrue(text("waterfall.packets").startsWith("● 240 packets"))
        assertEquals("92° E", text("hud.heading"))
        assertEquals("43 km/h", text("hud.speed"))
        assertEquals("REC", text("hud.recording"))
        shot("waterfall-hud")
    }
}
