package meshsurvey.core.abtest

import meshsurvey.core.analysis.PairCompare
import meshsurvey.core.model.DeliveryMode
import meshsurvey.core.model.Fix
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.Participation
import meshsurvey.core.model.Source
import meshsurvey.core.model.TestMode
import meshsurvey.core.model.TestRole
import meshsurvey.core.model.TestRx
import meshsurvey.core.model.TestSession
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TxStatus
import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.Port
import meshsurvey.core.radio.FrequencyCalc
import meshsurvey.core.radio.LoraParams
import meshsurvey.core.radio.Presets
import meshsurvey.core.radio.RadioClient
import meshsurvey.core.radio.RadioState
import meshsurvey.core.radio.ReceivedPacket
import meshsurvey.core.radio.TestBudget
import meshsurvey.core.store.SqlStore
import meshsurvey.core.util.Clock
import meshsurvey.core.util.hexToBytes
import meshsurvey.core.util.newId
import meshsurvey.core.util.toHex

/**
 * Test payload carried in a direct message on PRIVATE_APP (port 256), 18 bytes:
 *   "MST" | version(1) | session id (8) | seq (u16 BE) | sender unix time s (u32 BE)
 * Stock apps ignore this port, so tests don't show up as chat messages on Device B.
 */
/**
 * v2 (22 bytes) appends B's 6-digit participation code (u32 BE). v1 (18 bytes, no code) is still decoded
 * but never accepted by a reference session.
 * v3 (30 bytes) = v2 (code 0 when none) + the sender's position as signed 32-bit 1e-7 degrees (lat, lon), already
 * coarsened to the centre of its community square ([PingPosition]); sent only when the sender allows it.
 * Forward compatible from this version on: any version ≥ 2 of at least 22 bytes is decoded and unknown extra bytes are
 * ignored. Builds before v3 accept only exactly 18 or 22 bytes, so they ignore v3 tests: update both devices.
 */
data class TestPayload(val sessionId: String, val seq: Int, val senderTimeS: Long, val refCode: Int? = null,
                       val senderLat: Double? = null, val senderLon: Double? = null) {
    companion object {
        private val MAGIC = byteArrayOf('M'.code.toByte(), 'S'.code.toByte(), 'T'.code.toByte())
        const val SIZE = 18
        const val SIZE_V2 = 22
        const val SIZE_V3 = 30
        /** Larger payloads are not ours (or are malformed). */
        const val MAX_SIZE = 64

        fun decode(b: ByteArray?): TestPayload? {
            if (b == null || b.size < SIZE || b.size > MAX_SIZE) return null
            if (b[0] != MAGIC[0] || b[1] != MAGIC[1] || b[2] != MAGIC[2]) return null
            val ver = b[3].toInt() and 0xff
            if (!((ver == 1 && b.size == SIZE) || (ver >= 2 && b.size >= SIZE_V2))) return null
            val sid = b.copyOfRange(4, 12).toHex()
            val seq = ((b[12].toInt() and 0xff) shl 8) or (b[13].toInt() and 0xff)
            fun u32(o: Int): Long { var t = 0L; for (i in o until o + 4) t = (t shl 8) or (b[i].toLong() and 0xff); return t }
            val code = if (ver >= 2) u32(18).toInt().takeIf { ver == 2 || it != 0 } else null
            var lat: Double? = null; var lon: Double? = null
            if (ver >= 3 && b.size >= SIZE_V3) {
                val la = u32(22).toInt() / 1e7; val lo = u32(26).toInt() / 1e7
                if (la in -90.0..90.0 && lo in -180.0..180.0 && !(la == 0.0 && lo == 0.0)) { lat = la; lon = lo }
            }
            return TestPayload(sid, seq, u32(14), code, lat, lon)
        }
    }

    fun encode(): ByteArray {
        val sid = sessionId.hexToBytes() ?: error("session id must be 16 hex chars")
        require(sid.size == 8 && seq in 0..0xffff)
        fun u32(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
        val pos = if (senderLat != null && senderLon != null) senderLat to senderLon else null
        val ver = when { pos != null -> 3; refCode != null -> 2; else -> 1 }
        val head = MAGIC + byteArrayOf(ver.toByte()) + sid + byteArrayOf((seq shr 8).toByte(), seq.toByte()) + u32(senderTimeS and 0xffffffffL)
        return when (ver) {
            1 -> head
            2 -> head + u32(refCode!!.toLong() and 0xffffffffL)
            else -> head + u32((refCode ?: 0).toLong() and 0xffffffffL) +
                u32(kotlin.math.round(pos!!.first * 1e7).toLong() and 0xffffffffL) + u32(kotlin.math.round(pos.second * 1e7).toLong() and 0xffffffffL)
        }
    }
}

/**
 * The sender position carried in v3 test pings: the centre of the sender's community square (about 37 m, the same grid
 * the community map uses), never the real point. Nothing is sent when the fix is not accurate to [MAX_ACCURACY_M],
 * when the point or the square's centre is inside a privacy zone, or when the zones could not be read (null).
 */
object PingPosition {
    const val MAX_ACCURACY_M = 100.0
    fun coarse(f: Fix?, zones: List<meshsurvey.core.community.PrivacyZone>?): Pair<Double, Double>? {
        f ?: return null
        zones ?: return null
        if ((f.accuracyM ?: Double.MAX_VALUE) > MAX_ACCURACY_M) return null
        fun inZone(la: Double, lo: Double) = zones.any { z -> meshsurvey.core.util.Geo.distanceM(la, lo, z.lat, z.lon) <= z.radiusM }
        if (inZone(f.lat, f.lon)) return null
        val g = meshsurvey.core.map.Grid(meshsurvey.core.community.Community.CELL_M)
        val b = g.bounds(g.key(f.lat, f.lon))
        if (inZone(b.centerLat, b.centerLon)) return null
        return b.centerLat to b.centerLon
    }
}

/** Fixed limits (spec: 30 s absolute minimum, finite sessions). Airtime limits come from [TestBudget]. */
data class AbConfig(
    val defaultIntervalS: Int = 60,
    val minIntervalS: Int = TestBudget.ABSOLUTE_MIN_INTERVAL_S,
    val defaultDurationS: Int = 300,
    val maxDurationS: Int = 1800,
    /** After this, a test with no destination ACK becomes UNKNOWN (or keeps RELAY_OBSERVED / NO_ACK). */
    val ackTimeoutS: Int = 90,
)

data class AbState(
    val role: TestRole = TestRole.A_SURVEY,
    val peer: Long? = null,
    /** How B's participation is established; null = not established, nothing can be sent. */
    val participation: Participation? = null,
    /** B's participation code (CODE mode). */
    val refCode: Int? = null,
    val mode: DeliveryMode = DeliveryMode.ACKED,
    /** Hop limit for ACKED tests; null = the radio's configured hop limit. DIRECT_ONLY always uses 0. */
    val hopLimit: Int? = null,
    val session: TestSession? = null,
    val autoRunning: Boolean = false,
    val effectiveIntervalS: Int? = null,
    val nextSendInS: Int? = null,
    val remainingS: Int? = null,
    val cooldownRemainingS: Int = 0,
    val sent: Int = 0,
    val delivered: Int = 0,
    val relayObserved: Int = 0,
    val rejected: Int = 0,
    val noAck: Int = 0,
    val notTransmitted: Int = 0,
    val unknown: Int = 0,
    val message: String? = null,
    val lateAcks: Int = 0,
    /** Adaptive pings running (null = fixed interval or not running). */
    val adaptive: AdaptiveKind? = null,
    /** Why the next ping is when it is ("new square", "stationary, backing off", "paused: channel busy" …). */
    val adaptiveNote: String? = null,
    val testedSquares: Int = 0,
    /** Beacon restart PIN (a "restart <PIN>" DM from the pinged node restarts a finished beacon session). */
    val restartPin: Int? = null,
    val restartsLeft: Int? = null,
) {
    val peerConfirmed: Boolean get() = peer != null && participation != null
}

/** Firmware routing-report classification (see docs/FIRMWARE_VERIFICATION.md). */
object RoutingOutcome {
    /** Errors the sending radio raises itself before/instead of transmitting. */
    val LOCAL_REFUSALS = setOf(4 /*NO_INTERFACE*/, 6 /*NO_CHANNEL*/, 7 /*TOO_LARGE*/, 9 /*DUTY_CYCLE_LIMIT*/,
        32 /*BAD_REQUEST*/, 34 /*PKI_FAILED*/, 38 /*RATE_LIMIT_EXCEEDED*/, 39 /*PKI_SEND_FAIL_PUBLIC_KEY*/)

    /** Routing.Error 39: firmware 2.7 refuses a direct message to a node whose public key it has not learned yet. */
    const val NO_PUBLIC_KEY = 39

    /** Plain-language reason for a refusal the user can act on, or null. Seen on hardware: bench B5, 2026-11-29. */
    fun refusalNote(errorReason: Int): String? = when (errorReason) {
        NO_PUBLIC_KEY -> "Not sent: your radio does not know the target's public key yet (it has never heard the target's node info). " +
            "Put both radios on the same preset and channel and wait until the target appears in the node list, then try again."
        else -> null
    }

    fun classify(reportFrom: Long, destination: Long, errorReason: Int): TxStatus = when {
        reportFrom == destination && errorReason == 0 -> TxStatus.DELIVERED
        reportFrom == destination -> TxStatus.REJECTED
        errorReason == 0 -> TxStatus.RELAY_OBSERVED
        errorReason in LOCAL_REFUSALS -> TxStatus.NOT_TRANSMITTED
        else -> TxStatus.NO_ACK // MAX_RETRANSMIT, TIMEOUT, NO_ROUTE, GOT_NAK, NO_RESPONSE, …
    }

    /** Whether a later report may replace an earlier one (an ACK always wins; nothing replaces an ACK). */
    fun canReplace(old: TxStatus, new: TxStatus): Boolean = when (old) {
        TxStatus.DELIVERED, TxStatus.REJECTED, TxStatus.NOT_TRANSMITTED -> false
        TxStatus.NO_ACK -> new == TxStatus.DELIVERED || new == TxStatus.REJECTED
        TxStatus.RELAY_OBSERVED -> new != TxStatus.RELAY_OBSERVED
        TxStatus.SENT, TxStatus.UNKNOWN -> true
    }
}

/**
 * Device A (survey) role: explicit, finite tests to one user-confirmed target.
 * Never broadcasts, never tests an unconfirmed node, never retries at the app level
 * (firmware retries only in ACKED mode), stops on disconnect, timeout, app background or STOP.
 * No enrollment: the target is chosen and confirmed per session; nothing is registered remotely.
 */
class AbTestController(
    private val store: SqlStore,
    private val radio: RadioClient,
    private val clock: Clock,
    private val fix: () -> Fix?,
    private val fixAgeMs: (Fix?) -> Long?,
    private val source: () -> Source,
    /** Returns a reason while sending must be blocked (e.g. a preset change is in progress). */
    private val blocker: () -> String? = { null },
    val config: AbConfig = AbConfig(),
    /** Latest radio-reported airtime, if any. */
    private val metrics: () -> meshsurvey.core.radio.RadioMetrics? = { null },
    /** Experimental (not hardware-validated) automated modes — adaptive pings and beacon — need this; off unless the user enabled them. */
    private val experimentalAllowed: () -> Boolean = { false },
    /** Coarse sender position for v3 pings ([PingPosition]); null = send without position. */
    private val pingPosition: (Fix) -> Pair<Double, Double>? = { null },
) {
    companion object {
        /** Refuse automated sessions when the radio reports the channel busier than this (all traffic). */
        const val MAX_CHANNEL_UTIL_FOR_AUTO = 40.0
        const val WARN_CHANNEL_UTIL = 25.0
        /** ACKs arriving up to this long after sending are still matched (also across app restarts). */
        const val LATE_ACK_WINDOW_MS = 2 * 3600_000L
        /** How long an automated session keeps running while the app is in the background (screen off). */
        const val BACKGROUND_GRACE_MS = 15 * 60_000L
        /** test_tx.routing_error for a test dropped from the link queue by RX-only or STOP before it was written. */
        const val CANCELLED_BEFORE_RADIO = "CANCELLED_BEFORE_RADIO"
    }
    /** Radio TX queue slots free, from the latest QueueStatus (null = not reported). */
    var queueFree: Int? = null; private set
    private val recentSent = LinkedHashMap<Long, Long>() // packet id -> test_tx row id (for queue reports)
    var state = AbState(); private set
    private val listeners = ArrayList<(AbState) -> Unit>()
    fun addListener(l: (AbState) -> Unit) { listeners += l }

    private class Pending(val rowId: Long, val to: Long, val sentMono: Long, var status: TxStatus)
    private val pending = LinkedHashMap<Long, Pending>()
    private var seq = 0
    private var lastSendMono: Long? = null
    private var autoEndMono = 0L
    private var autoIntervalMs = 0L
    private var nextSendMono = 0L
    private var scheduler: AdaptiveScheduler? = null
    /** Channel activity from the packets this radio hears (estimated airtime). */
    val activity = ActivityMeter()
    private var restart: BeaconRestart? = null
    private var beaconParams: Pair<Int, Long>? = null   // interval s, peer
    private val random = kotlin.random.Random.Default

    /** Channel activity for adaptive pings: the higher of the app's estimate and the radio's report (null = unknown). */
    fun activityPct(): Double? {
        val est = activity.pct(clock.monotonicMs())
        val rep = metrics()?.takeIf { it.freshAt(clock.wallMs()) }?.channelUtilPct
        return listOfNotNull(est, rep).maxOrNull()
    }

    private fun publish(s: AbState) { state = s; listeners.forEach { it(s) } }

    /** LoRa parameters of the radio as currently configured (null if unknown). */
    fun currentParams(): LoraParams? {
        val i = radio.info
        return if (i.usePreset == true && i.modemPreset != null) Presets.params(i.modemPreset)
        else FrequencyCalc.from(i).params
    }

    fun budget(mode: DeliveryMode = state.mode): TestBudget? = currentParams()?.let { TestBudget.of(it, mode == DeliveryMode.ACKED) }

    fun setRole(role: TestRole) {
        if (state.autoRunning) stop("role changed")
        endManualSession()
        publish(state.copy(role = role, message = null))
    }

    /**
     * Target is a stock radio (no MeshSurvey) that the operator of A controls. [confirmed] = the operator
     * affirmed this. Participation is asserted, not verifiable; only ACK mode is allowed.
     */
    fun setPeer(peer: Long?, confirmed: Boolean = false) {
        changeTarget(peer)
        publish(state.copy(peer = peer, participation = if (peer != null && confirmed) Participation.OPERATOR_CONTROLS_B else null,
            refCode = null, mode = if (confirmed) DeliveryMode.ACKED else state.mode, message = null))
    }

    /** Target runs MeshSurvey and its operator started a reference session showing [code]. */
    fun setTargetWithCode(peer: Long, code: Int): String? {
        if (code !in 100_000..999_999) return "The participation code has 6 digits"
        changeTarget(peer)
        publish(state.copy(peer = peer, participation = Participation.CODE, refCode = code, message = null))
        return null
    }

    private fun changeTarget(peer: Long?) {
        if (peer != state.peer) {
            if (state.autoRunning) stop("target changed")
            endManualSession()
        }
    }

    fun setMode(mode: DeliveryMode, hopLimit: Int? = state.hopLimit): String? {
        if (state.autoRunning) return "Stop the session first"
        if (mode == DeliveryMode.DIRECT_ONLY && state.participation == Participation.OPERATOR_CONTROLS_B)
            return "Direct-only needs Device B running MeshSurvey (enter its participation code); a stock B can only be tested with ACKs"
        if (mode != state.mode) endManualSession()
        publish(state.copy(mode = mode, hopLimit = hopLimit?.coerceIn(1, 7)))
        return null
    }

    private fun checkCanSend(peer: Long): String? {
        if (state.role != TestRole.A_SURVEY) return "Switch to Device A (survey) role to send tests"
        if (radio.state != RadioState.READY) return "Radio not connected"
        if (peer == BROADCAST || peer == 0L) return "Tests are only sent to a specific device"
        if (peer == radio.info.myNodeNum) return "Cannot test against your own radio"
        if (state.participation == null) return "Enter Device B's participation code, or confirm that you control ${MeshEnums.nodeId(peer)} (stock radio)"
        if (queueFree == 0) return "The radio's transmit queue is full; wait for it to drain"
        if (radio.info.txEnabled == false) return "Transmit is disabled in the radio's LoRa config"
        blocker()?.let { return it }
        val cd = cooldownRemainingMs()
        if (cd > 0) return "Wait ${(cd + 999) / 1000} s (minimum spacing for this preset)"
        return null
    }

    private fun minSpacingMs(): Long = 1000L * (budget()?.minIntervalS ?: config.minIntervalS)

    private fun cooldownRemainingMs(): Long {
        val last = lastSendMono ?: return 0
        return (minSpacingMs() - (clock.monotonicMs() - last)).coerceAtLeast(0)
    }

    /** Manual single test. Returns an error message or null on success. */
    fun sendSingle(): String? {
        radio.transmitBlock()?.let { return it }
        val peer = state.peer ?: return "Choose a target device"
        if (state.autoRunning) return "An automated session is running"
        checkCanSend(peer)?.let { publish(state.copy(message = it)); return it }
        val s = state.session?.takeIf { it.mode == TestMode.MANUAL && it.peerNode == peer && it.deliveryMode == state.mode && it.preset == radio.info.preset }
            ?: newSession(peer, TestMode.MANUAL, null, null)
        transmit(s)
        return null
    }

    /**
     * Starts a finite automated session. The interval is raised to the airtime-derived minimum
     * if needed, and the number of tests is capped by the per-session airtime budget.
     */
    fun startAuto(intervalS: Int = config.defaultIntervalS, durationS: Int = config.defaultDurationS): String? {
        val peer = state.peer ?: return "Choose a target device"
        radio.transmitBlock()?.let { return it }
        if (state.autoRunning) return "Already running"
        if (intervalS < config.minIntervalS) return "Interval must be at least ${config.minIntervalS} s"
        if (durationS <= 0 || durationS > config.maxDurationS) return "Duration must be 1–${config.maxDurationS} s"
        val b = budget() ?: return "Radio LoRa parameters unknown; cannot compute an airtime budget"
        val effInterval = maxOf(intervalS, b.minIntervalS)
        if (durationS < effInterval) return "Duration must be at least one interval (${effInterval} s for this preset)"
        checkCanSend(peer)?.let { publish(state.copy(message = it)); return it }
        val m = metrics()?.takeIf { it.freshAt(clock.wallMs()) }
        m?.channelUtilPct?.let { if (it > MAX_CHANNEL_UTIL_FOR_AUTO) return "Your radio reports the channel ${it.toInt()} % busy; automated sessions are refused above ${MAX_CHANNEL_UTIL_FOR_AUTO.toInt()} %" }
        val region = radio.info.regionCode?.let { meshsurvey.core.radio.Regions.table[it] }
        if (m?.airUtilTxPct != null && region != null && region.dutyCyclePct < 100 && m.airUtilTxPct > region.dutyCyclePct * 0.5)
            return "Your radio reports ${m.airUtilTxPct.toInt()} % transmit airtime, over half of ${region.name}'s ${region.dutyCyclePct} % duty-cycle limit"
        endManualSession()
        val tests = minOf(durationS / effInterval + 1, b.maxTestsPerSession)
        val effDuration = minOf(durationS.toLong(), (tests - 1).toLong() * effInterval + 1).toInt().coerceAtLeast(1)
        val s = newSession(peer, TestMode.AUTO, effInterval, effDuration)
        autoIntervalMs = effInterval * 1000L
        autoEndMono = clock.monotonicMs() + effDuration * 1000L
        val note = buildString {
            append("Automated session: up to $tests tests every $effInterval s")
            if (effInterval > intervalS) append(" (interval raised: worst-case ${(b.worstCaseMsPerTest).toInt()} ms airtime per test, ≤ ${(TestBudget.MAX_TEST_DUTY * 100).toInt()} % duty)")
        }
        val busyNote = m?.channelUtilPct?.takeIf { it > WARN_CHANNEL_UTIL }?.let { " · channel reported ${it.toInt()} % busy" } ?: ""
        publish(state.copy(autoRunning = true, effectiveIntervalS = effInterval, message = note + busyNote))
        nextSendMono = clock.monotonicMs()      // first test now, through the same busy/queue checks as every later one (RF-02)
        tick()
        return null
    }

    /**
     * Starts a finite adaptive session (docs/ADAPTIVE_PINGS.md). MOBILE: [minS]–[maxS] while moving into new squares, backing
     * off when stationary; BEACON: a fixed node pinging every [minS] (≥ 60 s) for at most 1 hour. Same checks as [startAuto].
     */
    fun startAdaptive(kind: AdaptiveKind, minS: Int, maxS: Int, durationS: Int, byRestart: Boolean = false, stationaryBackoff: Boolean = true): String? {
        if (!experimentalAllowed()) return "Adaptive pings and beacon are experimental: turn on experimental transmit features in the Lab tab first"
        val peer = state.peer ?: return "Choose a target device"
        radio.transmitBlock()?.let { return it }
        if (state.autoRunning) return "Already running"
        val maxDur = if (kind == AdaptiveKind.BEACON) AdaptivePings.BEACON_MAX_SESSION_S else AdaptivePings.MOBILE_MAX_SESSION_S
        if (durationS !in 60..maxDur) return "Duration must be 1 min – ${AdaptivePings.label(maxDur)}"
        if (kind == AdaptiveKind.MOBILE && minS < AdaptivePings.FLOOR_S) return "Minimum interval is ${AdaptivePings.FLOOR_S} s"
        if (kind == AdaptiveKind.BEACON && minS < AdaptivePings.BEACON_MIN_S) return "A beacon pings at most once a minute"
        if (maxS < minS) return "Maximum must be at least the minimum"
        budget() ?: return "Radio LoRa parameters unknown; cannot compute an airtime budget"
        val cd = lastSendMono
        lastSendMono = null                       // the adaptive caps replace the fixed-interval spacing
        checkCanSend(peer)?.let { lastSendMono = cd; publish(state.copy(message = it)); return it }
        lastSendMono = cd
        val m = metrics()?.takeIf { it.freshAt(clock.wallMs()) }
        m?.channelUtilPct?.let { if (it > MAX_CHANNEL_UTIL_FOR_AUTO) return "Your radio reports the channel ${it.toInt()} % busy; automated sessions are refused above ${MAX_CHANNEL_UTIL_FOR_AUTO.toInt()} %" }
        val region = radio.info.regionCode?.let { meshsurvey.core.radio.Regions.table[it] }
        if (m?.airUtilTxPct != null && region != null && region.dutyCyclePct < 100 && m.airUtilTxPct > region.dutyCyclePct * 0.5)
            return "Your radio reports ${m.airUtilTxPct.toInt()} % transmit airtime, over half of ${region.name}'s ${region.dutyCyclePct} % duty-cycle limit"
        endManualSession()
        val sch = AdaptiveScheduler(kind, minS, maxS, stationaryBackoff = stationaryBackoff, history = recentSends())
        sch.start(clock.monotonicMs())
        activity.start(clock.monotonicMs())
        scheduler = sch
        val s = newSession(peer, TestMode.AUTO, sch.minS, durationS)
        autoEndMono = clock.monotonicMs() + durationS * 1000L
        if (kind == AdaptiveKind.BEACON) {
            beaconParams = sch.minS to peer
            if (!byRestart) restart = BeaconRestart(random.nextInt(100_000, 1_000_000), peer, clock.wallMs())
        } else { restart = null; beaconParams = null }
        val r = restart
        val note = if (kind == AdaptiveKind.BEACON) "Beacon: a ping every ${AdaptivePings.label(sch.minS)} for ${AdaptivePings.label(durationS)}" +
            (r?.let { " · restart by DM from the pinged node: \"restart ${it.pin}\"" } ?: "")
            else "Adaptive pings: ${sch.minS}–${sch.maxS} s into new squares, backing off to ${AdaptivePings.label(AdaptivePings.CAP_S)} when stationary"
        publish(state.copy(autoRunning = true, effectiveIntervalS = null, adaptive = kind, adaptiveNote = null, testedSquares = 0,
            restartPin = r?.pin, restartsLeft = r?.let { BeaconRestart.MAX_RESTARTS - it.used },
            message = (if (byRestart) "Restarted by DM. " else "") + note))
        tick()
        return null
    }

    /**
     * This radio's tests from the last hour that may have been transmitted (everything but NOT_TRANSMITTED), as monotonic
     * timestamps with worst-case airtime, read from the database so they survive session changes and app restarts (RF-03).
     * Wall-clock times are mapped back to the monotonic clock; a later clock correction can shift them slightly.
     */
    private fun recentSends(): List<Pair<Long, Double>> {
        val me = radio.info.myNodeNum ?: return emptyList()
        val worst = budget()?.worstCaseMsPerTest ?: return emptyList()
        val wall = clock.wallMs(); val mono = clock.monotonicMs()
        return store.testTx().filter { it.fromNode == me && it.originDevice == null && it.status != TxStatus.NOT_TRANSMITTED &&
            it.sentMs in (wall - 3600_000L)..wall }
            .map { (mono - (wall - it.sentMs)) to maxOf(worst, it.airtimeMs ?: 0.0) }
    }

    private fun adaptiveTick(now: Long) {
        val sch = scheduler ?: return
        fix()?.let { f -> if ((fixAgeMs(f) ?: Long.MAX_VALUE) <= 30_000) sch.onPosition(now, f.lat, f.lon) }
        val air = budget()?.worstCaseMsPerTest
            ?: run { publish(state.copy(adaptiveNote = "waiting: the radio's LoRa settings are not known yet")); return }
        val d = sch.decide(now, activityPct(), air)
        if (d.send && queueFree == 0) { publish(state.copy(adaptiveNote = "waiting: the radio's transmit queue is full")); return }
        if (d.send) {
            // recorded before the send: if saving the send throws (full disk), the scheduler still waits its spacing
            sch.recordSend(now, air, d)
            state.session?.let { transmit(it) }
        }
        publish(state.copy(nextSendInS = d.waitS, adaptiveNote = d.reason + if (sch.kind == AdaptiveKind.MOBILE) (if (sch.moving) " · moving" else " · stationary") else "",
            testedSquares = sch.testedSquares, remainingS = ((autoEndMono - now + 999) / 1000).toInt()))
    }

    /**
     * Ends the automated session. Also withdraws authorization for every radiating send this radio's link accepted but has
     * not written yet (RF-01 follow-up): STOP NOW, the Map's Hybrid stop and every automatic stop go through here, and a ping
     * still waiting in the link's queue must not go out after the session ended. Other radios are not affected.
     */
    fun stop(reason: String = "stopped by user") {
        radio.revokeTransmissions()
        scheduler = null
        // Only a beacon that ended by its own time limit stays restartable by DM; STOP, background, lost radio or a
        // switched-off experimental mode disarm it, so nothing restarts unattended.
        val disarm = reason != "duration reached"
        if (disarm && restart != null) { restart = null; beaconParams = null; publish(state.copy(restartPin = null, restartsLeft = null)) }
        val s = state.session
        if (s != null && s.mode == TestMode.AUTO) {
            recordAirtimeEnd(s.id)
            store.endTestSession(s.id, clock.wallMs(), reason)
            publish(state.copy(autoRunning = false, session = null, nextSendInS = null, remainingS = null, effectiveIntervalS = null,
                adaptive = null, adaptiveNote = null, message = "Session ended: $reason" +
                    (state.restartPin?.takeIf { state.adaptive == AdaptiveKind.BEACON }?.let { " · restart by DM: \"restart $it\"" } ?: "")))
        } else if (state.autoRunning) {
            publish(state.copy(autoRunning = false, nextSendInS = null, remainingS = null, adaptive = null, adaptiveNote = null, message = "Session ended: $reason"))
        }
    }

    /** Platform calls this when the UI goes to background: no unattended transmission. */
    /**
     * The app left the screen (screen off, another app, window minimised). A running automated session continues for
     * [BACKGROUND_GRACE_MS] and then stops, so a session left behind by accident doesn't keep transmitting; coming back
     * cancels the countdown. While in the background a beacon can't be restarted by DM.
     */
    fun onAppBackground() {
        if (backgroundSinceMono == null) backgroundSinceMono = clock.monotonicMs()
        if (state.autoRunning) publish(state.copy(message = "App in the background: the session stops in ${BACKGROUND_GRACE_MS / 60_000} min unless you return"))
    }

    /** The app is on screen again: the background countdown is cancelled. */
    fun onAppForeground() { backgroundSinceMono = null }

    private var backgroundSinceMono: Long? = null

    fun onRadioState(s: RadioState) {
        if (s == RadioState.READY) activity.start(clock.monotonicMs())
        if (s != RadioState.READY && state.autoRunning) stop("radio connection lost")
    }

    fun tick() {
        val now = clock.monotonicMs()
        val timeoutMs = config.ackTimeoutS * 1000L
        val expired = pending.entries.filter { now - it.value.sentMono >= timeoutMs }
        for (e in expired) {
            pending.remove(e.key)
            if (e.value.status == TxStatus.SENT) {
                store.updateTestTx(e.value.rowId, TxStatus.UNKNOWN, clock.wallMs(), null)
                bump(TxStatus.UNKNOWN, TxStatus.SENT)
            }
        }
        if (state.autoRunning) {
            if (now >= autoEndMono) { stop("duration reached"); return }
            if (radio.state != RadioState.READY) { stop("radio connection lost"); return }
            blocker()?.let { stop(it); return }
            backgroundSinceMono?.let { if (now - it >= BACKGROUND_GRACE_MS) { stop("app in the background for ${BACKGROUND_GRACE_MS / 60_000} min"); return } }
            if (scheduler != null) {
                if (!experimentalAllowed()) { stop("experimental transmit features turned off"); return }
                adaptiveTick(now); return
            }
            if (now >= nextSendMono) {
                // Each timed send gets the same checks as adaptive pings: paused while the channel is over 25 % busy or the
                // radio's queue is full, resumed when eligible (no catch-up burst; the session still ends on time). RF-02.
                val busy = activityPct()?.takeIf { it > AdaptivePings.BUSY_PAUSE_PCT }
                val pause = when {
                    busy != null -> "Paused: channel ${busy.toInt()} % busy (limit ${AdaptivePings.BUSY_PAUSE_PCT.toInt()} %)"
                    queueFree == 0 -> "Paused: the radio's transmit queue is full"
                    else -> null
                }
                if (pause == null) {
                    // set before the send: if saving the send throws (full disk), the next tick must not send again at once
                    nextSendMono = now + autoIntervalMs
                    state.session?.let { transmit(it) }
                } else if (state.message != pause) publish(state.copy(message = pause))
            }
            publish(state.copy(nextSendInS = ((nextSendMono - now + 999) / 1000).toInt(),
                remainingS = ((autoEndMono - now + 999) / 1000).toInt(), cooldownRemainingS = ((cooldownRemainingMs() + 999) / 1000).toInt()))
        } else {
            val cd = ((cooldownRemainingMs() + 999) / 1000).toInt()
            if (cd != state.cooldownRemainingS) publish(state.copy(cooldownRemainingS = cd))
        }
    }

    /** Routing reports for our own test packets. */
    fun onPacket(rx: ReceivedPacket) {
        val p = rx.packet
        if (p.from != radio.info.myNodeNum) currentParams()?.let {
            activity.onHeard(clock.monotonicMs(), meshsurvey.core.radio.Airtime.ms((p.payload?.size ?: 0) + meshsurvey.core.radio.Airtime.MESH_HEADER_BYTES + 4, it))
        }
        if (p.portnum == Port.TEXT) { onText(p); return }
        if (p.portnum != Port.ROUTING) return
        val reqId = p.requestId ?: return
        val r = try { MeshProto.decodeRouting(p.payload ?: ByteArray(0)) } catch (_: Exception) { return }
        val pend = pending[reqId] ?: run { lateReport(reqId, p.from, r.errorReason); return }
        val new = RoutingOutcome.classify(p.from, pend.to, r.errorReason)
        val prev = pend.status
        if (!RoutingOutcome.canReplace(prev, new)) return
        pend.status = new
        store.updateTestTx(pend.rowId, new, clock.wallMs(), if (r.errorReason != 0) MeshEnums.routingError(r.errorReason) else null)
        // Final states end tracking; NO_ACK and RELAY_OBSERVED keep waiting for a late destination ACK until the timeout.
        if (new == TxStatus.DELIVERED || new == TxStatus.REJECTED || new == TxStatus.NOT_TRANSMITTED) pending.remove(reqId)
        bump(new, prev)
        if (new == TxStatus.NOT_TRANSMITTED) RoutingOutcome.refusalNote(r.errorReason)?.let { publish(state.copy(message = it)) }
    }

    /** A "restart <PIN>" direct message to a beacon whose session has ended. */
    private fun onText(p: meshsurvey.core.proto.MeshPacketRx) {
        val r = restart ?: return
        val me = radio.info.myNodeNum ?: return
        if (p.to != me || state.autoRunning || state.role != TestRole.A_SURVEY) return
        if (backgroundSinceMono != null) { publish(state.copy(message = "restart ignored: the app is in the background")); return }
        if (!p.pkiEncrypted) {
            if (p.payload?.decodeToString()?.trim()?.startsWith("restart", ignoreCase = true) == true)
                publish(state.copy(message = "restart ignored: the DM was not end-to-end encrypted (needs PKI direct messages)"))
            return
        }
        val text = p.payload?.decodeToString() ?: return
        val (interval, peer) = beaconParams ?: return
        val why = r.check(p.from, p.id, text, clock.wallMs())
        if (why == "not a restart command") return
        if (why != null) { publish(state.copy(message = why)); return }
        if (state.peer != peer) { publish(state.copy(message = "restart ignored: the target device changed")); return }
        val err = startAdaptive(AdaptiveKind.BEACON, interval, interval, AdaptivePings.BEACON_MAX_SESSION_S, byRestart = true)
        if (err != null) publish(state.copy(message = "restart refused: $err"))
        else publish(state.copy(restartsLeft = BeaconRestart.MAX_RESTARTS - r.used))
    }

    /**
     * A routing report for a test we no longer track in memory: after the ACK timeout, after a reconnect
     * (the radio queues reports for the phone), or after an app restart. Matched by packet id in the database.
     */
    private fun lateReport(packetId: Long, from: Long, err: Int) {
        val t = store.findTestTxByPacketId(packetId, clock.wallMs() - LATE_ACK_WINDOW_MS) ?: return
        if (t.fromNode != null && t.fromNode != radio.info.myNodeNum) return
        val new = RoutingOutcome.classify(from, t.toNode, err)
        if (!RoutingOutcome.canReplace(t.status, new)) return
        val delayS = (clock.wallMs() - t.sentMs) / 1000
        store.updateTestTx(t.id, new, clock.wallMs(), if (err != 0) MeshEnums.routingError(err) else if (new == TxStatus.DELIVERED) "LATE_ACK_${delayS}S" else null)
        if (state.session?.id == t.testSessionId) bump(new, t.status)
        if (new == TxStatus.DELIVERED) publish(state.copy(lateAcks = state.lateAcks + 1, message = "Late ACK for test #${t.seq} after $delayS s"))
    }

    /** Queue report from the radio. A non-zero result for one of our packets means it was not queued for transmission. */
    fun onQueueStatus(res: Int, free: Int, maxLen: Int, meshPacketId: Long) {
        queueFree = free
        if (res == 0 || meshPacketId == 0L) return
        if (!markNotTransmitted(meshPacketId, "QUEUE_REJECTED_$res")) return
        // res is the firmware's ErrorCode; 32–35 are its own ERRNO_ values, but 39 only comes from Routing.Error
        RoutingOutcome.refusalNote(res)?.let { publish(state.copy(message = it)) }
    }

    /** A test packet was dropped from the link's queue before it reached the radio (RX-only or STOP, RF-01). */
    fun onTransmitCancelled(packetId: Long) {
        if (markNotTransmitted(packetId, CANCELLED_BEFORE_RADIO)) publish(state.copy(message = "A queued test was cancelled before it reached the radio"))
    }

    private fun markNotTransmitted(packetId: Long, reason: String): Boolean {
        val row = recentSent.remove(packetId) ?: return false
        val prev = pending.remove(packetId)?.status ?: TxStatus.UNKNOWN
        if (!RoutingOutcome.canReplace(prev, TxStatus.NOT_TRANSMITTED)) return false
        store.updateTestTx(row, TxStatus.NOT_TRANSMITTED, clock.wallMs(), reason)
        bump(TxStatus.NOT_TRANSMITTED, prev)
        return true
    }

    private fun bump(new: TxStatus, prev: TxStatus) {
        fun AbState.add(st: TxStatus, d: Int) = when (st) {
            TxStatus.DELIVERED -> copy(delivered = delivered + d)
            TxStatus.RELAY_OBSERVED -> copy(relayObserved = relayObserved + d)
            TxStatus.REJECTED -> copy(rejected = rejected + d)
            TxStatus.NO_ACK -> copy(noAck = noAck + d)
            TxStatus.NOT_TRANSMITTED -> copy(notTransmitted = notTransmitted + d)
            TxStatus.UNKNOWN -> copy(unknown = unknown + d)
            TxStatus.SENT -> this
        }
        publish(state.add(prev, -1).add(new, +1))
    }

    private fun recordAirtimeEnd(id: String) {
        val m = metrics()?.takeIf { it.freshAt(clock.wallMs()) }
        store.setTestSessionAirtimeEnd(id, m?.airUtilTxPct, m?.channelUtilPct)
    }

    private fun newSession(peer: Long, mode: TestMode, intervalS: Int?, durationS: Int?): TestSession {
        val m = metrics()?.takeIf { it.freshAt(clock.wallMs()) }
        val s = TestSession(newId(), TestRole.A_SURVEY, mode, peer, radio.info.myNodeNum, clock.wallMs(), null,
            intervalS, durationS, null, source(), preset = radio.info.preset, deliveryMode = state.mode,
            participation = state.participation, refCode = state.refCode, airUtilTxStart = m?.airUtilTxPct, chUtilStart = m?.channelUtilPct)
        store.insertTestSession(s)
        seq = 0
        publish(state.copy(session = s, sent = 0, delivered = 0, relayObserved = 0, rejected = 0, noAck = 0, notTransmitted = 0, unknown = 0))
        return s
    }

    private fun endManualSession() {
        val s = state.session ?: return
        if (s.mode == TestMode.MANUAL) {
            recordAirtimeEnd(s.id)
            store.endTestSession(s.id, clock.wallMs(), "manual session closed")
            publish(state.copy(session = null))
        }
    }

    private fun transmit(s: TestSession) {
        val thisSeq = seq++
        val f = fix()
        val age = fixAgeMs(f)
        val pos = f?.takeIf { (age ?: Long.MAX_VALUE) <= 10_000 }
        val sp = pos?.let(pingPosition)
        val payload = TestPayload(s.id, thisSeq, clock.wallMs() / 1000, s.refCode, sp?.first, sp?.second).encode()
        val acked = state.mode == DeliveryMode.ACKED
        // DIRECT_ONLY: hop_limit 0 without want_ack is left at 0 by the firmware (Router::sendLocal only
        // substitutes the default when want_ack is set and hop_limit == 0).
        val hop = if (acked) state.hopLimit else 0
        val id = radio.sendData(s.peerNode, Port.PRIVATE, payload, wantAck = acked, hopLimit = hop)
        lastSendMono = clock.monotonicMs()
        val status = when {
            id == null -> TxStatus.NOT_TRANSMITTED
            acked -> TxStatus.SENT
            else -> TxStatus.UNKNOWN // no ACK requested: only Device B's log can confirm
        }
        val fq = FrequencyCalc.from(radio.info)
        val b = budget()
        val row = store.insertTestTx(TestTx(testSessionId = s.id, seq = thisSeq, sentMs = clock.wallMs(), packetId = id,
            toNode = s.peerNode, fromNode = radio.info.myNodeNum, lat = pos?.lat, lon = pos?.lon, accuracyM = pos?.accuracyM,
            fixAgeMs = age, wantAck = acked, status = status, statusMs = clock.wallMs(), routingError = null, source = source(),
            deliveryMode = state.mode, hopLimit = hop ?: radio.info.hopLimit, preset = radio.info.preset,
            frequencyMhz = fq.mhz, frequencySource = fq.source.name, airtimeMs = b?.airtimePerTransmissionMs))
        if (id != null && acked) pending[id] = Pending(row, s.peerNode, clock.monotonicMs(), TxStatus.SENT)
        if (id != null) { recentSent[id] = row; while (recentSent.size > 64) recentSent.remove(recentSent.keys.first()) }
        var st = state.copy(sent = state.sent + 1, message = if (id == null) "Radio did not accept the test packet" else "Test #$thisSeq sent (${radio.info.preset ?: "preset ?"})")
        if (status == TxStatus.NOT_TRANSMITTED) st = st.copy(notTransmitted = st.notTransmitted + 1)
        if (status == TxStatus.UNKNOWN) st = st.copy(unknown = st.unknown + 1)
        publish(st)
    }
}

data class ReferenceState(
    val session: TestSession? = null,
    val received: Int = 0,
    val ignoredNoSession: Int = 0,
    val ignoredWrongCode: Int = 0,
    val remainingS: Int? = null,
    /** Answer direct text messages with their last 5 characters (manual ACK for stock senders); off by default. */
    val ackDms: Boolean = false,
    val acksSent: Int = 0,
)

/**
 * Device B (reference) role. B participates only explicitly: its operator starts a finite reference
 * session, which shows a 6-digit participation code to give to Device A's operator (in person, phone, text).
 * Only tests addressed to this radio AND carrying that code, during the session, are recorded.
 * B never transmits test traffic; in ACK mode its firmware sends the routing ACK itself.
 */
class ReferenceController(
    private val store: SqlStore,
    private val clock: Clock,
    private val fix: () -> Fix?,
    private val source: () -> Source,
    private val radioInfo: () -> meshsurvey.core.radio.RadioInfo,
    private val random: kotlin.random.Random = kotlin.random.Random.Default,
    /** Sends an observer acknowledgement (≤ 5 characters, one node); null = this build cannot send them. */
    /** Sends a DM answer; the third argument is asked again right before the queued answer is written (session still on). */
    private val sendAck: ((Long, String, () -> Boolean) -> Long?)? = null,
    /** Experimental transmit features switched on (DM answers are one). */
    private val experimentalAllowed: () -> Boolean = { false },
    /** Channel activity in percent (null = unknown); answers pause above [AdaptivePings.BUSY_PAUSE_PCT] like pings. */
    private val busyPct: () -> Double? = { null },
) {
    private val observerAck = ObserverAck()

    /** Turns observer acknowledgements on or off (only while a reference session runs; needs experimental features). */
    fun setAckDms(on: Boolean): String? {
        if (on && !experimentalAllowed()) { publish(state.copy(ackDms = false)); return "Answering DMs is experimental: turn on experimental transmit features in the Lab tab first" }
        publish(state.copy(ackDms = on && sendAck != null)); return null
    }

    /** DM answers continue for [AbTestController.BACKGROUND_GRACE_MS] in the background, then stop (logging continues). */
    fun onAppBackground() { if (backgroundSinceMono == null) backgroundSinceMono = clock.monotonicMs() }
    fun onAppForeground() { backgroundSinceMono = null }
    private var backgroundSinceMono: Long? = null

    companion object {
        const val DEFAULT_DURATION_S = 2 * 3600
        const val MAX_DURATION_S = 8 * 3600
    }
    /** Read from link writer threads too (the DM answer permit), so volatile. */
    @kotlin.concurrent.Volatile var state = ReferenceState(); private set
    private val listeners = ArrayList<(TestRx) -> Unit>()
    private val stateListeners = ArrayList<(ReferenceState) -> Unit>()
    fun addListener(l: (TestRx) -> Unit) { listeners += l }
    fun addStateListener(l: (ReferenceState) -> Unit) { stateListeners += l }
    val received get() = state.received
    private fun publish(s: ReferenceState) { state = s; stateListeners.forEach { it(s) } }

    /**
     * Starts a reference session. DM answers armed by the user beforehand carry over to a session the user starts; a session
     * started automatically by an incoming test ([autoStarted]) always starts with answers off (RF-04).
     */
    fun start(durationS: Int = DEFAULT_DURATION_S, autoStarted: Boolean = false): String? {
        if (state.session != null) return "A reference session is already running"
        if (durationS !in 60..MAX_DURATION_S) return "Duration must be 1 min – ${MAX_DURATION_S / 3600} h"
        val info = radioInfo()
        val code = random.nextInt(100_000, 1_000_000)
        val now = clock.wallMs()
        val s = TestSession(newId(random), TestRole.B_REFERENCE, TestMode.MANUAL, 0L, info.myNodeNum, now, null, null, durationS, null,
            source(), preset = info.preset, participation = Participation.CODE, refCode = code, plannedEndMs = now + durationS * 1000L)
        store.insertTestSession(s)
        publish(ReferenceState(session = s, remainingS = durationS, ackDms = state.ackDms && !autoStarted))
        return null
    }

    /** Ends the session. DM answers are an authorization for that session only: they are turned off too (RF-04). */
    fun stop(reason: String = "stopped by user") {
        val s = state.session
        if (s == null) { if (state.ackDms) publish(state.copy(ackDms = false)); return }
        store.endTestSession(s.id, clock.wallMs(), reason)
        publish(state.copy(session = null, remainingS = null, ackDms = false))
    }

    fun tick() {
        if (state.ackDms && !experimentalAllowed()) publish(state.copy(ackDms = false))
        backgroundSinceMono?.let { if (state.ackDms && clock.monotonicMs() - it >= AbTestController.BACKGROUND_GRACE_MS) publish(state.copy(ackDms = false)) }
        val s = state.session ?: return
        // A different radio on this slot (engine reused) does not inherit the previous radio's session or DM answers.
        val node = radioInfo().myNodeNum
        if (node != null && s.localNode != null && node != s.localNode) { stop("radio changed"); return }
        val end = s.plannedEndMs ?: return
        val now = clock.wallMs()
        if (now >= end) stop("duration reached") else publish(state.copy(remainingS = ((end - now + 999) / 1000).toInt()))
    }

    /**
     * A packet from this radio. Only real RF receptions count as test evidence: packets that arrived through MQTT are
     * ignored (they prove nothing about the radio link), and [late] ones (queued in the radio while the app was not
     * connected, see [meshsurvey.core.log.ReceptionLogger.isLate]) are kept as receptions but without a position, because
     * the current fix is not where they were heard (RAD-01).
     */
    fun onPacket(rx: ReceivedPacket, myNode: Long?, late: Boolean = false): TestRx? {
        val p = rx.packet
        if (p.viaMqtt) return null
        if (p.portnum == Port.TEXT) { onText(p, myNode); return null }
        if (p.portnum != Port.PRIVATE) return null
        val tp = TestPayload.decode(p.payload) ?: return null
        if (myNode != null && (p.to != myNode || p.from == myNode)) return null
        // Tests addressed to this radio are recorded with or without a participation code (user decision 2026-11-28): a test
        // arriving with no reference session running starts one (receiving and logging only — nothing is transmitted).
        val s = state.session ?: run { start(autoStarted = true); state.session } ?: run { publish(state.copy(ignoredNoSession = state.ignoredNoSession + 1)); return null }
        val info = radioInfo()
        val f = if (late) null else fix()
        val fq = FrequencyCalc.from(info)
        val r = TestRx(testSessionId = tp.sessionId, seq = tp.seq, fromNode = p.from, toNode = p.to, packetId = p.id,
            rxMs = rx.phoneTimeMs, senderTimeS = tp.senderTimeS, rssi = p.rssi, snr = p.snr?.toDouble(),
            hopStart = p.hopStart, hopLimit = p.hopLimit, relayByte = p.relayByte,
            lat = f?.lat, lon = f?.lon, accuracyM = f?.accuracyM, source = source(),
            preset = info.preset, frequencyMhz = fq.mhz, frequencySource = fq.source.name, refSessionId = s.id,
            senderLat = tp.senderLat, senderLon = tp.senderLon)
        if (store.insertTestRx(r)) { publish(state.copy(received = state.received + 1)); listeners.forEach { it(r) } }
        return r
    }

    private fun onText(p: meshsurvey.core.proto.MeshPacketRx, myNode: Long?) {
        if (!state.ackDms || state.session == null || myNode == null || p.to != myNode || p.from == myNode) return
        if (!experimentalAllowed()) { publish(state.copy(ackDms = false)); return }
        busyPct()?.let { if (it > AdaptivePings.BUSY_PAUSE_PCT) return }
        val send = sendAck ?: return
        val now = clock.monotonicMs()
        val reply = observerAck.reply(p.from, p.payload?.decodeToString() ?: return, now) ?: return
        val sid = state.session?.id
        // a queued answer is dropped if this session ends or answers are turned off before it is written (Codex review of b3c1952)
        if (send(p.from, reply) { state.session?.id == sid && state.ackDms } != null) { observerAck.recordSent(p.from, now); publish(state.copy(acksSent = state.acksSent + 1)) }
    }
}

enum class Outcome(val label: String) {
    RECEIVED_AT_B("Received at B straight from A (measured by B)"),
    /** B's first copy came through a repeater, so B missed A's own transmission. Proves delivery, not the direct link. */
    RELAYED_TO_B("Reached B only through a repeater (B missed A's own transmission)"),
    /** B logged it, but the packet carries no hop information (older firmware): a relay cannot be ruled out. */
    RECEIVED_PATH_UNKNOWN("Received at B, path not reported (a relay can't be ruled out)"),
    DELIVERED_ACK_ONLY("Destination ACK; B's log does not cover that time"),
    ACK_BUT_NOT_LOGGED("Destination ACK, but B's app did not log it"),
    REJECTED_BY_B("B's radio received it but could not decode it (NAK)"),
    NOT_RECEIVED("Not received (B was logging)"),
    RELAY_ONLY("Relay observed, no destination ACK, B log unavailable"),
    NO_ACK("No ACK after firmware retries, B log unavailable"),
    NOT_TRANSMITTED("Not transmitted by A's radio"),
    UNKNOWN("Unknown"),
}

data class CompareRow(val tx: TestTx, val rx: TestRx?, val outcome: Outcome)

data class CompareResult(val rows: List<CompareRow>) {
    fun count(o: Outcome) = rows.count { it.outcome == o }
    val sent get() = rows.count { it.outcome != Outcome.NOT_TRANSMITTED }
    /** Ratio over transmitted tests whose fate is established by B's log, delivered by any path (relays included). Null if none. */
    val measuredDeliveryRatio: Double? get() {
        // a destination ACK proves delivery even when B's app missed logging it (review MI-06): numerator and denominator
        val rec = count(Outcome.RECEIVED_AT_B) + count(Outcome.RELAYED_TO_B) + count(Outcome.RECEIVED_PATH_UNKNOWN) + count(Outcome.ACK_BUT_NOT_LOGGED)
        val known = rec + count(Outcome.NOT_RECEIVED)
        return if (known == 0) null else rec.toDouble() / known
    }
    /**
     * Share of tests B heard straight from A, over the tests whose path B's log establishes: heard direct, heard only through a
     * repeater (a direct miss) or not received. A relayed copy is never a direct hit. Null if none.
     */
    val directRatio: Double? get() {
        val direct = count(Outcome.RECEIVED_AT_B)
        val known = direct + count(Outcome.RELAYED_TO_B) + count(Outcome.NOT_RECEIVED)
        return if (known == 0) null else direct.toDouble() / known
    }
    /** Outcome per sender row id, for the Map (GUI-02): the same per-send evidence as Results and Compare. */
    fun byTxId(): Map<Long, Outcome> = rows.associate { it.tx.id to it.outcome }
}

/** Compares Device A's transmissions with Device B's imported reception log. No over-the-air reporting needed. */
object SessionCompare {
    /**
     * One eligibility table for every view (MET-01, GUI-02). B's evidence is found from B's identity, the test's destination
     * radio: logging windows recorded on that radio and reference sessions run on it (imported, or on a second radio of this
     * app), never from B's receptions, so a run B fully missed can still be judged. A test counts as observed by B only when
     * a window *and* a reference session cover it, or when B logged it (positive evidence). Others stay UNKNOWN.
     */
    fun forTests(store: meshsurvey.core.store.SqlStore, tx: List<TestTx>, ackTimeoutMs: Long = 90_000): CompareResult {
        if (tx.isEmpty()) return CompareResult(emptyList())
        val windows = store.allWindows()
        val refs = store.testSessions().filter { it.role == TestRole.B_REFERENCE }
        val rxBySession = tx.map { it.testSessionId }.distinct().associateWith { store.testRx(it) }
        val byRow = HashMap<Long, CompareRow>()
        for ((peer, group) in tx.groupBy { it.toNode }) {
            val rx = group.map { it.testSessionId }.distinct().flatMap { rxBySession[it].orEmpty() }.filter { it.toNode == null || it.toNode == peer }
            val r = compare(group, rx, windows.filter { it.receiverNode == peer }, ackTimeoutMs, refs.filter { it.localNode == peer })
            r.rows.forEach { byRow[it.tx.id] = it }
        }
        return CompareResult(tx.map { byRow.getValue(it.id) })
    }

    /**
     * @param bWindows B's radio-connected windows. @param bRefSessions B's reference sessions (imported);
     * when given, "B was logging" also requires an active reference session covering the test.
     */
    fun compare(tx: List<TestTx>, rx: List<TestRx>, bWindows: List<LoggingWindow>, ackTimeoutMs: Long = 90_000,
                bRefSessions: List<TestSession>? = null): CompareResult {
        val byKey = HashMap<Pair<String, Int>, TestRx>()
        for (r in rx) byKey.getOrPut(r.testSessionId to r.seq) { r }
        val rows = tx.map { t ->
            val r = byKey[t.testSessionId to t.seq]?.takeIf { t.fromNode == null || it.fromNode == t.fromNode }
            val connected = bWindows.any { it.startMs <= t.sentMs && it.endMs >= t.sentMs + ackTimeoutMs }
            val inSession = bRefSessions == null || bRefSessions.any { rs ->
                val end = rs.endedMs ?: rs.plannedEndMs ?: Long.MAX_VALUE
                rs.startedMs <= t.sentMs && end >= t.sentMs + ackTimeoutMs
            }
            val bLogging = connected && inSession
            val o = when {
                r != null -> when (path(t, r)) {
                    PairCompare.CopyPath.DIRECT -> Outcome.RECEIVED_AT_B
                    PairCompare.CopyPath.RELAYED -> Outcome.RELAYED_TO_B
                    PairCompare.CopyPath.UNKNOWN -> Outcome.RECEIVED_PATH_UNKNOWN
                }
                t.status == TxStatus.NOT_TRANSMITTED -> Outcome.NOT_TRANSMITTED
                t.status == TxStatus.REJECTED -> Outcome.REJECTED_BY_B
                t.status == TxStatus.DELIVERED && bLogging -> Outcome.ACK_BUT_NOT_LOGGED
                t.status == TxStatus.DELIVERED -> Outcome.DELIVERED_ACK_ONLY
                bLogging -> Outcome.NOT_RECEIVED
                t.status == TxStatus.RELAY_OBSERVED -> Outcome.RELAY_ONLY
                t.status == TxStatus.NO_ACK -> Outcome.NO_ACK
                else -> Outcome.UNKNOWN
            }
            CompareRow(t, r, o)
        }
        return CompareResult(rows)
    }

    /**
     * How B's logged copy reached it. A direct-only test is sent with hop limit 0, so no radio can relay it. Otherwise the copy
     * is direct when hop_start equals hop_limit; firmware that does not report hop_start leaves the path unknown.
     */
    fun path(t: TestTx, r: TestRx): PairCompare.CopyPath = when {
        t.deliveryMode == DeliveryMode.DIRECT_ONLY || t.hopLimit == 0 -> PairCompare.CopyPath.DIRECT
        else -> PairCompare.path(r.hopStart, r.hopLimit, null)
    }
}
