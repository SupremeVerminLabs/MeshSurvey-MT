package meshsurvey.ui.instruments

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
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
class ArenaTest {
    private val now = 50_000_000L
    private fun obs(rx: Long, id: Long, snr: Double?, from: Long = 0x99, receiver: Long = 1) =
        Observation(sessionId = "s", receiverNode = receiver, rxMs = rx, nodeRxTime = null, lat = null, lon = null, accuracyM = null, fixAgeMs = null,
            rssi = -100, snr = snr, packetId = id, fromNode = from, toNode = 0xffffffffL, channel = 0, portnum = 3, type = PacketType.POSITION,
            status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = null, relayByte = null, payloadLen = 20,
            preset = "LONG_FAST", region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF)

    @Test fun missesCountOnlyWithinOneProtocolAndTheMatchedWindow() {
        val a = Arena.Lane("1", "Base", "MESHTASTIC", now - 20 * 60_000, listOf(obs(now - 60_000, 1, 5.0), obs(now - 30_000, 2, 3.0), obs(now - 30_000, 2, 6.0)))
        // B connected 2 minutes ago: packet 0 (5 min ago, only A) is before the matched window and is not counted against B
        val b = Arena.Lane("2", "Car", "MESHTASTIC", now - 120_000, listOf(obs(now - 59_000, 1, 1.0, receiver = 2)))
        val c = Arena.Lane("3", "MC", "MESHCORE", now - 600_000, listOf(obs(now - 10_000, 7, 2.0, receiver = 3)))
        val withOld = a.copy(obs = a.obs + obs(now - 5 * 60_000, 0, 9.0))
        val g = Arena.build(listOf(withOld, b, c), now)
        assertEquals(listOf("MESHTASTIC", "MESHCORE"), g.map { it.protocol })
        val mt = g[0]
        assertEquals(now - 120_000, mt.windowStartMs)
        assertEquals(2, mt.packets.size, "packet 0 is outside the matched window")
        assertEquals(listOf(Arena.Cell.HEARD, Arena.Cell.HEARD), mt.packets[0].cells)
        assertEquals(listOf(Arena.Cell.HEARD, Arena.Cell.MISSED), mt.packets[1].cells)
        assertEquals(6.0, mt.packets[1].snr[0], "best copy of a packet heard twice")
        assertEquals(Arena.LaneStat(2, 0, 5.0), mt.stats[0])
        assertEquals(Arena.LaneStat(1, 1, 1.0), mt.stats[1])
        assertEquals(0.5, mt.stats[1].share)
        assertFalse(g[1].comparable)
        assertNull(g[1].stats[0].medianSharedSnr, "nothing to share with")
        assertEquals(2, mt.trend[0].size)
        assertEquals(listOf<Double?>(null, 1.0), mt.trend[0], "the first minute had no packets: a gap, not a zero")
        assertEquals(listOf<Double?>(null, 0.5), mt.trend[1])
    }

    @Test fun aFullBufferMovesTheWindowSoScrolledOffPacketsArentMissed() {
        // A's buffer (cap 3 here) is full: its oldest kept packet is 60 s old, so packet 9 (90 s ago) may have scrolled off A
        val a = Arena.Lane("1", "Busy", "MESHTASTIC", now - 600_000, listOf(obs(now - 10_000, 3, 1.0), obs(now - 30_000, 2, 1.0), obs(now - 60_000, 1, 1.0)))
        val b = Arena.Lane("2", "Quiet", "MESHTASTIC", now - 600_000, listOf(obs(now - 90_000, 9, 1.0, receiver = 2), obs(now - 60_000, 1, 1.0, receiver = 2)))
        val g = Arena.build(listOf(a, b), now, cap = 3).single()
        assertEquals(now - 60_000, g.windowStartMs)
        assertEquals(0, g.stats[0].missed, "packet 9 only left A's buffer")
        assertEquals(Arena.LaneStat(1, 2, 1.0), g.stats[1])
        // not full: the window keeps the whole matched span
        assertEquals(now - 600_000, Arena.build(listOf(a, b), now, cap = 4).single().windowStartMs)
    }

    @Test fun arenaRenders() = runDesktopComposeUiTest(width = 760, height = 700) {
        val lanes = (0 until 3).map { i ->
            Arena.Lane("${i + 1}", listOf("Base", "Car", "Roof")[i], "MESHTASTIC", now - 600_000,
                (0 until 60).filter { (it + i) % (i + 3) != 0 }.map { k -> obs(now - 590_000 + k * 9_500L, k.toLong(), -15.0 + (k * 3 + i * 5) % 25, receiver = i + 1L) })
        }
        val g = Arena.build(lanes, now).single()
        setContent { Surface(Modifier.testTag("host").width(740.dp)) { Column { ArenaGroupView(g, InstrumentPrefs(), "10 MIN"); ArenaKey() } } }
        waitForIdle()
        val t = onNodeWithTag("arena.MESHTASTIC.0", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
        assertTrue(t.contains("%"), t)
        val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
        ImageIO.write(onNodeWithTag("host").captureToImage().toAwtImage(), "png", File(out, "arena.png"))
    }
}
