package meshsurvey.core.toolkit

import meshsurvey.core.map.MapStyle

/**
 * Windows named workspaces (toolkit M2): a remembered arrangement of the screen for one kind of job. A workspace only sets
 * where you look (open tab, Map + live split and its share, map colours, known nodes); it never starts or stops a radio,
 * a recording or a test. Three come built in; up to [MAX_OWN] of your own are kept, one per line in a settings value.
 */
object Workspaces {
    data class Workspace(
        val id: String, val name: String,
        /** Tab name as in the app's Tab enum. */
        val tab: String,
        val split: Boolean,
        /** Map share of the width in the split view, 0.35–0.75. */
        val splitFrac: Float = 0.58f,
        val style: MapStyle = MapStyle.SIGNAL,
        val showKnown: Boolean = true,
        val builtIn: Boolean = false,
        val note: String = "",
    )

    const val MAX_OWN = 6

    val BUILT_IN = listOf(
        Workspace("field", "Field collection", "MAP", split = false, style = MapStyle.SIGNAL, builtIn = true,
            note = "Map on its own, coloured by signal."),
        Workspace("planning", "Repeater planning", "MAP", split = false, style = MapStyle.SIGNAL, showKnown = true, builtIn = true,
            note = "Map with known nodes. The site finder is under Tools, Plan."),
        Workspace("review", "Review", "MAP", split = true, splitFrac = 0.6f, style = MapStyle.AGE, builtIn = true,
            note = "Map and live packets side by side, coloured by how long ago."),
    )

    /** One workspace per line: id|name|tab|split|frac|style|known. Names lose | and line breaks. */
    fun encode(own: List<Workspace>): String = own.take(MAX_OWN).joinToString("\n") { w ->
        listOf(w.id, clean(w.name), w.tab, if (w.split) "1" else "0", w.splitFrac.toString(), w.style.name, if (w.showKnown) "1" else "0").joinToString("|")
    }

    /** Lines that don't parse are skipped, never guessed. */
    fun decode(text: String?): List<Workspace> = text.orEmpty().lines().mapNotNull { line ->
        val p = line.split("|")
        if (p.size != 7 || p[0].isBlank() || p[1].isBlank()) return@mapNotNull null
        val style = MapStyle.entries.firstOrNull { it.name == p[5] } ?: return@mapNotNull null
        val frac = p[4].toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0.35f, 0.75f) ?: return@mapNotNull null
        Workspace(p[0], p[1], p[2], p[3] == "1", frac, style, p[6] == "1")
    }.take(MAX_OWN)

    fun clean(name: String) = name.replace("|", " ").replace("\n", " ").replace("\r", " ").trim().take(40)

    /** Adds or replaces (same name, case ignored) a workspace of your own; the oldest goes when there are too many. */
    fun save(own: List<Workspace>, w: Workspace): List<Workspace> {
        val name = clean(w.name)
        val rest = own.filterNot { it.name.equals(name, ignoreCase = true) }
        return (rest + w.copy(name = name, builtIn = false)).takeLast(MAX_OWN)
    }

    fun nextId(own: List<Workspace>): String {
        var n = own.size + 1
        while (own.any { it.id == "w$n" }) n++
        return "w$n"
    }
}
