package meshsurvey.core.planner

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import meshsurvey.core.plan.Elevation

/**
 * Network-wide planning (platform spec, section 8): a hypothetical network of existing and proposed nodes, each with its own radio
 * profile, modelled together over the terrain. Coverage overlap, redundancy, what each node adds alone, the total cost of the
 * proposed hardware and modelled node-to-node links. Links are only modelled between nodes of the same protocol, and even those are
 * modelled connectivity, not verified interoperability.
 */
object NetworkPlan {
    data class Node(val id: String, val name: String, val lat: Double, val lon: Double, val profile: RadioProfile,
                    /** Proposed (not built yet) versus an existing installation. */
                    val proposed: Boolean = true, val enabled: Boolean = true)

    data class Scenario(val id: String, val name: String, val nodes: List<Node>, val listener: RadioProfile = RadioProfile.HANDHELD)

    class NodeStat(val node: Node, val areaKm2: Double, /** Area no other enabled node covers. */ val uniqueKm2: Double)

    /** A modelled link between two nodes of the same protocol, with the weaker direction's margin. */
    class Link(val a: String, val b: String, val marginDb: Double)

    class Result(
        val n: Int,
        /** How many enabled nodes cover each cell at 0 dB or better. */
        val coverCount: IntArray,
        /** Best margin from any enabled node, per cell (NaN = unknown). */
        val best: FloatArray,
        val coveredKm2: Double,
        /** Cells covered by two or more nodes. */
        val redundantKm2: Double,
        val nodes: List<NodeStat>,
        val links: List<Link>,
        /** Connected groups of node ids, per protocol (nodes without a protocol are grouped as "unspecified"). */
        val groups: Map<String, List<Set<String>>>,
        /** Estimated cost of the proposed, enabled nodes that have one, and how many proposed nodes have no cost. */
        val costUsd: Double, val uncosted: Int,
    ) {
        val redundancyShare get() = if (coveredKm2 <= 0) 0.0 else redundantKm2 / coveredKm2
    }

    fun run(g: AreaGrid, s: Scenario, elev: Elevation, stride: Int = 2, isCancelled: () -> Boolean = { false }): Result? {
        val n = g.n
        val cellKm2 = g.step * g.step / 1e6
        val on = s.nodes.filter { it.enabled }
        val count = IntArray(n * n); val best = FloatArray(n * n) { Float.NaN }
        val per = HashMap<String, FloatArray>()
        for (node in on) {
            if (isCancelled()) return null
            val fp = Propagation.fast(g, g.frame.x(node.lon), g.frame.y(node.lat), node.profile.toward(s.listener), stride,
                txGroundM = elev.at(node.lat, node.lon))
            per[node.id] = fp.margin
            for (c in 0 until n * n) {
                val v = fp.margin[c]
                if (v.isNaN()) continue
                if (best[c].isNaN() || v > best[c]) best[c] = v
                if (v >= 0f) count[c]++
            }
        }
        val stats = on.map { node ->
            val m = per[node.id]!!
            var area = 0; var unique = 0
            for (c in 0 until n * n) if (!m[c].isNaN() && m[c] >= 0f) { area++; if (count[c] == 1) unique++ }
            NodeStat(node, area * cellKm2, unique * cellKm2)
        }
        // Node-to-node links, same protocol only.
        val links = ArrayList<Link>()
        for (i in on.indices) for (j in i + 1 until on.size) {
            if (isCancelled()) return null
            val a = on[i]; val b = on[j]
            if (a.profile.protocol != b.profile.protocol) continue
            val l = RepeaterLinks.evaluate(a.lat, a.lon, a.profile.toward(b.profile, b.profile.antennaM), PlannerTarget(b.id, b.name, b.lat, b.lon, b.profile.antennaM),
                elev, detailed = false, stepM = 120.0, maxPoints = 200)
            if (l.marginDb.isNaN()) continue
            val fspl = PlannerMath.fsplDb(l.distanceM, a.profile.freqMhz)
            val two = a.profile.twoWayMarginDb(b.profile, fspl + l.excessLossDb)
            if (two >= 0) links += Link(a.id, b.id, two)
        }
        val groups = on.groupBy { it.profile.protocol ?: "unspecified" }.mapValues { (_, nodes) -> components(nodes.map { it.id }, links) }
        val proposed = on.filter { it.proposed }
        return Result(n, count, best, count.count { it >= 1 } * cellKm2, count.count { it >= 2 } * cellKm2, stats, links, groups,
            proposed.sumOf { it.profile.costUsd ?: 0.0 }, proposed.count { it.profile.costUsd == null })
    }

    private fun components(ids: List<String>, links: List<Link>): List<Set<String>> {
        val parent = ids.associateWith { it }.toMutableMap()
        fun find(x: String): String { var r = x; while (parent[r] != r) r = parent[r]!!; return r }
        for (l in links) if (l.a in parent && l.b in parent) parent[find(l.a)] = find(l.b)
        return ids.groupBy { find(it) }.values.map { it.toSet() }.sortedByDescending { it.size }
    }

    /** Covered area with and without one node, km² (how much a node adds, or what removing it loses). */
    fun withoutNode(g: AreaGrid, s: Scenario, id: String, elev: Elevation): Pair<Double, Double>? {
        val all = run(g, s, elev) ?: return null
        val less = run(g, s.copy(nodes = s.nodes.map { if (it.id == id) it.copy(enabled = false) else it }), elev) ?: return null
        return all.coveredKm2 to less.coveredKm2
    }

    const val META_KEY = "planner.scenarios"

    fun encode(list: List<Scenario>): String = buildJsonObject {
        put("v", 1)
        put("items", buildJsonArray {
            list.forEach { s -> add(buildJsonObject {
                put("id", s.id); put("name", s.name); put("listener", RadioProfiles.toJson(s.listener))
                put("nodes", buildJsonArray { s.nodes.forEach { nd -> add(buildJsonObject {
                    put("id", nd.id); put("name", nd.name); put("lat", nd.lat); put("lon", nd.lon); put("proposed", nd.proposed); put("enabled", nd.enabled)
                    put("profile", RadioProfiles.toJson(nd.profile))
                }) } })
            }) }
        })
    }.toString()

    fun decode(text: String?): List<Scenario> {
        if (text.isNullOrBlank()) return emptyList()
        val items = runCatching { Json.parseToJsonElement(text).jsonObject["items"] as? JsonArray }.getOrNull() ?: return emptyList()
        return items.mapNotNull { el -> runCatching {
            val o = el.jsonObject
            fun s(k: String, src: JsonObject = o) = (src[k] as JsonPrimitive).content
            val nodes = (o["nodes"] as JsonArray).mapNotNull { ne -> runCatching {
                val no = ne.jsonObject
                val p = RadioProfiles.fromJson(no["profile"]!!.jsonObject) ?: return@runCatching null
                Node(s("id", no), s("name", no), s("lat", no).toDouble(), s("lon", no).toDouble(), p, s("proposed", no).toBoolean(), s("enabled", no).toBoolean())
            }.getOrNull() }
            Scenario(s("id"), s("name"), nodes, (o["listener"] as? JsonObject)?.let { RadioProfiles.fromJson(it) } ?: RadioProfile.HANDHELD)
        }.getOrNull() }
    }
}
