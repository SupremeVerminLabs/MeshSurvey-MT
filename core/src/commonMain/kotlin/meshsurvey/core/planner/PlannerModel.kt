package meshsurvey.core.planner

import meshsurvey.core.plan.LinkCheck
import meshsurvey.core.predict.PredictParams
import meshsurvey.core.view3d.HeightGrid
import meshsurvey.core.view3d.LocalFrame
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

/**
 * The virtual radio and the radio that would hear it. Every number the planner shows is a model estimate from these inputs and
 * the terrain: it is always labelled predicted and never mixed with recorded receptions.
 */
data class PlannerRadio(
    val txPowerDbm: Double = 22.0,
    val txGainDbi: Double = 2.15,
    val rxGainDbi: Double = 2.15,
    val cableLossDb: Double = 0.0,
    /** The listening radio's limit (Long Fast by default), dBm. */
    val sensitivityDbm: Double = LinkCheck.DEFAULT_RADIO.sensitivityDbm,
    val freqMhz: Double = 915.0,
    /** The virtual radio's antenna height above the ground, m (the vertical slider). */
    val antennaM: Double = 1.5,
    /** The height of whoever hears it, m (a handheld by default). */
    val listenerM: Double = 1.5,
    /** Trees and buildings assumed on the land between the ends, m (0 = bare earth). */
    val clutterM: Double = 0.0,
    /** Offset learned from the user's own surveys (measured minus predicted), dB; 0 = uncalibrated. Shown as "calibrated". */
    val calibrationDb: Double = 0.0,
) {
    val eirpDbm get() = txPowerDbm + txGainDbi - cableLossDb
    /** Link margin for a basic transmission loss: what arrives minus the listener's limit (plus any calibration). */
    fun marginDb(lossDb: Double) = eirpDbm - lossDb + rxGainDbi - sensitivityDbm + calibrationDb
    val wavelengthM get() = 299_792_458.0 / (freqMhz * 1e6)
}

/** Antenna height presets for the vertical slider (spec 6). */
enum class Mount(val label: String, val metres: Double) {
    HANDHELD("Handheld", 1.5), VEHICLE("Vehicle", 2.0), ROOFTOP("Rooftop", 6.0), MAST("Portable mast", 10.0), REPEATER("Elevated repeater", 20.0)
}

/** Predicted conditions from a link margin (spec 2). Thresholds are dB above the listener's limit. */
enum class Band(val label: String, val short: String) {
    STRONG("Strong link margin", "Strong"),
    FAVOURABLE("Favourable", "Favourable"),
    MARGINAL("Marginal", "Marginal"),
    UNRELIABLE("Unreliable", "Unreliable"),
    UNLIKELY("Unlikely to establish a link", "Unlikely"),
    NO_DATA("Insufficient data", "No data");

    companion object {
        const val STRONG_DB = 20.0
        const val FAVOURABLE_DB = 10.0
        const val MARGINAL_DB = 5.0
        const val UNRELIABLE_DB = 0.0
        fun of(marginDb: Double): Band = when {
            marginDb.isNaN() -> NO_DATA
            marginDb >= STRONG_DB -> STRONG
            marginDb >= FAVOURABLE_DB -> FAVOURABLE
            marginDb >= MARGINAL_DB -> MARGINAL
            marginDb >= UNRELIABLE_DB -> UNRELIABLE
            else -> UNLIKELY
        }
    }
}

/** Selectable colour scales for the bands, 0xRRGGBB, in [Band] order. */
enum class BandScale(val label: String, val colours: IntArray) {
    CLASSIC("Green to red", intArrayOf(0x3DFF6E, 0xA6F08A, 0xFFE04A, 0xFF9A3C, 0xF0453A, 0x8C96A0)),
    COLOUR_SAFE("Colour-blind safe", intArrayOf(0xFDE725, 0x7AD151, 0x22A884, 0x2A788E, 0x414487, 0x8C96A0)),
    MONO("Monochrome", intArrayOf(0xFFFFFF, 0xC8D2DA, 0x96A4B0, 0x66727E, 0x3A434C, 0x8C6E5A));

    fun of(b: Band) = colours[b.ordinal]
    fun of(marginDb: Double) = of(Band.of(marginDb))
}

/**
 * The planner's terrain: ground heights on an [n] × [n] grid over ±[halfM] metres around the frame's centre, with which samples
 * were real terrain ([known]); missing ones hold the mean so the surface sits flat there, but nothing is predicted over them.
 */
class AreaGrid(val frame: LocalFrame, val n: Int, val halfM: Double, val h: DoubleArray, val known: BooleanArray) {
    val step get() = 2 * halfM / (n - 1)
    val knownCount = known.count { it }
    val min = h.minOrNull() ?: 0.0
    val max = h.maxOrNull() ?: 0.0
    fun xOf(i: Int) = -halfM + i * step
    fun yOf(j: Int) = -halfM + j * step
    operator fun get(i: Int, j: Int) = h[j * n + i]
    fun inside(x: Double, y: Double) = x >= -halfM && x <= halfM && y >= -halfM && y <= halfM

    /** Bilinear ground height at local [x], [y] (the edge value outside). */
    fun at(x: Double, y: Double): Double {
        val fx = ((x + halfM) / step).coerceIn(0.0, n - 1.0); val fy = ((y + halfM) / step).coerceIn(0.0, n - 1.0)
        val i = min(floor(fx).toInt(), n - 2); val j = min(floor(fy).toInt(), n - 2)
        val u = fx - i; val v = fy - j
        return (1 - u) * (1 - v) * get(i, j) + u * (1 - v) * get(i + 1, j) + (1 - u) * v * get(i, j + 1) + u * v * get(i + 1, j + 1)
    }

    /** Whether the sample nearest a point is real terrain (false outside the grid). */
    fun knownAt(x: Double, y: Double): Boolean {
        if (!inside(x, y)) return false
        val i = round((x + halfM) / step).toInt().coerceIn(0, n - 1); val j = round((y + halfM) / step).toInt().coerceIn(0, n - 1)
        return known[j * n + i]
    }

    /** The same heights for the 3D ground mesh. */
    fun heightGrid() = HeightGrid(frame, n, halfM, h, knownCount)

    companion object {
        fun sample(frame: LocalFrame, n: Int, halfM: Double, elevation: (Double, Double) -> Double?): AreaGrid {
            require(n >= 3)
            val step = 2 * halfM / (n - 1)
            val raw = DoubleArray(n * n) { k ->
                val i = k % n; val j = k / n
                elevation(frame.lat(-halfM + j * step), frame.lon(-halfM + i * step))?.takeIf { it.isFinite() && it > -500 && it < 9_000 } ?: Double.NaN
            }
            val known = BooleanArray(n * n) { !raw[it].isNaN() }
            var sum = 0.0; var cnt = 0
            for (v in raw) if (!v.isNaN()) { sum += v; cnt++ }
            val fill = if (cnt == 0) 0.0 else sum / cnt
            return AreaGrid(frame, n, halfM, DoubleArray(n * n) { if (raw[it].isNaN()) fill else raw[it] }, known)
        }
    }
}

/** Shared radio maths for the planner. */
object PlannerMath {
    const val EARTH_R = 6_371_000.0
    const val K = 4.0 / 3.0

    fun fsplDb(dM: Double, fMhz: Double) = meshsurvey.core.plan.RfCalc.fspl(dM.coerceAtLeast(1.0) / 1000.0, fMhz)

    /** How far the earth drops below a flat line [dM] from the antenna, with the standard 4/3 effective radius, m. */
    fun drop(dM: Double) = dM * dM / (2 * K * EARTH_R)

    /** Fresnel–Kirchhoff diffraction parameter for an edge [hM] above the direct line, [d1M] and [d2M] from the ends. */
    fun v(hM: Double, d1M: Double, d2M: Double, lambdaM: Double) = hM * sqrt(2 * (d1M + d2M) / (lambdaM * d1M * d2M))

    /** Single knife-edge loss, dB (ITU-R P.526 approximation); 0 for an edge well below the path. */
    fun knifeEdgeDb(v: Double): Double {
        if (v <= -0.78) return 0.0
        val a = v - 0.1
        return 6.9 + 20 * log10(sqrt(a * a + 1) + a)
    }

    /** ITM inputs the Coverage prediction screen uses, so the detailed planner agrees with it. */
    val ITM = PredictParams(0.0, 0.0)

    fun deg(r: Double) = r * 180 / PI
}
