package meshsurvey.core.sources

import meshsurvey.core.external.AprsImport
import meshsurvey.core.external.ExternalObservation
import meshsurvey.core.external.Provenance
import meshsurvey.core.radio.Capabilities
import meshsurvey.core.util.Sha256

/**
 * The parts of an APRS information field MeshSurvey uses: the data type and, when there is one, the reported position and
 * the object or item it belongs to. Covers uncompressed and compressed positions, objects, items and Mic-E (the format most
 * handhelds and mobiles send). Anything else is kept as a packet with no position; nothing is guessed.
 */
object AprsInfo {
    data class Parsed(val dti: Char, val lat: Double?, val lon: Double?, val objectName: String?, val symbol: String?, val comment: String?) {
        val thirdParty: Boolean get() = dti == '}'
        val isObject: Boolean get() = dti == ';' || dti == ')'
    }

    fun parse(info: ByteArray, destination: String): Parsed? {
        if (info.isEmpty()) return null
        val text = info.decodeToString()
        val dti = text[0]
        return when (dti) {
            '!', '=' -> position(dti, text.substring(1), null)
            '/', '@' -> if (text.length >= 8) position(dti, text.substring(8), null) else Parsed(dti, null, null, null, null, null)
            ';' -> if (text.length >= 18) {
                val name = text.substring(1, 10).trimEnd()
                position(dti, text.substring(18), name)
            } else Parsed(dti, null, null, null, null, null)
            ')' -> {
                val end = text.indexOfAny(charArrayOf('!', '_'), 1).takeIf { it in 4..10 }
                if (end == null) Parsed(dti, null, null, null, null, null) else position(dti, text.substring(end + 1), text.substring(1, end))
            }
            '`', '\'', '\u001c', '\u001d' -> micE(dti, info, destination)
            else -> Parsed(dti, null, null, null, null, text.drop(1).take(80).ifBlank { null })
        }
    }

    private fun position(dti: Char, s: String, name: String?): Parsed {
        if (s.isEmpty()) return Parsed(dti, null, null, name, null, null)
        val first = s[0]
        // uncompressed: DDMM.mmN/DDDMM.mmW$ ; ambiguity spaces count as 0
        if ((first.isDigit() || first == ' ') && s.length >= 19) {
            val lat = coord(s.substring(0, 7).replace(' ', '0'), s[7], 2) ?: return Parsed(dti, null, null, name, null, s.take(80))
            val lon = coord(s.substring(9, 17).replace(' ', '0'), s[17], 3) ?: return Parsed(dti, null, null, name, null, s.take(80))
            return Parsed(dti, lat, lon, name, "${s[8]}${s[18]}", s.drop(19).take(80).ifBlank { null })
        }
        // compressed: T YYYY XXXX $ cs T
        if (s.length >= 13 && (first == '/' || first == '\\' || first in 'A'..'Z' || first in 'a'..'j')) {
            val y = base91(s.substring(1, 5)); val x = base91(s.substring(5, 9))
            if (y != null && x != null) {
                val lat = 90.0 - y / 380926.0; val lon = -180.0 + x / 190463.0
                if (lat in -90.0..90.0 && lon in -180.0..180.0) return Parsed(dti, lat, lon, name, "$first${s[9]}", s.drop(13).take(80).ifBlank { null })
            }
        }
        return Parsed(dti, null, null, name, null, s.take(80))
    }

    private fun coord(v: String, hemi: Char, degDigits: Int): Double? {
        val deg = v.substring(0, degDigits).toIntOrNull() ?: return null
        val min = v.substring(degDigits).toDoubleOrNull() ?: return null
        if (min >= 60.0) return null
        val d = deg + min / 60.0
        val signed = when (hemi.uppercaseChar()) { 'N', 'E' -> d; 'S', 'W' -> -d; else -> return null }
        val limit = if (degDigits == 2) 90.0 else 180.0
        return signed.takeIf { kotlin.math.abs(it) <= limit }
    }

    private fun base91(s: String): Long? {
        var v = 0L
        for (c in s) { val d = c.code - 33; if (d !in 0..90) return null; v = v * 91 + d }
        return v
    }

    /** Mic-E: latitude, hemisphere and longitude offset are encoded in the destination callsign, longitude in the info bytes. */
    private fun micE(dti: Char, info: ByteArray, destination: String): Parsed {
        val dest = destination.substringBefore('-')
        if (dest.length != 6 || info.size < 9) return Parsed(dti, null, null, null, null, null)
        val digits = IntArray(6)
        for (k in 0 until 6) {
            val c = dest[k]
            digits[k] = when (c) {
                in '0'..'9' -> c - '0'
                in 'A'..'J' -> c - 'A'
                in 'P'..'Y' -> c - 'P'
                'K', 'L', 'Z' -> 0
                else -> return Parsed(dti, null, null, null, null, null)
            }
        }
        val north = dest[3] in 'P'..'Z'
        val lonOffset = dest[4] in 'P'..'Z'
        val west = dest[5] in 'P'..'Z'
        val latDeg = digits[0] * 10 + digits[1]
        val latMin = digits[2] * 10 + digits[3] + (digits[4] * 10 + digits[5]) / 100.0
        if (latDeg > 90 || latMin >= 60) return Parsed(dti, null, null, null, null, null)
        val lat = (latDeg + latMin / 60.0) * if (north) 1 else -1
        fun u(i: Int) = info[i].toInt() and 0xff
        var d = u(1) - 28
        if (lonOffset) d += 100
        if (d in 180..189) d -= 80 else if (d in 190..199) d -= 190
        var m = u(2) - 28
        if (m >= 60) m -= 60
        val h = u(3) - 28
        if (d !in 0..179 || m !in 0..59 || h !in 0..99) return Parsed(dti, null, null, null, null, null)
        val lon = (d + (m + h / 100.0) / 60.0) * if (west) -1 else 1
        val comment = if (info.size > 9) info.copyOfRange(9, info.size).decodeToString().take(80).ifBlank { null } else null
        return Parsed(dti, lat, lon, null, "${info[8].toInt().toChar()}${info[7].toInt().toChar()}", comment)
    }
}

/**
 * APRS from a KISS TNC: Dire Wolf's KISS TCP port, a hardware TNC or a handheld with a KISS TNC on USB serial or a Bluetooth
 * serial port, or a Bluetooth LE KISS TNC. Listen only: no KISS command, no beacon, no digipeating, no APRS-IS.
 *
 * Classification follows the file importer ([AprsImport]): an over-the-air packet is a LOCAL_RADIO observation of the station
 * actually heard (the source, or the last digipeater that marked itself as repeating); third-party traffic and anything with
 * an internet path element are INTERNET_REPORT rows. A copy of the same packet within [AprsImport.DUPE_MS] joins the first
 * copy's event. A TNC reports no RSSI or SNR, so those stay empty.
 */
object AprsKissAdapter : SourceAdapter {
    override val id = "aprs-kiss"
    override val label = "APRS (KISS TNC)"
    override val technology = Capabilities.Technology.APRS
    // No FILE: raw KISS carries no time stamps. Saved APRS logs go through the Dire Wolf CSV importer instead.
    override val transports = setOf(SourceTransport.TCP, SourceTransport.SERIAL, SourceTransport.BLE)
    override val declared = setOf(SourceCapability.PACKETS, SourceCapability.IDENTITY, SourceCapability.POSITIONS, SourceCapability.HOPS)
    override val setupNote = "Dire Wolf's KISS TCP port (usually 8001), or a TNC or handheld already in KISS mode on a serial port. " +
        "MeshSurvey only listens: it sends no KISS commands and never transmits. For a saved log, use Import > APRS (Dire Wolf CSV)."
    override val defaultPort = 8001
    override val defaultBaud = 9600

    private val internetPath = Regex("""^(TCPIP|TCPXX|qA[A-Za-z])\*?$""")

    override fun decoder(ctx: DecoderContext, sink: SourceSink): SourceDecoder = object : SourceDecoder {
        private val seen = LinkedHashSet<SourceCapability>()
        override val discovered: Set<SourceCapability> get() = seen
        private val recent = HashMap<String, Pair<Long, String>>()
        private val deframer = KissDeframer { type, payload ->
            if (type and 0x0f == 0) handle(payload)   // data frames only; other commands are TNC housekeeping
        }
        private var notedNonKiss = false
        private var bytesSeen = 0L

        override fun feed(data: ByteArray, len: Int) {
            bytesSeen += len
            deframer.feed(data, len)
            if (!notedNonKiss && bytesSeen > 4096 && seen.isEmpty()) {
                notedNonKiss = true
                sink.note("Data is arriving but no KISS frames: is the TNC in KISS mode, and is this the KISS port?")
            }
        }

        private fun handle(payload: ByteArray) {
            val f = Ax25Frame.decode(payload) ?: return
            if (!f.isUi) return
            seen += SourceCapability.PACKETS; seen += SourceCapability.IDENTITY
            val p = AprsInfo.parse(f.info, f.destination)
            val now = ctx.nowMs()
            val internet = p?.thirdParty == true || f.path.any { internetPath.matches(it.call) }
            val subject = if (p?.isObject == true && !p.objectName.isNullOrBlank()) p.objectName else f.source
            val sig = f.source + "|" + f.info.contentHashCode()
            recent.entries.removeAll { now - it.value.first > AprsImport.DUPE_MS }
            val eventId = recent[sig]?.second ?: "aprs:${f.source}:$now:${Sha256.hex((sig + f.info.decodeToString()).encodeToByteArray()).take(12)}"
                .also { recent[sig] = now to it }
            val heardDirect = f.path.none { it.repeated }
            if (p?.lat != null) seen += SourceCapability.POSITIONS
            if (!internet) seen += SourceCapability.HOPS
            sink.observation(ExternalObservation(
                id = "$eventId:${ctx.sourceId}:${f.heard}:$now",
                technology = AprsImport.TECHNOLOGY, transport = ctx.transport,
                provenance = if (internet) Provenance.INTERNET_REPORT else Provenance.LOCAL_RADIO,
                measurement = if (p?.lat != null) (if (p.isObject) "aprs_object_position" else "aprs_position") else "aprs_packet",
                eventId = eventId, identityNamespace = "callsign", identity = subject,
                observer = ctx.observer, sourceMs = now, receiveMs = now, timeUncertaintyMs = null,
                lat = p?.lat, lon = p?.lon, positionSource = if (p?.lat != null) "reported in the packet" else null,
                observerLat = null, observerLon = null, rssi = null, snr = null,
                hops = if (internet) null else if (heardDirect) 0 else null,
                detail = listOfNotNull(
                    f.tnc2Header,
                    if (!heardDirect) "heard through ${f.heard}" else null,
                    if (p?.isObject == true) "sent by ${f.source}" else null,
                    if (internet) "came through an internet gateway" else null,
                    p?.comment,
                ).joinToString(" · "),
                importSha = ctx.importSha,
            ))
        }
    }
}
