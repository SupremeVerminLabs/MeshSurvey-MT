package meshsurvey.core.planner

import meshsurvey.core.view3d.LocalFrame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Which square of terrain the planner simulates. A route that fits within [maxHalfM] gets one fixed square around all of it; a longer
 * one gets a square that follows the radio (re-centred when the radio nears an edge), so phones keep a small grid and Windows can
 * take a larger one.
 */
object PlannerArea {
    data class Spec(val centerLat: Double, val centerLon: Double, val halfM: Double, val follows: Boolean)

    fun forRoute(route: PlannerRoute, maxHalfM: Double, minHalfM: Double = 1_500.0): Spec {
        val b = route.box()
        val midLat = (b[0] + b[2]) / 2; val midLon = (b[1] + b[3]) / 2
        val spanM = max((b[2] - b[0]) * 111_320.0, (b[3] - b[1]) * 111_320.0 * cos(midLat * PI / 180))
        val want = max(minHalfM, spanM / 2 * 1.25 + 800)
        if (want <= maxHalfM) return Spec(midLat, midLon, want, false)
        return Spec(route.lat[0], route.lon[0], maxHalfM, true)
    }

    /** A re-centred square when the radio at [lat], [lon] is in the outer [edgeShare] of a following square; null to keep it. */
    fun follow(s: Spec, lat: Double, lon: Double, edgeShare: Double = 0.3): Spec? {
        if (!s.follows) return null
        val f = LocalFrame(s.centerLat, s.centerLon)
        val lim = s.halfM * (1 - edgeShare)
        return if (abs(f.x(lon)) > lim || abs(f.y(lat)) > lim) s.copy(centerLat = lat, centerLon = lon) else null
    }

    /** Grid size for a square: about [targetStepM] between samples, between [minN] and [maxN] samples a side. */
    fun gridSize(halfM: Double, maxN: Int, minN: Int = 32, targetStepM: Double = 60.0): Int =
        min(maxN, max(minN, (2 * halfM / targetStepM).toInt() + 1))
}
