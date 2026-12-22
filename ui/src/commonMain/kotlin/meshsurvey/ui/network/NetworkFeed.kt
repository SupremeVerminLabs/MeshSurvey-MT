package meshsurvey.ui.network

import meshsurvey.core.model.Source
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.store.SqlStore
import meshsurvey.core.topology.ContactPaths
import meshsurvey.core.topology.NeighbourReports
import meshsurvey.core.topology.Topology

/**
 * One local radio and protocol: the scope a live Network graph is built in. Two radios are never blended, and two MeshCore
 * radios (both "radio:meshcore" inside Topology) stay apart because each is loaded on its own.
 */
data class Receiver(val protocol: String, val node: Long?, val name: String, val lastMs: Long) {
    val key: String get() = "$protocol:${node?.toString(16) ?: "-"}"
}

/** A node the search can find, drawn or not (the canvas shows at most 150). */
data class Findable(val id: String, val name: String, val shortId: String, val drawn: Boolean, val hasFix: Boolean)

sealed class LiveGraph {
    abstract val receiver: Receiver?

    data class Ready(
        override val receiver: Receiver,
        val network: Network,
        /** Every valid node in the window, for search; more than [network] holds when over the 150 cap. */
        val all: List<Findable>,
        val omitted: Int,
        /** Guessed relay links in the window: kept in My radio, never drawn here. */
        val guessed: Int,
        /** Links left out because an end couldn't be named for certain (short MeshCore prefixes, broadcast, unknown). */
        val unnamed: Int,
        val plane: MapPlane?,
        val heights: HeightScale?,
        /** Signal values that this data can't give, for the explanation under the inspector. */
        val batteryKnown: Boolean,
        val stamp: String,
    ) : LiveGraph()

    data class Empty(override val receiver: Receiver?, val reason: String, val stamp: String) : LiveGraph()
}

/**
 * Reads this device's own recorded packet headers and probe answers and turns one receiver's window of them into a [Network].
 * Listening only: it reads the database and never sends, asks the radio, or uploads anything. Call off the UI thread.
 */
object NetworkFeed {
    fun windowLabel(seconds: Long) = when {
        seconds >= 86400 -> "${seconds / 86400 * 24} hours"
        seconds >= 3600 -> if (seconds == 3600L) "1 hour" else "${seconds / 3600} hours"
        else -> "${seconds / 60} minutes"
    }

    /**
     * The radios this device recorded something with in the window, newest first, plus [connected] Meshtastic radios (node
     * number to the newest time in their node list) so a radio that just connected shows its direct neighbours at once.
     */
    fun receivers(store: SqlStore, sinceMs: Long, nowMs: Long, connected: Map<Long, Long> = emptyMap()): List<Receiver> {
        val seen = LinkedHashMap<Pair<String, Long?>, Long>()
        for (o in store.observations(ObsFilter(fromMs = sinceMs, toMs = nowMs, sources = setOf(Source.LOCAL_RF), limit = 20_000, newestFirst = true))) {
            val k = o.protocol to o.receiverNode
            seen[k] = maxOf(seen[k] ?: 0L, o.rxMs)
        }
        for (p in store.probes(sinceMs = sinceMs, untilMs = nowMs)) {
            val k = p.kind.protocol.tag to p.radioNode
            seen[k] = maxOf(seen[k] ?: 0L, p.sentMs)
        }
        for ((num, last) in connected) {
            val k = "meshtastic" to num
            seen[k] = maxOf(seen[k] ?: 0L, last)
        }
        val names = store.knownNodes("meshtastic").associate { it.nodeId.lowercase() to it.name }
        return seen.entries.sortedByDescending { it.value }.map { (k, last) ->
            val (protocol, node) = k
            val name = when {
                protocol == "meshtastic" && node != null -> names["!" + node.toString(16).padStart(8, '0')] ?: Topology.mt(node).removePrefix("mt:")
                protocol == "meshcore" -> "MeshCore radio" + (node?.let { " " + it.toString(16) } ?: "")
                else -> "$protocol radio"
            }
            Receiver(protocol, node, name, last)
        }
    }

    /** Ends that can be drawn: full node numbers or keys, or this receiver itself. Short or unknown IDs never become links. */
    fun validIdentity(id: String, protocol: String): Boolean = when {
        id == "radio:$protocol" -> true
        protocol == "meshtastic" -> MT.matches(id) && id != "mt:!ffffffff"
        protocol == "meshcore" -> MC.matches(id)
        else -> false
    }
    private val MT = Regex("mt:![0-9a-f]{8}")
    private val MC = Regex("mc:[0-9a-f]{12,64}")

    /** A short form for the inspector and search, e.g. "!0d000003" or "a1b2c3d4e5f6". */
    fun shortId(id: String) = if (id.startsWith("radio:")) "this radio" else id.substringAfter(':')

    private fun records(store: SqlStore, r: Receiver, sinceMs: Long, nowMs: Long) =
        store.observations(ObsFilter(fromMs = sinceMs, toMs = nowMs, receiverNode = r.node, protocol = r.protocol, sources = setOf(Source.LOCAL_RF)))
            .filter { it.receiverNode == r.node && it.protocol == r.protocol && it.source == Source.LOCAL_RF }

    /** Packet replay: this receiver's Meshtastic traceroutes in the window that came back, newest first (at most [max]). */
    fun replays(store: SqlStore, r: Receiver, sinceMs: Long, nowMs: Long, max: Int = 8): List<meshsurvey.core.topology.TraceReplay.Replay> {
        if (r.protocol == "meshcore") {
            // Packet journey: the routes this MeshCore radio keeps for its contacts, newest first. "radio:meshcore" is its id in the graph.
            val known = store.knownNodes("meshcore")
            return ContactPaths.load(store::getMeta).filter { it.ms in sinceMs..nowMs && it.hops.isNotEmpty() }.sortedByDescending { it.ms }
                .take(max).map { meshsurvey.core.topology.TraceReplay.ofContactPath(it, "radio:meshcore", known) }
        }
        if (r.protocol != "meshtastic" || r.node == null) return emptyList()
        val me = Topology.mt(r.node)
        return probesOf(store, r, sinceMs, nowMs).sortedByDescending { it.sentMs }.mapNotNull { meshsurvey.core.topology.TraceReplay.of(it, me) }.take(max)
    }

    private fun probesOf(store: SqlStore, r: Receiver, sinceMs: Long, nowMs: Long) =
        store.probes(sinceMs = sinceMs, untilMs = nowMs).filter { it.radioNode == r.node && it.kind.protocol.tag == r.protocol }

    /**
     * Direct neighbours from the node lists of the connected, real (not simulated) Meshtastic radios in [engines]. Reads what
     * each radio already sent on connect; nothing is asked of the radio. Safe to call off the UI thread.
     */
    fun direct(engines: List<meshsurvey.core.engine.SurveyEngine>, sinceMs: Long, nowMs: Long): List<Topology.Direct> = engines.flatMap { e ->
        val st = e.radioStatus.value
        val me = st.info.myNodeNum
        if (st.state != meshsurvey.core.radio.RadioState.READY || st.info.protocol != meshsurvey.core.radio.MeshProtocol.MESHTASTIC ||
            me == null || e.source() != Source.LOCAL_RF) emptyList()
        else Topology.directFrom(e.nodes.value.values, me, sinceMs, nowMs)
    }

    /** [direct] plus the farther nodes of the same node lists (with their hop counts), for Fill the map. Reads only. */
    fun listed(engines: List<meshsurvey.core.engine.SurveyEngine>, sinceMs: Long, nowMs: Long): List<Topology.Direct> = engines.flatMap { e ->
        val st = e.radioStatus.value
        val me = st.info.myNodeNum
        if (st.state != meshsurvey.core.radio.RadioState.READY || st.info.protocol != meshsurvey.core.radio.MeshProtocol.MESHTASTIC ||
            me == null || e.source() != Source.LOCAL_RF) emptyList()
        else Topology.listedFrom(e.nodes.value.values, me, sinceMs, nowMs)
    }

    /** Newest node-list time per connected radio, for [receivers]. */
    fun connected(direct: List<Topology.Direct>): Map<Long, Long> =
        direct.groupBy { it.receiverNode }.mapValues { (_, v) -> v.maxOf { it.lastMs } }

    /** Changes when the node list's direct neighbours, their SNR or last-heard times change. */
    fun directStamp(direct: List<Topology.Direct>) = "${direct.size}:${direct.maxOfOrNull { it.lastMs } ?: 0}:" +
        direct.sumOf { (it.heardId.hashCode() + (it.snr ?: 0.0).hashCode() + it.hops) * 31 + it.lastMs.hashCode() }

    /** Changes whenever something new is recorded for this receiver in the window; cheap enough to poll every few seconds. */
    fun stamp(store: SqlStore, r: Receiver, sinceMs: Long, nowMs: Long): String {
        val f = ObsFilter(fromMs = sinceMs, toMs = nowMs, receiverNode = r.node, protocol = r.protocol, sources = setOf(Source.LOCAL_RF))
        val newest = store.observations(f.copy(limit = 1, newestFirst = true)).firstOrNull()?.rxMs ?: 0
        val probes = probesOf(store, r, sinceMs, nowMs)
        return "${store.countObservations(f)}:$newest:${probes.size}:${probes.maxOfOrNull { it.sentMs } ?: 0}"
    }

    /**
     * Builds the graph for [r] from records inside the last [windowS] seconds only, so counts, best SNR and ages all belong to
     * the window. [filter] is applied per evidence source before the pair is summarised, so "Neighbors" shows only what was
     * heard first-hand and "Traceroutes" only what traceroutes reported; Both needs each source inside the window.
     * [elevation] gives ground height in metres where cached terrain covers it, or null.
     */
    fun load(
        store: SqlStore, r: Receiver, nowMs: Long, windowS: Long, filter: Evidence, cache: LayoutCache,
        selected: String?, elevation: ((Double, Double) -> Double?)?, direct: List<Topology.Direct> = emptyList(),
        fill: Boolean = false, maxGuessHops: Int = 7, rule: Topology.GuessRule = Topology.GuessRule.BEST, seed: Int = 0,
    ): LiveGraph {
        val since = nowMs - windowS * 1000
        val listed = direct.filter { r.protocol == "meshtastic" && it.receiverNode == r.node && it.lastMs in since..nowMs }
        val reports = if (r.protocol == "meshtastic") NeighbourReports.load(store::getMeta).filter { it.ms in since..nowMs && it.neighbours.isNotEmpty() } else emptyList()
        val paths = if (r.protocol == "meshcore") ContactPaths.load(store::getMeta).filter { it.ms in since..nowMs } else emptyList()
        val stamp = stamp(store, r, since, nowMs) + ":" + directStamp(listed) +
            ":${reports.size}:${reports.maxOfOrNull { it.ms } ?: 0}:${paths.size}:${paths.maxOfOrNull { it.ms } ?: 0}"
        val obs = records(store, r, since, nowMs)
        val probes = probesOf(store, r, since, nowMs)
        val window = windowLabel(windowS)
        if (obs.isEmpty() && probes.isEmpty() && reports.isEmpty() && paths.isEmpty() && listed.none { it.hops == 0 || fill })
            return LiveGraph.Empty(r, "${r.name} recorded nothing in the last $window. The web fills in as your radio hears other radios. Nothing is sent.", stamp)
        val graph = Topology.build(obs, probes, store.knownNodes(r.protocol), since, listed, fill, maxGuessHops, rule, seed, reports, paths)
        return fromGraph(graph, r, nowMs, windowS, filter, cache, selected, elevation, stamp, fill)
    }

    /** The part of [load] after reading the database; also used by tests with a hand-made graph. */
    fun fromGraph(
        graph: Topology.Graph, r: Receiver, nowMs: Long, windowS: Long, filter: Evidence, cache: LayoutCache,
        selected: String?, elevation: ((Double, Double) -> Double?)?, stamp: String = "", fill: Boolean = false,
    ): LiveGraph {
        val window = windowLabel(windowS)
        val valid = { id: String -> validIdentity(id, r.protocol) }
        val guessed = graph.links.count { it.kind == Topology.Kind.INFERRED && !it.isHopGuess }
        val drawable = graph.links.filter { it.kind != Topology.Kind.INFERRED || (fill && it.isHopGuess) }
        val unnamed = drawable.count { !valid(it.from) || !valid(it.to) }
        val named = drawable.filter { valid(it.from) && valid(it.to) && it.from != it.to }
        if (named.isEmpty()) return LiveGraph.Empty(r, when {
            guessed > 0 -> "Only guessed relays in the last $window. Guesses stay in My radio and are never drawn as links."
            unnamed > 0 -> "$unnamed links in the last $window have an end that can't be named for certain, so none are drawn."
            else -> "No links in the last $window: nothing heard so far names a sender."
        }, stamp)
        fun isTrace(l: Topology.Link) = l.kind == Topology.Kind.REPORTED && l.sources.any { it == "trace" || it == "traceroute" }
        fun isNeighbor(l: Topology.Link) = l.kind == Topology.Kind.OBSERVED
        val byPair = named.groupBy { it.from to it.to }
        val traced = byPair.filterValues { rows -> rows.any(::isTrace) }.keys
        val heard = byPair.filterValues { rows -> rows.any(::isNeighbor) }.keys
        val kept = when (filter) {
            Evidence.ALL -> named
            Evidence.NEIGHBORS -> named.filter(::isNeighbor)
            Evidence.TRACES -> named.filter(::isTrace)
            Evidence.BOTH -> named.filter { (it.from to it.to) in traced && (it.from to it.to) in heard && (isTrace(it) || isNeighbor(it)) }
        }
        if (kept.isEmpty()) return LiveGraph.Empty(r, "No ${filterWords(filter)} in the last $window.", stamp)
        val shown = graph.copy(links = kept)
        val fixes = graph.nodes.filter { valid(it.id) && it.lat != null && it.lon != null }.map { it.lat!! to it.lon!! }
        val plane = MapPlane.around(fixes)
        val heights = if (plane != null && elevation != null) HeightScale.measure(plane, elevation) else null
        val rssi = kept.filter { it.kind == Topology.Kind.OBSERVED && it.bestRssi != null }
            .groupBy { PairId(it.from, it.to) }.mapValues { (_, v) -> v.maxOf { it.bestRssi!! } }
        val bridge = shown.asNetwork(nowMs, valid, { n ->
            val p = plane ?: return@asNetwork null
            val lat = n.lat ?: return@asNetwork null; val lon = n.lon ?: return@asNetwork null
            val h = heights?.of(elevation?.invoke(lat, lon))?.takeIf { it.isFinite() } ?: 0.0
            Anchor(p.toXY(lat, lon), h.toFloat())
        }, layout = cache::layout, measuredRssi = rssi, selected = selected, fill = fill)
        // Evidence colour shows every source the pair has in the window, even when the filter summarised only one of them.
        val net = bridge.network.copy(links = bridge.network.links.map { l ->
            val k = l.id.from to l.id.to
            l.copy(neighbor = k in heard, trace = k in traced)
        })
        val drawn = net.byId.keys
        val ends = named.flatMap { listOf(it.from, it.to) }.toSet()
        val all = graph.nodes.filter { it.id in ends }.map { Findable(it.id, it.label, shortId(it.id), it.id in drawn, it.lat != null && it.lon != null) }
        return LiveGraph.Ready(r, net, all, bridge.omittedNodes, guessed, unnamed, plane, heights, batteryKnown = false, stamp = stamp)
    }

    fun filterWords(f: Evidence) = when (f) {
        Evidence.ALL -> "links"
        Evidence.NEIGHBORS -> "first-hand (heard) links"
        Evidence.TRACES -> "traceroute links"
        Evidence.BOTH -> "links with both heard and traceroute evidence"
    }
}

/**
 * Keeps live node positions steady between refreshes: the same nodes and pairs reuse the last layout, and a few new nodes join
 * without moving the rest. A large change lays everything out again.
 */
class LayoutCache {
    private var lastIds: List<String> = emptyList()
    private var lastPairs: Set<PairId> = emptySet()
    private var placed: Map<String, Placement> = emptyMap()

    fun layout(ids: List<String>, links: List<Link>): Map<String, Placement> {
        val pairs = links.map { it.id }.toSet()
        if (ids == lastIds && pairs == lastPairs && placed.keys.containsAll(ids)) return placed
        val fresh = settle(ids, links)
        val known = ids.count { it in placed }
        val result = if (placed.isNotEmpty() && known >= ids.size * .7)
            ids.associateWith { id -> placed[id]?.let { old -> old.copy(community = fresh.getValue(id).community) } ?: fresh.getValue(id) }
        else fresh
        lastIds = ids; lastPairs = pairs; placed = result
        return result
    }
}
