package meshsurvey.core.map

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

/** Pure map-view helpers (kept out of the UI so they can be tested): "fit to data" framing and a round-number scale bar. */
object MapViewMath {
    class Fit(val lat: Double, val lon: Double, val zoom: Double)
    class Bar(val meters: Double, val px: Float)

    /** Web Mercator in world units 0..1 (same formula as the map). */
    fun mx(lon: Double) = (lon + 180.0) / 360.0
    fun my(lat: Double): Double {
        val r = lat.coerceIn(-85.05, 85.05) * PI / 180
        return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2
    }
    private fun latOf(y: Double) = (kotlin.math.atan(kotlin.math.sinh(PI * (1 - 2 * y)))) * 180 / PI

    /** Centre and zoom that show every point in a view of [w]×[h] pixels, with a margin; one point gets a street-level zoom. */
    fun fit(points: List<Pair<Double, Double>>, w: Float, h: Float): Fit? {
        if (points.isEmpty() || w <= 0f || h <= 0f) return null
        val xs = points.map { mx(it.second) }; val ys = points.map { my(it.first) }
        val x0 = xs.min(); val x1 = xs.max(); val y0 = ys.min(); val y1 = ys.max()
        val dx = x1 - x0; val dy = y1 - y0
        val cx = (x0 + x1) / 2; val cy = (y0 + y1) / 2
        // world pixels at zoom z = 256·2^z; need dx·world ≤ 0.85·w and dy·world ≤ 0.85·h
        val z = if (dx <= 0.0 && dy <= 0.0) 16.0 else {
            val zx = if (dx > 0.0) ln(0.85 * w / (256.0 * dx)) / ln(2.0) else 99.0
            val zy = if (dy > 0.0) ln(0.85 * h / (256.0 * dy)) / ln(2.0) else 99.0
            min(zx, zy).coerceIn(2.0, 16.0)
        }
        return Fit(latOf(cy), cx * 360.0 - 180.0, z)
    }

    /** The longest round distance (1, 2 or 5 × 10^n m) whose bar is at most [maxPx] wide. */
    fun scaleBar(metersPerPx: Double, maxPx: Float): Bar {
        val limit = max(metersPerPx * maxPx, 1.0)
        val pow = 10.0.pow(kotlin.math.floor(log10(limit)))
        val m = listOf(5.0, 2.0, 1.0).map { it * pow }.first { it <= limit }
        return Bar(m, (m / metersPerPx).toFloat())
    }

    fun label(meters: Double, imperial: Boolean): String =
        if (imperial) imperial(meters) else if (meters >= 1000) "${(meters / 1000).roundToInt()} km" else "${meters.roundToInt()} m"

    /**
     * The true length of the bar in feet (below about a mile) or miles, to two significant digits. The bar itself is a round
     * metric length, so the label must not snap to another round number (1 km is 3300 ft, not "2000 ft").
     */
    fun imperial(meters: Double): String {
        val ft = meters * 3.28084
        if (ft < 5280 * 0.75) {
            val pow = 10.0.pow(max(kotlin.math.floor(log10(max(ft, 1.0))) - 1, 0.0))
            return "${(kotlin.math.round(ft / pow) * pow).roundToInt()} ft"
        }
        val mi = meters / 1609.344
        return "${if (mi >= 10) mi.roundToInt().toString() else (kotlin.math.round(mi * 10) / 10).toString().removeSuffix(".0")} mi"
    }
}
