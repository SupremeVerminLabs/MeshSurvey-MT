package meshsurvey.core.toolkit

import meshsurvey.core.model.Observation
import meshsurvey.core.proto.NodeRecord
import meshsurvey.core.radio.Airtime
import meshsurvey.core.radio.LoraParams
import meshsurvey.core.radio.Presets
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Field Edition packet inspector: what one reception says about the packet's trip. Who it was for, how many hops it used,
 * which known nodes could be the relay behind the header's last-byte hint, the other copies of the same packet heard here,
 * how long it was on the air, and how far it came if the sender's position is known. Reads stored fields only; sends nothing.
 */
object PacketInspect {
    const val BROADCAST = 0xFFFFFFFFL

    /** Known nodes whose number ends in the header's relay byte, most recently heard first. The byte alone can't say which. */
    fun relayCandidates(relayByte: Int?, nodes: Collection<NodeRecord>, excluding: Long? = null): List<NodeRecord> {
        val b = relayByte ?: return emptyList()
        return nodes.filter { (it.num and 0xFF) == b.toLong() && it.num != excluding }.sortedByDescending { it.lastHeard ?: Long.MIN_VALUE }
    }

    data class Copy(val o: Observation, val afterMs: Long)

    /** Every reception of the same packet (same sender and id) in [recent], in the order heard, timed from the first. */
    fun copies(o: Observation, recent: Collection<Observation>): List<Copy> {
        val same = recent.filter { it.packetId == o.packetId && it.fromNode == o.fromNode }.let { if (it.none { c -> c === o || c == o }) it + o else it }
            .distinct().sortedBy { it.rxMs }
        val first = same.firstOrNull()?.rxMs ?: o.rxMs
        return same.map { Copy(it, it.rxMs - first) }
    }

    fun hopsUsed(o: Observation): Int? = if (o.hopStart != null && o.hopLimit != null) (o.hopStart - o.hopLimit).coerceAtLeast(0) else o.hopsAway

    /** The LoRa settings behind a preset name as stored ("LONG_FAST", "LongFast", "long fast"), or null when unknown. */
    fun presetParams(name: String?): LoraParams? {
        val k = name?.lowercase()?.filter { it.isLetter() } ?: return null
        val n = when (k) {
            "shortturbo" -> 8; "shortfast" -> 6; "shortslow" -> 5; "mediumfast" -> 4; "mediumslow" -> 3; "longturbo" -> 9
            "longmoderate", "longmod" -> 7; "longslow" -> 1; "longfast" -> 0; "verylongslow" -> 2
            else -> return null
        }
        return Presets.params(n)
    }

    /** Time on the air for this packet in ms, from its payload size and preset; null when either is unknown. */
    fun airtimeMs(o: Observation): Double? {
        val len = o.payloadLen ?: return null
        val p = presetParams(o.preset) ?: return null
        return Airtime.ms(len + Airtime.MESH_HEADER_BYTES, p)
    }

    /** Straight-line km from where the sender last reported being to where this was heard, when both are known. */
    fun distanceKm(o: Observation, sender: NodeRecord?): Double? {
        val a = o.lat ?: return null; val b = o.lon ?: return null
        val c = sender?.lat ?: return null; val d = sender.lon ?: return null
        val r = 6371.0
        val p1 = a * kotlin.math.PI / 180; val p2 = c * kotlin.math.PI / 180
        val dp = (c - a) * kotlin.math.PI / 180; val dl = (d - b) * kotlin.math.PI / 180
        val h = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    fun destination(o: Observation, nodes: Map<Long, NodeRecord>, id: (Long) -> String): String =
        if (o.toNode == BROADCAST) "Everyone on the channel (broadcast)"
        else listOfNotNull(nodes[o.toNode]?.let { it.longName ?: it.shortName }, id(o.toNode)).joinToString(" · ")
}
