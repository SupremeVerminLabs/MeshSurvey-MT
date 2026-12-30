package meshsurvey.core.map

import meshsurvey.core.abtest.Outcome
import meshsurvey.core.model.Observation
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.model.TxStatus
import kotlin.math.cos
import kotlin.math.floor

class Bounds(val lat0: Double, val lat1: Double, val lon0: Double, val lon1: Double) {
    val centerLat get() = (lat0 + lat1) / 2
    val centerLon get() = (lon0 + lon1) / 2
}

/** Square-ish metric grid: fixed latitude rows, longitude width corrected per row. */
class Grid(val sizeM: Double) {
    private val dLat = sizeM / 111_320.0
    private fun dLon(row: Int): Double {
        val c = (row + 0.5) * dLat
        return sizeM / (111_320.0 * cos(c * kotlin.math.PI / 180).coerceAtLeast(0.01))
    }
    fun key(lat: Double, lon: Double): Long {
        val row = floor(lat / dLat).toInt()
        val col = floor(lon / dLon(row)).toInt()
        return (row.toLong() shl 32) or (col.toLong() and 0xffffffffL)
    }
    fun bounds(key: Long): Bounds {
        val row = (key shr 32).toInt()
        val col = key.toInt()
        val lat0 = row * dLat
        val dl = dLon(row)
        return Bounds(lat0, lat0 + dLat, col * dl, col * dl + dl)
    }
}

/**
 * How a cell is shown. Absence of a cell = no data collected.
 * "Surveyed, nothing heard", "test confirmed not received" and "test not acknowledged (unknown)"
 * are all distinct from "no data" and from each other.
 */
/**
 * What a square's colour claims. Only a destination's own ACK or log is [TEST_REACHED_B]; a node answering a discovery or trace
 * is [SEND_ANSWERED]; hearing our send repeated (MeshCore echo, Meshtastic implicit ACK) is [SEND_REPEATED] and proves nothing
 * about delivery (toolkit M1).
 */
enum class CellClass { MEASURED, TEST_REACHED_B, SEND_ANSWERED, SEND_REPEATED, TEST_NOT_RECEIVED, TEST_NO_ACK, SURVEYED_NOTHING_HEARD }

class CellStats(val key: Long) {
    val snrs = ArrayList<Double>()
    val rssis = ArrayList<Int>()
    var observations = 0
    var direct = 0
    var trackReady = 0
    var testsSent = 0
    var testsReachedB = 0
    var testsNotReceived = 0
    var testsNoAck = 0
    var testsUnknown = 0
    /**
     * What this square's sends got (A/B tests and active probes), one count per kind of evidence (toolkit M1):
     * [txDelivered] the destination's own ACK, NAK or log; [txAnswered] a discovery, trace or traceroute reply;
     * [txRepeated] our send heard repeated (echo / implicit ACK), delivery unknown; [txNoReply] nothing came back,
     * delivery unknown (silence alone is not a dead zone); [txNotReceived] B was logging and has no record;
     * [txSendError] the radio refused or failed the send.
     */
    var txDelivered = 0
    var txAnswered = 0
    var txRepeated = 0
    var txNoReply = 0
    var txNotReceived = 0
    var txSendError = 0
    val txTotal get() = txDelivered + txAnswered + txRepeated + txNoReply + txNotReceived + txSendError
    var bestAccuracyM: Double? = null
    var worstAccuracyM: Double? = null
    /** Newest reception time in the square (toolkit map style "Age"); null when nothing was heard. */
    var newestMs: Long? = null
    /** Distinct transmitters heard on the air in the square (toolkit map style "Overlap"); unknown senders are not counted. */
    val heardFrom = HashSet<String>()

    val bestSnr get() = snrs.maxOrNull()
    val bestRssi get() = rssis.maxOrNull()
    val medianSnr get() = median(snrs)
    val medianRssi get() = median(rssis.map { it.toDouble() })

    val cls: CellClass get() = when {
        observations > 0 -> CellClass.MEASURED
        testsReachedB > 0 -> CellClass.TEST_REACHED_B
        txAnswered > 0 -> CellClass.SEND_ANSWERED
        txRepeated > 0 -> CellClass.SEND_REPEATED
        testsNotReceived > 0 -> CellClass.TEST_NOT_RECEIVED
        testsNoAck > 0 -> CellClass.TEST_NO_ACK
        else -> CellClass.SURVEYED_NOTHING_HEARD
    }

    internal fun acc(a: Double?) {
        if (a == null) return
        bestAccuracyM = minOf(bestAccuracyM ?: a, a)
        worstAccuracyM = maxOf(worstAccuracyM ?: a, a)
    }

    companion object {
        fun median(v: List<Double>): Double? = meshsurvey.core.analysis.Stats.median(v)
    }
}

object Coverage {
    /**
     * The receptions that make up one cell, newest first. Fed with the same loaded set [aggregate] counted, so the list in a cell's
     * detail view can never disagree with the figures the map showed for that cell (review GUI-05).
     */
    fun cellObservations(observations: List<Observation>, grid: Grid, key: Long): List<Observation> =
        observations.filter { o -> o.lat != null && o.lon != null && grid.key(o.lat!!, o.lon!!) == key }.sortedByDescending { it.rxMs }

    /**
     * Aggregates measured observations, radio-ready track points and test transmissions
     * (outcomes from [testOutcome], e.g. from a session comparison) into grid cells.
     */
    fun aggregate(
        grid: Grid,
        observations: List<Observation>,
        track: List<TrackPoint>,
        tests: List<TestTx>,
        testOutcome: (TestTx) -> Outcome? = { null },
    ): Map<Long, CellStats> {
        val cells = HashMap<Long, CellStats>()
        fun cell(lat: Double, lon: Double) = grid.key(lat, lon).let { k -> cells.getOrPut(k) { CellStats(k) } }
        for (o in observations) {
            val lat = o.lat ?: continue; val lon = o.lon ?: continue
            val c = cell(lat, lon)
            c.observations++
            o.snr?.let { c.snrs += it }
            o.rssi?.let { c.rssis += it }
            if (o.hopsAway == 0) c.direct++
            c.acc(o.accuracyM)
            c.newestMs = maxOf(c.newestMs ?: o.rxMs, o.rxMs)
            o.heardId?.let { c.heardFrom += it }
        }
        for (t in track) {
            if (!t.radioReady) continue
            cell(t.lat, t.lon).apply { trackReady++; acc(t.accuracyM) }
        }
        for (t in tests) {
            val lat = t.lat ?: continue; val lon = t.lon ?: continue
            val cls = classify(t, testOutcome(t))
            if (cls == TestClass.NOT_TRANSMITTED) continue
            val c = cell(lat, lon)
            c.testsSent++
            when (cls) {
                TestClass.REACHED_B -> { c.testsReachedB++; c.txDelivered++ }
                TestClass.CONFIRMED_NOT_RECEIVED -> { c.testsNotReceived++; c.txNotReceived++ }
                TestClass.NO_ACK -> { c.testsNoAck++; c.txNoReply++ }
                else -> c.testsUnknown++
            }
            c.acc(t.accuracyM)
        }
        return cells
    }

    /**
     * Adds active probes (TX pings, discovery, traces, traceroutes) to the squares' TX counts by what each one proves
     * ([probeEvidence]). Pending and position-less probes are left out. [protocol] ("meshcore"/"meshtastic") keeps only
     * that protocol's probes.
     */
    fun addProbes(cells: Map<Long, CellStats>, grid: Grid, probes: List<meshsurvey.core.probe.ProbeResult>, protocol: String? = null): Map<Long, CellStats> {
        val out = HashMap(cells)
        for (p in probes) {
            if (protocol != null && p.kind.protocol.tag != protocol) continue
            val lat = p.lat ?: continue; val lon = p.lon ?: continue
            val c = grid.key(lat, lon).let { k -> out.getOrPut(k) { CellStats(k) } }
            when (probeEvidence(p)) {
                SendEvidence.ANSWERED -> c.txAnswered++
                SendEvidence.REPEATED -> c.txRepeated++
                SendEvidence.NO_REPLY -> c.txNoReply++
                SendEvidence.SEND_ERROR -> c.txSendError++
                null -> continue
            }
            c.acc(p.accuracyM)
        }
        return out
    }

    /** What one finished probe proves; null while it is still pending. */
    enum class SendEvidence { ANSWERED, REPEATED, NO_REPLY, SEND_ERROR }

    /**
     * A MeshCore channel ping that was heard came back as a repeater's echo; a Meshtastic channel ping's implicit ACK means a
     * neighbour repeated it. Neither shows that a named node got it, so both are [SendEvidence.REPEATED]. Discovery, trace
     * and traceroute replies come from the node that answered: [SendEvidence.ANSWERED].
     */
    fun probeEvidence(p: meshsurvey.core.probe.ProbeResult): SendEvidence? = when (p.outcome) {
        meshsurvey.core.probe.ProbeOutcome.HEARD -> when (p.kind) {
            meshsurvey.core.probe.ProbeKind.MC_PING, meshsurvey.core.probe.ProbeKind.MT_CHANNEL -> SendEvidence.REPEATED
            else -> SendEvidence.ANSWERED
        }
        meshsurvey.core.probe.ProbeOutcome.NONE -> SendEvidence.NO_REPLY
        meshsurvey.core.probe.ProbeOutcome.FAILED -> SendEvidence.SEND_ERROR
        meshsurvey.core.probe.ProbeOutcome.PENDING -> null
    }

    /**
     * REACHED_B: destination ACK, NAK from B (its radio heard it), or B's log shows it (by any path, a repeater included).
     * CONFIRMED_NOT_RECEIVED: B was logging and has no record (requires B's imported log).
     * NO_ACK: A's radio gave up without an ACK — delivery unknown, not proven lost.
     */
    enum class TestClass { REACHED_B, CONFIRMED_NOT_RECEIVED, NO_ACK, UNKNOWN, NOT_TRANSMITTED }

    fun classify(t: TestTx, o: Outcome?): TestClass = when (o) {
        Outcome.RECEIVED_AT_B, Outcome.RELAYED_TO_B, Outcome.RECEIVED_PATH_UNKNOWN, Outcome.DELIVERED_ACK_ONLY, Outcome.ACK_BUT_NOT_LOGGED, Outcome.REJECTED_BY_B -> TestClass.REACHED_B
        Outcome.NOT_RECEIVED -> TestClass.CONFIRMED_NOT_RECEIVED
        Outcome.NO_ACK -> TestClass.NO_ACK
        Outcome.NOT_TRANSMITTED -> TestClass.NOT_TRANSMITTED
        Outcome.RELAY_ONLY, Outcome.UNKNOWN -> TestClass.UNKNOWN
        null -> when (t.status) {
            TxStatus.DELIVERED, TxStatus.REJECTED -> TestClass.REACHED_B
            TxStatus.NO_ACK -> TestClass.NO_ACK
            TxStatus.NOT_TRANSMITTED -> TestClass.NOT_TRANSMITTED
            else -> TestClass.UNKNOWN
        }
    }
}

/** Colour scales (ARGB). Thresholds are display choices, documented in the user guide. */
/**
 * Signal colours, strongest band first. [STANDARD] runs green to red. [COLOUR_SAFE] runs yellow to indigo and gets darker
 * band by band, so it still reads with red-green colour blindness and in greyscale. The bands and their meaning are the same.
 */
enum class SignalPalette { STANDARD, COLOUR_SAFE,
    /** Astra's survey interface (Standard and Bright sun themes): the same band edges as [STANDARD] in the pack's colours. */
    SURVEY }

object Scales {
    /** What the screens draw with: a setting kept on this device, set by the UI. */
    var palette = SignalPalette.STANDARD
    private val STANDARD = longArrayOf(0xFF1B9E4BL, 0xFF8BC34AL, 0xFFFFC107L, 0xFFFF7043L, 0xFFD32F2FL)
    internal val COLOUR_SAFE = longArrayOf(0xFFFDE725L, 0xFF7AD151L, 0xFF22A884L, 0xFF2A788EL, 0xFF414487L)
    internal val SURVEY = longArrayOf(0xFF9CEA79L, 0xFFC7ED75L, 0xFFFFD477L, 0xFFFE985FL, 0xFFEE7467L)
    private fun band(i: Int, p: SignalPalette) = when (p) { SignalPalette.COLOUR_SAFE -> COLOUR_SAFE; SignalPalette.SURVEY -> SURVEY; else -> STANDARD }[i]

    fun snr(v: Double, p: SignalPalette = palette): Long = band(when {
        v >= 5 -> 0
        v >= 0 -> 1
        v >= -7 -> 2
        v >= -12 -> 3
        else -> 4
    }, p)
    fun rssi(v: Int, p: SignalPalette = palette): Long = band(when {
        v >= -90 -> 0
        v >= -105 -> 1
        v >= -115 -> 2
        v >= -122 -> 3
        else -> 4
    }, p)
    const val NOTHING_HEARD = 0xFF757575L
    const val TEST_NOT_RECEIVED = 0xFF6A1B9AL
    const val TEST_NO_ACK = 0xFFE65100L
    const val TEST_OK = 0xFF1565C0L
    /** A node answered a discovery / trace / traceroute from this square. */
    const val SEND_ANSWERED = 0xFF00838FL
    /** Our send was heard repeated here (echo / implicit ACK); delivery unknown. */
    const val SEND_REPEATED = 0xFF80CBC4L
    const val TEST_UNKNOWN = 0xFFBDBDBDL
}
