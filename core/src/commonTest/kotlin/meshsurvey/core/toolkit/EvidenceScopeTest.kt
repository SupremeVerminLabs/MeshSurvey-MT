package meshsurvey.core.toolkit

import meshsurvey.core.map.CellClass
import meshsurvey.core.map.Coverage
import meshsurvey.core.map.Evidence
import meshsurvey.core.map.EvidenceScope
import meshsurvey.core.map.Grid
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.probe.ProbeHeard
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.probe.ProbeResult
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Toolkit M1: one evidence scope for every map layer, applied before the cap; an echo is not a delivery. */
class EvidenceScopeTest {
    private val radioA = 0xA1L
    private val radioB = 0xB2L

    private fun session(id: String, receiver: Long?) =
        SurveySession(id, 1_000, 2_000, SessionStatus.ENDED, receiver, "SERIAL", "1.0", "LONG_FAST", "US", Source.SIMULATED)

    private fun probe(id: String, session: String?, radio: Long?, sent: Long, kind: ProbeKind = ProbeKind.MC_DISCOVER,
                      outcome: ProbeOutcome = ProbeOutcome.HEARD, lat: Double? = 45.0, acc: Double? = 5.0) =
        ProbeResult(id, session, radio, kind, sent, lat, if (lat == null) null else -75.0, acc, null, outcome, null,
            if (outcome == ProbeOutcome.HEARD) listOf(ProbeHeard("mc:ab", snr = 2.0)) else emptyList(), "k$id")

    @Test fun sharedRuleChecksReceiverProtocolPositionAndAccuracy() {
        val p = probe("1", "sA", radioA, 10)
        assertTrue(Evidence.matchesProbe(p, EvidenceScope(), radioA))
        assertTrue(Evidence.matchesProbe(p, EvidenceScope(receiverNode = radioA), radioA))
        assertFalse(Evidence.matchesProbe(p, EvidenceScope(receiverNode = radioB), radioA))
        // the probe's radio and its session's receiver disagree: nobody can own it
        assertFalse(Evidence.matchesProbe(p, EvidenceScope(), radioB))
        assertNull(Evidence.probeRadio(p, radioB))
        // an older probe with no radio of its own takes its session's receiver
        assertTrue(Evidence.matchesProbe(probe("2", "sA", null, 10), EvidenceScope(receiverNode = radioA), radioA))
        // under a receiver filter, an unattributed probe is excluded, not guessed
        assertFalse(Evidence.matchesProbe(probe("3", null, null, 10), EvidenceScope(receiverNode = radioA), null))
        assertFalse(Evidence.matchesProbe(p, EvidenceScope(protocol = "meshtastic"), radioA))
        assertFalse(Evidence.matchesProbe(probe("4", "sA", radioA, 10, lat = null), EvidenceScope(), radioA))
        assertFalse(Evidence.matchesProbe(probe("5", "sA", radioA, 10, acc = null), EvidenceScope(maxAccuracyM = 20.0), radioA))
        assertFalse(Evidence.matchesProbe(probe("6", "sA", radioA, 10, acc = Double.NaN), EvidenceScope(maxAccuracyM = 20.0), radioA))
        assertFalse(Evidence.matchesProbe(probe("7", "sA", radioA, 10, acc = 30.0), EvidenceScope(maxAccuracyM = 20.0), radioA))
    }

    @Test fun receiverAIsSelectedSoRadioBsProbesNeverColourTheSquare() {
        val st = SqlStore(testDriver())
        st.insertSession(session("sA", radioA)); st.insertSession(session("sB", radioB))
        // A only listens; B probes in the same square and gets answers
        st.insertProbe(probe("b1", "sB", radioB, 100))
        st.insertProbe(probe("b2", "sB", radioB, 200))
        val onlyA = st.mapProbes(0, Long.MAX_VALUE, 100, EvidenceScope(receiverNode = radioA))
        assertTrue(onlyA.items.isEmpty())
        val grid = Grid(100.0)
        val cells = Coverage.addProbes(Coverage.aggregate(grid, emptyList(), emptyList(), emptyList()), grid, onlyA.items)
        assertNull(cells[grid.key(45.0, -75.0)])
        // with every radio, B's answers are there
        assertEquals(2, st.mapProbes(0, Long.MAX_VALUE, 100, EvidenceScope()).items.size)
    }

    @Test fun selectionIsAppliedBeforeTheCap() {
        val st = SqlStore(testDriver())
        st.insertSession(session("sA", radioA)); st.insertSession(session("sB", radioB))
        st.insertProbe(probe("a1", "sA", radioA, 50))
        st.insertProbe(probe("a2", "sA", null, 60))              // older row without its own radio
        for (i in 1..5) st.insertProbe(probe("b$i", "sB", radioB, 100L + i))   // newer, from the other radio
        st.insertProbe(probe("x1", "sA", radioB, 300))           // radio and session disagree: excluded
        val a = st.mapProbes(0, Long.MAX_VALUE, 2, EvidenceScope(receiverNode = radioA))
        assertEquals(listOf("a2", "a1"), a.items.map { it.id })
        assertFalse(a.truncated)
        val all = st.mapProbes(0, Long.MAX_VALUE, 2, EvidenceScope())
        assertEquals(listOf("b5", "b4"), all.items.map { it.id })
        assertTrue(all.truncated)
        // protocol and accuracy are in the query too
        assertTrue(st.mapProbes(0, Long.MAX_VALUE, 10, EvidenceScope(protocol = "meshtastic")).items.isEmpty())
        st.insertProbe(probe("a3", "sA", radioA, 70, acc = null))
        assertEquals(listOf("a2", "a1"), st.mapProbes(0, Long.MAX_VALUE, 10, EvidenceScope(receiverNode = radioA, maxAccuracyM = 20.0)).items.map { it.id })
    }

    @Test fun anEchoOrImplicitRepeatIsNotADelivery() {
        val grid = Grid(100.0)
        fun cls(vararg p: ProbeResult) =
            Coverage.addProbes(Coverage.aggregate(grid, emptyList(), emptyList(), emptyList()), grid, p.toList()).getValue(grid.key(45.0, -75.0)).cls
        assertEquals(CellClass.SEND_REPEATED, cls(probe("e", "s", 1, 1, kind = ProbeKind.MC_PING)))
        assertEquals(CellClass.SEND_REPEATED, cls(probe("m", "s", 1, 1, kind = ProbeKind.MT_CHANNEL)))
        assertEquals(CellClass.SEND_ANSWERED, cls(probe("d", "s", 1, 1, kind = ProbeKind.MC_DISCOVER), probe("e", "s", 1, 1, kind = ProbeKind.MC_PING)))
        // nothing came back: not a confirmed loss, and not a "reached" colour
        assertEquals(CellClass.SURVEYED_NOTHING_HEARD, cls(probe("n", "s", 1, 1, outcome = ProbeOutcome.NONE)))
    }
}
