package meshsurvey.core.topology

import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.probe.ProbeResult

/**
 * Network topology review (Field Edition "later experiments"): which radio links are known, kept apart by how they are known.
 *  - OBSERVED: your radio heard that node directly (a zero-hop reception, or a MeshCore packet whose last hop is named), or a
 *    repeater re-sent your own ping.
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
        /** Where it came from, in words: "receptions", "traceroute", "discovery", "trace", "ping echo", "relay byte". */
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

    fun build(obs: List<Observation>, probes: List<ProbeResult>, known: List<KnownNode>, sinceMs: Long = 0): Graph {
        val acc = LinkedHashMap<Triple<String, String, Kind>, Acc>()
        val yours = HashSet<String>()
        val mentioned = HashSet<String>()
        fun add(from: String, to: String, kind: Kind, ms: Long, snr: Double?, src: String, rssi: Int? = null) {
            if (from == to || ms < sinceMs) return
            mentioned += from; mentioned += to
            val a = acc.getOrPut(Triple(from, to, kind)) { Acc() }
            a.count++; a.first = minOf(a.first, ms); a.last = maxOf(a.last, ms); a.src += src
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
            Node(id, if (id.startsWith("radio:")) "Your radio" else k?.name, k?.lat, k?.lon, id in yours, k?.kind)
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
