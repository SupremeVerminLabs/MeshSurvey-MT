package meshsurvey.core.external

/**
 * The map's optional "Imported from other networks" layer: one point per APRS station or object (its newest report) and one
 * per LoRaWAN gateway with a known location. Each point keeps its source, so an internet report never looks like something
 * your radio heard, and the time its position was first reported, so a repeated old position shows its real age.
 */
object ImportedLayer {
    enum class Kind { APRS_HEARD, APRS_INTERNET, LORAWAN_GATEWAY, RETICULUM_HEARD, TAK_REPORT, DEVICE_REPORTED }

    data class Point(val lat: Double, val lon: Double, val kind: Kind, val name: String, val lastMs: Long?, val positionSinceMs: Long?) {
        /** "VE3ABC-9 · APRS, heard on air · position 12 min old" style label for [nowMs]. */
        fun label(nowMs: Long): String {
            val src = when (kind) { Kind.APRS_HEARD -> "APRS, heard on air"; Kind.APRS_INTERNET -> "APRS, internet report"; Kind.LORAWAN_GATEWAY -> "LoRaWAN gateway"
                Kind.RETICULUM_HEARD -> "Reticulum announce heard on your radio"
                Kind.TAK_REPORT -> "TAK position, over the network"; Kind.DEVICE_REPORTED -> "position sent by the device, heard on your receiver" }
            val age = (positionSinceMs ?: lastMs)?.let { " · position ${ageText(nowMs - it)} old" } ?: ""
            return "$name · $src$age"
        }
    }

    fun points(rows: List<ExternalObservation>): List<Point> {
        val out = ArrayList<Point>()
        rows.filter { it.technology == AprsImport.TECHNOLOGY && it.lat != null && it.lon != null }
            .groupBy { it.identity }
            .forEach { (name, rs) ->
                val newest = rs.maxBy { it.sourceMs ?: Long.MIN_VALUE }
                // heard on air wins: one internet copy of a station also heard on air must not hide that it was heard
                val heard = rs.filter { it.provenance == Provenance.LOCAL_RADIO }.maxByOrNull { it.sourceMs ?: Long.MIN_VALUE }
                val pick = heard ?: newest
                out += Point(pick.lat!!, pick.lon!!, if (heard != null) Kind.APRS_HEARD else Kind.APRS_INTERNET, name, pick.sourceMs,
                    AprsImport.firstReportedMs(pick) ?: pick.sourceMs)
            }
        rows.filter { it.technology == ChirpStackImport.TECHNOLOGY && it.observerLat != null && it.observerLon != null && it.observer != null }
            .groupBy { it.observer!! }
            .forEach { (gw, rs) ->
                val newest = rs.maxBy { it.sourceMs ?: Long.MIN_VALUE }
                out += Point(newest.observerLat!!, newest.observerLon!!, Kind.LORAWAN_GATEWAY, gw.removePrefix("gw:"), newest.sourceMs, null)
            }
        // Reticulum: only announces heard on a declared radio interface and placed on your own track; never other interfaces.
        rows.filter { it.technology == ReticulumImport.TECHNOLOGY && it.isRf && it.observerLat != null && it.observerLon != null }
            .forEach { o -> out += Point(o.observerLat!!, o.observerLon!!, Kind.RETICULUM_HEARD, o.identity.take(8), o.sourceMs, null) }
        // Live passive sources (core/sources): TAK positions came over a network; SDR and custom-board positions were sent by the
        // device itself and heard on the user's receiver. Newest per identity.
        rows.filter { it.technology == meshsurvey.core.sources.TakCotAdapter.TECHNOLOGY && it.lat != null && it.lon != null }
            .groupBy { it.identity }.forEach { (name, rs) -> val n = rs.maxBy { it.sourceMs ?: Long.MIN_VALUE }
                out += Point(n.lat!!, n.lon!!, Kind.TAK_REPORT, name, n.sourceMs, null) }
        rows.filter { (it.technology == meshsurvey.core.sources.Rtl433Adapter.TECHNOLOGY || it.technology == meshsurvey.core.sources.LoraLineAdapter.TECHNOLOGY) &&
            it.isRf && it.lat != null && it.lon != null }
            .groupBy { it.identity }.forEach { (name, rs) -> val n = rs.maxBy { it.sourceMs ?: Long.MIN_VALUE }
                out += Point(n.lat!!, n.lon!!, Kind.DEVICE_REPORTED, name, n.sourceMs, null) }
        return out
    }

    fun ageText(ms: Long): String {
        val m = ms / 60_000
        return when {
            ms < 0 -> "0 min"
            m < 60 -> "$m min"
            m < 48 * 60 -> "${m / 60} h"
            else -> "${m / (24 * 60)} days"
        }
    }
}
