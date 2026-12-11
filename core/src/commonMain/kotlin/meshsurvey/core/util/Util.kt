package meshsurvey.core.util

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Wall-clock (for timestamps) and monotonic (for intervals) time, injectable for tests. */
interface Clock {
    fun wallMs(): Long
    fun monotonicMs(): Long
}

class ManualClock(var wall: Long = 1_764_000_000_000L, var mono: Long = 1_000_000L) : Clock {
    override fun wallMs() = wall
    override fun monotonicMs() = mono
    fun advance(ms: Long) { wall += ms; mono += ms }
}

object Geo {
    const val EARTH_M = 6_371_000.0
    fun distanceM(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = kotlin.math.PI / 180.0
        val dLa = (la2 - la1) * r
        val dLo = (lo2 - lo1) * r
        val a = sin(dLa / 2) * sin(dLa / 2) + cos(la1 * r) * cos(la2 * r) * sin(dLo / 2) * sin(dLo / 2)
        return 2 * EARTH_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
    /** Initial great-circle bearing from point 1 to point 2, degrees clockwise from true north (0..360). */
    fun bearingDeg(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = kotlin.math.PI / 180.0
        val y = sin((lo2 - lo1) * r) * cos(la2 * r)
        val x = cos(la1 * r) * sin(la2 * r) - sin(la1 * r) * cos(la2 * r) * cos((lo2 - lo1) * r)
        return (kotlin.math.atan2(y, x) / r + 360.0) % 360.0
    }
    fun validLatLon(lat: Double?, lon: Double?) =
        lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0) &&
            !lat.isNaN() && !lon.isNaN()
}

fun newId(random: Random = Random.Default, bytes: Int = 8): String =
    (0 until bytes).joinToString("") { random.nextInt(256).toString(16).padStart(2, '0') }

/** Random (version 4) UUID, e.g. for survey sessions: permanent, kept through export/import, never reused. */
fun newUuid(random: Random = Random.Default): String {
    val b = ByteArray(16) { random.nextInt(256).toByte() }
    b[6] = ((b[6].toInt() and 0x0f) or 0x40).toByte(); b[8] = ((b[8].toInt() and 0x3f) or 0x80).toByte()
    val h = b.toHex()
    return "${h.substring(0, 8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-${h.substring(16, 20)}-${h.substring(20)}"
}

fun ByteArray.toHex() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
fun String.hexToBytes(): ByteArray? {
    if (length % 2 != 0) return null
    return ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toIntOrNull(16)?.toByte() ?: return null }
}
