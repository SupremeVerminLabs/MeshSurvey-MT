package meshsurvey.core.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.radio.MeshCore
import meshsurvey.core.radio.MeshCoreTx
import meshsurvey.core.radio.MeshCoreAdminProto
import meshsurvey.core.util.hexToBytes
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioClient
import meshsurvey.core.radio.RadioListener
import meshsurvey.core.radio.RadioState
import meshsurvey.core.radio.ReceivedPacket
import meshsurvey.core.util.Clock
import meshsurvey.core.util.Sha256

/** What became of a message this app sent. */
enum class ChatStatus(val label: String) {
    SENDING("sending"), SENT("sent"),
    /** Meshtastic: a neighbour was heard repeating the channel message (an implicit acknowledgement). */
    HEARD("a neighbour repeated it"),
    /** Meshtastic direct message: the node it was for acknowledged it. */
    DELIVERED("delivered"),
    FAILED("not delivered"),
}

data class ChatMessage(
    /** Local id, unique in this log. */
    val id: Long,
    val ms: Long,
    /** Channel slot on the radio. */
    val channel: Int,
    /** For a direct message: the other node. */
    val peer: Long?,
    val fromNode: Long?,
    val fromName: String?,
    val text: String,
    val mine: Boolean,
    val status: ChatStatus?,
    val snr: Double?, val rssi: Int?,
    /** Hops the message took to reach this radio (0 = heard straight from the sender), if known. */
    val hops: Int?,
    /** Packet id on the air (Meshtastic), used to match acknowledgements. */
    val packetId: Long?,
    val note: String? = null,
)

data class ChatChannel(val index: Int, val name: String) {
    val label: String get() = name.ifBlank { if (index == 0) "Primary" else "Channel $index" }
}

class ChatState(
    val protocol: MeshProtocol,
    val channels: List<ChatChannel>,
    /** Oldest first. */
    val messages: List<ChatMessage>,
    /** Messages received while the channel was not open. */
    val unread: Map<Int, Int>,
    val note: String? = null,
)

/**
 * Basic text chat on one radio: read and send messages on the channels the radio has set up (Meshtastic and MeshCore),
 * and direct messages to one node (Meshtastic). Messages live in memory only while the app runs; like the rest of the
 * app, message text is never written to the database or exports. Sending only happens from the user's own Send.
 *
 * Meshtastic: TEXT_MESSAGE_APP packets, want_ack set, so the radio reports a neighbour repeating a channel message or the
 * destination acknowledging a direct message. MeshCore: channel messages through the companion's send command; incoming
 * channel messages are read from the radio's raw packet log and decrypted with the channel secrets the radio reports.
 */
class ChatController(private val radio: RadioClient, private val clock: Clock, private val nameOf: (Long) -> String? = { null }) : RadioListener {
    private var nextId = 1L
    private val log = ArrayList<ChatMessage>()
    private val unread = HashMap<Int, Int>()
    private val mcChannels = HashMap<Int, MeshCoreTx.ChannelInfo>()
    private var mcRead = false
    /** The radio the messages in [log] came through. */
    private var lastNode: Long? = null
    var open: Int? = null; private set
    private val _state = MutableStateFlow(ChatState(MeshProtocol.MESHTASTIC, emptyList(), emptyList(), emptyMap()))
    val state: StateFlow<ChatState> = _state

    fun channels(): List<ChatChannel> = when (radio.protocol) {
        MeshProtocol.MESHTASTIC -> radio.channelSlots.filter { it.value.second != 0 }.toSortedMap().map { ChatChannel(it.key, it.value.first) }
        MeshProtocol.MESHCORE -> mcChannels.values.filter { !it.isEmpty }.sortedBy { it.index }.map { ChatChannel(it.index, it.name) }
    }

    /** The chat screen opened [channel] (null = closed): its unread count clears. MeshCore channels are read on first open. */
    fun opened(channel: Int?) {
        open = channel
        channel?.let { unread.remove(it) }
        if (radio.protocol == MeshProtocol.MESHCORE && !mcRead) mcRead = radio.mcReadChannels()
        publish()
    }

    /** Why [text] cannot be sent as it is, or null if it can. */
    fun problem(text: String): String? {
        val n = text.trim().encodeToByteArray().size
        val max = if (radio.protocol == MeshProtocol.MESHCORE) MESHCORE_MAX_BYTES else MESHTASTIC_MAX_BYTES
        return when {
            n == 0 -> "Type a message first."
            n > max -> "Too long: $n of $max bytes."
            else -> null
        }
    }

    /**
     * Sends [text] on [channel], or to node [to] (Meshtastic only). Returns null when it went to the radio, otherwise why
     * not. The message shows at once as "sending".
     */
    fun send(channel: Int, text: String, to: Long? = null): String? {
        val t = text.trim()
        problem(t)?.let { return it }
        if (channels().none { it.index == channel }) return "That channel is not set up on this radio."
        val now = clock.wallMs()
        return when (radio.protocol) {
            MeshProtocol.MESHTASTIC -> {
                val id = radio.sendChatText(t, channel, to ?: BROADCAST) ?: return refusal()
                add(ChatMessage(nextId++, now, channel, to, radio.info.myNodeNum, null, t, true, ChatStatus.SENDING, null, null, null, id))
                null
            }
            MeshProtocol.MESHCORE -> {
                if (to != null) {
                    val key = mcKeys[to]?.hexToBytes() ?: return "That node isn't in this radio's contacts yet. It shows up once the radio hears it advertise."
                    if (t.encodeToByteArray().size > MESHCORE_DM_MAX_BYTES) return "Too long: ${t.encodeToByteArray().size} of $MESHCORE_DM_MAX_BYTES bytes."
                    if (!radio.mcSendDirectText(key, now / 1000, t)) return refusal()
                    add(ChatMessage(nextId++, now, 0, to, null, null, t, true, ChatStatus.SENDING, null, null, null, null))
                    return null
                }
                if (!radio.mcSendChatText(channel, now / 1000, t)) return refusal()
                add(ChatMessage(nextId++, now, channel, null, null, null, t, true, ChatStatus.SENDING, null, null, null, null))
                null
            }
        }
    }

    private fun refusal() = "The radio did not take it (not connected, receive-only is on, or Stop is on)."

    // ---------------------------------------------------------------- radio events

    /** Channels and contacts belong to the radio they were read from: they are dropped with the connection and read again. */
    override fun onRadioState(state: RadioState, detail: String) {
        when (state) {
            RadioState.CONNECTING, RadioState.DISCONNECTED, RadioState.FAILED -> {
                mcChannels.clear(); mcKeys.clear(); mcRead = false; publish()
            }
            RadioState.READY -> {
                // A different radio: the messages on screen were on the other one's channels, so they would sit under wrong names.
                val me = radio.info.myNodeNum
                if (me != null && lastNode != null && me != lastNode) { log.clear(); unread.clear() }
                if (me != null) lastNode = me
                if (open != null && radio.protocol == MeshProtocol.MESHCORE && !mcRead) mcRead = radio.mcReadChannels()
                publish()
            }
            else -> {}
        }
    }

    override fun onPacket(rx: ReceivedPacket) {
        val p = rx.packet
        when (p.portnum) {
            Port.TEXT -> {
                if (rx.duringConfigDownload && p.from == radio.info.myNodeNum) return
                val text = p.payload?.decodeToString() ?: return
                val dm = p.to != BROADCAST
                add(ChatMessage(nextId++, rx.phoneTimeMs, p.channel ?: 0, if (dm) p.from else null, p.from, nameOf(p.from), text, false, null,
                    p.snr?.toDouble(), p.rssi, p.hopsAway, p.id))
            }
            Port.ROUTING -> {
                val req = p.requestId ?: return
                val i = log.indexOfLast { it.mine && it.packetId == req }
                if (i < 0) return
                val err = p.payload?.let { runCatching { Wire.parse(it).f(3)?.int }.getOrNull() } ?: 0
                val m = log[i]
                log[i] = when {
                    err != 0 -> m.copy(status = ChatStatus.FAILED, note = routingNote(err))
                    m.peer != null && p.from == m.peer -> m.copy(status = ChatStatus.DELIVERED)
                    m.peer != null -> m.copy(status = ChatStatus.HEARD)   // relayed on, the destination has not answered yet
                    else -> m.copy(status = ChatStatus.HEARD)
                }
                publish()
            }
        }
    }

    override fun onMeshCoreResponse(frame: ByteArray) {
        when (frame.firstOrNull()?.toInt()?.and(0xff)) {
            MeshCoreTx.RESP_CHANNEL_INFO -> MeshCoreTx.decodeChannelInfo(frame)?.let { mcChannels[it.index] = it; publish() }
            MeshCoreAdminProto.RESP_CHANNEL_MSG_RECV, MeshCoreAdminProto.RESP_CHANNEL_MSG_RECV_V3,
            MeshCoreAdminProto.RESP_CONTACT_MSG_RECV, MeshCoreAdminProto.RESP_CONTACT_MSG_RECV_V3 -> MeshCoreAdminProto.parseMessage(frame)?.let(::synced)
            MeshCoreTx.RESP_SENT -> {
                val i = log.indexOfFirst { it.mine && it.status == ChatStatus.SENDING }
                if (i >= 0) {
                    // a direct message gets the acknowledgement code to wait for; a channel message has none
                    val ack = if (log[i].peer != null) MeshCoreAdminProto.sentAck(frame)?.first else null
                    log[i] = log[i].copy(status = ChatStatus.SENT, packetId = ack ?: log[i].packetId); publish()
                }
            }
            MeshCoreAdminProto.PUSH_SEND_CONFIRMED -> {
                val ack = MeshCoreAdminProto.confirmed(frame)?.first ?: return
                val i = log.indexOfLast { it.mine && it.peer != null && it.packetId == ack }
                if (i >= 0) { log[i] = log[i].copy(status = ChatStatus.DELIVERED); publish() }
            }
        }
    }

    private val mcNames = HashMap<String, String>()
    /** MeshCore: node id to the start of its public key (12 hex digits), for direct messages. */
    private val mcKeys = HashMap<Long, String>()

    override fun onMeshCoreNode(publicKeyHex: String, type: Int, name: String?, lat: Double?, lon: Double?, fromContacts: Boolean) {
        if (publicKeyHex.length < 12) return
        if (name != null) mcNames[publicKeyHex.take(12)] = name
        // companions and room servers take direct messages; repeaters (type 2) and sensors don't
        if (type == 1 || type == 3) publicKeyHex.take(8).hexToBytes()?.let { mcKeys[meshsurvey.core.radio.MeshCoreIds.fromPrefix(it)] = publicKeyHex.take(12) }
    }

    /** Nodes this radio can send a direct message to, with a name where one is known (MeshCore: its contacts). */
    fun directPeers(): List<Pair<Long, String?>> = when (radio.protocol) {
        MeshProtocol.MESHCORE -> mcKeys.map { (id, key) -> id to mcNames[key] }
        MeshProtocol.MESHTASTIC -> emptyList()
    }

    /** A message the MeshCore radio handed over on sync: channel messages it decrypted, and direct messages to this radio. */
    private fun synced(m: MeshCoreAdminProto.Message) {
        if (m.txtType != MeshCoreAdminProto.TXT_PLAIN) return
        val now = clock.wallMs()
        if (m.channel != null) {
            val name = m.text.substringBefore(": ", "").ifBlank { null }
            val body = m.text.substringAfter(": ", m.text)
            if (body.startsWith(MeshCoreTx.PING_PREFIX)) return
            if (ownEchoOrRepeat(m.channel, name, body, now)) return
            add(ChatMessage(nextId++, now, m.channel, null, null, name, body, false, null, m.snr, null, mcHops(m.pathLen), null))
        } else {
            val prefix = m.prefixHex ?: return
            val peer = meshsurvey.core.radio.MeshCoreIds.fromPrefix(prefix.take(8).hexToBytes() ?: return)
            add(ChatMessage(nextId++, now, 0, peer, peer, mcNames[prefix], m.text, false, null, m.snr, null, mcHops(m.pathLen), null))
        }
    }

    override fun onMeshCoreRx(rx: MeshCore.RxPacket, phoneTimeMs: Long, duringSetup: Boolean) {
        if (rx.payloadType != MeshCore.PayloadType.GRP_TXT) return
        for (c in mcChannels.values) {
            if (c.isEmpty) continue
            val text = MeshCoreTx.decryptGroupText(rx.payload, c.secret, channelHash(c.secret)) ?: continue
            if (text.substringAfter(": ", text).startsWith(MeshCoreTx.PING_PREFIX)) return   // this app's survey pings
            val name = text.substringBefore(": ", "").ifBlank { null }
            val body = text.substringAfter(": ", text)
            if (ownEchoOrRepeat(c.index, name, body, phoneTimeMs)) return
            add(ChatMessage(nextId++, phoneTimeMs, c.index, null, null, name, body, false, null, rx.snr, rx.rssi, rx.path.size, null))
            return
        }
    }

    /**
     * MeshCore floods a channel message through every repeater, and the radio logs each copy it hears: our own message coming
     * back, and someone else's arriving again along another path. Our own echo is not a new message; it shows that a
     * neighbour repeated ours (marked HEARD). A copy of a message already shown (same channel, sender and text within two
     * minutes) is dropped.
     */
    private fun ownEchoOrRepeat(channel: Int, name: String?, body: String, now: Long): Boolean {
        val mine = log.indexOfLast { it.mine && it.peer == null && it.channel == channel && it.text == body && now - it.ms in -5_000..ECHO_WINDOW_MS }
        if (mine >= 0) {
            val m = log[mine]
            if (m.status == ChatStatus.SENDING || m.status == ChatStatus.SENT) { log[mine] = m.copy(status = ChatStatus.HEARD); publish() }
            return true
        }
        return log.any { !it.mine && it.peer == null && it.channel == channel && it.fromName == name && it.text == body && now - it.ms < ECHO_WINDOW_MS }
    }

    /** MeshCore path length byte: low 6 bits = hops, high 2 bits = hash size − 1; 0xFF = sent direct (no path recorded). */
    private fun mcHops(pathLen: Int): Int? = pathLen.takeIf { it != 0xff }?.and(0x3f)

    private fun add(m: ChatMessage) {
        log += m
        if (log.size > MAX_LOG) log.removeAt(0)
        if (!m.mine && m.channel != open) unread[m.channel] = (unread[m.channel] ?: 0) + 1
        publish()
    }

    private fun publish() { _state.value = ChatState(radio.protocol, channels(), log.toList(), unread.toMap()) }

    companion object {
        /** Meshtastic's text payload limit is about 228 bytes; leave room for the firmware's own overhead. */
        const val MESHTASTIC_MAX_BYTES = 200
        /** MeshCore channel messages carry "name: text" in about 160 bytes. */
        const val MESHCORE_MAX_BYTES = 130
        /** MeshCore direct messages have no "name: " prefix, so a little more room. */
        const val MESHCORE_DM_MAX_BYTES = 150
        const val MAX_LOG = 500
        /** How long a copy of a channel message still counts as the same message (repeats arrive within seconds). */
        const val ECHO_WINDOW_MS = 120_000L

        /** MeshCore's channel hash: the first byte of SHA-256 of the channel secret. */
        fun channelHash(secret: ByteArray): Int = Sha256.digest(secret)[0].toInt() and 0xff

        fun routingNote(err: Int): String = when (MeshEnums.routingError(err)) {
            "MAX_RETRANSMIT" -> "no neighbour repeated it"
            "NO_ROUTE" -> "no route to that node"
            "TIMEOUT" -> "timed out"
            "NO_CHANNEL" -> "channel not set up"
            "TOO_LARGE" -> "too long"
            "DUTY_CYCLE_LIMIT" -> "radio is at its airtime limit"
            else -> MeshEnums.routingError(err).lowercase().replace('_', ' ')
        }
    }
}

/** Made-up conversation for the chat screen's demo (no radio needed). Names and text are invented; nothing is sent. */
object ChatDemo {
    val channels = listOf(ChatChannel(0, ""), ChatChannel(1, "Trailhead"), ChatChannel(2, "Repeater ops"))
    private const val HILL = 0x4f21a0c3L
    private const val VAN = 0x9b03e117L
    private const val BASE = 0x1c7d55e0L

    fun state(nowMs: Long, extra: List<ChatMessage> = emptyList()): ChatState {
        var id = 1L
        fun m(agoS: Int, ch: Int, from: Long?, name: String?, text: String, mine: Boolean = false, status: ChatStatus? = null,
              snr: Double? = null, rssi: Int? = null, hops: Int? = null, note: String? = null, peer: Long? = null) =
            ChatMessage(id++, nowMs - agoS * 1000L, ch, peer, from, name, text, mine, status, snr, rssi, hops, null, note)
        val log = listOf(
            m(1260, 0, HILL, "Hilltop Relay", "Morning check-in. Battery 4.07 V, solar charging.", snr = 6.25, rssi = -96, hops = 0),
            m(1100, 0, VAN, "Survey Van", "Copy. Heading out along the ridge road, logging as I go.", snr = -3.5, rssi = -114, hops = 1),
            m(900, 0, null, null, "Thanks both. I'll be at the base station until noon.", mine = true, status = ChatStatus.HEARD),
            m(610, 0, VAN, "Survey Van", "Lost the hilltop behind the quarry, picked it back up at the bridge.", snr = -9.75, rssi = -121, hops = 2),
            m(420, 0, null, null, "Noted. Marking the quarry as a gap.", mine = true, status = ChatStatus.HEARD),
            m(300, 0, BASE, "Base North", "Seeing you both here. Channel use is 11 percent.", snr = 2.0, rssi = -104, hops = 1),
            m(120, 0, null, null, "Anyone hearing the new antenna on the water tower?", mine = true, status = ChatStatus.SENDING),
            m(700, 1, HILL, "Hilltop Relay", "Trail is clear to the second gate.", snr = 5.5, rssi = -98, hops = 0),
            m(500, 2, BASE, "Base North", "Reboot planned for 6 PM, about 2 minutes off air.", snr = 1.25, rssi = -106, hops = 1),
            m(200, 0, null, null, "Can you check your hop limit tonight?", mine = true, status = ChatStatus.DELIVERED, peer = BASE),
            m(150, 0, BASE, "Base North", "Will do, it's at 3 now.", snr = 1.75, rssi = -105, hops = 1, peer = BASE),
            m(90, 0, null, null, "Is the solar panel still charging?", mine = true, status = ChatStatus.FAILED, note = "no answer from Hilltop Relay", peer = HILL),
        ) + extra
        return ChatState(MeshProtocol.MESHTASTIC, channels, log.sortedBy { it.ms }, mapOf(1 to 1, 2 to 1))
    }

    /** A second demo radio up the hill: hears some of the same messages (stronger or weaker) and one the first radio missed. */
    fun stateB(nowMs: Long): ChatState {
        var id = 1L
        fun m(agoS: Int, ch: Int, from: Long?, name: String?, text: String, snr: Double, rssi: Int, hops: Int) =
            ChatMessage(id++, nowMs - agoS * 1000L + 1500, ch, null, from, name, text, false, null, snr, rssi, hops, null)
        val log = listOf(
            m(1260, 0, HILL, "Hilltop Relay", "Morning check-in. Battery 4.07 V, solar charging.", 11.5, -84, 0),
            m(1100, 0, VAN, "Survey Van", "Copy. Heading out along the ridge road, logging as I go.", 3.25, -103, 0),
            m(760, 0, 0x22d1c4a9L, "Quarry Gate", "Gate is locked after 5 today.", -6.5, -117, 1),
            m(610, 0, VAN, "Survey Van", "Lost the hilltop behind the quarry, picked it back up at the bridge.", -1.0, -110, 1),
            m(300, 0, BASE, "Base North", "Seeing you both here. Channel use is 11 percent.", -7.25, -118, 2),
        )
        return ChatState(MeshProtocol.MESHCORE, listOf(ChatChannel(0, "")), log, emptyMap())
    }
}

/**
 * Field Edition "all radios" view: every connected radio's messages in one timeline. A message more than one radio heard
 * shows once, with each radio's signal, so you can see which radio hears whom best. Channels are matched by name.
 */
object ChatMerge {
    /** One radio's view of a message. */
    data class Copy(val radio: Int, val message: ChatMessage)

    data class Merged(val first: ChatMessage, val channelLabel: String, val copies: List<Copy>) {
        val ms get() = first.ms
        /** The radio that heard it best (strongest SNR), if more than one heard it. */
        val best: Int? get() = copies.filter { it.message.snr != null }.maxByOrNull { it.message.snr!! }?.radio?.takeIf { copies.size > 1 }
    }

    /** Received copies this close in time with the same sender name, text and channel name count as one message. */
    const val WINDOW_MS = 120_000L

    fun merge(perRadio: List<ChatState>): List<Merged> {
        val all = perRadio.flatMapIndexed { r, st ->
            val names = st.channels.associate { it.index to it.label }
            st.messages.map { Triple(r, it, if (it.peer != null) "Direct" else names[it.channel] ?: "Channel ${it.channel}") }
        }.sortedBy { it.second.ms }
        val out = ArrayList<Merged>()
        val open = HashMap<String, Int>()   // key -> index in out
        for ((r, m, label) in all) {
            if (m.mine) { out += Merged(m, label, listOf(Copy(r, m))); continue }
            val who = m.fromName ?: m.fromNode?.toString() ?: "?"
            val key = "${label.lowercase()}|${who.lowercase()}|${m.text}"
            val i = open[key]
            if (i != null && m.ms - out[i].ms <= WINDOW_MS && out[i].copies.none { it.radio == r }) {
                out[i] = out[i].copy(copies = out[i].copies + Copy(r, m))
            } else {
                open[key] = out.size
                out += Merged(m, label, listOf(Copy(r, m)))
            }
        }
        return out
    }
}
