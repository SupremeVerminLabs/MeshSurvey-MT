package meshsurvey.core.toolkit

/**
 * "Ready to survey?" (toolkit section 4): one short checklist of radio, firmware, what is being heard, GPS, logging,
 * sending, map and terrain, each with the one step that fixes it. Read-only: it reads what the app already knows and asks
 * the radios nothing. A line is only "ready" when the app has actually seen it; anything not checked says so.
 */
object Readiness {
    enum class State { READY, CHECK, MISSING, INFO }

    /** One connected (or wanted) radio, as the app sees it now. */
    data class Radio(
        val label: String,
        /** "meshcore", "meshtastic" or null when not known yet. */
        val protocol: String?,
        val ready: Boolean, val connecting: Boolean, val failed: Boolean,
        val firmware: String?, val preset: String?, val region: String?,
        /** Seconds since this radio last heard a packet; null = nothing yet this session. */
        val lastHeardS: Long?,
    )

    enum class Gps { NONE, TYPED, STALE, FRESH }

    data class Input(
        val radios: List<Radio>,
        val gps: Gps, val gpsAccuracyM: Double?, val gpsAgeS: Long?,
        val rxOnly: Boolean, val experimentalTx: Boolean,
        val offlineMap: Boolean,
        /** Terrain tiles around the map centre: on this device / needed. */
        val terrainHere: Int, val terrainNeeded: Int,
        /** Receptions saved this session. */
        val savedThisSession: Int,
        /** The map is drawn from a map file (MBTiles) on this device. */
        val mapFile: Boolean = false,
    )

    data class Item(val key: String, val title: String, val state: State, val detail: String, val fix: String? = null)

    private const val QUIET_S = 600L

    fun check(i: Input): List<Item> = buildList {
        val ready = i.radios.filter { it.ready }
        // Radio
        add(when {
            i.radios.isEmpty() -> Item("radio", "Radio", State.MISSING, "No radio connected.", "Open Radios and connect one (Bluetooth, USB or network).")
            ready.isEmpty() && i.radios.any { it.connecting } -> Item("radio", "Radio", State.CHECK, "Still connecting to ${i.radios.first { it.connecting }.label}.",
                "Give it a moment; if it stays here, open Radios and try again.")
            ready.isEmpty() -> Item("radio", "Radio", State.CHECK, "${i.radios.first().label} is not connected.", "Open Radios and try again.")
            else -> Item("radio", "Radio", State.READY, ready.joinToString("; ") { r ->
                r.label + listOfNotNull(proto(r.protocol), r.preset, r.region).joinToString(", ").let { if (it.isEmpty()) "" else " ($it)" } } +
                (i.radios.count { it.failed }.takeIf { it > 0 }?.let { " · $it other${if (it == 1) "" else "s"} could not connect" } ?: ""))
        })
        if (ready.isNotEmpty()) {
            // Firmware: reported or not; no judgement of versions, because the app has no trusted list of good ones
            val noFw = ready.filter { it.firmware.isNullOrBlank() }
            add(if (noFw.isEmpty()) Item("firmware", "Firmware", State.READY, ready.joinToString("; ") { "${it.label} ${it.firmware}" })
                else Item("firmware", "Firmware", State.CHECK, "${noFw.joinToString { it.label }} ha${if (noFw.size == 1) "s" else "ve"} not reported a firmware version yet.",
                    "It usually arrives a few seconds after connecting; reconnect if it doesn't."))
            // Two radios of one protocol on different settings: their results are not comparable
            ready.groupBy { it.protocol }.filterKeys { it != null }.values.firstOrNull { g -> g.size > 1 && g.map { it.preset to it.region }.distinct().size > 1 }?.let { g ->
                add(Item("settings", "Same settings", State.CHECK, "${g.joinToString { "${it.label} ${it.preset ?: "?"}/${it.region ?: "?"}" }} differ.",
                    "Compare results only between radios on the same preset and region."))
            }
            // Heard
            val heard = ready.mapNotNull { it.lastHeardS }.minOrNull()
            add(when {
                heard == null -> Item("heard", "Hearing the mesh", State.CHECK, "Nothing heard yet this session.",
                    "Quiet meshes can take minutes. If nothing comes, check the antenna is on and the preset and region match your area.")
                heard > QUIET_S -> Item("heard", "Hearing the mesh", State.CHECK, "Nothing heard for ${heard / 60} min.",
                    "Could be a quiet mesh; check the antenna and the preset if it was busy before.")
                else -> Item("heard", "Hearing the mesh", State.READY, "Last packet ${ago(heard)} ago.")
            })
        }
        // GPS
        add(when (i.gps) {
            Gps.NONE -> Item("gps", "Position", State.MISSING, "No position.", "Open Settings > GPS and pick a source.")
            Gps.TYPED -> Item("gps", "Position", State.INFO, "A typed position: fine for a station that stays put, not for driving or walking.")
            Gps.STALE -> Item("gps", "Position", State.CHECK, "The last fix is ${ago(i.gpsAgeS ?: 0)} old, so new receptions are saved without a place.",
                "Get a clear view of the sky, or check that location is on.")
            Gps.FRESH -> if ((i.gpsAccuracyM ?: 0.0) > 50) Item("gps", "Position", State.CHECK, "GPS is rough (±${i.gpsAccuracyM!!.toInt()} m): squares may land in the wrong place.",
                "Wait for a better fix before driving.")
                else Item("gps", "Position", State.READY, "GPS " + (i.gpsAccuracyM?.let { "±${it.toInt()} m" } ?: "fresh") + ".")
        })
        // Logging follows from the two above
        val placeOk = i.gps == Gps.FRESH || i.gps == Gps.TYPED
        add(if (ready.isNotEmpty() && placeOk) Item("logging", "Saving receptions", State.READY,
                "Each packet heard is saved with a place. ${i.savedThisSession} saved this session.")
            else Item("logging", "Saving receptions", State.CHECK, "Not yet: it needs a connected radio and a usable position (see above)."))
        // Sending
        add(if (i.rxOnly || !i.experimentalTx) Item("sending", "Sending", State.READY, "Listen only: this app will not transmit.")
            else Item("sending", "Sending", State.INFO, "Experimental transmit is on: tools marked Sends can transmit when you start them.",
                "Turn on RX only in Settings if you only want to listen."))
        // Map and terrain
        add(when {
            i.mapFile -> Item("map", "Map", State.READY, "Drawn from a map file on this device, so it works without signal.")
            i.offlineMap -> Item("map", "Map", State.INFO, "Offline mode: only map tiles already saved on this device show.")
            else -> Item("map", "Map", State.INFO, "Map tiles load from the internet as you move. Without signal, only tiles seen before show.",
                "For areas without signal, add a map file (MBTiles) in Settings > Map tiles before you go.")
        })
        add(when {
            i.terrainNeeded == 0 -> Item("terrain", "Terrain", State.INFO, "No terrain needed here.")
            i.terrainHere >= i.terrainNeeded -> Item("terrain", "Terrain", State.READY, "Terrain for this area is on this device (site finder, link planning, prediction).")
            else -> Item("terrain", "Terrain", State.INFO, (if (i.terrainNeeded == 1) "The terrain for this area is not on this device. "
                else "${i.terrainNeeded - i.terrainHere} of ${i.terrainNeeded} terrain tiles for this area are not on this device. ") +
                "Surveying works without it; only the planning tools need it.", "Get it in Tools > Plan > Coverage prediction.")
        })
    }

    /** The first line: "Ready to survey" or how many things to look at. */
    fun summary(items: List<Item>): String {
        val n = items.count { it.state == State.CHECK || it.state == State.MISSING }
        return if (n == 0) "Ready to survey" else "$n thing${if (n == 1) "" else "s"} to look at before you go"
    }

    private fun proto(p: String?) = when (p) { "meshcore" -> "MeshCore"; "meshtastic" -> "Meshtastic"; else -> null }
    private fun ago(s: Long) = if (s < 90) "$s s" else if (s < 5400) "${s / 60} min" else "${s / 3600} h"
}
