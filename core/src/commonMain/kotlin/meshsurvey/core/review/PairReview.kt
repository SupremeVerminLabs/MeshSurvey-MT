package meshsurvey.core.review

/**
 * Two receivers over the same known sends, one matched minute at a time (Astra 07 pack, contract kept as delivered).
 *
 * Input contract: distinct known sends and unique receptions are already counted in matched half-open time bins, one series at
 * a time. The series identity includes the sender, protocol, direction and controlled setup, so two different tests never
 * share a denominator. An observer that was not logging for the whole bin, or a count that is not available, is a gap (null),
 * never a zero. A real zero stays a result.
 *
 * The result is the mean of A minus B in percentage points over the eligible windows (each window weighs the same). Windows
 * with fewer than [compare]'s minSends known sends, or a gap on either side, are excluded and counted. No eligible window
 * means no estimate (null), not 0.
 */
object PairReview {
    data class Window(val series: String, val minute: Long, val sent: Int, val a: Int?, val b: Int?) {
        init {
            require(series.isNotBlank() && sent > 0)
            require(listOfNotNull(a, b).all { it in 0..sent })
        }
    }

    data class Result(val used: Int, val excluded: Int, val meanPoints: Double?)

    fun compare(rows: List<Window>, minSends: Int): Result {
        require(minSends > 0)
        require(rows.map { it.series }.distinct().size <= 1) { "one series at a time" }
        require(rows.map { it.minute }.toSet().size == rows.size) { "one window per minute" }
        val changes = rows.mapNotNull { r ->
            if (r.sent < minSends || r.a == null || r.b == null) null else 100.0 * (r.a - r.b) / r.sent
        }
        return Result(changes.size, rows.size - changes.size, if (changes.isEmpty()) null else changes.average())
    }
}
