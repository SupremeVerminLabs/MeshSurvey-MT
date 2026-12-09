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
import kotlin.math.cos
import kotlin.math.floor
import kotlin.random.Random

data class ProbeState(
    val protocol: MeshProtocol? = null,
    /** MeshCore: #wardriving slot; Meshtastic: "meshsurvey" channel slot. Null = not set up (yet). */
    val channelSlot: Int? = null,
    /** An empty slot the channel could be added to, after the user confirms. */
    val freeSlot: Int? = null,
    val channelNote: String? = null,
    val hybrid: Boolean = false,
    val hybridNote: String? = null,
    val recent: List<ProbeResult> = emptyList(),
    val message: String? = null,
    val shareCoordinates: Boolean = false,
    val traceTarget: String? = null,
    /** Hybrid skips a square that already has a heard probe of this protocol from the last [ProbeController.SMART_RECENT_MS]. */
    val smartPinging: Boolean = true,
    /** MeshCore: echoes and discovery answers at or above [ProbeMatch.STRONG_RSSI] dBm are dropped (a car-mounted repeater). */
    val rssiFilter: Boolean = true,
    /** MeshCore: public key (hex) of the user's own vehicle repeater, or null. */
    val carpeater: String? = null,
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
        /** Hybrid: at least this long between flood pings (MeshCore TX ping, Meshtastic channel ping). */
        const val HYBRID_FLOOD_GAP_MS = 30_000L
        /** Hybrid: discovery (MeshCore, zero-hop) this long after the square's TX ping. */
        const val HYBRID_DISCOVERY_DELAY_MS = 12_000L
        /** Meshtastic firmware throttles traceroutes; never ask more often than this. */
        const val TRACEROUTE_GAP_MS = 30_000L
        /** Hybrid ends after this long, after this long without entering a new square, or after this many probes. */
        const val HYBRID_MAX_MS = 2 * 3600_000L
        const val HYBRID_IDLE_MS = 30 * 60_000L
        const val HYBRID_MAX_PROBES = 1000
        /** MeshMapper's smart-pinging square, about 300 m. */
        const val SQUARE_M = 300.0
        const val SHARE_COORDS_KEY = "probe_share_coordinates"
        /** Smart pinging: a heard probe younger than this marks its square as covered (MeshMapper does not publish its window). */
        const val SMART_RECENT_MS = 24 * 3600_000L
        const val SMART_KEY = "probe_smart_pinging"
        const val RSSI_FILTER_KEY = "probe_rssi_filter"
        const val CARPEATER_KEY = "probe_carpeater"
    }

    private val _state = MutableStateFlow(ProbeState(
        shareCoordinates = store.getMeta(SHARE_COORDS_KEY) == "1",
        smartPinging = store.getMeta(SMART_KEY) != "0",
        rssiFilter = store.getMeta(RSSI_FILTER_KEY) != "0",
        carpeater = store.getMeta(CARPEATER_KEY)?.ifEmpty { null },
    ))
    val state: StateFlow<ProbeState> = _state

    private class Pending(var result: ProbeResult, val deadlineMono: Long)
    private val pending = LinkedHashMap<String, Pending>()
    private var lastProbeMono = Long.MIN_VALUE / 2
    private var lastFloodMono = Long.MIN_VALUE / 2
    private var lastTracerouteMono = Long.MIN_VALUE / 2

    // MeshCore channel table, read on demand.
    private val mcChannels = HashMap<Int, MeshCoreTx.ChannelInfo>()
    private var mcReadMono: Long? = null

    // Hybrid
    private var hybridStartMono = 0L
    private var hybridProbes = 0
    private var lastSquare: Pair<Long, Long>? = null
    private var lastNewSquareMono = 0L
    private var squareFloodDone = false
    private var squareDiscoveryDone = false
    private var squareFloodMono = 0L
    private var squareTraceDue = false
    private var squareCovered = false

    private fun publish(f: (ProbeState) -> ProbeState) { _state.value = f(_state.value) }
    private fun say(m: String): String { publish { it.copy(message = m) }; return m }

    // ------------------------------------------------------------------ settings

    fun setShareCoordinates(on: Boolean) {
        store.setMeta(SHARE_COORDS_KEY, if (on) "1" else "0")
        publish { it.copy(shareCoordinates = on) }
    }

    fun setSmartPinging(on: Boolean) {
        store.setMeta(SMART_KEY, if (on) "1" else "0")
        publish { it.copy(smartPinging = on) }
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

    /** MeshCore: a repeater hash (hex, 1 byte = 2 digits); Meshtastic: a node as "!xxxxxxxx". */
    fun setTraceTarget(t: String?) = publish { it.copy(traceTarget = t?.trim()?.ifEmpty { null }) }

    // ------------------------------------------------------------------ channel set-up

    /** Looks up the channel the probes need on the radio, and an empty slot to add it to if it is missing. */
    fun checkChannel() {
        when (radio.protocol) {
            MeshProtocol.MESHCORE -> {
                mcChannels.clear()
                mcReadMono = clock.monotonicMs()
                publish { it.copy(protocol = MeshProtocol.MESHCORE, channelNote = "reading the radio's channels…") }
                if (!radio.mcReadChannels()) publish { it.copy(channelNote = "radio not ready") }
            }
            MeshProtocol.MESHTASTIC -> {
                val idx = radio.meshSurveyChannelIndex()
                val free = (1..7).firstOrNull { (radio.channelSlots[it]?.second ?: 0) == 0 }
                publish { it.copy(protocol = MeshProtocol.MESHTASTIC, channelSlot = idx, freeSlot = if (idx == null) free else null,
                    channelNote = when {
                        idx != null -> "private channel \"${RadioClient.MESHSURVEY_CHANNEL}\" in slot $idx"
                        radio.channelSlots.isEmpty() -> "channel list not received yet"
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
        publish { it.copy(channelSlot = wd?.index, freeSlot = if (wd == null) free else null, channelNote = when {
            wd != null -> "${MeshCoreTx.WARDRIVING_NAME} in slot ${wd.index}"
            mcChannels.isEmpty() -> "the radio did not list its channels"
            free == null -> "no empty channel slot on this radio"
            else -> "needs ${MeshCoreTx.WARDRIVING_NAME} (slot $free is empty)"
        }) }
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
        if (!radio.sendMcRadiating(MeshCoreTx.sendChannelText(slot, clock.wallMs() / 1000, text), "TX ping")) return say("TX ping refused")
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
        if (!radio.sendMcRadiating(MeshCoreTx.discoveryRequest(tag), "discovery")) return say("Discovery refused")
        start(ProbeKind.MC_DISCOVER, tag.toString(), null, fix())
        return say("Discovery sent; listening ${ProbeKind.MC_DISCOVER.timeoutMs / 1000} s")
    }

    /** MeshCore: zero-hop trace through one repeater (hash hex). Meshtastic: traceroute to one node ("!xxxxxxxx"). */
    fun trace(target: String? = _state.value.traceTarget): String {
        val t = target?.trim()?.ifEmpty { null } ?: return say("Pick a trace target first")
        return when (radio.protocol) {
            MeshProtocol.MESHCORE -> {
                val hash = parseHex(t.removePrefix("mc:")) ?: return say("Enter the repeater's hex ID (e.g. a3)")
                blockReason()?.let { return say(it) }
                val tag = random.nextLong(1, 0xffffffffL)
                if (!radio.sendMcRadiating(MeshCoreTx.traceRequest(tag, hash), "trace")) return say("Trace refused")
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
        if (_state.value.hybrid) hybridProbes++
        showRecent(r)
    }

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
        if (_state.value.hybrid) hybridStep(now)
    }

    // ------------------------------------------------------------------ Hybrid (MeshMapper-style)

    fun startHybrid(): String {
        blockReason(0)?.let { return say(it) }
        if (_state.value.channelSlot == null) return say(when (radio.protocol) {
            MeshProtocol.MESHCORE -> "Set up the ${MeshCoreTx.WARDRIVING_NAME} channel first"
            MeshProtocol.MESHTASTIC -> "Set up the private \"${RadioClient.MESHSURVEY_CHANNEL}\" channel first"
        })
        hybridStartMono = clock.monotonicMs(); lastNewSquareMono = hybridStartMono; hybridProbes = 0; lastSquare = null
        publish { it.copy(hybrid = true, hybridNote = "waiting for a GPS fix") }
        return say("Hybrid on: a ping in each new ${SQUARE_M.toInt()} m square, at least ${HYBRID_FLOOD_GAP_MS / 1000} s apart (ends after 2 h)")
    }

    fun stopHybrid(reason: String = "Hybrid stopped") {
        if (!_state.value.hybrid) return
        publish { it.copy(hybrid = false, hybridNote = null) }
        say(reason)
    }

    private fun hybridStep(now: Long) {
        val stopWhy = when {
            !experimentalAllowed() -> "Hybrid stopped: experimental transmit features were turned off"
            radio.transmitBlock() != null -> "Hybrid stopped: ${radio.transmitBlock()}"
            blocked() != null -> "Hybrid stopped: ${blocked()}"
            !radio.isReady -> "Hybrid stopped: the radio is not ready"
            now - hybridStartMono > HYBRID_MAX_MS -> "Hybrid ended after 2 h"
            now - lastNewSquareMono > HYBRID_IDLE_MS -> "Hybrid stopped: no new square for 30 min"
            hybridProbes >= HYBRID_MAX_PROBES -> "Hybrid stopped after $HYBRID_MAX_PROBES probes"
            else -> null
        }
        if (stopWhy != null) { stopHybrid(stopWhy); return }
        val f = fix() ?: run { publish { it.copy(hybridNote = "waiting for a GPS fix") }; return }
        val sq = square(f.lat, f.lon)
        if (sq != lastSquare) {
            lastSquare = sq; lastNewSquareMono = now
            squareFloodDone = false; squareDiscoveryDone = false; squareTraceDue = _state.value.traceTarget != null
            // Smart pinging (MeshMapper): a square with a recent heard result is skipped. Fails open: no data, no skip.
            squareCovered = _state.value.smartPinging && runCatching { recentlyHeard(sq, f.lat) }.getOrDefault(false)
        }
        if (squareCovered) {
            publish { it.copy(hybridNote = "this square was already heard in the last ${SMART_RECENT_MS / 3600_000} h: skipped ($hybridProbes probes)") }
            return
        }
        if (!squareFloodDone) {
            val wait = HYBRID_FLOOD_GAP_MS - (now - lastFloodMono)
            if (wait > 0) { publish { it.copy(hybridNote = "new square; next ping in ${(wait + 999) / 1000} s") }; return }
            if (blockReason() != null) return
            ping()
            squareFloodDone = true; squareFloodMono = now
            publish { it.copy(hybridNote = "pinged this square ($hybridProbes probes)") }
            return
        }
        if (radio.protocol == MeshProtocol.MESHCORE && !squareDiscoveryDone && now - squareFloodMono >= HYBRID_DISCOVERY_DELAY_MS) {
            if (blockReason() != null) return
            discover(); squareDiscoveryDone = true
            publish { it.copy(hybridNote = "pinged and discovered this square ($hybridProbes probes)") }
            return
        }
        if (radio.protocol == MeshProtocol.MESHTASTIC && squareTraceDue && now - lastTracerouteMono >= TRACEROUTE_GAP_MS && blockReason() == null) {
            trace(); squareTraceDue = false
            return
        }
        publish { it.copy(hybridNote = "waiting for the next square ($hybridProbes probes)") }
    }

    /** Does square [sq] hold a heard flood or discovery probe of this radio's protocol, sent within [SMART_RECENT_MS]? */
    private fun recentlyHeard(sq: Pair<Long, Long>, lat: Double): Boolean {
        val dLat = SQUARE_M / 111_320.0
        val dLon = SQUARE_M / (111_320.0 * cos(lat * kotlin.math.PI / 180).coerceAtLeast(0.01))
        val kinds = when (radio.protocol) {
            MeshProtocol.MESHCORE -> listOf(ProbeKind.MC_PING, ProbeKind.MC_DISCOVER)
            MeshProtocol.MESHTASTIC -> listOf(ProbeKind.MT_CHANNEL)
        }.map { it.name }
        // a slightly larger box, then the exact square test (the box edges and the square grid use the same formulas)
        return store.heardProbePositions(kinds, clock.wallMs() - SMART_RECENT_MS,
            (sq.first - 1) * dLat, (sq.first + 2) * dLat, (sq.second - 1) * dLon, (sq.second + 2) * dLon)
            .any { (la, lo) -> square(la, lo) == sq }
    }

    /** About [SQUARE_M] metres on a side. */
    internal fun square(lat: Double, lon: Double): Pair<Long, Long> {
        val dLat = SQUARE_M / 111_320.0
        val dLon = SQUARE_M / (111_320.0 * cos(lat * kotlin.math.PI / 180).coerceAtLeast(0.01))
        return floor(lat / dLat).toLong() to floor(lon / dLon).toLong()
    }

    // ------------------------------------------------------------------ helpers

    private fun hexTag() = random.nextLong(0, 0xffffffffL).toString(16).padStart(8, '0')
    private fun ByteArray.toHex() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    private fun parseHex(s: String): ByteArray? {
        val c = s.lowercase()
        if (c.isEmpty() || c.length % 2 != 0 || c.length > 16 || !c.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return ByteArray(c.length / 2) { c.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    }
    private fun parseNode(s: String): Long? = s.removePrefix("mt:").removePrefix("!").toLongOrNull(16)?.takeIf { it in 1..0xfffffffeL }
    private fun nodeLabel(n: Long) = "!" + n.toString(16).padStart(8, '0')
}
