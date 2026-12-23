package meshsurvey.core.sources

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import meshsurvey.core.external.ExternalObservation
import meshsurvey.core.external.Provenance
import meshsurvey.core.external.ReticulumImport
import meshsurvey.core.gps.Nmea
import meshsurvey.core.radio.Capabilities

/**
 * An external GPS that streams NMEA 0183 (GGA, plus GST for accuracy): a USB or Bluetooth-serial receiver, or a GPS shared
 * over the network (a phone app or gpsd's raw NMEA relay sending to a TCP or UDP port). Only measured fixes (GGA quality 1–5)
 * count. Each fix is offered to the station, which uses it only if the user picks this source as the position source.
 */
object NmeaGpsAdapter : SourceAdapter {
    override val id = "nmea-gps"
    override val label = "External GPS (NMEA)"
    override val technology = Capabilities.Technology.GPS
    override val transports = setOf(SourceTransport.SERIAL, SourceTransport.TCP, SourceTransport.UDP)
    override val declared = setOf(SourceCapability.GPS_FIX)
    override val setupNote = "A GPS receiver that sends NMEA sentences on a serial port, or a GPS shared over the network to a TCP or UDP port. " +
        "MeshSurvey sends it nothing (no configuration, no u-blox commands)."
    override val defaultPort = 10110
    override val defaultBaud = 9600
    const val MAX_CLOCK_SKEW_S = 30
    const val SIGMA_MAX_AGE_MS = 5_000L

    override fun decoder(ctx: DecoderContext, sink: SourceSink): SourceDecoder = object : SourceDecoder {
        private val seen = LinkedHashSet<SourceCapability>()
        override val discovered: Set<SourceCapability> get() = seen
        private var sigma: Double? = null
        private var sigmaMs = 0L
        // The same checks as the built-in NMEA reader (review S5): a fix whose UTC is more than 30 s off this device's clock
        // is stale (a replayed or buffered stream) and is skipped; a GST accuracy older than 5 s is not attached any more.
        private val lines = LineSplitter(256) { l ->
            when (val s = Nmea.parse(l)) {
                is Nmea.Sentence.Gst -> { sigma = s.horizontalSigmaM; sigmaMs = ctx.nowMs() }
                is Nmea.Sentence.Gga -> if (s.isMeasuredFix) {
                    val now = ctx.nowMs()
                    val skew = s.utcSecondOfDay?.let { meshsurvey.core.gps.gpsClockSkewS(it, now) }
                    if (skew != null && kotlin.math.abs(skew) > MAX_CLOCK_SKEW_S) {
                        sink.note("Fix skipped: the GPS time differs from this device's clock by ${skew.toInt()} s (old data, or a wrong clock)")
                    } else {
                        seen += SourceCapability.GPS_FIX
                        val acc = sigma?.takeIf { now - sigmaMs in 0..SIGMA_MAX_AGE_MS }
                        sink.fix(SourceFix(s.lat!!, s.lon!!, s.altitudeM, acc, s.satellites, now))
                    }
                }
                null -> {}
            }
        }
        override fun feed(data: ByteArray, len: Int) = lines.feed(data, len)
    }
}

/**
 * Custom LoRa receivers (an ESP32, nRF52 or RP2040 board running a RadioLib or LoRa library sketch) that print one JSON line
 * per received packet, in MeshSurvey's documented line format "msl" version 1 (docs/SOURCES.md):
 *   {"msl":1,"rssi":-101.5,"snr":6.25,"freq":906.875,"sf":11,"bw":250,"cr":5,"hex":"FFFFFFFF…","proto":"meshtastic"}
 * Optional fields: "id" (who sent it, if the sketch knows), "t" (Unix ms), "lat"/"lon" (a position in the packet),
 * "temp_c"/"hum"/"press_hpa"/"batt_v" (sensor values). With "proto":"meshtastic" the unencrypted Meshtastic packet header in
 * "hex" gives the sender and hop count. The sketch must only listen; MeshSurvey sends it nothing.
 */
object LoraLineAdapter : SourceAdapter {
    const val TECHNOLOGY = "lora_custom"
    override val id = "lora-msl1"
    override val label = "Custom LoRa board (JSON lines)"
    override val technology = Capabilities.Technology.CUSTOM_LORA
    override val transports = setOf(SourceTransport.SERIAL, SourceTransport.BLE, SourceTransport.TCP, SourceTransport.UDP, SourceTransport.FILE)
    override val declared = setOf(SourceCapability.PACKETS, SourceCapability.IDENTITY, SourceCapability.RSSI, SourceCapability.SNR,
        SourceCapability.HOPS, SourceCapability.POSITIONS, SourceCapability.ENVIRONMENT, SourceCapability.TELEMETRY)
    override val setupNote = "A board whose sketch prints one {\"msl\":1,…} JSON line per received packet (see the user guide's " +
        "\"Custom LoRa boards\" page). Serial is read at the port's speed; MeshSurvey never writes to the board."
    override val defaultPort = 1435

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull

    data class MeshtasticHeader(val to: Long, val from: Long, val packetId: Long, val hopLimit: Int, val hopStart: Int) {
        val hops: Int? get() = (hopStart - hopLimit).takeIf { hopStart > 0 && it >= 0 }
        val fromText: String get() = "!" + from.toString(16).padStart(8, '0')
    }

    /** The 16-byte unencrypted Meshtastic radio header: to, from, id (little endian), flags (hop limit, hop start). */
    fun meshtasticHeader(b: ByteArray): MeshtasticHeader? {
        if (b.size < 16) return null
        fun le32(o: Int) = (0 until 4).fold(0L) { acc, k -> acc or ((b[o + k].toLong() and 0xff) shl (8 * k)) }
        val flags = b[12].toInt() and 0xff
        return MeshtasticHeader(le32(0), le32(4), le32(8), flags and 0x07, (flags shr 5) and 0x07)
    }

    private fun hex(s: String): ByteArray? {
        val c = s.filter { !it.isWhitespace() }
        if (c.length % 2 != 0 || c.any { it.digitToIntOrNull(16) == null }) return null
        return ByteArray(c.length / 2) { ((c[2 * it].digitToInt(16) shl 4) or c[2 * it + 1].digitToInt(16)).toByte() }
    }

    override fun decoder(ctx: DecoderContext, sink: SourceSink): SourceDecoder = object : SourceDecoder {
        private val seen = LinkedHashSet<SourceCapability>()
        override val discovered: Set<SourceCapability> get() = seen
        private var n = 0L
        private val lines = Utf8LineSplitter(16384) { handle(it) }
        override fun feed(data: ByteArray, len: Int) = lines.feed(data, len)
        override fun finish() = lines.flush()

        private fun handle(line: String) {
            val brace = line.indexOf('{'); if (brace < 0) return       // a sketch may print other debug lines: ignore them
            val o = runCatching { json.parseToJsonElement(line.substring(brace)) as? JsonObject }.getOrNull() ?: return
            if ((o["msl"] as? JsonPrimitive)?.intOrNull != 1) return
            val now = ctx.nowMs()
            val t = (o["t"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 1_000_000_000_000L }
            val payload = o.s("hex")?.let(::hex)
            val mt = if (o.s("proto").equals("meshtastic", true) && payload != null) meshtasticHeader(payload) else null
            val identity = o.s("id") ?: mt?.fromText
            val rssi = o.d("rssi"); val snr = o.d("snr")
            val lat = o.d("lat"); val lon = o.d("lon")
            val hasPos = lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)
            val env = listOfNotNull(o.d("temp_c")?.let { "$it °C" }, o.d("hum")?.let { "$it % RH" }, o.d("press_hpa")?.let { "$it hPa" })
            val batt = o.d("batt_v")
            seen += SourceCapability.PACKETS
            if (identity != null) seen += SourceCapability.IDENTITY
            if (rssi != null) seen += SourceCapability.RSSI
            if (snr != null) seen += SourceCapability.SNR
            if (mt?.hops != null) seen += SourceCapability.HOPS
            if (hasPos) seen += SourceCapability.POSITIONS
            if (env.isNotEmpty()) seen += SourceCapability.ENVIRONMENT
            if (batt != null) seen += SourceCapability.TELEMETRY
            val whenMs = t ?: if (ctx.transport == "file") null else now
            val key = mt?.let { "${it.fromText}:${it.packetId}" } ?: "${ctx.sourceId}:${whenMs ?: n}:${n}"
            n++
            sink.observation(ExternalObservation(
                id = "lora:$key:${ctx.sourceId}", technology = TECHNOLOGY, transport = ctx.transport, provenance = Provenance.LOCAL_RADIO,
                measurement = "lora_packet", eventId = "lora:$key", identityNamespace = if (mt != null && o.s("id") == null) "meshtastic_node" else "lora_custom",
                identity = identity ?: "unknown sender", observer = ctx.observer, sourceMs = whenMs, receiveMs = if (ctx.transport == "file") null else now,
                timeUncertaintyMs = null, lat = if (hasPos) lat else null, lon = if (hasPos) lon else null,
                positionSource = if (hasPos) "reported by the board" else null, observerLat = null, observerLon = null,
                rssi = rssi, snr = snr, hops = mt?.hops,
                detail = (listOfNotNull(o.d("freq")?.let { "$it MHz" }, o.s("sf")?.let { "SF$it" }, o.s("bw")?.let { "BW $it kHz" },
                    o.s("cr")?.let { "CR 4/$it" }, payload?.let { "${it.size} bytes" }, mt?.let { "Meshtastic packet ${it.packetId.toString(16)}" },
                    batt?.let { "battery $it V" }) + env).joinToString(" · ").ifEmpty { null },
                importSha = ctx.importSha,
            ))
        }
    }
}

/**
 * Reticulum traffic from an RNode that runs in TNC mode (set up once with `rnodeconf --tnc` and its radio settings, stored on
 * the RNode itself). In TNC mode the RNode starts its radio on power-up and streams KISS frames, preceded by RSSI and SNR
 * reports, without the host sending anything. MeshSurvey never sends RNode commands: it cannot change the frequency, power or
 * mode, and an RNode in normal host mode (radio off until configured) simply stays silent here; the status says so.
 *
 * Only the unencrypted Reticulum header is read: packet type, hop count and destination hash. Packets with an interface access
 * code are masked and counted, not decoded.
 */
object RNodeTncAdapter : SourceAdapter {
    override val id = "rnode-tnc"
    override val label = "Reticulum (RNode in TNC mode)"
    override val technology = Capabilities.Technology.RETICULUM
    override val transports = setOf(SourceTransport.SERIAL, SourceTransport.BLE)
    override val declared = setOf(SourceCapability.PACKETS, SourceCapability.IDENTITY, SourceCapability.RSSI, SourceCapability.SNR, SourceCapability.HOPS)
    override val setupNote = "An RNode set up in TNC mode (rnodeconf --tnc with your network's frequency, bandwidth, spreading factor and coding " +
        "rate). MeshSurvey only listens and sends the RNode nothing, so it cannot start a radio that is not in TNC mode."

    const val CMD_DATA = 0x00
    const val CMD_STAT_RSSI = 0x23
    const val CMD_STAT_SNR = 0x24
    const val RSSI_OFFSET = 157
    private val types = arrayOf("data", "announce", "link request", "proof")

    data class RnsHeader(val packetType: String, val hops: Int, val destination: String?, val transport: String?, val masked: Boolean)

    fun rnsHeader(b: ByteArray): RnsHeader? {
        if (b.size < 2) return null
        val flags = b[0].toInt() and 0xff
        if (flags and 0x80 != 0) return RnsHeader("masked", b[1].toInt() and 0xff, null, null, masked = true)
        val two = flags and 0x40 != 0
        val need = if (two) 2 + 32 + 1 else 2 + 16 + 1
        if (b.size < need) return null
        fun hx(o: Int) = (o until o + 16).joinToString("") { (b[it].toInt() and 0xff).toString(16).padStart(2, '0') }
        return RnsHeader(types[flags and 0x03], b[1].toInt() and 0xff, hx(if (two) 18 else 2), if (two) hx(2) else null, masked = false)
    }

    override fun decoder(ctx: DecoderContext, sink: SourceSink): SourceDecoder = object : SourceDecoder {
        private val seen = LinkedHashSet<SourceCapability>()
        override val discovered: Set<SourceCapability> get() = seen
        private var rssi: Double? = null
        private var snr: Double? = null
        private var masked = 0
        private var bytes = 0L
        private var noted = false
        private val deframer = KissDeframer(600) { type, p ->
            // exact command bytes: RNode uses the high nibble for commands too (0x40 random, 0x50 version, 0x90 error)
            when (type) {
                CMD_DATA -> handle(p)
                CMD_STAT_RSSI -> if (p.isNotEmpty()) rssi = ((p[0].toInt() and 0xff) - RSSI_OFFSET).toDouble()
                CMD_STAT_SNR -> if (p.isNotEmpty()) snr = p[0] * 0.25
            }
        }
        override fun feed(data: ByteArray, len: Int) {
            bytes += len; deframer.feed(data, len)
            if (!noted && bytes > 2048 && seen.isEmpty()) { noted = true; sink.note("Data arrives but no RNode packets: is the RNode in TNC mode?") }
        }

        private fun handle(p: ByteArray) {
            val h = rnsHeader(p) ?: return
            val r = rssi; val s = snr; rssi = null; snr = null     // a report belongs to the next packet only
            seen += SourceCapability.PACKETS
            if (r != null) seen += SourceCapability.RSSI
            if (s != null) seen += SourceCapability.SNR
            if (h.masked) { masked++; sink.note("$masked packets use an interface access code and cannot be read"); return }
            seen += SourceCapability.IDENTITY; seen += SourceCapability.HOPS
            val now = ctx.nowMs()
            sink.observation(ExternalObservation(
                id = "rns:${h.destination}:$now:${p.contentHashCode()}:${ctx.sourceId}", technology = ReticulumImport.TECHNOLOGY,
                transport = ctx.transport, provenance = Provenance.LOCAL_RADIO,
                measurement = if (h.packetType == "announce") "announce" else "rns_packet", eventId = "rns:${p.contentHashCode()}:${now / 30_000}",
                identityNamespace = "rns_destination", identity = h.destination!!, observer = ctx.observer,
                sourceMs = now, receiveMs = now, timeUncertaintyMs = null, lat = null, lon = null, positionSource = null,
                observerLat = null, observerLon = null, rssi = r, snr = s, hops = h.hops,
                detail = listOfNotNull(h.packetType, h.transport?.let { "via transport ${it.take(8)}" }, "${p.size} bytes").joinToString(" · "),
                importSha = ctx.importSha,
            ))
        }
    }
}
