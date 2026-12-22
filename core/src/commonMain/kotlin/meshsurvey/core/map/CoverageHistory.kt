package meshsurvey.core.map

/**
 * Coverage time machine: the measured squares as they stood after each survey day, so a slider can step through how coverage
 * grew, shrank or changed. Built from stored receptions only. A square no one surveyed on a day is not "lost" that day: it keeps
 * its last measured value, and it only counts as weaker or stronger when a later visit measured it again.
 */
object CoverageHistory {
    /** One reception with a position. [snr] may be missing (heard, no value). */
    class Sample(val ms: Long, val lat: Double, val lon: Double, val snr: Double?)

    /** The strength band used for "stronger" and "weaker": ≥ 0 dB, −6 to < 0, < −6 (as on the map). Null: no SNR. */
    fun band(snr: Double?): Int? = when { snr == null || !snr.isFinite() -> null; snr >= 0 -> 2; snr >= -6 -> 1; else -> 0 }

    /** One survey day: its local start, the squares visited that day with their median SNR (null: heard, no value). */
    class Day(val startMs: Long, val visited: Map<Long, Double?>, val receptions: Int)

    /** What the map looked like after [day]: every square measured so far with its latest median, and what changed that day. */
    class State(val day: Int, val latest: Map<Long, Double?>, val new: Set<Long>, val stronger: Set<Long>, val weaker: Set<Long>,
                val revisited: Int)

    class History(val grid: Grid, val days: List<Day>) {
        /** The state after day [k] (0-based). */
        fun after(k: Int): State {
            val latest = HashMap<Long, Double?>()
            val firstDay = HashMap<Long, Int>()
            var new = emptySet<Long>(); var stronger = emptySet<Long>(); var weaker = emptySet<Long>(); var revisited = 0
            for (i in 0..k.coerceIn(0, days.lastIndex)) {
                val d = days[i]
                if (i == k) {
                    new = d.visited.keys.filter { it !in latest }.toSet()
                    val again = d.visited.keys.filter { it in latest }
                    revisited = again.size
                    stronger = again.filter { cmp(latest[it], d.visited[it]) > 0 }.toSet()
                    weaker = again.filter { cmp(latest[it], d.visited[it]) < 0 }.toSet()
                }
                for ((key, m) in d.visited) { latest[key] = m; firstDay.putIfAbsent(key, i) }
            }
            return State(k, latest, new, stronger, weaker, revisited)
        }

        /** +1 when [now] is in a higher band than [before], −1 lower, 0 same or either has no value. */
        private fun cmp(before: Double?, now: Double?): Int {
            val a = band(before) ?: return 0; val b = band(now) ?: return 0
            return b.compareTo(a)
        }
    }

    /**
     * Groups [samples] by survey day ([dayStart] gives the local start of the day a time falls in) and square of [grid]. Days with
     * nothing are skipped. Each square's value for a day is the median SNR of the receptions with a value there.
     */
    fun build(samples: List<Sample>, grid: Grid, dayStart: (Long) -> Long): History {
        val byDay = samples.groupBy { dayStart(it.ms) }.toSortedMap()
        val days = byDay.map { (start, list) ->
            val cells = list.groupBy { grid.key(it.lat, it.lon) }.mapValues { (_, l) -> median(l.mapNotNull { it.snr }) }
            Day(start, cells, list.size)
        }
        return History(grid, days)
    }

    fun median(v: List<Double>): Double? {
        if (v.isEmpty()) return null
        val s = v.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }
}
