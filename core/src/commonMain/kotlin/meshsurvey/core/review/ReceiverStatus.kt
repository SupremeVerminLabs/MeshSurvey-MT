package meshsurvey.core.review

/**
 * One receiver on the radio rack (Astra 07, PR 2): what state it is really in. A connected link that has heard nothing lately
 * never reads the same as recent valid reception, and a link that went silent while connected (a stall) is called out, because
 * that time is left out of comparisons.
 */
object ReceiverStatus {
    /** Valid receptions newer than this count as receiving now. */
    const val RECENT_MS = 120_000L

    enum class Kind(val label: String) {
        RECEIVING("Receiving"),
        CONNECTED_QUIET("Connected, nothing heard lately"),
        LINK_SILENT("Connected, link silent"),
        PAUSED("Paused"),
        CONNECTING("Connecting"),
        OFF("Not connected"),
    }

    data class Status(val kind: Kind, val headline: String, val detail: String)

    private fun ago(ms: Long): String = when {
        ms < 60_000 -> "${ms / 1000} s"
        ms < 3_600_000 -> "${ms / 60_000} min"
        else -> "${ms / 3_600_000} h ${(ms % 3_600_000) / 60_000} min"
    }

    fun of(ready: Boolean, connecting: Boolean, linkSilent: Boolean, paused: Boolean, lastValidRxMs: Long?, nowMs: Long): Status {
        val age = lastValidRxMs?.let { (nowMs - it).coerceAtLeast(0) }
        return when {
            !ready && connecting -> Status(Kind.CONNECTING, "Connecting", "Nothing is recorded until the radio is ready.")
            !ready -> Status(Kind.OFF, "Not connected", age?.let { "Last valid reception ${ago(it)} ago." } ?: "No reception recorded yet.")
            paused -> Status(Kind.PAUSED, "Paused: nothing is recorded", "The radio stays connected. The paused time is a gap in comparisons, not a zero.")
            linkSilent -> Status(Kind.LINK_SILENT, "Connected, but the link went silent",
                "The radio stopped answering over its connection. That time is left out of comparisons until it answers again.")
            age != null && age <= RECENT_MS -> Status(Kind.RECEIVING, "Receiving: last valid packet ${ago(age)} ago", "Recording.")
            else -> Status(Kind.CONNECTED_QUIET, if (age == null) "Connected, nothing heard yet" else "Connected, nothing heard for ${ago(age)}",
                "The link answers, so this is a quiet channel or a quiet place, not a lost connection. Silence alone doesn't show which.")
        }
    }
}
