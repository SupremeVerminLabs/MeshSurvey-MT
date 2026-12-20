package meshsurvey.core.review

import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.review.ReviewTimeline.Coverage
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import kotlin.test.Test
import kotlin.test.assertEquals

class ReviewLoaderTest {
    private val t0 = 1_800_000_000_000L - 1_800_000_000_000L % 60_000L
    private val min = 60_000L

    private fun ob(rx: Long, from: Long, id: Long, t: Long, hopStart: Int?, hopLimit: Int?, hopsAway: Int? = null, protocol: String = "meshtastic", origin: String? = null) =
        Observation(sessionId = "s$rx", receiverNode = rx, rxMs = t, nodeRxTime = null, lat = 45.0, lon = -75.0, accuracyM = 5.0, fixAgeMs = 500,
            rssi = -100, snr = -2.0 + id, packetId = id, fromNode = from, toNode = -1, channel = 0, portnum = 67, type = PacketType.TELEMETRY,
            status = RxStatus.DECODED, hopStart = hopStart, hopLimit = hopLimit, hopsAway = hopsAway, relayByte = null, payloadLen = 20,
            preset = "LONG_FAST", region = "US", frequencyMhz = 906.875, summary = null, source = Source.LOCAL_RF, originDevice = origin, protocol = protocol)

    @Test fun theDatabaseAggregateMatchesTheInMemoryCount() {
        val store = SqlStore(testDriver())
        val obs = listOf(
            ob(1, 7, 1, t0 + 1_000, 3, 3), ob(1, 7, 1, t0 + 2_000, 3, 2),           // same packet twice: one, direct
            ob(1, 8, 2, t0 + 3_000, 3, 1),                                          // relayed
            ob(1, 9, 3, t0 + 59_999, null, null),                                   // path unknown, last ms of minute 0
            ob(1, 9, 4, t0 + 60_000, null, null, hopsAway = 2, protocol = "meshtastic"),
            ob(5, 10, 5, t0 + 4_000, null, null, hopsAway = 0, protocol = "meshcore"),
            ob(1, 11, 6, t0 + 5_000, 3, 3, origin = "phone-b"),                     // same node number, other device: apart
        )
        obs.forEach { store.insertObservation(it) }
        assertEquals(ReviewTimeline.activity(obs), store.minuteActivity(t0, t0 + 2 * min).sortedWith(compareBy({ it.minuteStartMs }, { it.observer })))
    }

    @Test fun loadsReceiversWindowsAndTrackForARange() {
        val store = SqlStore(testDriver())
        store.insertSession(SurveySession("s1", t0, t0 + 5 * min, SessionStatus.ENDED, 1, "SERIAL", "2.7", "LONG_FAST", "US", Source.LOCAL_RF))
        store.insertSession(SurveySession("s2", t0, t0 + 5 * min, SessionStatus.ENDED, 2, "BLE", "2.7", "LONG_FAST", "US", Source.LOCAL_RF))
        store.upsertNodeName(1, "Truck roof", "TRK", null, t0)
        store.insertWindow(LoggingWindow(t0, t0 + 5 * min, null, 1))
        store.insertWindow(LoggingWindow(t0, t0 + 2 * min + 30_000, null, 2))
        store.insertWindow(LoggingWindow(t0 + 4 * min, t0 + 5 * min, null, 2))
        store.insertTrack(TrackPoint(sessionId = "s1", ms = t0 + 10_000, lat = 45.0, lon = -75.0, accuracyM = 3.0, radioReady = true, source = Source.LOCAL_RF))
        repeat(5) { m -> store.insertObservation(ob(1, 7, m.toLong(), t0 + m * min + 1_000, 3, 3)) }
        val d = ReviewLoader.load(store, t0, t0 + 5 * min, t0 + 6 * min)
        assertEquals(listOf("TRK", "!00000002"), d.observers.map { it.label })
        assertEquals(5, d.minutes.size)
        assertEquals(listOf("s1", "s2"), d.sessions.map { it.id })
        val b = d.observers[1]
        assertEquals(listOf(Coverage.FULL, Coverage.FULL, Coverage.PARTIAL, Coverage.NONE, Coverage.FULL),
            d.minutes.map { m -> m.observers.first { it.observer == b }.coverage })
        assertEquals(50_000L, d.minuteAt(t0 + 30_000)!!.gpsAgeMs)
        assertEquals(1, d.minuteAt(t0 + 4 * min + 59_999)!!.observers.first().unique)
    }
}
