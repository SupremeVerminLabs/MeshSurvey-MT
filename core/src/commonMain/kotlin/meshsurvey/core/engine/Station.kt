package meshsurvey.core.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import meshsurvey.core.model.EquipmentProfile
import meshsurvey.core.model.Fix
import meshsurvey.core.preset.ConfigBackupStore
import meshsurvey.core.preset.MemoryBackupStore
import meshsurvey.core.store.SqlStore
import meshsurvey.core.util.Clock

/** State shared by every engine of one app instance. */
class SharedState(private val store: SqlStore) {
    private val _profiles = MutableStateFlow(store.profiles())
    val profiles: StateFlow<List<EquipmentProfile>> = _profiles
    fun refreshProfiles() { _profiles.value = store.profiles() }

    private val _rxOnly = MutableStateFlow(store.getMeta("rx_only") == "1")
    /**
     * RX-only: this app makes no transmissions at all (no tests, no temporary preset changes) on any radio.
     * Radios still transmit on their own (node info, telemetry, position, relaying) as configured in their firmware.
     */
    val rxOnly: StateFlow<Boolean> = _rxOnly
    fun setRxOnly(on: Boolean) { _rxOnly.value = on; store.setMeta("rx_only", if (on) "1" else "0") }

    // On unless explicitly switched off (user decision 2026-11-28: no switch in the UI any more; RX-only stays the master switch)
    private val _experimentalTx = MutableStateFlow(store.getMeta("experimental_tx") != "0")
    /**
     * Experimental transmit features (adaptive pings, beacon and its DM restart, observer DM answers, remote admin) are not yet
     * validated on hardware. On unless switched off (see the user decision above); RX-only still blocks everything.
     */
    val experimentalTx: StateFlow<Boolean> = _experimentalTx
    fun setExperimentalTx(on: Boolean) { _experimentalTx.value = on; store.setMeta("experimental_tx", if (on) "1" else "0") }
}

/**
 * All radios connected to this app. Each radio has its own [SurveyEngine] and logs as an independent receiver
 * (own sessions, own logging windows, own preset and equipment profile), into the same local database.
 * The station's position source (GPS, Windows location, fixed position, or one radio's GPS) applies to all of
 * them, since they are at the same place.
 */
class Station(
    val store: SqlStore,
    val clock: Clock,
    val edition: Edition = Edition.LITE,
    val appVersion: String = "0.1.0",
    val configBackups: ConfigBackupStore = MemoryBackupStore(),
    /**
     * Opens the separate database used by simulated radios. Simulated data never enters [store], so it cannot be
     * exported or shared as real measurements. Null = an in-memory-only simulation is not available on this platform.
     */
    private val simStoreFactory: (() -> SqlStore)? = null,
) {
    val shared = SharedState(store)
    val primary = SurveyEngine(store, clock, edition, appVersion, configBackups = configBackups, primary = true, shared = shared)
    private val _receivers = MutableStateFlow(listOf(primary))

    /** A radio's position broadcast heard by another connected radio carries its DOP and satellites: pass them on. */
    private fun wire(e: SurveyEngine) = e.apply {
        onPositionHeard = { from, pos -> _receivers.value.firstOrNull { it !== e && it.radio.info.myNodeNum == from }?.radioGps?.onQualityHeard(pos) }
    }
    init { wire(primary) }

    /** Passive sources of other protocols (APRS TNCs, LoRaWAN gateways, TAK, SDRs…), run beside the radios; off until started. */
    val sources = meshsurvey.core.sources.SourceHub(store, clock)
    val receivers: StateFlow<List<SurveyEngine>> = _receivers

    /** A new, unconnected engine for one more radio. There is no hard limit; see [SUGGESTED_RADIOS]. */
    fun addReceiver(): SurveyEngine {
        val e = wire(SurveyEngine(store, clock, edition, appVersion, configBackups = configBackups, primary = false, shared = shared))
        _receivers.value = _receivers.value + e
        return e
    }

    private var simStore: SqlStore? = null

    /** An engine for a simulated radio, writing only to the separate simulation database. */
    fun addSimulatedReceiver(): SurveyEngine {
        val f = simStoreFactory ?: throw IllegalStateException("Simulation is not available in this build")
        val sStore = simStore ?: f().also { simStore = it }
        val e = SurveyEngine(sStore, clock, edition, appVersion, primary = false, shared = SharedState(sStore))
        _receivers.value = _receivers.value + e
        return e
    }

    /** True for engines writing to the simulation database. */
    fun isSimulated(e: SurveyEngine) = e.store !== store

    /** Disconnects and forgets an additional receiver (the primary engine always stays). */
    fun removeReceiver(e: SurveyEngine) {
        if (e === primary) { e.disconnect(); return }
        e.disconnect()
        _receivers.value = _receivers.value - e
        // its link closes a moment later (after a preset restore): keep ticking it until then (review FN-05)
        if (e.isClosing) closing += e
    }
    private val closing = ArrayList<SurveyEngine>()

    /** Call about once per second. */
    fun tick() {
        // Every ready radio's link is watched for silent stalls (see SurveyEngine.linkWatch): with two radios a stall would be
        // scored as the other radio out-hearing this one, and with one radio as "passed through without hearing anything".
        _receivers.value.forEach { it.linkWatch = it.radio.isReady }
        // one failing receiver (a full disk, a bad state) must not stop the others, or the loop that calls this, for good
        _receivers.value.forEach { guarded { it.tick() } }
        closing.toList().forEach { e -> guarded { e.tick() }; if (!e.isClosing) closing.remove(e) }
        guarded { sources.tick() }
    }

    /** Ticks that threw since the app started, and the last message (for diagnostics); a throw is counted, not fatal. */
    var tickErrors = 0; private set
    var lastTickError: String? = null; private set

    private fun guarded(block: () -> Unit) {
        try { block() } catch (e: Exception) { tickErrors++; lastTickError = e.message ?: e::class.simpleName }
    }

    /** A position for the whole station: every receiver logs with it, except that a simulated position only reaches simulated radios (MET-11). */
    fun onFix(f: Fix) { _receivers.value.forEach { it.onFix(f) }; sources.onFix(f) }

    /** The position source changed (or stopped): every receiver forgets the last fix. */
    fun clearFix() { _receivers.value.forEach { it.clearFix() }; sources.clearFix() }

    fun onAppBackground() = _receivers.value.forEach { it.onAppBackground() }
    fun onAppForeground() = _receivers.value.forEach { it.onAppForeground() }

    /**
     * Turns RX-only on/off for every radio. Turning it on is a full STOP ([stopAllTransmissions]): running sessions end,
     * a beacon's DM restart and DM answers are disarmed, and sends still waiting in a link queue are dropped, so turning
     * RX-only off again re-enables nothing without a new action by the user (RF-05).
     */
    fun setRxOnly(on: Boolean) {
        shared.setRxOnly(on)
        if (on) stopAllTransmissions("RX-only mode turned on")
    }

    /** Something this app transmits on its own is running or armed: automated session, beacon restart, DM answers. */
    fun anySending(): Boolean = _receivers.value.any { e ->
        e.ab.state.autoRunning || e.ab.state.restartPin != null || e.reference.state.ackDms }

    /**
     * STOP: ends automated sessions (timed, adaptive, beacon), disarms beacon restarts, turns DM answers off and drops sends
     * still queued in a link on every radio, including one whose disconnect waits for a preset restore. Radios stay connected and keep logging. What a radio already accepted may still
     * be transmitted by its firmware.
     */
    fun stopAllTransmissions(reason: String = "stopped by user") {
        // also radios already removed but still connected while their preset restore finishes (Codex review of b3c1952)
        (_receivers.value + closing).distinct().forEach { stopRadio(it, reason) }
    }

    /**
     * The Dual page's Stop for one compared pair: the same as STOP on each of the two radios (automated sessions ended,
     * beacon restarts disarmed, DM answers off, queued sends dropped). Other radios, and the other pair, are not affected.
     */
    fun stopPair(a: SurveyEngine, b: SurveyEngine, reason: String = "stopped by user (Dual)") {
        listOf(a, b).distinct().forEach { stopRadio(it, reason) }
    }

    private fun stopRadio(e: SurveyEngine, reason: String) {
        e.radio.revokeTransmissions()               // queued but unwritten sends are dropped (RF-01)
        e.ab.stop(reason)                           // also disarms an armed beacon restart, running or not
        e.probes.stopActive("Active stopped: $reason")
        if (e.reference.state.ackDms) e.reference.setAckDms(false)
    }

    /** Is any radio connected or reconnecting? (keeps Android's foreground service alive) */
    fun anyWanted(): Boolean = _receivers.value.any { it.connectionWanted.value }

    companion object {
        /**
         * How many radios the connection screen offers at once. Each radio is its own engine, and nothing in the code stops
         * a fifth, but four is what holds up in the field: it fills both Compare pairs (Compare pairs radios of one protocol, one MeshCore pair and one Meshtastic pair), Android
         * phones keep four Bluetooth LE links steady where more start to drop, and on Windows each Bluetooth radio runs its
         * own helper process. USB radios do not use Bluetooth, so a Windows base station can go past four with them.
         */
        const val SUGGESTED_RADIOS = 4
    }
}
