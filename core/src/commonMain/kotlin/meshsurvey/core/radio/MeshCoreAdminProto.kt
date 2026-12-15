package meshsurvey.core.radio

/**
 * MeshCore companion-protocol frames for remote administration of a repeater, room server or sensor (Field Edition):
 * log in with the node's password, ask for its status and telemetry, and send it CLI commands. Layouts follow the MeshCore
 * companion firmware (MyMesh.cpp). Built and tested on fixtures; the replies still need one check against a real node.
 */
object MeshCoreAdminProto {
    const val CMD_SEND_TXT_MSG = 2
    const val CMD_SYNC_NEXT_MESSAGE = 10
    const val CMD_SEND_LOGIN = 26
    const val CMD_SEND_STATUS_REQ = 27
    const val CMD_SEND_TELEMETRY_REQ = 39

    const val RESP_CONTACT_MSG_RECV = 7
    const val RESP_CHANNEL_MSG_RECV = 8
    const val RESP_NO_MORE_MESSAGES = 10
    const val RESP_CONTACT_MSG_RECV_V3 = 16
    const val RESP_CHANNEL_MSG_RECV_V3 = 17
    const val PUSH_SEND_CONFIRMED = 0x82
    const val PUSH_LOGIN_SUCCESS = 0x85
    const val PUSH_LOGIN_FAIL = 0x86
    const val PUSH_STATUS_RESPONSE = 0x87
    const val PUSH_TELEMETRY_RESPONSE = 0x8B

    const val TXT_PLAIN = 0
    const val TXT_CLI = 1

    /** Commands that reach another node over the air (each goes through the radio's transmit gate). */
    val REMOTE_COMMANDS = setOf(CMD_SEND_LOGIN, CMD_SEND_STATUS_REQ, CMD_SEND_TELEMETRY_REQ, CMD_SEND_TXT_MSG)
    /** Replies the radio pushes that the admin and chat code read. */
    val REPLIES = setOf(RESP_CONTACT_MSG_RECV, RESP_CHANNEL_MSG_RECV, RESP_NO_MORE_MESSAGES, RESP_CONTACT_MSG_RECV_V3,
        RESP_CHANNEL_MSG_RECV_V3, PUSH_SEND_CONFIRMED, PUSH_LOGIN_SUCCESS, PUSH_LOGIN_FAIL, PUSH_STATUS_RESPONSE, PUSH_TELEMETRY_RESPONSE)

    private fun le32(v: Long) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())

    fun login(pubKey: ByteArray, password: String): ByteArray {
        require(pubKey.size == 32) { "a full public key is needed" }
        return byteArrayOf(CMD_SEND_LOGIN.toByte()) + pubKey + password.encodeToByteArray().copyOf(minOf(15, password.encodeToByteArray().size))
    }
    fun statusRequest(pubKey: ByteArray): ByteArray { require(pubKey.size == 32); return byteArrayOf(CMD_SEND_STATUS_REQ.toByte()) + pubKey }
    fun telemetryRequest(pubKey: ByteArray): ByteArray { require(pubKey.size == 32); return byteArrayOf(CMD_SEND_TELEMETRY_REQ.toByte(), 0, 0, 0) + pubKey }
    /** A CLI command to a node this radio is logged in to. */
    fun cli(pubKey: ByteArray, timestampS: Long, command: String): ByteArray {
        require(pubKey.size == 32)
        return byteArrayOf(CMD_SEND_TXT_MSG.toByte(), TXT_CLI.toByte(), 0) + le32(timestampS) + pubKey.copyOf(6) + command.encodeToByteArray()
    }
    /**
     * A plain text direct message to a contact the radio knows (companion protocol CMD_SEND_TXT_MSG, type plain, attempt 0),
     * addressed by the first six bytes of its public key. The radio answers RESP_SENT with the acknowledgement code it
     * expects, then PUSH_SEND_CONFIRMED when the other node acknowledges.
     */
    fun directText(pubKeyPrefix: ByteArray, timestampS: Long, text: String): ByteArray {
        require(pubKeyPrefix.size >= 6) { "six bytes of the public key are needed" }
        return byteArrayOf(CMD_SEND_TXT_MSG.toByte(), TXT_PLAIN.toByte(), 0) + le32(timestampS) + pubKeyPrefix.copyOf(6) + text.encodeToByteArray()
    }

    /** RESP_SENT: [6][flood u8][expected ack u32 LE][suggested timeout ms u32 LE]. */
    fun sentAck(f: ByteArray): Pair<Long, Long>? =
        if (f.size >= 10 && u8(f, 0) == 6) u32(f, 2) to u32(f, 6) else null

    /** PUSH_SEND_CONFIRMED: [0x82][ack code u32 LE][round trip ms u32 LE]. */
    fun confirmed(f: ByteArray): Pair<Long, Long>? =
        if (f.size >= 9 && u8(f, 0) == PUSH_SEND_CONFIRMED) u32(f, 1) to u32(f, 5) else null


    fun syncNext(): ByteArray = byteArrayOf(CMD_SYNC_NEXT_MESSAGE.toByte())

    private fun u8(f: ByteArray, i: Int) = f[i].toInt() and 0xff
    private fun u16(f: ByteArray, i: Int) = u8(f, i) or (u8(f, i + 1) shl 8)
    private fun i16(f: ByteArray, i: Int) = u16(f, i).toShort().toInt()
    private fun u32(f: ByteArray, i: Int) = u8(f, i).toLong() or (u8(f, i + 1).toLong() shl 8) or (u8(f, i + 2).toLong() shl 16) or (u8(f, i + 3).toLong() shl 24)
    private fun hex(b: ByteArray) = b.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /** A login answer: which node (first 6 key bytes, as hex) and whether it gave admin rights. */
    data class Login(val prefixHex: String, val ok: Boolean, val admin: Boolean)

    fun parseLogin(f: ByteArray): Login? = when {
        f.size >= 8 && u8(f, 0) == PUSH_LOGIN_SUCCESS -> Login(hex(f.copyOfRange(2, 8)), true, u8(f, 1) != 0)
        f.size >= 8 && u8(f, 0) == PUSH_LOGIN_FAIL -> Login(hex(f.copyOfRange(2, 8)), false, false)
        else -> null
    }

    /** A repeater's status counters. Later fields are null when an older firmware sends a shorter reply. */
    data class Status(
        val prefixHex: String, val batteryMv: Int, val txQueue: Int, val noiseFloorDbm: Int, val lastRssiDbm: Int,
        val packetsReceived: Long, val packetsSent: Long, val airtimeS: Long, val uptimeS: Long,
        val sentFlood: Long?, val sentDirect: Long?, val receivedFlood: Long?, val receivedDirect: Long?,
        val errors: Int?, val lastSnrDb: Double?, val directDuplicates: Int?, val floodDuplicates: Int?, val rxAirtimeS: Long?,
    )

    fun parseStatus(f: ByteArray): Status? {
        if (f.size < 8 + 24 || u8(f, 0) != PUSH_STATUS_RESPONSE) return null
        val b = 8
        fun has(n: Int) = f.size >= b + n
        return Status(hex(f.copyOfRange(2, 8)), u16(f, b), u16(f, b + 2), i16(f, b + 4), i16(f, b + 6),
            u32(f, b + 8), u32(f, b + 12), u32(f, b + 16), u32(f, b + 20),
            if (has(28)) u32(f, b + 24) else null, if (has(32)) u32(f, b + 28) else null,
            if (has(36)) u32(f, b + 32) else null, if (has(40)) u32(f, b + 36) else null,
            if (has(42)) u16(f, b + 40) else null, if (has(44)) i16(f, b + 42) / 4.0 else null,
            if (has(46)) u16(f, b + 44) else null, if (has(48)) u16(f, b + 46) else null, if (has(52)) u32(f, b + 48) else null)
    }

    /** One telemetry reading (Cayenne LPP, as MeshCore sends it). */
    data class Reading(val channel: Int, val label: String, val value: Double, val unit: String)

    fun parseTelemetry(f: ByteArray): Pair<String, List<Reading>>? {
        if (f.size < 8 || u8(f, 0) != PUSH_TELEMETRY_RESPONSE) return null
        return hex(f.copyOfRange(2, 8)) to lpp(f.copyOfRange(8, f.size))
    }

    /** Cayenne LPP: channel, type, value. Stops at the first type it does not know, keeping what came before. */
    fun lpp(d: ByteArray): List<Reading> {
        val out = ArrayList<Reading>()
        var i = 0
        fun s16(at: Int) = ((u8(d, at) shl 8) or u8(d, at + 1)).toShort().toInt()
        fun us16(at: Int) = (u8(d, at) shl 8) or u8(d, at + 1)
        while (i + 2 <= d.size) {
            val ch = u8(d, i); val type = u8(d, i + 1); val v = i + 2
            val (len, reading) = when (type) {
                0 -> 1 to { Reading(ch, "Digital input", u8(d, v).toDouble(), "") }
                1 -> 1 to { Reading(ch, "Digital output", u8(d, v).toDouble(), "") }
                2 -> 2 to { Reading(ch, "Analog", s16(v) / 100.0, "") }
                101 -> 2 to { Reading(ch, "Light", us16(v).toDouble(), "lux") }
                103 -> 2 to { Reading(ch, "Temperature", s16(v) / 10.0, "°C") }
                104 -> 1 to { Reading(ch, "Humidity", u8(d, v) / 2.0, "%") }
                115 -> 2 to { Reading(ch, "Pressure", us16(v) / 10.0, "hPa") }
                116 -> 2 to { Reading(ch, "Voltage", us16(v) / 100.0, "V") }
                117 -> 2 to { Reading(ch, "Current", us16(v) / 1000.0, "A") }
                121 -> 2 to { Reading(ch, "Altitude", s16(v).toDouble(), "m") }
                128 -> 2 to { Reading(ch, "Power", us16(v).toDouble(), "W") }
                else -> return out
            }
            if (v + len > d.size) return out
            out += reading()
            i = v + len
        }
        return out
    }

    /** A message the radio handed over on sync. [prefixHex] is the sender's key start for direct messages. */
    data class Message(val channel: Int?, val prefixHex: String?, val txtType: Int, val pathLen: Int, val senderTs: Long, val text: String, val snr: Double?)

    fun parseMessage(f: ByteArray): Message? {
        if (f.isEmpty()) return null
        return try {
            when (u8(f, 0)) {
                RESP_CONTACT_MSG_RECV -> Message(null, hex(f.copyOfRange(1, 7)), u8(f, 8), u8(f, 7), u32(f, 9), f.copyOfRange(13, f.size).decodeToString(), null)
                RESP_CONTACT_MSG_RECV_V3 -> Message(null, hex(f.copyOfRange(4, 10)), u8(f, 11), u8(f, 10), u32(f, 12), f.copyOfRange(16, f.size).decodeToString(), f[1] / 4.0)
                RESP_CHANNEL_MSG_RECV -> Message(u8(f, 1), null, u8(f, 3), u8(f, 2), u32(f, 4), f.copyOfRange(8, f.size).decodeToString(), null)
                RESP_CHANNEL_MSG_RECV_V3 -> Message(u8(f, 4), null, u8(f, 6), u8(f, 5), u32(f, 7), f.copyOfRange(11, f.size).decodeToString(), f[1] / 4.0)
                else -> null
            }
        } catch (_: IndexOutOfBoundsException) { null }
    }
}
