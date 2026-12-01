package meshsurvey.core

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import meshsurvey.core.history.HistObs
import meshsurvey.core.history.History
import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver

class HistoryClockChangeTest {
    @Test fun pagedHistoryMatchesFullHistoryAcrossTheLosAngelesClockChange() {
        val zone = ZoneId.of("America/Los_Angeles")
        fun offset(ms: Long) = zone.rules.getOffset(Instant.ofEpochMilli(ms)).totalSeconds * 1000L
        fun dayStart(ms: Long, daysBack: Long): Long =
            Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().minusDays(daysBack)
                .atStartOfDay(zone).toInstant().toEpochMilli()

        val store = SqlStore(testDriver())
        val first = Instant.parse("2026-10-29T07:00:00Z").toEpochMilli()
        val last = Instant.parse("2026-11-07T20:00:00Z").toEpochMilli()
        val times = first..last step 3_600_000
        val observations = times.mapIndexed { i, ms ->
            PredictionTest.obs(45.0 + i * 0.00001, -75.0, -100).copy(rxMs = ms, packetId = i.toLong()).also {
                store.insertObservation(it)
            }
        }
        val track = times.map { ms ->
            TrackPoint(sessionId = "replay", ms = ms, lat = 45.0, lon = -75.0, accuracyM = 5.0,
                radioReady = true, source = Source.SIMULATED).also { store.insertTrack(it) }
        }
        val old = History.days(track, observations.map {
            HistObs(it.rxMs, it.lat, it.lon, it.fromNode, it.snr, it.receiverNode, it.preset, it.protocol, it.source)
        }, ::offset, null)
        val paged = buildList {
            var page = store.historyPage(null, ::dayStart, ::offset, null)
            while (true) {
                addAll(page.days)
                val cursor = page.olderBeforeMs ?: break
                page = store.historyPage(cursor, ::dayStart, ::offset, null)
            }
        }
        assertEquals(old.map { it.copy(bbox = null) }, paged.map { it.copy(bbox = null) })
        old.zip(paged).forEach { (a, b) -> assertContentEquals(a.bbox, b.bbox) }
        val fallback = paged.single { it.dayKey == History.dayKey(Instant.parse("2026-11-01T12:00:00Z").toEpochMilli(), ::offset) }
        assertEquals(25, fallback.receptions)
        assertEquals(25, fallback.trackPoints)
    }
}
