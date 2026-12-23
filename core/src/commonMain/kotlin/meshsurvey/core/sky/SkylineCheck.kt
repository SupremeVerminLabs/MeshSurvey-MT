package meshsurvey.core.sky

import meshsurvey.core.plan.Clearance
import meshsurvey.core.plan.Elevation
import meshsurvey.core.plan.LinkPlan
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Skyline Check (Astra 08 view 04): from one end of a link, how high the far antenna sits above the modelled terrain horizon
 * and above a skyline the operator traced (trees, buildings) that a bare-earth profile misses. Optical geometry only, kept
 * apart from the RF clearance calculation. Angles are degrees above the eye's horizontal, with the earth's curve by the
 * effective radius factor k. A gap smaller than the stated pose uncertainty is "unresolved", never a pass or a fail.
 */
object SkylineCheck {
    private const val R = Clearance.EARTH_RADIUS_M

    /**
     * Height of the phone camera above the ground when someone traces the skyline, metres. A traced canopy is an angle seen
     * from here, so the target it is compared with must be seen from here too, not from the mast top: near trees shift by
     * many degrees between the two (parallax).
     */
    const val PHONE_EYE_M = 1.5

    /** Elevation angle from an eye at [eyeM] (above sea level) to a point [distM] away at [heightM] (above sea level). */
    fun angleDeg(eyeM: Double, distM: Double, heightM: Double, k: Double = Clearance.STANDARD_K): Double =
        atan2(heightM - eyeM - distM * distM / (2 * k * R), distM) * 180 / PI

    /** The highest terrain angle and how far away it is. */
    data class Horizon(val angleDeg: Double, val atM: Double)

    /**
     * The terrain horizon along a profile seen from its first point, eye [eyeHeightM] above the ground there. Only points
     * between the ends count (the far end is the target). Null if any point is unknown: a gap never reads as clear.
     */
    fun horizon(profile: List<Double?>, totalM: Double, eyeHeightM: Double, k: Double = Clearance.STANDARD_K): Horizon? {
        if (profile.size < 3 || profile.any { it == null || !it.isFinite() }) return null
        val n = profile.size - 1
        val eye = profile.first()!! + eyeHeightM
        var best: Horizon? = null
        for (i in 1 until n) {
            val d = totalM * i / n
            val a = angleDeg(eye, d, profile[i]!!, k)
            if (best == null || a > best.angleDeg) best = Horizon(a, d)
        }
        return best
    }

    /** The far antenna's angle from the near antenna, along a Plan a link profile. Null while either end is unknown. */
    fun targetAngle(profile: List<Double?>, totalM: Double, eyeHeightM: Double, targetHeightM: Double, k: Double = Clearance.STANDARD_K): Double? {
        val g0 = profile.firstOrNull() ?: return null; val g1 = profile.lastOrNull() ?: return null
        return angleDeg(g0 + eyeHeightM, totalM, g1 + targetHeightM, k)
    }

    /** The point [distM] along true bearing [bearingDeg] from a start, on a sphere. */
    fun destination(lat: Double, lon: Double, bearingDeg: Double, distM: Double): Pair<Double, Double> {
        val d = distM / R; val b = bearingDeg * PI / 180; val p1 = lat * PI / 180; val l1 = lon * PI / 180
        val p2 = asin(sin(p1) * cos(d) + cos(p1) * sin(d) * cos(b))
        val l2 = l1 + atan2(sin(b) * sin(d) * cos(p1), cos(d) - sin(p1) * sin(p2))
        return p2 * 180 / PI to ((l2 * 180 / PI + 540) % 360 - 180)
    }

    /** The terrain horizon out to [distM] along one bearing, read from [elev]. Null where any sample has no terrain. */
    fun horizonAlong(elev: Elevation, lat: Double, lon: Double, eyeHeightM: Double, bearingDeg: Double, distM: Double,
                     stepM: Double = 30.0, k: Double = Clearance.STANDARD_K): Horizon? {
        val (la2, lo2) = destination(lat, lon, bearingDeg, distM)
        val n = LinkPlan.pointsFor(distM, stepM)
        val prof = List(n) { i -> val (la, lo) = LinkPlan.pointAt(lat, lon, la2, lo2, i.toDouble() / (n - 1)); elev.at(la, lo) }
        return horizon(prof + listOf(prof.last()), distM * n / (n - 1).toDouble(), eyeHeightM, k)
    }

    /** Bearings for the panorama: [centreDeg] ± [halfWidthDeg] every [stepDeg]. */
    fun fan(centreDeg: Double, halfWidthDeg: Double = 30.0, stepDeg: Double = 2.0): List<Double> {
        val n = (halfWidthDeg / stepDeg).roundToInt()
        return (-n..n).map { norm360(centreDeg + it * stepDeg) }
    }

    enum class Status { ABOVE, BELOW, UNRESOLVED, UNKNOWN }

    /** Target minus obstacle, degrees (positive: the target is above it). */
    data class Gap(val deg: Double?, val status: Status)

    fun gap(targetDeg: Double?, obstacleDeg: Double?, uncertaintyDeg: Double): Gap {
        if (targetDeg == null || obstacleDeg == null) return Gap(null, Status.UNKNOWN)
        val g = targetDeg - obstacleDeg
        val st = when { abs(g) <= max(0.0, uncertaintyDeg) -> Status.UNRESOLVED; g > 0 -> Status.ABOVE; else -> Status.BELOW }
        return Gap(g, st)
    }

    /** Decimals are only shown when the alignment is good enough to mean them. */
    fun decimals(uncertaintyDeg: Double): Int = if (uncertaintyDeg < 1.0) 1 else 0

    fun degText(v: Double, uncertaintyDeg: Double): String {
        val dec = decimals(uncertaintyDeg)
        val r = if (dec == 1) (v * 10).roundToInt() / 10.0 else v.roundToInt().toDouble()
        val body = if (dec == 1) abs(r).toString() else abs(r).roundToInt().toString()
        return (if (r > 0) "+" else if (r < 0) "−" else "") + body + "°"
    }
}
