package meshsurvey.core.topology

import meshsurvey.core.model.KnownNode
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

    /** Where a route came from: a traceroute that came back, or a route your MeshCore radio keeps for sending to a contact. */
    enum class Kind { TRACEROUTE, CONTACT_PATH }

    data class Replay(val probeId: String, val sentMs: Long, val target: String?, val legs: List<Leg>, val ordered: Boolean,
                      val kind: Kind = Kind.TRACEROUTE) {
        val unknownLegs get() = legs.count { !it.known }
    }

    /**
     * Packet journey for MeshCore: the route your radio keeps for messages to one contact (its out path), as legs from your radio
     * through each repeater to the contact. A repeater is named only when exactly one known node starts with its hash prefix;
     * otherwise that end is unknown and the route is not bridged across it. No SNR: the path is what the radio stores, not a
     * measurement. [me] is your radio's id; [known] are the node lists' entries.
     */
    fun ofContactPath(p: ContactPaths.Path, me: String, known: List<KnownNode>): Replay {
        val mc = known.filter { it.protocol == "meshcore" }
        fun name(prefix: String): String? = mc.filter { it.nodeId.lowercase().startsWith(prefix.lowercase()) }
            .singleOrNull()?.let { "mc:" + it.nodeId.lowercase().take(12) }
        val target = name(p.contact.take(12)) ?: "mc:" + p.contact.lowercase().take(12)
        val chain = listOf<String?>(me) + p.hops.map { name(it) } + target
        val legs = chain.zipWithNext { a, b -> Leg(a, b, null) }
        val folded = legs.fold(ArrayList<Leg>()) { acc, l ->
            val last = acc.lastOrNull()
            if (last != null && last.to == null && l.from == null && l.to == null) acc else acc.also { it += l }
        }
        return Replay("path:" + p.contact.lowercase().take(12), p.ms, target, folded, true, Kind.CONTACT_PATH)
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
