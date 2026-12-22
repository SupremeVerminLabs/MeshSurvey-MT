package meshsurvey.core.toolkit

import meshsurvey.core.PredictionTest
import meshsurvey.core.map.Grid
import meshsurvey.core.model.Observation
import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SurveyDebriefTest {
    private val grid = Grid(250.0)
    private fun tp(ms: Long, lat: Double, ready: Boolean = true): TrackPoint =
        TrackPoint(sessionId = "s", ms = ms, lat = lat, lon = -122.0, accuracyM = 5.0, radioReady = ready, source = Source.LOCAL_RF)
    private fun o(ms: Long, lat: Double, snr: Double, from: Long = 0xabcd): Observation =
        PredictionTest.obs(lat, -122.0, -100, snr).copy(rxMs = ms, packetId = ms, fromNode = from)

    // Three squares 1.1 km apart: a strong one (5 receptions), a weak one (4), a thin one (1); then a radio gap over a fourth.
    private val track: List<TrackPoint> = listOf(tp(0, 37.000), tp(60_000, 37.010), tp(120_000, 37.020), tp(200_000, 37.030, ready = false), tp(400_000, 37.031))
    private val obs: List<Observation> = List(5) { o(1_000L + it, 37.000, 8.0 + it) } + o(1_006, 37.000, 24.0) +
        List(4) { o(61_000L + it, 37.010, -12.0) } + o(121_000, 37.020, -5.0, from = 0x1234)

    private fun build(before: List<Observation> = listOf(o(0, 36.9, 1.0))): SurveyDebrief.Debrief {
        val review = TripReview.review(grid, 0, 400_000, track, obs, emptyList(), before)
        return SurveyDebrief.build(grid, review, track, obs, emptyList(), before)
    }

    @Test fun strongestWeakestAndThinNeedEnoughSamples() {
        val d = build()
        assertEquals(37.000, d.strongest.first().lat, 0.002)
        assertEquals(10.5, d.strongest.first().medianSnr!!)     // 8, 9, 10, 11, 12, 24
        assertEquals(-12.0, d.weakest.first().medianSnr!!)
        assertEquals(1, d.thin.size); assertEquals(1, d.thin.first().count)
        assertTrue(d.strongest.none { it.count < SurveyDebrief.MIN_SAMPLES })
        assertTrue("Best square median +10.5 dB, weakest −12.0 dB" in d.headline, d.headline)
    }

    @Test fun gapSquaresAreUnknownAndFollowUpsSayWhatToDo() {
        val d = build()
        assertEquals(1, d.review.gaps.size)
        assertEquals(1, d.gapSquares.size)
        assertEquals(37.030, d.gapSquares.first().first, 0.002)
        assertTrue(d.followUps.first().text.startsWith("Drive the stretch"), d.followUps.first().text)
        assertTrue(d.followUps.any { "heard only 1 time" in it.text })
        assertTrue(d.unexplored.isNotEmpty())
    }

    @Test fun unusualEvents() {
        val d = build()
        assertTrue(d.events.any { it.kind == SurveyDebrief.EventKind.STRONG_OUTLIER && "+24.0 dB" in it.text }, d.events.toString())
        // 0xabcd was heard before this trip; 0x1234 is new.
        assertEquals(listOf("First time this device heard node 00001234 (1 reception)."), d.events.filter { it.kind == SurveyDebrief.EventKind.NEW_NODE }.map { it.text })
    }

    @Test fun nothingReceivedSaysSoPlainly() {
        val review = TripReview.review(grid, 0, 400_000, track, emptyList(), emptyList(), emptyList())
        val d = SurveyDebrief.build(grid, review, track, emptyList(), emptyList(), emptyList())
        assertTrue(d.headline.startsWith("Nothing was received"))
        assertTrue(d.strongest.isEmpty() && d.cells.isEmpty())
    }
}
