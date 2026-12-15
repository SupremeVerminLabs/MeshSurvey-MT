package meshsurvey.core.probe

import meshsurvey.core.radio.MeshProtocol
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Field Edition "Active preview": what Active would do along a recorded trip or a planned route, worked out on this device
 * and sending nothing. It walks the trip second by second through the same rules as [ProbeController]'s Active step
 * (interval, listening window, minimum distance, smart pinging's ~300 m squares and recency window, flood then discovery or
 * traceroute, 2 h / 30 min idle / 1000 probe limits), so the preview shows the real decision boundary, not a guess.
 *
 * What it can't know is left as a stated assumption: the radio stays ready and allowed to send, each send goes through, and
 * whether a ping is heard (which, with smart pinging, makes its square count as covered for the rest of the trip).
 */
object ActivePreview {
    data class Settings(
        val protocol: MeshProtocol,
        val intervalS: Int,
        val minDistanceM: Int,
        val smartPinging: Boolean,
        val recentH: Int = (ProbeController.SMART_RECENT_MS / 3600_000).toInt(),
        /** Meshtastic: a traceroute target is set, so traceroutes alternate with channel pings. */
        val traceTarget: Boolean = false,
        /** Treat every flood ping sent in this preview as heard (its square then counts as covered). */
        val assumeHeard: Boolean = true,
    )

    /** One position with its time. A gap longer than [GAP_MS] between two points counts as no GPS fix. */
    data class Point(val ms: Long, val lat: Double, val lon: Double)

    enum class Type { SENT, SKIPPED, DEFERRED, NO_FIX, STOPPED }

    /** One decision, kept as its own event; a deferral or skip is never a failed ping. Repeats while unchanged are merged. */
    data class Event(val type: Type, val probe: ProbeKind?, val firstMs: Long, val lastMs: Long, val lat: Double?, val lon: Double?, val detail: String)

    data class Result(
        val events: List<Event>,
        val sent: Map<ProbeKind, Int>,
        /** Distinct moments a flood was due but held because its square was already covered. */
        val deferredTimes: Int,
        val skippedTimes: Int,
        val stopReason: String?,
        val durationMs: Long,
        val distanceM: Double,
        val airtimeMs: Double?,
        /** Squares (as in [square]) where a flood went out, and where one was held. */
        val sentSquares: Set<Pair<Long, Long>>,
        val deferredSquares: Set<Pair<Long, Long>>,
    ) {
        val total get() = sent.values.sum()
    }

    const val GAP_MS = 10_000L

    /** Same square as the live smart pinging (about [ProbeController.SQUARE_M] on a side). */
    fun square(lat: Double, lon: Double): Pair<Long, Long> {
        val dLat = ProbeController.SQUARE_M / 111_320.0
        val dLon = ProbeController.SQUARE_M / (111_320.0 * cos(lat * PI / 180).coerceAtLeast(0.01))
        return floor(lat / dLat).toLong() to floor(lon / dLon).toLong()
    }

    /** South-west and north-east corners of [sq], for drawing (longitude width taken at [atLat], as the live rule does). */
    fun squareBox(sq: Pair<Long, Long>, atLat: Double): DoubleArray {
        val dLat = ProbeController.SQUARE_M / 111_320.0
        val dLon = ProbeController.SQUARE_M / (111_320.0 * cos(atLat * PI / 180).coerceAtLeast(0.01))
        return doubleArrayOf(sq.first * dLat, sq.second * dLon, (sq.first + 1) * dLat, (sq.second + 1) * dLon)
    }

    /**
     * A planned route at a steady speed: [points] (lat, lon pairs) become timed points (at least one every 5 s), starting at
     * [startMs]. Pauses aren't modelled.
     */
    fun alongRoute(points: List<Pair<Double, Double>>, speedKmh: Double, startMs: Long): List<Point> {
        if (points.isEmpty() || speedKmh <= 0) return emptyList()
        val mps = speedKmh / 3.6
        val out = ArrayList<Point>()
        var t = startMs.toDouble()
        out += Point(startMs, points[0].first, points[0].second)
        for (i in 1 until points.size) {
            val a = points[i - 1]; val b = points[i]
            val segMs = dist(a.first, a.second, b.first, b.second) / mps * 1000
            // a point at least every 5 s, so a long straight stretch never reads as a GPS gap
            val n = kotlin.math.ceil(segMs / 5_000.0).toInt().coerceAtLeast(1)
            for (k in 1..n) {
                val f = k.toDouble() / n
                out += Point((t + segMs * f).toLong(), a.first + (b.first - a.first) * f, a.second + (b.second - a.second) * f)
            }
            t += segMs
        }
        return out
    }

    /**
     * Runs the preview. [covered] holds squares that already have a heard flood or discovery probe of this protocol inside the
     * recency window (what the live rule looks up). [airtimeMsPerProbe] (from the radio's preset) gives an airtime estimate.
     */
    fun run(s: Settings, track: List<Point>, covered: Set<Pair<Long, Long>>, airtimeMsPerProbe: Double? = null): Result {
        val events = ArrayList<Event>()
        val sent = LinkedHashMap<ProbeKind, Int>()
        val coveredNow = HashSet(covered)
        val sentSq = HashSet<Pair<Long, Long>>(); val heldSq = HashSet<Pair<Long, Long>>()
        var deferred = 0; var skipped = 0
        if (track.size < 1) return Result(events, sent, 0, 0, null, 0, 0.0, null, sentSq, heldSq)
        val mc = s.protocol == MeshProtocol.MESHCORE
        val start = track.first().ms; val end = track.last().ms
        var lastActive = Long.MIN_VALUE / 2
        var lastTrace = Long.MIN_VALUE / 2
        var listenUntil = Long.MIN_VALUE / 2
        var nextIsFlood = true
        var probes = 0
        val lastFixOf = HashMap<ProbeKind, Point>()
        var idleAnchor: Point? = null; var idleSince = start
        var stop: String? = null
        var lastDue = Long.MIN_VALUE
        var idx = 0
        var distance = 0.0
        fun log(type: Type, probe: ProbeKind?, t: Long, p: Point?, detail: String) {
            val last = events.lastOrNull()
            if (type != Type.SENT && last != null && last.type == type && last.detail == detail) events[events.size - 1] = last.copy(lastMs = t)
            else events += Event(type, probe, t, t, p?.lat, p?.lon, detail)
        }
        var t = start
        while (t <= end) {
            while (idx + 1 < track.size && track[idx + 1].ms <= t) {
                idx++; distance += dist(track[idx - 1].lat, track[idx - 1].lon, track[idx].lat, track[idx].lon)
            }
            val f = fixAt(track, idx, t)
            if (f != null) {
                val a = idleAnchor
                if (a == null || dist(a.lat, a.lon, f.lat, f.lon) > ProbeController.IDLE_RADIUS_M) { idleAnchor = f; idleSince = t }
            }
            stop = when {
                t - start > ProbeController.ACTIVE_MAX_MS -> "Active would end after 2 h"
                t - idleSince > ProbeController.ACTIVE_IDLE_MS -> "Active would stop: not moving for 30 min"
                probes >= ProbeController.ACTIVE_MAX_PROBES -> "Active would stop after ${ProbeController.ACTIVE_MAX_PROBES} probes"
                else -> null
            }
            if (stop != null) { log(Type.STOPPED, null, t, f, stop); break }
            val step = step@{
                if (listenUntil > t) return@step
                val wantTrace = !mc && s.traceTarget && t - lastTrace >= ProbeController.TRACEROUTE_GAP_MS
                val kind = when {
                    nextIsFlood -> if (mc) ProbeKind.MC_PING else ProbeKind.MT_CHANNEL
                    mc -> ProbeKind.MC_DISCOVER
                    wantTrace -> ProbeKind.MT_TRACEROUTE
                    else -> ProbeKind.MT_CHANNEL
                }
                val word = when (kind) { ProbeKind.MC_DISCOVER -> "disc"; ProbeKind.MT_TRACEROUTE -> "trace"; else -> "ping" }
                val wait = ProbeController.effectiveIntervalS(s.protocol, s.intervalS) * 1000L - (t - lastActive)
                if (wait > 0) return@step
                // first second this probe is due: count a hold only once per due moment
                val freshDue = lastDue != lastActive
                lastDue = lastActive
                if (f == null) { log(Type.NO_FIX, kind, t, null, "Waiting for a GPS fix"); return@step }
                val last = lastFixOf[kind]
                if (s.minDistanceM > 0 && last != null && dist(last.lat, last.lon, f.lat, f.lon) < s.minDistanceM) {
                    if (freshDue) skipped++
                    log(Type.SKIPPED, kind, t, f, "Skipped: moved less than ${s.minDistanceM} m since the last $word"); return@step
                }
                val sq = square(f.lat, f.lon)
                if (kind != ProbeKind.MT_TRACEROUTE && kind != ProbeKind.MC_DISCOVER && s.smartPinging && sq in coveredNow) {
                    if (freshDue) deferred++
                    heldSq += sq
                    log(Type.DEFERRED, kind, t, f, "Deferred: this square was heard in the last ${s.recentH} h"); return@step
                }
                sent[kind] = (sent[kind] ?: 0) + 1
                probes++
                lastFixOf[kind] = f
                if (kind == ProbeKind.MT_TRACEROUTE) lastTrace = t
                if (kind == ProbeKind.MC_PING || kind == ProbeKind.MC_DISCOVER || kind == ProbeKind.MT_CHANNEL) listenUntil = t + kind.timeoutMs
                if (kind == ProbeKind.MC_PING || kind == ProbeKind.MT_CHANNEL) {
                    sentSq += sq
                    if (s.assumeHeard) coveredNow += sq
                }
                if (kind == ProbeKind.MC_DISCOVER && s.assumeHeard) coveredNow += sq
                log(Type.SENT, kind, t, f, kind.label)
                lastActive = t
                nextIsFlood = !nextIsFlood
                if (!mc && !s.traceTarget) nextIsFlood = true
            }
            step()
            t += 1000
        }
        val total = sent.values.sum()
        return Result(events, sent, deferred, skipped, stop, (minOf(t, end) - start).coerceAtLeast(0), distance,
            airtimeMsPerProbe?.let { it * total }, sentSq, heldSq)
    }

    private fun fixAt(track: List<Point>, idx: Int, t: Long): Point? {
        val a = track[idx]
        if (idx + 1 >= track.size) return if (t - a.ms <= GAP_MS) a else null
        val b = track[idx + 1]
        if (b.ms - a.ms > GAP_MS && t - a.ms > GAP_MS) return null
        val k = if (b.ms == a.ms) 0.0 else ((t - a.ms).toDouble() / (b.ms - a.ms)).coerceIn(0.0, 1.0)
        return Point(t, a.lat + (b.lat - a.lat) * k, a.lon + (b.lon - a.lon) * k)
    }

    /** The same flat-earth distance as the live step. */
    internal fun dist(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val dLat = (bLat - aLat) * 111_320.0
        val dLon = (bLon - aLon) * 111_320.0 * cos((aLat + bLat) / 2 * PI / 180)
        return sqrt(dLat * dLat + dLon * dLon)
    }
}
