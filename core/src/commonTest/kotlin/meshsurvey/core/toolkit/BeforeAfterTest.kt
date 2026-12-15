package meshsurvey.core.toolkit

import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.toolkit.BeforeAfter.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BeforeAfterTest {
    private fun obs(heard: String?, snr: Double?, rssi: Int? = -100, t: Long = 0) = Observation(
        sessionId = "s", receiverNode = 1, rxMs = t, nodeRxTime = null, lat = null, lon = null, accuracyM = null, fixAgeMs = null,
        rssi = rssi, snr = snr, packetId = t, fromNode = 0xabcd, toNode = 0xffffffffL, channel = 0, portnum = 3, type = PacketType.POSITION,
        status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = 0, relayByte = 0xcd, payloadLen = 10, preset = "LONG_FAST",
        region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF, heardId = heard)
    private val wb = BeforeAfter.Window(0, 15 * 60_000L)
    private val wa = BeforeAfter.Window(20 * 60_000L, 35 * 60_000L)
    private fun many(id: String, snr: Double, n: Int = 4, rssi: Int = -100) = List(n) { i -> obs(id, snr + (i % 2) * 0.5, rssi) }

    @Test fun aBetterAntennaShowsAsBetterOnTheSameTransmitters() {
        val before = many("mt:!a", -5.0) + many("mt:!b", 2.0) + many("mc:c1", -10.0) + many("mt:~d", 0.0)
        val after = many("mt:!a", -1.0, rssi = -95) + many("mt:!b", 5.0) + many("mc:c1", -7.0) + many("mt:~d", 0.4)
        val r = BeforeAfter.compare(wb, wa, before, after)
        assertEquals(Verdict.BETTER, r.verdict)
        assertEquals(4, r.common.size); assertEquals(3, r.improved); assertEquals(0, r.worsened)
        assertEquals(3.0, r.medianDeltaSnr!!, 1e-9)       // deltas 4, 3, 3, 0.4 -> median 3
        assertEquals("mt:!a", r.common.first().heardId)  // biggest change first
        assertTrue(r.headline().startsWith("Better after: +3.0 dB"))
    }

    @Test fun smallChangesAreTheSameAndWorseIsWorse() {
        val before = many("a", 0.0) + many("b", 0.0) + many("c", 0.0)
        assertEquals(Verdict.SAME, BeforeAfter.compare(wb, wa, before, many("a", 0.5) + many("b", -0.5) + many("c", 0.8)).verdict)
        val worse = BeforeAfter.compare(wb, wa, before, many("a", -3.0) + many("b", -2.0) + many("c", 0.0))
        assertEquals(Verdict.WORSE, worse.verdict); assertEquals(2, worse.worsened)
        // two of three up by more than 1 dB carries it even with one weaker
        val mixed = BeforeAfter.compare(wb, wa, before, many("a", 3.0) + many("b", -3.0) + many("c", 1.5))
        assertEquals(Verdict.BETTER, mixed.verdict)      // 2 of 3 up by more than 1 dB, median +1.5
    }

    @Test fun needsThreeTransmittersHeardThreeTimesInBoth() {
        val before = many("a", 0.0) + many("b", 0.0) + many("c", 0.0, n = 2) + listOf(obs(null, 1.0), obs("e", null, null))
        val after = many("a", 4.0) + many("b", 4.0) + many("c", 4.0) + many("new", 1.0)
        val r = BeforeAfter.compare(wb, wa, before, after)
        assertEquals(Verdict.NOT_ENOUGH, r.verdict)
        assertEquals(listOf("c", "new"), r.onlyAfter)    // c heard only twice before
        assertTrue(r.headline().contains("2 of 3"))
        assertNull(BeforeAfter.median(emptyList()))
    }

    @Test fun cautionsSayWhenTheWindowsAreShortOrTrafficChanged() {
        val short = BeforeAfter.compare(BeforeAfter.Window(0, 5 * 60_000L), wa, many("a", 0.0, n = 30), many("a", 0.0, n = 3))
        val c = short.cautions()
        assertTrue(c.any { it.contains("under 10 minutes") }); assertTrue(c.any { it.contains("Traffic changed") })
    }
}
