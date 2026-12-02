package meshsurvey.core.analysis

/**
 * One comparison section of the Dual page: the radios of one protocol, and the pair being compared ([a] and [b]), or no
 * pair when the protocol has a single radio ([members] then holds just that radio, which has no partner).
 */
data class DualSection<T>(val protocol: String, val members: List<T>, val a: T?, val b: T?) {
    val complete: Boolean get() = a != null && b != null
}

/**
 * Which radios the Dual page compares. Packets cannot match across protocols (a MeshCore radio never hears a Meshtastic
 * packet as the same packet), so only radios of the same protocol are paired: one section per protocol, in the order the
 * protocols first appear in [live]. A section keeps its previous pair while both radios are still live, so a radio of
 * another protocol connecting, dropping out or coming back never changes (or restarts) this section's run.
 */
object DualPairing {
    fun <T> sections(live: List<T>, protocolOf: (T) -> String, previous: Map<String, Pair<T, T>> = emptyMap()): List<DualSection<T>> =
        live.groupBy(protocolOf).map { (protocol, members) ->
            if (members.size < 2) return@map DualSection(protocol, members, null, null)
            val prev = previous[protocol]
            val a = prev?.first?.takeIf { it in members } ?: members[0]
            val b = prev?.second?.takeIf { it in members && it != a } ?: members.first { it != a }
            DualSection(protocol, members, a, b)
        }
}
