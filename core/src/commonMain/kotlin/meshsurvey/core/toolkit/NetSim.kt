package meshsurvey.core.toolkit

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import meshsurvey.core.plan.RfCalc
import meshsurvey.core.predict.Itm
import meshsurvey.core.radio.LoraParams
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Field Edition network simulation: place made-up repeaters (and use real nodes you know the position of), and see which can
 * hear which, how far a message floods from one node within the hop limit, and what breaks when a node goes down. Every link is
 * a model (Longley-Rice over the terrain when the app has it saved, smooth ground otherwise, plus a loss for trees and
 * buildings), nothing is sent over the air, and nothing here is real until it is measured.
 */
object NetSim {
    const val VERSION = 1
    /** Pairs further apart than this are not worked out (no LoRa link at these powers gets close). */
    const val MAX_KM = 120.0

    enum class Role(val label: String, val relays: Boolean) {
        REPEATER("Repeater", true), CLIENT("Client (relays)", true), QUIET("Client (doesn't relay)", false)
    }

    data class Node(
        val id: Int, val name: String, val lat: Double, val lon: Double,
        /** Antenna height above the ground, metres. */
        val heightM: Double = 6.0, val txDbm: Double = 22.0, val gainDbi: Double = 3.0,
        val role: Role = Role.REPEATER,
        /** A node heard by your radios (its position came from the mesh), not one you placed. */
        val real: Boolean = false,
        /** Knocked out for the "what if it fails" test. */
        val down: Boolean = false,
    )

    enum class Clutter(val label: String, val lossDb: Double) {
        OPEN("Open ground", 0.0), RURAL("Fields and hedges", 6.0), TREES("Trees", 12.0), TOWN("Town", 18.0)
    }

    data class Settings(
        val mhz: Double = 915.0, val params: LoraParams = LoraParams(250.0, 11, 5), val cableDb: Double = 1.0,
        val clutter: Clutter = Clutter.RURAL,
        /** A link with at least this much to spare both ways counts as solid; below it (but above zero) it is weak. */
        val solidDb: Double = 10.0,
        /** How many times a message may be passed on (Meshtastic's hop limit; 3 by default). */
        val hopLimit: Int = 3,
    )

    enum class Quality { SOLID, WEAK, NONE }

    data class Link(val a: Int, val b: Int, val km: Double, val lossDb: Double, val marginAB: Double, val marginBA: Double, val terrain: Boolean) {
        val margin get() = min(marginAB, marginBA)
        fun quality(solidDb: Double) = when { margin >= solidDb -> Quality.SOLID; margin >= 0 -> Quality.WEAK; else -> Quality.NONE }
        /** Whether a message from [from] is heard by the other end. */
        fun heardFrom(from: Int) = if (from == a) marginAB >= 0 else marginBA >= 0
        fun other(id: Int) = if (id == a) b else a
    }

    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0088
        val p1 = lat1 * PI / 180; val p2 = lat2 * PI / 180
        val dp = p2 - p1; val dl = (lon2 - lon1) * PI / 180
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Ground heights along the path every ~[stepM] (at most 300 points), in the NTIA profile layout; null where unknown is 0. */
    private fun profile(a: Node, b: Node, km: Double, elev: ((Double, Double) -> Double?)?): Pair<DoubleArray, Boolean> {
        val n = ceil(km * 1000 / 90.0).toInt().coerceIn(2, 300)
        val pfl = DoubleArray(n + 3)
        pfl[0] = n.toDouble(); pfl[1] = km * 1000 / n
        var known = 0
        val lat1 = a.lat * PI / 180; val lon1 = a.lon * PI / 180; val lat2 = b.lat * PI / 180; val lon2 = b.lon * PI / 180
        val d = km / 6371.0088
        for (i in 0..n) {
            val f = i.toDouble() / n
            // great-circle interpolation
            val s = if (d < 1e-9) 0.0 else sin(d)
            val wa = if (s == 0.0) 1 - f else sin((1 - f) * d) / s; val wb = if (s == 0.0) f else sin(f * d) / s
            val x = wa * cos(lat1) * cos(lon1) + wb * cos(lat2) * cos(lon2)
            val y = wa * cos(lat1) * sin(lon1) + wb * cos(lat2) * sin(lon2)
            val z = wa * sin(lat1) + wb * sin(lat2)
            val la = atan2(z, sqrt(x * x + y * y)) * 180 / PI; val lo = atan2(y, x) * 180 / PI
            val e = elev?.invoke(la, lo)
            if (e != null) known++
            pfl[i + 2] = e ?: 0.0
        }
        return pfl to (elev != null && known >= (n + 1) * 9 / 10)
    }

    /** Basic loss of one path (median, as most planners show), Longley-Rice where it runs, free space otherwise. */
    fun pathLoss(a: Node, b: Node, s: Settings, elev: ((Double, Double) -> Double?)?): Triple<Double, Double, Boolean> {
        val km = distanceKm(a.lat, a.lon, b.lat, b.lon).coerceAtLeast(0.01)
        val (pfl, terrain) = profile(a, b, km, elev)
        val r = runCatching {
            Itm.p2pTls(a.heightM.coerceIn(0.5, 3000.0), b.heightM.coerceIn(0.5, 3000.0), pfl, 5, 301.0, s.mhz, Itm.POL_VERTICAL,
                15.0, 0.005, 12, 50.0, 50.0, 50.0)
        }.getOrNull()
        val loss = if (r != null && r.ok && r.lossDb.isFinite()) r.lossDb else RfCalc.fspl(km, s.mhz)
        return Triple(km, loss + s.clutter.lossDb, terrain)
    }

    fun margin(from: Node, to: Node, lossDb: Double, s: Settings): Double {
        val sens = RfCalc.sensitivityDbm(s.params.bandwidthKHz, s.params.spreadingFactor)
        return from.txDbm + from.gainDbi - s.cableDb - lossDb + to.gainDbi - s.cableDb - sens
    }

    /** Every pair within [MAX_KM]; a down node still has its links worked out (they're just not used). */
    fun links(nodes: List<Node>, s: Settings, elev: ((Double, Double) -> Double?)? = null): List<Link> {
        val out = ArrayList<Link>()
        for (i in nodes.indices) for (j in i + 1 until nodes.size) {
            val a = nodes[i]; val b = nodes[j]
            if (distanceKm(a.lat, a.lon, b.lat, b.lon) > MAX_KM) continue
            val (km, loss, terrain) = pathLoss(a, b, s, elev)
            out += Link(a.id, b.id, km, loss, margin(a, b, loss, s), margin(b, a, loss, s), terrain)
        }
        return out
    }

    /**
     * How a message from [source] spreads: node id to the number of radio hops it took (1 = heard directly). A node passes a
     * message on only if it relays, isn't down, and the message still has hops left ([Settings.hopLimit] rebroadcasts).
     */
    fun flood(nodes: List<Node>, links: List<Link>, source: Int, hopLimit: Int, without: Set<Int> = emptySet()): Map<Int, Int> {
        val byId = nodes.associateBy { it.id }
        fun up(id: Int) = byId[id]?.let { !it.down && it.id !in without } == true
        if (!up(source)) return emptyMap()
        val adj = HashMap<Int, MutableList<Link>>()
        links.forEach { l -> adj.getOrPut(l.a) { ArrayList() } += l; adj.getOrPut(l.b) { ArrayList() } += l }
        val hops = HashMap<Int, Int>(); hops[source] = 0
        var frontier = listOf(source)
        var h = 0
        while (frontier.isNotEmpty() && h <= hopLimit) {
            val next = ArrayList<Int>()
            for (id in frontier) {
                // the source always sends; others pass it on only if they relay
                if (id != source && byId[id]?.role?.relays != true) continue
                for (l in adj[id].orEmpty()) {
                    val o = l.other(id)
                    if (!up(o) || o in hops || !l.heardFrom(id)) continue
                    hops[o] = h + 1; next += o
                }
            }
            frontier = next; h++
        }
        hops.remove(source)
        return hops
    }

    /** Steps for the flood animation: the nodes first reached at each hop (index 0 = heard directly). */
    fun floodSteps(reach: Map<Int, Int>): List<List<Int>> {
        if (reach.isEmpty()) return emptyList()
        val maxH = reach.values.max()
        return (1..maxH).map { h -> reach.filterValues { it == h }.keys.sorted() }
    }

    data class Failure(val node: Int, val cutOff: List<Int>, val pairsLost: Int)

    data class Report(
        val links: List<Link>,
        val reach: Map<Int, Int>,
        /** Ordered pairs (a to b) of working nodes where a message from a reaches b, as a share of all such pairs. */
        val pairsPct: Int,
        /** Working nodes no other node hears. */
        val isolated: List<Int>,
        /** For each relaying node whose loss would cut someone off from [source], who; worst first. */
        val failures: List<Failure>,
        val terrainLinks: Int,
    )

    private fun pairCount(nodes: List<Node>, links: List<Link>, hopLimit: Int, without: Set<Int>): Pair<Int, Int> {
        val upIds = nodes.filter { !it.down && it.id !in without }.map { it.id }
        var ok = 0
        for (a in upIds) ok += flood(nodes, links, a, hopLimit, without).size
        return ok to upIds.size * (upIds.size - 1)
    }

    fun analyse(nodes: List<Node>, links: List<Link>, source: Int?, s: Settings): Report {
        val usable = links.filter { it.margin >= 0 || it.marginAB >= 0 || it.marginBA >= 0 }
        val reach = source?.let { flood(nodes, usable, it, s.hopLimit) } ?: emptyMap()
        val (ok, all) = pairCount(nodes, usable, s.hopLimit, emptySet())
        val upIds = nodes.filter { !it.down }.map { it.id }.toSet()
        val isolated = upIds.filter { id ->
            usable.none { l -> (l.a == id && l.b in upIds && l.marginBA >= 0) || (l.b == id && l.a in upIds && l.marginAB >= 0) }
        }
        val failures = if (source == null) emptyList() else nodes.filter { !it.down && it.role.relays && it.id != source }.mapNotNull { n ->
            val after = flood(nodes, usable, source, s.hopLimit, setOf(n.id))
            val cut = reach.keys.filter { it != n.id && it !in after }
            if (cut.isEmpty()) null else {
                val (ok2, _) = pairCount(nodes, usable, s.hopLimit, setOf(n.id))
                // pairs that involved n itself go too; count only the others
                val withN = (flood(nodes, usable, n.id, s.hopLimit).size + upIds.count { it != n.id && n.id in flood(nodes, usable, it, s.hopLimit) })
                Failure(n.id, cut.sorted(), (ok - withN - ok2).coerceAtLeast(0))
            }
        }.sortedWith(compareByDescending<Failure> { it.cutOff.size }.thenByDescending { it.pairsLost })
        return Report(links, reach, if (all == 0) 0 else ok * 100 / all, isolated.sorted(), failures, links.count { it.terrain })
    }

    fun nextId(list: List<Node>) = (list.maxOfOrNull { it.id } ?: 0) + 1

    /** Placed nodes only (real ones come from the mesh each time). */
    fun encode(placed: List<Node>): String = buildJsonObject {
        put("v", VERSION)
        put("items", buildJsonArray {
            placed.filter { !it.real }.forEach { n ->
                add(buildJsonObject {
                    put("id", n.id); put("name", n.name); put("lat", n.lat); put("lon", n.lon); put("h", n.heightM)
                    put("tx", n.txDbm); put("g", n.gainDbi); put("role", n.role.name); put("down", n.down)
                })
            }
        })
    }.toString()

    fun decode(text: String?): List<Node> {
        if (text.isNullOrBlank()) return emptyList()
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return emptyList()
        return ((root["items"] as? JsonArray) ?: return emptyList()).mapNotNull { el ->
            runCatching {
                val o = el.jsonObject
                fun p(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
                val lat = p("lat")!!.toDouble(); val lon = p("lon")!!.toDouble()
                require(lat in -90.0..90.0 && lon in -180.0..180.0)
                Node(p("id")!!.toInt(), p("name").orEmpty().ifBlank { "Repeater" }, lat, lon,
                    p("h")?.toDoubleOrNull()?.coerceIn(0.5, 300.0) ?: 6.0, p("tx")?.toDoubleOrNull()?.coerceIn(0.0, 36.0) ?: 22.0,
                    p("g")?.toDoubleOrNull()?.coerceIn(-10.0, 20.0) ?: 3.0, Role.entries.firstOrNull { it.name == p("role") } ?: Role.REPEATER,
                    real = false, down = p("down") == "true")
            }.getOrNull()
        }
    }

    /** A made-up network around [lat], [lon] for the demo and screenshots: a ridge repeater, valley relays and a few clients. */
    fun demo(lat: Double, lon: Double): List<Node> {
        fun at(dLatKm: Double, dLonKm: Double) = lat + dLatKm / 110.57 to lon + dLonKm / (111.32 * cos(lat * PI / 180))
        val spec = listOf(
            Triple("Ridge repeater", at(1.2, -0.6), Role.REPEATER) to 18.0,
            Triple("Valley relay", at(-2.6, 3.4), Role.REPEATER) to 8.0,
            Triple("Mine road relay", at(4.1, 4.6), Role.REPEATER) to 6.0,
            Triple("Base camp", at(-0.4, -3.8), Role.CLIENT) to 3.0,
            Triple("Truck", at(-5.2, 1.1), Role.QUIET) to 1.8,
            Triple("Shaft 2 handheld", at(6.4, 7.9), Role.QUIET) to 1.5,
            Triple("East gate", at(-1.9, 8.6), Role.CLIENT) to 4.0,
            Triple("Far trailhead", at(10.5, -2.0), Role.QUIET) to 1.5,
        )
        return spec.mapIndexed { i, (t, h) -> Node(i + 1, t.first, t.second.first, t.second.second, h, if (t.third == Role.QUIET) 20.0 else 22.0,
            if (t.third == Role.REPEATER) 5.0 else 2.0, t.third) }
    }
}
