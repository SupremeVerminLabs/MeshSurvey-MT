package meshsurvey.core.radio

import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.proto.DeviceMetadataInfo
import meshsurvey.core.proto.FromRadioMsg
import meshsurvey.core.proto.LoraConfigInfo
import meshsurvey.core.proto.MeshPacketRx
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.NodeRecord
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.PositionInfo
import meshsurvey.core.util.Clock
import meshsurvey.core.util.toHex
import kotlin.random.Random

enum class RadioState { DISCONNECTED, CONNECTING, DOWNLOADING_CONFIG, READY, FAILED }

/** What the app knows about the connected radio. Unknown fields stay null. */
data class RadioInfo(
    val myNodeNum: Long? = null,
    val firmware: String? = null,
    val hwModel: Int? = null,
    val preset: String? = null,
    val region: String? = null,
    val channelNum: Int? = null,
    val overrideFrequencyMhz: Double? = null,
    val txEnabled: Boolean? = null,
    val hopLimit: Int? = null,
    val linkKind: LinkKind? = null,
    val modemPreset: Int? = null,
    val usePreset: Boolean? = null,
    val regionCode: Int? = null,
    /** Exact LoRaConfig bytes from the radio (for safe, byte-exact restore of temporary preset changes). */
    val loraRaw: ByteArray? = null,
    /** Exact Config.DeviceConfig / Config.PositionConfig bytes (settings editor; null until the radio sent them). */
    val deviceRaw: ByteArray? = null,
    val positionRaw: ByteArray? = null,
    /** Primary channel name ("" = default, i.e. the preset's display name is used for the slot hash). */
    val primaryChannelName: String? = null,
    val frequencyOffsetMhz: Double? = null,
    val bandwidth: Int? = null,
    val spreadFactor: Int? = null,
    val codingRate: Int? = null,
    /** Configured transmit power (LoRaConfig.tx_power, dBm; 0 = firmware default). Not a measured output. */
    val txPowerDbm: Int? = null,
    /** Firmware family, detected on connect. */
    val protocol: MeshProtocol = MeshProtocol.MESHTASTIC,
    /** MeshCore: the radio's advertised name and full public key (hex). */
    val nodeName: String? = null,
    val publicKeyHex: String? = null,
)

/** A packet as handed to the rest of the app, with the phone-side receive time. */
class ReceivedPacket(
    val packet: MeshPacketRx,
    val phoneTimeMs: Long,
    val monotonicMs: Long,
    /** true if received before the node finished sending its config (likely queued while disconnected) */
    val duringConfigDownload: Boolean,
)

interface RadioListener {
    fun onRadioState(state: RadioState, detail: String) {}
    fun onRadioInfo(info: RadioInfo) {}
    fun onNode(node: NodeRecord) {}
    fun onPacket(rx: ReceivedPacket) {}
    fun onDebugText(text: String) {}
    /** A radiating send ([RadioClient.sendData] etc.) was dropped from a link's queue before it was written (RF-01). */
    fun onTransmitCancelled(packetId: Long) {}
    /** FromRadio.queueStatus: res 0 = accepted; free/maxLen = radio TX queue slots; meshPacketId = packet it refers to (0 = none). */
    fun onQueueStatus(res: Int, free: Int, maxLen: Int, meshPacketId: Long) {}
    /**
     * The connected radio's own position: from its NodeInfo during the config download, or from its own
     * position broadcasts (firmware loops locally sent broadcasts back to the phone API).
     */
    fun onOwnPosition(pos: PositionInfo, fromConfig: Boolean) {}
    /** MeshCore: one over-the-air packet the radio received, with its SNR/RSSI (PUSH_LOG_RX_DATA). */
    fun onMeshCoreRx(rx: MeshCore.RxPacket, phoneTimeMs: Long, duringSetup: Boolean) {}
    /** MeshCore: a node the radio knows (contact list) or just heard advertising itself. */
    fun onMeshCoreNode(publicKeyHex: String, type: Int, name: String?, lat: Double?, lon: Double?, fromContacts: Boolean) {}
    /** MeshCore: the route the radio learned to a contact (see [MeshCore.Contact.outPathLen]). Read from the contact list only. */
    fun onMeshCoreContactPath(publicKeyHex: String, outPathLen: Int, outPath: ByteArray) {}
    /** MeshCore: battery voltage reported by the radio. */
    fun onMeshCoreBattery(millivolts: Int) {}
    /** MeshCore answers used by active probing (channel table, discovery, trace, OK/ERR/SENT after a command). */
    fun onMeshCoreResponse(frame: ByteArray) {}
}

/**
 * Meshtastic phone-API session over any [RadioLink]:
 * handshake (want_config_id), config/node download, packet delivery,
 * heartbeats for stream links, and sending (only used by explicit A/B tests).
 *
 * Not thread-safe: all calls (including link callbacks) must be marshalled to
 * one thread by the platform. [tick] must be called about once per second.
 */
class RadioClient(private val clock: Clock, private val random: Random = Random.Default) : RadioLink.Listener {

    var state: RadioState = RadioState.DISCONNECTED; private set
    var info: RadioInfo = RadioInfo(); private set
    val nodes = LinkedHashMap<Long, NodeRecord>()
    private val listeners = ArrayList<RadioListener>()
    private var link: RadioLink? = null
    private var nonce: Long = 0
    private var lastHeartbeatMs = 0L
    private var lastRxMs = 0L
    // Config download progress, shown to the user and used to retry a stalled handshake.
    private var configItems = 0
    private var configAttempts = 0
    private var lastWantConfigMs = 0L
    private var lastBootTextMs: Long? = null

    // Protocol probe (stream links): a MeshCore DEVICE_QUERY is sent first; Meshtastic radios ignore it.
    private var probing = false
    private var probeSentMs = 0L
    private var probeTries = 0
    // A USB probe went unanswered (no MeshCore reply): if Meshtastic stays silent too, say it may be Bluetooth-only MeshCore firmware.
    private var probeUnansweredOnUsb = false
    // MeshCore session
    private var mcStage = McStage.NONE
    private var mcStageMs = 0L
    private var mcTries = 0
    private var mcLastBatteryMs = 0L
    private var mcContacts = 0
    private var mcFramesSeen = false   // any MeshCore frame from the radio in this session
    private enum class McStage { NONE, SELF_INFO, CONTACTS, READY }
    // Start of the current connection step, for [progress] (a new step or a new try restarts the clock).
    private var stepKey = ""
    private var stepSinceMs = 0L

    val protocol: MeshProtocol get() = info.protocol

    companion object {
        /** Name of this app's own private Meshtastic channel for channel pings. */
        const val MESHSURVEY_CHANNEL = "meshsurvey"
        /** Meshtastic radios always have 8 channel slots (0 primary, 1..7 secondary or disabled). */
        const val MESHTASTIC_CHANNEL_SLOTS = 8
        /**
         * Firmware's "config only" want_config nonce (PhoneAPI SPECIAL_NONCE_ONLY_CONFIG, 2.6+): the radio sends
         * my_info, its own NodeInfo (full-precision position from its node database), metadata, channels and config,
         * but no other nodes. Local phone-API traffic only; nothing is transmitted over LoRa.
         */
        const val NONCE_ONLY_CONFIG = 69420L
        const val STREAM_HEARTBEAT_MS = 30_000L
        const val MESHCORE_NO_ANSWER = "MeshCore radio did not answer. Close the MeshCore app if it is connected, and try again."
        /** A Bluetooth MeshCore radio that connected and accepted requests but sent nothing back (MeshCore issue #2963). */
        const val MESHCORE_SILENT_ON_BLE = "MeshCore radio connected over Bluetooth but did not answer. A possible cause: some ESP32 " +
            "MeshCore firmware stops answering after reconnecting to a device it is already paired with. Updating the radio's " +
            "firmware, or removing its Bluetooth pairing on this device and connecting again, may help. Also close the MeshCore app " +
            "if it is connected."
        /** Shown when a USB radio answered neither the MeshCore identity request nor the Meshtastic config request. */
        const val NO_REPLY_ON_USB = "No MeshCore or Meshtastic reply on this USB port. If this is a MeshCore radio, it may run " +
            "Bluetooth-only companion firmware (a \"companion_radio_ble\" build has no USB companion interface): connect it " +
            "over Bluetooth instead. A MeshCore repeater or room server build has no companion connection at all, so MeshSurvey " +
            "cannot connect to it. Otherwise close other apps using this port and try again."
    }

    /**
     * Returns a reason when the app must not transmit (RX-only mode); checked here, at the last step before the radio,
     * so no screen or feature can bypass it. Local admin messages that *restore* the user's configuration stay allowed.
     */
    var transmitBlock: () -> String? = { null }

    /** Transmissions this app asked the radio to make (test packets). Firmware's own traffic is not counted. */
    var appTransmissions = 0; private set

    /**
     * Generation of transmit authorization. Every radiating send captures it in its [TxPermit]; [revokeTransmissions] moves
     * it on, so a send still waiting in a link's queue is dropped instead of written (RF-01). Read from writer threads.
     */
    @kotlin.concurrent.Volatile private var txEpoch = 0

    /**
     * Withdraws authorization for every radiating send that a link accepted but has not written yet (RX-only on, STOP).
     * What already reached the radio cannot be recalled: its firmware may still transmit it. Receive-side requests and
     * local settings restores are not affected.
     */
    fun revokeTransmissions() { txEpoch++; link?.recheckPermits() }

    /** A sender's own condition changed (e.g. its reference session ended): links re-ask their held permits now. */
    fun recheckQueuedSends() { link?.recheckPermits() }

    /** [still]: the sender's own condition, asked with the rest right before the bytes are written (e.g. its session still runs). */
    private fun permit(packetId: Long, what: String, still: () -> Boolean = { true }, onCancel: () -> Unit = {}): TxPermit {
        val epoch = txEpoch
        return TxPermit({ txEpoch == epoch && transmitBlock() == null && still() }) {
            appTransmissions--
            onCancel()
            listeners.forEach { it.onDebugText("$what cancelled before it reached the radio"); it.onTransmitCancelled(packetId) }
        }
    }

    fun addListener(l: RadioListener) { listeners += l }

    private var heartbeatNonce = 1L
    /** Next heartbeat nonce: increments, wraps below 2^31, never 0 or 1 (1 = NodeInfo broadcast). */
    private fun nextHeartbeatNonce(): Long { heartbeatNonce = if (heartbeatNonce >= 0x7fff_fff0L) 2L else heartbeatNonce + 1; return heartbeatNonce }

    /**
     * Liveness check over the local link only (no RF): firmware answers a heartbeat with a queue-status frame. Used by the
     * link watch; [requestOwnInfo] (a full config dump, dozens of frames) is only the fallback when this gets no answer.
     */
    fun sendHeartbeat(): Boolean {
        if (state != RadioState.READY || protocol != MeshProtocol.MESHTASTIC) return false
        val l = link ?: return false
        lastHeartbeatMs = clock.monotonicMs()
        return l.send(MeshProto.heartbeat(nextHeartbeatNonce()))
    }

    /**
     * Quietly re-reads the radio's own info (used by radio GPS to get its current full-precision position).
     * Does not change [state]; returns false if not connected and ready.
     */
    fun requestOwnInfo(): Boolean {
        if (state != RadioState.READY || protocol != MeshProtocol.MESHTASTIC) return false
        val l = link ?: return false
        return l.send(MeshProto.wantConfig(NONCE_ONLY_CONFIG))
    }

    val isReady get() = state == RadioState.READY

    /**
     * Where the connection stands while the radio is not ready: step, count, and whether the radio is still answering (for a
     * progress bar). Null when ready, disconnected or failed. Reads state only; nothing is sent to the radio.
     */
    fun progress(now: Long = clock.monotonicMs()): ConnectProgress? {
        if (state != RadioState.CONNECTING && state != RadioState.DOWNLOADING_CONFIG) return null
        val stepS = ((now - stepSinceMs) / 1000).toInt().coerceAtLeast(0)
        val heard = if (lastRxMs > stepSinceMs) lastRxMs else stepSinceMs
        val quietS = ((now - heard) / 1000).toInt().coerceAtLeast(0)
        val mc = protocol == MeshProtocol.MESHCORE && !probing
        val steps = if (mc) 4 else 3
        class S(val step: Int, val label: String, val count: Int?, val attempt: Int, val max: Int, val slowS: Int, val stuckS: Int,
                val slowHint: String?, val stuckHint: String?, val workingHint: String? = null)
        val s = when {
            state == RadioState.CONNECTING -> S(1, "Opening the connection", null, 1, 1, 12, 45,
                if (link?.kind == LinkKind.BLE) ConnectProgress.PAIRING_HINT else null, ConnectProgress.HELD_HINT)
            probing -> S(2, "Identifying the radio", null, probeTries, 3, 3, 8, null, ConnectProgress.HELD_HINT)
            mc && mcStage == McStage.CONTACTS -> S(4, "Reading known nodes", mcContacts, 1, 1, 5, 12,
                ConnectProgress.BIG_LIST_HINT, ConnectProgress.CONTACTS_HINT, ConnectProgress.BIG_LIST_HINT.takeIf { mcContacts > 0 })
            mc -> S(3, "Reading its settings", null, mcTries, 3, 4, 8, null,
                if (mcTries >= 3) ConnectProgress.HELD_HINT else ConnectProgress.RETRY_HINT)
            else -> S(3, "Reading settings and nodes", configItems, configAttempts.coerceAtLeast(1), 3, 6, 15, null,
                if (configAttempts >= 3) ConnectProgress.HELD_HINT else ConnectProgress.RETRY_HINT)
        }
        val health = when {
            quietS >= s.stuckS -> ConnectProgress.Health.STUCK
            quietS >= s.slowS -> ConnectProgress.Health.SLOW
            else -> ConnectProgress.Health.WORKING
        }
        val hint = when (health) {
            ConnectProgress.Health.WORKING -> s.workingHint
            ConnectProgress.Health.SLOW -> s.slowHint
            ConnectProgress.Health.STUCK -> s.stuckHint
        }
        return ConnectProgress(s.step, steps, s.label, s.count, s.attempt, s.max, stepS, quietS, health, hint)
    }
    /** Monotonic time of the last frame of any kind from the radio (link liveness; no RF involved). */
    val lastFromRadioMono: Long get() = lastRxMs

    /**
     * Frames that can only be an answer to a local probe, counted so a check can compare before and after (VER-01):
     * a queue-status frame that refers to no packet (the firmware's reply to a heartbeat; it does not echo the nonce, so this
     * shows "a heartbeat reply arrived", not which heartbeat), and the config_complete of the own-info request (exact nonce).
     * Ordinary mesh traffic and everything else from the radio count for neither.
     */
    var heartbeatReplies = 0; private set
    var ownInfoReplies = 0; private set
    val linkKind get() = link?.kind

    fun connect(newLink: RadioLink) {
        disconnect()
        link = newLink
        nodes.clear()
        probing = false; probeTries = 0; probeUnansweredOnUsb = false; mcStage = McStage.NONE
        info = RadioInfo(linkKind = newLink.kind)
        setState(RadioState.CONNECTING, newLink.description)
        newLink.start(this)
    }

    fun disconnect() {
        val l = link ?: return
        link = null
        if (protocol == MeshProtocol.MESHTASTIC && !probing) try { l.send(MeshProto.disconnect()) } catch (_: Exception) {}
        l.close()
        setState(RadioState.DISCONNECTED, "closed")
    }

    /** Periodic housekeeping (heartbeat keeps serial/TCP API sessions alive). */
    fun tick() {
        val l = link ?: return
        l.tick()
        val now = clock.monotonicMs()
        if (probing) { tickProbe(l, now); return }
        if (protocol == MeshProtocol.MESHCORE) { tickMeshCore(now); return }
        // Radio printed boot messages and went quiet without answering: it restarted after our request. Ask again.
        val boot = lastBootTextMs
        if (state == RadioState.DOWNLOADING_CONFIG && configItems == 0 && boot != null && boot > lastWantConfigMs &&
            now - boot >= 3_000 && configAttempts < 3) {
            lastBootTextMs = null
            requestConfig("radio restarted when the port opened; asking again")
            return
        }
        // Stalled handshake: nothing arriving for 15 s while waiting for config -> ask again (3 tries).
        if (state == RadioState.DOWNLOADING_CONFIG && now - lastWantConfigMs > 20_000 && now - lastRxMs > 15_000) {
            if (configAttempts >= 3) {
                if (probeUnansweredOnUsb && configItems == 0) {
                    setState(RadioState.FAILED, NO_REPLY_ON_USB)
                    return
                }
                setState(RadioState.FAILED, "radio stopped sending its configuration ($configItems items received). " +
                    "Close other apps connected to this radio and try again.")
                return
            }
            requestConfig("no response, asking again")
        }
        // Serial/TCP API sessions need regular traffic (TCP closes after 15 min idle); official clients send every 15–30 s.
        if (l.kind.isStream && state == RadioState.READY && protocol == MeshProtocol.MESHTASTIC && now - lastHeartbeatMs > STREAM_HEARTBEAT_MS) {
            l.send(MeshProto.heartbeat(nextHeartbeatNonce()))
            lastHeartbeatMs = now
        }
    }

    /**
     * Send a decoded packet. Returns the packet id, or null if not ready.
     * Only [meshsurvey.core.abtest.AbTestController] calls this, and only for
     * user-initiated tests to registered devices.
     */
    fun sendData(to: Long, port: Int, payload: ByteArray, wantAck: Boolean, channel: Int = 0, hopLimit: Int? = null): Long? {
        val l = link ?: return null
        if (state != RadioState.READY || protocol != MeshProtocol.MESHTASTIC) return null
        require(to != BROADCAST) { "broadcast sending is not permitted by this app" }
        require(port == Port.PRIVATE) { "only A/B test payloads may be sent" }
        transmitBlock()?.let { reason -> listeners.forEach { it.onDebugText("transmission refused: $reason") }; return null }
        val id = (random.nextLong(1, 0xffffffffL)) and 0xffffffffL
        return if (l.send(MeshProto.sendPacket(to, port, payload, id, wantAck, channel, hopLimit), permit(id, "test packet"))) { appTransmissions++; id } else null
    }

    /**
     * Observer acknowledgement: a text direct message of at most 5 characters to one node (never broadcast). Only
     * [meshsurvey.core.abtest.ReferenceController] calls this, while a reference session runs and the operator turned
     * acknowledgements on; spacing and hourly limits are enforced there ([meshsurvey.core.abtest.ObserverAck]).
     */
    /** [stillWanted] is asked again just before the queued answer is written: false (session ended, answers off) drops it. */
    fun sendAckText(to: Long, text: String, stillWanted: () -> Boolean = { true }): Long? {
        val l = link ?: return null
        if (state != RadioState.READY || protocol != MeshProtocol.MESHTASTIC) return null
        require(to != BROADCAST && to != 0L) { "acknowledgements go to one node only" }
        require(text.length in 1..5) { "acknowledgements are at most 5 characters" }
        transmitBlock()?.let { reason -> listeners.forEach { it.onDebugText("transmission refused: $reason") }; return null }
        val id = (random.nextLong(1, 0xffffffffL)) and 0xffffffffL
        return if (l.send(MeshProto.sendPacket(to, Port.TEXT, text.encodeToByteArray(), id, false, 0, null), permit(id, "DM answer", stillWanted))) { appTransmissions++; id } else null
    }

    /**
     * Remote admin to a node that lists this radio's public key as an admin key. Allowed here ([MeshProto.remoteAdminAllowed],
     * [MeshProto.REMOTE_ADMIN_FIELDS]): config and metadata reads, reboot, and since Dec 14 2026 a set_config of the node's
     * device, position or LoRa section carrying its session key. Every other AdminMessage field is refused. Which fields a
     * set_config may change, and to which values, is checked by [meshsurvey.core.admin.RemoteConfig] before this is called;
     * this gate only checks the message's shape. PKI-encrypted, never broadcast, never this radio itself. Only
     * [meshsurvey.core.admin.RemoteAdmin] calls this, from an explicit user action. RX-only and other blocks apply.
     */
    fun sendAdminRemote(to: Long, adminPayload: ByteArray): Long? {
        val l = link ?: return null
        if (state != RadioState.READY || protocol != MeshProtocol.MESHTASTIC) return null
        require(to != BROADCAST && to != 0L && to != info.myNodeNum) { "remote admin goes to one other node" }
        require(MeshProto.remoteAdminAllowed(adminPayload)) { "only reads, a keyed device/position/LoRa settings change, and reboot are allowed" }
        transmitBlock()?.let { reason -> listeners.forEach { it.onDebugText("transmission refused: $reason") }; return null }
        val id = (random.nextLong(1, 0xffffffffL)) and 0xffffffffL
        return if (l.send(MeshProto.sendAdminRemote(to, adminPayload, id), permit(id, "remote admin request"))) { appTransmissions++; id } else null
    }

    // ---------------- active probing (only meshsurvey.core.probe.ProbeController calls these) ----------------

    /** Meshtastic channel slots from the last config download: index -> (name, role 0 disabled / 1 primary / 2 secondary). */
    var channelSlots: Map<Int, Pair<String, Int>> = emptyMap(); private set
    /** MeshCore channel slots the radio has (from its device info); 8 if it did not say. */
    var mcMaxChannels = 8; private set

    /** The radio listed every one of its 8 channel slots in the last config download (disabled ones included). */
    val channelListComplete: Boolean get() = (0 until MESHTASTIC_CHANNEL_SLOTS).all { it in channelSlots }

    /**
     * The first disabled slot 1..7, or null. Only offered when the radio listed all 8 slots: a slot whose entry was lost on
     * the way (a dropped or undecodable frame) may hold a channel in use, and writing there would replace its key.
     */
    fun freeChannelSlot(): Int? = if (!channelListComplete) null else (1 until MESHTASTIC_CHANNEL_SLOTS).firstOrNull { channelSlots[it]?.second == 0 }

    /** Index of this app's own private Meshtastic channel ("meshsurvey", secondary), if the radio has it. */
    fun meshSurveyChannelIndex(): Int? = channelSlots.entries.firstOrNull { it.value.first == MESHSURVEY_CHANNEL && it.value.second == 2 }?.key

    /**
     * Adds the private "meshsurvey" channel (random 256-bit key, secondary) to the first disabled slot 1..7 of the local radio,
     * then re-reads the config. Never replaces a used slot. Returns the slot, or null (not ready, no free slot, already there).
     */
    fun addMeshSurveyChannel(psk: ByteArray): Int? {
        if (state != RadioState.READY || protocol != MeshProtocol.MESHTASTIC || meshSurveyChannelIndex() != null) return null
        require(psk.size == 32) { "the meshsurvey channel uses a 256-bit key" }
        val free = freeChannelSlot() ?: return null
        if (!sendAdminToLocalNode(MeshProto.adminSetChannel(free, MESHSURVEY_CHANNEL, psk))) return null
        listeners.forEach { it.onDebugText("added private channel \"$MESHSURVEY_CHANNEL\" in slot $free") }
        refreshConfig()
        return free
    }

    /** Traceroute to one other node (never broadcast, never this radio). Returns the packet id, or null if refused. */
    fun sendTraceroute(to: Long): Long? {
        val l = link ?: return null
        if (state != RadioState.READY || protocol != MeshProtocol.MESHTASTIC) return null
        require(to != BROADCAST && to != 0L && to != info.myNodeNum) { "traceroute goes to one other node" }
        transmitBlock()?.let { reason -> listeners.forEach { it.onDebugText("transmission refused: $reason") }; return null }
        val id = (random.nextLong(1, 0xffffffffL)) and 0xffffffffL
        return if (l.send(MeshProto.sendTraceroute(to, id), permit(id, "traceroute"))) { appTransmissions++; id } else null
    }

    /**
     * A ping broadcast on this app's own private "meshsurvey" channel only (no one else has its key), with want_ack so the
     * firmware reports an implicit acknowledgement when it hears a neighbour repeat it. Returns the packet id, or null.
     */
    fun sendChannelProbe(payload: ByteArray): Long? {
        val l = link ?: return null
        if (state != RadioState.READY || protocol != MeshProtocol.MESHTASTIC) return null
        val ch = meshSurveyChannelIndex() ?: return null
        require(payload.size in 1..32) { "channel pings are short" }
        transmitBlock()?.let { reason -> listeners.forEach { it.onDebugText("transmission refused: $reason") }; return null }
        val id = (random.nextLong(1, 0xffffffffL)) and 0xffffffffL
        return if (l.send(MeshProto.sendPacket(BROADCAST, Port.PRIVATE, payload, id, wantAck = true, channel = ch), permit(id, "channel ping"))) { appTransmissions++; id } else null
    }

    /**
     * Chat (Field Edition): a text message the user typed and pressed Send on, broadcast on channel slot [channel] or sent
     * to one node [to], with want_ack so the radio reports a neighbour repeating it or the node acknowledging it. Only
     * [meshsurvey.core.chat.ChatController] calls this. RX-only and Stop are honoured like every other send.
     */
    fun sendChatText(text: String, channel: Int, to: Long = BROADCAST): Long? {
        val l = link ?: return null
        if (state != RadioState.READY || protocol != MeshProtocol.MESHTASTIC) return null
        val bytes = text.encodeToByteArray()
        require(bytes.size in 1..200) { "chat messages are 1 to 200 bytes" }
        require(channelSlots[channel]?.second?.let { it != 0 } == true) { "channel $channel is not set up" }
        require(to != 0L && to != info.myNodeNum) { "not a node to message" }
        transmitBlock()?.let { reason -> listeners.forEach { it.onDebugText("transmission refused: $reason") }; return null }
        val id = (random.nextLong(1, 0xffffffffL)) and 0xffffffffL
        return if (l.send(MeshProto.sendPacket(to, Port.TEXT, bytes, id, wantAck = true, channel = channel), permit(id, "chat message"))) { appTransmissions++; id } else null
    }

    /** Chat (Field Edition): a MeshCore channel message the user typed and pressed Send on. */
    fun mcSendChatText(channel: Int, timestampS: Long, text: String): Boolean {
        val l = link ?: return false
        if (state != RadioState.READY || protocol != MeshProtocol.MESHCORE) return false
        require(channel in 0 until mcMaxChannels) { "no such MeshCore channel" }
        require(text.encodeToByteArray().size in 1..130) { "chat messages are 1 to 130 bytes" }
        transmitBlock()?.let { reason -> listeners.forEach { it.onDebugText("transmission refused: $reason") }; return false }
        return if (l.sendMeshCore(MeshCoreTx.sendChannelText(channel, timestampS, text), permit(-1, "chat message"))) { appTransmissions++; true } else false
    }

    /**
     * MeshCore direct message (Field Edition chat) to a contact the radio knows, by the first six bytes of its public key.
     * Plain text only, from the user's own Send; RX-only and Stop are honoured.
     */
    fun mcSendDirectText(pubKeyPrefix: ByteArray, timestampS: Long, text: String): Boolean {
        val l = link ?: return false
        if (state != RadioState.READY || protocol != MeshProtocol.MESHCORE) return false
        require(text.encodeToByteArray().size in 1..150) { "direct messages are 1 to 150 bytes" }
        transmitBlock()?.let { reason -> listeners.forEach { it.onDebugText("transmission refused: $reason") }; return false }
        return if (l.sendMeshCore(MeshCoreAdminProto.directText(pubKeyPrefix, timestampS, text), permit(-1, "direct message"))) { appTransmissions++; true } else false
    }

    /**
     * MeshCore: read the messages the radio queues (direct messages, channel messages, CLI replies from nodes this radio
     * administers) when it says some are waiting. Each message read is taken OUT of the radio's queue, so the user's own
     * MeshCore app never sees it, and MeshSurvey keeps it in memory only. Off by default: connecting or surveying never
     * reads the inbox. Only the user's switch ([mcSetSyncMessages]) turns it on, for this connection; it goes off again
     * whenever the radio stops being ready (review M2).
     */
    var mcSyncMessages = false
        private set
    private val _mcSync = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** [mcSyncMessages] for the screens. */
    val mcSyncFlow: kotlinx.coroutines.flow.StateFlow<Boolean> = _mcSync

    /** The user's switch for [mcSyncMessages]. Turning it on also reads what is already waiting. Only for a ready MeshCore radio. */
    fun mcSetSyncMessages(on: Boolean) {
        mcSyncMessages = on && state == RadioState.READY && protocol == MeshProtocol.MESHCORE
        _mcSync.value = mcSyncMessages
        if (mcSyncMessages) sendMc(MeshCoreAdminProto.syncNext())
    }

    /** MeshCore: this radio's own radio stats (noise floor, last RSSI/SNR, airtime). Local to the radio, nothing is sent over the air. */
    fun mcReadRadioStats(): Boolean {
        if (state != RadioState.READY || protocol != MeshProtocol.MESHCORE) return false
        return sendMc(NoiseFloor.request())
    }

    /**
     * MeshCore remote administration (Field Edition): log in to, read status or telemetry from, or send a CLI command to a
     * repeater, room server or sensor. Only [meshsurvey.core.admin.MeshCoreAdmin] calls this, after the user chose the node
     * (and confirmed any change by name). Plain text messages are not sent here; RX-only and Stop are honoured.
     */
    fun mcAdminSend(frame: ByteArray, what: String): Boolean {
        val l = link ?: return false
        if (state != RadioState.READY || protocol != MeshProtocol.MESHCORE) return false
        val code = frame.firstOrNull()?.toInt()?.and(0xff) ?: return false
        require(code in MeshCoreAdminProto.REMOTE_COMMANDS) { "MeshCore command $code is not an admin request" }
        if (code == MeshCoreAdminProto.CMD_SEND_TXT_MSG) require(frame.size > 1 && frame[1].toInt() == MeshCoreAdminProto.TXT_CLI) { "only CLI commands" }
        transmitBlock()?.let { reason -> listeners.forEach { it.onDebugText("transmission refused: $reason") }; return false }
        return if (l.sendMeshCore(frame, permit(-1, what))) { appTransmissions++; true } else false
    }

    /** Reads every MeshCore channel slot (answers arrive as RESP_CHANNEL_INFO through onMeshCoreResponse). */
    fun mcReadChannels(): Boolean {
        if (state != RadioState.READY || protocol != MeshProtocol.MESHCORE) return false
        return (0 until mcMaxChannels).all { sendMc(MeshCoreTx.getChannel(it)) }
    }

    /** Writes the public #wardriving channel into slot [index], which the caller saw empty. Nothing else is ever written. */
    fun mcAddWardrivingChannel(index: Int): Boolean {
        if (state != RadioState.READY || protocol != MeshProtocol.MESHCORE || index !in 0 until mcMaxChannels) return false
        val frame = MeshCoreTx.setChannel(index, MeshCoreTx.WARDRIVING_NAME, MeshCoreTx.WARDRIVING_SECRET)
        listeners.forEach { it.onDebugText("adding MeshCore channel ${MeshCoreTx.WARDRIVING_NAME} in slot $index") }
        return link?.sendMeshCore(frame) == true
    }

    /**
     * A MeshCore command that transmits: a #wardriving ping (channel message starting "MS:"), a zero-hop discovery or a
     * zero-hop trace. RX-only, Stop and [still] are asked again before the frame is written.
     */
    fun sendMcRadiating(frame: ByteArray, what: String, still: () -> Boolean = { true }, onCancelled: () -> Unit = {}): Boolean {
        val l = link ?: return false
        if (state != RadioState.READY || protocol != MeshProtocol.MESHCORE) return false
        val code = frame.firstOrNull()?.toInt()?.and(0xff) ?: return false
        require(code in MeshCoreTx.RADIATING_COMMANDS) { "MeshCore command $code is not a probe" }
        if (code == MeshCoreTx.CMD_SEND_CHANNEL_TXT_MSG) {
            require(frame.size > 7 && frame.copyOfRange(7, frame.size).decodeToString().startsWith(MeshCoreTx.PING_PREFIX)) { "only MeshSurvey pings are sent" }
        }
        transmitBlock()?.let { reason -> listeners.forEach { it.onDebugText("transmission refused: $reason") }; return false }
        return if (l.sendMeshCore(frame, permit(-1, what, still, onCancelled))) { appTransmissions++; true } else false
    }

    // ---------------- RadioLink.Listener ----------------

    override fun onLinkState(state: LinkState, detail: String) {
        when (state) {
            LinkState.CONNECTING -> setState(RadioState.CONNECTING, detail)
            LinkState.CONNECTED -> {
                configAttempts = 0
                lastHeartbeatMs = clock.monotonicMs()
                when (link?.detectedProtocol) {
                    MeshProtocol.MESHTASTIC -> requestConfig("connected; requesting configuration")
                    MeshProtocol.MESHCORE -> startMeshCore(null)
                    null -> startProbe()
                }
            }
            LinkState.DISCONNECTED -> setState(RadioState.DISCONNECTED, detail)
            LinkState.FAILED -> setState(RadioState.FAILED, detail)
        }
    }

    override fun onDebugText(text: String) {
        // Console text before any config arrives usually means the radio is booting: many ESP32 boards
        // restart when a USB port is opened. tick() asks for the config again once the boot output stops.
        if ((state == RadioState.DOWNLOADING_CONFIG && configItems == 0) || probing) lastBootTextMs = clock.monotonicMs()
        listeners.forEach { it.onDebugText(text) }
    }

    override fun onFromRadio(bytes: ByteArray) {
        lastRxMs = clock.monotonicMs()
        if (protocol != MeshProtocol.MESHTASTIC) return
        if (probing) {   // a Meshtastic frame while probing: it is a Meshtastic radio
            probing = false
            link?.setProtocol(MeshProtocol.MESHTASTIC)
            configAttempts = 0
            requestConfig("Meshtastic radio; requesting configuration")
            return
        }
        if (state == RadioState.DOWNLOADING_CONFIG) {
            configItems++
            if (configItems == 1 || configItems % 10 == 0) setState(RadioState.DOWNLOADING_CONFIG, "$configItems items received")
        }
        val msg = try { MeshProto.decodeFromRadio(bytes) } catch (e: Exception) {
            listeners.forEach { it.onDebugText("undecodable FromRadio (${bytes.size} B): ${e.message}") }
            return
        }
        when (msg) {
            is FromRadioMsg.MyInfo -> updateInfo(info.copy(myNodeNum = msg.myNodeNum))
            is FromRadioMsg.Node -> {
                nodes[msg.node.num] = msg.node; listeners.forEach { it.onNode(msg.node) }
                if (msg.node.num == info.myNodeNum) msg.raw?.let { raw ->
                    runCatching { MeshProto.decodeNodeInfoPosition(raw) }.getOrNull()?.let { p -> listeners.forEach { it.onOwnPosition(p, true) } }
                }
            }
            is FromRadioMsg.LoraConfig -> updateInfo(applyLora(msg.cfg))
            is FromRadioMsg.DeviceConfig -> updateInfo(info.copy(deviceRaw = msg.raw))
            is FromRadioMsg.PositionConfig -> updateInfo(info.copy(positionRaw = msg.raw))
            is FromRadioMsg.Metadata -> updateInfo(applyMeta(msg.meta))
            is FromRadioMsg.Channel -> {
                channelSlots = channelSlots + (msg.index to (msg.name to msg.role))
                if (msg.role == 1) updateInfo(info.copy(primaryChannelName = msg.name))
            }
            is FromRadioMsg.ConfigComplete -> if (msg.nonce == nonce) setState(RadioState.READY, "config received ($configItems items)")
                else if (msg.nonce == NONCE_ONLY_CONFIG) ownInfoReplies++
                else listeners.forEach { it.onDebugText("ignored config_complete_id ${msg.nonce} (waiting for $nonce)") }
            is FromRadioMsg.Packet -> {
                val rx = ReceivedPacket(msg.packet, clock.wallMs(), clock.monotonicMs(), state != RadioState.READY)
                learnFromPacket(msg.packet)
                listeners.forEach { it.onPacket(rx) }
            }
            is FromRadioMsg.Rebooted -> {
                // Node rebooted: re-request config on the same link.
                configAttempts = 0
                requestConfig("radio rebooted")
            }
            is FromRadioMsg.Log -> listeners.forEach { it.onDebugText(msg.text) }
            is FromRadioMsg.QueueStatus -> { if (msg.meshPacketId == 0L) heartbeatReplies++; listeners.forEach { it.onQueueStatus(msg.res, msg.free, msg.maxLen, msg.meshPacketId) } }
            else -> {}
        }
    }

    private fun learnFromPacket(p: MeshPacketRx) {
        val payload = p.payload ?: return
        try {
            if (p.portnum == Port.NODEINFO) {
                val (ln, sn, role) = MeshProto.decodeUser(payload)
                val old = nodes[p.from]
                val n = NodeRecord(p.from, old?.userId, ln ?: old?.longName, sn ?: old?.shortName, old?.hwModel,
                    role ?: old?.role, old?.lat, old?.lon, p.rxTime, p.snr, p.hopsAway, p.viaMqtt)
                nodes[p.from] = n; listeners.forEach { it.onNode(n) }
            } else if (p.portnum == Port.POSITION) {
                if (p.from == info.myNodeNum) MeshProto.decodePositionInfo(payload)?.let { own -> listeners.forEach { it.onOwnPosition(own, false) } }
                val pos = MeshProto.decodePosition(payload) ?: return
                val old = nodes[p.from]
                val n = NodeRecord(p.from, old?.userId, old?.longName, old?.shortName, old?.hwModel, old?.role,
                    pos.first, pos.second, p.rxTime, p.snr, p.hopsAway, p.viaMqtt)
                nodes[p.from] = n; listeners.forEach { it.onNode(n) }
            }
        } catch (_: Exception) { /* malformed payload: ignore for node table */ }
    }

    private fun applyLora(c: LoraConfigInfo) = info.copy(
        preset = c.presetName, region = c.regionName, channelNum = c.channelNum,
        overrideFrequencyMhz = c.overrideFrequencyMhz?.toDouble(), txEnabled = c.txEnabled, hopLimit = c.hopLimit,
        modemPreset = c.modemPreset ?: 0, usePreset = c.usePreset, regionCode = c.region ?: 0, loraRaw = c.raw,
        frequencyOffsetMhz = c.frequencyOffsetMhz?.toDouble(), bandwidth = c.bandwidth, spreadFactor = c.spreadFactor, codingRate = c.codingRate,
        txPowerDbm = c.txPower,
    )

    /** Re-requests the full config (used to confirm a configuration change). */
    fun refreshConfig() {
        if (link == null || protocol != MeshProtocol.MESHTASTIC) return
        configAttempts = 0
        requestConfig("re-reading configuration")
    }

    private fun requestConfig(detail: String) {
        val l = link ?: return
        channelSlots = emptyMap()
        nonce = random.nextLong(1, 0x7fffffffL)
        configItems = 0
        lastBootTextMs = null
        configAttempts++
        lastWantConfigMs = clock.monotonicMs()
        setState(RadioState.DOWNLOADING_CONFIG, if (configAttempts > 1) "$detail (try $configAttempts of 3)" else detail)
        l.send(MeshProto.wantConfig(nonce))
    }

    /**
     * Sends an AdminMessage to the locally connected node only. Used exclusively by
     * [meshsurvey.core.preset.PresetManager] after explicit user approval.
     */
    fun sendAdminToLocalNode(adminPayload: ByteArray): Boolean {
        val l = link ?: return false
        val me = info.myNodeNum ?: return false
        if (state != RadioState.READY || protocol != MeshProtocol.MESHTASTIC) return false
        return l.send(MeshProto.sendAdminLocal(me, adminPayload, random.nextLong(1, 0xffffffffL)))
    }

    // ---------------- protocol probe ----------------

    private fun startProbe() {
        probing = true
        probeTries++
        probeSentMs = clock.monotonicMs()
        setState(RadioState.DOWNLOADING_CONFIG, "identifying the radio (MeshCore or Meshtastic)")
        link?.sendMeshCore(MeshCore.deviceQuery())
    }

    private fun tickProbe(l: RadioLink, now: Long) {
        val boot = lastBootTextMs
        // Console output: the board is probably restarting (many ESP32 boards reset when the port opens). Wait until
        // it has been quiet for 3 s, then ask once more.
        if (boot != null && now - boot < 3_000) return
        if (boot != null && boot >= probeSentMs && probeTries < 3) { lastBootTextMs = null; startProbe(); return }
        if (now - probeSentMs < 2_500) return
        probing = false
        lastBootTextMs = null
        probeUnansweredOnUsb = l.kind == LinkKind.SERIAL
        l.setProtocol(MeshProtocol.MESHTASTIC)
        configAttempts = 0
        requestConfig("no MeshCore companion reply; trying Meshtastic (not confirmed yet)")
    }

    // ---------------- MeshCore (listen-only) ----------------

    override fun onMeshCoreFrame(bytes: ByteArray) {
        lastRxMs = clock.monotonicMs()
        if (bytes.isEmpty()) return
        if (probing) {
            probing = false
            link?.setProtocol(MeshProtocol.MESHCORE)
            startMeshCore(bytes)
            return
        }
        if (protocol != MeshProtocol.MESHCORE) return
        handleMeshCore(bytes)
    }

    private fun sendMc(frame: ByteArray): Boolean {
        val code = frame.firstOrNull()?.toInt()?.and(0xff) ?: return false
        // Last line of defence: only local, non-transmitting requests go through here. Transmissions use [sendMcRadiating];
        // SET_CHANNEL only through [mcAddWardrivingChannel].
        check(code in MeshCore.ALLOWED_COMMANDS || code == MeshCoreTx.CMD_GET_CHANNEL || code == NoiseFloor.CMD_GET_STATS ||
            code == MeshCoreAdminProto.CMD_SYNC_NEXT_MESSAGE) { "MeshCore command $code is not permitted" }
        return link?.sendMeshCore(frame) == true
    }

    private fun startMeshCore(firstFrame: ByteArray?) {
        updateInfo(info.copy(protocol = MeshProtocol.MESHCORE))
        mcTries = 0
        mcContacts = 0
        mcFramesSeen = false
        firstFrame?.let { handleMeshCore(it) }
        mcRequestSelf()
    }

    private fun mcRequestSelf() {
        mcTries++
        mcStage = McStage.SELF_INFO
        mcStageMs = clock.monotonicMs()
        setState(RadioState.DOWNLOADING_CONFIG, "MeshCore radio; reading its settings" + if (mcTries > 1) " (try $mcTries of 3)" else "")
        sendMc(MeshCore.appStart())
        if (info.firmware == null) sendMc(MeshCore.deviceQuery())
    }

    private fun tickMeshCore(now: Long) {
        when (mcStage) {
            McStage.SELF_INFO -> if (now - mcStageMs > 8_000) {
                if (mcTries >= 3) {
                    mcStage = McStage.NONE
                    setState(RadioState.FAILED, if (link?.kind == LinkKind.BLE && !mcFramesSeen) MESHCORE_SILENT_ON_BLE else MESHCORE_NO_ANSWER)
                }
                else mcRequestSelf()
            }
            McStage.CONTACTS -> if (now - mcStageMs > 15_000) mcReady("contact list incomplete ($mcContacts received)")
            McStage.READY -> if (now - mcLastBatteryMs >= 60_000) { mcLastBatteryMs = now; sendMc(MeshCore.getBattery()) }
            McStage.NONE -> {}
        }
    }

    private fun mcReady(detail: String) {
        mcStage = McStage.READY
        mcLastBatteryMs = clock.monotonicMs()
        sendMc(MeshCore.getBattery())
        setState(RadioState.READY, detail)
    }

    private fun handleMeshCore(f: ByteArray) {
        mcFramesSeen = true
        when (f[0].toInt() and 0xff) {
            MeshCore.RESP_SELF_INFO -> MeshCore.decodeSelfInfo(f)?.let { si ->
                val label = buildString {
                    append("MC ")
                    si.frequencyMhz?.let { append(trimNum(it, 3)) } ?: append("?")
                    si.bandwidthKhz?.let { append("/BW").append(trimNum(it, 2)) }
                    si.spreadingFactor?.let { append("/SF").append(it) }
                }
                updateInfo(info.copy(
                    myNodeNum = MeshCoreIds.fromPrefix(si.publicKey.copyOfRange(0, 4)), nodeName = si.name, publicKeyHex = si.publicKey.toHex(),
                    preset = label, overrideFrequencyMhz = si.frequencyMhz, spreadFactor = si.spreadingFactor, codingRate = si.codingRate,
                    txPowerDbm = si.txPowerDbm, txEnabled = true,
                ))
                if (mcStage == McStage.SELF_INFO) {
                    mcStage = McStage.CONTACTS
                    mcStageMs = clock.monotonicMs()
                    setState(RadioState.DOWNLOADING_CONFIG, "MeshCore ${si.name}: reading known nodes")
                    sendMc(MeshCore.getContacts())
                }
            }
            MeshCore.RESP_DEVICE_INFO -> MeshCore.decodeDeviceInfo(f)?.let { d ->
                val fw = listOfNotNull("MeshCore", d.version ?: "fw ${d.firmwareCode}", d.buildDate?.let { "($it)" }).joinToString(" ")
                updateInfo(info.copy(firmware = fw + (d.model?.let { " · $it" } ?: "")))
                d.maxChannels?.let { mcMaxChannels = it }
            }
            MeshCore.RESP_CONTACTS_START -> { mcStageMs = clock.monotonicMs() }
            MeshCore.RESP_CONTACT, MeshCore.PUSH_NEW_ADVERT -> MeshCore.decodeContact(f)?.let { c ->
                mcContacts++
                mcStageMs = clock.monotonicMs()
                listeners.forEach { it.onMeshCoreNode(c.keyHex, c.type, c.name.ifEmpty { null }, c.lat, c.lon, true) }
                listeners.forEach { it.onMeshCoreContactPath(c.keyHex, c.outPathLen, c.outPath) }
            }
            MeshCore.RESP_END_OF_CONTACTS -> if (mcStage == McStage.CONTACTS) mcReady("$mcContacts known nodes")
            MeshCore.RESP_ERR -> if (mcStage == McStage.CONTACTS) mcReady("contact list not available") else listeners.forEach { it.onMeshCoreResponse(f) }
            MeshCore.RESP_BATT_AND_STORAGE -> MeshCore.decodeBatteryMv(f)?.let { mv -> listeners.forEach { it.onMeshCoreBattery(mv) } }
            MeshCore.PUSH_LOG_RX_DATA -> {
                val rx = try { MeshCore.decodeRx(f) } catch (_: Exception) { null }
                if (rx == null) { listeners.forEach { it.onDebugText("undecodable MeshCore packet (${f.size} B)") }; return }
                rx.advert?.let { a -> listeners.forEach { it.onMeshCoreNode(a.keyHex, a.type, a.name, a.lat, a.lon, false) } }
                listeners.forEach { it.onMeshCoreRx(rx, clock.wallMs(), state != RadioState.READY) }
            }
            MeshCore.RESP_OK, MeshCoreTx.RESP_SENT, MeshCoreTx.RESP_CHANNEL_INFO, MeshCoreTx.PUSH_CONTROL_DATA, MeshCoreTx.PUSH_TRACE_DATA,
            NoiseFloor.RESP_STATS, MeshCoreAdminProto.PUSH_SEND_CONFIRMED, MeshCoreAdminProto.PUSH_LOGIN_SUCCESS, MeshCoreAdminProto.PUSH_LOGIN_FAIL,
            MeshCoreAdminProto.PUSH_STATUS_RESPONSE, MeshCoreAdminProto.PUSH_TELEMETRY_RESPONSE ->
                listeners.forEach { it.onMeshCoreResponse(f) }
            MeshCore.PUSH_MSG_WAITING -> if (mcSyncMessages && state == RadioState.READY) sendMc(MeshCoreAdminProto.syncNext())
            MeshCoreAdminProto.RESP_CONTACT_MSG_RECV, MeshCoreAdminProto.RESP_CONTACT_MSG_RECV_V3,
            MeshCoreAdminProto.RESP_CHANNEL_MSG_RECV, MeshCoreAdminProto.RESP_CHANNEL_MSG_RECV_V3 -> {
                listeners.forEach { it.onMeshCoreResponse(f) }
                if (mcSyncMessages) sendMc(MeshCoreAdminProto.syncNext())   // keep reading until the radio says there are no more
            }
            MeshCoreAdminProto.RESP_NO_MORE_MESSAGES -> {}
            else -> {}   // adverts by key, message-waiting notices etc.: not needed for listening
        }
    }

    private fun trimNum(v: Double, d: Int): String {
        var m = 1.0; repeat(d) { m *= 10 }
        val r = kotlin.math.round(v * m) / m
        return if (r == kotlin.math.floor(r)) r.toLong().toString() else r.toString()
    }

    private fun applyMeta(m: DeviceMetadataInfo) = info.copy(firmware = m.firmwareVersion, hwModel = m.hwModel)

    private fun updateInfo(i: RadioInfo) { info = i; listeners.forEach { it.onRadioInfo(i) } }

    private fun setState(s: RadioState, detail: String) {
        val key = "$s/$probing/$probeTries/$mcStage/$mcTries/$configAttempts"
        if (key != stepKey) { stepKey = key; stepSinceMs = clock.monotonicMs() }
        state = s
        if (s != RadioState.READY && mcSyncMessages) { mcSyncMessages = false; _mcSync.value = false }
        listeners.forEach { it.onRadioState(s, detail) }
    }
}
