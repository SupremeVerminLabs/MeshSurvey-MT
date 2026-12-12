package meshsurvey.core.status

/**
 * Responsive table columns (the Windows packet table): as many columns as fit the width, in priority order, each at least
 * its minimum width; the space left over goes to the columns that can use it (names, packet types), so the table fills the
 * window instead of sitting in a fixed-width strip.
 */
object TableLayout {
    /** A column: lower [priority] is kept longer as the window narrows; [weight] is its share of spare width (0 = fixed). */
    data class Col(val key: String, val minDp: Int, val weight: Float = 0f, val priority: Int = 0)
    data class Placed(val key: String, val widthDp: Int)

    /** Columns that fit [availableDp], in their original order. The first-priority column is always kept. */
    fun fit(cols: List<Col>, availableDp: Int): List<Placed> {
        if (cols.isEmpty()) return emptyList()
        val kept = HashSet<String>()
        var used = 0
        for (c in cols.sortedBy { it.priority }) {
            if (kept.isEmpty() || used + c.minDp <= availableDp) { kept += c.key; used += c.minDp }
        }
        val shown = cols.filter { it.key in kept }
        val spare = (availableDp - used).coerceAtLeast(0)
        val totalWeight = shown.sumOf { it.weight.toDouble() }
        return shown.map { c ->
            val extra = if (totalWeight > 0) (spare * c.weight / totalWeight).toInt() else 0
            Placed(c.key, c.minDp + extra)
        }
    }
}

/** The compact live statistics strip: direct share, median SNR and packets per minute over the recent receptions. */
object LiveStats {
    data class Rx(val rxMs: Long, val hopsAway: Int?, val snr: Double?)
    data class Summary(
        /** Share of receptions heard directly (0 hops), of those whose hop count is known; null when none is known. */
        val directPct: Int?,
        /** Median SNR of the receptions that report one. */
        val medianSnr: Double?,
        /** Receptions per minute over the last [windowMs]. */
        val perMinute: Double,
    )

    fun summarize(recent: List<Rx>, nowMs: Long, windowMs: Long = 5 * 60_000L): Summary {
        val known = recent.mapNotNull { it.hopsAway }
        val direct = if (known.isEmpty()) null else (known.count { it == 0 } * 100 + known.size / 2) / known.size
        val snrs = recent.mapNotNull { it.snr }.sorted()
        val median = when {
            snrs.isEmpty() -> null
            snrs.size % 2 == 1 -> snrs[snrs.size / 2]
            else -> (snrs[snrs.size / 2 - 1] + snrs[snrs.size / 2]) / 2
        }
        val inWindow = recent.count { it.rxMs in (nowMs - windowMs)..nowMs }
        return Summary(direct, median, inWindow * 60_000.0 / windowMs)
    }
}
