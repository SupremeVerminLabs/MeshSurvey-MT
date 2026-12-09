package meshsurvey.core.probe

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import meshsurvey.core.radio.MeshCore
import meshsurvey.core.radio.MeshCoreTx
import meshsurvey.core.radio.MeshProtocol

/** Active probes. MeshCore ones follow MeshMapper; Meshtastic ones are traceroutes and pings on the app's private channel. */
enum class ProbeKind(val label: String, val protocol: MeshProtocol, val timeoutMs: Long) {
    /** #wardriving channel message that floods; repeaters' re-floods ("echoes") are heard back. MeshMapper waits 5 s. */
    MC_PING("TX ping", MeshProtocol.MESHCORE, 5_000),
    /** Zero-hop discovery request; repeaters and room servers answer within a few seconds (MeshMapper listens 7 s). */
    MC_DISCOVER("Discovery", MeshProtocol.MESHCORE, 7_000),
    /** Zero-hop trace through one repeater (MeshMapper: 5 s; radios report their own estimate, so allow a little more). */
    MC_TRACE("Trace", MeshProtocol.MESHCORE, 10_000),
    /** Meshtastic traceroute to one node: the route and SNR at each hop, both ways. */
    MT_TRACEROUTE("Traceroute", MeshProtocol.MESHTASTIC, 60_000),
    /** Broadcast on the private "meshsurvey" channel; the firmware's implicit ACK says whether a neighbour repeated it. */
    MT_CHANNEL("Channel ping", MeshProtocol.MESHTASTIC, 45_000),
}

enum class ProbeOutcome { PENDING, HEARD, NONE, FAILED }

/**
 * Something that answered or repeated a probe. [id] is "mc:<key prefix hex>" or "mt:!<node hex>"; [repeated] = a
 * Meshtastic implicit ACK (a neighbour repeated the ping; the firmware does not say which one).
 */
data class ProbeHeard(
    val id: String,
    val snr: Double? = null,
    val rssi: Int? = null,
    val hops: Int? = null,
    /** SNR at the other end, when it reports it (MeshCore discovery, trace, Meshtastic traceroute back path). */
    val remoteSnr: Double? = null,
    val repeated: Boolean = false,
)

data class ProbeResult(
    val id: String,
    val sessionId: String?,
    val radioNode: Long?,
    val kind: ProbeKind,
    val sentMs: Long,
    val lat: Double?,
    val lon: Double?,
    val accuracyM: Double?,
    /** Trace / traceroute target (MeshCore repeater hash hex, Meshtastic "!node"), or null. */
    val target: String?,
    val outcome: ProbeOutcome,
    val detail: String?,
    val heard: List<ProbeHeard>,
    /** MeshCore ping tag (matches echoes), discovery/trace tag, or Meshtastic packet id. */
    val matchKey: String,
) {
    val summary: String get() = when (outcome) {
        ProbeOutcome.PENDING -> "waiting"
        ProbeOutcome.FAILED -> "failed" + (detail?.let { ": $it" } ?: "")
        ProbeOutcome.NONE -> detail ?: "no answer"
        ProbeOutcome.HEARD -> when (kind) {
            ProbeKind.MT_CHANNEL -> "repeated by a neighbour"
            ProbeKind.MT_TRACEROUTE, ProbeKind.MC_TRACE -> detail ?: "answered"
            else -> "${heard.size} repeater${if (heard.size == 1) "" else "s"}" + (heard.mapNotNull { it.snr }.maxOrNull()?.let { " · best ${fmt1(it)} dB" } ?: "")
        }
    }
}

/** Matching of answers to probes. Pure, so it is tested without a radio. */
object ProbeMatch {
    /**
     * MeshMapper's echo rule: a GRP_TXT packet that came through at least one repeater and decrypts to our ping. A 1-hop
     * echo is credited to that repeater with the SNR/RSSI we measured; a multi-hop echo to the last repeater in its path
     * (the one we actually heard). Returns null if [rx] is not an echo of the ping tagged [tag].
     */
    fun echo(rx: MeshCore.RxPacket, tag: String, filter: Filter = Filter.NONE): ProbeHeard? {
        if (rx.payloadType != MeshCore.PayloadType.GRP_TXT || rx.path.isEmpty() || !rx.isFlood) return null
        if (!MeshCoreTx.isOwnPing(rx.payload, tag)) return null
        val last = rx.path.last().toHex()
        if (filter.isCarpeater(last)) {
            // MeshMapper's CARpeater rule: through it alone = dropped; otherwise credit the hop before it, with no signal values
            // (we did not hear that repeater ourselves), and skip the RSSI check (the strong signal was the CARpeater's).
            if (rx.path.size == 1) return null
            return ProbeHeard("mc:" + rx.path[rx.path.size - 2].toHex(), snr = null, rssi = null, hops = rx.path.size - 1)
        }
        if (filter.rssiFilter && rx.rssi >= STRONG_RSSI) return null
        return ProbeHeard("mc:$last", snr = rx.snr, rssi = rx.rssi, hops = rx.path.size)
    }

    /** A discovery answer counts unless it is the user's CARpeater, or (with the RSSI filter) at or above [STRONG_RSSI]. */
    fun keepDiscovery(keyHex: String, rssi: Int?, filter: Filter): Boolean =
        !filter.isCarpeater(keyHex) && !(filter.rssiFilter && rssi != null && rssi >= STRONG_RSSI)

    /** The [n] repeaters heard best across [probes]: each repeater's best SNR, strongest first, ones without SNR last. */
    fun strongest(probes: List<ProbeResult>, n: Int = 3): List<ProbeHeard> =
        probes.flatMap { it.heard }.filter { !it.repeated && it.id != "mt:neighbour" }
            .groupBy { it.id }.values.map { hs -> hs.maxByOrNull { it.snr ?: Double.NEGATIVE_INFINITY }!! }
            .sortedByDescending { it.snr ?: Double.NEGATIVE_INFINITY }.take(n)

    /** MeshMapper drops anything at or stronger than −30 dBm: a repeater that close is on the car, not coverage. */
    const val STRONG_RSSI = -30

    /** Echo / discovery filtering. [carpeater]: the user's own vehicle repeater, public key as hex (any prefix length). */
    data class Filter(val rssiFilter: Boolean, val carpeater: String?) {
        /** Hop ids are key prefixes of 1–3 bytes (firmware 1.14+), so match on the shorter of the two. */
        fun isCarpeater(idHex: String): Boolean {
            val c = carpeater?.lowercase() ?: return false
            val i = idHex.lowercase()
            return i.isNotEmpty() && (c.startsWith(i) || i.startsWith(c))
        }
        companion object { val NONE = Filter(rssiFilter = false, carpeater = null) }
    }

    /** Adds [h] to [list], keeping only the best SNR per responder (MeshMapper keeps the best SNR per repeater). */
    fun merge(list: List<ProbeHeard>, h: ProbeHeard): List<ProbeHeard> {
        val old = list.firstOrNull { it.id == h.id } ?: return list + h
        val better = (h.snr ?: -999.0) > (old.snr ?: -999.0)
        return if (better) list.map { if (it.id == h.id) h else it } else list
    }

    /** Short MeshCore repeater id as MeshMapper shows it: the first [bytes] of the key, hex. */
    fun mcId(keyHex: String, bytes: Int = 1) = "mc:" + keyHex.take(2 * bytes)

    private fun ByteArray.toHex() = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}

/** Storage form of [ProbeHeard] lists (one JSON column). */
object ProbeJson {
    fun encode(list: List<ProbeHeard>): String = JsonArray(list.map { h ->
        JsonObject(buildMap {
            put("id", JsonPrimitive(h.id))
            h.snr?.let { put("snr", JsonPrimitive(it)) }
            h.rssi?.let { put("rssi", JsonPrimitive(it)) }
            h.hops?.let { put("hops", JsonPrimitive(it)) }
            h.remoteSnr?.let { put("remote_snr", JsonPrimitive(it)) }
            if (h.repeated) put("repeated", JsonPrimitive(true))
        })
    }).toString()

    fun decode(s: String?): List<ProbeHeard> = runCatching {
        Json.parseToJsonElement(s ?: return emptyList()).jsonArray.map { e ->
            val o = e.jsonObject
            fun d(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull
            ProbeHeard(o.getValue("id").jsonPrimitive.content, d("snr"), (o["rssi"] as? JsonPrimitive)?.intOrNull,
                (o["hops"] as? JsonPrimitive)?.intOrNull, d("remote_snr"), (o["repeated"] as? JsonPrimitive)?.content == "true")
        }
    }.getOrDefault(emptyList())
}

internal fun fmt1(v: Double): String {
    val t = kotlin.math.round(v * 10).toLong()
    return "${if (t < 0) "-" else ""}${kotlin.math.abs(t) / 10}.${kotlin.math.abs(t) % 10}"
}
