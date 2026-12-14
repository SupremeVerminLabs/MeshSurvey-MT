package meshsurvey.core.plan

import kotlin.math.sqrt

/**
 * Line-of-sight and first Fresnel zone clearance over a terrain profile, with earth curvature by an effective radius
 * factor k (4/3 for a standard atmosphere). Optical clearance and Fresnel clearance are reported separately. A profile
 * point that is unknown (null: no tile or a void) makes the whole path unknown, never clear.
 */
object Clearance {
    const val EARTH_RADIUS_M = 6_371_000.0
    const val SPEED_OF_LIGHT = 299_792_458.0
    const val STANDARD_K = 4.0 / 3.0

    enum class Status(val label: String) {
        CLEAR("Clear"), FRESNEL_INTRUSION("Line of sight, Fresnel zone partly blocked"), OBSTRUCTED("Blocked"), UNKNOWN("Unknown terrain")
    }

    /** First Fresnel zone radius, metres, at [d1M] from one end and [d2M] from the other. */
    fun fresnelRadius(d1M: Double, d2M: Double, freqMHz: Double): Double {
        val lambda = SPEED_OF_LIGHT / (freqMHz * 1e6)
        return sqrt(lambda * d1M * d2M / (d1M + d2M))
    }

    /** How far the earth bulges into a straight path at a point, metres. */
    fun earthBulge(d1M: Double, d2M: Double, k: Double = STANDARD_K): Double = d1M * d2M / (2 * k * EARTH_RADIUS_M)

    data class Result(
        val status: Status,
        /** Smallest gap between the ray and the curved terrain, metres (negative: terrain above the ray). NaN when unknown. */
        val minClearanceM: Double,
        /** Smallest of clearance minus 60% of the first Fresnel radius, metres. NaN when unknown. */
        val minFresnelMarginM: Double,
        /** Profile index where [minFresnelMarginM] occurs (-1 when unknown or no inner points). */
        val worstIndex: Int,
    )

    /**
     * [groundM] is the terrain along the path, evenly spaced, both ends included; [totalM] its length. Antennas stand
     * [hAM] and [hBM] above the ground at the two ends. Only inner points can block.
     */
    fun analyze(groundM: List<Double?>, totalM: Double, freqMHz: Double, hAM: Double, hBM: Double, k: Double = STANDARD_K): Result {
        require(groundM.size >= 2 && totalM > 0)
        if (groundM.any { it == null || !it.isFinite() }) return Result(Status.UNKNOWN, Double.NaN, Double.NaN, -1)
        val g = groundM.map { it!! }
        val n = g.size - 1
        val a = g.first() + hAM; val b = g.last() + hBM
        var minClear = Double.POSITIVE_INFINITY; var minMargin = Double.POSITIVE_INFINITY; var worst = -1
        for (i in 1 until n) {
            val d1 = totalM * i / n; val d2 = totalM - d1
            val ray = a + (b - a) * i / n
            val clear = ray - (g[i] + earthBulge(d1, d2, k))
            val margin = clear - 0.6 * fresnelRadius(d1, d2, freqMHz)
            if (clear < minClear) minClear = clear
            if (margin < minMargin) { minMargin = margin; worst = i }
        }
        if (worst < 0) return Result(Status.CLEAR, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, -1)
        val st = when { minClear <= 0 -> Status.OBSTRUCTED; minMargin < 0 -> Status.FRESNEL_INTRUSION; else -> Status.CLEAR }
        return Result(st, minClear, minMargin, worst)
    }

    /**
     * Drawing data for a path profile (toolkit 2A). [ground] already has the earth bulge added, so it can be drawn against
     * the straight [ray] from one antenna top to the other; [fresnelLow] is the bottom of 60% of the first Fresnel zone.
     * Long paths are thinned to about [maxPoints] by keeping, in each stretch, the point where the ground comes closest to
     * the radio path, so a single peak is never dropped. [worst] is the tightest point (index into these arrays; -1 when
     * the path has no inner points). Null when any point is unknown.
     */
    class Chart(val distM: DoubleArray, val ground: DoubleArray, val ray: DoubleArray, val fresnelLow: DoubleArray, val worst: Int,
                val minY: Double, val maxY: Double, val totalM: Double)

    fun chart(groundM: List<Double?>, totalM: Double, freqMHz: Double, hAM: Double, hBM: Double, k: Double = STANDARD_K,
              maxPoints: Int = 160): Chart? {
        if (groundM.size < 2 || totalM <= 0 || groundM.any { it == null || !it.isFinite() }) return null
        val g = groundM.map { it!! }
        val n = g.size - 1
        val a = g.first() + hAM; val b = g.last() + hBM
        val d = DoubleArray(n + 1) { totalM * it / n }
        val gr = DoubleArray(n + 1) { g[it] + if (it == 0 || it == n) 0.0 else earthBulge(d[it], totalM - d[it], k) }
        val ray = DoubleArray(n + 1) { a + (b - a) * it / n }
        val low = DoubleArray(n + 1) { if (it == 0 || it == n) ray[it] else ray[it] - 0.6 * fresnelRadius(d[it], totalM - d[it], freqMHz) }
        fun margin(i: Int) = low[i] - gr[i]
        var worst = -1
        for (i in 1 until n) if (worst < 0 || margin(i) < margin(worst)) worst = i
        // Thin: ends, the worst point, and in each bucket the point with the smallest margin
        val keep = sortedSetOf(0, n)
        if (worst > 0) keep += worst
        val inner = n - 1
        if (inner > 0) {
            val buckets = maxOf(1, maxPoints - 3)
            if (inner <= buckets) (1 until n).forEach { keep += it }
            else for (bkt in 0 until buckets) {
                val from = 1 + inner * bkt / buckets; val to = 1 + inner * (bkt + 1) / buckets
                var best = -1
                for (i in from until to) if (best < 0 || margin(i) < margin(best)) best = i
                if (best >= 0) keep += best
            }
        }
        val idx = keep.toIntArray()
        val minY = idx.minOf { minOf(gr[it], low[it]) }
        val maxY = idx.maxOf { maxOf(gr[it], ray[it]) }
        return Chart(DoubleArray(idx.size) { d[idx[it]] }, DoubleArray(idx.size) { gr[idx[it]] }, DoubleArray(idx.size) { ray[idx[it]] },
            DoubleArray(idx.size) { low[idx[it]] }, if (worst > 0) idx.indexOf(worst) else -1, minY, maxY, totalM)
    }
}
