package meshsurvey.core.toolkit

import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.toolkit.SignalDistance.Metric
import meshsurvey.core.toolkit.SignalDistance.Sample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SignalDistanceTest {
    private val site = KnownNode("meshcore", "aa11" + "0".repeat(60), "Hill", "repeater", 37.0, -122.0, 0, "contacts")
    private val twin = KnownNode("meshcore", "bb22" + "0".repeat(60), "Other", "repeater", 37.1, -122.0, 0, "contacts")
    private val known = listOf(site, twin)

    private fun obs(heard: String?, snr: Double?, lat: Double?, hops: Int? = 0, acc: Double? = 5.0, t: Long = 1) = Observation(
        sessionId = "s", receiverNode = 1, rxMs = t, nodeRxTime = null, lat = lat, lon = lat?.let { -122.0 }, accuracyM = acc, fixAgeMs = null,
        rssi = -100, snr = snr, packetId = t, fromNode = 0xabcd, toNode = 0xffffffffL, channel = 0, portnum = 3, type = PacketType.POSITION,
        status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = hops, relayByte = 0xcd, payloadLen = 10, preset = "LONG_FAST",
        region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF, heardId = heard)

    @Test fun onlyDirectReadingsWithAGoodPositionCountAndTheRestAreCounted() {
        val o = listOf(
            obs("mc:aa11", 5.0, 37.01),               // ~1.1 km north of the site
            obs("mc:aa11", 9.0, 37.01, hops = 2),     // relayed: no distance meaning
            obs("mc:aa11", 4.0, null),                // no receiver position
            obs("mc:aa11", 4.0, 37.01, acc = 500.0),  // position too rough
            obs("mc:aa11", null, 37.01),              // no SNR
            obs("mc:bb22", 1.0, 37.01),               // another site
        )
        val (s, c) = SignalDistance.samples(o, site, known, Metric.SNR)
        assertEquals(listOf(5.0), s.map { it.value })
        assertTrue(s[0].distM in 1000.0..1200.0)
        assertEquals(SignalDistance.Counts(direct = 1, relayed = 1, noPosition = 2, noValue = 1), c)
        assertEquals(listOf("Hill" to 4, "Other" to 1), SignalDistance.sites(o, known).map { it.first.name to it.second })
    }

    @Test fun ambiguousPrefixIsNeverTiedToASite() {
        val clash = KnownNode("meshcore", "aa99" + "0".repeat(60), "Clash", "repeater", 37.2, -122.0, 0, "contacts")
        assertNull(SignalDistance.site("mc:aa", known + clash))
        assertEquals("Hill", SignalDistance.site("mc:aa11", known + clash)?.name)
    }

    @Test fun binsShowATrendOnlyWithFiveReadingsAndBreakAcrossGaps() {
        fun at(d: Double, v: Double) = Sample(0, d, v, 1, "s")
        val samples = List(5) { at(100.0 + it, 10.0 - it) } +          // bin 0: 5 readings, median 8
            List(2) { at(600.0, 0.0) } +                                 // bin 1: only 2
            List(6) { at(1100.0 + it, -5.0 + it) }                       // bin 2: 6 readings
        val p = SignalDistance.plot(samples, Metric.SNR, widthM = 500.0)
        assertEquals(3, p.bins.size)
        assertEquals(8.0, p.bins[0].median); assertEquals(7.0, p.bins[0].p25); assertEquals(9.0, p.bins[0].p75)
        assertNull(p.bins[1].median); assertEquals(2, p.bins[1].count)
        assertEquals(-2.5, p.bins[2].median)
        assertTrue(p.line.startsWith("Median SNR 8 dB at 0 m–500 m, -2.5 dB at 1 km–1.5 km"), p.line)
        assertEquals(500.0, SignalDistance.widthFor(9_000.0)); assertEquals(1000.0, SignalDistance.widthFor(20_000.0))
    }
}
