package meshsurvey.core.toolkit

/**
 * Toolkit 4, "other quick additions": an optional sound or vibration when a radio's link drops and when it comes back.
 * Pure: the screen feeds it the radios every second or so and plays whatever it returns.
 *
 * Quiet on purpose: no cue for the first connection, for a drop shorter than [lostAfterMs] (a BLE hiccup), or when you
 * disconnected the radio yourself. At most one "lost" cue per radio every [minGapMs], so a flapping link does not nag.
 */
object LinkCues {
    enum class Kind { LOST, BACK }
    data class Cue(val kind: Kind, val radio: String)
    /** [wanted]: the user asked for this connection (false after they press Disconnect). */
    data class Radio(val id: String, val label: String, val ready: Boolean, val wanted: Boolean)

    class Watcher(private val lostAfterMs: Long = 5_000, private val minGapMs: Long = 10_000) {
        private class S { var wasReady = false; var downSince: Long? = null; var lostCued = false; var lastLostMs: Long? = null }
        private val state = mutableMapOf<String, S>()

        fun update(nowMs: Long, radios: List<Radio>): List<Cue> {
            state.keys.retainAll(radios.map { it.id }.toSet())
            val out = mutableListOf<Cue>()
            for (r in radios) {
                val s = state.getOrPut(r.id) { S() }
                when {
                    !r.wanted -> { s.wasReady = false; s.downSince = null; s.lostCued = false }
                    r.ready -> {
                        if (s.lostCued) out += Cue(Kind.BACK, r.label)
                        s.wasReady = true; s.downSince = null; s.lostCued = false
                    }
                    s.wasReady && !s.lostCued -> {
                        val since = s.downSince ?: nowMs.also { s.downSince = it }
                        val gapOk = s.lastLostMs?.let { nowMs - it >= minGapMs } ?: true
                        if (nowMs - since >= lostAfterMs && gapOk) { out += Cue(Kind.LOST, r.label); s.lostCued = true; s.lastLostMs = nowMs }
                    }
                }
            }
            return out
        }
    }
}
