package meshsurvey.core.toolkit

import meshsurvey.core.map.NodeIdentity
import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation

/**
 * Repeater inspector (toolkit): what this device has observed from one known node. Only receptions whose heard ID fits this node
 * and no other known node count; IDs it shares with another node are counted apart. Its position is what it advertises.
 */
object SiteInspector {
    data class Summary(
        val identity: NodeIdentity.State?, val direct: Int, val relayed: Int, val shared: Int, val visits: Int,
        val firstMs: Long?, val lastMs: Long?, val medianSnr: Double?, val medianRssi: Double?,
        val receivers: List<Long>, val presets: List<String>, val positionAgeMs: Long?,
    )

    fun summarize(n: KnownNode, obs: List<Observation>, known: List<KnownNode>, nowMs: Long): Summary {
        val mine = ArrayList<Observation>(); var shared = 0; var best: NodeIdentity.State? = null
        val cache = HashMap<String, NodeIdentity.Resolution?>()
        for (o in obs) {
            val id = o.heardId ?: continue
            val r = cache.getOrPut(id) { NodeIdentity.resolve(id, known) } ?: continue
            if (r.candidates.none { it.nodeId == n.nodeId }) continue
            if (!r.siteUsable) { shared++; continue }
            mine += o
            if (best != NodeIdentity.State.CONFIRMED) best = r.state
        }
        val direct = mine.filter { (it.hopsAway == null || it.hopsAway == 0) && !it.heardId!!.startsWith("mt:~") }
        return Summary(
            identity = best ?: if (shared > 0) NodeIdentity.State.AMBIGUOUS else null,
            direct = direct.size, relayed = mine.size - direct.size, shared = shared,
            visits = mine.map { it.sessionId ?: "day:${it.rxMs / 86_400_000L}" }.toSet().size,
            firstMs = mine.minOfOrNull { it.rxMs }, lastMs = mine.maxOfOrNull { it.rxMs },
            medianSnr = AntennaAim.median(direct.mapNotNull { it.snr }), medianRssi = AntennaAim.median(direct.mapNotNull { it.rssi?.toDouble() }),
            receivers = mine.mapNotNull { it.receiverNode }.distinct(), presets = mine.mapNotNull { it.preset }.distinct(),
            positionAgeMs = if (n.lat != null) (nowMs - n.updatedMs).coerceAtLeast(0) else null,
        )
    }
}
