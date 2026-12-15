package meshsurvey.core.map

/**
 * What measured squares are coloured by (toolkit M2, map style selector). Squares that only hold test or probe results, or
 * "surveyed, nothing heard", keep their own colours in every style, so a style never hides what a send got.
 * Prediction error is not here: it is the measured-vs-predicted view, on whenever a prediction is loaded and compare is on.
 */
enum class MapStyle(val label: String, val question: String) {
    SIGNAL("Signal", "How strong was the best signal here?"),
    AGE("Age", "How long ago was anything heard here?"),
    EVIDENCE("Evidence", "How many receptions back this square up?"),
    OVERLAP("Overlap", "How many different transmitters were heard here?"),
}

object MapStyles {
    /** One band of a style's legend: [color] for squares whose value is at least [from] (bands are listed best first). */
    data class Band(val from: Double, val label: String, val color: Long)

    private const val HOUR = 3_600_000.0
    // Age: newest is brightest; "older" fades to grey so stale squares read as stale.
    private val AGE = listOf(
        Band(-1.0 * HOUR, "Under 1 hour ago", 0xFF00BFA5L),
        Band(-24.0 * HOUR, "Under 1 day", 0xFF26A69AL),
        Band(-7 * 24.0 * HOUR, "Under 1 week", 0xFF5C9E96L),
        Band(-30 * 24.0 * HOUR, "Under 30 days", 0xFF7F9A97L),
        Band(Double.NEGATIVE_INFINITY, "Older", 0xFF9E9E9EL),
    )
    // Evidence: more receptions = more confidence the square's colour is real.
    private val EVIDENCE = listOf(
        Band(20.0, "20 or more receptions", 0xFF283593L),
        Band(5.0, "5 to 19", 0xFF3F51B5L),
        Band(2.0, "2 to 4", 0xFF7986CBL),
        Band(Double.NEGATIVE_INFINITY, "1 reception (weak evidence)", 0xFFC5CAE9L),
    )
    // Overlap: more distinct transmitters = more redundancy in the mesh here.
    private val OVERLAP = listOf(
        Band(5.0, "5 or more transmitters", 0xFF6A1B9AL),
        Band(3.0, "3 or 4", 0xFF9C27B0L),
        Band(2.0, "2", 0xFFCE93D8L),
        Band(Double.NEGATIVE_INFINITY, "1 (or sender unknown)", 0xFFF3E5F5L),
    )

    /** Legend bands for a non-signal style; empty for SIGNAL, whose legend is the SNR or RSSI scale. */
    fun bands(style: MapStyle): List<Band> = when (style) {
        MapStyle.SIGNAL -> emptyList()
        MapStyle.AGE -> AGE
        MapStyle.EVIDENCE -> EVIDENCE
        MapStyle.OVERLAP -> OVERLAP
    }

    /** The value a style ranks a square by; null when the square has no reception (its class colour applies). */
    fun value(c: CellStats, style: MapStyle, nowMs: Long): Double? = if (c.observations == 0) null else when (style) {
        MapStyle.SIGNAL -> null
        MapStyle.AGE -> c.newestMs?.let { -(nowMs - it).coerceAtLeast(0L).toDouble() }
        MapStyle.EVIDENCE -> c.observations.toDouble()
        MapStyle.OVERLAP -> c.heardFrom.size.coerceAtLeast(1).toDouble()
    }

    /** Colour of a measured square in a non-signal style; null means "use the signal colour or the class colour". */
    fun color(c: CellStats, style: MapStyle, nowMs: Long): Long? {
        val v = value(c, style, nowMs) ?: return null
        return bands(style).first { v >= it.from }.color
    }
}
