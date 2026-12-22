package meshsurvey.ui.instruments

/*
 * Settings for the field instrument views (radio rack, signal waterfall, four-radio arena, antenna polar study, survey HUD).
 * Presentation only: nothing here reaches a radio, a recording, the logs or an export. Kept in the app's own settings store
 * ("instruments.settings"), next to, and independent of, the Visual detail record.
 */

/** The instrument views. Each one is switched on or off on its own. Keys are stored, so they never change. */
enum class Instrument(val key: String, val label: String, val about: String) {
    RACK("rack", "Radio rack", "Connected radios as rack units with status lights, battery and the last packet."),
    WATERFALL("waterfall", "Signal waterfall", "Scrolling packets, RSSI, SNR and airtime. Built from packets, not a spectrum scan."),
    ARENA("arena", "Four-radio arena", "Up to four receivers side by side, with missed packets and matched windows."),
    POLAR("polar", "Antenna polar study", "Bearing sweeps drawn as a polar pattern, with antennas overlaid."),
    HUD("hud", "Survey heads-up display", "Big, sunlight-readable readouts for heading, speed, GPS, radios and recording."),
}

/** How much drawing work the instrument views do: Low for older phones (flat panels, no motion), High for the full look. */
enum class Quality(val label: String) { LOW("Low"), MEDIUM("Medium"), HIGH("High") }

data class InstrumentPrefs(
    /** Views switched off (by key). Every view is on until switched off. */
    val off: Set<String> = emptySet(),
    val quality: Quality = Quality.HIGH,
    /** The Radios tab shows the connected radios as rack units instead of cards. */
    val radiosAsRack: Boolean = false,
    /** HUD readouts chosen (by key); empty means the standard set. */
    val hudItems: List<String> = emptyList(),
    /** HUD in the high-contrast sunlight look (black on white, heavy type). */
    val hudSunlight: Boolean = false,
    /** HUD in feet and miles per hour instead of metres and km/h. */
    val hudImperial: Boolean = false,
) {
    fun chosen(i: Instrument) = i.key !in off
    fun choose(i: Instrument, on: Boolean) = copy(off = if (on) off - i.key else off + i.key)

    /** Whether [i] shows: Minimal visual detail hides every instrument view, otherwise each follows its own switch. */
    fun shown(i: Instrument, detail: Detail) = detail != Detail.MINIMAL && chosen(i)

    /** Show more GUI for the instruments: Enhanced visual detail adds the extra rows (airtime, firmware, link drops and the like). */
    fun more(detail: Detail) = detail == Detail.ENHANCED

    /** Bevels and the third dimension; off at Low quality. */
    val depth: Boolean get() = quality != Quality.LOW

    /** Gradient shading; High quality only. */
    val shading: Boolean get() = quality == Quality.HIGH

    /** Whether instrument lights may flash, given the app's own motion rule (Motion switch, Minimal, the device setting). */
    fun animate(motionAllowed: Boolean) = motionAllowed && quality != Quality.LOW

    /** One `key=value` per line, for the settings store. */
    fun text(): String = buildList {
        add("version=1")
        add("quality=${quality.name}")
        add("rack=$radiosAsRack")
        for (i in Instrument.entries) add("${i.key}=${chosen(i)}")
        if (hudItems.isNotEmpty()) add("hud.items=${hudItems.joinToString(",")}")
        add("hud.sunlight=$hudSunlight")
        add("hud.imperial=$hudImperial")
    }.joinToString("\n")

    companion object {
        /** Reads [text]; nothing stored, or a damaged record, gives the defaults. */
        fun load(text: String?): InstrumentPrefs {
            val v = text.orEmpty().lineSequence()
                .mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it).trim() to l.substring(it + 1).trim() } }.toMap()
            fun flag(key: String, fallback: Boolean) = v[key]?.toBooleanStrictOrNull() ?: fallback
            return InstrumentPrefs(
                off = Instrument.entries.filterNot { flag(it.key, true) }.map { it.key }.toSet(),
                quality = Quality.entries.firstOrNull { it.name == v["quality"] } ?: Quality.HIGH,
                radiosAsRack = flag("rack", false),
                hudItems = v["hud.items"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
                hudSunlight = flag("hud.sunlight", false),
                hudImperial = flag("hud.imperial", false),
            )
        }
    }
}

/**
 * Where a value on an instrument comes from. Every reading carries one, and every view shows it, so a radio's own report is never
 * mistaken for a measurement, and a guess never for either.
 */
enum class Origin(val mark: String, val word: String) {
    MEASURED("●", "measured by this app"),
    REPORTED("◇", "reported by the radio"),
    PREDICTED("△", "predicted"),
    UNKNOWN("?", "unknown"),
}

/** One labelled value on an instrument. [value] is "--" while unknown. */
data class Reading(val key: String, val label: String, val value: String, val origin: Origin) {
    companion object {
        fun unknown(key: String, label: String) = Reading(key, label, "--", Origin.UNKNOWN)
    }
}
