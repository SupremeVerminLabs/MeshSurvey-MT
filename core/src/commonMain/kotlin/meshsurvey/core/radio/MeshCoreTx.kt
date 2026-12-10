package meshsurvey.core.radio

import meshsurvey.core.util.Sha256

/**
 * MeshCore companion frames for active probing, modelled on MeshMapper (wiki.meshmapper.net/app_how_it_works):
 *  - TX ping: a #wardriving channel message that floods the mesh; repeaters re-flood it and their copies ("echoes") are heard
 *    back through PUSH_LOG_RX_DATA within a few seconds.
 *  - Discovery: a zero-hop control-data request; repeaters and room servers (firmware 1.10+) answer with their key and SNR.
 *  - Trace: a zero-hop trace through one chosen repeater; the answer carries the SNR at each hop.
 * Layouts follow MeshCore's examples/companion_radio/MyMesh.cpp. Little-endian integers.
 */
object MeshCoreTx {
    const val CMD_SEND_CHANNEL_TXT_MSG = 3
    const val CMD_GET_CHANNEL = 31
    const val CMD_SET_CHANNEL = 32
    const val CMD_SEND_TRACE_PATH = 36
    const val CMD_SEND_CONTROL_DATA = 55

    const val RESP_SENT = 6
    const val RESP_CHANNEL_INFO = 18
    const val PUSH_TRACE_DATA = 0x89
    const val PUSH_CONTROL_DATA = 0x8E

    /** Commands that make the radio transmit: every one needs a transmit permit (RX-only, Stop, experimental switch). */
    val RADIATING_COMMANDS = setOf(CMD_SEND_CHANNEL_TXT_MSG, CMD_SEND_TRACE_PATH, CMD_SEND_CONTROL_DATA)
    /** Local channel-table commands; SET is only ever used to add #wardriving to an empty slot. */
    val CHANNEL_COMMANDS = setOf(CMD_GET_CHANNEL, CMD_SET_CHANNEL)

    const val WARDRIVING_NAME = "#wardriving"
    /** First 16 bytes of SHA-256("#wardriving"): MeshCore's key for a public hashtag channel. */
    val WARDRIVING_SECRET: ByteArray = hex("e3c26491e9cd321e3a6be50d57d54acf")
    /** First byte of SHA-256(secret): the channel hash at the start of every GRP_TXT payload on #wardriving. */
    const val WARDRIVING_HASH = 129

    /** Node types a discovery asks for: repeaters (2) and room servers (3), as a bit mask of 1 shl type. */
    const val DISCOVER_FILTER = (1 shl 2) or (1 shl 3)
    private const val CTL_DISCOVER_REQ = 0x80
    private const val CTL_DISCOVER_RESP = 0x90

    /** Text prefix that marks a MeshSurvey ping (MeshMapper uses "MM:"). */
    const val PING_PREFIX = "MS:"

    // ---------------------------------------------------------------- requests

    /** [3, txt_type 0 (plain), channel, timestamp u32, text] */
    fun sendChannelText(channel: Int, timestampS: Long, text: String): ByteArray =
        byteArrayOf(CMD_SEND_CHANNEL_TXT_MSG.toByte(), 0, channel.toByte()) + u32(timestampS) + text.encodeToByteArray()

    fun getChannel(index: Int): ByteArray = byteArrayOf(CMD_GET_CHANNEL.toByte(), index.toByte())

    /** [32, index, name (32 bytes, NUL padded), secret (16 bytes)] */
    fun setChannel(index: Int, name: String, secret: ByteArray): ByteArray {
        require(secret.size == 16) { "MeshCore channel secrets are 16 bytes" }
        val n = name.encodeToByteArray()
        require(n.size < 32) { "channel name too long" }
        return byteArrayOf(CMD_SET_CHANNEL.toByte(), index.toByte()) + n.copyOf(32) + secret
    }

    /** [0x37, 0x80 (discover request, full keys), filter, tag u32] — sent zero-hop by the radio. */
    fun discoveryRequest(tag: Long): ByteArray =
        byteArrayOf(CMD_SEND_CONTROL_DATA.toByte(), CTL_DISCOVER_REQ.toByte(), DISCOVER_FILTER.toByte()) + u32(tag)

    /** [36, tag u32, auth u32 (0), flags (0 = 1-byte hashes), path] — a zero-hop trace through [path]. */
    fun traceRequest(tag: Long, path: ByteArray): ByteArray {
        require(path.size in 1..8) { "trace path must name 1 to 8 repeater hashes" }
        return byteArrayOf(CMD_SEND_TRACE_PATH.toByte()) + u32(tag) + u32(0) + byteArrayOf(0) + path
    }

    /** Ping text: "MS:<tag>" or, when the user chose to share it, "MS:<tag>:<lat>,<lon>" (5 decimals, about 1 m). */
    fun pingText(tag: String, lat: Double? = null, lon: Double? = null): String =
        if (lat != null && lon != null) "$PING_PREFIX$tag:${fmt5(lat)},${fmt5(lon)}" else "$PING_PREFIX$tag"

    // ---------------------------------------------------------------- responses

    data class ChannelInfo(val index: Int, val name: String, val secret: ByteArray) {
        val isEmpty get() = name.isEmpty() && secret.all { it.toInt() == 0 }
        val isWardriving get() = secret.contentEquals(WARDRIVING_SECRET)
    }

    /** RESP_CHANNEL_INFO: [18, index, name (32), secret (16)] */
    fun decodeChannelInfo(f: ByteArray): ChannelInfo? {
        if (f.size < 50 || u8(f, 0) != RESP_CHANNEL_INFO) return null
        val nameBytes = f.copyOfRange(2, 34)
        val end = nameBytes.indexOf(0).let { if (it < 0) 32 else it }
        return ChannelInfo(u8(f, 1), nameBytes.copyOf(end).decodeToString(), f.copyOfRange(34, 50))
    }

    data class Discovered(val tag: Long, val nodeType: Int, val snr: Double, val rssi: Int, val remoteSnr: Double, val keyHex: String)

    /**
     * PUSH_CONTROL_DATA: [0x8E, snr×4, rssi, path_len, payload]; a discovery answer's payload is
     * [0x90 | node type, remote snr×4, tag u32, public key (8-byte prefix or 32 bytes)].
     */
    fun decodeDiscovery(f: ByteArray): Discovered? {
        if (f.size < 4 + 6 + 8 || u8(f, 0) != PUSH_CONTROL_DATA) return null
        val p = f.copyOfRange(4, f.size)
        if (u8(p, 0) and 0xF0 != CTL_DISCOVER_RESP) return null
        return Discovered(
            tag = u32(p, 2), nodeType = u8(p, 0) and 0x0F, snr = f[1] / 4.0, rssi = f[2].toInt(), remoteSnr = p[1] / 4.0,
            keyHex = p.copyOfRange(6, p.size).toHex(),
        )
    }

    data class Trace(val tag: Long, val pathHex: List<String>, val hopSnr: List<Double>, val finalSnr: Double)

    /** PUSH_TRACE_DATA: [0x89, 0, path_len, flags, tag, auth, path (path_len), snr per hop (path_len >> size), final snr]. */
    fun decodeTrace(f: ByteArray): Trace? {
        if (f.size < 13 || u8(f, 0) != PUSH_TRACE_DATA) return null
        val pathLen = u8(f, 2)
        val hashSize = 1 shl (u8(f, 3) and 3)
        val hops = pathLen / hashSize
        if (f.size < 12 + pathLen + hops + 1) return null
        val path = (0 until hops).map { f.copyOfRange(12 + it * hashSize, 12 + (it + 1) * hashSize).toHex() }
        val snrs = (0 until hops).map { f[12 + pathLen + it] / 4.0 }
        return Trace(u32(f, 4), path, snrs, f[12 + pathLen + hops] / 4.0)
    }

    /** HMAC-SHA256 over the ciphertext, keyed with the 16-byte secret zero-padded to 32, truncated to 2 bytes (MeshCore). */
    fun mac2(secret: ByteArray, ciphertext: ByteArray): ByteArray = Sha256.hmac(secret.copyOf(32), ciphertext).copyOf(2)

    /**
     * Decrypts a GRP_TXT payload [channel hash | MAC (2) | AES-128-ECB ciphertext] on the channel ([secret], [hash]).
     * Returns the text after MeshCore's 5-byte header (timestamp, type) — "<sender name>: <message>" — or null if the
     * payload is for another channel, fails its MAC or does not decrypt to text.
     */
    fun decryptGroupText(payload: ByteArray, secret: ByteArray, hash: Int, requireMac: Boolean = true): String? {
        if (payload.size < 3 + 16 || u8(payload, 0) != hash || (payload.size - 3) % 16 != 0) return null
        val ct = payload.copyOfRange(3, payload.size)
        if (requireMac && !mac2(secret, ct).contentEquals(payload.copyOfRange(1, 3))) return null
        val plain = Aes128(secret).decryptEcb(ct)
        if (plain.size < 6) return null
        val body = plain.copyOfRange(5, plain.size)
        val end = body.indexOf(0).let { if (it < 0) body.size else it }
        return body.copyOf(end).decodeToString()
    }

    /**
     * True if [payload] is a #wardriving message carrying our ping tag. The MAC is not required here: the 32-bit random tag
     * in the decrypted text already identifies our ping, and this keeps working if a firmware computes the MAC differently.
     */
    fun isOwnPing(payload: ByteArray, tag: String): Boolean {
        val text = decryptGroupText(payload, WARDRIVING_SECRET, WARDRIVING_HASH, requireMac = false) ?: return false
        val msg = text.substringAfter(": ", text)
        return msg == "$PING_PREFIX$tag" || msg.startsWith("$PING_PREFIX$tag:")
    }

    // ---------------------------------------------------------------- helpers

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xff
    private fun u32(b: ByteArray, i: Int) =
        (u8(b, i).toLong() or (u8(b, i + 1).toLong() shl 8) or (u8(b, i + 2).toLong() shl 16) or (u8(b, i + 3).toLong() shl 24))
    private fun u32(v: Long) = ByteArray(4) { ((v ushr (8 * it)) and 0xff).toByte() }
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    private fun ByteArray.toHex() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    private fun fmt5(v: Double): String {
        val scaled = kotlin.math.round(v * 100_000).toLong()
        val sign = if (scaled < 0) "-" else ""
        val a = kotlin.math.abs(scaled)
        return "$sign${a / 100_000}.${(a % 100_000).toString().padStart(5, '0')}"
    }
}
