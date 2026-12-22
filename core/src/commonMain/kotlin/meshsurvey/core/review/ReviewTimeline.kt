package meshsurvey.core.review

import meshsurvey.core.analysis.PairCompare
import meshsurvey.core.model.ClockEvent
import meshsurvey.core.model.ClockEventKind
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.Observation
import meshsurvey.core.model.TrackPoint
import kotlin.math.roundToInt

/**
 * Follow one bad minute (Astra 07, PR 1): what every receiver logged, minute by minute, so one playhead can show on the map, the
 * receiver comparison and the network view whether a receiver lost its connection, both receivers dipped, or just one
 * struggled. Built only from what is already stored (receptions, logging windows, track, preset changes, clock events).
 *
 * Rules kept here:
 *  - Minutes are half-open bins [start, start + 60 s) on the wall clock.
 *  - Each observer (one receiver in one device's log, one protocol) is kept apart. Receptions are unique by sender + packet id
 *    within a minute; relayed copies and copies with no path information are counted apart from direct ones.
 *  - A minute an observer was not logging for is a gap, never a zero: its count is not compared.
 *  - Advice never infers a relay path from signal strength, a link from a map line, or a hardware fault from silence.
 */
object ReviewTimeline {
    const val BIN_MS = 60_000L
    /** A window this short of the full minute still counts as the whole minute (windows are written every 30 s). */
    const val FULL_TOLERANCE_MS = 1_000L
    /** Fewer full minutes than this for an observer: no usual level, so no minute is called unusual. */
    const val MIN_BASELINE_MINUTES = 5
    /** Under this share of the usual count is a dip. */
    const val DIP_SHARE = 0.5
    /** Position older than this at the end of a minute is mentioned. */
    const val STALE_GPS_MS = 30_000L
    /** Longest range built in one go (a day at one-minute bins). */
    const val MAX_MINUTES = 24 * 60

    /** One receiver in one device's log, one protocol. [key] is stable across sessions and reconnects of the same radio. */
    data class Observer(val key: String, val label: String, val receiverNode: Long?, val originDevice: String?, val protocol: String?) {
        val imported: Boolean get() = !originDevice.isNullOrEmpty()
    }

    /** What one observer logged in one minute (from [activity] or the store's aggregate). */
    data class Activity(
        val observer: String, val minuteStartMs: Long, val unique: Int, val direct: Int, val relayed: Int,
        val lastMs: Long, val bestSnr: Double?,
    ) {
        val pathUnknown: Int get() = (unique - direct - relayed).coerceAtLeast(0)
    }

    enum class Coverage(val label: String) { FULL("whole minute"), PARTIAL("part of the minute"), NONE("not logging") }

    data class ObserverMinute(
        val observer: Observer,
        val unique: Int, val direct: Int, val relayed: Int,
        /** Milliseconds of the minute this observer's logging window covered. */
        val loggedMs: Long,
        val coverage: Coverage,
        /** Newest reception at or before the end of this minute, within the range built. */
        val lastEventMs: Long?,
        val bestSnr: Double?,
    ) {
        /** The count, or null when the observer was not logging the whole minute (a gap, never a zero). */
        val comparable: Int? get() = if (coverage == Coverage.FULL) unique else null
        val pathUnknown: Int get() = (unique - direct - relayed).coerceAtLeast(0)
    }

    /** Something logged in a minute that changes what can be compared across it, such as a test preset change. */
    data class Change(val ms: Long, val text: String)

    data class Minute(
        val startMs: Long,
        val observers: List<ObserverMinute>,
        val trackPoints: Int,
        /** Age of the newest position at the end of the minute; null when there was none before then. */
        val gpsAgeMs: Long?,
        val bestAccuracyM: Double?,
        val changes: List<Change>,
        val clockEvents: List<ClockEvent>,
    ) {
        val endMs: Long get() = startMs + BIN_MS
        val total: Int get() = observers.sumOf { it.unique }
        val anyGap: Boolean get() = observers.any { it.coverage != Coverage.FULL }
    }

    fun binStart(ms: Long): Long = ms.floorDiv(BIN_MS) * BIN_MS

    /** Stable key for a receiver: device, node number and protocol; MeshCore radios without a node number share "?" per device. */
    fun observerKey(originDevice: String?, receiverNode: Long?, protocol: String?): String =
        "${originDevice.orEmpty()}|${receiverNode?.toString() ?: "?"}|${protocol ?: "meshtastic"}"

    fun observerKey(o: Observation): String = observerKey(o.originDevice, o.receiverNode, o.protocol)

    /** Per observer and minute: unique receptions by sender + packet id, split by path. For lists already in memory and tests. */
    fun activity(observations: List<Observation>): List<Activity> {
        val groups = observations.groupBy { observerKey(it) to binStart(it.rxMs) }
        return groups.map { (k, rows) ->
            // one per sender + packet id; direct when any copy was direct, relayed when none was direct and one was relayed
            val paths = rows.groupBy { it.fromNode to it.packetId }.values.map { copies -> copies.map { PairCompare.path(it) }.toSet() }
            val direct = paths.count { PairCompare.CopyPath.DIRECT in it }
            val relayed = paths.count { PairCompare.CopyPath.DIRECT !in it && PairCompare.CopyPath.RELAYED in it }
            Activity(k.first, k.second, paths.size, direct, relayed, rows.maxOf { it.rxMs }, rows.mapNotNull { it.snr }.maxOrNull())
        }.sortedWith(compareBy({ it.minuteStartMs }, { it.observer }))
    }

    /** Logging windows of one observer as half-open [start, end) ranges. */
    fun windowsFor(o: Observer, windows: List<LoggingWindow>): List<Pair<Long, Long>> =
        windows.filter { w -> w.originDevice.orEmpty() == o.originDevice.orEmpty() && (w.receiverNode == null || w.receiverNode == o.receiverNode) }
            .map { it.startMs to it.endMs }

    private fun covered(ranges: List<Pair<Long, Long>>, s: Long, e: Long): Long {
        // merge so overlapping windows (an open one and its last saved copy) count once
        var total = 0L; var curS = Long.MIN_VALUE; var curE = Long.MIN_VALUE
        for ((a, b) in ranges.map { maxOf(it.first, s) to minOf(it.second, e) }.filter { it.second > it.first }.sortedBy { it.first }) {
            if (a > curE) { if (curE > curS) total += curE - curS; curS = a; curE = b } else curE = maxOf(curE, b)
        }
        if (curE > curS) total += curE - curS
        return total
    }

    /**
     * The minutes of [fromMs, toMs) (at most [MAX_MINUTES]; the newest are kept). [windows] maps an observer key to its logging
     * windows. [changes] and [clock] are placed in the minute they happened in.
     */
    fun build(
        fromMs: Long, toMs: Long, observers: List<Observer>, activity: List<Activity>,
        windows: Map<String, List<Pair<Long, Long>>>, track: List<TrackPoint>,
        changes: List<Change> = emptyList(), clock: List<ClockEvent> = emptyList(),
    ): List<Minute> {
        if (toMs <= fromMs) return emptyList()
        val first = maxOf(binStart(fromMs), binStart(toMs - 1) - (MAX_MINUTES - 1) * BIN_MS)
        val byKey = activity.groupBy { it.observer }.mapValues { (_, l) -> l.associateBy { it.minuteStartMs } }
        val trackSorted = track.sortedBy { it.ms }
        val last = HashMap<String, Long>()
        val out = ArrayList<Minute>()
        var ti = 0
        var lastFixMs: Long? = null
        var s = first
        while (s < toMs) {
            val e = s + BIN_MS
            val rows = observers.map { o ->
                val a = byKey[o.key]?.get(s)
                a?.let { last[o.key] = maxOf(last[o.key] ?: Long.MIN_VALUE, it.lastMs) }
                val logged = covered(windows[o.key].orEmpty(), s, e)
                val cov = when { logged >= BIN_MS - FULL_TOLERANCE_MS -> Coverage.FULL; logged > 0 || (a?.unique ?: 0) > 0 -> Coverage.PARTIAL; else -> Coverage.NONE }
                ObserverMinute(o, a?.unique ?: 0, a?.direct ?: 0, a?.relayed ?: 0, logged, cov, last[o.key], a?.bestSnr)
            }
            var points = 0; var best: Double? = null
            while (ti < trackSorted.size && trackSorted[ti].ms < e) {
                val p = trackSorted[ti]
                if (p.ms >= s) { points++; p.accuracyM?.let { acc -> best = minOf(best ?: acc, acc) } }
                lastFixMs = p.ms; ti++
            }
            out += Minute(s, rows, points, lastFixMs?.let { e - it }, best,
                changes.filter { it.ms >= s && it.ms < e }, clock.filter { it.wallMs >= s && it.wallMs < e })
            s = e
        }
        return out
    }

    // ------------------------------------------------------------------ advice

    enum class Kind { RECEIVER_GAP, BOTH_DIPPED, ONE_DIPPED, USUAL, NOT_ENOUGH_HISTORY, NOTHING_LOGGED }

    /** "What should I check?": plain English first ([headline] and [lines]); the evidence and confidence come on demand. */
    data class Advice(val kind: Kind, val headline: String, val lines: List<String>, val confidence: String, val checks: List<String>)

    /** One observer's usual count: the median over the full minutes of [all] other than [skip]; null below [MIN_BASELINE_MINUTES]. */
    fun usual(key: String, all: List<Minute>, skip: Long? = null): Pair<Double, Int>? {
        val counts = all.filter { it.startMs != skip }.mapNotNull { m -> m.observers.firstOrNull { it.observer.key == key }?.comparable }.sorted()
        if (counts.size < MIN_BASELINE_MINUTES) return null
        val mid = counts.size / 2
        val median = if (counts.size % 2 == 1) counts[mid].toDouble() else (counts[mid - 1] + counts[mid]) / 2.0
        return median to counts.size
    }

    private fun secs(ms: Long) = ((ms + 500) / 1000).toInt()

    fun advise(m: Minute, all: List<Minute>): Advice {
        val lines = ArrayList<String>(); val checks = ArrayList<String>()
        val gaps = m.observers.filter { it.coverage != Coverage.FULL }
        val full = m.observers.filter { it.coverage == Coverage.FULL }
        val usuals = full.associate { it.observer.key to usual(it.observer.key, all, m.startMs) }
        val dips = full.filter { o -> usuals[o.observer.key]?.let { (u, _) -> u >= 2.0 && o.unique < DIP_SHARE * u } == true }
        val kind = when {
            m.observers.isEmpty() || (gaps.size == m.observers.size && m.total == 0) -> Kind.NOTHING_LOGGED
            gaps.isNotEmpty() -> Kind.RECEIVER_GAP
            usuals.values.any { it == null } -> Kind.NOT_ENOUGH_HISTORY
            dips.isNotEmpty() && dips.size == full.size && full.size > 1 -> Kind.BOTH_DIPPED
            dips.isNotEmpty() -> Kind.ONE_DIPPED
            else -> Kind.USUAL
        }
        fun usualText(o: ObserverMinute) = usuals[o.observer.key]?.let { (u, _) -> "about ${u.roundToInt()}" } ?: "no usual level yet"
        val headline = when (kind) {
            Kind.NOTHING_LOGGED -> "No receiver was logging in this minute."
            Kind.RECEIVER_GAP -> gaps.joinToString(" and ") { it.observer.label } + (if (gaps.size == 1) " was" else " were") + " not logging for all of this minute."
            Kind.NOT_ENOUGH_HISTORY -> "There isn't enough history yet to call this minute unusual."
            Kind.BOTH_DIPPED -> "Every receiver heard less than usual in this minute."
            Kind.ONE_DIPPED -> dips.joinToString(" and ") { it.observer.label } + " heard less than usual" + (if (full.size == 1) " in this minute." else " while the others didn't.")
            Kind.USUAL -> "Every receiver heard about its usual amount."
        }
        when (kind) {
            Kind.NOTHING_LOGGED -> lines += "Nothing here is evidence about coverage: the record has a hole."
            Kind.RECEIVER_GAP -> {
                gaps.forEach { g ->
                    lines += "${g.observer.label} logged ${secs(g.loggedMs)} of 60 seconds. Fewer packets in that time is a hole in the record, not weak signal."
                }
                full.forEach { f -> lines += "${f.observer.label} logged the whole minute and heard ${f.unique} (${usualText(f)})." }
                checks += "Check the connection to ${gaps.joinToString(" and ") { it.observer.label }} (cable, Bluetooth, phone sleeping)."
            }
            Kind.BOTH_DIPPED -> {
                full.forEach { f -> lines += "${f.observer.label} heard ${f.unique} (${usualText(f)})." }
                lines += "When every receiver drops together, the place or the senders are more likely than one radio."
                checks += "Look at where you were on the map and whether the usual senders were on the air."
            }
            Kind.ONE_DIPPED -> {
                full.forEach { f -> lines += "${f.observer.label} heard ${f.unique} (${usualText(f)})." }
                if (full.size == 1) lines += "With one receiver there is nothing to compare against, so the place can't be ruled out."
                checks += "Check ${dips.joinToString(" and ") { it.observer.label }}: antenna, cable and where it sits. One quiet minute is not proof of a fault."
            }
            Kind.USUAL, Kind.NOT_ENOUGH_HISTORY -> full.forEach { f -> lines += "${f.observer.label} heard ${f.unique} (${usualText(f)})." }
        }
        full.filter { it.unique == 0 }.forEach {
            lines += "${it.observer.label} heard nothing while connected. Silence alone doesn't show whether the senders were quiet or the radio missed them."
        }
        val protocols = m.observers.mapNotNull { it.observer.protocol }.toSet()
        if (protocols.size > 1) lines += "These receivers use different protocols (${protocols.sorted().joinToString(", ")}), so their counts are shown side by side but never compared as one."
        m.changes.forEach { lines += "Logged in this minute: ${it.text}. Minutes before and after it don't compare." }
        if (m.clockEvents.isNotEmpty()) lines += "The device clock " + (if (m.clockEvents.any { it.kind == ClockEventKind.CLOCK_JUMP }) "jumped" else "paused") +
            " in this minute, so times here may not line up between receivers."
        val gpsAge = m.gpsAgeMs
        if (gpsAge == null) lines += "No position was recorded by then, so this minute has no place on the map."
        else if (gpsAge > STALE_GPS_MS) lines += "The position was ${secs(gpsAge)} s old at the end of this minute, so its map squares may be off."
        val baseline = usuals.values.filterNotNull().minOfOrNull { it.second } ?: 0
        val confidence = when {
            kind == Kind.NOTHING_LOGGED || kind == Kind.NOT_ENOUGH_HISTORY -> "None"
            gaps.isNotEmpty() || m.clockEvents.isNotEmpty() || baseline < 15 -> "Low"
            baseline < 30 || (gpsAge ?: Long.MAX_VALUE) > STALE_GPS_MS -> "Medium"
            else -> "High"
        }
        return Advice(kind, headline, lines, confidence, checks)
    }

    // ------------------------------------------------------------------ evidence

    /** One row of the evidence drawer: who logged what in the selected minute, and why it is left out of a comparison. */
    data class Evidence(
        val observer: String, val source: String, val lastEvent: Long?, val window: String,
        val samples: String, val excluded: String?,
    )

    fun evidence(m: Minute): List<Evidence> = m.observers.map { o ->
        val source = (o.observer.protocol?.replaceFirstChar { it.uppercase() } ?: "Meshtastic") +
            if (o.observer.imported) ", imported log" else ", this device"
        val excluded = when {
            o.coverage == Coverage.NONE -> "Not logging this minute (a gap, not a zero)"
            o.coverage == Coverage.PARTIAL -> "Logged ${secs(o.loggedMs)} of 60 s, so its count is not compared"
            m.changes.isNotEmpty() -> "A configuration change was logged in this minute"
            m.clockEvents.isNotEmpty() -> "The device clock jumped or paused in this minute"
            else -> null
        }
        Evidence(o.observer.label, source, o.lastEventMs, "${secs(o.loggedMs)} of 60 s (${o.coverage.label})",
            "${o.unique} unique: ${o.direct} direct, ${o.relayed} relayed, ${o.pathUnknown} path unknown", excluded)
    }

    // ------------------------------------------------------------------ known sends (delivery)

    /** Whether two receivers can share a delivery denominator: only within one protocol (a missing tag means Meshtastic). */
    fun sameProtocol(a: Observer, b: Observer): Boolean = (a.protocol ?: "meshtastic") == (b.protocol ?: "meshtastic")

    /** One known send from the sender's own log: when it went out and its packet id. */
    data class Send(val ms: Long, val packetId: Long)

    /**
     * Matched windows for [PairReview.compare] from a sender's own log: per minute, the known sends and how many of them each
     * receiver logged. A receiver that was not logging the whole minute is a gap (null). Only for sends the sender's log names;
     * passive receptions have no denominator and get the activity view instead. Receivers of different protocols can never
     * hear the same send, so they never share a denominator: the result is empty.
     */
    fun knownSendWindows(series: String, sends: List<Send>, a: Observer, b: Observer, heardA: Set<Long>, heardB: Set<Long>,
                         fullA: (Long) -> Boolean, fullB: (Long) -> Boolean): List<PairReview.Window> =
        if (!sameProtocol(a, b)) emptyList() else sends.distinctBy { it.packetId }.groupBy { binStart(it.ms) }.toSortedMap().map { (minute, s) ->
            val ids = s.map { it.packetId }
            PairReview.Window(series, minute / BIN_MS, ids.size,
                if (fullA(minute)) ids.count { it in heardA } else null,
                if (fullB(minute)) ids.count { it in heardB } else null)
        }
}
