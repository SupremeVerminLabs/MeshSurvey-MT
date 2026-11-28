package meshsurvey.core

import meshsurvey.core.analysis.Health
import meshsurvey.core.analysis.MeasurementGroup
import meshsurvey.core.analysis.PairCompare
import meshsurvey.core.analysis.ReceiverData
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import kotlin.test.Test
import kotlin.test.assertTrue

/** Regression tests for findings of the independent code review (docs/REVIEW_REMEDIATION.md). */
class RemediationTest {
    private val t0 = 1_764_000_000_000L
    private fun s(node: Long) = SurveySession("s$node", t0, t0 + 3_600_000, SessionStatus.ENDED, node, "SERIAL", "2.7", "LONG_FAST", "US", Source.LOCAL_RF)
    private fun o(node: Long, id: Long, snr: Double?, rssi: Int?, from: Long = 0x77) =
        PredictionTest.obs(45.0, -75.0, -100, 0.0).copy(receiverNode = node, packetId = id, fromNode = from, rxMs = t0 + id * 10_000, sessionId = "s$node",
            snr = snr, rssi = rssi, fixSource = "GPS")

    /** Finding 2: one receiver with no comparable packets must give "insufficient", not an exception. */
    @Test fun pairedHealthWithOneSidedDataIsInsufficientNotACrash() {
        val win = { n: Long -> listOf(LoggingWindow(t0, t0 + 3_600_000, null, n)) }
        val mobile = ReceiverData("Car", 0xA, listOf(s(0xA)), (1L..60L).map { o(0xA, it, -5.0, -100) }, emptyList(), win(0xA))
        val reference = ReceiverData("Home", 0xB, listOf(s(0xB)), emptyList(), emptyList(), win(0xB))
        val r = PairCompare.compare(mobile, reference)
        val f = Health.paired(r)
        assertTrue(f.any { it.insufficient }, f.toString())
    }

    /** Finding 5: no measurable difference must never be reported as a measured 0 dB ("unchanged"). */
    @Test fun missingDifferenceIsNotReadAsZero() {
        // 8 senders at one place, ≥ 3 receptions each in both surveys: enough strata, but no metric present in both
        val snrOnly = (1L..40L).map { o(1, it, -5.0, null, from = 0x70L + it % 8) }
        val rssiOnly = (1L..40L).map { o(1, it + 100, null, -100, from = 0x70L + it % 8) }
        val f = Health.historical(MeasurementGroup("now", snrOnly, listOf(s(1))), MeasurementGroup("before", rssiOnly, listOf(s(1))))
        assertTrue(f.none { it.ruleId == "HIST-STABLE" }, f.toString())
        assertTrue(f.all { it.insufficient }, f.toString())
    }

    /** Finding 7: malformed GeoJSON must give a message, not an exception; generic or implausible values are not dBm. */
    @Test fun geoJsonImporterRejectsMalformedAndGenericInput() {
        val sq = "[[-75.0,45.0],[-74.9,45.0],[-74.9,45.1],[-75.0,45.0]]"
        fun fc(props: String, coords: String) = """{"type":"FeatureCollection","features":[{"type":"Feature","properties":$props,"geometry":{"type":"Polygon","coordinates":$coords}}]}"""
        val bad = listOf(
            fc("""{"dbm":-100}""", """[["x","y"],[1]]"""),          // points that are not coordinate pairs
            fc("""{"dbm":-100}""", """[[5, 6, 7], 3]"""),            // numbers where points belong
            fc("""{"dbm":-100}""", "[[[-75,95],[-74,95],[-74,96],[-75,95]]]"),  // latitude off the globe
            fc("""{"value":0.8}""", "[$sq]"),                          // generic property, unknown unit
            fc("""{"dbm":250}""", "[$sq]"),                            // not a plausible dBm level
            "[1,2,3]", "{}", "not json")
        for (t in bad) {
            val (map, err) = meshsurvey.core.map.PredictionMap.parse(t, "x.geojson")
            assertTrue(map == null && err != null, t)
        }
        val (ok, _) = meshsurvey.core.map.PredictionMap.parse(fc("""{"dbm":-100}""", "[$sq]"), "x.geojson")
        assertTrue(ok != null)
    }
}

/** Review GUI-01: with a row limit, the map must get the most recent receptions, not the oldest. */
class NewestFirstQueryTest {
    @Test fun limitedQueryReturnsTheNewestRows() {
        val st = meshsurvey.core.store.SqlStore(meshsurvey.core.testsupport.testDriver())
        (1L..10L).forEach { i -> st.insertObservation(PredictionTest.obs(45.0, -75.0, -100).copy(packetId = i, rxMs = i * 1000)) }
        val got = st.observations(meshsurvey.core.store.ObsFilter(limit = 3, newestFirst = true)).map { it.rxMs }
        kotlin.test.assertEquals(listOf(10_000L, 9_000L, 8_000L), got)
        kotlin.test.assertEquals(listOf(1_000L, 2_000L, 3_000L), st.observations(meshsurvey.core.store.ObsFilter(limit = 3)).map { it.rxMs })
    }
}

/** Review FN-04, FN-05, FN-07 regression tests. */
class LifecycleReviewTest {
    /** A link that fails the moment it is started (Bluetooth off, helper missing). */
    private class FailingLink : meshsurvey.core.radio.RadioLink {
        var starts = 0
        override val kind = meshsurvey.core.radio.LinkKind.SERIAL
        override val description = "failing"
        override fun start(listener: meshsurvey.core.radio.RadioLink.Listener) { starts++; listener.onLinkState(meshsurvey.core.radio.LinkState.FAILED, "Bluetooth is off") }
        override fun send(toRadio: ByteArray) = false
        override fun close() {}
    }

    @Test fun aLinkThatFailsAtOnceStillReconnectsLater() {
        val clock = meshsurvey.core.util.ManualClock()
        val e = meshsurvey.core.engine.SurveyEngine(meshsurvey.core.store.SqlStore(meshsurvey.core.testsupport.testDriver()), clock)
        val link = FailingLink()
        e.connect { link }
        kotlin.test.assertNotNull(e.reconnectInS, "a reconnect must be scheduled")
        repeat(10) { clock.advance(1000); e.tick() }
        assertTrue(link.starts >= 2, "reconnect attempts: ${link.starts}")
    }

    @Test fun removingARadioWithAPendingPresetRestoreStillClosesIt() {
        val clock = meshsurvey.core.util.ManualClock()
        val world = meshsurvey.core.sim.SimWorld(seed = 5)
        val station = meshsurvey.core.engine.Station(meshsurvey.core.store.SqlStore(meshsurvey.core.testsupport.testDriver()), clock)
        val e = station.addReceiver()
        val link = meshsurvey.core.sim.SimulatedLink(world, clock, { world.centerLat to world.centerLon })
        e.connect(link)
        repeat(3) { clock.advance(1000); station.tick() }
        e.presets.apply(e.presets.plan(8), autoRestore = true)
        repeat(5) { clock.advance(1000); station.tick() }
        station.removeReceiver(e)
        kotlin.test.assertTrue(e.isClosing)
        repeat(5) { clock.advance(1000); station.tick() }
        kotlin.test.assertFalse(e.isClosing)
        kotlin.test.assertEquals(meshsurvey.core.radio.RadioState.DISCONNECTED, e.radio.state)
    }

    @Test fun malformedBundleElementsAreSkippedNotACrash() {
        val st = meshsurvey.core.store.SqlStore(meshsurvey.core.testsupport.testDriver())
        val text = """{"format":"${meshsurvey.core.export.Bundle.FORMAT}","version":2,"origin_device":"other","observations":[1,null,"x"],"sessions":[[]],"track":[true]}"""
        val r = meshsurvey.core.export.Bundle.import(text, st, "me", 1L)    // threw IllegalArgumentException before the fix
        kotlin.test.assertNull(r.error, r.error)
    }
}
