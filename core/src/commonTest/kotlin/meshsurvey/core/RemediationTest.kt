package meshsurvey.core

import meshsurvey.core.analysis.EquipmentCompare
import meshsurvey.core.analysis.Health
import meshsurvey.core.analysis.MeasurementGroup
import meshsurvey.core.analysis.PairCompare
import meshsurvey.core.analysis.ReceiverData
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regression tests for findings of the independent code review (docs/REVIEW_REMEDIATION.md). */
class RemediationTest {
    private val t0 = 1_764_000_000_000L
    private fun s(node: Long, preset: String? = "LONG_FAST", mhz: Double? = 906.875) =
        SurveySession("s$node", t0, t0 + 3_600_000, SessionStatus.ENDED, node, "SERIAL", "2.7", preset, "US", Source.LOCAL_RF, frequencyMhz = mhz)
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

    // ---------------- Finding 4: settings compatibility in EquipmentCompare and Health ----------------

    /** 8 senders at one place, 5 direct receptions each, from session [node]; the session supplies preset and frequency. */
    private fun survey(node: Long, snr: Double, idBase: Long, preset: String? = "LONG_FAST") =
        (0L until 40L).map { o(node, idBase + it, snr + (it % 3) - 1, -100, from = 0x70L + it % 8).copy(preset = preset) }

    @Test fun equipmentComparisonDoesNotMatchReceptionsOnDifferentPresets() {
        val a = MeasurementGroup("New antenna", survey(1, 0.0, 0), listOf(s(1)))
        val b = MeasurementGroup("Old antenna", survey(2, 6.0, 1000, preset = "MEDIUM_FAST"), listOf(s(2, preset = "MEDIUM_FAST")))
        val c = EquipmentCompare.compare(a, b)
        assertTrue(c.strata.isEmpty(), c.strata.toString()); assertFalse(c.sufficient)
        assertNull(c.matchedSnrDiffDb)
        assertEquals(40, c.otherSettingsA); assertEquals(40, c.otherSettingsB)
        assertTrue(c.limitations.any { it.contains("only on different radio settings") }, c.limitations.toString())
    }

    @Test fun equipmentComparisonLeavesOutReceptionsWithUnknownSettings() {
        val a = MeasurementGroup("A", survey(1, 0.0, 0), listOf(s(1)))
        val b = MeasurementGroup("B", survey(2, 6.0, 1000, preset = null), listOf(s(2, preset = null)))
        val c = EquipmentCompare.compare(a, b)
        assertTrue(c.strata.isEmpty()); assertFalse(c.sufficient)
        assertEquals(0, c.unknownSettingsA); assertEquals(40, c.unknownSettingsB)
        assertTrue(c.limitations.any { it.contains("no known preset or frequency") }, c.limitations.toString())
        // an unknown frequency is unknown settings too
        val noFreq = EquipmentCompare.compare(a, MeasurementGroup("B", survey(2, 6.0, 1000), listOf(s(2, mhz = null))))
        assertTrue(noFreq.strata.isEmpty()); assertEquals(40, noFreq.unknownSettingsB)
    }

    @Test fun equipmentComparisonTakesMissingSettingsFromTheReceptionsOwnSession() {
        // the receptions carry no preset; their sessions do, and they match
        val c = EquipmentCompare.compare(MeasurementGroup("A", survey(1, 0.0, 0, preset = null), listOf(s(1))),
            MeasurementGroup("B", survey(2, 6.0, 1000, preset = null), listOf(s(2))))
        assertEquals(8, c.strata.size); assertTrue(c.sufficient)
        assertEquals(-6.0, c.matchedSnrDiffDb)
        assertEquals(0, c.unknownSettingsA + c.unknownSettingsB + c.otherSettingsA + c.otherSettingsB)
    }

    @Test fun historicalHealthReportsNoTrendAcrossAPresetChange() {
        // same place, same senders, 6 dB lower SNR, but the earlier survey was on another preset: not a decline
        val f = Health.historical(MeasurementGroup("now", survey(1, 0.0, 0), listOf(s(1))),
            MeasurementGroup("before", survey(1, 6.0, 1000, preset = "SHORT_FAST"), listOf(s(1, preset = "SHORT_FAST"))))
        assertTrue(f.none { it.ruleId == "HIST-DECLINE" }, f.toString())
        assertTrue(f.all { it.insufficient }, f.toString())
    }

    @Test fun soloVariabilityIsMeasuredWithinOneRadioSetting() {
        // a fixed receiver hears one sender steadily on each of two presets; switching presets is not "variable reception"
        val steady = { base: Long, snr: Double, preset: String -> (0L until 30L).map { o(1, base + it, snr + (it % 3) - 1, -100).copy(preset = preset) } }
        val obs = steady(0, 8.0, "SHORT_FAST") + steady(100, -10.0, "LONG_FAST")
        val f = Health.solo(listOf(s(1), s(1, preset = "SHORT_FAST").copy(id = "s1b")), obs)
        assertTrue(f.none { it.ruleId == "SOLO-VARIABILITY" }, f.toString())
        assertTrue(f.any { it.ruleId == "SOLO-CONFIG" }, f.toString())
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
