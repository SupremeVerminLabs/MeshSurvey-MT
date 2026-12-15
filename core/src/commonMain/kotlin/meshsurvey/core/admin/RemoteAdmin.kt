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
    val updatedMs: Long? = null,
) {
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
)

/**
 * Remote admin for nodes you own (Meshtastic ≥ 2.5 with this radio's public key in their Security → Admin keys):
 * read status/config and reboot. Nothing else is ever sent (enforced again in [RadioClient.sendAdminRemote]).
 * Every request is an explicit user action; reads are spaced ≥ 60 s per node, reboots ≥ 10 min.
 */
class RemoteAdmin(private val radio: RadioClient, private val clock: Clock, private val experimentalAllowed: () -> Boolean = { false }) {
    companion object {
        const val REQUEST_TIMEOUT_MS = 90_000L
        /** The firmware's session key lasts 300 s; use it for at most 240 s. */
        const val PASSKEY_VALID_MS = 240_000L
        const val MIN_READ_SPACING_MS = 60_000L
        const val MIN_REBOOT_SPACING_MS = 10 * 60_000L
        const val REBOOT_DELAY_S = 5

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
    private val lastRead = HashMap<Long, Long>()
    private val lastReboot = HashMap<Long, Long>()

    private fun keyFresh() = passkey != null && clock.monotonicMs() - passkeyMono <= PASSKEY_VALID_MS

    fun setTarget(node: Long?) {
        if (node == state.target) return
        outstanding.clear(); passkey = null
        publish(RemoteAdminState(target = node))
    }

    /** Reads metadata, LoRa, device and position settings (4 small requests). Returns an error or null. */
    fun read(): String? {
        if (!experimentalAllowed()) return "Remote admin is experimental: turn on experimental transmit features in the Lab tab first"
        val t = state.target ?: return "Choose a node"
        if (radio.state != RadioState.READY) return "Radio not connected"
        if (t == radio.info.myNodeNum) return "This is your own radio — its settings are already shown under Setup"
        val now = clock.monotonicMs()
        lastRead[t]?.let { if (now - it < MIN_READ_SPACING_MS) return "Wait ${(MIN_READ_SPACING_MS - (now - it) + 999) / 1000} s before asking again" }
        radio.transmitBlock()?.let { return it }
        val reqs = listOf("metadata" to MeshProto.adminGetMetadata(), "LoRa config" to MeshProto.adminGetConfig(5),
            "device config" to MeshProto.adminGetConfig(0), "position config" to MeshProto.adminGetConfig(1))
        var sent = 0
        for ((what, payload) in reqs) {
            val id = radio.sendAdminRemote(t, payload) ?: continue
            outstanding[id] = what to now; sent++
        }
        if (sent == 0) return "The radio did not accept the request"
        lastRead[t] = now
        publish(state.copy(waiting = outstanding.size, message = "Asked ${MeshEnums.nodeId(t)} for its status ($sent requests)…"))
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

    /** Replies come over the air from another node: a malformed one is ignored, never thrown into the radio callback. */
    fun onPacket(rx: ReceivedPacket) {
        try { handle(rx) } catch (_: Exception) {}
    }

    private fun handle(rx: ReceivedPacket) {
        val p = rx.packet
        val me = radio.info.myNodeNum ?: return
        val t = state.target ?: return
        when (p.portnum) {
            Port.ADMIN -> {
                if (p.from != t || p.to != me) return
                val a = Wire.parse(p.payload ?: return)
                p.requestId?.let { outstanding.remove(it) }
                var s = state.status ?: RemoteNodeStatus(t)
                a.f(101)?.bytes?.let { passkey = it; passkeyMono = clock.monotonicMs() }
                a.f(13)?.bytes?.let { m -> val md = Wire.parse(m)
                    s = s.copy(firmware = md.f(1)?.str, role = md.f(7)?.int ?: 0, hwModel = md.f(9)?.int, hasPkc = md.f(11)?.bool ?: false) }
                a.f(6)?.bytes?.let { c -> val cfg = Wire.parse(c)
                    cfg.f(1)?.bytes?.let { d -> s = s.copy(role = Wire.parse(d).f(1)?.int ?: 0) }
                    cfg.f(2)?.bytes?.let { pos -> val ps = Wire.parse(pos)
                        s = s.copy(positionBroadcastS = ps.f(1)?.int ?: 0, smartPosition = ps.f(2)?.bool ?: false,
                            fixedPosition = ps.f(3)?.bool ?: false, gpsMode = ps.f(13)?.int ?: 0) }
                    cfg.f(6)?.bytes?.let { l -> val lc = MeshProto.decodeLora(l)
                        s = s.copy(preset = if (lc.usePreset) MeshEnums.preset(lc.modemPreset ?: 0) else "custom (not a preset)",
                            region = lc.region, hopLimit = lc.hopLimit, txPower = lc.txPower ?: 0, txEnabled = lc.txEnabled) }
                }
                publish(state.copy(status = s.copy(updatedMs = clock.wallMs()), waiting = outstanding.size, canReboot = keyFresh(),
                    message = if (outstanding.isEmpty()) "Status received" else state.message))
            }
            Port.ROUTING -> {
                val req = p.requestId ?: return
                val what = outstanding[req] ?: return
                val err = try { MeshProto.decodeRouting(p.payload ?: ByteArray(0)).errorReason } catch (_: Exception) { return }
                if (err == 0) {
                    if (what.first == "reboot" && p.from == t) { outstanding.remove(req); publish(state.copy(waiting = outstanding.size, message = "Reboot acknowledged by the node")) }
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
