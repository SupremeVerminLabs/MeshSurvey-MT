package meshsurvey.core.observer

import meshsurvey.core.model.Observation
import kotlin.math.abs

/**
 * Observer and rover (Field Edition experiment): compare a fixed reference receiver's log (the "observer", for example a
 * Windows PC on a roof) with a moving receiver's session (the "rover"). Both are recorded logs; nothing live, nothing sent.
 *
 * Packets match within one protocol and compatible settings (channel, preset and frequency when both sides know them), by
 * sender and packet ID (MeshCore: the packet fingerprint the app stores as its ID), keeping only the first reception of each
 * on each side (duplicates are counted, not matched twice). The two clocks are calibrated from the matched packets
 * themselves (median offset), and a match must fall inside a bounded jitter after that correction.
 *
 * A packet the observer heard and the rover did not is a *candidate miss* only when, at that moment, the rover was
 * listening (inside its session), its link was healthy (it heard something within [Settings.healthGapMs]), and it had a
 * trustworthy position of its own from a reception close in time. Positions are never interpolated across gaps. Everything
 * else stays "seen at the observer only" with the reason it can't be judged.
 */
object ObserverRover {
    data class Settings(
        /** Largest clock difference believed (ms). */
        val maxOffsetMs: Long = 10 * 60_000L,
        /** Allowed spread after clock correction (ms). */
        val jitterMs: Long = 4_000L,
        /** Matched packets needed to trust the clock calibration. */
        val minPairsForOffset: Int = 5,
        /** The rover's link counts as healthy if it heard any packet within this time (ms). */
        val healthGapMs: Long = 60_000L,
        /** A rover position is used only from its own reception this close in time (ms)... */
        val fixWindowMs: Long = 15_000L,
        /** ...whose GPS position was at most this old (ms). */
        val maxFixAgeMs: Long = 10_000L,
        val maxAccuracyM: Double = 50.0,
    )

    enum class Unjudged(val label: String) {
        NOT_LISTENING("Rover was not recording then"),
        LINK_GAP("Rover heard nothing for a while (radio link may have dropped)"),
        NO_FIX("Rover had no fresh, accurate position then"),
        OTHER_SETTINGS("Rover was on different radio settings"),
        CLOCK("Clock offset not calibrated (too few shared packets)"),
    }

    data class Miss(val refRxMs: Long, val fromNode: Long, val packetId: Long, val lat: Double, val lon: Double,
                    /** How far the rover's position may be off in time from the packet, after clock correction (ms). */
                    val timeUncertaintyMs: Long, val refSnr: Double?)

    data class Match(val refRxMs: Long, val roverRxMs: Long, val fromNode: Long, val packetId: Long, val refSnr: Double?, val roverSnr: Double?,
                     val lat: Double?, val lon: Double?)

    data class Result(
        val protocol: String?,
        /** rover clock minus observer clock (ms), or null when not calibrated. */
        val offsetMs: Long?,
        val offsetSpreadMs: Long?,
        val offsetPairs: Int,
        val matched: List<Match>,
        val misses: List<Miss>,
        val unjudged: Map<Unjudged, Int>,
        val roverOnly: Int,
        val duplicatesIgnored: Int,
        val refTotal: Int,
        val roverTotal: Int,
    ) {
        /** Of the packets that could be judged, the share the rover also heard. */
        val heardShare: Double? get() = (matched.size + misses.size).takeIf { it > 0 }?.let { matched.size.toDouble() / it }
    }

    private data class Key(val protocol: String, val from: Long, val id: Long)
    private fun key(o: Observation) = Key(o.protocol, o.fromNode, o.packetId)

    private fun compatible(a: Observation, b: Observation): Boolean =
        a.protocol == b.protocol &&
            (a.channel == null || b.channel == null || a.channel == b.channel) &&
            (a.preset == null || b.preset == null || a.preset == b.preset) &&
            (a.frequencyMhz == null || b.frequencyMhz == null || abs(a.frequencyMhz - b.frequencyMhz) < 0.01)

    /** First reception per packet, and how many later copies were dropped. */
    private fun firstOnly(list: List<Observation>): Pair<Map<Key, Observation>, Int> {
        val m = LinkedHashMap<Key, Observation>(); var dup = 0
        for (o in list.filter { it.packetId != 0L }.sortedBy { it.rxMs }) if (m.putIfAbsent(key(o), o) != null) dup++
        return m to dup
    }

    /** Median offset (rover - observer) and its spread from the packets both heard, or null with fewer than the minimum. */
    private fun calibrate(ref: Map<Key, Observation>, rover: Map<Key, Observation>, s: Settings): Triple<Long?, Long?, Int> {
        val d = ref.mapNotNull { (k, r) -> rover[k]?.takeIf { compatible(r, it) }?.let { it.rxMs - r.rxMs } }
            .filter { abs(it) <= s.maxOffsetMs }.sorted()
        if (d.size < s.minPairsForOffset) return Triple(null, null, d.size)
        val med = d[d.size / 2]
        val dev = d.map { abs(it - med) }.sorted()
        return Triple(med, dev[dev.size / 2], d.size)
    }

    /**
     * [roverWindows] are the rover's recording periods (session start to end); without them the span of its own
     * receptions is used.
     */
    fun compare(reference: List<Observation>, rover: List<Observation>, roverWindows: List<LongRange> = emptyList(),
                s: Settings = Settings()): Result {
        val protocol = (reference.firstOrNull() ?: rover.firstOrNull())?.protocol
        val (ref, dupA) = firstOnly(reference.filter { it.protocol == protocol })
        val (rov, dupB) = firstOnly(rover.filter { it.protocol == protocol })
        val (offset, spread, pairs) = calibrate(ref, rov, s)
        val roverTimes = rov.values.map { it.rxMs }.sorted()
        val windows = roverWindows.ifEmpty { if (roverTimes.isEmpty()) emptyList() else listOf(roverTimes.first()..roverTimes.last()) }
        val fixes = rov.values.filter { it.lat != null && it.lon != null && (it.fixAgeMs ?: Long.MAX_VALUE) <= s.maxFixAgeMs &&
            (it.accuracyM ?: 0.0) <= s.maxAccuracyM }.sortedBy { it.rxMs }
        val settingsAt = rov.values.sortedBy { it.rxMs }

        fun nearest(sorted: List<Observation>, t: Long): Observation? {
            if (sorted.isEmpty()) return null
            var lo = 0; var hi = sorted.size - 1
            while (lo < hi) { val mid = (lo + hi) / 2; if (sorted[mid].rxMs < t) lo = mid + 1 else hi = mid }
            return listOfNotNull(sorted.getOrNull(lo - 1), sorted.getOrNull(lo)).minByOrNull { abs(it.rxMs - t) }
        }
        fun heardNear(t: Long): Boolean {
            val i = roverTimes.binarySearch(t).let { if (it < 0) -it - 1 else it }
            return listOfNotNull(roverTimes.getOrNull(i - 1), roverTimes.getOrNull(i)).any { abs(it - t) <= s.healthGapMs }
        }

        val matched = ArrayList<Match>(); val misses = ArrayList<Miss>()
        val unjudged = LinkedHashMap<Unjudged, Int>(); val usedRover = HashSet<Key>()
        fun skip(u: Unjudged) { unjudged[u] = (unjudged[u] ?: 0) + 1 }
        for ((k, r) in ref) {
            val o = rov[k]
            if (o != null && compatible(r, o) && (offset == null && abs(o.rxMs - r.rxMs) <= s.maxOffsetMs ||
                    offset != null && abs(o.rxMs - (r.rxMs + offset)) <= s.jitterMs + (spread ?: 0))) {
                usedRover += k
                matched += Match(r.rxMs, o.rxMs, k.from, k.id, r.snr, o.snr, o.lat, o.lon)
                continue
            }
            if (offset == null) { skip(Unjudged.CLOCK); continue }
            val t = r.rxMs + offset
            if (windows.none { t in it }) { skip(Unjudged.NOT_LISTENING); continue }
            if (!heardNear(t)) { skip(Unjudged.LINK_GAP); continue }
            val here = nearest(settingsAt, t)
            if (here != null && !compatible(r, here)) { skip(Unjudged.OTHER_SETTINGS); continue }
            val f = nearest(fixes, t)
            if (f == null || abs(f.rxMs - t) > s.fixWindowMs) { skip(Unjudged.NO_FIX); continue }
            misses += Miss(r.rxMs, k.from, k.id, f.lat!!, f.lon!!, abs(f.rxMs - t) + (spread ?: 0) + (f.fixAgeMs ?: 0), r.snr)
        }
        val roverOnly = rov.keys.count { it !in usedRover && it !in ref }
        return Result(protocol, offset, spread, pairs, matched, misses, unjudged, roverOnly, dupA + dupB, ref.size, rov.size)
    }

    /**
     * Made-up demo (screens and screenshots): an observer hearing four nodes for 40 minutes, and a rover driving out and
     * back with its clock 42 s ahead, losing packets far out and dropping its radio link for two minutes. Not real data.
     */
    fun demo(t0: Long): Triple<List<Observation>, List<Observation>, List<LongRange>> {
        fun ob(from: Long, id: Long, t: Long, lat: Double?, lon: Double?, snr: Double) = Observation(sessionId = "demo", receiverNode = 1, rxMs = t,
            nodeRxTime = null, lat = lat, lon = lon, accuracyM = lat?.let { 6.0 }, fixAgeMs = lat?.let { 800L }, rssi = (snr * 2 - 100).toInt(), snr = snr,
            packetId = id, fromNode = from, toNode = -1, channel = 0, portnum = 67, type = meshsurvey.core.model.PacketType.TELEMETRY,
            status = meshsurvey.core.model.RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = 0, relayByte = null, payloadLen = 20,
            preset = "LONG_FAST", region = "US", frequencyMhz = null, summary = null, source = meshsurvey.core.model.Source.SIMULATED)
        val ref = ArrayList<Observation>(); val rover = ArrayList<Observation>()
        val rnd = kotlin.random.Random(11)
        val senders = listOf(0x0d000001L, 0x0d000002L, 0x0d000003L, 0x0d000004L)
        for (i in 0 until 240) {
            val t = t0 + i * 10_000L
            val from = senders[i % 4]
            val leg = if (i < 120) i / 120.0 else (240 - i) / 120.0          // out and back
            val lat = 45.000 + leg * 0.09; val lon = -100.000 + leg * 0.05 + kotlin.math.sin(i / 9.0) * 0.004
            ref += ob(from, 5000L + i, t, null, null, 8.0 - rnd.nextDouble() * 4)
            val linkDown = i in 150..161
            val chance = 0.97 - leg * 0.75
            if (!linkDown && rnd.nextDouble() < chance) rover += ob(from, 5000L + i, t + 42_000L + rnd.nextLong(-700, 700), lat, lon, 6.0 - leg * 16)
            if (!linkDown && i % 7 == 3) rover += ob(0x0d0000f0L, 9000L + i, t + 42_000L + 3_000, lat, lon, -2.0)   // heard by the rover only
        }
        return Triple(ref, rover, listOf((t0 + 42_000L)..(t0 + 42_000L + 2_400_000L)))
    }
}
