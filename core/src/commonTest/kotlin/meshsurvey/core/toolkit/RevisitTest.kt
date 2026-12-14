package meshsurvey.core.toolkit

import meshsurvey.core.map.Grid
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.toolkit.Revisit.Reason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RevisitTest {
    private val grid = Grid(250.0)
    private val day = 86_400_000L
    private val now = 100 * day
    private fun lat(i: Int) = 37.0 + i * 0.01
    private fun o(i: Int, t: Long, s: String) = Observation(
        sessionId = s, receiverNode = 1, rxMs = t, nodeRxTime = null, lat = lat(i), lon = -122.0, accuracyM = 5.0, fixAgeMs = null,
        rssi = -100, snr = 1.0, packetId = t, fromNode = 1, toNode = 0xffffffffL, channel = 0, portnum = 3, type = PacketType.POSITION,
        status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = 0, relayByte = 0, payloadLen = 10, preset = "LF",
        region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF, heardId = "mc:aa")
    private fun tp(i: Int, t: Long, s: String?, ready: Boolean = true) =
        TrackPoint(sessionId = s, ms = t, lat = lat(i), lon = -122.0, accuracyM = 5.0, radioReady = ready, source = Source.LOCAL_RF)
    private fun key(i: Int) = grid.key(lat(i), -122.0)
    private fun rank(obs: List<Observation>, track: List<TrackPoint>) = Revisit.rank(grid, obs, track, now, 30, 37.0, -122.0, 50_000.0)

    @Test fun parkedPacketsCountAsOneVisitAndWellCoveredSquaresAreLeftOut() {
        val parked = List(200) { o(0, now - day + it, "s1") }                          // one visit, lots of packets
        val wellCovered = listOf("a", "b", "c").map { o(1, now - day, it) }              // three visits, heard yesterday
        val r = rank(parked + wellCovered, emptyList())
        val c = r.single { it.key == key(0) }
        assertEquals(1, c.visits); assertEquals(200, c.receptions); assertEquals(listOf(Reason.ONE_VISIT), c.reasons)
        assertTrue(r.none { it.key == key(1) })
    }

    @Test fun lastVisitAndLastReceptionAreKeptApartAndRanked() {
        val obs = listOf(o(2, now - 60 * day, "old"))
        val track = listOf(tp(2, now - day, "new"), tp(3, now - day, "x"), tp(4, now - day, null, ready = false))
        val r = rank(obs, track)
        val heardLongAgo = r.single { it.key == key(2) }
        assertEquals(2, heardLongAgo.visits); assertEquals(now - day, heardLongAgo.lastVisitMs); assertEquals(now - 60 * day, heardLongAgo.lastHeardMs)
        assertEquals(listOf(Reason.HEARD_LONG_AGO), heardLongAgo.reasons)
        assertEquals(listOf(Reason.ONE_VISIT, Reason.NOTHING_HEARD), r.first().reasons)  // square 3 ranks first
        assertTrue(r.none { it.key == key(4) })                                           // radio not ready: not a visit
    }

    @Test fun outsideTheAreaIsIgnoredAndTheSavedListRoundTrips() {
        val far = o(0, now, "s").copy(lat = 38.5)
        assertTrue(Revisit.rank(grid, listOf(far), emptyList(), now, 30, 37.0, -122.0, 5_000.0).isEmpty())
        val l = listOf(37.1 to -122.2, 37.3 to -121.9)
        assertEquals(l, Revisit.decode(Revisit.encode(l))); assertEquals(emptyList(), Revisit.decode("junk;;1,x"))
    }

    @Test fun predictionDisagreementRanksUpButWeakEvidenceDoesNot() {
        // two visits each, heard yesterday: nothing to go back for on its own
        val obs = listOf(o(5, now - day, "a"), o(5, now - day, "b"), o(6, now - day, "a"), o(6, now - day, "b"))
        assertTrue(rank(obs, emptyList()).isEmpty())
        val cmp = mapOf(key(5) to meshsurvey.core.map.PredictionCompare.CellClass.WEAKER,
            key(6) to meshsurvey.core.map.PredictionCompare.CellClass.PREDICTED_NOT_HEARD)
        val r = Revisit.rank(grid, obs, emptyList(), now, 30, 37.0, -122.0, 50_000.0, compared = cmp)
        val c = r.single()
        assertEquals(key(5), c.key); assertEquals(listOf(Reason.PREDICTION_DISAGREES), c.reasons)
        assertEquals(meshsurvey.core.map.PredictionCompare.CellClass.WEAKER, c.disagree)
    }

    @Test fun aBoxReplacesTheCircle() {
        val obs = listOf(o(0, now - day, "a"), o(3, now - day, "a"))
        val r = Revisit.rank(grid, obs, emptyList(), now, 30, 0.0, 0.0, 1.0, box = Revisit.Box(lat(2), lat(4), -122.1, -121.9))
        assertEquals(listOf(key(3)), r.map { it.key })
        assertTrue(Revisit.Box(0.0, 1.0, 179.0, -179.0).contains(0.5, -179.5))   // across the date line
    }
}
