package meshsurvey.core.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import meshsurvey.core.abtest.AbState
import meshsurvey.core.abtest.AbTestController
import meshsurvey.core.abtest.ReferenceController
import meshsurvey.core.abtest.ReferenceState
import meshsurvey.core.radio.RadioMetrics
import meshsurvey.core.log.LoggerConfig
import meshsurvey.core.log.LoggerStats
import meshsurvey.core.log.ReceptionLogger
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PresetChange
import meshsurvey.core.model.PresetChangeStatus
import meshsurvey.core.preset.ConfigBackupStore
import meshsurvey.core.preset.MemoryBackupStore
import meshsurvey.core.preset.PresetManager
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.TestRx
import meshsurvey.core.proto.NodeRecord
import meshsurvey.core.proto.PositionInfo
import meshsurvey.core.model.EquipmentProfile
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.RadioClient
import meshsurvey.core.radio.RadioInfo
import meshsurvey.core.radio.RadioLink
import meshsurvey.core.radio.RadioListener
import meshsurvey.core.radio.RadioState
import meshsurvey.core.radio.ReceivedPacket
import meshsurvey.core.store.SqlStore
import meshsurvey.core.util.Clock
import meshsurvey.core.util.newId

enum class Edition { LITE, ADVANCED }

const val TICK_GAP_MS = 5_000L
const val CLOCK_JUMP_MS = 2_000L

data class RadioStatus(val state: RadioState = RadioState.DISCONNECTED, val detail: String = "", val info: RadioInfo = RadioInfo(),
    /** Step, count and still-answering while connecting (null when ready, disconnected or failed). */
    val progress: meshsurvey.core.radio.ConnectProgress? = null)

/** How many observations [SurveyEngine.recent] keeps (newest first); older ones drop off the end. */
const val RECENT_OBS_MAX = 300

/**
 * The single object a UI talks to. Platform code must:
 *  - call every method from one thread (UI/main thread),
 *  - call [tick] about once per second,
 *  - feed GPS fixes to [onFix],
 *  - call [onAppBackground] when the UI is no longer visible.
 */
class SurveyEngine(
    val store: SqlStore,
    val clock: Clock,
    val edition: Edition = Edition.LITE,
    val appVersion: String = "0.1.0",
    loggerConfig: LoggerConfig = LoggerConfig(),
    /** Durable second copy of temporary preset changes (platforms pass a file-based store). */
    val configBackups: ConfigBackupStore = MemoryBackupStore(),
    /**
     * One engine per connected radio. The primary engine does the once-per-app chores (crash recovery, backup
     * reconciliation, recording app suspensions); additional engines are created by [Station] for more radios.
     */
    val primary: Boolean = true,
    /** State shared by all engines of one app (equipment profile list). */
    val shared: SharedState = SharedState(store),
) : RadioListener {

    val deviceId: String = store.getMeta("device_id") ?: newId(bytes = 6).also { store.setMeta("device_id", it) }
    val recoveredOnStart: Int = if (primary) store.recoverInterrupted(clock.wallMs()) else 0

    val radio = RadioClient(clock)
    /** The connected radio's own position as a receiver position source (stationary receivers). */
    val radioGps = RadioGpsSource(clock).also { g -> g.onQuality = { q -> radio.info.myNodeNum?.let { n -> store.setMeta("gps_quality:$n", q) } } }
    /** Set by [Station]: a position packet heard from another node (used to pass DOP to the radio it came from). */
    var onPositionHeard: ((from: Long, pos: PositionInfo) -> Unit)? = null
    private val _radioPosition = MutableStateFlow<PositionInfo?>(null)
    /** Latest position the radio reported about itself (null = none yet). */
    val radioPosition: StateFlow<PositionInfo?> = _radioPosition

    /** Transmissions this app requested from this radio since start, and their estimated airtime (first transmission only). */
    data class AppTx(val count: Int, val estAirtimeMs: Double)
    private val _appTx = MutableStateFlow(AppTx(0, 0.0))
    val appTx: StateFlow<AppTx> = _appTx
    private var appTxAirtime = 0.0
    private var appTxSeen = 0
    private var lastOwnInfoPollMono = 0L

    // ---------------- equipment profiles (optional, user-entered) ----------------
    val profiles: StateFlow<List<EquipmentProfile>> = shared.profiles
    /** Each radio has its own active profile (keyed by node number), so two radios can carry two antennas. */
    private fun profileKey(node: Long?) = if (node == null) "active_profile_id" else "active_profile_id:$node"
    private val _activeProfileId = MutableStateFlow(if (primary) store.getMeta("active_profile_id")?.ifEmpty { null } else null)
    /** Profile recorded with new survey sessions (null = none). */
    val activeProfileId: StateFlow<String?> = _activeProfileId
    /** Radio whose remembered profile [_activeProfileId] is; null = not tied to a radio yet (chosen before connecting). */
    private var profileNode: Long? = null

    fun saveProfile(p: EquipmentProfile) {
        val now = clock.wallMs()
        store.upsertProfile(p.copy(createdMs = if (p.createdMs == 0L) now else p.createdMs, updatedMs = now, originDevice = null))
        shared.refreshProfiles()
    }

    fun deleteProfile(id: String) {
        store.deleteProfile(id)
        if (_activeProfileId.value == id) setActiveProfile(null)
        shared.refreshProfiles()
    }

    /**
     * Each survey session belongs to one profile, so changing it while logging ends the current session and
     * starts a new one (recorded in the event log); nothing already logged is re-attributed.
     */
    fun setActiveProfile(id: String?) {
        if (id == _activeProfileId.value) return
        _activeProfileId.value = id
        store.setMeta(profileKey(radio.info.myNodeNum), id ?: "")
        radio.info.myNodeNum?.let { profileNode = it }
        if (logger.session != null && radio.isReady) {
            logger.endSession()
            val s = logger.startSession(radio.info, source(), id)
            event("Equipment profile changed to ${profiles.value.firstOrNull { it.id == id }?.name ?: "none"}; new session ${s.id.take(6)}")
        }
    }
    val logger = ReceptionLogger(store, clock, loggerConfig)
    val presets = PresetManager(store, radio, clock, configBackups)
    /** Local radio settings editor with one saved copy per radio (see ConfigEditor). Writes are user-confirmed plans only. */
    val configEditor = meshsurvey.core.preset.ConfigEditor(radio, clock, store::getMeta, store::setMeta) {
        when {
            shared.rxOnly.value -> "RX-only mode is on: turn it off to change the radio's settings"
            presets.openFor(radio.info.myNodeNum) != null -> "A temporary test preset is still open: restore it first"
            ab.state.autoRunning -> "An automated test is running: stop it first (the radio restarts to apply settings)"
            else -> null
        }
    }
    private val _metrics = MutableStateFlow<RadioMetrics?>(null)
    /** Airtime/channel use REPORTED by the connected radio about itself (not estimated by the app). */
    val radioMetrics: StateFlow<RadioMetrics?> = _metrics
    val ab = AbTestController(store, radio, clock, { logger.lastFix }, logger::fixAgeMs, ::source, { presets.sendBlocker() },
        metrics = { _metrics.value }, experimentalAllowed = { shared.experimentalTx.value },
        pingPosition = { f -> if (pingPositionOn) meshsurvey.core.abtest.PingPosition.coarse(f, meshsurvey.core.community.Contributions.zonesIn(store)) else null })
    /** Include this device's coarse position (its ≈37 m square, never inside privacy zones) in test pings. On by default. */
    var pingPositionOn: Boolean
        get() = store.getMeta("ping_position") != "0"
        set(v) { store.setMeta("ping_position", if (v) "1" else "0") }
    /** Remote admin (read status, reboot) for nodes that list this radio as an admin. */
    val remoteAdmin = meshsurvey.core.admin.RemoteAdmin(radio, clock) { shared.experimentalTx.value }
    /** Active probes: MeshCore TX ping / discovery / trace (MeshMapper-style), Meshtastic traceroute / private-channel ping. */
    val probes = meshsurvey.core.probe.ProbeController(store, radio, clock, fix = { logger.freshFix() }, sessionId = { logger.session?.id },
        experimentalAllowed = { shared.experimentalTx.value },
        blocked = { presets.sendBlocker() ?: if (ab.state.autoRunning) "An automated A/B test is running on this radio" else null },
        onStored = { _dataVersion.value++ })
    private val _remote = MutableStateFlow(meshsurvey.core.admin.RemoteAdminState())
    val remoteAdminState: StateFlow<meshsurvey.core.admin.RemoteAdminState> = _remote
    val reference = ReferenceController(store, clock, { logger.freshFix() }, ::source, { radio.info }, sendAck = { to, t, still -> if (shared.experimentalTx.value) radio.sendAckText(to, t) { shared.experimentalTx.value && still() } else null },
        experimentalAllowed = { shared.experimentalTx.value }, busyPct = { ab.activityPct() })
    private val _ref = MutableStateFlow(ReferenceState())
    val referenceState: StateFlow<ReferenceState> = _ref

    private val _radio = MutableStateFlow(RadioStatus())
    val radioStatus: StateFlow<RadioStatus> = _radio
    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix
    private val _stats = MutableStateFlow(LoggerStats())
    val stats: StateFlow<LoggerStats> = _stats
    private val _recent = MutableStateFlow<List<Observation>>(emptyList())
    val recent: StateFlow<List<Observation>> = _recent
    private val _nodes = MutableStateFlow<Map<Long, NodeRecord>>(emptyMap())
    val nodes: StateFlow<Map<Long, NodeRecord>> = _nodes
    /** Text chat on this radio's channels (Field Edition). Messages are held in memory only. */
    val chat = meshsurvey.core.chat.ChatController(radio, clock) { n -> _nodes.value[n]?.let { it.longName ?: it.shortName } }
    /** MeshCore remote administration of repeaters, room servers and sensors (Field Edition). */
    val mcAdmin = meshsurvey.core.admin.MeshCoreAdmin(radio, clock) { shared.experimentalTx.value }
    /** MeshCore radio's own noise floor, read while connected (Field Edition; nothing goes over the air). */
    val noise = NoiseMonitor(radio, clock, { radio.info.publicKeyHex?.take(8) ?: "radio" }).also { it.enabled = meshsurvey.core.toolkit.BuildVariant.fieldEdition }
    private val _ab = MutableStateFlow(AbState())
    val abState: StateFlow<AbState> = _ab
    private val _testRx = MutableStateFlow<List<TestRx>>(emptyList())
    val testRxRecent: StateFlow<List<TestRx>> = _testRx
    private val _events = MutableStateFlow<List<String>>(emptyList())
    val events: StateFlow<List<String>> = _events
    /** Bumped whenever stored data changes, so map views know to re-query. */
    private val _preset = MutableStateFlow<PresetChange?>(null)
    /** Open temporary preset change (any radio), or null. Surfaced as a persistent banner. */
    val presetChange: StateFlow<PresetChange?> = _preset
    private val _ended = MutableStateFlow<String?>(null)
    /** Id of the last survey session this radio finished (for the optional "contribute this session?" prompt). */
    val lastEndedSession: StateFlow<String?> = _ended
    private val _dataVersion = MutableStateFlow(0L)
    val dataVersion: StateFlow<Long> = _dataVersion

    data class TimingState(val tickGaps: Int = 0, val longestGapMs: Long = 0, val clockJumps: Int = 0, val lastJumpMs: Long = 0)
    private val _timing = MutableStateFlow(TimingState())
    /** Suspensions and clock jumps since start (also stored as clock events and exported). */
    val timing: StateFlow<TimingState> = _timing
    private var lastTickMono: Long? = null
    private var lastTickWall: Long? = null

    private var windowStart: Long? = null
    private var lastWindowWrite = 0L

    // ---------------- link watch ----------------
    /**
     * Set by [Station] while this radio is ready. A phone-to-radio link (Bluetooth especially) can stall without
     * disconnecting: the radio keeps hearing packets but none reach the app. In a comparison that would count as the other
     * radio "out-hearing" this one; with a single radio, as a stretch where nothing was heard. While watching, the engine asks the radio for its own info over the local link every
     * [LINK_POLL_MS] (no RF) and, if nothing at all arrives for the stall limit, ends this radio's logging window at the last
     * frame received, so the silent stretch is excluded from comparisons instead of being scored as misses.
     */
    var linkWatch: Boolean = false
    private var stalledSinceMono: Long? = null
    private var lastLinkProbeMono = 0L
    private var linkFallbackDue = false
    private val _linkHealth = MutableStateFlow(LinkHealth())
    /** Cumulative link drops and silent stalls of this radio since the app started. */
    val linkHealth: StateFlow<LinkHealth> = _linkHealth

    /** The logging window currently open, up to [nowMs] (it is only written to the database every 30 s). */
    fun openWindow(nowMs: Long): LoggingWindow? = windowStart?.let { LoggingWindow(it, maxOf(it, nowMs), null, radio.info.myNodeNum) }

    private fun tickLinkWatch() {
        val mono = clock.monotonicMs()
        val since = stalledSinceMono
        if (!linkWatch || !radio.isReady || !logger.radioReady) {
            if (since != null) endStall(mono, reopen = radio.isReady && logger.radioReady)
            return
        }
        val meshcore = radio.info.protocol == meshsurvey.core.radio.MeshProtocol.MESHCORE
        // Meshtastic: a heartbeat (local phone API only; answered with one queue-status frame). If nothing at all comes back
        // within 10 s, fall back once to the own-info request (a full config dump). MeshCore already polls the battery each minute.
        if (!meshcore) {
            if (mono - lastLinkProbeMono >= LINK_POLL_MS) { lastLinkProbeMono = mono; linkFallbackDue = true; radio.sendHeartbeat() }
            else if (linkFallbackDue && mono - lastLinkProbeMono >= LINK_FALLBACK_MS) {
                linkFallbackDue = false
                if (radio.lastFromRadioMono < lastLinkProbeMono) radio.requestOwnInfo()
            }
        }
        val last = radio.lastFromRadioMono
        val limit = if (meshcore) MESHCORE_STALL_MS else STALL_MS
        if (since == null && mono - last > limit) {
            stalledSinceMono = last
            val quiet = mono - last
            windowStart?.let { ws -> store.insertWindow(LoggingWindow(ws, maxOf(ws, clock.wallMs() - quiet), null, radio.info.myNodeNum)) }
            windowStart = null
            _linkHealth.value = _linkHealth.value.let { it.copy(stalls = it.stalls + 1, stalledNow = true) }
            event("Link to ${radio.info.myNodeNum?.let { meshsurvey.core.proto.MeshEnums.nodeId(it) } ?: "radio"} silent for ${quiet / 1000} s " +
                "while still connected; that time is left out of comparisons")
        } else if (since != null && last > since) endStall(mono, reopen = true)
    }

    private fun endStall(mono: Long, reopen: Boolean) {
        val since = stalledSinceMono ?: return
        stalledSinceMono = null
        _linkHealth.value = _linkHealth.value.let { it.copy(stalledMs = it.stalledMs + (mono - since), stalledNow = false) }
        if (reopen && !_capturePaused.value) {
            windowStart = clock.wallMs(); lastWindowWrite = clock.wallMs()
            store.insertWindow(LoggingWindow(windowStart!!, windowStart!!, null, radio.info.myNodeNum))
            event("Link to radio responding again after ${(mono - since) / 1000} s")
        }
    }

    init {
        radio.transmitBlock = { if (shared.rxOnly.value) "RX-only mode is on" else null }
        radio.addListener(this)
        radio.addListener(chat)
        radio.addListener(mcAdmin)
        radio.addListener(noise)
        // radio.mcSyncMessages stays off: reading the MeshCore inbox takes messages off the radio, so only the user's switch
        // on the chat or node admin screen turns it on (review M2)
        logger.addObservationListener { o ->
            _recent.value = (listOf(o) + _recent.value).take(RECENT_OBS_MAX)
            _stats.value = logger.stats
            _dataVersion.value++
        }
        var wasAuto = false
        ab.addListener {
            _ab.value = it; _dataVersion.value++
            if (wasAuto && !it.autoRunning) {
                val open = presets.openFor(radio.info.myNodeNum)
                if (open != null && autoRestoreOk(open)) {
                    val err = presets.restore()
                    event(if (err == null) "Session ended: restoring original LoRa configuration (${open.originalPreset})" else "Automatic restore failed: $err")
                }
            }
            wasAuto = it.autoRunning
        }
        presets.addListener { _preset.value = it; it?.let { c -> event("Preset change ${c.targetPreset}: ${c.status}${c.note?.let { n -> " ($n)" } ?: ""}") } }
        val recoveredBackups = if (primary) presets.reconcileBackups() else 0
        if (recoveredBackups > 0) event("Recovered $recoveredBackups configuration backup(s) missing from the database")
        _preset.value = presets.shown
        reference.addListener { r -> _testRx.value = (listOf(r) + _testRx.value).take(100); _dataVersion.value++ }
        // a session ending or DM answers turning off withdraws queued answers; links that hold one elsewhere cancel it now
        reference.addStateListener { val was = _ref.value; _ref.value = it
            if ((was.session != null && it.session?.id != was.session.id) || (was.ackDms && !it.ackDms)) radio.recheckQueuedSends() }
        var lastRemoteMsg: String? = null
        remoteAdmin.addListener { _remote.value = it; it.message?.takeIf { m -> m != lastRemoteMsg }?.let { m -> lastRemoteMsg = m; event("Remote admin: $m") } }
        if (recoveredOnStart > 0) event("Recovered $recoveredOnStart session(s) left open by a previous run (marked interrupted)")
    }

    fun source(): Source = if (radio.linkKind == LinkKind.SIMULATED) Source.SIMULATED else Source.LOCAL_RF

    // ---- connection management with automatic reconnect ----
    private var linkFactory: (() -> RadioLink)? = null
    private var reconnectAtMono: Long? = null
    private var backoffMs = 5_000L
    private var switching = false
    private val _wanted = MutableStateFlow(false)
    /** True from the user's Connect until their Disconnect (including while reconnecting). Drives Android's foreground service. */
    val connectionWanted: StateFlow<Boolean> = _wanted
    val reconnectInS: Int? get() = reconnectAtMono?.let { ((it - clock.monotonicMs() + 999) / 1000).toInt().coerceAtLeast(0) }

    /** Connect a single-use link with no automatic reconnect (tests, one-off connections). */
    fun connect(link: RadioLink) { linkFactory = null; reconnectAtMono = null; _wanted.value = true; freshConnect = true; switchTo(link) }

    /** Connect and keep reconnecting (5 s doubling to 60 s) after unexpected drops until [disconnect]. */
    fun connect(factory: () -> RadioLink) {
        linkFactory = factory; reconnectAtMono = null; backoffMs = 5_000; _wanted.value = true; freshConnect = true
        switchTo(factory())
    }

    /**
     * Disconnect. If a temporary test preset with automatic restore is active, the original LoRa configuration is sent first
     * and the link is closed [RESTORE_GRACE_MS] later (the radio reboots onto its own settings; the next connection confirms it).
     */
    fun disconnect() {
        linkFactory = null; reconnectAtMono = null; _wanted.value = false
        val open = presets.openFor(radio.info.myNodeNum)
        if (open != null && autoRestoreOk(open) && presets.restore() == null) {
            event("Restoring ${open.originalPreset ?: "the original preset"} before disconnecting")
            disconnectAtMono = clock.monotonicMs() + RESTORE_GRACE_MS
            return
        }
        disconnectAtMono = null
        switchTo(null)
    }
    private var disconnectAtMono: Long? = null

    /**
     * Automatic restore (session end, Disconnect, next Connect) only when the radio is still exactly on the test
     * configuration and RX-only is off. If its LoRa settings changed since (region, slot, power changed in another app), the
     * stored original may be outdated: the user decides, with the manual restore. (Review TX-02, TX-11.)
     */
    private fun autoRestoreOk(c: meshsurvey.core.model.PresetChange): Boolean {
        if (!c.autoRestore || c.status != PresetChangeStatus.ACTIVE || !radio.isReady) return false
        if (shared.rxOnly.value) { event("RX-only is on: the test preset ${c.targetPreset} was not restored automatically"); return false }
        val raw = radio.info.loraRaw
        if (raw == null || !meshsurvey.core.proto.Wire.sameFields(raw, c.tempRaw)) {
            event("The radio's LoRa settings changed since the test preset was applied: not restoring automatically — check the radio, then restore by hand")
            return false
        }
        return true
    }
    private val RESTORE_GRACE_MS = 2_000L
    /** Set by a user's Connect; a temporary preset left active by an earlier connection is then restored once ready. */
    private var freshConnect = false

    private fun switchTo(link: RadioLink?) {
        switching = true
        radioGps.reset(); _radioPosition.value = null
        try { if (link == null) radio.disconnect() else radio.connect(link) } finally { switching = false }
        // A link that fails at once (Bluetooth off, helper missing) reports FAILED inside this call, while `switching`
        // suppresses the reconnect: schedule it here, or auto-reconnect stops for good (review FN-04).
        if (link != null && linkFactory != null && reconnectAtMono == null &&
            (radio.state == RadioState.FAILED || radio.state == RadioState.DISCONNECTED)) scheduleReconnect("connection failed")
    }

    /** A deferred close (preset restore before disconnecting) is still pending: keep calling [tick] until it is done. */
    val isClosing: Boolean get() = disconnectAtMono != null

    fun onFix(f: Fix) {
        // A simulated position never reaches a real radio's log, tracks or observations (MET-11).
        if (f.source == FixSource.SIMULATED && source() != Source.SIMULATED) return
        logger.onFix(f)
        _fix.value = logger.lastFix
        _stats.value = logger.stats
    }

    /** The position source changed: forget the last fix so nothing from the old source is attached to new receptions. */
    fun clearFix() { logger.clearFix(); _fix.value = null }

    fun onAppBackground() { ab.onAppBackground(); reference.onAppBackground() }
    fun onAppForeground() { ab.onAppForeground(); reference.onAppForeground() }

    /**
     * Hybrid mode from the map bar: passive logging plus adaptive pings to the confirmed target — a ping on entering each untested
     * square, backing off when stopped — with the default limits (15–60 s, 2 h). All adaptive-ping checks apply (experimental
     * switch, RX-only, participation, airtime caps, busy channel, background stop). Returns an error or null.
     */
    fun startAdaptivePings(stationaryBackoff: Boolean = true): String? = ab.startAdaptive(meshsurvey.core.abtest.AdaptiveKind.MOBILE,
        meshsurvey.core.abtest.AdaptivePings.DEFAULT_MIN_S, meshsurvey.core.abtest.AdaptivePings.DEFAULT_MAX_S,
        meshsurvey.core.abtest.AdaptivePings.MOBILE_DEFAULT_SESSION_S, stationaryBackoff = stationaryBackoff)

    fun tick() {
        flushNodeWrites()
        mcAdmin.tick()
        noise.tick()
        checkTiming()
        disconnectAtMono?.let { if (clock.monotonicMs() >= it) { disconnectAtMono = null; switchTo(null) } }
        val due = reconnectAtMono
        val f = linkFactory
        if (due != null && f != null && clock.monotonicMs() >= due) {
            reconnectAtMono = null
            event("Reconnecting…")
            try { switchTo(f()) } catch (e: Exception) { scheduleReconnect("reconnect failed: ${e.message}") }
        }
        radio.tick()
        // the connecting progress bar: seconds waited and "looks stuck" change even when the radio sends nothing
        radio.progress().let { p -> if (p != _radio.value.progress) _radio.value = _radio.value.copy(progress = p) }
        if (radio.appTransmissions != appTxSeen) {
            val n = radio.appTransmissions - appTxSeen
            appTxSeen = radio.appTransmissions
            appTxAirtime += n * (ab.budget()?.airtimePerTransmissionMs ?: 0.0)
            _appTx.value = AppTx(appTxSeen, appTxAirtime)
        }
        // Re-read the radio's own full-precision position once a minute (local phone API only, no RF) while radio GPS is
        // in use, and also while the radio has not reported any position yet, so a GPS that gets its first fix after
        // connecting is picked up within a minute instead of waiting for the radio's next position broadcast.
        if ((radioGps.isEnabled || _radioPosition.value == null) && radio.isReady && clock.monotonicMs() - lastOwnInfoPollMono >= 60_000) {
            lastOwnInfoPollMono = clock.monotonicMs()
            radio.requestOwnInfo()
        }
        radioGps.tick()
        ab.tick()
        probes.tick()
        reference.tick()
        remoteAdmin.tick()
        presets.tick()
        configEditor.tick()
        tickLinkWatch()
        val ws = windowStart
        val now = clock.wallMs()
        if (ws != null && now - lastWindowWrite >= 30_000) {
            store.insertWindow(LoggingWindow(ws, now, null, radio.info.myNodeNum)); lastWindowWrite = now
        }
    }

    fun setLoggerConfig(c: LoggerConfig) { logger.config = c }

    private val _capturePaused = MutableStateFlow(false)
    /** The user paused capture: the radio stays connected, nothing is recorded, and the paused time is a logging gap. */
    val capturePaused: StateFlow<Boolean> = _capturePaused

    /**
     * Pauses or resumes capture (a local switch: nothing is sent to the radio). Pausing closes the open logging window so the
     * paused minutes show as a gap; resuming opens a new one if the radio is ready.
     */
    fun setCapturePaused(on: Boolean) {
        if (_capturePaused.value == on) return
        _capturePaused.value = on
        logger.paused = on
        val now = clock.wallMs()
        if (on) {
            windowStart?.let { store.insertWindow(LoggingWindow(it, now, null, radio.info.myNodeNum)) }
            windowStart = null
            event("Capture paused: the radio stays connected; nothing is recorded until you resume")
        } else {
            if (radio.isReady && logger.radioReady && windowStart == null && stalledSinceMono == null) {
                windowStart = now; lastWindowWrite = now
                store.insertWindow(LoggingWindow(now, now, null, radio.info.myNodeNum))
            }
            event("Capture resumed")
        }
        _dataVersion.value++
    }

    /**
     * Timestamp integrity: ticks are expected about every second. A long monotonic gap means the app
     * was suspended (Android Doze, OS sleep); a wall-clock delta that disagrees with the monotonic delta
     * means the system clock was changed. Both are recorded and exported with the survey data.
     */
    private fun checkTiming() {
        val mono = clock.monotonicMs(); val wall = clock.wallMs()
        val lm = lastTickMono; val lw = lastTickWall
        lastTickMono = mono; lastTickWall = wall
        if (lm == null || lw == null) return
        val gap = mono - lm
        val jump = (wall - lw) - gap
        val sid = logger.session?.id
        if (gap > TICK_GAP_MS) {
            if (primary) store.insertClockEvent(meshsurvey.core.model.ClockEvent(wallMs = wall, kind = meshsurvey.core.model.ClockEventKind.TICK_GAP, magnitudeMs = gap, sessionId = sid))
            _timing.value = _timing.value.let { it.copy(tickGaps = it.tickGaps + 1, longestGapMs = maxOf(it.longestGapMs, gap)) }
            event("App was suspended for ${gap / 1000} s" + if (sid != null) " during logging (receptions in that time may be missing)" else "")
        }
        if (kotlin.math.abs(jump) > CLOCK_JUMP_MS) {
            if (primary) store.insertClockEvent(meshsurvey.core.model.ClockEvent(wallMs = wall, kind = meshsurvey.core.model.ClockEventKind.CLOCK_JUMP, magnitudeMs = jump, sessionId = sid))
            _timing.value = _timing.value.let { it.copy(clockJumps = it.clockJumps + 1, lastJumpMs = jump) }
            event("System clock changed by ${jump / 1000} s; timestamps before and after are not directly comparable")
        }
    }

    private fun scheduleReconnect(why: String) {
        reconnectAtMono = clock.monotonicMs() + backoffMs
        event("Connection lost ($why); retrying in ${backoffMs / 1000} s")
        backoffMs = (backoffMs * 2).coerceAtMost(60_000)
    }

    fun event(s: String) { _events.value = (listOf(s) + _events.value).take(200) }

    // ---------------- RadioListener ----------------

    override fun onRadioState(state: RadioState, detail: String) {
        probes.onRadioState(state)
        val wasReady = logger.radioReady
        if (state == RadioState.READY && !wasReady) {
            logger.radioReady = true
            // This radio's own remembered profile. A profile chosen before any radio connected (or the single profile setting
            // of older versions) goes to the first radio and is remembered for it; another radio on this slot never inherits
            // the previous radio's profile (RAD-02).
            val n = radio.info.myNodeNum
            if (n != null && n != profileNode) {
                val stored = store.getMeta(profileKey(n))
                _activeProfileId.value = when {
                    stored != null -> stored.ifEmpty { null }
                    profileNode == null -> _activeProfileId.value.also { store.setMeta(profileKey(n), it ?: "") }
                    else -> null
                }
                profileNode = n
            }
            val s = logger.startSession(radio.info, source(), _activeProfileId.value)
            if (!_capturePaused.value) {
                windowStart = clock.wallMs(); lastWindowWrite = 0
                store.insertWindow(LoggingWindow(windowStart!!, clock.wallMs(), null, radio.info.myNodeNum))
            }
            event("Radio ready (${radio.info.preset ?: "preset unknown"}); logging session ${s.id.take(6)} started" +
                if (source() == Source.SIMULATED) " — SIMULATED DATA" else "")
        } else if (state != RadioState.READY && wasReady) {
            logger.radioReady = false
            windowStart?.let { store.insertWindow(LoggingWindow(it, clock.wallMs(), null, radio.info.myNodeNum)) }
            windowStart = null
            if (stalledSinceMono != null) endStall(clock.monotonicMs(), reopen = false)
            _linkHealth.value = _linkHealth.value.let { it.copy(drops = it.drops + 1) }
            val endedId = logger.session?.id
            logger.endSession(if (state == RadioState.DISCONNECTED) SessionStatus.ENDED else SessionStatus.INTERRUPTED)
            endedId?.let { _ended.value = it }
            event("Radio ${state.name.lowercase()}: $detail; logging session closed")
        }
        if (state == RadioState.READY) {
            backoffMs = 5_000
            // A test preset still active from an earlier connection (radio unplugged or app closed mid-test) goes back to the
            // radio's own setting when the user connects again. Not on automatic reconnects: a Bluetooth blip mid-test must not end it.
            // the config is read first: a change still "applying" when the app last disconnected becomes active here if the
            // radio rebooted onto the test preset, so it is restored too
            presets.onConfig(radio.info)
            _preset.value = presets.shown        // now that the radio is known, its own change comes first
            val left = presets.openFor(radio.info.myNodeNum)?.takeIf { freshConnect && it.autoRestore && it.status == PresetChangeStatus.ACTIVE }
            freshConnect = false
            configEditor.onConfig(radio.info)
            // Nothing is written to a radio just because it connected (Vermin: overwriting a node unasked is one of the worst
            // failures). A test preset left from an earlier connection is shown; the user restores it with Restore.
            if (left != null) event("The radio is still on test preset ${left.targetPreset}. Tap \"Restore original now\" on the banner to put back " +
                "${left.originalPreset ?: "its original preset"}; nothing was changed on connect.")
            radio.info.myNodeNum?.let { n -> radioGps.restoreQuality(store.getMeta("gps_quality:$n")) }
        }
        if ((state == RadioState.DISCONNECTED || state == RadioState.FAILED) && !switching && linkFactory != null && reconnectAtMono == null)
            scheduleReconnect(detail)
        ab.onRadioState(state)
        _radio.value = RadioStatus(state, detail, radio.info, radio.progress())
    }

    override fun onRadioInfo(info: RadioInfo) { _radio.value = _radio.value.copy(info = info) }

    override fun onQueueStatus(res: Int, free: Int, maxLen: Int, meshPacketId: Long) = ab.onQueueStatus(res, free, maxLen, meshPacketId)
    override fun onTransmitCancelled(packetId: Long) { ab.onTransmitCancelled(packetId); probes.onTransmitCancelled(packetId) }

    override fun onOwnPosition(pos: PositionInfo, fromConfig: Boolean) {
        _radioPosition.value = pos
        radioGps.onReport(pos, fromConfig)
    }

    private fun updateMetrics(m: meshsurvey.core.proto.DeviceMetricsInfo) {
        if (m.channelUtilization == null && m.airUtilTx == null && m.batteryLevel == null && m.voltage == null) return
        val prev = _metrics.value
        _metrics.value = RadioMetrics(m.channelUtilization?.toDouble() ?: prev?.channelUtilPct, m.airUtilTx?.toDouble() ?: prev?.airUtilTxPct,
            clock.wallMs(), m.batteryLevel ?: prev?.batteryLevel, m.voltage?.toDouble() ?: prev?.voltage)
    }

    /**
     * What was last written per node (names and position), so the node database the radio replays on every connect, often
     * hundreds of unchanged entries, is not written again row by row (each write is a durable commit on the radio loop).
     */
    private val writtenNodes = HashMap<Long, List<Any?>>()
    private var writtenNodesClear = -1

    override fun onNode(node: NodeRecord) {
        if (node.num == radio.info.myNodeNum) node.metrics?.let { updateMetrics(it) }
        else node.metrics?.let { remoteAdmin.onMetrics(node.num, it, fromNodeList = true) }
        _nodes.value = radio.nodes.toMap()
        val role = node.role?.let { meshsurvey.core.proto.MeshEnums.role(it) }
        val hasPos = node.lat != null && node.lon != null && node.num != radio.info.myNodeNum && meshsurvey.core.util.Geo.validLatLon(node.lat, node.lon)
        val hasName = node.longName != null || node.shortName != null
        val key = listOf(node.longName, node.shortName, role, if (hasPos) node.lat else null, if (hasPos) node.lon else null)
        // after Delete all the rows are gone: the replayed node database must be written again
        if (writtenNodesClear != store.clearCount) { writtenNodes.clear(); writtenNodesClear = store.clearCount }
        if ((!hasPos && !hasName) || writtenNodes[node.num] == key) return
        writtenNodes[node.num] = key
        val now = clock.wallMs()
        pendingNodeWrites[node.num] = {
            if (hasPos) store.upsertKnownNode(meshsurvey.core.model.KnownNode("meshtastic", meshsurvey.core.proto.MeshEnums.nodeId(node.num),
                node.longName ?: node.shortName, role, node.lat!!, node.lon!!, now, "nodedb"))
            if (hasName) store.upsertNodeName(node.num, node.longName, node.shortName, role, now)
        }
    }

    /** Node writes collected since the last tick, written together in one transaction (one commit per second at most). */
    private val pendingNodeWrites = LinkedHashMap<Long, () -> Unit>()

    private fun flushNodeWrites() {
        if (pendingNodeWrites.isEmpty()) return
        val nums = pendingNodeWrites.keys.toList(); val batch = pendingNodeWrites.values.toList(); pendingNodeWrites.clear()
        // a failed batch is not remembered as written, so the next replay tries again
        try { store.transaction { batch.forEach { it() } } } catch (e: Exception) { nums.forEach { writtenNodes.remove(it) }; throw e }
    }

    override fun onPacket(rx: ReceivedPacket) {
        val p = rx.packet
        if (p.from == radio.info.myNodeNum && p.portnum == meshsurvey.core.proto.Port.TELEMETRY)
            p.payload?.let { pl -> runCatching { meshsurvey.core.proto.MeshProto.decodeTelemetryDeviceMetrics(pl) }.getOrNull()?.let { updateMetrics(it) } }
        if (p.portnum == meshsurvey.core.proto.Port.POSITION && p.from != radio.info.myNodeNum)
            onPositionHeard?.let { cb -> p.payload?.let { pl -> runCatching { meshsurvey.core.proto.MeshProto.decodePositionInfo(pl) }.getOrNull()?.let { cb(p.from, it) } } }
        if (p.portnum == meshsurvey.core.proto.Port.NEIGHBORINFO && !p.viaMqtt) p.payload?.let { pl ->
            meshsurvey.core.topology.NeighbourReports.decode(p.from, pl, clock.wallMs())?.let { r ->
                runCatching { meshsurvey.core.topology.NeighbourReports.record(store::getMeta, store::setMeta, r, clock.wallMs()) }
                _dataVersion.value++
            }
        }
        logger.onPacket(rx, radio.info)
        ab.onPacket(rx)
        probes.onPacket(rx)
        reference.onPacket(rx, radio.info.myNodeNum, late = logger.isLate(rx))
        remoteAdmin.onPacket(rx)
        _stats.value = logger.stats
    }

    override fun onDebugText(text: String) { if (text.isNotBlank()) event("radio: ${text.take(160)}") }

    // ---------------- MeshCore (listen-only) ----------------

    override fun onMeshCoreRx(rx: meshsurvey.core.radio.MeshCore.RxPacket, phoneTimeMs: Long, duringSetup: Boolean) {
        logger.onMeshCore(rx, phoneTimeMs, radio.info)
        _stats.value = logger.stats
        probes.onMeshCoreRx(rx)
    }

    override fun onMeshCoreResponse(frame: ByteArray) = probes.onMeshCoreResponse(frame)

    override fun onMeshCoreNode(publicKeyHex: String, type: Int, name: String?, lat: Double?, lon: Double?, fromContacts: Boolean) {
        val pos = lat != null && lon != null && meshsurvey.core.util.Geo.validLatLon(lat, lon)
        store.upsertKnownNode(meshsurvey.core.model.KnownNode("meshcore", publicKeyHex, name, meshsurvey.core.radio.MeshCore.nodeType(type),
            if (pos) lat else null, if (pos) lon else null, clock.wallMs(), if (fromContacts) "contacts" else "advert"))
        if (name != null) publicKeyHex.take(8).let { pre ->
            val id = meshsurvey.core.radio.MeshCoreIds.fromPrefix(ByteArray(4) { i -> pre.substring(i * 2, i * 2 + 2).toInt(16).toByte() })
            store.upsertNodeName(id, name, null, meshsurvey.core.radio.MeshCore.nodeType(type), clock.wallMs())
        }
        _dataVersion.value++
    }

    override fun onMeshCoreContactPath(publicKeyHex: String, outPathLen: Int, outPath: ByteArray) {
        val hops = meshsurvey.core.topology.ContactPaths.hops(outPathLen, outPath) ?: return
        val now = clock.wallMs()
        runCatching { meshsurvey.core.topology.ContactPaths.record(store::getMeta, store::setMeta,
            meshsurvey.core.topology.ContactPaths.Path(publicKeyHex.lowercase(), hops, now), now) }
    }

    override fun onMeshCoreBattery(millivolts: Int) {
        val prev = _metrics.value
        _metrics.value = RadioMetrics(prev?.channelUtilPct, prev?.airUtilTxPct, clock.wallMs(), null, millivolts / 1000.0)
    }
}
