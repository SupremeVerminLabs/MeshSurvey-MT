package meshsurvey.core.toolkit

import meshsurvey.core.map.NodeIdentity
import meshsurvey.core.model.KnownNode
import meshsurvey.core.probe.ProbeHeard
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.probe.ProbeResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LastPingTest {
    private val keyA = "a1" + "0".repeat(62)
    private val keyB = "b2" + "1".repeat(62)
    private val keyB2 = "b2" + "2".repeat(62)
    private val known = listOf(
        KnownNode("meshcore", keyA, "Hilltop", "repeater", null, null, 0, "contacts"),
        KnownNode("meshcore", keyB, "Barn", "repeater", null, null, 0, "contacts"),
        KnownNode("meshcore", keyB2, "Bridge", "repeater", null, null, 0, "contacts"),
    )

    private fun probe(ms: Long, outcome: ProbeOutcome, heard: List<ProbeHeard>, kind: ProbeKind = ProbeKind.MC_PING) =
        ProbeResult("p$ms", null, null, kind, ms, null, null, null, null, outcome, null, heard, "k$ms")

    @Test fun topThreeByBestSnrWithAliasesAndSharedIds() {
        val p = probe(1_000, ProbeOutcome.HEARD, listOf(
            ProbeHeard("mc:a1", snr = 2.0, rssi = -100), ProbeHeard("mc:a1", snr = 6.5, rssi = -95),
            ProbeHeard("mc:b2", snr = 4.0), ProbeHeard("mc:c3", snr = -3.0), ProbeHeard("mc:d4", snr = -9.0)))
        val c = LastPing.card(listOf(p), 31_000, known, mapOf(keyA to "My hill"))!!
        assertEquals(listOf("mc:a1", "mc:b2", "mc:c3"), c.rows.map { it.heardId })
        assertEquals("My hill", c.rows[0].label); assertEquals(6.5, c.rows[0].snr)
        // two known repeaters start with b2: no single name, no alias
        assertEquals(NodeIdentity.State.AMBIGUOUS, c.rows[1].state); assertNull(c.rows[1].aliasKey); assertEquals(2, c.rows[1].sharedBy)
        assertEquals(NodeIdentity.State.UNKNOWN, c.rows[2].state); assertEquals("mc:c3", c.rows[2].aliasKey)
        assertEquals("30 s ago", c.ageText); assertTrue(!c.stale)
    }

    @Test fun pendingAndTracesAreSkippedAndOldCardsGo() {
        val old = probe(0, ProbeOutcome.NONE, emptyList())
        val waiting = probe(5_000, ProbeOutcome.PENDING, emptyList())
        val trace = probe(6_000, ProbeOutcome.HEARD, listOf(ProbeHeard("mc:a1", snr = 1.0)), ProbeKind.MC_TRACE)
        val c = LastPing.card(listOf(old, waiting, trace), 3 * 60_000, known, emptyMap())!!
        assertEquals(0, c.sentMs); assertTrue(c.newerWaiting); assertTrue(c.stale); assertTrue(c.rows.isEmpty())
        assertTrue(c.headline.contains("no answer"))
        assertNull(LastPing.card(listOf(old), LastPing.GONE_MS + 1, known, emptyMap()))
    }

    @Test fun aliasesSurviveEncodingAndAreCleaned() {
        val m = mapOf(keyA to "  Hill\tside\nrepeater that has a very long name  ", "mc:c3" to "Water tower", "mc:d4" to "   ")
        val back = LastPing.decode(LastPing.encode(m))
        assertEquals(setOf(keyA, "mc:c3"), back.keys)
        assertEquals("Hill side repeater that", back[keyA]); assertTrue('\t' !in back[keyA]!!)
        assertEquals("Water tower", back["mc:c3"])
    }
}
