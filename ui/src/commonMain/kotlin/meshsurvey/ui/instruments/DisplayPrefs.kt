package meshsurvey.ui.instruments

/*
 * Visual detail settings for the two-radio Compare screen and the Link test screen (Astra kit, implementation/commonMain/DisplayPrefs.kt).
 * Presentation only: nothing here reaches a radio, a test, a run, the logs or an export. Kept in the app's own settings store
 * ("visual.settings"), never in a survey session or a radio's configuration.
 */

/** The four optional layers on each screen. Keys are stored, so they never change. */
enum class Extra(val key: String) {
    DEVICES("devices"), EVENTS("events"), TREND("trend"), DETAIL("detail")
}

data class DisplayPrefs(val showMoreGui: Boolean = false, val hidden: Set<String> = emptySet()) {
    fun chosen(item: Extra) = item.key !in hidden
    fun visible(item: Extra) = showMoreGui && chosen(item)
    fun choose(item: Extra, on: Boolean) =
        copy(hidden = if (on) hidden - item.key else hidden + item.key)
}

enum class Panel { COMPARE, LINK_TEST }
/** How much the heavier views draw: Full, Balanced, or Battery saver for slower phones. Presentation only. */
enum class Quality(val label: String) { FULL("Full"), BALANCED("Balanced"), SAVER("Battery saver") }

enum class Detail(val label: String) { MINIMAL("Minimal"), STANDARD("Standard"), ENHANCED("Enhanced"), CUSTOM("Custom") }

data class VisualSettings(
    val level: Detail = Detail.STANDARD,
    val compare: DisplayPrefs = DisplayPrefs(),
    val link: DisplayPrefs = DisplayPrefs(),
    val motion: Boolean = true,
    val intro: Boolean = true,
    val quality: Quality = Quality.FULL,
) {
    fun saved(panel: Panel) = if (panel == Panel.COMPARE) compare else link

    /** What the screen shows: Minimal and Standard hide every extra layer, Enhanced shows each chosen one, Custom follows the screen's own switch. */
    fun effective(panel: Panel): DisplayPrefs = when (level) {
        Detail.MINIMAL, Detail.STANDARD -> saved(panel).copy(showMoreGui = false)
        Detail.ENHANCED -> saved(panel).copy(showMoreGui = true)
        Detail.CUSTOM -> saved(panel)
    }

    /** An edit on one screen switches to Custom and keeps what the other screen shows right now. */
    fun edit(panel: Panel, next: DisplayPrefs) = copy(level = Detail.CUSTOM,
        compare = if (panel == Panel.COMPARE) next else effective(Panel.COMPARE),
        link = if (panel == Panel.LINK_TEST) next else effective(Panel.LINK_TEST))

    fun animate(reducedMotion: Boolean, foreground: Boolean) =
        motion && !reducedMotion && foreground && level != Detail.MINIMAL

    fun encode(): Map<String, String> = buildMap {
        put("version", "1")
        put("level", level.name)
        put("intro", intro.toString())
        put("motion", motion.toString())
        put("quality", quality.name)
        for (p in Panel.entries) {
            put(p.name + ".master", saved(p).showMoreGui.toString())
            for (k in Extra.entries) put(p.name + "." + k.key, saved(p).chosen(k).toString())
        }
    }

    /** One `key=value` per line, for the settings store. */
    fun text(): String = encode().entries.joinToString("\n") { "${it.key}=${it.value}" }

    companion object {
        fun decode(values: Map<String, String>): VisualSettings {
            fun flag(key: String, fallback: Boolean) = values[key]?.toBooleanStrictOrNull() ?: fallback
            fun read(p: Panel) = DisplayPrefs(flag(p.name + ".master", false),
                Extra.entries.filterNot { flag(p.name + "." + it.key, true) }.map { it.key }.toSet())
            return VisualSettings(Detail.entries.firstOrNull { it.name == values["level"] } ?: Detail.STANDARD,
                read(Panel.COMPARE), read(Panel.LINK_TEST), flag("motion", true), flag("intro", true),
                Quality.entries.firstOrNull { it.name == values["quality"] } ?: Quality.FULL)
        }

        /** Reads [text]; nothing stored, or a damaged record, gives the standard layout. */
        fun load(text: String?): VisualSettings = decode(text.orEmpty().lineSequence()
            .mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it).trim() to l.substring(it + 1).trim() } }.toMap())
    }
}
