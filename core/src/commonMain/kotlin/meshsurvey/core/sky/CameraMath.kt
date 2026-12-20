package meshsurvey.core.sky

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/*
 * Camera and sky math for the AR views, extracted from Vermin's FieldSurveyCamera app
 * (github.com/SupremeVerminLabs/FieldSurveyCamera, commit 0d1f293bfc7c8d4c48addfeb76993ca8e4ce20ab):
 * core/Quaternion.kt, core/CameraPose.kt, core/ViewGeometry.kt (direction, project, ScreenMapping.screenFov),
 * core/HudTracking.kt (PoseFilter), core/Celestial.kt (Sun only), core/Lens.kt (fovDeg), core/Calibration.kt (Declination)
 * and core/Nav.kt (MarkerMath.lookAngle). The formulas and conventions are unchanged; java.lang.Math calls are replaced so the
 * code builds for every target. Conventions (see FieldSurveyCamera docs/COORDINATE_CONVENTIONS.md): world X East, Y North,
 * Z Up; device X right, Y top, Z out of the screen; image u right, v up, -1..1 at the frame edges; bearings clockwise from north.
 */

internal fun rad(d: Double) = d * PI / 180.0
internal fun deg(r: Double) = r * 180.0 / PI
fun norm360(x: Double): Double { val r = x % 360.0; return if (r < 0) r + 360.0 else r }
fun norm180(x: Double): Double { var r = (x + 180.0) % 360.0; if (r < 0) r += 360.0; return r - 180.0 }

/** Unit quaternion of the device->world rotation from Android's rotation vector. */
data class Quaternion(val w: Double, val x: Double, val y: Double, val z: Double) {
    fun normalized(): Quaternion {
        val n = sqrt(w * w + x * x + y * y + z * z)
        return if (n == 0.0) Quaternion(1.0, 0.0, 0.0, 0.0) else Quaternion(w / n, x / n, y / n, z / n)
    }

    /** Row-major 3x3, same layout as SensorManager.getRotationMatrixFromVector (device -> world). */
    fun toRotationMatrix(): DoubleArray {
        val q = normalized(); val w = q.w; val x = q.x; val y = q.y; val z = q.z
        return doubleArrayOf(
            1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w),
            2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w),
            2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y),
        )
    }

    companion object {
        fun fromRotationVector(x: Float, y: Float, z: Float, w: Float?): Quaternion {
            val ww = w?.toDouble() ?: sqrt(max(0.0, 1.0 - (x * x + y * y + z * z).toDouble()))
            return Quaternion(ww, x.toDouble(), y.toDouble(), z.toDouble()).normalized()
        }
    }
}

/** Display rotation as Surface.ROTATION_*: 0, 90 (counter-clockwise from natural portrait), 180, 270. */
enum class ScreenRotation { ROT_0, ROT_90, ROT_180, ROT_270;
    companion object { fun fromSurfaceRotation(r: Int) = entries.getOrElse(r) { ROT_0 } }
}

enum class BearingStatus { MEASURED, ESTIMATED, UNAVAILABLE }

/** Pose of the rear camera's optical axis (magnetic bearing, elevation, roll relative to the upright image). */
class CameraPose(val bearingDeg: Double?, val bearingStatus: BearingStatus, val elevationDeg: Double, val rollDeg: Double?) {
    companion object {
        const val DEFAULT_MAX_BEARING_ELEVATION_DEG = 80.0

        /** [r] row-major device->world matrix (world X East, Y magnetic North, Z Up). Optical axis = -Z of the device. */
        fun compute(r: DoubleArray, rotation: ScreenRotation, maxBearingElevationDeg: Double = DEFAULT_MAX_BEARING_ELEVATION_DEG): CameraPose {
            require(r.size == 9)
            val vx = -r[2]; val vy = -r[5]; val vz = -r[8]
            val elevation = deg(asin(vz.coerceIn(-1.0, 1.0)))
            if (abs(elevation) <= maxBearingElevationDeg) {
                val bearing = norm360(deg(atan2(vx, vy)))
                val ux = r[6]; val uy = r[7]
                val (upX, upY, rightX, rightY) = when (rotation) {
                    ScreenRotation.ROT_0 -> listOf(0.0, 1.0, 1.0, 0.0)
                    ScreenRotation.ROT_90 -> listOf(1.0, 0.0, 0.0, -1.0)
                    ScreenRotation.ROT_180 -> listOf(0.0, -1.0, -1.0, 0.0)
                    ScreenRotation.ROT_270 -> listOf(-1.0, 0.0, 0.0, 1.0)
                }
                val u = ux * upX + uy * upY
                val rt = ux * rightX + uy * rightY
                return CameraPose(bearing, BearingStatus.MEASURED, elevation, norm180(deg(atan2(-rt, u))))
            }
            val yhx = r[1]; val yhy = r[4]
            if (hypot(yhx, yhy) < 1e-6) return CameraPose(null, BearingStatus.UNAVAILABLE, elevation, null)
            val sign = if (elevation > 0) -1.0 else 1.0
            return CameraPose(norm360(deg(atan2(sign * yhx, sign * yhy))), BearingStatus.ESTIMATED, elevation, null)
        }
    }
}

/** Magnetic declination: true = magnetic + declination (positive east). Applied exactly once. */
object Declination {
    fun trueBearing(magneticBearing: Double?, declinationDeg: Double?): Double? =
        if (magneticBearing == null || declinationDeg == null) null else norm360(magneticBearing + declinationDeg)
}

object ViewGeometry {
    private class Basis(val f: DoubleArray, val right: DoubleArray, val up: DoubleArray)

    private fun basis(bearingDeg: Double, elevationDeg: Double, rollDeg: Double): Basis {
        val b = rad(bearingDeg); val e = rad(elevationDeg); val rho = rad(rollDeg)
        val f = doubleArrayOf(sin(b) * cos(e), cos(b) * cos(e), sin(e))
        val r0 = doubleArrayOf(cos(b), -sin(b), 0.0)
        val u0 = doubleArrayOf(-sin(b) * sin(e), -cos(b) * sin(e), cos(e))
        return Basis(f, DoubleArray(3) { r0[it] * cos(rho) - u0[it] * sin(rho) }, DoubleArray(3) { u0[it] * cos(rho) + r0[it] * sin(rho) })
    }

    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    /** Bearing and elevation of the ray through image point (u, v). Roll positive = clockwise as seen by the photographer. */
    fun direction(bearingDeg: Double, elevationDeg: Double, rollDeg: Double, hFovDeg: Double, vFovDeg: Double, u: Double, v: Double): Pair<Double, Double> {
        val bs = basis(bearingDeg, elevationDeg, rollDeg)
        val tx = tan(rad(hFovDeg / 2)) * u; val ty = tan(rad(vFovDeg / 2)) * v
        val d = DoubleArray(3) { bs.f[it] + tx * bs.right[it] + ty * bs.up[it] }
        val n = sqrt(dot(d, d))
        return norm360(deg(atan2(d[0], d[1]))) to deg(asin((d[2] / n).coerceIn(-1.0, 1.0)))
    }

    /** Image point (u, v) of a world direction, or null behind the camera. May lie outside -1..1. */
    fun project(bearingDeg: Double, elevationDeg: Double, rollDeg: Double, hFovDeg: Double, vFovDeg: Double, targetBearingDeg: Double, targetElevationDeg: Double): Pair<Double, Double>? {
        val bs = basis(bearingDeg, elevationDeg, rollDeg)
        val tb = rad(targetBearingDeg); val te = rad(targetElevationDeg)
        val d = doubleArrayOf(sin(tb) * cos(te), cos(tb) * cos(te), sin(te))
        val df = dot(d, bs.f)
        if (df <= 1e-9) return null
        return (dot(d, bs.right) / df / tan(rad(hFovDeg / 2))) to (dot(d, bs.up) / df / tan(rad(vFovDeg / 2)))
    }

    /** (horizontal, vertical) field of view of the frame as displayed: portrait swaps the long and short sides. */
    fun screenFov(longFov: Double, shortFov: Double, landscapeScreen: Boolean): Pair<Double, Double> = if (landscapeScreen) longFov to shortFov else shortFov to longFov

    fun fovDeg(focalMm: Double, sensorDimensionMm: Double): Double = deg(2.0 * atan(sensorDimensionMm / (2.0 * focalMm)))
}

/** Adaptive ("1 Euro") smoothing of the drawn pose; bearing and roll unwrap so crossing north never swings through south. */
class PoseFilter {
    data class Pose(val bearingDeg: Double?, val elevationDeg: Double?, val rollDeg: Double?)

    private class Channel(val wrap: Double?) {
        var started = false; var tNs = 0L; var rawPrev = 0.0; var unwrapped = 0.0; var xHat = 0.0; var dxHat = 0.0
        fun reset() { started = false }
    }

    private val bearing = Channel(360.0); private val elevation = Channel(null); private val roll = Channel(360.0)

    fun update(tNs: Long, bearingDeg: Double?, elevationDeg: Double?, rollDeg: Double?): Pose =
        Pose(step(bearing, tNs, bearingDeg)?.let(::norm360), step(elevation, tNs, elevationDeg), step(roll, tNs, rollDeg)?.let(::norm180))

    private fun step(ch: Channel, tNs: Long, raw: Double?): Double? {
        if (raw == null) { ch.reset(); return null }
        val dt = (tNs - ch.tNs) / 1e9
        if (!ch.started || dt <= 0.0 || dt > MAX_GAP_S) {
            ch.started = true; ch.tNs = tNs; ch.rawPrev = raw; ch.unwrapped = raw; ch.xHat = raw; ch.dxHat = 0.0
            return raw
        }
        val w = ch.wrap
        val delta = if (w == null) raw - ch.rawPrev else { var d = (raw - ch.rawPrev) % w; if (d > w / 2) d -= w; if (d < -w / 2) d += w; d }
        val u = ch.unwrapped + delta
        val aD = alpha(dt, D_CUTOFF_HZ)
        ch.dxHat = aD * (delta / dt) + (1 - aD) * ch.dxHat
        val a = alpha(dt, MIN_CUTOFF_HZ + BETA * abs(ch.dxHat))
        ch.xHat = a * u + (1 - a) * ch.xHat
        ch.unwrapped = u; ch.rawPrev = raw; ch.tNs = tNs
        return ch.xHat
    }

    private fun alpha(dt: Double, cutoffHz: Double): Double { val tau = 1.0 / (2 * PI * cutoffHz); return 1.0 / (1.0 + tau / dt) }

    companion object { const val MIN_CUTOFF_HZ = 1.5; const val BETA = 0.3; const val D_CUTOFF_HZ = 1.0; const val MAX_GAP_S = 0.5 }
}

/** The Sun's calculated true azimuth and geometric elevation (no refraction), Meeus ch. 25; about 0.01° accuracy. */
object SunPosition {
    fun julianDay(epochMs: Long): Double = epochMs / 86_400_000.0 + 2_440_587.5

    fun equatorial(jd: Double): Pair<Double, Double> {
        val t = (jd - 2_451_545.0) / 36_525.0
        val l0 = 280.46646 + 36000.76983 * t
        val m = rad(357.52911 + 35999.05029 * t)
        val c = (1.914602 - 0.004817 * t) * sin(m) + (0.019993 - 0.000101 * t) * sin(2 * m) + 0.000289 * sin(3 * m)
        val om = rad(125.04 - 1934.136 * t)
        val lam = rad(l0 + c - 0.00569 - 0.00478 * sin(om))
        val eps = rad(23.439291 - 0.0130042 * t + 0.00256 * cos(om))
        val ra = atan2(sin(lam) * cos(eps), cos(lam))
        val dec = asin(sin(eps) * sin(lam))
        return ((ra + 2 * PI) % (2 * PI)) to dec
    }

    /** (true azimuth, elevation) in degrees for [epochMs] at [latDeg], [lonDeg] (east positive). */
    fun at(epochMs: Long, latDeg: Double, lonDeg: Double): Pair<Double, Double> {
        val jd = julianDay(epochMs)
        val (ra, dec) = equatorial(jd)
        val t = (jd - 2_451_545.0) / 36_525.0
        val gmst = norm360(280.46061837 + 360.98564736629 * (jd - 2_451_545.0) + 0.000387933 * t * t)
        val h = rad(gmst + lonDeg) - ra
        val phi = rad(latDeg)
        val el = asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(h))
        val az = atan2(sin(h), cos(h) * sin(phi) - tan(dec) * cos(phi)) + PI
        return norm360(deg(az)) to deg(el)
    }
}

/** Look angle from an observer to a target (FieldSurveyCamera MarkerMath.lookAngle; earth curvature with k = 0.13). */
object LookAngle {
    const val EARTH_RADIUS_M = 6_371_000.0
    const val REFRACTION_K = 0.13

    data class Result(val distanceM: Double, val bearingDeg: Double, val elevationDeg: Double?)

    fun of(lat: Double, lon: Double, altMsl: Double?, lat2: Double, lon2: Double, alt2: Double?): Result {
        val p1 = rad(lat); val p2 = rad(lat2); val dl = rad(lon2 - lon)
        val a = sin((p2 - p1) / 2).let { it * it } + cos(p1) * cos(p2) * sin(dl / 2).let { it * it }
        val d = 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
        val b = norm360(deg(atan2(sin(dl) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl))))
        val e = if (altMsl != null && alt2 != null && d > 0.5) {
            val drop = d * d * (1 - REFRACTION_K) / (2 * EARTH_RADIUS_M)
            deg(atan((alt2 - altMsl - drop) / d))
        } else null
        return Result(d, b, e)
    }
}
