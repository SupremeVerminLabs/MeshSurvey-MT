package meshsurvey.core.plan

/**
 * Sites saved for a field check (toolkit M2A, first demo: "save one, kill and reopen the app, recover the plan"). Each keeps the
 * scan's origin and assumptions, so "Scan again" can rebuild the full result, and the figures shown when it was saved. Stored in
 * the local database's key-value table as one line per site; never uploaded.
 */
data class SavedSite(
    val id: Long,
    val savedMs: Long,
    val lat: Double, val lon: Double, val groundM: Double,
    val bearingDeg: Double, val distanceM: Double,
    val addedM2: Double, val sharedM2: Double,
    val originLat: Double, val originLon: Double,
    val originAntennaM: Double, val siteMastM: Double, val searchRadiusM: Double, val studyRadiusM: Double,
    val checked: Boolean = false,
    /** True when the scan was partial (some terrain unknown) when this was saved. */
    val partial: Boolean = false,
) {
    fun request() = SiteFinder.SiteRequest(originLat, originLon, originAntennaM = originAntennaM, siteMastM = siteMastM,
        searchRadiusM = searchRadiusM, studyRadiusM = studyRadiusM)
}

object SavedSites {
    const val META_KEY = "site_plans"
    private const val VERSION = "v1"

    fun from(result: SiteFinder.Result, site: SiteFinder.Site, id: Long, nowMs: Long): SavedSite {
        val r = result.request
        return SavedSite(id, nowMs, site.lat, site.lon, site.groundM, site.bearingDeg, site.distanceM, site.reach.addedM2,
            site.reach.sharedM2, r.originLat, r.originLon, r.originAntennaM, r.siteMastM, r.searchRadiusM, r.studyRadiusM,
            partial = result.partial)
    }

    fun encode(list: List<SavedSite>): String = list.joinToString("\n") { s ->
        listOf(VERSION, s.id, s.savedMs, s.lat, s.lon, s.groundM, s.bearingDeg, s.distanceM, s.addedM2, s.sharedM2,
            s.originLat, s.originLon, s.originAntennaM, s.siteMastM, s.searchRadiusM, s.studyRadiusM,
            if (s.checked) 1 else 0, if (s.partial) 1 else 0).joinToString(",")
    }

    /** Lines that don't parse are skipped, so one damaged entry never loses the others. */
    fun decode(text: String?): List<SavedSite> = text.orEmpty().lines().mapNotNull { line ->
        val p = line.split(",")
        if (p.size != 18 || p[0] != VERSION) return@mapNotNull null
        runCatching {
            val d = p.map { it.trim() }
            SavedSite(d[1].toLong(), d[2].toLong(), d[3].toDouble(), d[4].toDouble(), d[5].toDouble(), d[6].toDouble(), d[7].toDouble(),
                d[8].toDouble(), d[9].toDouble(), d[10].toDouble(), d[11].toDouble(), d[12].toDouble(), d[13].toDouble(), d[14].toDouble(),
                d[15].toDouble(), checked = d[16] == "1", partial = d[17] == "1")
        }.getOrNull()?.takeIf { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }
    }

    fun add(list: List<SavedSite>, s: SavedSite): List<SavedSite> =
        // the same spot saved twice is one entry, refreshed
        list.filterNot { kotlin.math.abs(it.lat - s.lat) < 1e-6 && kotlin.math.abs(it.lon - s.lon) < 1e-6 } + s

    fun nextId(list: List<SavedSite>) = (list.maxOfOrNull { it.id } ?: 0L) + 1
}
