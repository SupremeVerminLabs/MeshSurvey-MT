package meshsurvey.core.status

import meshsurvey.core.model.FixSource

/**
 * Short status wording shared by the map's status pill and the status bar, so listening, sending and a lost connection always
 * read the same way, and a missing GPS position says why when the platform can tell.
 */
object StatusText {
    enum class Activity { NO_RADIO, CONNECTING, LISTENING, SENDING, CONNECTION_LOST }

    /** One radio in use: [Kind.LOST] means wanted but not connected (failed, or waiting to reconnect). */
    data class RadioView(val kind: Kind) {
        enum class Kind { READY, CONNECTING, LOST }
    }

    /** The overall activity and its label. A lost connection outranks the rest; sending is always named. */
    fun activity(radios: List<RadioView>, sending: Boolean): Pair<Activity, String> {
        if (radios.isEmpty()) return Activity.NO_RADIO to "No radio"
        val n = radios.size
        val lost = radios.count { it.kind == RadioView.Kind.LOST }
        val connecting = radios.count { it.kind == RadioView.Kind.CONNECTING }
        return when {
            lost > 0 -> Activity.CONNECTION_LOST to ("Connection lost" + (if (n > 1) " ($lost of $n)" else "") + (if (sending) " · sending" else ""))
            sending -> Activity.SENDING to "Sending · listening"
            connecting > 0 -> Activity.CONNECTING to ("Connecting…" + if (n > 1) " ($connecting of $n)" else "")
            else -> Activity.LISTENING to ("Listening" + if (n > 1) " · $n radios" else "")
        }
    }

    /** Why there is no position, from the GPS source's own status where it says (Android, Windows location). */
    fun gpsWithoutFix(sourceChosen: Boolean, platformStatus: String): String {
        if (!sourceChosen) return "GPS off"
        val s = platformStatus.lowercase()
        return when {
            "permission" in s || "denied" in s -> "GPS: no permission"
            "turned off" in s || "location is off" in s || "disabled" in s -> "Location off"
            else -> "Waiting for GPS"
        }
    }

    /**
     * Whether this app is transmitting on its own on one radio: an automated test session, a beacon restart, answers to
     * direct messages, or Active pings from the map or the Pings tool. Every status display (map pill, status dot, mode bar)
     * and every Stop button decides "sending" with this one rule, so they never disagree. A single manual ping is not
     * counted: it is one packet that is already on its way.
     */
    fun appSending(autoTests: Boolean, restartPending: Boolean, answeringDms: Boolean, activePings: Boolean): Boolean =
        autoTests || restartPending || answeringDms || activePings

    /**
     * The position indicator's state. [FRESH]: a moving source with a recent fix. [FIXED]: a position typed in for a
     * stationary receiver (still re-sent every second, so it counts only while recent). [STALE]: the last fix is older than
     * [maxAgeMs], the age after which receptions are logged without a position. [MISSING]: no fix at all.
     */
    enum class Gps { FRESH, FIXED, STALE, MISSING }

    fun gps(source: FixSource?, ageMs: Long?, maxAgeMs: Long): Gps = when {
        source == null || ageMs == null -> Gps.MISSING
        ageMs > maxAgeMs -> Gps.STALE
        source == FixSource.MANUAL -> Gps.FIXED
        else -> Gps.FRESH
    }

    /** "23 s", "4 min", "2 h": how old a stale position is, for the short labels. */
    fun age(ms: Long): String = when {
        ms < 120_000 -> "${ms / 1000} s"
        ms < 2 * 3_600_000 -> "${ms / 60_000} min"
        else -> "${ms / 3_600_000} h"
    }
}
