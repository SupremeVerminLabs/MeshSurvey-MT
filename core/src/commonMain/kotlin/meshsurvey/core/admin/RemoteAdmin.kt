package meshsurvey.core.admin

import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.radio.RadioClient
import meshsurvey.core.radio.RadioState
import meshsurvey.core.radio.ReceivedPacket
import meshsurvey.core.util.Clock

/**
 * The parts of a node's info that can be pulled separately. Each part that needs asking is exactly one standard Meshtastic
 * admin read (get_device_metadata or get_config of one type); battery is never asked for: nodes broadcast it in their own
 * device telemetry, so it is shown from what was last heard and costs no airtime.
 */
enum class InfoPart(val label: String, val detail: String) {
    BATTERY("Battery and channel use", "From the node's own broadcasts. No request, no airtime."),
    RADIO("Radio settings", "Preset, region, hop limit, TX power. 1 request."),
    FIRMWARE("Firmware and board", "Firmware version, hardware, role. 1 request."),
    POSITION("Position settings", "How often it sends its position, GPS. 1 request."),
    DEVICE("Device settings", "Role, rebroadcast mode, node info interval. 1 request.");

    /** The admin request for this part; null when it is never asked for. */
    fun request(): ByteArray? = when (this) {
        BATTERY -> null
        RADIO -> MeshProto.adminGetConfig(5)
        FIRMWARE -> MeshProto.adminGetMetadata()
        POSITION -> MeshProto.adminGetConfig(1)
        DEVICE -> MeshProto.adminGetConfig(0)
    }

    companion object {
        /** Ask order for "everything" (the order the app always used). */
        val ASK_ORDER = listOf(FIRMWARE, RADIO, DEVICE, POSITION)
        /** Default first pull: battery (free) and the radio settings (one request). */
        val DEFAULT_FIRST: Set<InfoPart> = setOf(BATTERY, RADIO)
        fun requestsFor(parts: Set<InfoPart>) = ASK_ORDER.count { it in parts }
        fun parse(s: String?): Set<InfoPart> =
            s?.split(',')?.mapNotNull { n -> entries.firstOrNull { it.name == n.trim() } }?.toSet()?.takeIf { it.isNotEmpty() } ?: DEFAULT_FIRST
        fun store(parts: Set<InfoPart>) = entries.filter { it in parts }.joinToString(",") { it.name }
    }
}

/** What a remote node reported about itself (null = not reported yet). */
data class RemoteNodeStatus(
    val node: Long,
    val firmware: String? = null,
    val hwModel: Int? = null,
    val role: Int? = null,
    val hasPkc: Boolean? = null,
    val preset: String? = null,
    val region: Int? = null,
    val hopLimit: Int? = null,
    val txPower: Int? = null,
    val txEnabled: Boolean? = null,
    val positionBroadcastS: Int? = null,
    val smartPosition: Boolean? = null,
    val fixedPosition: Boolean? = null,
    val gpsMode: Int? = null,
    val rebroadcastMode: Int? = null,
    val nodeInfoBroadcastS: Int? = null,
    val updatedMs: Long? = null,
    /** Last device telemetry heard from the node (battery 101 = on external power). */
    val batteryLevel: Int? = null,
    val voltage: Float? = null,
    val channelUtilPct: Float? = null,
    val airUtilTxPct: Float? = null,
    val metricsMs: Long? = null,
    /** The metrics came from the radio's node list at connect rather than a broadcast heard in this session. */
    val metricsFromNodeList: Boolean = false,
    /** Parts answered by the node in this session. */
    val answered: Set<InfoPart> = emptySet(),
) {
    /** Battery line, or null when the node's telemetry has not been heard. */
    fun batteryLine(nowMs: Long): String? {
        if (batteryLevel == null && voltage == null && channelUtilPct == null && airUtilTxPct == null) return null
        val parts = listOfNotNull(
            batteryLevel?.let { if (it > 100) "on external power" else "battery $it %" },
            voltage?.takeIf { it > 0f }?.let { "${(it * 100).toInt() / 100.0} V" },
            channelUtilPct?.let { "channel use ${it.toInt()} %" },
            airUtilTxPct?.let { "its own airtime ${(it * 10).toInt() / 10.0} %" })
        val age = metricsMs?.let { ((nowMs - it) / 60_000).coerceAtLeast(0) }
        val src = if (metricsFromNodeList) "from your radio's node list" else age?.let { if (it < 1) "heard just now" else "heard $it min ago" }
        return parts.joinToString(" · ").replaceFirstChar { it.uppercase() } + (src?.let { " ($it)" } ?: "")
    }

    /** Readable lines for the UI. */
    fun lines(): List<String> = listOfNotNull(
        firmware?.let { "Firmware $it" + (hwModel?.let { h -> " · ${MeshEnums.hwModelName(h)}" } ?: "") },
        role?.let { "Role ${MeshEnums.role(it)}" },
        preset?.let { "Preset $it" + (region?.let { r -> " · region ${MeshEnums.region(r)}" } ?: "") +
            (hopLimit?.let { h -> " · hop limit $h" } ?: "") + (txPower?.let { p -> " · TX power ${if (p == 0) "default" else "$p dBm"}" } ?: "") +
            (if (txEnabled == false) " · TRANSMIT OFF" else "") },
        positionBroadcastS?.let { "Position every ${if (it == 0) "default (15 min)" else "${it / 60} min"}" +
            (if (smartPosition == true) " · smart" else "") + (if (fixedPosition == true) " · fixed position" else "") +
            (gpsMode?.let { g -> " · GPS ${listOf("disabled", "enabled", "not present").getOrElse(g) { "mode $g" }}" } ?: "") },
        rebroadcastMode?.let { "Rebroadcast ${listOf("all", "all, skip decoding", "local only", "known only", "none", "core port numbers only").getOrElse(it) { "mode $it" }}" +
            (nodeInfoBroadcastS?.let { n -> " · node info every ${if (n == 0) "default (3 h)" else "${n / 60} min"}" } ?: "") },
    )
}

data class RemoteAdminState(
    val target: Long? = null,
    val status: RemoteNodeStatus? = null,
    /** Requests sent and not yet answered. */
    val waiting: Int = 0,
    val message: String? = null,
    /** The node's reboot key is fresh (from a response in the last few minutes). */
    val canReboot: Boolean = false,
    /** Config sections (device, position, LoRa) the node sent this session: their settings can be changed. */
    val sections: Map<Int, ByteArray> = emptyMap(),
    /** Changes sent and not yet seen in a re-read of the node. */
    val unconfirmed: List<RemoteEdit> = emptyList(),
) {
    /** Changing settings needs the same fresh session key as a reboot. */
    val canChange: Boolean get() = canReboot
}

/**
 * Remote admin for nodes you own (Meshtastic ≥ 2.5 with this radio's public key in their Security → Admin keys):
 * read status/config, change a few device, position and LoRa settings ([change]), and reboot. Nothing else is ever sent
 * (enforced again in [RadioClient.sendAdminRemote]). Every request is an explicit user action; reads are spaced ≥ 60 s
 * per node, changes ≥ 60 s, reboots ≥ 10 min.
 */
class RemoteAdmin(private val radio: RadioClient, private val clock: Clock, private val experimentalAllowed: () -> Boolean = { false }) {
    companion object {
        const val REQUEST_TIMEOUT_MS = 90_000L
        /** The firmware's session key lasts 300 s; use it for at most 240 s. */
        const val PASSKEY_VALID_MS = 240_000L
        const val MIN_READ_SPACING_MS = 60_000L
        const val MIN_REBOOT_SPACING_MS = 10 * 60_000L
        const val REBOOT_DELAY_S = 5
        const val MIN_CHANGE_SPACING_MS = 60_000L

        fun hint(error: String): String = when (error) {
            "NOT_AUTHORIZED", "ADMIN_PUBLIC_KEY_UNAUTHORIZED" -> "that node does not list this radio's public key as an admin key"
            "PKI_UNKNOWN_PUBKEY" -> "your radio does not know that node's public key yet (wait until its node info has been heard)"
            "PKI_FAILED" -> "encryption to that node failed (keys changed? re-exchange node info)"
            "ADMIN_BAD_SESSION_KEY" -> "the node's reboot key expired — read status again, then reboot"
            "NO_RESPONSE", "MAX_RETRANSMIT", "TIMEOUT", "NO_ROUTE", "GOT_NAK" -> "no answer from the node"
            else -> "error $error"
        }
    }

    var state = RemoteAdminState(); private set
    private val listeners = ArrayList<(RemoteAdminState) -> Unit>()
    fun addListener(l: (RemoteAdminState) -> Unit) { listeners += l }
    private fun publish(s: RemoteAdminState) { state = s; listeners.forEach { it(s) } }

    private val outstanding = LinkedHashMap<Long, Pair<String, Long>>()   // packet id -> (what, sent mono)
    private var passkey: ByteArray? = null
    private var passkeyMono = 0L
    private val lastRead = HashMap<Pair<Long, InfoPart>, Long>()
    private val heard = HashMap<Long, RemoteNodeStatus>()   // node -> last telemetry only
    private val lastReboot = HashMap<Long, Long>()
    private val lastChange = HashMap<Long, Long>()

    private fun keyFresh() = passkey != null && clock.monotonicMs() - passkeyMono <= PASSKEY_VALID_MS

    fun setTarget(node: Long?) {
        if (node == state.target) return
        outstanding.clear(); passkey = null
        publish(RemoteAdminState(target = node, status = node?.let { heard[it] }))   // sections and unconfirmed changes start empty
    }

    /** Device telemetry seen for [node] (broadcast heard, or the radio's node list at connect). Costs nothing on the air. */
    fun onMetrics(node: Long, m: meshsurvey.core.proto.DeviceMetricsInfo, fromNodeList: Boolean) {
        if (m.batteryLevel == null && m.voltage == null && m.channelUtilization == null && m.airUtilTx == null) return
        val prev = heard[node]
        // a node-list copy never replaces a broadcast heard in this session
        if (fromNodeList && prev != null && !prev.metricsFromNodeList) return
        val h = RemoteNodeStatus(node, batteryLevel = m.batteryLevel, voltage = m.voltage, channelUtilPct = m.channelUtilization,
            airUtilTxPct = m.airUtilTx, metricsMs = clock.wallMs(), metricsFromNodeList = fromNodeList)
        heard[node] = h
        if (node == state.target) publish(state.copy(status = (state.status ?: RemoteNodeStatus(node)).copy(batteryLevel = h.batteryLevel,
            voltage = h.voltage, channelUtilPct = h.channelUtilPct, airUtilTxPct = h.airUtilTxPct, metricsMs = h.metricsMs,
            metricsFromNodeList = fromNodeList)))
    }

    /** Seconds until [part] may be asked of the current target again (0 = now). */
    fun waitSeconds(part: InfoPart): Int {
        val t = state.target ?: return 0
        val last = lastRead[t to part] ?: return 0
        return ((MIN_READ_SPACING_MS - (clock.monotonicMs() - last) + 999) / 1000).coerceAtLeast(0).toInt()
    }

    /**
     * Asks the node for [parts] (one small request each; battery is never asked for). Parts asked in the last 60 s are
     * skipped. Returns an error or null.
     */
    fun read(parts: Set<InfoPart> = InfoPart.entries.toSet()): String? {
        if (!experimentalAllowed()) return "Remote admin is experimental: turn on experimental transmit features in the Lab tab first"
        val t = state.target ?: return "Choose a node"
        if (radio.state != RadioState.READY) return "Radio not connected"
        if (t == radio.info.myNodeNum) return "This is your own radio — its settings are already shown under Setup"
        val now = clock.monotonicMs()
        val wanted = InfoPart.ASK_ORDER.filter { it in parts }
        if (wanted.isEmpty()) return if (InfoPart.BATTERY in parts) "Battery is shown from the node's own broadcasts: nothing to ask" else "Choose what to ask for"
        val due = wanted.filter { p -> lastRead[t to p]?.let { now - it >= MIN_READ_SPACING_MS } ?: true }
        if (due.isEmpty()) return "Wait ${wanted.minOf { waitSeconds(it) }} s before asking again"
        radio.transmitBlock()?.let { return it }
        var sent = 0
        for (part in due) {
            val id = radio.sendAdminRemote(t, part.request()!!) ?: continue
            outstanding[id] = part.label.lowercase() to now; sent++
            lastRead[t to part] = now
        }
        if (sent == 0) return "The radio did not accept the request"
        val skipped = wanted.size - due.size
        publish(state.copy(waiting = outstanding.size, message = "Asked ${MeshEnums.nodeId(t)} for " +
            due.joinToString { it.label.lowercase() } + " ($sent request${if (sent == 1) "" else "s"})" +
            (if (skipped > 0) "; $skipped asked less than a minute ago" else "") + "…"))
        return null
    }

    /** Reboots [node] (must be the current target, confirmed by the user). Needs a fresh key from [read]. */
    fun reboot(node: Long): String? {
        if (!experimentalAllowed()) return "Remote admin is experimental: turn on experimental transmit features in the Lab tab first"
        val t = state.target ?: return "Choose a node"
        if (node != t) return "The target changed; confirm again"
        if (radio.state != RadioState.READY) return "Radio not connected"
        if (!keyFresh()) return "Read the node's status first (its reboot key is valid for a few minutes)"
        val now = clock.monotonicMs()
        lastReboot[t]?.let { if (now - it < MIN_REBOOT_SPACING_MS) return "This node was rebooted less than 10 minutes ago" }
        radio.transmitBlock()?.let { return it }
        val id = radio.sendAdminRemote(t, MeshProto.adminReboot(REBOOT_DELAY_S, passkey!!)) ?: return "The radio did not accept the request"
        outstanding[id] = "reboot" to now
        lastReboot[t] = now
        passkey = null
        publish(state.copy(waiting = outstanding.size, canReboot = false, message = "Reboot sent to ${MeshEnums.nodeId(t)} (it restarts after $REBOOT_DELAY_S s)"))
        return null
    }

    /**
     * Changes settings on [node] (the current target, confirmed by the user after seeing each change). Every edit must
     * start from the value the node reported this session; only those numbers are patched into the node's own section
     * bytes. Needs a fresh session key from a read; the key is used up, so the next change needs a new read (which also
     * shows whether this one took). Returns an error or null.
     */
    fun change(node: Long, edits: List<RemoteEdit>): String? {
        if (!experimentalAllowed()) return "Remote admin is experimental: turn on experimental transmit features in the Lab tab first"
        val t = state.target ?: return "Choose a node"
        if (node != t) return "The target changed; confirm again"
        if (radio.state != RadioState.READY) return "Radio not connected"
        RemoteConfig.check(edits, state.sections)?.let { return it }
        if (!keyFresh()) return "Read the node's settings again first (its session key is valid for a few minutes)"
        val now = clock.monotonicMs()
        lastChange[t]?.let { if (now - it < MIN_CHANGE_SPACING_MS) return "Wait a minute between changes to the same node" }
        radio.transmitBlock()?.let { return it }
        val sends = RemoteConfig.payloads(edits, state.sections, passkey!!)
        var sent = 0
        for ((_, payload) in sends) {
            val id = radio.sendAdminRemote(t, payload) ?: break
            outstanding[id] = "settings change" to now; sent++
        }
        if (sent == 0) return "The radio did not accept the request"
        lastChange[t] = now
        passkey = null
        val restarts = edits.any { it.field.section == meshsurvey.core.proto.MeshProto.CONFIG_LORA || it.field == RemoteField.ROLE }
        publish(state.copy(waiting = outstanding.size, canReboot = false, unconfirmed = state.unconfirmed.filter { u -> edits.none { it.field == u.field } } + edits,
            message = "Sent ${edits.size} change${if (edits.size == 1) "" else "s"} to ${MeshEnums.nodeId(t)}" +
                (if (sent < sends.size) " (only $sent of ${sends.size} messages went out)" else "") +
                (if (restarts) ". The node may restart." else ".") + " Read its settings again in a minute to check they took."))
        return null
    }

    /** Replies come over the air from another node: a malformed one is ignored, never thrown into the radio callback. */
    fun onPacket(rx: ReceivedPacket) {
        try { handle(rx) } catch (_: Exception) {}
    }

    private fun handle(rx: ReceivedPacket) {
        val p = rx.packet
        val me = radio.info.myNodeNum ?: return
        if (p.portnum == Port.TELEMETRY && p.from != me) p.payload?.let { pl ->
            runCatching { MeshProto.decodeTelemetryDeviceMetrics(pl) }.getOrNull()?.let { onMetrics(p.from, it, fromNodeList = false) } }
        val t = state.target ?: return
        when (p.portnum) {
            Port.ADMIN -> {
                if (p.from != t || p.to != me) return
                val a = Wire.parse(p.payload ?: return)
                p.requestId?.let { outstanding.remove(it) }
                var s = state.status ?: RemoteNodeStatus(t)
                val sections = HashMap(state.sections)
                var unconfirmed = state.unconfirmed
                val verdict = ArrayList<String>()
                fun section(sec: Int, b: ByteArray) {
                    sections[sec] = b
                    val (took, not) = RemoteConfig.verify(unconfirmed, sec, b)
                    took.forEach { verdict += "${it.field.label.lowercase()} is now ${RemoteConfig.show(it.field, it.to)}" }
                    not.forEach { verdict += "${it.field.label.lowercase()} is still ${RemoteConfig.show(it.field, RemoteConfig.current(it.field, b))}, not ${RemoteConfig.show(it.field, it.to)}" }
                    unconfirmed = unconfirmed - (took + not).toSet()
                }
                a.f(101)?.bytes?.let { passkey = it; passkeyMono = clock.monotonicMs() }
                a.f(13)?.bytes?.let { m -> val md = Wire.parse(m)
                    s = s.copy(firmware = md.f(1)?.str, role = md.f(7)?.int ?: 0, hwModel = md.f(9)?.int, hasPkc = md.f(11)?.bool ?: false,
                        answered = s.answered + InfoPart.FIRMWARE) }
                a.f(6)?.bytes?.let { c -> val cfg = Wire.parse(c)
                    cfg.f(1)?.bytes?.let { d -> section(MeshProto.CONFIG_DEVICE, d); val dc = Wire.parse(d)
                        s = s.copy(role = dc.f(1)?.int ?: 0, rebroadcastMode = dc.f(6)?.int ?: 0, nodeInfoBroadcastS = dc.f(7)?.int ?: 0,
                            answered = s.answered + InfoPart.DEVICE) }
                    cfg.f(2)?.bytes?.let { pos -> section(MeshProto.CONFIG_POSITION, pos); val ps = Wire.parse(pos)
                        s = s.copy(positionBroadcastS = ps.f(1)?.int ?: 0, smartPosition = ps.f(2)?.bool ?: false,
                            fixedPosition = ps.f(3)?.bool ?: false, gpsMode = ps.f(13)?.int ?: 0, answered = s.answered + InfoPart.POSITION) }
                    cfg.f(6)?.bytes?.let { l -> section(MeshProto.CONFIG_LORA, l); val lc = MeshProto.decodeLora(l)
                        s = s.copy(preset = if (lc.usePreset) MeshEnums.preset(lc.modemPreset ?: 0) else "custom (not a preset)",
                            region = lc.region, hopLimit = lc.hopLimit, txPower = lc.txPower ?: 0, txEnabled = lc.txEnabled,
                            answered = s.answered + InfoPart.RADIO) }
                }
                publish(state.copy(status = s.copy(updatedMs = clock.wallMs()), waiting = outstanding.size, canReboot = keyFresh(),
                    sections = sections, unconfirmed = unconfirmed,
                    message = when {
                        verdict.isNotEmpty() -> "Checked on the node: " + verdict.joinToString("; ")
                        outstanding.isEmpty() -> "Status received"
                        else -> state.message
                    }))
            }
            Port.ROUTING -> {
                val req = p.requestId ?: return
                val what = outstanding[req] ?: return
                val err = try { MeshProto.decodeRouting(p.payload ?: ByteArray(0)).errorReason } catch (_: Exception) { return }
                if (err == 0) {
                    if (what.first == "reboot" && p.from == t) { outstanding.remove(req); publish(state.copy(waiting = outstanding.size, message = "Reboot acknowledged by the node")) }
                    if (what.first == "settings change" && p.from == t) { outstanding.remove(req); publish(state.copy(waiting = outstanding.size,
                        message = "The node acknowledged the change. Read its settings again in a minute to check it took.")) }
                    return
                }
                outstanding.remove(req)
                val name = MeshEnums.routingError(err)
                publish(state.copy(waiting = outstanding.size, message = "${what.first}: $name — ${hint(name)}"))
            }
        }
    }

    fun tick() {
        val now = clock.monotonicMs()
        val late = outstanding.filter { now - it.value.second > REQUEST_TIMEOUT_MS }
        if (late.isNotEmpty()) {
            late.keys.forEach { outstanding.remove(it) }
            publish(state.copy(waiting = outstanding.size, message = "No answer for ${late.values.joinToString { it.first }} — the node may be out of range, asleep, " +
                "or not set up for remote admin from this radio"))
        }
        if (state.canReboot && !keyFresh()) publish(state.copy(canReboot = false))
    }
}
