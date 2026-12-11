package meshsurvey.core

import meshsurvey.core.analysis.Lab
import meshsurvey.core.analysis.MeasurementGroup
import meshsurvey.core.analysis.Verdict
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TrackPoint
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LabTest {
    private val t0 = 1_764_000_000_000L
    private val sess = SurveySession("s", t0, t0 + 7_200_000, SessionStatus.ENDED, 1, "SERIAL", "2.7.15", "LONG_FAST", "US", Source.LOCAL_RF,
        frequencyMhz = 906.875)   // known settings: equipment comparisons leave out receptions whose frequency is unknown
    private fun o(from: Long, snr: Double, ms: Long, lat: Double = 45.0, lon: Double = -75.0, hops: Int = 0) =
        PredictionTest.obs(lat, lon, -100, snr).copy(fromNode = from, rxMs = ms, sessionId = "s", fixSource = "GPS", hopsAway = hops, packetId = ms)

    @Test fun beforeAfterFindsAClearImprovementAtTheSamePlaces() {
        val r = Random(1)
        fun run(offset: Double, t: Long) = (0 until 300).map { i -> o(100L + i % 10, -8.0 + offset + r.nextDouble(-1.0, 1.0), t + i * 1000L, 45.0 + (i % 30) * 0.001) }
        val card = Lab.beforeAfter(MeasurementGroup("before", run(0.0, t0), listOf(sess)), MeasurementGroup("after", run(4.0, t0 + 1_000_000), listOf(sess)))
        assertEquals(Verdict.GOOD, card.verdict, card.text())
        assertTrue(card.headline.contains("better"))
    }

    @Test fun advisorUsesDecodeLimitsAndBandwidth() {
        assertEquals(-17.5, Lab.demodLimitDb(11)); assertEquals(-7.5, Lab.demodLimitDb(7))
        val strong = (0 until 10).map { o(7, 5.0, t0 + it) }
        val a = Lab.advisor(strong, "LONG_FAST").single()
        assertEquals(22.5, a.marginDb, 1e-9)                               // 5 − (−17.5)
        // SHORT_TURBO: 500 kHz (−3 dB vs 250) and SF7 (−7.5): 5 − 3.01 + 7.5 = 9.5 dB ≥ 6 → fastest that keeps margin
        assertEquals("SHORT_TURBO", a.fastestOk)
        val weak = Lab.advisor((0 until 10).map { o(8, -14.0, t0 + it) }, "LONG_FAST").single()
        assertEquals("LONG_MODERATE", weak.fastestOk)                      // 125 kHz: +3 dB, SF11 → 6.5 dB margin
        assertTrue(Lab.advisor((0 until 10).map { o(9, -1.0, t0 + it, hops = 1) }, "LONG_FAST").isEmpty())  // relayed: not a direct link
    }

    @Test fun experimentNeedsMatchedDataAndReportsAnInterval() {
        val r = Random(2)
        val segs = listOf(Lab.Segment("A", t0, t0 + 600_000), Lab.Segment("B", t0 + 600_000, t0 + 1_200_000), Lab.Segment("A", t0 + 1_200_000, t0 + 1_800_000))
        val obs = (0 until 1800 step 3).map { s -> val inB = s in 600 until 1200
            o(200L + (s / 3) % 12, -10.0 + (if (inB) 3.0 else 0.0) + r.nextDouble(-1.5, 1.5), t0 + s * 1000L) }
        val card = Lab.experiment(obs, listOf(sess), segs)
        assertEquals(Verdict.GOOD, card.verdict, card.text())
        assertTrue(card.headline.startsWith("B is better than A by"), card.headline)
        val tooShort = Lab.experiment(obs.take(5), listOf(sess), segs)
        assertEquals(Verdict.INCONCLUSIVE, tooShort.verdict)
    }

    @Test fun antennaPatternGroupsByBearingAndNormalisesDistance() {
        // receivers 1 km north (strong) and 1 km east (weak) of the node
        val obs = (0 until 10).map { o(5, 0.0, t0 + it, lat = 45.009) } + (0 until 10).map { o(5, -12.0, t0 + 100 + it, lon = -74.9873) }
        val s = Lab.antennaPattern(obs, 5, 45.0, -75.0)
        assertEquals(10, s[0].n); assertEquals(10, s[3].n)                 // 0–30° and 90–120°
        assertEquals(0.0, s[0].normalizedDb!!, 0.2); assertEquals(-12.0, s[3].normalizedDb!!, 0.2)
    }

    @Test fun scoutFindsStopsAndRanksThem() {
        fun tp(ms: Long, lat: Double) = TrackPoint(sessionId = "s", ms = ms, lat = lat, lon = -75.0, accuracyM = 5.0, radioReady = true, source = Source.LOCAL_RF)
        val track = (0..10).map { tp(t0 + it * 30_000L, 45.0) } + (11..15).map { tp(t0 + it * 30_000L, 45.0 + (it - 10) * 0.01) } +
            (16..26).map { tp(t0 + it * 30_000L, 45.06) }
        val obs = listOf(o(1, -5.0, t0 + 60_000), o(2, -6.0, t0 + 90_000), o(1, -9.0, t0 + 17 * 30_000L))
        val stops = Lab.scoutStops(track, obs)
        assertEquals(2, stops.size)
        assertEquals(2, stops[0].nodes); assertEquals(1, stops[1].nodes)
        assertTrue(Lab.scoutCard(stops) { "site" }.headline.contains("2 nodes"))
    }

    @Test fun doctorFlagsChattyNodesAndLargeHopLimits() {
        val obs = (0 until 200).map { o(77, -5.0, t0 + it).copy(hopStart = 7) } + (0 until 10).map { o(78, -5.0, t0 + it) }
        val card = Lab.doctor(obs, 1.0) { "n$it" }
        assertTrue(card.facts.any { it.first == "n77" && it.second.contains("chatty") })
        assertTrue(card.facts.any { it.first == "n77" && it.second.contains("hop limit 7") })
        assertTrue(card.facts.none { it.first == "n78" })
    }

    @Test fun doctorRelayedShareCountsOnlyKnownHops() {
        val obs = (0 until 20).map { o(1, -5.0, t0 + it, hops = 1) } + (0 until 20).map { o(2, -5.0, t0 + 100 + it, hops = 0) } +
            (0 until 60).map { o(3, -5.0, t0 + 200 + it).copy(hopsAway = null) }
        val share = Lab.doctor(obs, 1.0) { "n$it" }.facts.single { it.first == "Relayed share" }.second
        assertTrue(share.startsWith("50 % of 40 packets"), share)
        assertTrue(share.contains("60 more had none"), share)
        val none = Lab.doctor((0 until 40).map { o(3, -5.0, t0 + it).copy(hopsAway = null) }, 1.0) { "n$it" }
        assertTrue(none.facts.single { it.first == "Relayed share" }.second.startsWith("unknown"))
    }

    @Test fun reportEscapesEverything() {
        val html = Lab.reportHtml("<x>", "now", "1", listOf(meshsurvey.core.analysis.ResultCard("t", "a<b>", Verdict.GOOD, listOf("k" to "<script>"))))
        assertTrue(!html.contains("<script>") && html.contains("&lt;script&gt;") && html.startsWith("<!DOCTYPE html>"))
    }
}
