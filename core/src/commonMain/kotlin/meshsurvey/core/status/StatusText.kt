package meshsurvey.core.status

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
}
