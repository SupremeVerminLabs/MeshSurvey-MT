package meshsurvey.core.community

/**
 * Whether the map's "Community squares" layer starts on, and how its on/off choice is remembered.
 *
 * The layer is on by default for anyone using the built-in community server. A user who turns it off in the Layers menu keeps it
 * off on later launches (and the other way round). Saved Off, Custom and legacy-sheet choices start with the layer off, so an
 * upgrade never starts contacting a server the user chose earlier; turning it on there is remembered too. Showing the layer never
 * uploads anything, and nothing is downloaded while Settings → Community is Off or its map download switch is off.
 */
object CommunityLayer {
    /** Meta key holding the user's own choice: "1" on, "0" off, missing = never chosen. */
    const val META_KEY = "map_community"

    fun startsOn(saved: String?, s: ShareSettings): Boolean = when (saved) {
        "1" -> s.destination != Destination.OFF
        "0" -> false
        else -> s.destination == Destination.COMMUNITY
    }

    fun saved(on: Boolean): String = if (on) "1" else "0"

    /** Legend note when the layer is on but nothing can be downloaded; null when downloads are allowed. */
    fun blockedNote(s: ShareSettings): String? = when {
        s.destination == Destination.OFF -> "Community sharing is off in Settings > Community, so no squares are downloaded."
        !s.downloadMap -> "Showing community coverage is switched off in Settings > Community."
        else -> null
    }
}
