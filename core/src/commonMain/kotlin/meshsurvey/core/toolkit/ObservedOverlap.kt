package meshsurvey.core.toolkit

import meshsurvey.core.map.Grid
import meshsurvey.core.map.NodeIdentity
import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.model.TrackPoint

/**
 * "Where is this repeater adding coverage?" (toolkit, Tools > Compare): for two sites A and B, which map squares heard A only,
 * both, B only, or were visited with neither heard. Same grid, same time span, same radio and one shared preset for both, so
 * the two are measured the same way. A reception counts for a site only when its heard ID fits that one known node; IDs several
 * known nodes share are counted apart as ambiguous. This is observed overlap: it shows where each was heard, not what would
 * happen if one went offline. Unvisited squares are simply not listed.
 */
object ObservedOverlap {
    enum class Kind(val label: String) {
        A_ONLY("Heard A only"), BOTH("Heard both"), B_ONLY("Heard B only"), NEITHER("Visited, neither heard"),
        // Network view (3 to 7 sites): which squares only one site reaches, and which two or more share.
        ONE_SITE("Heard at only one site"), TWO_PLUS("Heard at two or more sites"), NONE("Visited, none heard"),
    }

    /** Kinds a two-site result uses. */
    val PAIR_KINDS = listOf(Kind.A_ONLY, Kind.BOTH, Kind.B_ONLY, Kind.NEITHER)
    /** Kinds a network result uses. */
    val NETWORK_KINDS = listOf(Kind.ONE_SITE, Kind.TWO_PLUS, Kind.NONE)
    const val MAX_SITES = 7

    data class Result(
        val grid: Grid, val cells: Map<Long, Kind>, val counts: Map<Kind, Int>,
        /** Receptions (and the squares they fell in) whose ID fits A or B but also another known node. */
        val ambiguous: Int, val ambiguousCells: Int,
        val preset: String?, val line: String,
        /** Network view only: the chosen sites in order (their number on the map is index + 1). */
        val siteIds: List<String> = emptyList(),
        /** Network view only: for each [Kind.ONE_SITE] square, the one site heard there. */
        val onlyAt: Map<Long, String> = emptyMap(),
    ) {
        fun count(k: Kind) = counts[k] ?: 0
        val kinds get() = if (siteIds.isEmpty()) PAIR_KINDS else NETWORK_KINDS
        /** Network view: how many squares each site alone was heard in. */
        fun onlyCount(nodeId: String) = onlyAt.values.count { it == nodeId }
        /** 1-based number of a site in the network view, or null. */
        fun number(nodeId: String) = siteIds.indexOf(nodeId).takeIf { it >= 0 }?.plus(1)
    }

    /** Known nodes this device heard (as the last hop, relayed or not) that one known node fits, most receptions first. */
    fun sites(obs: List<Observation>, known: List<KnownNode>): List<Pair<KnownNode, Int>> =
        obs.mapNotNull { it.heardId }.groupingBy { it }.eachCount().entries
            .mapNotNull { (id, n) -> NodeIdentity.resolve(id, known)?.takeIf { it.siteUsable }?.candidates?.singleOrNull()?.let { it to n } }
            .groupBy { it.first.nodeId }.map { (_, l) -> l.first().first to l.sumOf { it.second } }
            .sortedByDescending { it.second }

    /** Which of [a] / [b] a reception is from: "A", "B", "?" (ambiguous between one of them and another node) or null. */
    fun attribute(o: Observation, a: KnownNode, b: KnownNode, known: List<KnownNode>): String? {
        val r = NodeIdentity.resolve(o.heardId ?: return null, known) ?: return null
        val ids = r.candidates.map { it.nodeId }
        if (a.nodeId !in ids && b.nodeId !in ids) return null
        if (!r.siteUsable) return "?"
        return if (ids.single() == a.nodeId) "A" else "B"
    }

    /**
     * [obs] and [track] should already be limited to the chosen time span and radio. The preset used is the one both sites were
     * heard on most; receptions on other presets are left out so the two are compared on equal terms.
     */
    fun compute(grid: Grid, obs: List<Observation>, track: List<TrackPoint>, a: KnownNode, b: KnownNode, known: List<KnownNode>): Result {
        fun empty(line: String) = Result(grid, emptyMap(), emptyMap(), 0, 0, null, line)
        if (a.nodeId == b.nodeId) return empty("Pick two different sites.")
        if (a.protocol != b.protocol) return empty("Pick two sites of the same kind (both MeshCore or both Meshtastic).")
        val located = obs.filter { it.lat != null && it.lon != null }
        val tagged = located.mapNotNull { o -> attribute(o, a, b, known)?.let { o to it } }
        val presetsA = tagged.filter { it.second == "A" }.groupingBy { it.first.preset }.eachCount()
        val presetsB = tagged.filter { it.second == "B" }.groupingBy { it.first.preset }.eachCount()
        val shared = presetsA.keys.intersect(presetsB.keys)
        if (presetsA.isEmpty() || presetsB.isEmpty()) return empty(
            "${if (presetsA.isEmpty()) "A" else "B"} was not heard in this time span, so there is nothing to compare.")
        if (shared.isEmpty()) return empty("A and B were heard on different presets, so they can't be compared fairly.")
        val preset = shared.maxBy { (presetsA[it] ?: 0) + (presetsB[it] ?: 0) }

        val heard = HashMap<Long, MutableSet<String>>()
        var amb = 0; val ambCells = HashSet<Long>()
        for ((o, who) in tagged) {
            if (o.preset != preset) continue
            val k = grid.key(o.lat!!, o.lon!!)
            if (who == "?") { amb++; ambCells += k } else heard.getOrPut(k) { HashSet() } += who
        }
        val cells = HashMap<Long, Kind>()
        heard.forEach { (k, s) -> cells[k] = if ("A" in s && "B" in s) Kind.BOTH else if ("A" in s) Kind.A_ONLY else Kind.B_ONLY }
        // Squares the survey passed through with the radio ready, or heard other nodes in, but heard neither site.
        val visited = track.filter { it.radioReady }.map { grid.key(it.lat, it.lon) } +
            located.filter { it.preset == preset }.map { grid.key(it.lat!!, it.lon!!) }
        visited.forEach { k -> if (k !in cells && k !in ambCells) cells[k] = Kind.NEITHER }
        val counts = cells.values.groupingBy { it }.eachCount()
        fun n(k: Kind) = counts[k] ?: 0
        val line = when {
            n(Kind.A_ONLY) == 0 && n(Kind.B_ONLY) == 0 -> "Everywhere either was heard, both were heard (${n(Kind.BOTH)} squares)."
            else -> "A alone was heard in ${n(Kind.A_ONLY)} squares, B alone in ${n(Kind.B_ONLY)}, both in ${n(Kind.BOTH)}" +
                " (${preset ?: "unknown preset"})."
        }
        return Result(grid, cells, counts, amb, ambCells.size, preset, line)
    }

    /**
     * Network view for 2 to [MAX_SITES] sites of one kind: squares where exactly one of them was heard (and which), where two or
     * more were, and visited squares where none was. Same rules as [compute]: one known node must fit an ID, shared IDs are
     * counted apart, and only the preset the chosen sites were heard on most is used. Sites never heard on that preset are named
     * in the line. Observed only; it does not say what would happen if a site went offline.
     */
    fun computeNetwork(grid: Grid, obs: List<Observation>, track: List<TrackPoint>, sites: List<KnownNode>, known: List<KnownNode>): Result {
        val chosen = sites.distinctBy { it.nodeId }
        val ids = chosen.map { it.nodeId }
        fun empty(line: String) = Result(grid, emptyMap(), emptyMap(), 0, 0, null, line, siteIds = ids)
        if (chosen.size < 2) return empty("Pick at least two sites.")
        if (chosen.size > MAX_SITES) return empty("Pick at most $MAX_SITES sites.")
        if (chosen.map { it.protocol }.distinct().size > 1) return empty("Pick sites of one kind (all MeshCore or all Meshtastic).")
        val located = obs.filter { it.lat != null && it.lon != null }
        val idSet = ids.toSet()
        val tagged = located.mapNotNull { o ->
            val r = NodeIdentity.resolve(o.heardId ?: return@mapNotNull null, known) ?: return@mapNotNull null
            val c = r.candidates.map { it.nodeId }
            if (c.none { it in idSet }) null else o to (if (r.siteUsable) c.single() else "?")
        }
        val byPreset = tagged.filter { it.second != "?" }.groupingBy { it.first.preset }.eachCount()
        if (byPreset.isEmpty()) return empty("None of these sites was heard in this time span.")
        val preset = byPreset.maxBy { it.value }.key
        val heardOnPreset = tagged.filter { it.first.preset == preset && it.second != "?" }.map { it.second }.toSet()
        val missing = chosen.filter { it.nodeId !in heardOnPreset }

        val heard = HashMap<Long, MutableSet<String>>()
        var amb = 0; val ambCells = HashSet<Long>()
        for ((o, who) in tagged) {
            if (o.preset != preset) continue
            val k = grid.key(o.lat!!, o.lon!!)
            if (who == "?") { amb++; ambCells += k } else heard.getOrPut(k) { HashSet() } += who
        }
        val cells = HashMap<Long, Kind>(); val only = HashMap<Long, String>()
        heard.forEach { (k, s) -> if (s.size == 1) { cells[k] = Kind.ONE_SITE; only[k] = s.single() } else cells[k] = Kind.TWO_PLUS }
        val visited = track.filter { it.radioReady }.map { grid.key(it.lat, it.lon) } +
            located.filter { it.preset == preset }.map { grid.key(it.lat!!, it.lon!!) }
        visited.forEach { k -> if (k !in cells && k !in ambCells) cells[k] = Kind.NONE }
        val counts = cells.values.groupingBy { it }.eachCount()
        fun n(k: Kind) = counts[k] ?: 0
        val line = "Only one site was heard in ${n(Kind.ONE_SITE)} squares, two or more in ${n(Kind.TWO_PLUS)} (${preset ?: "unknown preset"})." +
            if (missing.isEmpty()) "" else " ${missing.size} of the sites ${if (missing.size == 1) "was" else "were"} not heard on this preset."
        return Result(grid, cells, counts, amb, ambCells.size, preset, line, siteIds = ids, onlyAt = only)
    }
}
