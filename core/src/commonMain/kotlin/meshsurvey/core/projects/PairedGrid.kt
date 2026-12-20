package meshsurvey.core.projects

/** Call with two complete, distinct observation windows in chronological order.
 * Create series from controlled setup + grid definition + link direction and protocol.
 * Confirm the changed variable and window completeness before aggregating.
 */
object PairedGrid {
    data class Cell(val east: Int, val north: Int)
    data class Counts(val cell: Cell, val sent: Int, val received: Int) {
        init { require(sent in 1..1_000_000 && received in 0..sent) }
        val percentage get() = 100.0 * received / sent
    }
    data class Window(val series: String, val dayIndex: Long, val counts: List<Counts>)
    data class Summary(val paired: Int, val missing: Int, val thin: Int, val improved: Int,
                       val declined: Int, val unchanged: Int, val meanChangePP: Double?)
    fun compare(a: Window, b: Window, minimum: Int = 10): Summary {
        require(a.dayIndex < b.dayIndex && minimum > 0)
        require(a.series.isNotBlank() && a.series == b.series)
        fun index(w: Window) = w.counts.associateBy { it.cell }.also {
            require(it.size == w.counts.size) { "Duplicate cell" }
        }
        val left = index(a)
        val right = index(b)
        var missing = 0
        var thin = 0
        var up = 0
        var down = 0
        var same = 0
        var net = 0.0
        for (key in left.keys + right.keys) {
            val x = left[key]
            val y = right[key]
            when {
                x == null || y == null -> missing++
                minOf(x.sent,y.sent) < minimum -> thin++
                else -> {
                    val delta = y.percentage - x.percentage
                    net += delta
                    when {
                        delta >= 1e-6 -> up++
                        delta <= -1e-6 -> down++
                        else -> same++
                    }
                }
            }
        }
        val pairs = up + down + same
        return Summary(pairs,missing,thin,up,down,same,if (pairs == 0) null else net/pairs)
    }
}
