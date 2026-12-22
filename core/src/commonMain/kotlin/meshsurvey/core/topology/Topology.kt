package meshsurvey.core.topology

import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.probe.ProbeResult

/**
 * Network topology review (Field Edition "later experiments"): which radio links are known, kept apart by how they are known.
 *  - OBSERVED: your radio heard that node directly (a zero-hop reception, or a MeshCore packet whose last hop is named), or a
 *    repeater re-sent your own ping, or the Meshtastic radio's own node list says it last heard the node with no hops (source
 *    "node list": one entry with the radio's last SNR and time, never counted as packets).
 *  - REPORTED: another radio said so: a Meshtastic traceroute's hops, or a MeshCore repeater answering discovery or a trace with
 *    the signal it got from you.
 *  - INFERRED: a Meshtastic relayed packet names only the last byte of its relay; when exactly one known node ends in that byte,
 *    the link is a guess and shown as one. Bytes that fit no node or several are counted, not drawn.
 * Links have a direction (who was heard by whom) and first/last times. Only headers and probe results are used: message text is
 * never read. Known hops only: nothing is filled in between nodes that were not seen together.
 */
object Topology {
    enum class Kind { OBSERVED, REPORTED, INFERRED }

    data class Node(val id: String, val name: String?, val lat: Double?, val lon: Double?, val isYours: Boolean, val kind: String? = null) {
        val label: String get() = name ?: id.substringAfter(':')
    }

    data class Link(
        val from: String, val to: String, val kind: Kind,
        val count: Int, val firstMs: Long, val lastMs: Long,
        /** Best SNR measured at [to] for this direction, when known. */
        val bestSnr: Double?,
        /** Where it came from, in words: "receptions", "traceroute", "discovery", "trace", "ping echo", "relay byte", "node list", "hop count" (Fill the map guesses), "neighbour report", "contact path". */
        val sources: Set<String>,
        /** Strongest RSSI your radio measured on a direct reception for this direction (dBm), when known. */
        val bestRssi: Int? = null,
    )

    data class Graph(
        val nodes: List<Node>, val links: List<Link>, val unresolvedRelays: Int, val ambiguousRelays: Int,
        /** Traceroutes left out because their hops weren't all numbered once each, so the order wasn't certain. */
        val unorderedTraces: Int = 0,
        /** Traceroute hops that couldn't be named; the chain is broken there instead of bridged. */
        val brokenTraceHops: Int = 0,
    ) {
        fun node(id: String) = nodes.firstOrNull { it.id == id }
        /** Hops from your radio over any kind of link, either direction; null where not connected. */
        fun hops(): Map<String, Int> {
            val adj = HashMap<String, MutableSet<String>>()
            links.forEach { adj.getOrPut(it.from) { mutableSetOf() } += it.to; adj.getOrPut(it.to) { mutableSetOf() } += it.from }
            val out = HashMap<String, Int>()
            val q = ArrayDeque<String>()
            nodes.filter { it.isYours }.forEach { out[it.id] = 0; q += it.id }
            while (q.isNotEmpty()) { val n = q.removeFirst(); adj[n]?.forEach { m -> if (m !in out) { out[m] = out[n]!! + 1; q += m } } }
            return out
        }
    }

    fun mt(num: Long) = "mt:!" + num.toString(16).padStart(8, '0')
    private fun yourRadio(protocol: String, num: Long?) = if (num != null && protocol == "meshtastic") mt(num) else "radio:$protocol"

    private class Acc(var count: Int = 0, var first: Long = Long.MAX_VALUE, var last: Long = 0, var snr: Double? = null, var rssi: Int? = null, val src: MutableSet<String> = mutableSetOf())

    /**
     * A node the connected Meshtastic radio's node list says it last heard directly (hops away 0), with the SNR and time the radio
     * gave. Lets the web show the radio's direct neighbours as soon as it connects, before anything is recorded or traced.
     */
    data class Direct(
        val receiverNode: Long, val heardId: String, val lastMs: Long, val snr: Double?,
        val name: String?, val lat: Double?, val lon: Double?, val kind: String?,
        /** Hops away as the radio's node list gives it; 0 means heard directly. */
        val hops: Int = 0,
    )

    /** A guessed link from hop counts: [from] is [hops] hops away, so it's drawn through [to], one hop closer. Never measured. */
    data class HopGuess(val receiverNode: Long, val from: String, val to: String, val hops: Int, val lastMs: Long)

    /**
     * The direct neighbours in a Meshtastic node list ([nodes] as the radio sent them; [myNum] is that radio). Only nodes heard
     * with no hops, not over MQTT, with a last-heard time inside [sinceMs]..[nowMs] (a radio clock up to 5 minutes ahead is
     * read as now). Reads the list only: nothing is sent.
     */
    fun directFrom(nodes: Collection<meshsurvey.core.proto.NodeRecord>, myNum: Long, sinceMs: Long, nowMs: Long): List<Direct> =
        listedFrom(nodes, myNum, sinceMs, nowMs).filter { it.hops == 0 }

    /**
     * Every node in a Meshtastic node list with a known hop count up to [maxHops], heard inside the window and not over MQTT, as
     * [directFrom] reads them. Hop counts above 0 only feed the Fill the map guesses. Reads the list only: nothing is sent.
     */
    fun listedFrom(nodes: Collection<meshsurvey.core.proto.NodeRecord>, myNum: Long, sinceMs: Long, nowMs: Long, maxHops: Int = 7): List<Direct> =
        nodes.mapNotNull { n ->
            val hops = n.hopsAway ?: return@mapNotNull null
            if (n.num == myNum || n.num !in 1..0xfffffffeL || hops !in 0..maxHops || n.viaMqtt) return@mapNotNull null
            val heardMs = n.lastHeard?.takeIf { it > 0 }?.times(1000) ?: return@mapNotNull null
            if (heardMs < sinceMs || heardMs > nowMs + 300_000) return@mapNotNull null
            val fix = n.lat != null && n.lon != null && meshsurvey.core.util.Geo.validLatLon(n.lat, n.lon)
            Direct(myNum, mt(n.num), minOf(heardMs, nowMs), n.snr?.toDouble()?.takeIf { it.isFinite() }, n.longName ?: n.shortName,
                if (fix) n.lat else null, if (fix) n.lon else null, n.role?.let { meshsurvey.core.proto.MeshEnums.role(it) }, hops)
        }

    private val RELAY_ROLES = setOf("ROUTER", "ROUTER_LATE", "REPEATER", "ROUTER_CLIENT")

    /**
     * How a guessed link picks the node one hop closer. BEST: a relaying role, then the nearest by shared position, then the
     * strongest signal. DISTANCE, SIGNAL and ROLE put that one first. RANDOM picks by a stable shuffle of the IDs with a seed, so
     * the picture stays put until the seed changes. Every rule falls back to the lowest ID, so the result never wobbles.
     */
    enum class GuessRule { BEST, DISTANCE, SIGNAL, ROLE, RANDOM }

    /** A stable 32-bit mix of a seed and two IDs (the same on every platform). */
    private fun shuffle(seed: Int, a: String, b: String): Int {
        var h = seed * -0x61c88647 + a.hashCode()
        h = h * 31 + b.hashCode()
        h = h xor (h ushr 16); h *= -0x7a143595; h = h xor (h ushr 13); h *= -0x3d4d51cb; h = h xor (h ushr 16)
        return h
    }

    /**
     * Fill the map: for each node the list puts [Direct.hops] hops away (1 or more), a guessed link to one node a hop closer, so
     * the web shows roughly how far out everything is. The hop count is real; the node it goes through is not known, so this
     * picks a relaying role first, then the nearest by shared position, then the strongest signal, then the lowest ID. A node
     * with nobody listed a hop closer is linked to the nearest closer level, or to your radio. Guesses only, never measured.
     */
    fun hopGuesses(listed: List<Direct>, maxHops: Int = 7, rule: GuessRule = GuessRule.BEST, seed: Int = 0): List<HopGuess> =
        listed.groupBy { it.receiverNode }.flatMap { (radio, all) ->
        val rows = all.distinctBy { it.heardId.lowercase() }
        val me = yourRadio("meshtastic", radio)
        val byHop = rows.groupBy { it.hops }
        fun far(a: Direct, b: Direct): Double =
            if (a.lat != null && a.lon != null && b.lat != null && b.lon != null) meshsurvey.core.util.Geo.distanceM(a.lat, a.lon, b.lat, b.lon)
            else Double.MAX_VALUE
        rows.filter { it.hops in 1..maxHops }.sortedWith(compareBy<Direct>({ it.hops }, { it.heardId })).map { n ->
            val closer = (n.hops - 1 downTo 0).firstNotNullOfOrNull { h -> byHop[h]?.takeIf { it.isNotEmpty() } }
            val role: (Direct) -> Comparable<*> = { if (it.kind in RELAY_ROLES) 0 else 1 }
            val dist: (Direct) -> Comparable<*> = { far(n, it) }
            val signal: (Direct) -> Comparable<*> = { -(it.snr ?: -99.0) }
            val id: (Direct) -> Comparable<*> = { it.heardId }
            val order: Array<(Direct) -> Comparable<*>?> = when (rule) {
                GuessRule.BEST -> arrayOf(role, dist, signal, id)
                GuessRule.DISTANCE -> arrayOf(dist, role, signal, id)
                GuessRule.SIGNAL -> arrayOf(signal, role, dist, id)
                GuessRule.ROLE -> arrayOf(role, signal, dist, id)
                GuessRule.RANDOM -> arrayOf({ c: Direct -> shuffle(seed, n.heardId.lowercase(), c.heardId.lowercase()) }, id)
            }
            val via = closer?.minWithOrNull(compareBy(*order))
            HopGuess(radio, n.heardId.lowercase(), via?.heardId?.lowercase() ?: me, n.hops, n.lastMs)
        }
    }

    /**
     * [direct] is the connected radios' node lists: entries heard directly (hops 0) become observed "node list" links; entries
     * further out only name and place nodes, unless [fill] is on, when [hopGuesses] adds them as INFERRED "hop count" links.
     */
    fun build(obs: List<Observation>, probes: List<ProbeResult>, known: List<KnownNode>, sinceMs: Long = 0, direct: List<Direct> = emptyList(),
              fill: Boolean = false, maxGuessHops: Int = 7, rule: GuessRule = GuessRule.BEST, seed: Int = 0,
              neighbourReports: List<NeighbourReports.Report> = emptyList(), contactPaths: List<ContactPaths.Path> = emptyList()): Graph {
        val acc = LinkedHashMap<Triple<String, String, Kind>, Acc>()
        val yours = HashSet<String>()
        val mentioned = HashSet<String>()
        fun add(from: String, to: String, kind: Kind, ms: Long, snr: Double?, src: String, rssi: Int? = null) {
            if (from == to || ms < sinceMs) return
            mentioned += from; mentioned += to
            val a = acc.getOrPut(Triple(from, to, kind)) { Acc() }
            if (src != "node list" && src != "hop count") a.count++   // a node-list entry is not an event: it adds the link, never to its count
            a.first = minOf(a.first, ms); a.last = maxOf(a.last, ms); a.src += src
            if (snr != null && snr > -40 && (a.snr == null || snr > a.snr!!)) a.snr = snr
            if (rssi != null && rssi in -150..0 && (a.rssi == null || rssi > a.rssi!!)) a.rssi = rssi
        }
        // Known Meshtastic nodes by last byte, to resolve relay bytes; MeshCore keys by prefix.
        val mtKnown = known.filter { it.protocol == "meshtastic" }.mapNotNull { k -> k.nodeId.removePrefix("!").toLongOrNull(16)?.let { it to k } }
        val mcKnown = known.filter { it.protocol == "meshcore" }
        fun mcId(prefix: String): String {
            val hits = mcKnown.filter { it.nodeId.lowercase().startsWith(prefix.lowercase()) }
            return "mc:" + (if (hits.size == 1) hits[0].nodeId.lowercase().take(12) else prefix.lowercase())
        }
        var unresolved = 0; var ambiguous = 0; var unorderedTraces = 0; var brokenTraceHops = 0

        for (o in obs) {
            if (o.rxMs < sinceMs) continue
            val me = yourRadio(o.protocol, o.receiverNode).also { yours += it }
            val h = o.heardId ?: continue
            when {
                h.startsWith("mt:!") -> add(h.lowercase(), me, Kind.OBSERVED, o.rxMs, o.snr, "receptions", o.rssi)
                h.startsWith("mc:") -> add(mcId(h.removePrefix("mc:")), me, Kind.OBSERVED, o.rxMs, o.snr, "receptions", o.rssi)
                h.startsWith("mt:~") -> {
                    val b = h.removePrefix("mt:~").toIntOrNull(16) ?: h.removePrefix("mt:~").toIntOrNull()
                    val cands = if (b == null) emptyList() else mtKnown.filter { (n, _) -> (n and 0xff).toInt() == b && mt(n) != me && n != o.fromNode }
                    when (cands.size) {
                        1 -> add(mt(cands[0].first), me, Kind.INFERRED, o.rxMs, o.snr, "relay byte")
                        0 -> unresolved++
                        else -> ambiguous++
                    }
                }
            }
        }

        for (d in direct) {
            val me = yourRadio("meshtastic", d.receiverNode).also { yours += it }
            if (d.hops == 0) add(d.heardId.lowercase(), me, Kind.OBSERVED, d.lastMs, d.snr, "node list")
        }
        if (fill) for (g in hopGuesses(direct, maxGuessHops, rule, seed)) add(g.from, g.to, Kind.INFERRED, g.lastMs, null, "hop count")
        val listed = direct.associateBy { it.heardId.lowercase() }

        // What other radios say they hear. Reported, not measured by you: each is drawn as the reporting node's claim.
        for (r in neighbourReports) for (n in r.neighbours) add(mt(n.node), mt(r.reporter), Kind.REPORTED, r.ms, n.snr, "neighbour report")
        // Routes your MeshCore radio learned, nearest repeater first. A hop that can't be named for certain gets an id that is never
        // drawn, so the chain breaks there instead of joining two radios across the gap.
        for (p in contactPaths) {
            val me = yourRadio("meshcore", null).also { yours += it }
            val chain = listOf(me) + p.hops.map { mcId(it) } + mcId(p.contact.take(12))
            chain.zipWithNext().forEach { (a, b) -> add(a, b, Kind.REPORTED, p.ms, null, "contact path") }
        }

        for (p in probes) {
            if (p.outcome != ProbeOutcome.HEARD || p.sentMs < sinceMs) continue
            val protocol = p.kind.protocol.name.lowercase()
            val me = yourRadio(protocol, p.radioNode).also { yours += it }
            fun id(s: String) = when {
                s.startsWith("mt:!") -> s.lowercase()
                s.startsWith("mc:") -> mcId(s.removePrefix("mc:"))
                else -> null
            }
            when (p.kind) {
                ProbeKind.MT_TRACEROUTE -> {
                    // Hops in order away from you; each step's SNR was measured by the next node and reported back.
                    // Split into hops only when the order is certain: every hop numbered, each number once. A hop that is
                    // missing or can't be named breaks the chain, so two radios are never joined across a gap.
                    val heard = p.heard
                    val numbered = heard.all { it.hops != null } && heard.map { it.hops }.toSet().size == heard.size
                    if (!numbered) { unorderedTraces++; continue }
                    var prev: String? = me
                    var expected = 1
                    for (h in heard.sortedBy { it.hops }) {
                        val cur = id(h.id)
                        if (h.hops != expected) prev = null
                        if (prev != null && cur != null) add(prev, cur, Kind.REPORTED, p.sentMs, h.snr, "traceroute")
                        if (cur == null) brokenTraceHops++
                        prev = cur; expected = h.hops!! + 1
                    }
                }
                ProbeKind.MC_DISCOVER, ProbeKind.MC_TRACE -> p.heard.forEach { hd ->
                    val r = id(hd.id) ?: return@forEach
                    val src = if (p.kind == ProbeKind.MC_DISCOVER) "discovery" else "trace"
                    add(r, me, Kind.OBSERVED, p.sentMs, hd.snr, src)                   // you heard its answer
                    if (hd.remoteSnr != null || p.kind == ProbeKind.MC_TRACE) add(me, r, Kind.REPORTED, p.sentMs, hd.remoteSnr, src)   // it says it heard you
                }
                ProbeKind.MC_PING -> p.heard.forEach { hd ->
                    val r = id(hd.id) ?: return@forEach
                    add(me, r, Kind.OBSERVED, p.sentMs, null, "ping echo")             // it re-sent your ping, so it heard you
                    add(r, me, Kind.OBSERVED, p.sentMs, hd.snr, "ping echo")           // and you heard it
                }
                ProbeKind.MT_CHANNEL -> {}   // the firmware doesn't say which neighbour repeated it
            }
        }

        val nodes = (mentioned + yours).map { id ->
            val k = when {
                id.startsWith("mt:!") -> mtKnown.firstOrNull { mt(it.first) == id }?.second
                id.startsWith("mc:") -> mcKnown.firstOrNull { it.nodeId.lowercase().startsWith(id.removePrefix("mc:")) }
                else -> null
            }
            val d = listed[id]
            Node(id, if (id.startsWith("radio:")) "Your radio" else k?.name ?: d?.name, k?.lat ?: d?.lat, k?.lon ?: d?.lon, id in yours,
                k?.kind ?: d?.kind)
        }.sortedWith(compareByDescending<Node> { it.isYours }.thenBy { it.label.lowercase() })
        val links = acc.map { (k, a) -> Link(k.first, k.second, k.third, a.count, a.first, a.last, a.snr, a.src.toSet(), a.rssi) }
            .sortedByDescending { it.lastMs }
        return Graph(nodes, links, unresolved, ambiguous, unorderedTraces, brokenTraceHops)
    }

    /** Made-up network for the demo: your radio, two routers, a repeater chain and a guessed relay. Times end at [nowMs]. */
    fun demo(nowMs: Long): Graph {
        val me = "mt:!0d0000aa"
        val n = listOf(
            Node(me, "Your radio", null, null, true),
            Node("mt:!0d000003", "Water Tower", null, null, false, "ROUTER"),
            Node("mt:!0d000002", "Ridge North", null, null, false, "ROUTER_LATE"),
            Node("mt:!0d000005", "Valley Relay", null, null, false, "ROUTER_LATE"),
            Node("mt:!0d000011", "Pat's handheld", null, null, false, "CLIENT"),
            Node("mt:!0d000012", "Truck", null, null, false, "CLIENT"),
            Node("mt:!0d000013", "Cabin base", null, null, false, "CLIENT"),
        )
        val m = 60_000L
        val l = listOf(
            Link("mt:!0d000003", me, Kind.OBSERVED, 214, nowMs - 600 * m, nowMs - 2 * m, 6.5, setOf("receptions")),
            Link(me, "mt:!0d000003", Kind.REPORTED, 3, nowMs - 300 * m, nowMs - 20 * m, 4.0, setOf("traceroute")),
            Link("mt:!0d000003", "mt:!0d000002", Kind.REPORTED, 3, nowMs - 300 * m, nowMs - 20 * m, -8.25, setOf("traceroute")),
            Link("mt:!0d000002", "mt:!0d000013", Kind.REPORTED, 2, nowMs - 280 * m, nowMs - 20 * m, -2.0, setOf("traceroute")),
            Link("mt:!0d000011", me, Kind.OBSERVED, 37, nowMs - 90 * m, nowMs - 6 * m, 9.75, setOf("receptions")),
            Link("mt:!0d000005", me, Kind.INFERRED, 12, nowMs - 200 * m, nowMs - 15 * m, -4.5, setOf("relay byte")),
            Link("mt:!0d000003", "mt:!0d000005", Kind.REPORTED, 1, nowMs - 400 * m, nowMs - 400 * m, -11.0, setOf("traceroute")),
            Link("mt:!0d000012", me, Kind.OBSERVED, 5, nowMs - 30 * m, nowMs - 25 * m, -6.0, setOf("receptions")),
        )
        return Graph(n, l, unresolvedRelays = 9, ambiguousRelays = 2)
    }
}
