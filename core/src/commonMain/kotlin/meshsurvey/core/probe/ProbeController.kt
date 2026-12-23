package meshsurvey.core.probe

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import meshsurvey.core.model.Fix
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.MeshPacketRx
import meshsurvey.core.proto.Port
import meshsurvey.core.radio.MeshCore
import meshsurvey.core.radio.MeshCoreTx
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioClient
import meshsurvey.core.radio.ReceivedPacket
import meshsurvey.core.store.SqlStore
import meshsurvey.core.util.Clock
import meshsurvey.core.util.toHex
import kotlin.math.cos
import kotlin.math.floor
import kotlin.random.Random

/**
 * How freely Active sends. LIBERAL (default): MeshMapper's fastest — every 15 s, also while standing still, no square skipped.
 * CONSERVATIVE: every 30 s, only after moving 25 m, squares already heard skipped. CUSTOM: the user changed a value.
 */
enum class ActiveProfile(val label: String, val intervalS: Int, val minDistanceM: Int, val smartPinging: Boolean) {
    LIBERAL("Liberal", 15, 0, false),
    CONSERVATIVE("Conservative", 30, 25, true),
    CUSTOM("Custom", 30, 25, true);
}

data class ProbeState(
    val protocol: MeshProtocol? = null,
    /** MeshCore: #wardriving slot; Meshtastic: "meshsurvey" channel slot. Null = not set up (yet). */
    val channelSlot: Int? = null,
    /** An empty slot the channel could be added to, after the user confirms. */
    val freeSlot: Int? = null,
    val channelNote: String? = null,
    /** Active mode is running (MeshMapper's "Hybrid": TX ping and discovery alternating each interval). */
    val active: Boolean = false,
    /** Live status, MeshMapper-style: "Next ping 12 s", "Listening 5 s", "Deferred …", "Skipped …". */
    val activeNote: String? = null,
    val profile: ActiveProfile = ActiveProfile.LIBERAL,
    val intervalS: Int = ActiveProfile.LIBERAL.intervalS,
    /** 0 = also send while standing still. */
    val minDistanceM: Int = ActiveProfile.LIBERAL.minDistanceM,
    /** MeshCore: add #wardriving to an empty slot when the radio connects (kept on the radio). */
    val autoChannel: Boolean = false,
    val recent: List<ProbeResult> = emptyList(),
    val message: String? = null,
    val shareCoordinates: Boolean = false,
    val traceTarget: String? = null,
    /** Active holds a ping due in a square that already has a heard probe of this protocol from the last [ProbeController.SMART_RECENT_MS]. */
    val smartPinging: Boolean = ActiveProfile.LIBERAL.smartPinging,
    /** MeshCore: echoes and discovery answers at or above [ProbeMatch.STRONG_RSSI] dBm are dropped (a car-mounted repeater). */
    val rssiFilter: Boolean = true,
    /** MeshCore: public key (hex) of the user's own vehicle repeater, or null. */
    val carpeater: String? = null,
    /** Smart pinging's recency window in hours: a square counts as covered for this long after a heard probe. */
    val smartRecentH: Int = (ProbeController.SMART_RECENT_MS / 3600_000).toInt(),
    /** Active's decisions this run, newest last, in memory only: sends, skips, deferrals, waits and the stop. Never failed pings. */
    val activeLog: List<ActivePreview.Event> = emptyList(),
)

/**
 * Active probing for one radio (MeshCore like MeshMapper; Meshtastic traceroute and private-channel pings). Every probe
 * needs the experimental-transmit switch, a ready radio and no transmit block (RX-only, Stop, open preset test, A/B run);
 * each send also carries a [meshsurvey.core.radio.TxPermit], so RX-only and Stop drop anything still queued.
 */
class ProbeController(
    private val store: SqlStore,
    private val radio: RadioClient,
    private val clock: Clock,
    private val fix: () -> Fix?,
    private val sessionId: () -> String?,
    private val experimentalAllowed: () -> Boolean,
    private val blocked: () -> String? = { null },
    private val random: Random = Random.Default,
    /** Called when a stored probe changed (the map reloads its layers). */
    private val onStored: () -> Unit = {},
) {
    companion object {
        /** Minimum gap between any two probes this app starts on one radio. */
        const val MIN_GAP_MS = 5_000L
        /** Active intervals offered (MeshMapper: 15, 30 or 60 s). */
        val INTERVALS_S = listOf(15, 30, 60)
        val MIN_DISTANCES_M = listOf(0, 25, 50, 100)
        /** Meshtastic floods the whole mesh with its rebroadcast rules: never more often than this. */
        const val MESHTASTIC_MIN_INTERVAL_S = 30
        fun effectiveIntervalS(p: MeshProtocol, s: Int): Int =
            if (p == MeshProtocol.MESHTASTIC) maxOf(s, MESHTASTIC_MIN_INTERVAL_S) else maxOf(s, INTERVALS_S.first())
        /** Not moving (MeshMapper): staying inside this circle for [ACTIVE_IDLE_MS] stops Active. */
        const val IDLE_RADIUS_M = 150.0
        const val PROFILE_KEY = "probe_active_profile"
        const val INTERVAL_KEY = "probe_active_interval"
        const val MIN_DISTANCE_KEY = "probe_active_min_distance"
        const val AUTO_CHANNEL_KEY = "probe_auto_channel"
        /** Meshtastic firmware throttles traceroutes; never ask more often than this. */
        const val TRACEROUTE_GAP_MS = 30_000L
        /** Active ends after this long, after this long without moving, or after this many probes. */
        const val ACTIVE_MAX_MS = 2 * 3600_000L
        const val ACTIVE_IDLE_MS = 30 * 60_000L
        const val ACTIVE_MAX_PROBES = 1000
        /** MeshMapper's smart-pinging square, about 300 m. */
        const val SQUARE_M = 300.0
        const val SHARE_COORDS_KEY = "probe_share_coordinates"
        /** Smart pinging: a heard probe younger than this marks its square as covered (MeshMapper does not publish its window). */
        const val SMART_RECENT_MS = 24 * 3600_000L
        const val SMART_KEY = "probe_smart_pinging"
        const val RSSI_FILTER_KEY = "probe_rssi_filter"
        const val CARPEATER_KEY = "probe_carpeater"
        const val SMART_RECENT_KEY = "probe_smart_recent_h"
        /** Recency windows offered for smart pinging (24 h is the long-standing default). */
        val SMART_RECENT_OPTIONS_H = listOf(6, 12, 24, 48, 72, 168)
        const val ACTIVE_LOG_MAX = 60
    }

    private val _state = MutableStateFlow(loadSettings(ProbeState(
        shareCoordinates = store.getMeta(SHARE_COORDS_KEY) == "1",
        rssiFilter = store.getMeta(RSSI_FILTER_KEY) != "0",
        carpeater = store.getMeta(CARPEATER_KEY)?.ifEmpty { null },
        autoChannel = false,   // per radio: read once a MeshCore radio is connected (autoChannelOn)
        smartRecentH = store.getMeta(SMART_RECENT_KEY)?.toIntOrNull()?.takeIf { it in SMART_RECENT_OPTIONS_H }
            ?: (SMART_RECENT_MS / 3600_000).toInt(),
    )))

    private fun loadSettings(s: ProbeState): ProbeState {
        val profile = store.getMeta(PROFILE_KEY)?.let { n -> ActiveProfile.entries.firstOrNull { it.name == n } } ?: ActiveProfile.LIBERAL
        return if (profile == ActiveProfile.CUSTOM) s.copy(profile = profile,
            intervalS = store.getMeta(INTERVAL_KEY)?.toIntOrNull()?.takeIf { it in INTERVALS_S } ?: profile.intervalS,
            minDistanceM = store.getMeta(MIN_DISTANCE_KEY)?.toIntOrNull()?.takeIf { it in MIN_DISTANCES_M } ?: profile.minDistanceM,
            smartPinging = store.getMeta(SMART_KEY)?.let { it != "0" } ?: profile.smartPinging)
        else s.copy(profile = profile, intervalS = profile.intervalS, minDistanceM = profile.minDistanceM, smartPinging = profile.smartPinging)
    }
    val state: StateFlow<ProbeState> = _state

    private class Pending(var result: ProbeResult, val deadlineMono: Long)
    private val pending = LinkedHashMap<String, Pending>()
    private var lastProbeMono = Long.MIN_VALUE / 2
    private var lastFloodMono = Long.MIN_VALUE / 2
    private var lastTracerouteMono = Long.MIN_VALUE / 2

    // MeshCore channel table, read on demand.
    private val mcChannels = HashMap<Int, MeshCoreTx.ChannelInfo>()
    private var mcReadMono: Long? = null

    // Active
    private var activeStartMono = 0L
    private var activeProbes = 0
    private var lastActiveMono = Long.MIN_VALUE / 2
    /** Which probe the next interval sends: the flood ping first, then discovery (MeshCore) or a traceroute (Meshtastic, with a target). */
    private var nextIsFlood = true
    private var idleAnchor: Fix? = null
    private var idleSinceMono = 0L
    private val lastFixOfKind = HashMap<ProbeKind, Fix>()

    // MeshCore channel set-up on connect, once per connection
    private var autoChecked = false
    /** The Meshtastic channel was known before the connection dropped: look it up again once the radio is ready. */
    private var recheck = false
    private var autoAddPending = false

    private fun publish(f: (ProbeState) -> ProbeState) { _state.value = f(_state.value) }
    private fun say(m: String): String { publish { it.copy(message = m) }; return m }

    // ------------------------------------------------------------------ settings

    fun setShareCoordinates(on: Boolean) {
        store.setMeta(SHARE_COORDS_KEY, if (on) "1" else "0")
        publish { it.copy(shareCoordinates = on) }
    }

    fun setActiveProfile(p: ActiveProfile) {
        store.setMeta(PROFILE_KEY, p.name)
        if (p == ActiveProfile.CUSTOM) { publish { it.copy(profile = p) }; saveCustom(); return }
        publish { it.copy(profile = p, intervalS = p.intervalS, minDistanceM = p.minDistanceM, smartPinging = p.smartPinging) }
    }

    private fun saveCustom() {
        val s = _state.value
        store.setMeta(PROFILE_KEY, ActiveProfile.CUSTOM.name)
        store.setMeta(INTERVAL_KEY, s.intervalS.toString())
        store.setMeta(MIN_DISTANCE_KEY, s.minDistanceM.toString())
        store.setMeta(SMART_KEY, if (s.smartPinging) "1" else "0")
    }

    /** Changing one value makes the profile Custom (the values are kept). */
    fun setInterval(s: Int) { if (s !in INTERVALS_S) return; publish { it.copy(intervalS = s, profile = ActiveProfile.CUSTOM) }; saveCustom() }
    fun setMinDistance(m: Int) { if (m !in MIN_DISTANCES_M) return; publish { it.copy(minDistanceM = m, profile = ActiveProfile.CUSTOM) }; saveCustom() }
    fun setSmartPinging(on: Boolean) { publish { it.copy(smartPinging = on, profile = ActiveProfile.CUSTOM) }; saveCustom() }
    /** How long a heard square stays covered for smart pinging. Not part of the pacing profiles. */
    fun setSmartRecentH(h: Int) { if (h !in SMART_RECENT_OPTIONS_H) return; store.setMeta(SMART_RECENT_KEY, h.toString()); publish { it.copy(smartRecentH = h) } }

    /**
     * "Add #wardriving automatically" is kept per radio, by its public key: turning it on for one MeshCore radio never makes
     * the app write the channel into another radio that connects later (review S1). The old shared key is no longer read.
     */
    private fun autoChannelKey(): String? =
        radio.info.publicKeyHex?.takeIf { radio.protocol == MeshProtocol.MESHCORE && it.isNotEmpty() }?.let { "$AUTO_CHANNEL_KEY:$it" }
    private fun autoChannelOn(): Boolean = autoChannelKey()?.let { store.getMeta(it) == "1" } ?: false

    /** For the connected MeshCore radio only; does nothing when no MeshCore radio is identified. */
    fun setAutoChannel(on: Boolean) {
        val key = autoChannelKey() ?: return
        store.setMeta(key, if (on) "1" else "0")
        publish { it.copy(autoChannel = on) }
    }

    fun setRssiFilter(on: Boolean) {
        store.setMeta(RSSI_FILTER_KEY, if (on) "1" else "0")
        publish { it.copy(rssiFilter = on) }
    }

    /** [keyHex]: the user's own vehicle repeater (public key, hex), or null for none. */
    fun setCarpeater(keyHex: String?) {
        val k = keyHex?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it.all { c -> c in "0123456789abcdef" } }
        store.setMeta(CARPEATER_KEY, k ?: "")
        publish { it.copy(carpeater = k) }
    }

    private fun echoFilter() = _state.value.let { ProbeMatch.Filter(it.rssiFilter, it.carpeater) }

    /** MeshCore: a repeater hash (hex, exactly 1 byte = 2 digits); Meshtastic: a node as "!xxxxxxxx". Only stages it; nothing is sent. */
    fun setTraceTarget(t: String?) = publish { it.copy(traceTarget = t?.trim()?.ifEmpty { null }) }

    // ------------------------------------------------------------------ channel set-up

    /** Looks up the channel the probes need on the radio, and an empty slot to add it to if it is missing. */
    fun checkChannel() {
        autoChecked = true
        when (radio.protocol) {
            MeshProtocol.MESHCORE -> {
                mcChannels.clear()
                mcReadMono = clock.monotonicMs()
                publish { it.copy(protocol = MeshProtocol.MESHCORE, channelNote = "reading the radio's channels…") }
                if (!radio.mcReadChannels()) publish { it.copy(channelNote = "radio not ready") }
            }
            MeshProtocol.MESHTASTIC -> {
                val idx = radio.meshSurveyChannelIndex()
                val free = radio.freeChannelSlot()
                publish { it.copy(protocol = MeshProtocol.MESHTASTIC, channelSlot = idx, freeSlot = if (idx == null) free else null,
                    channelNote = when {
                        idx != null -> "private channel \"${RadioClient.MESHSURVEY_CHANNEL}\" in slot $idx"
                        radio.channelSlots.isEmpty() -> "channel list not received yet"
                        !radio.channelListComplete -> "the radio listed only ${radio.channelSlots.size} of 8 channel slots; " +
                            "reconnect it to read them all before a channel is added"
                        free == null -> "no free channel slot (1–7) on this radio"
                        else -> "needs its private channel \"${RadioClient.MESHSURVEY_CHANNEL}\" (slot $free is free)"
                    }) }
            }
        }
    }

    /** The user confirmed adding the channel to [ProbeState.freeSlot]. Never replaces a used slot. */
    fun addChannel(): String {
        val slot = _state.value.freeSlot ?: return say("No free slot to add the channel to")
        return when (radio.protocol) {
            MeshProtocol.MESHCORE -> {
                if (mcChannels[slot]?.isEmpty != true) return say("Slot $slot is not empty any more; check again")
                if (!radio.mcAddWardrivingChannel(slot)) return say("Radio not ready")
                publish { it.copy(freeSlot = null, channelNote = "adding ${MeshCoreTx.WARDRIVING_NAME} in slot $slot…") }
                say("Adding ${MeshCoreTx.WARDRIVING_NAME} to slot $slot")
            }
            MeshProtocol.MESHTASTIC -> {
                val psk = ByteArray(32).also { random.nextBytes(it) }
                val added = radio.addMeshSurveyChannel(psk) ?: return say("Could not add the channel (radio not ready or no free slot)")
                publish { it.copy(freeSlot = null, channelNote = "added \"${RadioClient.MESHSURVEY_CHANNEL}\" in slot $added; re-reading settings…") }
                say("Added private channel \"${RadioClient.MESHSURVEY_CHANNEL}\" in slot $added")
            }
        }
    }

    private fun onChannelInfo(c: MeshCoreTx.ChannelInfo) {
        mcChannels[c.index] = c
        if (mcChannels.size >= radio.mcMaxChannels) settleMeshCoreChannels()
    }

    private fun settleMeshCoreChannels() {
        mcReadMono = null
        val wd = mcChannels.values.filter { it.isWardriving }.minByOrNull { it.index }
        val free = mcChannels.values.filter { it.isEmpty }.minByOrNull { it.index }?.index
        val auto = autoChannelOn()
        publish { it.copy(autoChannel = auto, channelSlot = wd?.index, freeSlot = if (wd == null) free else null, channelNote = when {
            wd != null -> "${MeshCoreTx.WARDRIVING_NAME} in slot ${wd.index}"
            mcChannels.isEmpty() -> "the radio did not list its channels"
            free == null -> "no empty channel slot on this radio"
            else -> "needs ${MeshCoreTx.WARDRIVING_NAME} (slot $free is empty)"
        }) }
        // MeshMapper's channel set-up: create #wardriving (or reuse it). Only into an empty slot; never on RX-only/Stop.
        if (autoAddPending && wd == null && free != null && auto && experimentalAllowed() && radio.transmitBlock() == null) addChannel()
        autoAddPending = false
    }

    // ------------------------------------------------------------------ probes

    /** Why a probe cannot be sent now, or null. */
    fun blockReason(minGapMs: Long = MIN_GAP_MS): String? {
        val wait = minGapMs - (clock.monotonicMs() - lastProbeMono)
        return when {
            !experimentalAllowed() -> "Experimental transmit features are turned off"
            !radio.isReady -> "The radio is not ready"
            radio.transmitBlock() != null -> radio.transmitBlock()
            blocked() != null -> blocked()
            wait > 0 -> "Wait ${(wait + 999) / 1000} s between probes"
            else -> null
        }
    }

    /** MeshCore: #wardriving TX ping. Meshtastic: a ping on the private channel. */
    fun ping(): String = when (radio.protocol) {
        MeshProtocol.MESHCORE -> mcPing()
        MeshProtocol.MESHTASTIC -> channelPing()
    }

    private fun mcPing(): String {
        blockReason()?.let { return say(it) }
        val slot = _state.value.channelSlot ?: return say("Set up the ${MeshCoreTx.WARDRIVING_NAME} channel first")
        val tag = hexTag()
        val f = fix()
        val text = if (_state.value.shareCoordinates && f != null) MeshCoreTx.pingText(tag, f.lat, f.lon) else MeshCoreTx.pingText(tag)
        if (!radio.sendMcRadiating(MeshCoreTx.sendChannelText(slot, clock.wallMs() / 1000, text), "TX ping", onCancelled = { notSent(tag.toString()) })) return say("TX ping refused")
        start(ProbeKind.MC_PING, tag, null, f)
        lastFloodMono = clock.monotonicMs()
        return say("TX ping sent; listening ${ProbeKind.MC_PING.timeoutMs / 1000} s for repeaters")
    }

    private fun channelPing(): String {
        blockReason()?.let { return say(it) }
        if (radio.meshSurveyChannelIndex() == null) return say("Set up the private \"${RadioClient.MESHSURVEY_CHANNEL}\" channel first")
        val tag = hexTag()
        val id = radio.sendChannelProbe((MeshCoreTx.PING_PREFIX + tag).encodeToByteArray()) ?: return say("Channel ping refused")
        start(ProbeKind.MT_CHANNEL, id.toString(), null, fix())
        lastFloodMono = clock.monotonicMs()
        return say("Channel ping sent; waiting for a neighbour to repeat it")
    }

    /** MeshCore zero-hop discovery: nearby repeaters and room servers answer with their SNR both ways. */
    fun discover(): String {
        if (radio.protocol != MeshProtocol.MESHCORE) return say("Discovery is a MeshCore feature")
        blockReason()?.let { return say(it) }
        val tag = random.nextLong(1, 0xffffffffL)
        if (!radio.sendMcRadiating(MeshCoreTx.discoveryRequest(tag), "discovery", onCancelled = { notSent(tag.toString()) })) return say("Discovery refused")
        start(ProbeKind.MC_DISCOVER, tag.toString(), null, fix())
        return say("Discovery sent; listening ${ProbeKind.MC_DISCOVER.timeoutMs / 1000} s")
    }

    /** MeshCore: zero-hop trace through one repeater (hash hex). Meshtastic: traceroute to one node ("!xxxxxxxx"). */
    fun trace(target: String? = _state.value.traceTarget): String {
        val t = target?.trim()?.ifEmpty { null } ?: return say("Pick a trace target first")
        return when (radio.protocol) {
            MeshProtocol.MESHCORE -> {
                // one byte only: a longer key would be sent as a path of 1-byte hops (toolkit M1); never shortened
                val hash = when (val c = meshsurvey.core.map.TraceInput.meshCore(t)) {
                    is meshsurvey.core.map.TraceInput.Check.Refused -> return say(c.reason)
                    is meshsurvey.core.map.TraceInput.Check.Ok -> parseHex(c.hashHex)!!
                }
                blockReason()?.let { return say(it) }
                val tag = random.nextLong(1, 0xffffffffL)
                if (!radio.sendMcRadiating(MeshCoreTx.traceRequest(tag, hash), "trace", onCancelled = { notSent(tag.toString()) })) return say("Trace refused")
                start(ProbeKind.MC_TRACE, tag.toString(), hash.toHex(), fix())
                say("Trace sent to repeater ${hash.toHex()}")
            }
            MeshProtocol.MESHTASTIC -> {
                val node = parseNode(t) ?: return say("Enter the node as !xxxxxxxx")
                val wait = TRACEROUTE_GAP_MS - (clock.monotonicMs() - lastTracerouteMono)
                if (wait > 0) return say("Traceroutes are at least ${TRACEROUTE_GAP_MS / 1000} s apart: wait ${(wait + 999) / 1000} s")
                blockReason()?.let { return say(it) }
                val id = radio.sendTraceroute(node) ?: return say("Traceroute refused")
                lastTracerouteMono = clock.monotonicMs()
                start(ProbeKind.MT_TRACEROUTE, id.toString(), nodeLabel(node), fix())
                say("Traceroute sent to ${nodeLabel(node)}")
            }
        }
    }

    private fun start(kind: ProbeKind, key: String, target: String?, f: Fix?) {
        val now = clock.monotonicMs()
        lastProbeMono = now
        val r = ProbeResult(
            id = "${clock.wallMs()}-${hexTag()}", sessionId = sessionId(), radioNode = radio.info.myNodeNum, kind = kind,
            sentMs = clock.wallMs(), lat = f?.lat, lon = f?.lon, accuracyM = f?.accuracyM, target = target,
            outcome = ProbeOutcome.PENDING, detail = null, heard = emptyList(), matchKey = key,
        )
        pending[key] = Pending(r, now + kind.timeoutMs)
        store.insertProbe(r); onStored()
        if (_state.value.active) activeProbes++
        f?.let { lastFixOfKind[kind] = it }
        showRecent(r)
    }

    /**
     * A probe whose send was withdrawn before it reached the radio (STOP, RX-only) never went out: it is dropped, so its
     * timeout does not save a false "nothing heard" point. Meshtastic sends report it by packet id.
     */
    fun notSent(key: String) {
        val p = pending.remove(key) ?: return
        store.deleteProbe(p.result.id); onStored()
    }
    fun onTransmitCancelled(packetId: Long) = notSent(packetId.toString())

    private fun update(key: String, f: (ProbeResult) -> ProbeResult, finish: Boolean = false) {
        val p = pending[key] ?: return
        p.result = f(p.result)
        if (finish) { pending.remove(key); store.insertProbe(p.result); onStored() }
        showRecent(p.result)
    }

    private fun showRecent(r: ProbeResult) = publish { s -> s.copy(recent = (listOf(r) + s.recent.filter { it.id != r.id }).take(30)) }

    // ------------------------------------------------------------------ answers

    fun onMeshCoreRx(rx: MeshCore.RxPacket) {
        val now = clock.monotonicMs()
        pending.entries.filter { it.value.result.kind == ProbeKind.MC_PING && now <= it.value.deadlineMono }.map { it.key }.forEach { key ->
            val h = ProbeMatch.echo(rx, key, echoFilter()) ?: return@forEach
            update(key, { r -> r.copy(heard = ProbeMatch.merge(r.heard, h)) })
        }
    }

    fun onMeshCoreResponse(f: ByteArray) {
        when (f[0].toInt() and 0xff) {
            MeshCoreTx.RESP_CHANNEL_INFO -> MeshCoreTx.decodeChannelInfo(f)?.let(::onChannelInfo)
            MeshCore.RESP_OK -> if (_state.value.channelNote?.startsWith("adding ") == true) checkChannel()
            MeshCoreTx.PUSH_CONTROL_DATA -> MeshCoreTx.decodeDiscovery(f)?.let { d ->
                val key = d.tag.toString()
                if (pending[key]?.result?.kind != ProbeKind.MC_DISCOVER) return@let
                if (!ProbeMatch.keepDiscovery(d.keyHex, d.rssi, echoFilter())) return@let
                update(key, { r -> r.copy(heard = ProbeMatch.merge(r.heard,
                    ProbeHeard(ProbeMatch.mcId(d.keyHex), snr = d.snr, rssi = d.rssi, hops = 0, remoteSnr = d.remoteSnr))) })
            }
            MeshCoreTx.PUSH_TRACE_DATA -> MeshCoreTx.decodeTrace(f)?.let { t ->
                val key = t.tag.toString()
                if (pending[key]?.result?.kind != ProbeKind.MC_TRACE) return@let
                val out = t.hopSnr.firstOrNull()
                val heard = t.pathHex.mapIndexed { i, h -> ProbeHeard("mc:$h", snr = if (i == t.pathHex.lastIndex) t.finalSnr else null, hops = 0, remoteSnr = t.hopSnr.getOrNull(i)) }
                update(key, { r -> r.copy(outcome = ProbeOutcome.HEARD, heard = heard,
                    detail = "via ${t.pathHex.joinToString(",")}: ${out?.let { fmt1(it) } ?: "?"} dB there, ${fmt1(t.finalSnr)} dB back") }, finish = true)
            }
        }
    }

    fun onPacket(rx: ReceivedPacket) {
        val p = rx.packet
        val key = p.requestId?.toString() ?: return
        val pend = pending[key] ?: return
        when (pend.result.kind) {
            ProbeKind.MT_TRACEROUTE -> when (p.portnum) {
                Port.TRACEROUTE -> onTraceroute(key, p)
                Port.ROUTING -> {
                    val reason = runCatching { MeshProto.decodeRouting(p.payload ?: ByteArray(0)).errorReason }.getOrNull() ?: return
                    if (reason != 0) update(key, { it.copy(outcome = ProbeOutcome.FAILED, detail = MeshEnums.routingError(reason)) }, finish = true)
                }
            }
            ProbeKind.MT_CHANNEL -> if (p.portnum == Port.ROUTING) {
                val reason = runCatching { MeshProto.decodeRouting(p.payload ?: ByteArray(0)).errorReason }.getOrNull() ?: return
                // Implicit ACK: our own radio reports error NONE once it hears a neighbour rebroadcast the ping.
                if (reason == 0) update(key, { it.copy(outcome = ProbeOutcome.HEARD, heard = listOf(ProbeHeard("mt:neighbour", repeated = true))) }, finish = true)
                else update(key, { it.copy(outcome = ProbeOutcome.NONE, detail = "not repeated (${MeshEnums.routingError(reason)})") }, finish = true)
            }
            else -> {}
        }
    }

    private fun onTraceroute(key: String, p: MeshPacketRx) {
        val rd = runCatching { MeshProto.decodeRouteDiscovery(p.payload ?: ByteArray(0)) }.getOrNull() ?: return
        val towards = rd.route.mapIndexed { i, n -> ProbeHeard("mt:" + nodeLabel(n), snr = rd.snrTowards.getOrNull(i)?.takeIf { it > -32 }, hops = i + 1) }
        val dest = ProbeHeard("mt:" + nodeLabel(p.from), snr = rd.snrTowards.getOrNull(rd.route.size)?.takeIf { it > -32 },
            hops = rd.route.size + 1, remoteSnr = rd.snrBack.lastOrNull()?.takeIf { it > -32 })
        val detail = buildString {
            append(if (rd.route.isEmpty()) "direct" else "${rd.route.size} hop${if (rd.route.size == 1) "" else "s"} via ${rd.route.joinToString(" → ") { nodeLabel(it) }}")
            rd.snrTowards.lastOrNull()?.takeIf { it > -32 }?.let { append(" · ${fmt1(it)} dB there") }
            if (rd.routeBack.isNotEmpty()) append(" · back via ${rd.routeBack.joinToString(" → ") { nodeLabel(it) }}")
            rd.snrBack.lastOrNull()?.takeIf { it > -32 }?.let { append(" · ${fmt1(it)} dB back") }
        }
        update(key, { it.copy(outcome = ProbeOutcome.HEARD, heard = towards + dest, detail = detail) }, finish = true)
    }

    // ------------------------------------------------------------------ timing

    /** About once per second. */
    fun tick() {
        val now = clock.monotonicMs()
        mcReadMono?.let { if (now - it > 4_000) settleMeshCoreChannels() }
        pending.entries.filter { now > it.value.deadlineMono }.map { it.key }.forEach { key ->
            update(key, { r ->
                if (r.heard.isNotEmpty()) r.copy(outcome = ProbeOutcome.HEARD)
                else r.copy(outcome = ProbeOutcome.NONE, detail = when (r.kind) {
                    ProbeKind.MC_PING -> "no repeater echoed it"
                    ProbeKind.MC_DISCOVER -> "no repeater answered"
                    ProbeKind.MT_CHANNEL -> "no neighbour repeated it"
                    else -> "no answer within ${r.kind.timeoutMs / 1000} s"
                })
            }, finish = true)
        }
        autoChannelStep()
        if (_state.value.active) activeStep(now)
    }

    /**
     * The connection went away: slots belong to the radio they were read from. The next one may be a different radio, where the
     * same slot is someone's private channel, so nothing is sent until its own list has been read.
     */
    fun onRadioState(state: meshsurvey.core.radio.RadioState) {
        // the auto-add switch shown is this radio's own (S1)
        val auto = state == meshsurvey.core.radio.RadioState.READY && autoChannelOn()
        if (_state.value.autoChannel != auto) publish { it.copy(autoChannel = auto) }
        if (state == meshsurvey.core.radio.RadioState.READY) return
        autoChecked = false; autoAddPending = false; mcReadMono = null; mcChannels.clear()
        val s = _state.value
        if (s.channelSlot == null && s.freeSlot == null) return
        recheck = true
        publish { it.copy(channelSlot = null, freeSlot = null) }
    }

    /** MeshCore: once per connection, when sending is allowed, read the channels; add #wardriving only if the user turned that on. */
    private fun autoChannelStep() {
        if (!radio.isReady) { autoChecked = false; autoAddPending = false; return }
        if (recheck && radio.protocol == MeshProtocol.MESHTASTIC) { recheck = false; checkChannel(); return }   // local list, no traffic
        if (autoChecked || radio.protocol != MeshProtocol.MESHCORE) return
        if (!experimentalAllowed() || radio.transmitBlock() != null || blocked() != null) return
        autoAddPending = true
        checkChannel()
    }

    // ------------------------------------------------------------------ Active (MeshMapper's Hybrid mode)

    fun startActive(): String {
        blockReason(0)?.let { return say(it) }
        if (_state.value.channelSlot == null) return say(when (radio.protocol) {
            MeshProtocol.MESHCORE -> "Set up the ${MeshCoreTx.WARDRIVING_NAME} channel first"
            MeshProtocol.MESHTASTIC -> "Set up the private \"${RadioClient.MESHSURVEY_CHANNEL}\" channel first"
        })
        val now = clock.monotonicMs()
        activeStartMono = now; activeProbes = 0; lastActiveMono = Long.MIN_VALUE / 2; nextIsFlood = true
        idleAnchor = fix(); idleSinceMono = now; lastFixOfKind.clear()
        publish { it.copy(active = true, activeNote = "starting", activeLog = emptyList()) }
        val st = _state.value
        return say("Active on (${st.profile.label}): a probe every ${effectiveIntervalS(radio.protocol, st.intervalS)} s" +
            (if (st.minDistanceM > 0) " after moving ${st.minDistanceM} m" else "") + "; ends after 2 h or 30 min without moving")
    }

    fun stopActive(reason: String = "Active stopped") {
        if (!_state.value.active) return
        logActive(ActivePreview.Type.STOPPED, null, reason)
        publish { it.copy(active = false, activeNote = null) }
        say(reason)
    }

    private fun note(n: String) = publish { it.copy(activeNote = n) }

    /** Adds one decision to [ProbeState.activeLog]; a hold that repeats every second while unchanged stays one event. */
    private fun logActive(type: ActivePreview.Type, kind: ProbeKind?, detail: String) {
        val now = clock.wallMs(); val f = fix()
        publish { s ->
            val last = s.activeLog.lastOrNull()
            val log = if (type != ActivePreview.Type.SENT && last != null && last.type == type && last.detail == detail)
                s.activeLog.dropLast(1) + last.copy(lastMs = now)
            else (s.activeLog + ActivePreview.Event(type, kind, now, now, f?.lat, f?.lon, detail)).takeLast(ACTIVE_LOG_MAX)
            s.copy(activeLog = log)
        }
    }

    private fun activeStep(now: Long) {
        val f = fix()
        // not moving = staying inside a 150 m circle (MeshMapper's auto-stop after idle)
        if (f != null) {
            val a = idleAnchor
            if (a == null || distanceM(a, f) > IDLE_RADIUS_M) { idleAnchor = f; idleSinceMono = now }
        }
        val stopWhy = when {
            !experimentalAllowed() -> "Active stopped: experimental transmit features were turned off"
            radio.transmitBlock() != null -> "Active stopped: ${radio.transmitBlock()}"
            blocked() != null -> "Active stopped: ${blocked()}"
            !radio.isReady -> "Active stopped: the radio is not ready"
            now - activeStartMono > ACTIVE_MAX_MS -> "Active ended after 2 h"
            now - idleSinceMono > ACTIVE_IDLE_MS -> "Active stopped: not moving for 30 min"
            activeProbes >= ACTIVE_MAX_PROBES -> "Active stopped after $ACTIVE_MAX_PROBES probes"
            else -> null
        }
        if (stopWhy != null) { stopActive(stopWhy); return }
        // listening window of the last probe
        pending.values.filter { it.result.kind == ProbeKind.MC_PING || it.result.kind == ProbeKind.MC_DISCOVER || it.result.kind == ProbeKind.MT_CHANNEL }
            .maxByOrNull { it.deadlineMono }?.let { p ->
                val left = p.deadlineMono - now
                if (left > 0) { note("Listening ${(left + 999) / 1000} s"); return }
            }
        val st = _state.value
        val mc = radio.protocol == MeshProtocol.MESHCORE
        val wantTrace = !mc && st.traceTarget != null && now - lastTracerouteMono >= TRACEROUTE_GAP_MS
        val kind = when {
            nextIsFlood -> if (mc) ProbeKind.MC_PING else ProbeKind.MT_CHANNEL
            mc -> ProbeKind.MC_DISCOVER
            wantTrace -> ProbeKind.MT_TRACEROUTE
            else -> ProbeKind.MT_CHANNEL
        }
        val word = when (kind) { ProbeKind.MC_DISCOVER -> "disc"; ProbeKind.MT_TRACEROUTE -> "trace"; else -> "ping" }
        val wait = effectiveIntervalS(radio.protocol, st.intervalS) * 1000L - (now - lastActiveMono)
        if (wait > 0) { note("Next $word ${(wait + 999) / 1000} s · $activeProbes sent"); return }
        if (f == null) { note("Waiting for a GPS fix"); logActive(ActivePreview.Type.NO_FIX, kind, "Waiting for a GPS fix"); return }
        // minimum distance since the last probe of this kind (MeshMapper); 0 = also while standing still
        val last = lastFixOfKind[kind]
        if (st.minDistanceM > 0 && last != null && distanceM(last, f) < st.minDistanceM) {
            val why = "Skipped: moved less than ${st.minDistanceM} m since the last $word"
            note(why); logActive(ActivePreview.Type.SKIPPED, kind, why); return
        }
        // smart pinging holds flood pings in a square already heard (fails open)
        if (kind != ProbeKind.MT_TRACEROUTE && kind != ProbeKind.MC_DISCOVER && st.smartPinging &&
            runCatching { recentlyHeard(square(f.lat, f.lon), f.lat) }.getOrDefault(false)) {
            val why = "Deferred: this square was heard in the last ${st.smartRecentH} h"
            note(why); logActive(ActivePreview.Type.DEFERRED, kind, why); return
        }
        if (blockReason() != null) { note(blockReason()!!); return }
        val before = activeProbes
        when (kind) {
            ProbeKind.MC_DISCOVER -> discover()
            ProbeKind.MT_TRACEROUTE -> trace()
            else -> ping()
        }
        if (activeProbes > before) logActive(ActivePreview.Type.SENT, kind, kind.label)
        lastActiveMono = now
        nextIsFlood = !nextIsFlood
        if (!mc && st.traceTarget == null) nextIsFlood = true
    }

    private fun distanceM(a: Fix, b: Fix) = meshsurvey.core.util.Geo.distanceM(a.lat, a.lon, b.lat, b.lon)

    /** Does square [sq] hold a heard flood or discovery probe of this radio's protocol, sent within [SMART_RECENT_MS]? */
    private fun recentlyHeard(sq: Pair<Long, Long>, lat: Double): Boolean {
        val dLat = SQUARE_M / 111_320.0
        val dLon = SQUARE_M / (111_320.0 * cos(lat * kotlin.math.PI / 180).coerceAtLeast(0.01))
        val kinds = when (radio.protocol) {
            MeshProtocol.MESHCORE -> listOf(ProbeKind.MC_PING, ProbeKind.MC_DISCOVER)
            MeshProtocol.MESHTASTIC -> listOf(ProbeKind.MT_CHANNEL)
        }.map { it.name }
        // a slightly larger box, then the exact square test (the box edges and the square grid use the same formulas)
        return store.heardProbePositions(kinds, clock.wallMs() - _state.value.smartRecentH * 3600_000L,
            (sq.first - 1) * dLat, (sq.first + 2) * dLat, (sq.second - 1) * dLon, (sq.second + 2) * dLon)
            .any { (la, lo) -> square(la, lo) == sq }
    }

    /** About [SQUARE_M] metres on a side. */
    internal fun square(lat: Double, lon: Double): Pair<Long, Long> = ActivePreview.square(lat, lon)

    // ------------------------------------------------------------------ helpers

    private fun hexTag() = random.nextLong(0, 0xffffffffL).toString(16).padStart(8, '0')
    private fun parseHex(s: String): ByteArray? {
        val c = s.lowercase()
        if (c.isEmpty() || c.length % 2 != 0 || c.length > 16 || !c.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return ByteArray(c.length / 2) { c.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    }
    private fun parseNode(s: String): Long? = s.removePrefix("mt:").removePrefix("!").toLongOrNull(16)?.takeIf { it in 1..0xfffffffeL }
    private fun nodeLabel(n: Long) = "!" + n.toString(16).padStart(8, '0')
}
