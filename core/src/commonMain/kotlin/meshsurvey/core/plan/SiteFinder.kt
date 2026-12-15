package meshsurvey.core.plan

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Ground elevation in metres, or null where it is not known (no tile, a void). Never a made-up value. */
fun interface Elevation { fun at(lat: Double, lon: Double): Double? }

/**
 * "Which nearby high spot can see me and reach the most terrain I miss?" A terrain-only quick scan, all local: no radio,
 * no network, no account. Visibility is line of sight to a handheld over curved earth; it is not a radio prediction.
 *
 * 1. Baseline: what the operator's own antenna sees of the study area (handheld height at every cell).
 * 2. Contenders: local high spots inside the search radius that the operator can see at mast height, spread over bearings,
 *    one per ridge or hill. Blocked and unknown links are dropped.
 * 3. Each contender is cast to the same study grid and scored by area it adds to the baseline, on one mask shared by
 *    every site compared. Up to [SiteRequest.maxResults] distinct sites come back, best first, or an honest empty result.
 */
object SiteFinder {
    const val MODEL_VERSION = 1

    data class SiteRequest(
        val originLat: Double, val originLon: Double,
        /** Operator's antenna above ground (a handheld held up, or a base station mast). */
        val originAntennaM: Double = 1.5,
        /** The target in every study cell: a standard handheld. */
        val handheldM: Double = 1.5,
        /** Proposed repeater antenna above ground. */
        val siteMastM: Double = 6.0,
        /** Where a repeater may go: "Where can I put it?" */
        val searchRadiusM: Double = 5_000.0,
        /** What to reach: a fixed circle around the origin, independent of the map view. */
        val studyRadiusM: Double = 10_000.0,
        val cellM: Double = 100.0,
        val freqMHz: Double = 915.0,
        val k: Double = Clearance.STANDARD_K,
        val maxResults: Int = 5,
        val maxContenders: Int = 24,
    ) {
        fun problems(): List<String> = buildList {
            if (originLat !in -85.0..85.0 || originLon !in -180.0..180.0) add("The origin is not a valid position")
            if (cellM !in 10.0..1_000.0) add("Cell size must be 10 to 1000 m")
            if (searchRadiusM !in cellM * 3..50_000.0) add("Search radius must be at least three cells and at most 50 km")
            if (studyRadiusM !in cellM * 3..50_000.0) add("Study radius must be at least three cells and at most 50 km")
            if (studyRadiusM / cellM > 600) add("Too many cells: use larger cells or a smaller study area")
            for ((n, h) in listOf("Your antenna" to originAntennaM, "Handheld" to handheldM, "Mast" to siteMastM))
                if (h !in 0.5..100.0) add("$n height must be 0.5 to 100 m")
            if (freqMHz !in 30.0..6_000.0) add("Frequency must be 30 to 6000 MHz")
            if (maxResults !in 1..10 || maxContenders !in 1..64) add("Result limits out of range")
        }
    }

    /** The fixed study grid: square cells on a local east/north plane centred on the origin; row 0 is the north edge. */
    class Grid(val req: SiteRequest) {
        val n: Int = ceil(req.studyRadiusM / req.cellM).toInt() * 2
        val half = n / 2.0
        val cellAreaM2 = req.cellM * req.cellM
        private val mPerDegLat = 111_320.0
        private val mPerDegLon = 111_320.0 * cos(req.originLat * PI / 180)
        fun east(col: Int) = (col + 0.5 - half) * req.cellM
        fun north(row: Int) = (half - row - 0.5) * req.cellM
        fun lat(northM: Double) = req.originLat + northM / mPerDegLat
        fun lon(eastM: Double) = req.originLon + eastM / mPerDegLon
        fun eastOf(lon: Double) = (lon - req.originLon) * mPerDegLon
        fun northOf(lat: Double) = (lat - req.originLat) * mPerDegLat
        /** Cells whose centre lies in the study circle. */
        val inStudy = BooleanArray(n * n) { i -> hypot(east(i % n), north(i / n)) <= req.studyRadiusM }
    }

    class Viewshed(val visible: BooleanArray, val known: BooleanArray)

    data class Site(
        val lat: Double, val lon: Double, val groundM: Double,
        val bearingDeg: Double, val distanceM: Double,
        /** Origin (its antenna) to the site (mast height). */
        val link: Clearance.Result,
        val reach: Reach,
        val view: Viewshed,
        /** Terrain from you to the site, evenly spaced, both ends included (toolkit 2A profile); empty when not kept. */
        val profile: List<Double?> = emptyList(),
        val profileM: Double = 0.0,
    )

    data class Result(
        val request: SiteRequest,
        val grid: Grid,
        val baseline: Viewshed,
        /** One mask for every site compared: in the study circle and known on every needed path. */
        val valid: BooleanArray,
        val baselineM2: Double, val studyM2: Double, val excludedM2: Double,
        /** Contenders that passed the link check and were cast. */
        val contendersCast: Int,
        val sites: List<Site>,
        /** Unknown terrain covers enough of the study area that the order could change. */
        val partial: Boolean,
        /** Why [sites] is empty; null when it is not. */
        val emptyReason: String?,
        /** Every cast site that adds area, best first ([sites] is its head); the radio link check backfills from it. */
        val shortlist: List<Site> = emptyList(),
    )

    /** What one cell of the study area gets from a site, for the map overlay (toolkit M2A). */
    enum class Gain { NONE, ADDED, SHARED, UNKNOWN }

    /**
     * Per-cell overlay for [site] (row-major, [Grid.n] × [Grid.n]): ADDED where the site reaches and your start point does not,
     * SHARED where both reach, UNKNOWN where either view ran into missing terrain (those cells are left out of every area figure),
     * NONE elsewhere and outside the study circle.
     */
    fun gains(result: Result, site: Site): Array<Gain> {
        val g = result.grid; val base = result.baseline; val v = site.view
        return Array(g.n * g.n) { i ->
            when {
                !g.inStudy[i] -> Gain.NONE
                !v.known[i] || !base.known[i] -> Gain.UNKNOWN
                !result.valid[i] -> Gain.NONE
                v.visible[i] && base.visible[i] -> Gain.SHARED
                v.visible[i] -> Gain.ADDED
                else -> Gain.NONE
            }
        }
    }

    private fun bulge(d: Double, k: Double) = d * d / (2 * k * Clearance.EARTH_RADIUS_M)

    /**
     * Line of sight from a source to a handheld at every grid cell, by radial horizons: each radial keeps the steepest
     * terrain angle seen so far, and a cell is visible when the handheld's angle is at least that steep. A radial stops
     * being known at its first unknown sample; cells beyond it are unknown, never visible or blocked.
     */
    fun viewshed(grid: Grid, elev: Elevation, srcEast: Double, srcNorth: Double, srcGround: Double, srcAntennaM: Double,
                 isCancelled: () -> Boolean = { false }): Viewshed? {
        val r = grid.req
        val step = r.cellM / 2
        var reachM = 0.0
        for (i in grid.inStudy.indices) if (grid.inStudy[i]) reachM = max(reachM, hypot(grid.east(i % grid.n) - srcEast, grid.north(i / grid.n) - srcNorth))
        val steps = ceil(reachM / step).toInt() + 2
        val radials = max(360, ceil(2 * PI * reachM / step).toInt())
        val srcZ = srcGround + srcAntennaM
        // horizon[a][s]: steepest terrain angle at samples 1..s-1 (strictly before s); unknownAt[a]: first unknown sample
        val horizon = Array(radials) { FloatArray(steps + 1) }
        val unknownAt = IntArray(radials) { Int.MAX_VALUE }
        for (a in 0 until radials) {
            if (a % 64 == 0 && isCancelled()) return null
            val th = 2 * PI * a / radials
            val se = sin(th); val cn = cos(th)
            var best = Double.NEGATIVE_INFINITY
            horizon[a][0] = best.toFloat(); horizon[a][1] = best.toFloat()
            for (s in 1 until steps) {
                val d = s * step
                val z = elev.at(grid.lat(srcNorth + cn * d), grid.lon(srcEast + se * d))
                if (z == null) { unknownAt[a] = s; for (t in s + 1..steps) horizon[a][t] = Float.POSITIVE_INFINITY; break }
                val ang = (z - bulge(d, r.k) - srcZ) / d
                if (ang > best) best = ang
                horizon[a][s + 1] = best.toFloat()
            }
        }
        val visible = BooleanArray(grid.n * grid.n); val known = BooleanArray(grid.n * grid.n)
        for (i in visible.indices) {
            if (!grid.inStudy[i]) continue
            val de = grid.east(i % grid.n) - srcEast; val dn = grid.north(i / grid.n) - srcNorth
            val d = hypot(de, dn)
            val z = elev.at(grid.lat(grid.north(i / grid.n)), grid.lon(grid.east(i % grid.n))) ?: continue
            if (d < step) { known[i] = true; visible[i] = true; continue }
            val bearing = (atan2(de, dn) + 2 * PI) % (2 * PI)
            val a = (bearing / (2 * PI) * radials).roundToInt() % radials
            val s = (d / step).roundToInt().coerceIn(1, steps - 1)
            if (unknownAt[a] <= s) continue
            known[i] = true
            val target = (z + r.handheldM - bulge(d, r.k) - srcZ) / d
            visible[i] = target >= horizon[a][s]
        }
        return Viewshed(visible, known)
    }

    /** Terrain along a straight line, both ends included, about every half cell. */
    fun profile(grid: Grid, elev: Elevation, e0: Double, n0: Double, e1: Double, n1: Double): Pair<List<Double?>, Double> {
        val total = hypot(e1 - e0, n1 - n0)
        val pts = max(2, ceil(total / (grid.req.cellM / 2)).toInt() + 1)
        val g = List(pts) { i -> val f = i.toDouble() / (pts - 1); elev.at(grid.lat(n0 + (n1 - n0) * f), grid.lon(e0 + (e1 - e0) * f)) }
        return g to total
    }

    private class Contender(val east: Double, val north: Double, val ground: Double, val link: Clearance.Result,
                            val prof: List<Double?>, val total: Double)

    /** Runs the quick scan; null if [isCancelled] said stop. [progress] goes 0..1. */
    fun run(req: SiteRequest, elev: Elevation, isCancelled: () -> Boolean = { false }, progress: (Float) -> Unit = {}): Result? {
        require(req.problems().isEmpty()) { req.problems().joinToString("; ") }
        val grid = Grid(req)
        val studyM2 = grid.inStudy.count { it } * grid.cellAreaM2
        fun empty(base: Viewshed, reason: String, cast: Int = 0): Result {
            val valid = BooleanArray(base.known.size) { grid.inStudy[it] && base.known[it] }
            val baseM2 = base.visible.indices.sumOf { if (valid[it] && base.visible[it]) grid.cellAreaM2 else 0.0 }
            val excl = studyM2 - valid.count { it } * grid.cellAreaM2
            return Result(req, grid, base, valid, baseM2, studyM2, excl, cast, emptyList(), excl > 0.1 * studyM2, reason)
        }
        val originGround = elev.at(req.originLat, req.originLon)
        if (originGround == null) {
            val none = Viewshed(BooleanArray(grid.n * grid.n), BooleanArray(grid.n * grid.n))
            return Result(req, grid, none, none.known, 0.0, studyM2, studyM2, 0, emptyList(), true,
                "There is no elevation data at your position. Download or import the terrain tile for this area.")
        }
        val base = viewshed(grid, elev, 0.0, 0.0, originGround, req.originAntennaM, isCancelled) ?: return null
        progress(0.1f)

        // Candidate lattice: two cells apart, inside the search radius
        val cs = req.cellM * 2
        val m = ceil(req.searchRadiusM / cs).toInt()
        val lattice = HashMap<Pair<Int, Int>, Double>()
        for (x in -m..m) for (y in -m..m) {
            if (hypot(x * cs, y * cs) > req.searchRadiusM || (x == 0 && y == 0)) continue
            elev.at(grid.lat(y * cs), grid.lon(x * cs))?.let { lattice[x to y] = it }
        }
        // Local high spots: at least as high as every known neighbour
        val highs = lattice.filter { (p, z) ->
            (-1..1).all { dx -> (-1..1).all { dy -> (dx == 0 && dy == 0) || (lattice[(p.first + dx) to (p.second + dy)] ?: Double.NEGATIVE_INFINITY) <= z } }
        }
        if (isCancelled()) return null
        // Keep the ones the operator can see at mast height, then one per ridge or hill (highest first)
        val linked = ArrayList<Contender>()
        for ((p, z) in highs.entries.sortedByDescending { it.value }) {
            if (isCancelled()) return null
            val e = p.first * cs; val nn = p.second * cs
            if (linked.any { hypot(it.east - e, it.north - nn) < cs * 3 }) continue
            val (prof, total) = profile(grid, elev, 0.0, 0.0, e, nn)
            val link = Clearance.analyze(prof, total, req.freqMHz, req.originAntennaM, req.siteMastM, req.k)
            if (link.status == Clearance.Status.OBSTRUCTED || link.status == Clearance.Status.UNKNOWN) continue
            linked += Contender(e, nn, z, link, prof, total)
        }
        progress(0.2f)
        if (linked.isEmpty()) return empty(base, if (highs.isEmpty()) "No high spots with known terrain inside the search radius. Try a larger search radius."
            else "None of the ${highs.size} high spots nearby has a clear line of sight to you at ${fmtM(req.siteMastM)} mast height. Try a taller mast or a larger search radius.")
        // Give every direction a chance: round robin over eight sectors, highest first in each
        val sectors = linked.groupBy { ((atan2(it.east, it.north) + 2 * PI) % (2 * PI) / (PI / 4)).toInt().coerceIn(0, 7) }
            .mapValues { (_, v) -> ArrayDeque(v.sortedByDescending { it.ground }) }
        val contenders = ArrayList<Contender>()
        while (contenders.size < req.maxContenders && sectors.values.any { it.isNotEmpty() })
            for (q in sectors.values) if (q.isNotEmpty() && contenders.size < req.maxContenders) contenders += q.removeFirst()

        val views = ArrayList<Pair<Contender, Viewshed>>()
        for ((i, c) in contenders.withIndex()) {
            val v = viewshed(grid, elev, c.east, c.north, c.ground, req.siteMastM, isCancelled) ?: return null
            views += c to v
            progress(0.2f + 0.8f * (i + 1) / contenders.size)
        }
        // One scoring mask for every site compared
        val valid = BooleanArray(grid.n * grid.n) { i -> grid.inStudy[i] && base.known[i] && views.all { it.second.known[i] } }
        val area = DoubleArray(valid.size) { grid.cellAreaM2 }
        val baseM2 = base.visible.indices.sumOf { if (valid[it] && base.visible[it]) grid.cellAreaM2 else 0.0 }
        val excluded = studyM2 - valid.count { it } * grid.cellAreaM2
        val scored = views.map { (c, v) ->
            val ll = grid.lat(c.north) to grid.lon(c.east)
            Site(ll.first, ll.second, c.ground, (atan2(c.east, c.north) * 180 / PI + 360) % 360, hypot(c.east, c.north), c.link,
                reach(base.visible, v.visible, valid, area), v, c.prof, c.total)
        }.filter { it.reach.addedM2 > 0 }
            .sortedWith(compareByDescending<Site> { it.reach.addedM2 }.thenByDescending { it.link.minFresnelMarginM })
        val partial = excluded > 0.1 * studyM2
        val reason = if (scored.isEmpty()) "None of the ${views.size} sites checked adds terrain you cannot already see from here." else null
        return Result(req, grid, base, valid, baseM2, studyM2, excluded, views.size, scored.take(req.maxResults), partial, reason, scored)
    }

    /**
     * The field readout's first line: one site to scout first, in words (toolkit 2A). Only the best site's own gain is given;
     * the alternatives' gains are never added up, because only one mast is being chosen. Null when there is no site.
     */
    fun leadSentence(r: Result): String? {
        val s = r.sites.firstOrNull() ?: return null
        val dir = listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")[(((s.bearingDeg % 360) + 360 + 22.5) / 45).toInt() % 8]
        val km = s.distanceM / 1000
        val dist = if (km < 10) ((km * 10).roundToLong() / 10.0).toString() else km.roundToLong().toString()
        val sees = when (s.link.status) {
            Clearance.Status.CLEAR -> "It has a clear view of your spot"
            Clearance.Status.FRESNEL_INTRUSION -> "It can see your spot, with ground close to the path"
            else -> "Your path to it is not confirmed"
        }
        val a = s.reach.addedM2 / 1e6
        val area = if (a < 10) ((a * 10).roundToLong() / 10.0).toString() else a.roundToLong().toString()
        return "Scout the site $dist km $dir of you first. $sees, and a ${fmtM(r.request.siteMastM)} mast there sees about $area km² you can't see from here."
    }

    class MastCompare(val pairs: List<Pair<Site, Site?>>, val plannedOnly: List<Site>)

    /**
     * "Above ideal" (2A): the same scan with a taller mast, matched against the planned one. For each site of [ideal], the
     * planned site within [matchM] (null: it appears only with the taller mast). [plannedOnly] are planned sites the taller
     * scan no longer lists (other sites beat them).
     */
    fun compareMasts(planned: Result, ideal: Result, matchM: Double = 300.0): MastCompare {
        fun near(a: Site, b: Site) = hypot(planned.grid.eastOf(a.lon) - planned.grid.eastOf(b.lon), planned.grid.northOf(a.lat) - planned.grid.northOf(b.lat)) <= matchM
        val pairs = ideal.sites.map { s -> s to planned.sites.firstOrNull { near(it, s) } }
        val plannedOnly = planned.sites.filter { p -> ideal.sites.none { near(it, p) } }
        return MastCompare(pairs, plannedOnly)
    }

    private fun fmtM(m: Double) = if (m == m.toInt().toDouble()) "${m.toInt()} m" else "$m m"
}
