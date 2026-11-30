package meshsurvey.core.abtest

import meshsurvey.core.map.Grid
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Adaptive ping scheduling (docs/ADAPTIVE_PINGS.md). Pure logic: no radio, no clock — the caller passes monotonic time.
 *
 * MOBILE: a ping as soon as the node moves into a ≈37 m square not yet tested this session (spaced by the moving interval,
 * which runs from the user's minimum when the channel is quiet to their maximum as it gets busier). While stationary or in a
 * tested square the interval starts at 30 s and grows ~50 % per ping, in rounded steps, up to a fixed 2-hour cap.
 * BEACON (a fixed node): a steady interval of at least 60 s, sessions of at most 1 hour.
 * Always: never faster than 15 s; no pings while the channel is over 25 % busy; the app's own test airtime ≤ 3 % of any
 * rolling 10 minutes; ≤ 240 pings in any rolling hour.
 */
enum class AdaptiveKind { MOBILE, BEACON }

object AdaptivePings {
    const val FLOOR_S = 15
    const val BEACON_MIN_S = 60
    const val BEACON_MAX_SESSION_S = 3600
    const val MOBILE_DEFAULT_SESSION_S = 2 * 3600
    const val MOBILE_MAX_SESSION_S = 8 * 3600
    const val DEFAULT_MIN_S = 15
    const val DEFAULT_MAX_S = 60
    const val MAX_USER_S = 600
    /** Stationary / tested-square back-off (seconds): ≈ +50 % per ping, rounded; the last value is a fixed cap. */
    val LADDER = intArrayOf(30, 45, 60, 90, 150, 240, 360, 600, 900, 1200, 1800, 2700, 3600, 5400, 7200)
    val CAP_S = LADDER.last()
    const val WINDOW_MS = 10 * 60_000L
    const val MAX_DUTY = 0.03
    const val MAX_PER_HOUR = 240
    const val BUSY_PAUSE_PCT = 25.0
    const val QUIET_PCT = 10.0
    /** Until the channel has been watched this long, the moving interval is at least 30 s. */
    const val LEARN_MS = 5 * 60_000L
    /** Moved more than this within [MOVE_WINDOW_MS] = moving (filters GPS jitter of a parked node). */
    const val MOVE_M = 25.0
    const val MOVE_WINDOW_MS = 30_000L

    /** Rounds a duration for display: "45 s", "1.5 min", "2 h". */
    fun label(s: Int): String = when {
        s < 60 -> "$s s"
        s < 3600 -> if (s % 60 == 0) "${s / 60} min" else "${s / 60}.${(s % 60) * 10 / 60} min"
        else -> if (s % 3600 == 0) "${s / 3600} h" else "${s / 3600}.${(s % 3600) * 10 / 3600} h"
    }
}

/** Share of time the channel carries packets this radio heard, from their estimated airtime (rolling 10 minutes). */
class ActivityMeter(private val windowMs: Long = AdaptivePings.WINDOW_MS) {
    private val heard = ArrayDeque<Pair<Long, Double>>()
    private var firstMs: Long? = null
    fun onHeard(nowMs: Long, airtimeMs: Double) { if (firstMs == null) firstMs = nowMs; heard.addLast(nowMs to airtimeMs); trim(nowMs) }
    fun start(nowMs: Long) { if (firstMs == null) firstMs = nowMs }
    private fun trim(now: Long) { while (heard.isNotEmpty() && now - heard.first().first > windowMs) heard.removeFirst() }
    /** Percent busy, or null before the meter has watched for a full window. */
    fun pct(nowMs: Long): Double? {
        val f = firstMs ?: return null
        if (nowMs - f < windowMs) return null
        trim(nowMs)
        return heard.sumOf { it.second } / windowMs * 100.0
    }
}

data class PingDecision(val send: Boolean, val waitS: Int, val reason: String, val newSquare: Boolean = false)

class AdaptiveScheduler(
    val kind: AdaptiveKind,
    minS: Int = AdaptivePings.DEFAULT_MIN_S,
    maxS: Int = AdaptivePings.DEFAULT_MAX_S,
    cellM: Double = 36.7,
    /** false = no 30 s → 2 h ramp when stationary: a steady interval (≥ 30 s) instead (Windows, user decision 2026-11-28). */
    val stationaryBackoff: Boolean = true,
    /**
     * This radio's recent pings (monotonic ms, airtime ms) from before this scheduler existed: earlier sessions of any mode
     * and, via the database, before an app restart. The rolling caps and minimum spacing count them, so stopping and
     * restarting a session does not reset the limits (RF-03).
     */
    history: List<Pair<Long, Double>> = emptyList(),
) {
    val minS: Int = when (kind) {
        AdaptiveKind.BEACON -> minS.coerceIn(AdaptivePings.BEACON_MIN_S, AdaptivePings.CAP_S)
        AdaptiveKind.MOBILE -> minS.coerceIn(AdaptivePings.FLOOR_S, AdaptivePings.MAX_USER_S)
    }
    val maxS: Int = maxS.coerceIn(this.minS, maxOf(this.minS, AdaptivePings.MAX_USER_S))
    private val grid = Grid(cellM)
    private val tested = HashSet<Long>()
    private var cell: Long? = null
    private var pendingNewSquare = false
    private var ladder = 0
    private val sends = ArrayDeque(history.sortedBy { it.first })
    private var lastSend: Long? = sends.lastOrNull()?.first
    private var startMs: Long? = null
    private val track = ArrayDeque<Triple<Long, Double, Double>>()
    var moving = false; private set
    val testedSquares get() = tested.size
    /** Interval used after the last ping while stationary / in a tested square (for display). */
    val stillIntervalS get() = AdaptivePings.LADDER[ladder]

    fun start(nowMs: Long) { if (startMs == null) startMs = nowMs }

    fun onPosition(nowMs: Long, lat: Double, lon: Double) {
        start(nowMs)
        track.addLast(Triple(nowMs, lat, lon))
        while (track.size > 1 && nowMs - track.first().first > AdaptivePings.MOVE_WINDOW_MS) track.removeFirst()
        val o = track.first()
        moving = distM(o.second, o.third, lat, lon) > AdaptivePings.MOVE_M
        val k = grid.key(lat, lon)
        if (k != cell) {
            val first = cell == null
            cell = k
            if (k !in tested && (moving || first)) { pendingNewSquare = true; ladder = 0 }
        }
    }

    /** Interval while moving through new squares, from channel activity (null = unknown). */
    fun movingIntervalS(nowMs: Long, activityPct: Double?): Int {
        val learned = startMs?.let { nowMs - it >= AdaptivePings.LEARN_MS } ?: false
        if (activityPct == null || !learned) return maxOf(minS, minOf(30, maxS))
        if (activityPct <= AdaptivePings.QUIET_PCT) return minS
        val t = ((activityPct - AdaptivePings.QUIET_PCT) / (AdaptivePings.BUSY_PAUSE_PCT - AdaptivePings.QUIET_PCT)).coerceIn(0.0, 1.0)
        return (minS + (maxS - minS) * t).toInt()
    }

    private fun trim(now: Long) { while (sends.isNotEmpty() && now - sends.first().first > 3600_000L) sends.removeFirst() }

    /** Seconds until the rolling caps allow one more ping costing [airtimeMs] (0 = allowed now). */
    private fun capWaitS(now: Long, airtimeMs: Double): Int {
        trim(now)
        var wait = 0L
        if (sends.size >= AdaptivePings.MAX_PER_HOUR) wait = maxOf(wait, sends.first().first + 3600_000L - now)
        val limit = AdaptivePings.MAX_DUTY * AdaptivePings.WINDOW_MS
        val inWindow = sends.filter { now - it.first < AdaptivePings.WINDOW_MS }
        var used = inWindow.sumOf { it.second }
        if (used + airtimeMs > limit) {
            for (s in inWindow) { used -= s.second; if (used + airtimeMs <= limit) { wait = maxOf(wait, s.first + AdaptivePings.WINDOW_MS - now); break } }
        }
        return ((wait + 999) / 1000).toInt()
    }

    fun decide(nowMs: Long, activityPct: Double?, airtimeMs: Double): PingDecision {
        start(nowMs)
        if (activityPct != null && activityPct > AdaptivePings.BUSY_PAUSE_PCT)
            return PingDecision(false, 30, "paused: channel ${activityPct.toInt()} % busy (limit ${AdaptivePings.BUSY_PAUSE_PCT.toInt()} %)")
        val since = lastSend?.let { ((nowMs - it) / 1000).toInt() }
        val (interval, why, fresh) = when {
            kind == AdaptiveKind.BEACON -> Triple(minS, "beacon every ${AdaptivePings.label(minS)}", false)
            pendingNewSquare -> Triple(movingIntervalS(nowMs, activityPct), "new square", true)
            !stationaryBackoff -> Triple(maxOf(30, movingIntervalS(nowMs, activityPct)), if (moving) "tested square" else "stationary, steady interval", false)
            else -> Triple(AdaptivePings.LADDER[ladder], if (moving) "tested square, backing off" else "stationary, backing off", false)
        }
        val gap = maxOf(interval, AdaptivePings.FLOOR_S)
        val spacingWait = if (since == null) 0 else (gap - since).coerceAtLeast(0)
        val capWait = capWaitS(nowMs, airtimeMs)
        val wait = maxOf(spacingWait, capWait)
        if (wait > 0) return PingDecision(false, wait, if (capWait > spacingWait) "airtime cap reached" else why, fresh)
        return PingDecision(true, gap, why, fresh)
    }

    /** Call after a ping was actually transmitted. */
    fun recordSend(nowMs: Long, airtimeMs: Double, decision: PingDecision) {
        lastSend = nowMs
        sends.addLast(nowMs to airtimeMs)
        cell?.let { tested += it }
        if (kind == AdaptiveKind.MOBILE) {
            if (decision.newSquare) { pendingNewSquare = false; ladder = 0 }
            else ladder = minOf(ladder + 1, AdaptivePings.LADDER.size - 1)
        }
    }

    private fun distM(a: Double, b: Double, c: Double, d: Double): Double {
        val y = (c - a) * 111_320.0
        val x = (d - b) * 111_320.0 * cos((a + c) / 2 * kotlin.math.PI / 180)
        return sqrt(x * x + y * y)
    }
}

/**
 * Restart of a beacon session by direct message ("restart 123456") — only from the node the beacon pings (its confirmed
 * peer), with the beacon's restart PIN, each packet at most once, at most [MAX_RESTARTS] times and within [WINDOW_MS] of the
 * session the operator started by hand.
 */
class BeaconRestart(val pin: Int, val peer: Long, val manualStartWallMs: Long) {
    companion object {
        const val MAX_RESTARTS = 6
        const val WINDOW_MS = 24 * 3600_000L
        private val RE = Regex("""^\s*restart\s+(\d{6})\s*$""", RegexOption.IGNORE_CASE)
    }
    private val seen = LinkedHashSet<Long>()
    var used = 0; private set

    /** Null = accepted; otherwise why it was ignored. */
    fun check(from: Long, packetId: Long, text: String, nowWallMs: Long): String? {
        val m = RE.find(text) ?: return "not a restart command"
        if (from != peer) return "restart ignored: not from the approved node"
        if (!seen.add(packetId)) return "restart ignored: repeated packet"
        while (seen.size > 64) seen.remove(seen.first())
        if (m.groupValues[1].toInt() != pin) return "restart ignored: wrong PIN"
        if (nowWallMs - manualStartWallMs > WINDOW_MS) return "restart ignored: more than 24 h since the beacon was started by hand"
        if (used >= MAX_RESTARTS) return "restart ignored: limit of $MAX_RESTARTS restarts reached"
        used++
        return null
    }
}

/**
 * Observer acknowledgement for stock senders: a direct text message to this radio is answered with its last 5 characters,
 * so the sender can match the reply to its ping. Only messages longer than 5 characters are answered (so two observers never
 * answer each other's acknowledgements); at least 30 s apart per sender and 15 s overall; at most 60 per hour.
 */
class ObserverAck {
    companion object {
        const val PER_SENDER_S = 30
        const val GLOBAL_S = 15
        const val MAX_PER_HOUR = 60
        fun ackText(text: String): String? = text.trim().takeIf { it.length > 5 }?.takeLast(5)
    }
    private val lastBySender = HashMap<Long, Long>()
    private val sent = ArrayDeque<Long>()

    /** The reply text, or null when this message must not be answered. */
    fun reply(from: Long, text: String, nowMs: Long): String? {
        val t = ackText(text) ?: return null
        while (sent.isNotEmpty() && nowMs - sent.first() > 3600_000L) sent.removeFirst()
        if (sent.size >= MAX_PER_HOUR) return null
        if (sent.isNotEmpty() && nowMs - sent.last() < GLOBAL_S * 1000L) return null
        lastBySender[from]?.let { if (nowMs - it < PER_SENDER_S * 1000L) return null }
        return t
    }
    fun recordSent(from: Long, nowMs: Long) { lastBySender[from] = nowMs; sent.addLast(nowMs) }
}
