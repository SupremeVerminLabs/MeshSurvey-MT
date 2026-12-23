package meshsurvey.core.plan

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Clearance Lab (Astra 08 view 02): the Plan a link profile drawn as a side view with the whole first Fresnel zone, a chosen
 * clearance fraction of it, and a "what if" mast height at either end compared against the current one. All the maths is
 * [Clearance]'s; this only lays it out along the path and adds two declared assumptions:
 *  - [Setup.fraction]: the share of the first Fresnel zone that should stay clear (60 % by default, an illustrative criterion);
 *  - [Setup.vegetationM]: trees or clutter on top of the terrain, a separate assumption that is 0 unless the user sets it.
 *    It applies on land only (terrain above 0 m), never over water.
 * An incomplete profile gives no envelope and no verdict: a missing tile suppresses the whole-path answer.
 */
object ClearanceLab {
    data class Setup(
        val heightAM: Double, val heightBM: Double,
        val fraction: Double = 0.6,
        val vegetationM: Double = 0.0,
    ) {
        fun problems(): List<String> = buildList {
            if (heightAM !in 0.0..300.0 || heightBM !in 0.0..300.0) add("Antenna heights must be 0 to 300 m above the ground")
            if (fraction !in 0.2..1.0) add("The clear share of the Fresnel zone must be 20 to 100 %")
            if (vegetationM !in 0.0..80.0) add("Trees or clutter must be 0 to 80 m")
        }
    }

    /**
     * One envelope along the path, thinned to about [maxPoints] (the tightest point in each stretch is kept, so a peak never
     * drops out). [groundM] includes the earth bulge; [clutterM] is ground plus vegetation. [rayM] is the straight line
     * between antenna tops; [radiusM] the full first Fresnel radius; [targetLowM] the lower edge of the chosen fraction.
     */
    class Envelope(
        val setup: Setup, val totalM: Double, val freqMHz: Double,
        val distM: DoubleArray, val groundM: DoubleArray, val clutterM: DoubleArray, val rayM: DoubleArray,
        val radiusM: DoubleArray, val targetLowM: DoubleArray,
        /** Index (into these arrays) of the lowest margin; -1 when there are no inner points. */
        val worst: Int,
        /** Lowest margin (clearance above clutter minus fraction × radius) along the whole path, metres, and where. */
        val minMarginM: Double, val minMarginAtM: Double,
        /** Lowest straight-line clearance above clutter, metres, and where. */
        val minClearM: Double, val minClearAtM: Double,
    ) {
        val antennaAM get() = rayM.first()
        val antennaBM get() = rayM.last()
        /** Margin at array index [i] (null at the ends, which can't block). */
        fun marginAt(i: Int): Double? = if (i <= 0 || i >= distM.size - 1) null else rayM[i] - setup.fraction * radiusM[i] - clutterM[i]
        fun clearAt(i: Int): Double? = if (i <= 0 || i >= distM.size - 1) null else rayM[i] - clutterM[i]
        /** Nearest array index to a fraction [f] of the way from A to B. */
        fun indexAt(f: Double): Int {
            val d = f.coerceIn(0.0, 1.0) * totalM
            var best = 0
            for (i in distM.indices) if (abs(distM[i] - d) < abs(distM[best] - d)) best = i
            return best
        }
    }

    /** The envelope for one setup, or null while the profile is incomplete or the setup is invalid. */
    fun envelope(profile: List<Double?>, totalM: Double, freqMHz: Double, setup: Setup, k: Double = Clearance.STANDARD_K,
                 maxPoints: Int = 240): Envelope? {
        if (profile.size < 2 || totalM <= 0 || setup.problems().isNotEmpty()) return null
        if (profile.any { it == null || !it.isFinite() }) return null
        val g = profile.map { it!! }
        val n = g.size - 1
        val a = g.first() + setup.heightAM; val b = g.last() + setup.heightBM
        val d = DoubleArray(n + 1) { totalM * it / n }
        val inner = { i: Int -> i in 1 until n }
        val ground = DoubleArray(n + 1) { g[it] + if (inner(it)) Clearance.earthBulge(d[it], totalM - d[it], k) else 0.0 }
        // Trees stand on land only: water (0 m or below in the terrain) gets none, as in Coverage prediction and the planner.
        val clutter = DoubleArray(n + 1) { ground[it] + if (inner(it) && g[it] > 0) setup.vegetationM else 0.0 }
        val ray = DoubleArray(n + 1) { a + (b - a) * it / n }
        val rad = DoubleArray(n + 1) { if (inner(it)) Clearance.fresnelRadius(d[it], totalM - d[it], freqMHz) else 0.0 }
        fun margin(i: Int) = ray[i] - setup.fraction * rad[i] - clutter[i]
        var worst = -1; var minClear = Double.POSITIVE_INFINITY; var clearAt = Double.NaN
        for (i in 1 until n) {
            if (worst < 0 || margin(i) < margin(worst)) worst = i
            val c = ray[i] - clutter[i]
            if (c < minClear) { minClear = c; clearAt = d[i] }
        }
        val keep = sortedSetOf(0, n)
        if (worst > 0) keep += worst
        val innerCount = n - 1
        if (innerCount > 0) {
            val buckets = max(1, maxPoints - 3)
            if (innerCount <= buckets) (1 until n).forEach { keep += it }
            else for (bkt in 0 until buckets) {
                val from = 1 + innerCount * bkt / buckets; val to = 1 + innerCount * (bkt + 1) / buckets
                var best = -1
                for (i in from until to) if (best < 0 || margin(i) < margin(best)) best = i
                if (best >= 0) keep += best
            }
        }
        val idx = keep.toIntArray()
        fun pick(src: DoubleArray) = DoubleArray(idx.size) { src[idx[it]] }
        val low = DoubleArray(n + 1) { ray[it] - setup.fraction * rad[it] }
        val wi = if (worst > 0) idx.indexOf(worst) else -1
        return Envelope(setup, totalM, freqMHz, pick(d), pick(ground), pick(clutter), pick(ray), pick(rad), pick(low), wi,
            if (worst > 0) margin(worst) else Double.POSITIVE_INFINITY, if (worst > 0) d[worst] else Double.NaN,
            if (worst > 0) minClear else Double.POSITIVE_INFINITY, clearAt)
    }

    /** The envelope for a Plan a link result, with its own frequency and k. */
    fun envelope(r: LinkPlan.Result, setup: Setup): Envelope? =
        envelope(r.profile, r.distanceM, r.request.freqMHz, setup, r.request.k)

    /** What the readout says, in plain words. Never "clear" while the profile is incomplete. */
    enum class Verdict { CLEAR, ZONE_ENTERED, LINE_BLOCKED, UNKNOWN }

    fun verdict(e: Envelope?): Verdict = when {
        e == null -> Verdict.UNKNOWN
        e.worst < 0 -> Verdict.CLEAR
        e.minClearM <= 0 -> Verdict.LINE_BLOCKED
        e.minMarginM < 0 -> Verdict.ZONE_ENTERED
        else -> Verdict.CLEAR
    }

    /** A signed margin as shown: "−2.0 m", "+2.0 m". */
    fun signed(m: Double, decimals: Int = 1): String {
        val p = if (decimals == 0) m.roundToInt().toDouble() else (m * 10).roundToInt() / 10.0
        val s = if (decimals == 0) abs(p).roundToInt().toString() else abs(p).toString()
        return (if (p > 0) "+" else if (p < 0) "−" else "") + s + " m"
    }

    /** The headline sentence under the big number. [fractionPct] is the chosen clear share. */
    fun summary(e: Envelope?, fromLabel: String, unknownPoints: Int, totalPoints: Int): String {
        val pct = ((e?.setup?.fraction ?: 0.6) * 100).roundToInt()
        return when (verdict(e)) {
            Verdict.UNKNOWN -> if (unknownPoints > 0) "$unknownPoints of $totalPoints points along the path have no terrain on this device, so no " +
                "whole-path answer is given. Get the missing tiles in Tools > Coverage prediction." else "Check the numbers above."
            Verdict.CLEAR -> "The straight line and $pct % of the first Fresnel zone clear the ground all the way" +
                if (e!!.worst >= 0) ", with ${signed(e.minMarginM).removePrefix("+")} to spare at the tightest point, ${LinkPlan.distText(e.minMarginAtM)} from $fromLabel." else "."
            Verdict.ZONE_ENTERED -> "The straight line clears the ground. Terrain enters the selected $pct % Fresnel envelope " +
                "${LinkPlan.distText(e!!.minMarginAtM)} from $fromLabel."
            Verdict.LINE_BLOCKED -> "The ground blocks the straight line ${LinkPlan.distText(e!!.minClearAtM)} from $fromLabel, so the zone is blocked too."
        }
    }

    /** The comparison line between the current setup and a what-if one. */
    fun compare(base: Envelope?, what: Envelope?): String? {
        if (base == null || what == null || base.worst < 0 || what.worst < 0) return null
        val delta = what.minMarginM - base.minMarginM
        val moved = abs(base.minMarginAtM - what.minMarginAtM) > base.totalM * 0.02
        return "The tightest point ${if (delta >= 0) "gains" else "loses"} ${signed(abs(delta)).removePrefix("+")}" +
            (if (moved) ", and it moves to ${LinkPlan.distText(what.minMarginAtM)} from the start" else "") +
            ". Check the entire path and the terrain's accuracy before changing the site."
    }

    /** Lowest margin for a run of near-end heights (for the elevation slider): pairs of (height, margin), null where unknown. */
    fun sweepNear(profile: List<Double?>, totalM: Double, freqMHz: Double, setup: Setup, heights: List<Double>, k: Double = Clearance.STANDARD_K): List<Pair<Double, Double?>> =
        heights.map { h -> h to envelope(profile, totalM, freqMHz, setup.copy(heightAM = h), k, maxPoints = 8)?.minMarginM?.takeIf { it.isFinite() } }

    /** The smallest near-end height (to [maxM]) that keeps the whole path's margin at or above 0, or null if none does. */
    fun neededNear(profile: List<Double?>, totalM: Double, freqMHz: Double, setup: Setup, maxM: Double = 300.0, k: Double = Clearance.STANDARD_K): Double? {
        fun ok(h: Double): Boolean = envelope(profile, totalM, freqMHz, setup.copy(heightAM = h), k, maxPoints = 8)?.let { it.minMarginM >= 0 } ?: false
        if (!ok(maxM)) return null
        if (ok(0.0)) return 0.0
        var lo = 0.0; var hi = maxM
        repeat(40) { val mid = (lo + hi) / 2; if (ok(mid)) hi = mid else lo = mid }
        return hi
    }
}
