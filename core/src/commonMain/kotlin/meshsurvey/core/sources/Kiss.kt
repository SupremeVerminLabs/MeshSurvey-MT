package meshsurvey.core.sources

/**
 * KISS framing (the TNC host protocol used by Dire Wolf, hardware TNCs, many APRS handhelds and RNode):
 *   FEND <type byte> <data, with FEND -> FESC TFEND and FESC -> FESC TFESC> FEND
 * The type byte's low nibble is the command (0 = data frame), the high nibble the port. This class only reads; MeshSurvey
 * never sends a KISS command, so a TNC is never told to change its timing, port or mode.
 */
class KissDeframer(private val maxFrame: Int = 1100, private val onFrame: (type: Int, payload: ByteArray) -> Unit) {
    companion object {
        const val FEND = 0xC0
        const val FESC = 0xDB
        const val TFEND = 0xDC
        const val TFESC = 0xDD

        /** Builds a KISS frame; used by tests and sample generators only. */
        fun encode(type: Int, payload: ByteArray): ByteArray {
            val out = ArrayList<Byte>(payload.size + 4)
            out += FEND.toByte(); out += type.toByte()
            for (b in payload) when (b.toInt() and 0xff) {
                FEND -> { out += FESC.toByte(); out += TFEND.toByte() }
                FESC -> { out += FESC.toByte(); out += TFESC.toByte() }
                else -> out += b
            }
            out += FEND.toByte()
            return out.toByteArray()
        }
    }

    private var buf = ByteArray(256)
    private var n = 0
    private var inFrame = false
    private var escaped = false
    private var overflow = false
    /** Frames thrown away because they were longer than [maxFrame] (a non-KISS stream, usually). */
    var oversize = 0; private set

    fun feed(data: ByteArray, len: Int) {
        for (i in 0 until len) {
            val b = data[i].toInt() and 0xff
            if (b == FEND) {
                if (inFrame && n > 0) {
                    if (overflow) oversize++ else onFrame(buf[0].toInt() and 0xff, buf.copyOfRange(1, n))
                }
                inFrame = true; n = 0; escaped = false; overflow = false
                continue
            }
            if (!inFrame) continue
            val v = if (escaped) { escaped = false; when (b) { TFEND -> FEND; TFESC -> FESC; else -> b } }
                else if (b == FESC) { escaped = true; continue } else b
            if (n >= maxFrame) { overflow = true; continue }
            if (n == buf.size) buf = buf.copyOf(buf.size * 2)
            buf[n++] = v.toByte()
        }
    }
}

/** An AX.25 UI frame as carried by KISS: addresses, then control, PID and the information field. */
data class Ax25Frame(
    val destination: String,
    val source: String,
    /** Digipeater path entries; [Digi.repeated] is the "has been repeated" bit. */
    val path: List<Digi>,
    val control: Int,
    val pid: Int?,
    val info: ByteArray,
) {
    data class Digi(val call: String, val repeated: Boolean)

    val isUi: Boolean get() = (control and 0xEF) == 0x03

    /** The station this receiver actually heard: the last digipeater that marked itself as having repeated, else the source. */
    val heard: String get() = path.lastOrNull { it.repeated }?.call ?: source

    /** "SRC>DEST,DIGI1*,DIGI2" form, as APRS software writes it. */
    val tnc2Header: String get() = buildString {
        append(source).append('>').append(destination)
        path.forEach { append(',').append(it.call); if (it.repeated) append('*') }
    }

    companion object {
        /** Decodes [b], or null when it is not a well-formed AX.25 frame (too short, address field never ends). */
        fun decode(b: ByteArray): Ax25Frame? {
            if (b.size < 16) return null
            val addrs = ArrayList<Pair<String, Int>>()
            var i = 0
            while (true) {
                if (i + 7 > b.size || addrs.size >= 10) return null
                val call = buildString {
                    for (k in 0 until 6) { val c = ((b[i + k].toInt() and 0xff) shr 1).toChar(); if (c != ' ') append(c) }
                }
                if (call.isEmpty() || call.any { !(it.isLetterOrDigit()) }) return null
                val ssidByte = b[i + 6].toInt() and 0xff
                val ssid = (ssidByte shr 1) and 0x0f
                addrs += (if (ssid == 0) call else "$call-$ssid") to ssidByte
                i += 7
                if (ssidByte and 0x01 != 0) break
            }
            if (addrs.size < 2 || i >= b.size) return null
            val control = b[i].toInt() and 0xff; i++
            val isUi = (control and 0xEF) == 0x03
            val pid = if (isUi && i < b.size) (b[i].toInt() and 0xff).also { i++ } else null
            return Ax25Frame(addrs[0].first, addrs[1].first,
                addrs.drop(2).map { Digi(it.first, it.second and 0x80 != 0) }, control, pid, b.copyOfRange(i, b.size))
        }

        /** Builds frame bytes; tests and sample generators only. */
        fun encode(source: String, destination: String, path: List<Digi>, info: String): ByteArray {
            fun addr(call: String, last: Boolean, h: Boolean): ByteArray {
                val (c, s) = call.split('-').let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
                val out = ByteArray(7)
                for (k in 0 until 6) out[k] = ((c.getOrElse(k) { ' ' }.code) shl 1).toByte()
                out[6] = (0x60 or (s shl 1) or (if (last) 1 else 0) or (if (h) 0x80 else 0)).toByte()
                return out
            }
            val all = listOf(Digi(destination, false), Digi(source, false)) + path
            var bytes = ByteArray(0)
            all.forEachIndexed { k, d -> bytes += addr(d.call, k == all.lastIndex, k >= 2 && d.repeated) }
            return bytes + byteArrayOf(0x03, 0xF0.toByte()) + info.encodeToByteArray()
        }
    }

    override fun equals(other: Any?) = other is Ax25Frame && tnc2Header == other.tnc2Header && control == other.control &&
        pid == other.pid && info.contentEquals(other.info)
    override fun hashCode() = tnc2Header.hashCode() * 31 + info.contentHashCode()
}
