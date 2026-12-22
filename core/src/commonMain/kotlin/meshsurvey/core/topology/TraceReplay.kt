package meshsurvey.core.topology

import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.probe.ProbeResult

/**
 * Packet replay (Astra 08, concept 06): a Meshtastic traceroute's reported route as ordered legs, so it can be stepped through
 * in Galaxy. Only the reply's arrival time is known, so legs get equal time and that is said. A hop that is missing or can't be
 * named stays an unknown leg: the route is never bridged across it, and a route with no numbered hops is only "origin, unknown
 * middle, target".
 */
object TraceReplay {
    /** One leg; a null end is a relay the record doesn't name. */
    data class Leg(val from: String?, val to: String?, val snr: Double?) { val known get() = from != null && to != null }

    data class Replay(val probeId: String, val sentMs: Long, val target: String?, val legs: List<Leg>, val ordered: Boolean) {
        val unknownLegs get() = legs.count { !it.known }
    }

    private fun id(s: String) = s.lowercase().takeIf { it.startsWith("mt:!") }

    /** The replay for one probe, or null when it isn't a traceroute that came back. [me] is your radio's id ("mt:!…"). */
    fun of(p: ProbeResult, me: String): Replay? {
        if (p.kind != ProbeKind.MT_TRACEROUTE || p.outcome != ProbeOutcome.HEARD) return null
        val target = p.target?.let { t -> id(if (t.startsWith("mt:")) t else "mt:$t") }
        val numbered = p.heard.isNotEmpty() && p.heard.all { it.hops != null } && p.heard.map { it.hops }.toSet().size == p.heard.size
        if (!numbered) {
            // Origin and target only: the middle is unknown.
            val end = target ?: p.heard.lastOrNull()?.let { id(it.id) }
            return Replay(p.id, p.sentMs, end, listOf(Leg(me, null, null), Leg(null, end, null)), false)
        }
        val legs = ArrayList<Leg>()
        var prev: String? = me
        var expected = 1
        for (h in p.heard.sortedBy { it.hops }) {
            val cur = id(h.id)
            if (h.hops != expected) { legs += Leg(prev, null, null); prev = null }   // hops missing before this one
            legs += Leg(prev, cur, h.snr)
            prev = cur; expected = h.hops!! + 1
        }
        if (target != null && prev != target) legs += Leg(prev, target, null)
        // Two unknown ends in a row say nothing more than one: fold them.
        val folded = legs.fold(ArrayList<Leg>()) { acc, l ->
            val last = acc.lastOrNull()
            if (last != null && last.to == null && l.from == null && l.to == null) acc else acc.also { it += l }
        }
        return Replay(p.id, p.sentMs, target ?: prev, folded, true)
    }
}
