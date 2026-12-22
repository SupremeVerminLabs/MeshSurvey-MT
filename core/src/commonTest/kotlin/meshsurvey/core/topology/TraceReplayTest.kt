package meshsurvey.core.topology

import meshsurvey.core.probe.ProbeHeard
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.probe.ProbeResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TraceReplayTest {
    private val me = "mt:!0d0000aa"
    private fun probe(heard: List<ProbeHeard>, target: String? = "!0d000004", kind: ProbeKind = ProbeKind.MT_TRACEROUTE, outcome: ProbeOutcome = ProbeOutcome.HEARD) =
        ProbeResult("p1", "s", 0x0d0000aa, kind, 1_000, null, null, null, target, outcome, null, heard, "k")

    @Test fun reportedOrderGivesThreeLegsLikeAstrasFixture() {
        val r = TraceReplay.of(probe(listOf(ProbeHeard("mt:!0d000002", 5.0, hops = 1), ProbeHeard("mt:!0d000003", 2.5, hops = 2), ProbeHeard("mt:!0d000004", -1.0, hops = 3))), me)!!
        assertEquals(3, r.legs.size); assertTrue(r.ordered); assertEquals(0, r.unknownLegs)
        assertEquals(listOf(me, "mt:!0d000002", "mt:!0d000003"), r.legs.map { it.from })
        assertEquals("mt:!0d000004", r.legs.last().to)
    }

    @Test fun noOrderedPathMeansAnUnknownMiddle() {
        val r = TraceReplay.of(probe(listOf(ProbeHeard("mt:!0d000002"), ProbeHeard("mt:!0d000004"))), me)!!
        assertFalse(r.ordered); assertEquals(2, r.legs.size); assertEquals(2, r.unknownLegs)
        assertNull(r.legs[0].to); assertEquals("mt:!0d000004", r.legs[1].to)
    }

    @Test fun aMissingHopIsNeverBridged() {
        val r = TraceReplay.of(probe(listOf(ProbeHeard("mt:!0d000002", hops = 1), ProbeHeard("mt:!0d000004", hops = 3))), me)!!
        assertTrue(r.legs.none { it.from == "mt:!0d000002" && it.to == "mt:!0d000004" })
        assertEquals(1, r.unknownLegs.coerceAtMost(2).let { if (it > 0) 1 else 0 })
        assertTrue(r.legs.any { it.from == "mt:!0d000002" && it.to == null })
    }

    @Test fun onlyTraceroutesThatCameBack() {
        assertNull(TraceReplay.of(probe(emptyList(), outcome = ProbeOutcome.NONE), me))
        assertNull(TraceReplay.of(probe(emptyList(), kind = ProbeKind.MC_PING), me))
    }
}
