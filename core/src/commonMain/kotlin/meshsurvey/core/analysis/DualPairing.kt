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

/**
 * Keeps a Dual comparison from being thrown away by accident. A run that has counted packets is only replaced after the
 * user confirms; picking the radio that is already chosen does nothing; a run whose radio dropped out waits (paused) for
 * that radio instead of silently restarting with another one. An empty run has nothing to lose, so it just restarts.
 */
object DualRunGuard {
    enum class Action {
        /** Leave the run as it is. */
        NOTHING,
        /** Start the new run straight away (the current one is empty or there is none). */
        START,
        /** Ask before replacing: the current run has counted packets. */
        CONFIRM,
        /** The run's own radio is missing: keep it, show it as paused, and offer the new pair as a separate button. */
        PAUSE,
    }

    /** The user picked radios [newA]/[newB] in the A or B menu (or the swap); [heard] = packets the current run counted. */
    fun <T> onPick(current: Pair<T, T>?, newA: T, newB: T, heard: Int): Action = when {
        current != null && current.first === newA && current.second === newB -> Action.NOTHING
        current == null || heard <= 0 -> Action.START
        else -> Action.CONFIRM
    }

    /** The user pressed New run on the same pair. */
    fun onNewRun(heard: Int): Action = if (heard > 0) Action.CONFIRM else Action.START

    /** The live radios now suggest [newA]/[newB] for this protocol (e.g. the run's radio B dropped and a third radio is there). */
    fun <T> onPairingChanged(current: Pair<T, T>?, newA: T, newB: T, heard: Int): Action = when {
        current != null && current.first === newA && current.second === newB -> Action.NOTHING
        current == null || heard <= 0 -> Action.START
        else -> Action.PAUSE
    }
}
