package meshsurvey.core.sources

import meshsurvey.core.external.ExternalObservation
import meshsurvey.core.external.IsoTime
import meshsurvey.core.external.Provenance
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.radio.Capabilities

/**
 * ATAK / TAK position reports (Cursor on Target). Reads the plain XML events ATAK, WinTAK and iTAK send to the SA multicast
 * group (239.2.3.1, port 6969) or over a plain TCP stream, and the TAK protocol version 1 mesh form (0xBF 0x01 0xBF, then a
 * TakMessage protobuf). These positions came over a network, not over the user's radio, so every row is NON_RADIO: it shows in
 * lists and on the imported-points layer, never as an RF reception. Nothing is sent back: no ping, no SA of our own, no TAK
 * server login (TLS servers need certificates and are not supported).
 */
object TakCotAdapter : SourceAdapter {
    const val TECHNOLOGY = "tak"
    override val id = "tak-cot"
    override val label = "ATAK / TAK (Cursor on Target)"
    override val technology = Capabilities.Technology.TAK
    override val transports = setOf(SourceTransport.UDP, SourceTransport.TCP, SourceTransport.FILE)
    override val declared = setOf(SourceCapability.PACKETS, SourceCapability.IDENTITY, SourceCapability.POSITIONS)
    override val setupNote = "Listens to the TAK SA multicast group 239.2.3.1 port 6969 on this network (UDP), or a plain TCP " +
        "CoT stream. A saved file is a .cot or .xml file of <event> elements. Nothing is sent to TAK devices or servers."
    override val defaultPort = 6969
    const val SA_MULTICAST = "239.2.3.1"

    data class Event(val uid: String, val type: String, val callsign: String?, val timeMs: Long?, val staleMs: Long?,
                     val lat: Double?, val lon: Double?, val hae: Double?, val ce: Double?, val how: String?)

    private val attr = Regex("""([A-Za-z_][\w:.-]*)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private fun attrs(tag: String): Map<String, String> = attr.findAll(tag).associate { it.groupValues[1] to (it.groups[2]?.value ?: it.groupValues[3]) }
    private fun xmlUnescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
    private fun num(s: String?): Double? = s?.toDoubleOrNull()?.takeIf { it.isFinite() && kotlin.math.abs(it) < 9_999_999.0 }

    /** One CoT <event> element as text. */
    fun parseXml(xml: String): Event? {
        val evStart = xml.indexOf("<event"); if (evStart < 0) return null
        val evTagEnd = xml.indexOf('>', evStart); if (evTagEnd < 0) return null
        val ev = attrs(xml.substring(evStart, evTagEnd))
        val uid = ev["uid"]?.let(::xmlUnescape) ?: return null
        val pt = Regex("""<point\b[^>]*>""").find(xml, evTagEnd)?.value?.let(::attrs) ?: emptyMap()
        val contact = Regex("""<contact\b[^>]*>""").find(xml, evTagEnd)?.value?.let(::attrs)
        val lat = num(pt["lat"])?.takeIf { it in -90.0..90.0 }; val lon = num(pt["lon"])?.takeIf { it in -180.0..180.0 }
        val bothOrNone = lat != null && lon != null && !(lat == 0.0 && lon == 0.0)
        return Event(uid, ev["type"] ?: "", contact?.get("callsign")?.let(::xmlUnescape), IsoTime.parseMs(ev["time"]), IsoTime.parseMs(ev["stale"]),
            if (bothOrNone) lat else null, if (bothOrNone) lon else null, num(pt["hae"]), num(pt["ce"]), ev["how"])
    }

    /** TAK protocol v1 (mesh): 0xBF 0x01 0xBF then TakMessage { cotEvent = 2 }. */
    fun parseProto(b: ByteArray): Event? {
        if (b.size < 4 || (b[0].toInt() and 0xff) != 0xBF || (b[2].toInt() and 0xff) != 0xBF) return null
        val msg = runCatching { Wire.parse(b.copyOfRange(3, b.size)) }.getOrNull() ?: return null
        val cot = msg.f(2)?.bytes?.let { runCatching { Wire.parse(it) }.getOrNull() } ?: return null
        fun d(n: Int) = cot.f(n)?.let { Double.fromBits(it.raw) }?.takeIf { it.isFinite() && kotlin.math.abs(it) < 9_999_999.0 }
        val uid = cot.f(5)?.str ?: return null
        val detail = cot.f(15)?.bytes?.let { runCatching { Wire.parse(it) }.getOrNull() }
        val callsign = detail?.f(2)?.bytes?.let { runCatching { Wire.parse(it) }.getOrNull() }?.f(2)?.str
        val lat = d(10)?.takeIf { it in -90.0..90.0 }; val lon = d(11)?.takeIf { it in -180.0..180.0 }
        val ok = lat != null && lon != null && !(lat == 0.0 && lon == 0.0)
        return Event(uid, cot.f(1)?.str ?: "", callsign, cot.f(6)?.raw?.takeIf { it > 0 }, cot.f(8)?.raw?.takeIf { it > 0 },
            if (ok) lat else null, if (ok) lon else null, d(12), d(13), cot.f(9)?.str)
    }

    fun observation(e: Event, ctx: DecoderContext): ExternalObservation {
        val now = ctx.nowMs()
        val t = e.timeMs ?: now
        return ExternalObservation(
            id = "tak:${e.uid}:$t:${ctx.sourceId}", technology = TECHNOLOGY, transport = ctx.transport, provenance = Provenance.NON_RADIO,
            measurement = if (e.lat != null) "tak_position" else "tak_event", eventId = "tak:${e.uid}:$t",
            identityNamespace = "tak_uid", identity = e.callsign ?: e.uid, observer = ctx.observer,
            sourceMs = t, receiveMs = if (ctx.transport == "file") null else now, timeUncertaintyMs = null,
            lat = e.lat, lon = e.lon, positionSource = if (e.lat != null) "reported by the TAK device" + (e.how?.let { " ($it)" } ?: "") else null,
            observerLat = null, observerLon = null, rssi = null, snr = null, hops = null,
            detail = listOfNotNull("type ${e.type}".takeIf { e.type.isNotEmpty() }, e.uid.takeIf { e.callsign != null }?.let { "uid $it" },
                e.ce?.let { "accuracy ${it.toInt()} m" }, e.hae?.let { "height ${it.toInt()} m" }).joinToString(" · ").ifEmpty { null },
            importSha = ctx.importSha,
        )
    }

    override fun decoder(ctx: DecoderContext, sink: SourceSink): SourceDecoder = object : SourceDecoder {
        private val seen = LinkedHashSet<SourceCapability>()
        override val discovered: Set<SourceCapability> get() = seen
        private val text = StringBuilder()

        private fun emit(e: Event) {
            seen += SourceCapability.PACKETS; seen += SourceCapability.IDENTITY
            if (e.lat != null) seen += SourceCapability.POSITIONS
            sink.observation(observation(e, ctx))
        }

        override fun feed(data: ByteArray, len: Int) {
            // A UDP datagram of the protobuf form arrives whole; XML may arrive split across TCP reads.
            if (len >= 3 && (data[0].toInt() and 0xff) == 0xBF && (data[2].toInt() and 0xff) == 0xBF) {
                parseProto(data.copyOfRange(0, len))?.let(::emit); return
            }
            text.append(data.decodeToString(0, len))
            while (true) {
                val s = text.indexOf("<event"); if (s < 0) { if (text.length > 4096) text.clear(); return }
                // "<event" never followed by '>' (a wrong port, a binary feed): capped like an unfinished event (review N1)
                val tagEnd = text.indexOf(">", s); if (tagEnd < 0) { if (text.length > MAX_EVENT) text.clear(); break }
                val end = if (text[tagEnd - 1] == '/') tagEnd + 1 else text.indexOf("</event>", tagEnd).let { if (it < 0) -1 else it + 8 }
                if (end < 0) { if (text.length > MAX_EVENT) text.clear(); break }
                parseXml(text.substring(s, end))?.let(::emit)
                text.deleteRange(0, end)
            }
        }
    }

    private const val MAX_EVENT = 256 * 1024
}
