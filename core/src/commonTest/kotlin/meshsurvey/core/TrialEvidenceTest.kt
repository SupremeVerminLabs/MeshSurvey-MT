package meshsurvey.core

import meshsurvey.core.abtest.Outcome
import meshsurvey.core.abtest.SessionCompare
import meshsurvey.core.analysis.Results
import meshsurvey.core.analysis.Verdict
import meshsurvey.core.map.Coverage
import meshsurvey.core.map.Grid
import meshsurvey.core.model.DeliveryMode
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.Source
import meshsurvey.core.model.TestMode
import meshsurvey.core.model.TestRole
import meshsurvey.core.model.TestRx
import meshsurvey.core.model.TestSession
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TxStatus
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regressions for MET-01 (direct-only delivery denominator and minimum sample) and GUI-02 (the Map ignored B's log).
 * B's evidence is found from B's identity (its radio's logging windows and reference sessions), never from its receptions.
 */
class TrialEvidenceTest {
    private val a = 0x0a0a0a0aL
    private val b = 0x0b0b0b0bL
    private val t0 = 1_764_000_000_000L
    private val minute = 60_000L
    private val ackMs = 90_000L

    private fun store() = SqlStore(testDriver())

    @Test fun mapQueriesBoundAndOrderPositionedTestsWithoutAReceiverFilter() {
        val st = store()
        val (_, sends) = aSession(st, 300)
        val from = t0 + 290 * minute
        val to = t0 + 296 * minute
        st.insertTestTx(sends[295].copy(seq = 301, fromNode = b))   // another radio's test, inside the two-row cap
        st.insertTestTx(sends[294].copy(seq = 302, accuracyM = 100.0))
        assertEquals(listOf(295, 301), st.mapTestTx(from, to, 10.0, 2).map { it.seq })

        for (i in 0 until 300) {
            st.insertTestRx(TestRx(testSessionId = "sessA", seq = i, fromNode = a, toNode = if (i == 295) a else b,
                packetId = 1000L + i, rxMs = t0 + i * minute, senderTimeS = null, rssi = -90, snr = 3.0,
                hopStart = 0, hopLimit = 0, relayByte = null, lat = null, lon = null, accuracyM = null,
                source = Source.LOCAL_RF, senderLat = 45.0.takeUnless { i == 294 }, senderLon = -75.0))
        }
        assertEquals(listOf(293, 295), st.mapPingSenders(from, to, 2).map { it.seq })
    }

    private fun aSession(st: SqlStore, n: Int, mode: DeliveryMode = DeliveryMode.DIRECT_ONLY): Pair<TestSession, List<TestTx>> {
        val s = TestSession("sessA", TestRole.A_SURVEY, TestMode.AUTO, b, a, t0, t0 + n * minute, 60, n * 60, null, Source.LOCAL_RF, deliveryMode = mode)
        st.insertTestSession(s)
        repeat(n) { i ->
            st.insertTestTx(TestTx(testSessionId = s.id, seq = i, sentMs = t0 + i * minute, packetId = 1000L + i, toNode = b, fromNode = a,
                lat = 45.0 + i * 0.001, lon = -75.0, accuracyM = 5.0, fixAgeMs = 0, wantAck = mode == DeliveryMode.ACKED,
                status = if (mode == DeliveryMode.ACKED) TxStatus.SENT else TxStatus.UNKNOWN, statusMs = t0 + i * minute, routingError = null,
                source = Source.LOCAL_RF, deliveryMode = mode))
        }
        return s to st.testTx(s.id)
    }

    /** B's imported log: a logging window on B's radio and a reference session on it, covering [fromMin, toMin) of A's run. */
    private fun bLogging(st: SqlStore, fromMin: Int, toMin: Int, refSession: Boolean = true, refId: String = "refB") {
        val start = t0 + fromMin * minute - 5_000; val end = t0 + (toMin - 1) * minute + ackMs
        st.insertWindow(LoggingWindow(start, end, "deviceB", receiverNode = b))
        if (refSession) st.insertTestSession(TestSession(refId, TestRole.B_REFERENCE, TestMode.MANUAL, 0L, b, start, end, null, null, null,
            Source.IMPORTED, originDevice = "deviceB"))
    }

    private fun bHeard(st: SqlStore, seq: Int, refId: String = "refB") {
        st.insertTestRx(TestRx(testSessionId = "sessA", seq = seq, fromNode = a, toNode = b, packetId = 1000L + seq, rxMs = t0 + seq * minute + 500,
            senderTimeS = null, rssi = -90, snr = 3.0, hopStart = 0, hopLimit = 0, relayByte = null, lat = null, lon = null, accuracyM = null,
            source = Source.IMPORTED, originDevice = "deviceB", refSessionId = refId))
    }

    private fun card(st: SqlStore, s: TestSession) = Results.test(s, st.testTx(s.id), st.testRx(s.id), "B",
        SessionCompare.forTests(st, st.testTx(s.id), ackMs))

    @Test fun completeZeroOfTenIsPoorNotUnknown() {
        val st = store(); val (s, _) = aSession(st, 10); bLogging(st, 0, 10)
        val c = card(st, s)
        assertEquals(Verdict.POOR, c.verdict, c.text())
        assertTrue(c.facts.any { it.second.contains("0 of 10") }, c.text())
    }

    @Test fun oneOfOneWithNineUncoveredIsInconclusive() {
        val st = store(); val (s, _) = aSession(st, 10); bLogging(st, 9, 10); bHeard(st, 9)
        val c = card(st, s)
        assertEquals(Verdict.INCONCLUSIVE, c.verdict, c.text())
        assertTrue(c.facts.any { it.second.contains("1 of 1") }, c.text())
        assertTrue(c.text().contains("9"), c.text())                              // the nine left out are shown
    }

    @Test fun partialImportCountsOnlyCoveredTrials() {
        val st = store(); val (s, _) = aSession(st, 10); bLogging(st, 0, 5); listOf(0, 1, 2, 3).forEach { bHeard(st, it) }
        val c = card(st, s)
        assertTrue(c.facts.any { it.second.contains("4 of 5") }, c.text())
        assertEquals(Verdict.MIXED, c.verdict, c.text())
    }

    @Test fun connectedPeerWithoutAReferenceSessionLeavesDeliveryUnknown() {
        val st = store(); val (s, _) = aSession(st, 10); bLogging(st, 0, 10, refSession = false)
        val c = card(st, s)
        assertEquals(Verdict.INCONCLUSIVE, c.verdict, c.text())
        assertTrue(c.headline.contains("unknown"), c.headline)
    }

    @Test fun noComparisonMeansUnknownNotAllSends() {
        // receptions alone, without B's windows: no denominator, so no rate (it used to divide by every send)
        val st = store(); val (s, tx) = aSession(st, 10); bHeard(st, 0)
        val c = Results.test(s, tx, st.testRx(s.id), "B", null)
        assertTrue(c.headline.contains("unknown"), c.headline)
        assertEquals(Verdict.INCONCLUSIVE, c.verdict)
    }

    /** Audit 2026-12-21: the link check read a direct-only test (which asks for no reply) as 0 received. */
    @Test fun linkCheckCountsADirectOnlyTestFromBsLogOrNotAtAll() {
        fun run(st: SqlStore, s: TestSession) = meshsurvey.core.projects.LinkCheck.fromTest(s, st.testTx(s.id),
            meshsurvey.core.projects.DirectionReview.Direction.HOME_DESTINATION, meshsurvey.core.projects.LinkCheck.Group("m", "s", "p"),
            SessionCompare.forTests(st, st.testTx(s.id), ackMs))
        val none = store(); val (s0, _) = aSession(none, 10)
        assertNull(run(none, s0), "no log from the other end: unknown, never zero")
        val st = store(); val (s, _) = aSession(st, 10); bLogging(st, 0, 10); (0..8).forEach { bHeard(st, it) }
        val r = run(st, s)!!
        assertEquals(10, r.knownSends); assertEquals(9, r.received)
        val part = store(); val (s2, _) = aSession(part, 10); bLogging(part, 0, 5); (0..3).forEach { bHeard(part, it) }
        val p = run(part, s2)!!
        assertEquals(5, p.knownSends); assertEquals(4, p.received); assertTrue(!p.completeWindow, "half the sends weren't covered")
    }

    @Test fun compareFindsBsLogEvenWhenBHeardNothing() {
        val st = store(); val (_, tx) = aSession(st, 6); bLogging(st, 0, 6)
        val r = SessionCompare.forTests(st, tx, ackMs)
        assertEquals(6, r.count(Outcome.NOT_RECEIVED))
        assertEquals(0.0, r.measuredDeliveryRatio)
    }

    @Test fun anotherRadiosLogIsNotBsEvidence() {
        val st = store(); val (_, tx) = aSession(st, 6)
        st.insertWindow(LoggingWindow(t0 - 5_000, t0 + 10 * minute, "deviceC", receiverNode = 0x0c0c0c0cL))
        st.insertTestSession(TestSession("refC", TestRole.B_REFERENCE, TestMode.MANUAL, 0L, 0x0c0c0c0cL, t0 - 5_000, t0 + 10 * minute, null, null, null,
            Source.IMPORTED, originDevice = "deviceC"))
        val r = SessionCompare.forTests(st, tx, ackMs)
        assertEquals(6, r.count(Outcome.UNKNOWN))
        assertNull(r.measuredDeliveryRatio)
    }

    @Test fun mapCellsUseBsLog() {
        val st = store(); val (_, tx) = aSession(st, 4); bLogging(st, 0, 4); bHeard(st, 0); bHeard(st, 1)
        val outcomes = SessionCompare.forTests(st, tx, ackMs).byTxId()
        val cells = Coverage.aggregate(Grid(1000.0), emptyList(), emptyList(), tx) { outcomes[it.id] }
        assertEquals(2, cells.values.sumOf { it.testsReachedB })
        assertEquals(2, cells.values.sumOf { it.testsNotReceived })
        assertEquals(Coverage.TestClass.REACHED_B, Coverage.classify(tx[0], outcomes[tx[0].id]))
    }

    @Test fun ackModeStaysALowerBoundWithUnknownsApart() {
        val st = store(); val (s, _) = aSession(st, 6, DeliveryMode.ACKED)
        st.testTx(s.id).take(3).forEach { st.updateTestTx(it.id, TxStatus.DELIVERED, t0, null) }
        val c = card(st, s)
        assertTrue(c.headline.startsWith("At least"), c.headline)
        assertTrue(c.facts.any { it.first == "No ACK" && it.second.startsWith("3") }, c.text())
    }
}
