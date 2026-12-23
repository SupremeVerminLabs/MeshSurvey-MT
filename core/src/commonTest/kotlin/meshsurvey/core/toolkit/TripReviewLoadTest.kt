package meshsurvey.core.toolkit

import meshsurvey.core.PredictionTest
import meshsurvey.core.map.Grid
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The shared Trip review / debrief loader reads only earlier data near the session, but still knows senders heard anywhere. */
class TripReviewLoadTest {
    private val grid = Grid(250.0)
    private fun session(id: String, start: Long) =
        SurveySession(id, start, start + 1_000_000, SessionStatus.ENDED, 1, null, null, "LONG_FAST", "US", Source.LOCAL_RF)
    private fun tp(s: String, ms: Long, lat: Double, lon: Double = -122.0) =
        TrackPoint(sessionId = s, ms = ms, lat = lat, lon = lon, accuracyM = 5.0, radioReady = true, source = Source.LOCAL_RF)

    @Test fun trackBboxUsesTheSameAreaAsObservations() {
        val store = SqlStore(testDriver())
        store.insertSession(session("a", 0))
        store.insertTrack(tp("a", 1, 37.0)); store.insertTrack(tp("a", 2, 38.0)); store.insertTrack(tp("a", 3, 37.0, lon = -120.0))
        val box = doubleArrayOf(36.9, 37.1, -122.1, -121.9)
        assertEquals(listOf(1L), store.track(bbox = box).map { it.ms })
        assertEquals(3, store.track().size)
    }

    @Test fun loadLimitsEarlierDataToTheAreaButKeepsEarlierSenders() {
        val store = SqlStore(testDriver())
        store.insertSession(session("old", 0)); store.insertSession(session("new", 10_000_000))
        // Earlier: one point beside the new route, one 100 km away; a node heard only far away.
        store.insertTrack(tp("old", 1_000, 37.0021)); store.insertTrack(tp("old", 2_000, 38.0))
        store.insertObservation(PredictionTest.obs(38.0, -122.0, -100).copy(sessionId = "old", rxMs = 2_000, fromNode = 0x1234))
        // This session: two points, heard 0x1234 and a new node.
        store.insertTrack(tp("new", 10_001_000, 37.0)); store.insertTrack(tp("new", 10_002_000, 37.001))
        store.insertObservation(PredictionTest.obs(37.0, -122.0, -100).copy(sessionId = "new", rxMs = 10_001_000, packetId = 2, fromNode = 0x1234))
        store.insertObservation(PredictionTest.obs(37.0, -122.0, -100).copy(sessionId = "new", rxMs = 10_001_500, packetId = 3, fromNode = 0x5678))
        val l = TripReview.load(store, grid, store.sessions().first { it.id == "new" })
        assertEquals(2, l.track.size); assertEquals(2, l.obs.size)
        assertEquals(listOf(1_000L), l.beforeTrack.map { it.ms })   // the far one is not read
        assertEquals(0, l.beforeObs.size)
        assertEquals(setOf(0x1234L), l.earlierNodes)                // but its sender still counts as heard before

        val d = SurveyDebrief.build(grid, TripReview.review(grid, 10_000_000, 11_000_000, l.track, l.obs, l.beforeTrack, l.beforeObs),
            l.track, l.obs, l.beforeTrack, l.beforeObs, l.earlierNodes)
        assertEquals(1, d.events.count { it.kind == SurveyDebrief.EventKind.NEW_NODE })
    }

    @Test fun noPositionsMeansNoArea() {
        assertNull(TripReview.areaAround(grid, emptyList(), listOf(PredictionTest.obs(0.0, 0.0, -100).copy(lat = null))))
    }
}
