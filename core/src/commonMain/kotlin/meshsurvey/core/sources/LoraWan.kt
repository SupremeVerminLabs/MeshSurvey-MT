package meshsurvey.core.sources

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import meshsurvey.core.external.ChirpStackImport
import meshsurvey.core.external.ExternalObservation
import meshsurvey.core.external.IsoTime
import meshsurvey.core.external.Provenance
import meshsurvey.core.radio.Capabilities
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * LoRaWAN uplinks straight from the user's own gateway: the Semtech UDP packet-forwarder protocol (PUSH_DATA, port 1700),
 * which RAK, Dragino, MultiTech and most other gateways can send to a second server address. Every LoRa packet the gateway
 * decoded arrives with its frequency, data rate, RSSI and SNR; MeshSurvey reads the LoRaWAN header for the device address
 * (or DevEUI for a join) and never the encrypted payload.
 *
 * Listen only: MeshSurvey does not answer PUSH_ACK, never sends PULL_RESP, and so can never make the gateway transmit. The
 * forwarder logs the missing acknowledgements and keeps forwarding; keep your real network server as the first server.
 * Rows use the same technology as the ChirpStack importer, so the gateway shows on the imported-points layer; they are
 * LOCAL_RADIO because the user's own gateway heard them, with the gateway's reported position as the observer position.
 */
object SemtechUdpAdapter : SourceAdapter {
    override val id = "lorawan-semtech-udp"
    override val label = "LoRaWAN gateway (Semtech UDP forwarder)"
    override val technology = Capabilities.Technology.LORAWAN
    override val transports = setOf(SourceTransport.UDP, SourceTransport.FILE)
    override val declared = setOf(SourceCapability.PACKETS, SourceCapability.IDENTITY, SourceCapability.RSSI, SourceCapability.SNR,
        SourceCapability.TELEMETRY)
    override val setupNote = "Point a second server address in your gateway's packet forwarder at this computer, UDP port 1700. " +
        "MeshSurvey only listens and never acknowledges or sends downlinks; keep your network server as the main server. " +
        "A saved file holds one forwarder JSON object ({\"rxpk\":[…]}) per line."
    override val defaultPort = 1700
    override val receiverAtStation = false

    private const val PUSH_DATA = 0x00
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class LoraHeader(val mType: String, val identityNs: String, val identity: String, val fCnt: Int?)

    /** The unencrypted LoRaWAN MAC header fields, or null for a frame too short to be LoRaWAN. */
    fun header(phy: ByteArray): LoraHeader? {
        if (phy.isEmpty()) return null
        val mt = (phy[0].toInt() and 0xff) shr 5
        fun hexLe(from: Int, n: Int) = (from + n - 1 downTo from).joinToString("") { (phy[it].toInt() and 0xff).toString(16).padStart(2, '0') }
        return when (mt) {
            0 -> if (phy.size >= 23) LoraHeader("join request", "deveui", hexLe(9, 8), null) else null
            2, 4 -> if (phy.size >= 12) LoraHeader(if (mt == 2) "unconfirmed uplink" else "confirmed uplink", "devaddr", hexLe(1, 4),
                (phy[6].toInt() and 0xff) or ((phy[7].toInt() and 0xff) shl 8)) else null
            6 -> LoraHeader("rejoin request", "lorawan_frame", "rejoin", null)
            7 -> LoraHeader("proprietary", "lorawan_frame", "proprietary", null)
            else -> null   // downlinks and join accepts are not something a gateway forwards up
        }
    }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull

    override fun decoder(ctx: DecoderContext, sink: SourceSink): SourceDecoder = object : SourceDecoder {
        private val seen = LinkedHashSet<SourceCapability>()
        override val discovered: Set<SourceCapability> get() = seen
        private val gwPos = HashMap<String, Pair<Double, Double>>()
        private val lines = Utf8LineSplitter { handleJson(null, it) }
        private var badCrc = 0

        override fun feed(data: ByteArray, len: Int) {
            if (ctx.transport == "file") { lines.feed(data, len); return }
            // one datagram per feed: version, token(2), identifier, gateway EUI(8), JSON
            if (len < 12 || (data[3].toInt() and 0xff) != PUSH_DATA) return
            val eui = (4 until 12).joinToString("") { (data[it].toInt() and 0xff).toString(16).padStart(2, '0') }
            handleJson(eui, data.decodeToString(12, len))
        }
        override fun finish() = lines.flush()

        @OptIn(ExperimentalEncodingApi::class)
        private fun handleJson(gatewayEui: String?, text: String) {
            val o = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
            val gw = gatewayEui ?: o.s("gateway") ?: "unknown"
            (o["stat"] as? JsonObject)?.let { st ->
                seen += SourceCapability.TELEMETRY
                val la = st.d("lati"); val lo = st.d("long")
                if (la != null && lo != null && !(la == 0.0 && lo == 0.0) && la in -90.0..90.0 && lo in -180.0..180.0) gwPos[gw] = la to lo
            }
            val rx = o["rxpk"] as? JsonArray ?: return
            for (e in rx) {
                val p = e as? JsonObject ?: continue
                if (p.i("stat") != 1) { badCrc++; continue }   // -1 bad CRC, 0 no CRC: not trustworthy
                if (p.s("modu") != null && p.s("modu") != "LORA") continue
                val phy = p.s("data")?.let { runCatching { Base64.decode(it) }.getOrNull() } ?: continue
                val h = header(phy) ?: continue
                val sig = (p["rsig"] as? JsonArray)?.firstOrNull() as? JsonObject
                val rssi = p.d("rssi") ?: sig?.d("rssic"); val snr = p.d("lsnr") ?: sig?.d("lsnr")
                seen += SourceCapability.PACKETS; seen += SourceCapability.IDENTITY
                if (rssi != null) seen += SourceCapability.RSSI
                if (snr != null) seen += SourceCapability.SNR
                val now = ctx.nowMs()
                val t = IsoTime.parseMs(p.s("time"))
                val tmst = p.s("tmst") ?: ""
                val pos = gwPos[gw]
                val event = "lorawan:${h.identity}:${h.fCnt ?: tmst}:${phy.contentHashCode()}"
                sink.observation(ExternalObservation(
                    id = "$event:gw:$gw:${tmst.ifEmpty { (t ?: now).toString() }}", technology = ChirpStackImport.TECHNOLOGY,
                    transport = ctx.transport, provenance = Provenance.LOCAL_RADIO, measurement = "uplink_gateway", eventId = event,
                    identityNamespace = h.identityNs, identity = h.identity, observer = "gw:$gw",
                    sourceMs = t ?: if (ctx.transport == "file") null else now, receiveMs = if (ctx.transport == "file") null else now,
                    timeUncertaintyMs = if (t == null) null else 0, lat = null, lon = null, positionSource = null,
                    observerLat = pos?.first, observerLon = pos?.second, rssi = rssi, snr = snr, hops = null,
                    detail = listOfNotNull(h.mType, h.fCnt?.let { "frame $it" }, p.d("freq")?.let { "$it MHz" }, p.s("datr"), p.s("codr")?.let { "CR $it" },
                        "${phy.size} bytes").joinToString(" · "),
                    importSha = ctx.importSha,
                ))
            }
        }
    }
}
