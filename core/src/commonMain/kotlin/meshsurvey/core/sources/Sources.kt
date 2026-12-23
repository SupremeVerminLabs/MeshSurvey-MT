package meshsurvey.core.sources

import meshsurvey.core.external.ExternalObservation
import meshsurvey.core.radio.Capabilities
import meshsurvey.core.radio.LinkState

/**
 * The common radio adapter layer (docs/SOURCES.md). Every kind of source MeshSurvey can listen to is described the same way,
 * so mapping, survey and analysis code never needs to know which protocol a reception came from:
 *
 *  - A [ReceiveTransport] moves bytes from a USB serial port, a TCP socket, a UDP port, a Bluetooth LE notification or a saved
 *    file into the app. It has no send method at all: a passive source cannot key up a radio, change its settings or answer
 *    anything, because the code it runs on has no way to write.
 *  - A [SourceAdapter] turns those bytes into [ExternalObservation] rows (the same rows the file importers write), receiver
 *    position fixes and spectrum samples. Its decoder reports the [SourceCapability] values it has actually seen from this one
 *    device, so the app offers only what a device really delivers ("capability discovery").
 *  - Meshtastic and MeshCore radios are also listed in [SourceRegistry], but they keep their own engine (RadioClient,
 *    SurveyEngine, Station): their A/B tests, sessions and fenced test sends are not part of this layer.
 */
enum class SourceCapability(val label: String) {
    PACKETS("Packets heard"),
    IDENTITY("Who sent it"),
    RSSI("Signal strength (RSSI)"),
    SNR("Signal-to-noise (SNR)"),
    HOPS("Hop count"),
    POSITIONS("Reported positions"),
    TELEMETRY("Device telemetry"),
    ENVIRONMENT("Environment sensors"),
    SPECTRUM("Spectrum or noise readings"),
    GPS_FIX("Receiver position (GPS)"),
    /** Only Meshtastic and MeshCore radios, behind the experimental switch and RX-only. No passive adapter can have it. */
    TEST_SEND("Test packets (fenced, experimental)"),
}

/** How bytes reach a passive source. Mirrors [Capabilities.Transport] plus UDP, which only passive sources use. */
enum class SourceTransport(val label: String, val capability: Capabilities.Transport?) {
    SERIAL("USB serial", Capabilities.Transport.SERIAL),
    BLE("Bluetooth LE", Capabilities.Transport.BLE),
    TCP("TCP", Capabilities.Transport.TCP),
    UDP("UDP", Capabilities.Transport.UDP),
    FILE("Saved file", Capabilities.Transport.FILE),
    ;

    companion object {
        /**
         * Why a receive-only serial source may not open at [baud], or null. Opening a port at 1200 baud and closing it is the
         * "1200-baud touch" that restarts nRF52 and RP2040 boards into their firmware-update drive (the firmware installer
         * relies on it), so a listen-only source would knock such a radio off the air (review S3).
         */
        fun serialBaudProblem(baud: Int): String? = if (baud == 1200)
            "1200 baud restarts many radio boards (nRF52, RP2040) into their firmware-update mode, so it isn't used for listening. " +
                "KISS TNCs usually use 9600 or 115200." else null
    }
}

/**
 * A receive-only byte source. Implementations live in the platform code (jvmShared TCP and UDP, desktop serial, Android USB
 * serial and Bluetooth) and deliver every callback on the app's main thread, like the radio links do. Deliberately no send.
 */
interface ReceiveTransport {
    val transport: SourceTransport
    val description: String
    fun start(listener: Listener)
    fun close()

    interface Listener {
        fun onState(state: LinkState, detail: String = "")
        /** [len] bytes of [data] arrived; [data] may be reused after the call returns. */
        fun onBytes(data: ByteArray, len: Int)
    }
}

/** A receiver position from a source that reports one (an external GPS, an NMEA stream). */
data class SourceFix(val lat: Double, val lon: Double, val altitudeM: Double?, val accuracyM: Double?, val satellites: Int?, val wallMs: Long)

/**
 * One reading from a spectrum or noise source (an SDR sweep bin, a radio's noise report). Never a reception. [calibrated] is
 * false for relative levels (rtl_power's dB are relative to the dongle's full scale, not dBm).
 */
data class SpectrumSample(val hzLow: Long, val hzHigh: Long, val db: Double, val calibrated: Boolean, val wallMs: Long, val source: String)

/** Where a decoder puts what it decodes. The hub's sink also stamps the receiver position and counts per source. */
interface SourceSink {
    fun observation(o: ExternalObservation)
    fun fix(f: SourceFix) {}
    fun spectrum(s: SpectrumSample) {}
    /** A one-line, human-readable note about the stream (e.g. "TNC is not in KISS mode"). Shown in the source's status. */
    fun note(text: String) {}
}

/** What a decoder knows about where it runs. */
data class DecoderContext(
    /** The id of this running source, used in observation ids and as the observer label. */
    val sourceId: String,
    /** "tcp", "serial", "file" …, stored in each observation's transport column. */
    val transport: String,
    /** A short label for the observer ("Dire Wolf on 127.0.0.1:8001"). */
    val observer: String,
    /** Hash of the replayed file for a FILE source, else "live:<sourceId>". */
    val importSha: String,
    /** Current wall time; tests pass a fixed clock. */
    val nowMs: () -> Long,
)

/** Turns one source's bytes into rows. Runs on the main thread; one instance per running source. */
interface SourceDecoder {
    fun feed(data: ByteArray, len: Int)
    /** Capabilities this device has actually delivered so far (a subset of the adapter's [SourceAdapter.declared]). */
    val discovered: Set<SourceCapability>
    /** Call when the stream ends, so a decoder can emit a last partial line. */
    fun finish() {}
}

/** One kind of passive source. Stateless; [decoder] makes the per-source state. */
interface SourceAdapter {
    val id: String
    val label: String
    val technology: Capabilities.Technology
    val transports: Set<SourceTransport>
    /** Everything this kind of source can deliver. A device may deliver less: see [SourceDecoder.discovered]. */
    val declared: Set<SourceCapability>
    /** One or two sentences for the user: what to connect and how (e.g. "Dire Wolf's KISS TCP port, usually 8001"). */
    val setupNote: String
    /** Default port for TCP or UDP, when there is a usual one. */
    val defaultPort: Int? get() = null
    /** Serial speed to start with; the user can change it. */
    val defaultBaud: Int get() = 115200
    /**
     * True when the receiving radio is where the user is (a TNC in the car, an SDR on the desk), so the station's position may
     * be recorded as where a packet was heard. False for receivers elsewhere (a fixed LoRaWAN gateway), which report their own.
     */
    val receiverAtStation: Boolean get() = true
    fun decoder(ctx: DecoderContext, sink: SourceSink): SourceDecoder
}

/** Splits a byte stream into text lines (LF or CRLF), bounded so a stream with no newline cannot grow memory without end. */
class LineSplitter(private val maxLine: Int = 8192, private val onLine: (String) -> Unit) {
    private val buf = StringBuilder()
    fun feed(data: ByteArray, len: Int) {
        for (i in 0 until len) {
            val c = (data[i].toInt() and 0xff).toChar()
            when {
                c == '\n' -> flush()
                c == '\r' -> {}
                buf.length < maxLine -> buf.append(c)
            }
        }
    }
    /** Emits a last line without a newline (end of a file). */
    fun flush() { if (buf.isNotEmpty()) { val l = buf.toString(); buf.clear(); onLine(l) } }
}

/** UTF-8 aware variant of [LineSplitter] for JSON and XML text. */
class Utf8LineSplitter(private val maxLine: Int = 65536, private val onLine: (String) -> Unit) {
    private var buf = ByteArray(256)
    private var n = 0
    fun feed(data: ByteArray, len: Int) {
        for (i in 0 until len) {
            val b = data[i]
            if (b == '\n'.code.toByte()) { flush(); continue }
            if (n >= maxLine) continue
            if (n == buf.size) buf = buf.copyOf(buf.size * 2)
            buf[n++] = b
        }
    }
    fun flush() {
        if (n == 0) return
        var end = n
        if (buf[end - 1] == '\r'.code.toByte()) end--
        val l = buf.decodeToString(0, end); n = 0
        if (l.isNotEmpty()) onLine(l)
    }
}
