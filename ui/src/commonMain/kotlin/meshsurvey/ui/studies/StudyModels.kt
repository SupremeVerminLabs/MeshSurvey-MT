package meshsurvey.ui.studies

import meshsurvey.core.analysis.PairCompare
import meshsurvey.core.model.Observation
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.plan.Clearance
import meshsurvey.core.plan.LinkPlan
import meshsurvey.core.toolkit.CompareFeed
import meshsurvey.core.toolkit.NetSim
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/*
 * The data behind the moving studies. Each one is worked out from the app's own records or calculators; the drawings only
 * animate what is here. Nothing in this file touches a radio, and nothing is made up: missing data stays missing.
 */

/** Signal waterfall (Monitor): direct copies heard in the last 15 minutes, counted in 20-second slices and 1 dB steps. */
object Waterfall {
    const val WINDOW_MS = 15 * 60_000L
    const val SLICE_MS = 20_000L
    const val MIN_DB = -20
    const val MAX_DB = 12

    class Result(
        val nowMs: Long, val sliceMs: Long, val minDb: Int,
        /** counts[slice][bin]: slice 0 is the oldest, the last slice ends now; bin 0 is [minDb] to [minDb] + 1 dB. */
        val counts: List<IntArray>,
        /** Direct copies with an SNR inside the chart. */
        val counted: Int,
        /** Copies that came through a repeater, or whose path is unknown: left out, because their SNR is the last hop's. */
        val notDirect: Int,
        val noSnr: Int,
        /** Direct copies with an SNR outside the chart's range: counted here, not squeezed onto its edge. */
        val outOfRange: Int,
    ) {
        val slices get() = counts.size
        val bins get() = counts.firstOrNull()?.size ?: 0
        val peak get() = counts.maxOfOrNull { it.maxOrNull() ?: 0 } ?: 0
        /** The bin that holds the most copies over the whole window, as dB (its lower edge); null with nothing counted. */
        val modeDb: Int? get() {
            if (counted == 0) return null
            val sums = IntArray(bins) { b -> counts.sumOf { it[b] } }
            return minDb + sums.indices.maxBy { sums[it] }
        }
    }

    fun build(obs: List<Observation>, nowMs: Long, windowMs: Long = WINDOW_MS, sliceMs: Long = SLICE_MS,
              minDb: Int = MIN_DB, maxDb: Int = MAX_DB): Result {
        val slices = (windowMs / sliceMs).toInt()
        val bins = maxDb - minDb
        val counts = List(slices) { IntArray(bins) }
        var counted = 0; var notDirect = 0; var noSnr = 0; var out = 0
        for (o in obs) {
            val age = nowMs - o.rxMs
            if (age < 0 || age >= windowMs) continue
            if (!PairCompare.knownDirect(o)) { notDirect++; continue }
            val snr = o.snr
            if (snr == null || !snr.isFinite()) { noSnr++; continue }
            val b = floor(snr).toInt() - minDb
            if (b !in 0 until bins) { out++; continue }
            counts[slices - 1 - (age / sliceMs).toInt()][b]++
            counted++
        }
        return Result(nowMs, sliceMs, minDb, counts, counted, notDirect, noSnr, out)
    }
}

/**
 * Remove a repeater (network simulator): the same flood the simulator uses, run on a copy of the network with and without one
 * node. Only the made-up network changes; a real node is never told anything.
 */
object Outage {
    class Result(
        val removed: Int, val source: Int,
        val before: Map<Int, Int>, val after: Map<Int, Int>,
        /** Reached before, not reached once [removed] is gone (the removed node itself left out). */
        val cutOff: List<Int>,
        /** Still reached, but over more or fewer hops. */
        val rerouted: List<Int>,
        /** The node whose path is traced: the furthest one cut off, else the furthest rerouted, else the furthest reached. */
        val target: Int?,
        val pathBefore: List<Int>, val pathAfter: List<Int>,
    )

    fun run(nodes: List<NetSim.Node>, links: List<NetSim.Link>, source: Int, hopLimit: Int, removed: Int): Result {
        val usable = links.filter { it.margin >= 0 || it.marginAB >= 0 || it.marginBA >= 0 }  // same rule as NetSim.analyse
        val before = NetSim.flood(nodes, usable, source, hopLimit)
        val after = if (removed == source) emptyMap() else NetSim.flood(nodes, usable, source, hopLimit, setOf(removed))
        val cutOff = before.keys.filter { it != removed && it !in after }.sortedWith(compareBy({ -(before[it] ?: 0) }, { it }))
        val rerouted = before.keys.filter { it in after && after[it] != before[it] }.sortedWith(compareBy({ -(after[it] ?: 0) }, { it }))
        val target = cutOff.firstOrNull() ?: rerouted.firstOrNull() ?: before.entries.filter { it.key != removed }
            .sortedWith(compareBy({ -it.value }, { it.key })).firstOrNull()?.key
        val pb = target?.let { path(nodes, usable, source, before, it, emptySet()) } ?: emptyList()
        val pa = target?.let { path(nodes, usable, source, after, it, setOf(removed)) } ?: emptyList()
        return Result(removed, source, before, after, cutOff, rerouted, target, pb, pa)
    }

    /**
     * One way the flood reached [target]: from the source, hop by hop, each step over a link heard in that direction and through
     * a node that passes messages on. Empty when [target] was not reached. Where two neighbours could have passed it on, the
     * stronger link wins, so the same network always draws the same path.
     */
    fun path(nodes: List<NetSim.Node>, links: List<NetSim.Link>, source: Int, reach: Map<Int, Int>, target: Int, without: Set<Int>): List<Int> {
        if (target == source) return listOf(source)
        val hops = reach[target] ?: return emptyList()
        val byId = nodes.associateBy { it.id }
        fun level(id: Int) = if (id == source) 0 else reach[id]
        fun passesOn(id: Int) = id == source || (byId[id]?.let { it.role.relays && !it.down } == true && id !in without)
        val out = ArrayList<Int>(); out += target
        var cur = target; var h = hops
        while (h > 0) {
            val prev = links.filter { (it.a == cur || it.b == cur) }.mapNotNull { l ->
                val o = l.other(cur)
                if (level(o) == h - 1 && passesOn(o) && l.heardFrom(o)) o to (if (l.a == o) l.marginAB else l.marginBA) else null
            }.maxWithOrNull(compareBy<Pair<Int, Double>>({ it.second }, { -it.first }))?.first ?: return emptyList()
            out += prev; cur = prev; h--
        }
        return out.reversed()
    }
}

/** Packet split (Compare): the last packets in the order they came, each heard by both radios, one, or left out. */
object Split {
    enum class Kind { BOTH, A_ONLY, B_ONLY, LEFT_OUT }

    class Cell(val kind: Kind, val ms: Long, val snrA: Double?, val snrB: Double?)

    /** Packets the radios sent themselves are not receipts and are left off; a left-out packet (no fair match) is its own kind. */
    fun cells(events: List<CompareFeed.Event>, keep: Int = 24): List<Cell> = events.asSequence()
        .filter { it.sentBy == null }
        .mapNotNull { e ->
            val k = when {
                e.leftOut != null -> Kind.LEFT_OUT
                e.a && e.b -> Kind.BOTH
                e.a -> Kind.A_ONLY
                e.b -> Kind.B_ONLY
                else -> null
            }
            k?.let { Cell(it, e.ms, e.snrA, e.snrB) }
        }.toList().takeLast(keep)
}

/**
 * Ridge clearance (Plan a link): the profile already read, with the antenna at B raised step by step. Every step is worked out
 * by the same clearance calculation the planner uses. Unknown terrain anywhere on the path stops it.
 */
object RidgeSweep {
    /** The planner's own limit on antenna height. */
    const val MAX_HEIGHT_M = 300.0

    /** Smallest antenna height at B, in 0.1 m steps up to [maxM], that leaves 60 % of the first Fresnel zone clear; null if none does. */
    fun neededHeightB(r: LinkPlan.Result, maxM: Double = MAX_HEIGHT_M): Double? {
        if (!r.complete || r.profile.size < 3) return null
        val q = r.request
        fun ok(h: Double) = Clearance.analyze(r.profile, r.distanceM, q.freqMHz, q.heightAM, h, q.k).minFresnelMarginM >= 0
        if (!ok(maxM)) return null
        if (ok(0.0)) return 0.0
        var lo = 0.0; var hi = maxM
        while (hi - lo > 0.05) { val mid = (lo + hi) / 2; if (ok(mid)) hi = mid else lo = mid }
        return (kotlin.math.ceil(hi * 10) / 10.0)
    }

    /** The heights the study steps through: from the planned height to a little past the height that clears (or +20 m). */
    fun heights(r: LinkPlan.Result, needed: Double?, steps: Int = 41): List<Double> {
        val from = r.request.heightBM
        val to = max(from, min(MAX_HEIGHT_M, max(from + 4.0, (needed ?: (from + 20.0)) + 2.0)))
        return List(steps) { from + (to - from) * it / (steps - 1) }
    }

    fun at(r: LinkPlan.Result, heightBM: Double): LinkPlan.Result = LinkPlan.withRequest(r, r.request.copy(heightBM = heightBM))
}

/** Signal trail (History replay): direct SNR over the day, and the stretches with no GPS position, so neither is guessed at. */
object Trail {
    const val GAP_MS = 60_000L

    class Sample(val ms: Long, val snr: Double)
    class Gap(val fromMs: Long, val toMs: Long)
    class Result(val fromMs: Long, val toMs: Long, val samples: List<Sample>, val gaps: List<Gap>, val notDirect: Int)

    fun build(track: List<TrackPoint>, obs: List<Observation>, fromMs: Long, toMs: Long, gapMs: Long = GAP_MS): Result {
        val samples = ArrayList<Sample>(); var nd = 0
        for (o in obs) {
            if (o.rxMs < fromMs || o.rxMs > toMs) continue
            val s = o.snr ?: continue
            if (!PairCompare.knownDirect(o)) { nd++; continue }
            if (s.isFinite()) samples += Sample(o.rxMs, s)
        }
        samples.sortBy { it.ms }
        val t = track.map { it.ms }.filter { it in fromMs..toMs }.sorted()
        val gaps = ArrayList<Gap>()
        if (t.isEmpty()) gaps += Gap(fromMs, toMs)
        else {
            if (t.first() - fromMs > gapMs) gaps += Gap(fromMs, t.first())
            for (i in 1 until t.size) if (t[i] - t[i - 1] > gapMs) gaps += Gap(t[i - 1], t[i])
            if (toMs - t.last() > gapMs) gaps += Gap(t.last(), toMs)
        }
        return Result(fromMs, toMs, samples, gaps, nd)
    }

    /** The last direct sample at or before [ms], if it is no older than [maxAgeMs]; older ones are not shown as current. */
    fun at(r: Result, ms: Long, maxAgeMs: Long = 120_000L): Sample? = r.samples.lastOrNull { it.ms <= ms }?.takeIf { ms - it.ms <= maxAgeMs }

    fun inGap(r: Result, ms: Long): Boolean = r.gaps.any { ms in it.fromMs..it.toMs }
}

/**
 * Winter sun (Solar planner): the darkest month's day, hour by hour. The sun hours you entered set the day's energy; the length of
 * the day only sets its shape. Both are assumptions and are shown as such: daylight hours are not sun hours.
 */
object WinterDay {
    class Point(val hour: Double, val panelW: Double, val loadW: Double, val batteryWh: Double)

    class Result(
        val sunrise: Double, val sunset: Double,
        val latitudeDeg: Double, val latitudeAssumed: Boolean,
        val points: List<Point>,
        val harvestWh: Double, val loadWh: Double, val usableWh: Double,
        /** Harvest covers the day's load: the day shown is the one that repeats once the battery has settled. */
        val keepsUp: Boolean,
        /** The sun hours asked for more than this short a day can give at the panel's rating, so the peak was capped. */
        val capped: Boolean,
        val peakW: Double,
        /** Which solstice the day is: June 21 south of the equator, December 21 north of it. */
        val southern: Boolean = false,
    ) {
        val dayLengthH get() = sunset - sunrise
        val lowestPct get() = if (usableWh <= 0) 0.0 else points.minOf { it.batteryWh } / usableWh * 100
        val endPct get() = if (usableWh <= 0) 0.0 else points.last().batteryWh / usableWh * 100
    }

    /** Daylight hours for a latitude on a day of the year (sun centre on a flat horizon; good to a few minutes). */
    fun dayLengthH(latDeg: Double, dayOfYear: Int): Double {
        val decl = -23.44 * kotlin.math.cos(2 * PI * (dayOfYear + 10) / 365.0)
        val x = -tan(latDeg * PI / 180) * tan(decl * PI / 180)
        return when { x >= 1 -> 0.0; x <= -1 -> 24.0; else -> 2 * acos(x) * 180 / PI / 15.0 }
    }

    const val ASSUMED_LATITUDE = 40.0

    fun run(panelW: Double, efficiency: Double, sunH: Double, loadWhPerDay: Double, usableWh: Double,
            latitudeDeg: Double?, southern: Boolean, stepMin: Int = 10): Result {
        val lat = abs(latitudeDeg ?: ASSUMED_LATITUDE)
        // the winter solstice: with the latitude taken north of the equator, December 21 for either hemisphere (the June
        // solstice at 34° S is the same short day as the December one at 34° N)
        val len = dayLengthH(lat, 355).coerceIn(0.0, 24.0)
        val rise = 12 - len / 2; val set = 12 + len / 2
        val rated = max(0.0, panelW * efficiency)
        val want = rated * max(0.0, sunH)
        // a half-sine day whose area is the day's harvest: peak = energy * pi / (2 * length)
        var peak = if (len > 0) want * PI / (2 * len) else 0.0
        val capped = peak > rated + 1e-9
        if (capped) peak = rated
        val loadW = max(0.0, loadWhPerDay) / 24.0
        fun sun(h: Double) = if (h <= rise || h >= set || len <= 0) 0.0 else peak * sin(PI * (h - rise) / len)
        val n = 24 * 60 / stepMin
        val dt = stepMin / 60.0
        fun simulate(start: Double): List<Point> {
            var b = start
            val out = ArrayList<Point>(n + 1)
            out += Point(0.0, sun(0.0), loadW, b)
            for (i in 1..n) {
                val h = i * dt; val mid = h - dt / 2
                b = (b + (sun(mid) - loadW) * dt).coerceIn(0.0, usableWh)
                out += Point(h, sun(h), loadW, b)
            }
            return out
        }
        val harvest = (1..n).sumOf { sun(it * dt - dt / 2) * dt }
        val load = loadW * 24
        val keepsUp = harvest >= load
        var day = simulate(usableWh)
        if (keepsUp) repeat(3) { day = simulate(day.last().batteryWh) }
        return Result(rise, set, lat, latitudeDeg == null, day, harvest, load, usableWh, keepsUp, capped, peak, southern)
    }
}

/** Skyline (saved sites): true bearings to the sites you saved, from where you stand, and how far to turn to face each. */
object Skyline {
    class Target(val name: String, val bearingDeg: Double, val distanceM: Double, val savedMs: Long?)

    fun targets(lat: Double, lon: Double, sites: List<Pair<String, Pair<Double, Double>>>, saved: List<Long?> = emptyList()): List<Target> =
        sites.mapIndexed { i, (name, p) ->
            Target(name, LinkPlan.bearingDeg(lat, lon, p.first, p.second), LinkPlan.distanceM(lat, lon, p.first, p.second), saved.getOrNull(i))
        }

    /** Degrees to turn from [headingDeg] to face [bearingDeg]: negative is left, positive right, -180..180. */
    fun turn(headingDeg: Double, bearingDeg: Double): Double {
        var d = (bearingDeg - headingDeg) % 360.0
        if (d > 180) d -= 360
        if (d <= -180) d += 360
        return d
    }

    fun nearest(headingDeg: Double, ts: List<Target>): Target? = ts.minByOrNull { abs(turn(headingDeg, it.bearingDeg)) }

    fun turnText(d: Double): String {
        val a = abs(d).roundToInt()
        return if (a == 0) "Facing it" else "$a° ${if (d < 0) "left" else "right"}"
    }
}
