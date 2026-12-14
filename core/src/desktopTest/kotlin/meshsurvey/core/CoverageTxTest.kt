package meshsurvey.core

import meshsurvey.core.map.Coverage
import meshsurvey.core.map.Grid
import meshsurvey.core.probe.ProbeHeard
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.probe.ProbeResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Map squares count what our sends got, one count per kind of evidence (toolkit M1: an echo is not a delivery). */
class CoverageTxTest {
    private fun probe(kind: ProbeKind, outcome: ProbeOutcome, lat: Double? = 45.4, lon: Double? = -75.7) =
        ProbeResult("p${kind}${outcome}${lat}", "s", 1L, kind, 0L, lat, lon, 5.0, null, outcome, null,
            if (outcome == ProbeOutcome.HEARD) listOf(ProbeHeard("mc:ab", snr = 3.0)) else emptyList(), "k")

    @Test fun probesFillTheThreeTxCountsOfTheirSquare() {
        val grid = Grid(100.0)
        val cells = Coverage.addProbes(Coverage.aggregate(grid, emptyList(), emptyList(), emptyList()), grid, listOf(
            probe(ProbeKind.MC_PING, ProbeOutcome.HEARD),         // a repeater's echo: repeated, not delivered
            probe(ProbeKind.MT_CHANNEL, ProbeOutcome.HEARD),      // implicit ACK: a neighbour repeated it, not delivered
            probe(ProbeKind.MC_DISCOVER, ProbeOutcome.HEARD),     // a node answered
            probe(ProbeKind.MC_PING, ProbeOutcome.NONE),          // nothing came back
            probe(ProbeKind.MT_CHANNEL, ProbeOutcome.NONE),       // nothing came back
            probe(ProbeKind.MC_TRACE, ProbeOutcome.FAILED),       // refused / error
            probe(ProbeKind.MC_PING, ProbeOutcome.PENDING),       // not finished: not counted
            probe(ProbeKind.MC_PING, ProbeOutcome.HEARD, lat = null),
        ))
        val c = cells.getValue(grid.key(45.4, -75.7))
        assertEquals(0, c.txDelivered); assertEquals(1, c.txAnswered); assertEquals(2, c.txRepeated)
        assertEquals(2, c.txNoReply); assertEquals(1, c.txSendError); assertEquals(6, c.txTotal)
        assertEquals(1, cells.size)
    }

    @Test fun protocolFilterKeepsOnlyThatProtocolsProbes() {
        val grid = Grid(100.0)
        val cells = Coverage.addProbes(Coverage.aggregate(grid, emptyList(), emptyList(), emptyList()), grid, listOf(probe(ProbeKind.MT_CHANNEL, ProbeOutcome.HEARD)), protocol = "meshcore")
        assertNull(cells[grid.key(45.4, -75.7)])
    }
}
