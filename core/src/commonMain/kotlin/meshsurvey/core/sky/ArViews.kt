package meshsurvey.core.sky

import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.model.Source
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * AR views on top of Ridge Finder (Vermin's GUI spec items 6 to 10). Pure geometry and bookkeeping, no camera and no radio:
 * nothing in this file sends anything to a radio or changes a recording. Every value it hands the screen says where it came
 * from ([Basis]), so a measured signal never looks like a predicted height.
 */

/** Where a value came from. The screen draws each kind differently and names it in words. */
enum class Basis(val label: String) {
    /** Heard by this phone's radios, or read from this phone's GPS. */
    MEASURED("measured"),
    /** What a node or another device says about itself (an advertised position). */
    REPORTED("reported"),
    /** Worked out from terrain tiles or a model. */
    PREDICTED("predicted"),
    UNKNOWN("unknown"),
}

/** How much the AR views compute and draw. Lower settings scan less terrain and show fewer markers, for weaker phones. */
enum class ArQuality(val label: String, val azStepDeg: Double, val rangeM: Double, val crumbRadiusM: Double, val maxCrumbs: Int, val maxTargets: Int) {
    LOW("Low", 2.0, 15_000.0, 500.0, 60, 15),
    MEDIUM("Medium", 1.0, 30_000.0, 1_000.0, 150, 40),
    HIGH("High", 0.5, 50_000.0, 2_000.0, 300, 80),
}

/** The AR layers. Keys are stored, so they never change. Each one switches on and off by itself. */
enum class ArLayer(val key: String, val label: String) {
    HORIZON("horizon", "Network horizon"),
    TERRAIN("terrain", "Terrain see-through"),
    CRUMBS("crumbs", "Survey breadcrumbs"),
    ANTENNA("antenna", "Antenna alignment"),
    PLACE("place", "Place a repeater"),
}

/** Which AR layers are on and the drawing quality. Kept in the app's settings store ("ar.settings"), never in a session or a radio. */
data class ArSettings(val on: Set<ArLayer> = setOf(ArLayer.HORIZON), val quality: ArQuality = ArQuality.MEDIUM) {
    fun has(l: ArLayer) = l in on
    fun toggle(l: ArLayer) = copy(on = if (l in on) on - l else on + l)

    /** One `key=value` per line. */
    fun text(): String = (ArLayer.entries.map { "${it.key}=${it in on}" } + "quality=${quality.name}").joinToString("\n")

    companion object {
        const val META_KEY = "ar.settings"

        /**
         * Reads [text]; nothing stored, or a damaged record, gives the default (horizon on, [defaultQuality]). The screen passes
         * the app's Drawing quality as [defaultQuality], so Low in Settings starts AR at Low until AR's own chip is changed.
         */
        fun load(text: String?, defaultQuality: ArQuality = ArQuality.MEDIUM): ArSettings {
            val v = text.orEmpty().lineSequence().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it).trim() to l.substring(it + 1).trim() } }.toMap()
            if (v.isEmpty()) return ArSettings(quality = defaultQuality)
            val on = ArLayer.entries.filter { l -> v[l.key]?.toBooleanStrictOrNull() ?: (l == ArLayer.HORIZON) }.toSet()
            return ArSettings(on, ArQuality.entries.firstOrNull { it.name == v["quality"] } ?: defaultQuality)
        }
    }
}

/** Signal history of one node as this phone's radios heard it directly (item 6). All MEASURED. */
object NodeSignal {
    /**
     * [sure] is false when the packets name the node only by a prefix that another known node shares, so some of these
     * receptions may be the other node's.
     */
    data class Summary(val count: Int, val lastHeardMs: Long?, val medianSnr: Double?, val bestSnr: Double?, val medianRssi: Double?, val sure: Boolean)

    /** True when reception [heardId] (see [Observation.heardId]) could be from [n]. */
    fun matches(heardId: String, n: KnownNode): Boolean = when {
        n.protocol == "meshtastic" && heardId.startsWith("mt:!") -> heardId.substring(3).equals(n.nodeId, ignoreCase = true)
        n.protocol == "meshtastic" && heardId.startsWith("mt:~") -> n.nodeId.takeLast(2).equals(heardId.takeLast(2), ignoreCase = true)
        n.protocol == "meshcore" && heardId.startsWith("mc:") -> heardId.length > 3 && n.nodeId.startsWith(heardId.substring(3), ignoreCase = true)
        else -> false
    }

    /** A Meshtastic zero-hop reception names the node in full; anything else names only a prefix. */
    private fun exact(heardId: String) = heardId.startsWith("mt:!")

    /**
     * Summaries for every node in [known] heard in [obs] (receptions with a [Observation.heardId]). A prefix match counts only
     * when no other known node of the same protocol shares the prefix; a shared prefix still counts but marks the result unsure.
     */
    fun summarize(obs: List<Observation>, known: List<KnownNode>): Map<String, Summary> {
        val byId = obs.filter { it.heardId != null && it.source != Source.SIMULATED }.groupBy { it.heardId!! }
        val out = HashMap<String, Summary>()
        for (n in known) {
            val hits = ArrayList<Observation>(); var sure = true
            for ((id, list) in byId) {
                if (!matches(id, n)) continue
                if (!exact(id) && known.count { it !== n && it.protocol == n.protocol && matches(id, it) } > 0) sure = false
                hits += list
            }
            if (hits.isEmpty()) continue
            out[key(n)] = Summary(hits.size, hits.maxOf { it.rxMs }, median(hits.mapNotNull { it.snr }), hits.mapNotNull { it.snr }.maxOrNull(),
                median(hits.mapNotNull { it.rssi?.toDouble() }), sure)
        }
        return out
    }

    /** The id Ridge Finder uses for a known node. */
    fun key(n: KnownNode) = "${n.protocol}:${n.nodeId}"

    fun median(v: List<Double>): Double? {
        if (v.isEmpty()) return null
        val s = v.sorted(); val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
    }

    /** "median SNR 4.5 dB over 37 packets, last heard 6 min ago" (plain words, no verdict). */
    fun line(s: Summary, nowMs: Long): String = buildString {
        append(s.medianSnr?.let { "median SNR ${(it * 10).roundToInt() / 10.0} dB" } ?: "no SNR reported")
        append(" over ${s.count} packet${if (s.count == 1) "" else "s"}")
        s.lastHeardMs?.let { append(", last heard ${RidgeFinder.age(((nowMs - it) / 1000).coerceAtLeast(0))} ago") }
        if (!s.sure) append(" (another node shares its short id, so some may be that one)")
    }
}

/**
 * Terrain as seen from one spot (items 6, 7, 9): for each compass step, the look angle of the terrain along a ray out to the
 * quality's range, with earth curvature and the same refraction as [LookAngle]. All PREDICTED: it is only as good as the
 * elevation tiles.
 */
class TerrainScan private constructor(
    val lat: Double, val lon: Double, val eyeAltM: Double, val azStepDeg: Double,
    /** Per ray: sample distances (m) and the highest look angle (deg) from here out to that sample. */
    private val dist: Array<FloatArray>, private val maxAngle: Array<FloatArray>,
    /** Per ray: the crests, nearest first. */
    val crests: List<List<Crest>>,
) {
    /** A ridge top along one ray: [visible] when nothing nearer stands higher in the view. */
    data class Crest(val distanceM: Double, val elevationDeg: Double, val visible: Boolean)

    val rays: Int get() = dist.size

    fun rayOf(azimuthDeg: Double): Int = ((norm360(azimuthDeg) / azStepDeg).roundToInt()) % rays
    fun azimuthOf(ray: Int): Double = ray * azStepDeg

    /** The skyline: the highest terrain look angle round [azimuthDeg] within range, or null where no tile covers the ray. */
    fun skyline(azimuthDeg: Double): Double? = maxAngle[rayOf(azimuthDeg)].lastOrNull()?.toDouble()?.takeIf { it.isFinite() }

    /** The highest terrain look angle in front of [distanceM] along [azimuthDeg], or null when the ray has no data that far in. */
    fun shelterAngle(azimuthDeg: Double, distanceM: Double): Double? {
        val r = rayOf(azimuthDeg); val d = dist[r]; val a = maxAngle[r]
        var best: Float? = null
        for (i in d.indices) { if (d[i] >= distanceM) break; best = a[i] }
        return best?.toDouble()?.takeIf { it.isFinite() }
    }

    /**
     * True when terrain in front of a target at [distanceM] and look angle [elevationDeg] hides it, false when it is in view,
     * null when the tiles don't cover the way there. Terrain within [MARGIN_M] of the target is its own hill, so it doesn't count.
     */
    fun hidden(azimuthDeg: Double, distanceM: Double, elevationDeg: Double): Boolean? {
        if (distanceM > dist[rayOf(azimuthDeg)].lastOrNull()?.toDouble() ?: 0.0) return null
        val front = shelterAngle(azimuthDeg, distanceM - MARGIN_M) ?: return null
        return front > elevationDeg + 0.05
    }

    /** As a [Skyline] (2° bins) for the Sun tools, labelled as predicted from terrain. */
    fun toSkyline(savedMs: Long): Skyline {
        val bins = HashMap<Int, Double>()
        for (b in 0 until (360 / Skyline.BIN_DEG.toInt())) {
            val c = Skyline.binCentre(b)
            skyline(c)?.let { bins[b] = it.coerceIn(-10.0, 90.0) }
        }
        return Skyline(lat, lon, savedMs, bins, "Predicted from terrain")
    }

    companion object {
        const val MARGIN_M = 150.0
        /** Look-angle drop after a peak before it counts as a separate ridge, so terrain noise isn't a ridge. */
        const val CREST_DROP_DEG = 0.15
        const val MAX_CRESTS = 8

        /**
         * Scans from ([lat], [lon]) at [eyeAltM] metres above sea level. [ground] returns terrain height in metres or null where
         * there is no tile. [rangeM] and [azStepDeg] come from [ArQuality]. Runs in well under a second for medium quality on a phone.
         */
        fun scan(ground: (Double, Double) -> Double?, lat: Double, lon: Double, eyeAltM: Double, azStepDeg: Double, rangeM: Double): TerrainScan {
            val n = (360.0 / azStepDeg).roundToInt()
            val distances = ArrayList<Float>()
            run { var d = 30.0; while (d <= rangeM) { distances += d.toFloat(); d += max(30.0, d * 0.012) } }
            val nd = distances.size
            val dist = Array(n) { FloatArray(0) }; val maxA = Array(n) { FloatArray(0) }
            val crests = ArrayList<List<Crest>>(n)
            val angles = DoubleArray(nd)
            for (r in 0 until n) {
                val az = r * azStepDeg
                var count = 0
                for (i in 0 until nd) {
                    val d = distances[i].toDouble()
                    val (la, lo) = destination(lat, lon, az, d)
                    val h = ground(la, lo) ?: break
                    angles[i] = angleTo(eyeAltM, h, d); count = i + 1
                }
                val ds = FloatArray(count) { distances[it] }
                val ms = FloatArray(count)
                var run = Double.NEGATIVE_INFINITY
                for (i in 0 until count) { run = max(run, angles[i]); ms[i] = run.toFloat() }
                dist[r] = ds; maxA[r] = ms
                crests += findCrests(angles, ds, count)
            }
            return TerrainScan(lat, lon, eyeAltM, azStepDeg, dist, maxA, crests)
        }

        private fun findCrests(a: DoubleArray, d: FloatArray, count: Int): List<Crest> {
            val out = ArrayList<Crest>()
            var run = Double.NEGATIVE_INFINITY
            var i = 1
            while (i < count - 1) {
                if (a[i] >= a[i - 1] && a[i] > a[i + 1]) {
                    // a peak: it counts once the angle has dropped CREST_DROP_DEG before rising above it again (or the ray ends)
                    var j = i + 1; var dropped = false
                    while (j < count && a[j] <= a[i]) { if (a[i] - a[j] >= CREST_DROP_DEG) { dropped = true; break }; j++ }
                    if (dropped || j >= count) out += Crest(d[i].toDouble(), a[i], a[i] >= run)
                }
                run = max(run, a[i]); i++
            }
            // keep the highest few in view order, nearest first
            return if (out.size <= MAX_CRESTS) out else out.sortedByDescending { it.elevationDeg }.take(MAX_CRESTS).sortedBy { it.distanceM }
        }

        /** Look angle from an eye at [eyeAltM] to ground [h] at [d] metres, with curvature and refraction as [LookAngle]. */
        fun angleTo(eyeAltM: Double, h: Double, d: Double): Double {
            val drop = d * d * (1 - LookAngle.REFRACTION_K) / (2 * LookAngle.EARTH_RADIUS_M)
            return atan((h - eyeAltM - drop) / d) * 180 / PI
        }

        /** The point [distanceM] from ([lat], [lon]) along true bearing [bearingDeg] (great circle). */
        fun destination(lat: Double, lon: Double, bearingDeg: Double, distanceM: Double): Pair<Double, Double> {
            val dr = distanceM / LookAngle.EARTH_RADIUS_M
            val b = rad(bearingDeg); val p1 = rad(lat); val l1 = rad(lon)
            val p2 = asin(sin(p1) * cos(dr) + cos(p1) * sin(dr) * cos(b))
            val l2 = l1 + atan2(sin(b) * sin(dr) * cos(p1), cos(dr) - sin(p1) * sin(p2))
            return deg(p2) to norm180(deg(l2))
        }
    }
}

/** A target placed for the AR network horizon: Ridge Finder's placement plus height basis, signal history and terrain view. */
data class HorizonMark(
    val placed: RidgeFinder.Placed,
    /** Where the target's height came from: REPORTED/PREDICTED/UNKNOWN (UNKNOWN puts it on the bearing rail). */
    val heightBasis: Basis,
    val signal: NodeSignal.Summary?,
    /** True: terrain hides it from here; false: in view; null: no terrain to tell. PREDICTED. */
    val hidden: Boolean?,
)

object NetworkHorizon {
    /**
     * Eye height above sea level and where it came from: terrain under you plus [EYE_ABOVE_GROUND_M] where a tile covers you,
     * else the GPS height, else unknown. Terrain comes first because phone GPS gives height above the WGS84 ellipsoid (tens of
     * metres off sea level in many places, e.g. about 30 m in California) and wanders ±10 m, while the tiles measure height
     * above sea level: a GPS eye can sit under the ground and put every ridge 45° up.
     */
    fun eye(gpsAltM: Double?, groundM: Double?): Pair<Double?, Basis> = when {
        groundM != null -> groundM + EYE_ABOVE_GROUND_M to Basis.PREDICTED
        gpsAltM != null -> gpsAltM to Basis.MEASURED
        else -> null to Basis.UNKNOWN
    }

    const val EYE_ABOVE_GROUND_M = 1.5

    /**
     * Fills in heights the targets lack from terrain ([ground]), places them from ([lat], [lon], [eyeAltM]), and adds signal
     * history ([signals] by target id) and whether terrain hides each one ([scan]). Targets that already carry a height keep it
     * as [givenBasis] (saved sites: their own planned height). Nearest first.
     */
    fun marks(lat: Double, lon: Double, eyeAltM: Double?, targets: List<RidgeFinder.Target>, ground: ((Double, Double) -> Double?)?,
              signals: Map<String, NodeSignal.Summary>, scan: TerrainScan?, nowMs: Long, givenBasis: (RidgeFinder.Target) -> Basis): List<HorizonMark> {
        val basis = HashMap<String, Basis>()
        val filled = targets.map { t ->
            when {
                t.altM != null -> { basis[t.id] = givenBasis(t); t }
                else -> ground?.invoke(t.lat, t.lon)?.let { g -> basis[t.id] = Basis.PREDICTED; t.copy(altM = g) } ?: run { basis[t.id] = Basis.UNKNOWN; t }
            }
        }
        return RidgeFinder.place(lat, lon, eyeAltM, filled, null, nowMs).map { p ->
            val hidden = if (scan != null && p.elevationDeg != null) scan.hidden(p.bearingDeg, p.distanceM, p.elevationDeg) else null
            HorizonMark(p, basis[p.target.id] ?: Basis.UNKNOWN, signals[p.target.id], hidden)
        }
    }

    /** Short words for the AR label: "in view", "behind terrain", or nothing when unknown. */
    fun viewWord(hidden: Boolean?) = when (hidden) { true -> "behind terrain"; false -> "in view"; null -> null }

    /** True when [a] and [b] (degrees) are within [tol] of each other round the circle. */
    fun near(a: Double, b: Double, tol: Double) = abs(RidgeFinder.turn(a, b)) <= tol
}

/**
 * Terrain see-through (item 7): the scan's crests joined into ridgelines, one family per distance band, so ridges behind the
 * visible skyline can be drawn as a wireframe over the camera. PREDICTED from terrain tiles.
 */
object RidgeLines {
    /** Band edges in metres: near, middle, far, distant. */
    val BANDS = doubleArrayOf(0.0, 1_500.0, 4_000.0, 10_000.0, 25_000.0, Double.MAX_VALUE)

    data class Point(val azimuthDeg: Double, val elevationDeg: Double, val distanceM: Double, val visible: Boolean)
    data class Line(val band: Int, val points: List<Point>) {
        /** True when the whole line stands behind nearer terrain. */
        val hidden: Boolean get() = points.none { it.visible }
    }

    fun bandOf(distanceM: Double): Int = (1 until BANDS.size).first { distanceM < BANDS[it] } - 1

    /** "near", "1.5 to 4 km", ... for labels. */
    fun bandLabel(band: Int): String = when (band) { 0 -> "within 1.5 km"; 1 -> "1.5 to 4 km"; 2 -> "4 to 10 km"; 3 -> "10 to 25 km"; else -> "beyond 25 km" }

    /**
     * For each band and each ray, the highest crest in that band; neighbouring rays join when both have one and their distances
     * are within a factor of [JOIN_RATIO] (so two different ridges in one band don't get stitched together).
     */
    fun of(scan: TerrainScan): List<Line> {
        val out = ArrayList<Line>()
        for (b in 0 until BANDS.size - 1) {
            val best = (0 until scan.rays).map { r -> scan.crests[r].filter { bandOf(it.distanceM) == b }.maxByOrNull { it.elevationDeg } }
            var cur = ArrayList<Point>()
            for (r in 0 until scan.rays) {
                val c = best[r]
                val prev = cur.lastOrNull()
                if (c == null || (prev != null && max(c.distanceM, prev.distanceM) / kotlin.math.min(c.distanceM, prev.distanceM) > JOIN_RATIO)) {
                    if (cur.size >= 2) out += Line(b, cur)
                    cur = ArrayList()
                }
                if (c != null) cur += Point(scan.azimuthOf(r), c.elevationDeg, c.distanceM, c.visible)
            }
            if (cur.size >= 2) out += Line(b, cur)
        }
        return out
    }

    const val JOIN_RATIO = 1.5
}

/** Survey breadcrumbs (item 10): past receptions gathered into small ground cells round a spot. Signal and position MEASURED. */
object Breadcrumbs {
    const val CELL_M = 25.0
    /** Receptions logged with a worse GPS accuracy than this are left out: they can't be pinned to a 25 m cell. */
    const val MAX_ACCURACY_M = 50.0

    data class Crumb(val lat: Double, val lon: Double, val count: Int, val medianSnr: Double?, val medianRssi: Double?, val newestMs: Long, val distanceM: Double)

    /** Cells within [radiusM] of ([lat], [lon]) that hold receptions, nearest first, at most [max]. Simulated receptions never count. */
    fun cells(obs: List<Observation>, lat: Double, lon: Double, radiusM: Double, max: Int, cellM: Double = CELL_M): List<Crumb> {
        val mLat = 111_320.0; val mLon = 111_320.0 * cos(rad(lat))
        val groups = HashMap<Long, MutableList<Observation>>()
        for (o in obs) {
            if (o.source == Source.SIMULATED) continue
            val la = o.lat ?: continue; val lo = o.lon ?: continue
            if ((o.accuracyM ?: 0.0) > MAX_ACCURACY_M) continue
            val x = ((lo - lon) * mLon / cellM).roundToInt(); val y = ((la - lat) * mLat / cellM).roundToInt()
            groups.getOrPut(x.toLong() * 1_000_003L + y) { ArrayList() } += o
        }
        return groups.values.map { g ->
            val la = g.sumOf { it.lat!! } / g.size; val lo = g.sumOf { it.lon!! } / g.size
            Crumb(la, lo, g.size, NodeSignal.median(g.mapNotNull { it.snr }), NodeSignal.median(g.mapNotNull { it.rssi?.toDouble() }), g.maxOf { it.rxMs },
                LookAngle.of(lat, lon, null, la, lo, null).distanceM)
        }.filter { it.distanceM <= radiusM }.sortedBy { it.distanceM }.take(max)
    }

    /** Colour step for an SNR, shared by the dot and the legend: 0 strong (≥ 5 dB), 1 fair (0 to 5), 2 weak (−7 to 0), 3 very weak, 4 no SNR. */
    fun step(snr: Double?): Int = when { snr == null -> 4; snr >= 5 -> 0; snr >= 0 -> 1; snr >= -7 -> 2; else -> 3 }
}

/**
 * AR antenna alignment (item 8): files each packet heard from one node under the way the camera pointed when it arrived, so a
 * slow turn with the phone held along a directional antenna fills a [meshsurvey.core.toolkit.BearingSweep] by itself. RX only.
 * The bins describe this antenna setup here; they can't locate the transmitter.
 */
object AimTrack {
    const val META_KEY = "ar.sweep"
    /** A packet further than this from any heading sample isn't filed: the phone may have been anywhere then. */
    const val MAX_GAP_MS = 1_500L

    data class Heading(val ms: Long, val trueDeg: Double)

    /** Readings grouped by the 15° bin of the nearest heading sample (within [maxGapMs]), as sweep directions ("075°"). */
    fun directions(readings: List<meshsurvey.core.toolkit.AntennaAim.Reading>, headings: List<Heading>, maxGapMs: Long = MAX_GAP_MS): List<meshsurvey.core.toolkit.AntennaAim.Direction> {
        if (headings.isEmpty()) return emptyList()
        val hs = headings.sortedBy { it.ms }
        val times = LongArray(hs.size) { hs[it].ms }
        val byBin = HashMap<Int, MutableList<meshsurvey.core.toolkit.AntennaAim.Reading>>()
        for (r in readings) {
            var i = times.binarySearch(r.ms); if (i < 0) i = -i - 1
            val near = listOfNotNull(hs.getOrNull(i - 1), hs.getOrNull(i)).minByOrNull { abs(it.ms - r.ms) } ?: continue
            if (abs(near.ms - r.ms) > maxGapMs) continue
            byBin.getOrPut(meshsurvey.core.toolkit.BearingSweep.binOf(near.trueDeg)) { ArrayList() } += r
        }
        return byBin.map { (b, rs) ->
            meshsurvey.core.toolkit.AntennaAim.Direction(meshsurvey.core.toolkit.BearingSweep.label(b), rs.size,
                NodeSignal.median(rs.mapNotNull { it.snr }), NodeSignal.median(rs.mapNotNull { it.rssi?.toDouble() }))
        }
    }

    /** "075=4.5/12" per filled bin, one per line, for keeping a pass in the settings store. */
    fun encode(bins: List<meshsurvey.core.toolkit.BearingSweep.Bin>): String =
        bins.filter { it.count > 0 }.joinToString("\n") { "${it.index}=${it.medianSnr ?: ""}/${it.count}" }

    fun decode(text: String?): List<meshsurvey.core.toolkit.BearingSweep.Bin>? {
        if (text.isNullOrBlank()) return null
        val m = text.lineSequence().mapNotNull { l ->
            val (k, v) = l.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
            val i = k.trim().toIntOrNull()?.takeIf { it in 0 until meshsurvey.core.toolkit.BearingSweep.BINS } ?: return@mapNotNull null
            val (snr, n) = v.split('/', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
            i to meshsurvey.core.toolkit.BearingSweep.Bin(i, snr.toDoubleOrNull(), n.toIntOrNull() ?: return@mapNotNull null)
        }.toMap()
        if (m.isEmpty()) return null
        return (0 until meshsurvey.core.toolkit.BearingSweep.BINS).map { m[it] ?: meshsurvey.core.toolkit.BearingSweep.Bin(it, null, 0) }
    }
}

/**
 * AR repeater placement (item 9): where a tap in the camera meets the terrain, and what a repeater there could see. All of it is
 * PREDICTED from terrain tiles (bare earth: no trees or buildings), and the sunlight is calculated geometry without cloud.
 */
object RepeaterPlacement {
    data class Spot(val lat: Double, val lon: Double, val bearingDeg: Double, val distanceM: Double, val groundM: Double?, val basis: Basis)

    /** Assumed antenna height at the known nodes, which don't report one. */
    const val NODE_ANTENNA_M = 2.0
    const val FREQ_MHZ = 915.0

    /**
     * The first point along the ray ([bearingDeg], [elevationDeg]) from an eye at [eyeAltM] where the terrain rises to the ray,
     * up to [maxM]. Null when the ray never meets the ground in range or there are no tiles on the way.
     */
    fun hit(ground: (Double, Double) -> Double?, lat: Double, lon: Double, eyeAltM: Double, bearingDeg: Double, elevationDeg: Double, maxM: Double): Spot? {
        var d = 15.0
        while (d <= maxM) {
            val (la, lo) = TerrainScan.destination(lat, lon, bearingDeg, d)
            val h = ground(la, lo) ?: return null
            if (TerrainScan.angleTo(eyeAltM, h, d) >= elevationDeg) return Spot(la, lo, bearingDeg, d, h, Basis.PREDICTED)
            d += max(10.0, d * 0.01)
        }
        return null
    }

    /** A spot on a bearing at a chosen distance when there is no terrain to find the ground: height unknown. */
    fun along(lat: Double, lon: Double, bearingDeg: Double, distanceM: Double): Spot {
        val (la, lo) = TerrainScan.destination(lat, lon, bearingDeg, distanceM)
        return Spot(la, lo, bearingDeg, distanceM, null, Basis.UNKNOWN)
    }

    /** Terrain line of sight between two points [hA]/[hB] metres above the ground there (status UNKNOWN without tiles). */
    fun sight(ground: (Double, Double) -> Double?, aLat: Double, aLon: Double, hA: Double, bLat: Double, bLon: Double, hB: Double): meshsurvey.core.plan.Clearance.Result {
        val la = LookAngle.of(aLat, aLon, null, bLat, bLon, null)
        val n = (la.distanceM / 60).roundToInt().coerceIn(2, 200)
        val profile = (0..n).map { i -> TerrainScan.destination(aLat, aLon, la.bearingDeg, la.distanceM * i / n).let { (y, x) -> ground(y, x) } }
        return meshsurvey.core.plan.Clearance.analyze(profile, la.distanceM.coerceAtLeast(1.0), FREQ_MHZ, hA, hB)
    }

    data class Sun(val clearMin: Int, val aboveHorizonMin: Int)

    data class Report(
        val spot: Spot, val mastM: Double,
        /** Line of sight from where you stand, or null without terrain. */
        val fromHere: meshsurvey.core.plan.Clearance.Status?,
        /** Known nodes it would have terrain line of sight to, of those checked (within [range]). */
        val seen: List<String>, val checked: Int, val rangeM: Double,
        /** Sun clear of the terrain horizon on the shortest and longest days of the year, or null without terrain. */
        val winter: Sun?, val summer: Sun?,
    )

    /**
     * Everything the placement readout says. [eyeAboveGroundM] is how high your eye stands above the terrain where you are.
     * [targets] are known positions (name to lat/lon); [year] picks the solstices; [lonForDay] sets local days by longitude.
     */
    fun report(ground: ((Double, Double) -> Double?)?, lat: Double, lon: Double, eyeAboveGroundM: Double, spot: Spot, mastM: Double,
               targets: List<Triple<String, Double, Double>>, year: Int, rangeM: Double = 30_000.0): Report {
        if (ground == null || spot.groundM == null) return Report(spot, mastM, null, emptyList(), 0, rangeM, null, null)
        val here = sight(ground, lat, lon, eyeAboveGroundM, spot.lat, spot.lon, mastM).status
        val near = targets.filter { LookAngle.of(spot.lat, spot.lon, null, it.second, it.third, null).distanceM in 50.0..rangeM }.take(60)
        val seen = near.filter { sight(ground, spot.lat, spot.lon, mastM, it.second, it.third, NODE_ANTENNA_M).status.let { s ->
            s == meshsurvey.core.plan.Clearance.Status.CLEAR || s == meshsurvey.core.plan.Clearance.Status.FRESNEL_INTRUSION } }.map { it.first }
        val sky = TerrainScan.scan(ground, spot.lat, spot.lon, spot.groundM + mastM, ArQuality.LOW.azStepDeg, ArQuality.LOW.rangeM).toSkyline(0)
        fun day(m: Int, d: Int): Sun {
            val start = epochDay(year, m, d) * 86_400_000L - (spot.lon / 15.0 * 3_600_000L).toLong()
            val e = SunArc.exposure(SunArc.day(start, start + 86_400_000L, spot.lat, spot.lon), sky)
            return Sun(e.clearMin, e.aboveHorizonMin)
        }
        val north = spot.lat >= 0
        return Report(spot, mastM, here, seen, near.size, rangeM, if (north) day(12, 21) else day(6, 21), if (north) day(6, 21) else day(12, 21))
    }

    /** Days since 1970-01-01 for a civil date (Howard Hinnant). */
    fun epochDay(y: Int, m: Int, d: Int): Long {
        val yy = if (m <= 2) y - 1 else y
        val era = (if (yy >= 0) yy else yy - 399) / 400
        val yoe = yy - era * 400
        val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097L + doe - 719_468L
    }

    /** "6 h 10 min". */
    fun hm(min: Int) = if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
}
