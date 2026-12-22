package meshsurvey.core.sky

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Ridge Finder (Astra 08, concept 03): saved sites and known nodes placed by true bearing from where you stand, so you can point
 * out the right ridge to someone else. It never guesses where a signal came from: every target is a stored position.
 */
object RidgeFinder {
    /** Half-width of the sector drawn instead of a precise marker while the compass hasn't settled (a set width, not a measured error). */
    const val UNSETTLED_HALF_WIDTH_DEG = 24.0

    /** A stored position to point at. [altM] above sea level when known; [positionMs] when the position was saved or last reported. */
    data class Target(val id: String, val name: String, val lat: Double, val lon: Double, val altM: Double? = null,
                      val positionMs: Long? = null, val heardMs: Long? = null, val kind: String = "node")

    /** A target as seen from here: true bearing, distance, look angle when heights are known, and the turn from the camera centre. */
    data class Placed(val target: Target, val bearingDeg: Double, val distanceM: Double, val elevationDeg: Double?,
                      val turnDeg: Double?, val positionAgeS: Long?, val heardAgeS: Long?)

    /** The shortest signed turn from [headingDeg] to [targetDeg]: positive is to the right, −180 to 180. */
    fun turn(targetDeg: Double, headingDeg: Double): Double = ((targetDeg - headingDeg) % 360 + 540) % 360 - 180

    /**
     * Places every target seen from ([lat], [lon]) at eye height [eyeAltM] (sea level, or null when unknown: then look angles are
     * left out and markers sit on the bearing rail). [cameraTrueDeg] is where the camera points, true north, or null. Nearest first.
     */
    fun place(lat: Double, lon: Double, eyeAltM: Double?, targets: List<Target>, cameraTrueDeg: Double?, nowMs: Long): List<Placed> =
        targets.map { t ->
            val la = LookAngle.of(lat, lon, eyeAltM, t.lat, t.lon, t.altM)
            Placed(t, la.bearingDeg, la.distanceM, la.elevationDeg, cameraTrueDeg?.let { turn(la.bearingDeg, it) },
                t.positionMs?.let { ((nowMs - it) / 1000).coerceAtLeast(0) }, t.heardMs?.let { ((nowMs - it) / 1000).coerceAtLeast(0) })
        }.sortedBy { it.distanceM }

    /** "just now", "6 min", "3 h", "2 days". */
    fun age(seconds: Long): String = when {
        seconds < 90 -> "just now"
        seconds < 5_400 -> "${(seconds / 60.0).roundToInt()} min"
        seconds < 172_800 -> "${(seconds / 3600.0).roundToInt()} h"
        else -> "${seconds / 86_400} days"
    }

    /** "8.0 km" or "640 m". */
    fun distance(m: Double): String = if (m >= 1000) "${(m / 100).roundToInt() / 10.0} km" else "${m.roundToInt()} m"

    /** "074° T". */
    fun bearing(deg: Double): String = "${(((deg % 360 + 360) % 360).roundToInt() % 360).toString().padStart(3, '0')}° T"

    /** Compass point for a tape label, or null between the eight points. */
    fun point(deg: Int): String? = when (((deg % 360) + 360) % 360) { 0 -> "N"; 45 -> "NE"; 90 -> "E"; 135 -> "SE"; 180 -> "S"; 225 -> "SW"; 270 -> "W"; 315 -> "NW"; else -> null }

    /** True when two targets' bearings are closer than [deg]: their labels must stack, never swap. */
    fun crowded(a: Placed, b: Placed, deg: Double = 4.0) = abs(turn(a.bearingDeg, b.bearingDeg)) < deg
}
