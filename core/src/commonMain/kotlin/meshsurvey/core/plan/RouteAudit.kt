package meshsurvey.core.plan

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Along-route offline check: walks a route through the XYZ map tiles of one layer at one zoom and asks, for each tile, whether
 * it is saved on this device. Unlike the area check ([PackReadiness]), it says where along the route the gaps are. It never
 * downloads anything: the lookup is given by the caller and must only read local storage. A tile is LOCAL only when the
 * lookup verified it is on the device; a lookup that can't tell gives UNKNOWN.
 */
object RouteAudit {
    enum class Availability { LOCAL, MISSING, UNKNOWN }
    data class Tile(val x: Int, val y: Int, val zoom: Int)

    /** A point on the route in tile units at the audit's zoom (x unwrapped across the date line) and metres from the start. */
    data class At(val tileX: Double, val tileY: Double, val metres: Double)
    data class Span(val start: At, val end: At, val state: Availability) { val length: Double get() = end.metres - start.metres }
    data class Gap(val start: Double, val end: Double, val state: Availability, val mid: At)

    data class Audit(val zoom: Int, val spans: List<Span>) {
        val total: Double get() = spans.lastOrNull()?.end?.metres ?: 0.0
        fun distance(state: Availability) = spans.sumOf { if (it.state == state) it.length else 0.0 }
        /** Runs of spans that aren't LOCAL, joined while they touch and share a state, each with the point halfway along it. */
        val gaps: List<Gap> by lazy {
            val runs = ArrayList<MutableList<Span>>()
            for (s in spans) if (s.state != Availability.LOCAL) {
                val last = runs.lastOrNull()?.last()
                if (last != null && last.state == s.state && last.end.metres == s.start.metres) runs.last() += s else runs += mutableListOf(s)
            }
            runs.map { run ->
                val a = run.first().start.metres; val b = run.last().end.metres; val half = (a + b) / 2
                val sp = run.first { it.end.metres >= half }
                val t = if (sp.length <= 0) 0.0 else (half - sp.start.metres) / sp.length
                Gap(a, b, run.first().state, At(sp.start.tileX + (sp.end.tileX - sp.start.tileX) * t,
                    sp.start.tileY + (sp.end.tileY - sp.start.tileY) * t, half))
            }
        }
    }

    sealed interface Outcome {
        data class Done(val audit: Audit) : Outcome
        /** Nothing to check: no route distance. Says nothing about readiness. */
        data object Empty : Outcome
        data class Refused(val reason: String) : Outcome
    }

    const val MAX_LAT = 85.05112878
    private const val EARTH_D = 12_742_017.6

    /** Latitude and longitude of a point in tile units at [zoom]. */
    fun latLon(p: At, zoom: Int): Pair<Double, Double> {
        val n = (1 shl zoom).toDouble()
        val lon = ((p.tileX / n * 360 - 180) % 360 + 540) % 360 - 180
        val lat = atan(sinh(PI * (1 - 2 * p.tileY / n))) * 180 / PI
        return lat to lon
    }

    /**
     * Checks [route] at [zoom]. Long legs are filled in every [stepM] metres so a straight line on the map follows the
     * great circle closely enough. More than [maxPieces] pieces is refused with a message instead of running long.
     */
    fun check(route: List<RoutePoint>, zoom: Int, maxPieces: Int = 250_000, stepM: Double = 2_000.0, local: (Tile) -> Availability): Outcome {
        if (zoom !in 0..22) return Outcome.Refused("Zoom $zoom is outside 0 to 22.")
        if (route.any { abs(it.lat) > MAX_LAT || abs(it.lon) > 180 || it.lat.isNaN() || it.lon.isNaN() })
            return Outcome.Refused("Part of this route is outside the map (beyond 85° north or south).")
        if (route.size < 2) return Outcome.Empty
        val dense = densify(route, stepM)
        val n = 1 shl zoom
        val found = HashMap<Tile, Availability>()
        val spans = ArrayList<Span>()
        var prev: At? = null
        var prevGeo: RoutePoint? = null
        for (p in dense) {
            val a = prev
            var x = (p.lon + 180) / 360 * n
            if (a != null) x += round((a.tileX - x) / n) * n      // each edge takes the shorter way round
            val y = ((1 - asinh(tan(p.lat * PI / 180)) / PI) * n / 2).coerceIn(0.0, n.toDouble())
            val q = prevGeo
            prevGeo = p
            if (a == null || q == null) { prev = At(x, y, 0.0); continue }
            val rad = PI / 180
            val hav = sin((p.lat - q.lat) * rad / 2).pow(2) + cos(p.lat * rad) * cos(q.lat * rad) * sin((p.lon - q.lon) * rad / 2).pow(2)
            val d = EARTH_D * asin(sqrt(hav.coerceIn(0.0, 1.0)))
            if (d < 1e-7) continue
            if (abs(a.tileX - x) > maxPieces + 1.0 || abs(a.tileY - y) > maxPieces + 1.0)
                return Outcome.Refused("This route crosses too many tiles at zoom $zoom. Pick a lower zoom or a shorter route.")
            val cuts = mutableListOf(0.0, 1.0)
            fun cross(u: Double, v: Double) {
                if (u == v) return
                for (k in (floor(min(u, v)).toInt() + 1)..(ceil(max(u, v)).toInt() - 1)) cuts += (k - u) / (v - u)
            }
            cross(a.tileX, x); cross(a.tileY, y)
            cuts.sort()
            val dx = x - a.tileX; val dy = y - a.tileY
            fun at(t: Double) = At(a.tileX + dx * t, a.tileY + dy * t, a.metres + d * t)
            var start: At = a
            for (t in cuts.drop(1)) {
                val end = at(t)
                if (end.metres <= start.metres) continue
                if (spans.size >= maxPieces) return Outcome.Refused("This route crosses too many tiles at zoom $zoom. Pick a lower zoom or a shorter route.")
                val col = floor((start.tileX + end.tileX) / 2).toInt()
                val row = floor((start.tileY + end.tileY) / 2).toInt().coerceIn(0, n - 1)
                val key = Tile(((col % n) + n) % n, row, zoom)
                spans += Span(start, end, found.getOrPut(key) { runCatching { local(key) }.getOrDefault(Availability.UNKNOWN) })
                start = end
            }
            prev = at(1.0)
        }
        return if (spans.isEmpty()) Outcome.Empty else Outcome.Done(Audit(zoom, spans))
    }

    /** Extra points every [stepM] metres along legs longer than that, interpolated in latitude and unwrapped longitude. */
    private fun densify(route: List<RoutePoint>, stepM: Double): List<RoutePoint> {
        val out = ArrayList<RoutePoint>(route.size)
        route.forEachIndexed { i, p ->
            out += p
            val q = route.getOrNull(i + 1) ?: return@forEachIndexed
            val dLon = ((q.lon - p.lon + 540) % 360) - 180
            val dM = meshsurvey.core.util.Geo.distanceM(p.lat, p.lon, q.lat, q.lon)
            val k = ceil(dM / stepM).toInt().coerceAtMost(2_000)
            for (s in 1 until k) {
                val f = s.toDouble() / k
                val lon = ((p.lon + dLon * f + 540) % 360) - 180
                out += RoutePoint(p.lat + (q.lat - p.lat) * f, lon)
            }
        }
        return out
    }
}
