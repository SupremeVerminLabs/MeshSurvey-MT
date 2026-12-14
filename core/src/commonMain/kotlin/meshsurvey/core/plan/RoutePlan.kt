package meshsurvey.core.plan

import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max

/**
 * Route planning on top of a [SiteFinder] scan (Field Edition "later experiments"):
 *  - Focus: count only study cells within a corridor of a route (a road or trail you want covered).
 *  - Existing network: sites you already have (saved sites, or repeaters with a known position) are cast at their mast height
 *    and what they see counts as already covered.
 *  - Marginal gain: each site's added area over what is covered so far. After each site you choose, the others are counted
 *    again against the bigger covered area, so two sites that see the same valley don't both look good.
 * Terrain line of sight only, as in the site finder; not a radio prediction.
 */
object RoutePlan {
    data class Existing(val name: String, val lat: Double, val lon: Double, val mastM: Double)

    /** Study cells whose centre is within [corridorM] of the route line. Null when nothing of the route is in the study area. */
    fun focus(grid: SiteFinder.Grid, route: Route, corridorM: Double): BooleanArray? {
        val n = grid.n; val cell = grid.req.cellM
        val out = BooleanArray(n * n)
        val r = max(corridorM, cell / 2)
        val rc = ceil(r / cell).toInt()
        fun stamp(e: Double, no: Double) {
            val col = ((e / cell) + grid.half - 0.5).let { kotlin.math.round(it).toInt() }
            val row = ((grid.half - 0.5) - no / cell).let { kotlin.math.round(it).toInt() }
            for (dr in -rc..rc) for (dc in -rc..rc) {
                val rr = row + dr; val cc = col + dc
                if (rr !in 0 until n || cc !in 0 until n) continue
                val i = rr * n + cc
                if (grid.inStudy[i] && hypot(grid.east(cc) - e, grid.north(rr) - no) <= r) out[i] = true
            }
        }
        val pts = route.points.map { grid.eastOf(it.lon) to grid.northOf(it.lat) }
        val limit = grid.req.studyRadiusM + r
        pts.forEachIndexed { i, (e, no) ->
            val next = pts.getOrNull(i + 1)
            if (next == null) { if (hypot(e, no) <= limit) stamp(e, no); return@forEachIndexed }
            val len = hypot(next.first - e, next.second - no)
            // Skip segments far outside the study circle without walking them.
            if (hypot(e, no) > limit + len && hypot(next.first, next.second) > limit + len) return@forEachIndexed
            val steps = max(1, ceil(len / (cell / 2)).toInt())
            for (s in 0 until steps) {
                val f = s.toDouble() / steps
                val pe = e + (next.first - e) * f; val pn = no + (next.second - no) * f
                if (hypot(pe, pn) <= limit) stamp(pe, pn)
            }
        }
        return out.takeIf { a -> a.any { it } }
    }

    data class Cover(val covered: BooleanArray, val networkM2: Double, val unknownNetwork: Int, val cast: List<String>, val skipped: List<String>)

    /**
     * What is already covered: your own spot's view plus every existing site's view. Sites outside the study area or without
     * terrain under them are skipped and named. [unknownNetwork] counts sites whose view ran into missing terrain somewhere.
     */
    fun cover(result: SiteFinder.Result, elev: Elevation, network: List<Existing>, isCancelled: () -> Boolean = { false }): Cover? {
        val g = result.grid
        val covered = result.baseline.visible.copyOf()
        val cast = ArrayList<String>(); val skipped = ArrayList<String>()
        var unknown = 0
        for (s in network) {
            if (isCancelled()) return null
            val e = g.eastOf(s.lon); val no = g.northOf(s.lat)
            if (hypot(e, no) > result.request.studyRadiusM + result.request.searchRadiusM) { skipped += "${s.name} (too far away)"; continue }
            val ground = elev.at(s.lat, s.lon)
            if (ground == null) { skipped += "${s.name} (no terrain there)"; continue }
            val v = SiteFinder.viewshed(g, elev, e, no, ground, s.mastM, isCancelled) ?: return null
            if (v.known.indices.any { g.inStudy[it] && !v.known[it] }) unknown++
            for (i in covered.indices) if (v.visible[i]) covered[i] = true
            cast += s.name
        }
        val area = g.cellAreaM2
        val baseOnly = result.baseline.visible
        val networkM2 = covered.indices.sumOf { if (result.valid[it] && covered[it] && !baseOnly[it]) area else 0.0 }
        return Cover(covered, networkM2, unknown, cast, skipped)
    }

    data class Gain(val site: SiteFinder.Site, val addedM2: Double, val focusM2: Double)

    /**
     * Every site in the scan's shortlist, counted against [covered]: [Gain.addedM2] is new area anywhere in the study circle,
     * [Gain.focusM2] new area inside [focus] (equal to addedM2 with no focus). Sorted by focus gain, then overall gain.
     * Sites in [chosen] are left out. Sites that add nothing are dropped.
     */
    fun gains(result: SiteFinder.Result, covered: BooleanArray, focus: BooleanArray?, chosen: List<SiteFinder.Site> = emptyList()): List<Gain> {
        val area = result.grid.cellAreaM2
        return result.shortlist.filter { s -> chosen.none { it === s } }.map { s ->
            var added = 0.0; var inFocus = 0.0
            val v = s.view.visible
            for (i in v.indices) {
                if (!result.valid[i] || !v[i] || covered[i]) continue
                added += area
                if (focus == null || focus[i]) inFocus += area
            }
            Gain(s, added, inFocus)
        }.filter { it.focusM2 > 0 }
            .sortedWith(compareByDescending<Gain> { it.focusM2 }.thenByDescending { it.addedM2 })
    }

    /** [covered] with [site]'s view added: the new covered area after choosing it. */
    fun choose(covered: BooleanArray, site: SiteFinder.Site): BooleanArray =
        BooleanArray(covered.size) { covered[it] || site.view.visible[it] }

    /** Covered share of the focus area (0..1), counting only cells the scan could judge. Null with no focus. */
    fun focusShare(result: SiteFinder.Result, covered: BooleanArray, focus: BooleanArray?): Double? {
        focus ?: return null
        var all = 0; var cov = 0
        for (i in focus.indices) if (focus[i] && result.valid[i]) { all++; if (covered[i]) cov++ }
        return if (all == 0) null else cov.toDouble() / all
    }
}
