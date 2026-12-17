package meshsurvey.core.toolkit

import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.toolkit.LiveSignal.Measure
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveSignalTest {
    private fun obs(t: Long, snr: Double?, rssi: Int? = -100, hops: Int? = 0) = Observation(
        sessionId = "s", receiverNode = 1, rxMs = t, nodeRxTime = null, lat = 39.1, lon = -120.9, accuracyM = null, fixAgeMs = null,
        rssi = rssi, snr = snr, packetId = t, fromNode = 0xabcd, toNode = 0xffffffffL, channel = 0, portnum = 3, type = PacketType.POSITION,
        status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = hops, relayByte = 0xcd, payloadLen = 10, preset = "LONG_FAST",
        region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF)
    private val now = 60 * 60_000L

    @Test fun keepsOnlyTheWindowOldestFirst() {
        val p = LiveSignal.points(listOf("A" to obs(now - 1_000, 3.0), "B" to obs(now - 20 * 60_000L, 1.0), "A" to obs(now - 5_000, -2.0, hops = 2)), now)
        assertEquals(listOf(now - 5_000, now - 1_000), p.map { it.tMs })
        assertFalse(p[0].direct); assertTrue(p[1].direct)
    }

    @Test fun countsEachMinuteWithTheCurrentMinuteLast() {
        val p = LiveSignal.points(listOf("A" to obs(now - 10_000, 1.0), "A" to obs(now - 20_000, 1.0), "A" to obs(now - 70_000, 1.0)), now)
        assertContentEquals(intArrayOf(0, 1, 2), LiveSignal.perMinute(p, now, minutes = 3))
    }

    @Test fun summaryAndRangeFitWhatWasHeard() {
        val p = LiveSignal.points(listOf("A" to obs(now - 1, -25.0, -140), "A" to obs(now - 2, 4.0, -90), "A" to obs(now - 3, null, null)), now)
        val s = LiveSignal.summary(p, Measure.SNR)
        assertEquals(3, s.count); assertEquals(-10.5, s.median); assertEquals(4.0, s.best); assertEquals(-25.0, s.worst)
        assertEquals(-25.0 to 12.0, LiveSignal.range(p, Measure.SNR))         // widened down to the weakest packet
        assertEquals(-140.0 to -60.0, LiveSignal.range(p, Measure.RSSI))
        assertNull(LiveSignal.summary(emptyList(), Measure.RSSI).median)
    }

    @Test fun csvCanLeaveTheSenderOut() {
        val p = LiveSignal.points(listOf("Hill, top" to obs(now - 1, 2.5, -99)), now)
        val withIds = LiveSignal.csv(p).lines()
        assertEquals("rx_ms,radio,from,snr_db,rssi_dbm,direct", withIds[0])
        assertTrue(withIds[1].startsWith("${now - 1},\"Hill, top\",!"), withIds[1])
        assertEquals("${now - 1},\"Hill, top\",2.5,-99,yes", LiveSignal.csv(p, includeIds = false).lines()[1])
    }
}
