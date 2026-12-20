package meshsurvey.core.review

/**
 * Why a local disconnect can look like three broken repeaters (Astra 07, PR 1 item 4). Each watched site is heard by one or more
 * observers (your receivers). When an observer itself was out, the sites only it hears go quiet too; that is one observer
 * incident, not several sites down. A site's own report (its status or telemetry saying it is down) is kept apart from whether
 * an observer could hear it, and only that report confirms a site down.
 */
object WatchReview {
    /** An observer (receiver) outage, half-open; [toMs] null = still out. */
    data class Outage(val observer: String, val fromMs: Long, val toMs: Long?) {
        fun overlaps(fromMs: Long, toMs: Long) = this.fromMs < toMs && (this.toMs ?: Long.MAX_VALUE) > fromMs
    }

    /** One site as one observer last heard it. A site watched by two observers has two watches, each with its own last heard. */
    data class Watch(
        val site: String, val label: String, val observer: String, val lastHeardMs: Long?,
        /** The site's own latest report, separate from connectivity: true down, false up, null not reported. */
        val reportedDown: Boolean? = null,
    )

    enum class Connectivity(val label: String) {
        HEARD("Heard recently"),
        /** Quiet, but an observer that hears it was out at the time: unknown, not down. */
        UNCERTAIN("Unknown: the receiver that hears it was out"),
        /** Quiet while its observers were working. Still not proof of a fault. */
        QUIET("Quiet while the receivers were working"),
    }

    enum class Reported(val label: String) { UP("Reports up"), DOWN("Reports down"), UNKNOWN("No report") }

    data class SiteState(val site: String, val label: String, val connectivity: Connectivity, val reported: Reported,
                         /** Last heard per observer, kept independent. */
                         val lastHeard: Map<String, Long?>) {
        /** Only the site's own report confirms it down; silence never does. */
        val confirmedDown: Boolean get() = reported == Reported.DOWN
    }

    /** One observer outage and the sites that went quiet because of it. */
    data class Incident(val observer: String, val fromMs: Long, val toMs: Long?, val sites: List<String>)

    data class Result(val sites: List<SiteState>, val incidents: List<Incident>) {
        val uncertain: Int get() = sites.count { it.connectivity == Connectivity.UNCERTAIN }
        val confirmedDown: Int get() = sites.count { it.confirmedDown }
    }

    fun review(watches: List<Watch>, outages: List<Outage>, nowMs: Long, quietAfterMs: Long): Result {
        val incidents = LinkedHashMap<Outage, MutableList<String>>()
        val sites = watches.groupBy { it.site }.map { (site, ws) ->
            val quietWs = ws.filter { w -> w.lastHeardMs == null || nowMs - w.lastHeardMs >= quietAfterMs }
            val connectivity = if (quietWs.size < ws.size) Connectivity.HEARD else {
                // every observer of this site has gone quiet on it: was each of them out since it last heard the site?
                val causes = quietWs.map { w -> outages.firstOrNull { it.observer == w.observer && it.overlaps(w.lastHeardMs ?: Long.MIN_VALUE, nowMs) } }
                causes.filterNotNull().forEach { o -> incidents.getOrPut(o) { mutableListOf() }.let { if (site !in it) it += site } }
                if (causes.any { it != null }) Connectivity.UNCERTAIN else Connectivity.QUIET
            }
            val reports = ws.mapNotNull { it.reportedDown }
            val reported = when { reports.isEmpty() -> Reported.UNKNOWN; reports.last() -> Reported.DOWN; else -> Reported.UP }
            SiteState(site, ws.first().label, connectivity, reported, ws.associate { it.observer to it.lastHeardMs })
        }
        return Result(sites, incidents.map { (o, s) -> Incident(o.observer, o.fromMs, o.toMs, s) })
    }

    /**
     * An observer's outages since [sinceMs] from its logging windows: every gap of at least [minGapMs] between windows, and an
     * open-ended one after the last window when it is not logging now ([loggingNow] false). No window at all since [sinceMs]
     * while not logging is one outage over the whole span.
     */
    fun outagesFromWindows(observer: String, windows: List<Pair<Long, Long>>, sinceMs: Long, nowMs: Long, loggingNow: Boolean,
                           minGapMs: Long = 120_000L): List<Outage> {
        val ws = windows.filter { it.second > sinceMs }.sortedBy { it.first }
        val out = ArrayList<Outage>()
        var cursor: Long? = null
        for ((s, e) in ws) {
            val c = cursor
            if (c != null && s - c >= minGapMs) out += Outage(observer, c, s)
            cursor = maxOf(c ?: e, e)
        }
        val last = cursor
        if (!loggingNow) out += Outage(observer, last ?: sinceMs, null)
        else if (last != null && nowMs - last >= minGapMs && ws.none { it.second >= nowMs - minGapMs }) out += Outage(observer, last, nowMs)
        return out
    }

    /** The offline Learn example: seven sites, three heard only by receiver A and four by B, and A unplugged an hour ago. */
    fun learnExample(nowMs: Long): Pair<List<Watch>, List<Outage>> {
        val a = listOf("Hilltop", "Water tower", "Ridge north").mapIndexed { i, n -> Watch("example:a$i", n, "example:A", nowMs - 91 * 60_000L) }
        val b = listOf("Fire station", "Library", "Trailhead", "Orchard").mapIndexed { i, n -> Watch("example:b$i", n, "example:B", nowMs - 60_000) }
        return (a + b) to listOf(Outage("example:A", nowMs - 90 * 60_000, null))
    }
}
