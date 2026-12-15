package meshsurvey.core.plan

import kotlin.math.ceil
import kotlin.math.max

/**
 * Site finder, radio refinement (toolkit 2A): modelled two-way reach to a handheld. For a sample of the study grid, the terrain
 * model (ITM, same settings as the link check) is run both ways between a source and a handheld in the cell: your antenna for the
 * baseline, the mast for each site. A cell counts as reached when both directions keep the reserve; one direction only is
 * reported apart and never counted as reach. Every source is scored on one shared mask, so cells any source could not model
 * are left out of every figure. This is a model, not a promise: trees, buildings and local noise are not included.
 */
object ModelledReach {
    /** Your radio at the handheld end, the site's radio at the mast. */
    class Source(val east: Double, val north: Double, val antennaM: Double, val radio: LinkCheck.Radio)

    class Cast(val twoWay: BooleanArray, val oneWay: BooleanArray, val known: BooleanArray)

    class SiteReach(val site: SiteFinder.Site, val link: LinkCheck.Link,
                    /** Reached both ways from the site and not from you. */ val addedM2: Double,
                    /** Reached both ways from both. */ val sharedM2: Double,
                    /** From the site one way only, where you don't already reach both ways. */ val oneWayM2: Double)

    class Result(val baselineM2: Double, val sampledM2: Double, val excludedM2: Double, val sites: List<SiteReach>,
                 /** Grid cells per side of one sample. */ val stride: Int, val request: LinkCheck.Request)

    /** Sample every [stride]-th cell both ways so a scan stays within about [maxSamples] model runs per source and direction. */
    fun strideFor(grid: SiteFinder.Grid, maxSamples: Int = 2_500): Int {
        val cells = grid.inStudy.count { it }
        return max(1, ceil(kotlin.math.sqrt(cells.toDouble() / maxSamples)).toInt())
    }

    /** Sample cells: study-circle cells on the stride lattice that the terrain scan could score. */
    fun samples(result: SiteFinder.Result, stride: Int): IntArray {
        val g = result.grid; val out = ArrayList<Int>()
        var r = stride / 2
        while (r < g.n) { var c = stride / 2; while (c < g.n) { val i = r * g.n + c; if (g.inStudy[i] && result.valid[i]) out += i; c += stride }; r += stride }
        return out.toIntArray()
    }

    fun cast(result: SiteFinder.Result, elev: Elevation, src: Source, handheld: LinkCheck.Radio, req: LinkCheck.Request,
             cells: IntArray, isCancelled: () -> Boolean = { false }): Cast? {
        val g = result.grid; val hh = result.request.handheldM
        val two = BooleanArray(cells.size); val one = BooleanArray(cells.size); val known = BooleanArray(cells.size)
        val pair = req.copy(origin = src.radio, site = handheld)
        for ((k, i) in cells.withIndex()) {
            if (k % 64 == 0 && isCancelled()) return null
            val (prof, total) = SiteFinder.profile(g, elev, src.east, src.north, g.east(i % g.n), g.north(i / g.n))
            val l = LinkCheck.check(prof, total, src.antennaM, hh, pair)
            val a = l.toSite?.marginDb; val b = l.toOrigin?.marginDb
            if (a == null || b == null) continue
            known[k] = true
            val passA = a >= req.reserveDb; val passB = b >= req.reserveDb
            two[k] = passA && passB; one[k] = passA != passB
        }
        return Cast(two, one, known)
    }

    /** Baseline and each site cast on the same sample, scored on the cells every cast could model. */
    fun score(result: SiteFinder.Result, stride: Int, baseline: Cast, sites: List<Pair<LinkCheck.Checked, Cast>>, req: LinkCheck.Request): Result {
        val area = result.grid.cellAreaM2 * stride * stride
        val n = baseline.known.size
        val mask = BooleanArray(n) { k -> baseline.known[k] && sites.all { it.second.known[k] } }
        val reached = (0 until n).count { mask[it] && baseline.twoWay[it] }
        val out = sites.map { (c, cast) ->
            var added = 0; var shared = 0; var one = 0
            for (k in 0 until n) {
                if (!mask[k]) continue
                if (cast.twoWay[k]) { if (baseline.twoWay[k]) shared++ else added++ }
                else if (cast.oneWay[k] && !baseline.twoWay[k]) one++
            }
            SiteReach(c.site, c.link, added * area, shared * area, one * area)
        }.sortedWith(compareByDescending<SiteReach> { it.addedM2 }.thenByDescending { it.link.weakerMarginDb ?: Double.NEGATIVE_INFINITY })
        return Result(reached * area, mask.count { it } * area, (n - mask.count { it }) * area, out, stride, req)
    }

    /** The whole run: your two-way reach, then each passing site's, on the link check's request. */
    fun run(result: SiteFinder.Result, elev: Elevation, ranking: LinkCheck.Ranking, isCancelled: () -> Boolean = { false },
            progress: (Float) -> Unit = {}): Result? {
        val req = ranking.request; val g = result.grid
        val stride = strideFor(g)
        val cells = samples(result, stride)
        val total = ranking.passing.size + 1
        val base = cast(result, elev, Source(0.0, 0.0, result.request.originAntennaM, req.origin), req.origin, req, cells, isCancelled) ?: return null
        progress(1f / total)
        val casts = ArrayList<Pair<LinkCheck.Checked, Cast>>()
        for ((j, c) in ranking.passing.withIndex()) {
            val src = Source(g.eastOf(c.site.lon), g.northOf(c.site.lat), result.request.siteMastM, req.site)
            casts += c to (cast(result, elev, src, req.origin, req, cells, isCancelled) ?: return null)
            progress((j + 2f) / total)
        }
        return score(result, stride, base, casts, req)
    }
}
