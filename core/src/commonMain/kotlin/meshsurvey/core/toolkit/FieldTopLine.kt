package meshsurvey.core.toolkit

/**
 * The Field Edition map's top line, as words: what the map shows (one radio or all of them), which protocol, the GPS,
 * whether receptions are being logged, and what this app may send. Each part carries a tone, and the words alone say the
 * same thing, so nothing depends on colour. The sending radio is named on its own, apart from the map's radio filter.
 */
object FieldTopLine {
    enum class Tone { NORMAL, GOOD, WARN, ALERT }
    /** RX_ONLY: nothing can be sent. ARMED: this app may send (experimental transmit on, RX-only off). SENDING: it is. */
    enum class Tx { RX_ONLY, ARMED, SENDING }

    data class Input(
        /** The radio the map is filtered to, or null for all radios. */
        val viewRadio: String?,
        /** Radios connected now (simulated ones excluded). */
        val liveRadios: Int,
        /** "meshcore", "meshtastic" or null for both. */
        val protocol: String?,
        /** GPS in a few words, for example "±5 m" or "stale 40 s". */
        val gps: String,
        val gpsUsable: Boolean,
        /** At least one radio is listening and the position is usable, so receptions are logged with a place. */
        val logging: Boolean,
        val tx: Tx,
        /** Labels of the radios sending now (empty unless [tx] is SENDING). */
        val sendingOn: List<String> = emptyList(),
    )

    data class Part(val key: String, val text: String, val tone: Tone)

    fun parts(i: Input): List<Part> = buildList {
        add(Part("view", when {
            i.liveRadios == 0 -> "No radio"
            i.viewRadio != null -> "Showing ${i.viewRadio}"
            i.liveRadios == 1 -> "Showing this radio"
            else -> "Showing all ${i.liveRadios} radios"
        }, if (i.liveRadios == 0) Tone.WARN else Tone.NORMAL))
        add(Part("protocol", when (i.protocol) { "meshcore" -> "MeshCore"; "meshtastic" -> "Meshtastic"; else -> "Both protocols" }, Tone.NORMAL))
        add(Part("gps", "GPS ${i.gps}", if (i.gpsUsable) Tone.GOOD else Tone.WARN))
        add(Part("logging", if (i.logging) "Logging" else "Not logging", if (i.logging) Tone.GOOD else Tone.WARN))
        add(when (i.tx) {
            Tx.RX_ONLY -> Part("tx", "RX only", Tone.GOOD)
            Tx.ARMED -> Part("tx", "TX allowed", Tone.NORMAL)
            Tx.SENDING -> Part("tx", "Sending on " + i.sendingOn.joinToString().ifBlank { "this app" }, Tone.ALERT)
        })
    }

    /** The whole line for screen readers and the desktop status bar. */
    fun text(i: Input): String = parts(i).joinToString(" · ") { it.text }
}
