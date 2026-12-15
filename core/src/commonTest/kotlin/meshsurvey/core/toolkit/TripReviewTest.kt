package meshsurvey.core.toolkit

import meshsurvey.core.map.Grid
import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TripReviewTest {
    private val grid = Grid(250.0)
    private fun tp(ms: Long, lat: Double, acc: Double = 5.0, ready: Boolean = true) =
        TrackPoint(sessionId = "s", ms = ms, lat = lat, lon = -122.0, accuracyM = acc, radioReady = ready, source = Source.LOCAL_RF)

    @Test fun distanceSkipsJumpsAndRoughFixesAndGapsAreFound() {
        // 0.001° lat ≈ 111 m, one fix every 10 s: about 11 m/s
        val t = List(10) { tp(it * 10_000L, 37.0 + it * 0.001) } +
            tp(100_000L, 38.0) +                                   // a 100 km jump: left out
            tp(110_000L, 37.010, acc = 200.0) +                    // rough fix: not used for distance
            tp(400_000L, 37.011)                                   // radio back after a gap
        val r = TripReview.review(grid, 0, 400_000L, t, emptyList(), emptyList(), emptyList())
        assertTrue(r.distanceM in 1150.0..1300.0, "${r.distanceM}")   // 9 steps + the step after the gap
        assertEquals(1, r.gpsJumps)
        assertEquals(listOf(TripReview.Gap(110_000L, 400_000L)), r.gaps)
        assertEquals(12.0 / 13, r.usableGpsShare!!, 1e-9)
    }

    @Test fun newSquaresAreOnlyTheOnesNeverVisitedBefore() {
        val before = listOf(tp(0, 37.0))
        val trip = listOf(tp(1_000, 37.0), tp(2_000, 37.01), tp(3_000, 37.02))
        val r = TripReview.review(grid, 1_000, 3_000, trip, emptyList(), before, emptyList())
        assertEquals(3, r.squares); assertEquals(2, r.newSquares)
        val again = TripReview.review(grid, 1_000, 3_000, listOf(tp(1_000, 37.0)), emptyList(), before, emptyList())
        assertTrue(again.lines.any { it.startsWith("Every square was visited before") })
    }
}
