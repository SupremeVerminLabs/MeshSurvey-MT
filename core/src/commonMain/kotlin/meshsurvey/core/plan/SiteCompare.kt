package meshsurvey.core.plan

import kotlin.math.cos
import kotlin.math.PI

/**
 * Repeater site comparison (spec item 24): a few proposed installation spots side by side, each fact labelled by what kind of
 * fact it is so a prediction never reads as a measurement:
 *  - MODEL: terrain height from the elevation tiles on this device;
 *  - PREDICTED: line of sight and Fresnel clearance to known repeaters, and the handheld reach Site finder worked out;
 *  - CALCULATED: winter sun over the spot's recorded skyline (flat horizon when none);
 *  - MEASURED: your own receptions near the spot;
 *  - ROUGH: straight-line distance and climb from you, which is not a road or trail route.
 * There is no overall score: each row marks its own leader, and the user weighs the rows.
 */
object SiteCompare {
    enum class Kind(val label: String) { MODEL("MODEL"), PREDICTED("PREDICTED"), CALCULATED("CALCULATED"), MEASURED("MEASURED"), ROUGH("ROUGH") }

    data class Candidate(val id: String, val name: String, val lat: Double, val lon: Double, val mastM: Double,
                         val reachAddedM2: Double? = null, val partialScan: Boolean = false)

    data class Target(val name: String, val lat: Double, val lon: Double, val antennaM: Double = 6.0)

    enum class Link { CLEAR, FRESNEL, BLOCKED, UNKNOWN }

    fun link(c: Candidate, t: Target, elev: Elevation, freqMHz: Double, stepM: Double = 30.0): Link {
        val req = LinkPlan.Request(LinkPlan.End(c.name, c.lat, c.lon, "candidate"), LinkPlan.End(t.name, t.lat, t.lon, "known node"),
            c.mastM.coerceIn(0.0, 300.0), t.antennaM, freqMHz)
        if (req.problems().isNotEmpty()) return Link.UNKNOWN
        val r = LinkPlan.run(req, elev, stepM)
        return when (r.clearance.status) {
            Clearance.Status.CLEAR -> Link.CLEAR
            Clearance.Status.FRESNEL_INTRUSION -> Link.FRESNEL
            Clearance.Status.OBSTRUCTED -> Link.BLOCKED
            Clearance.Status.UNKNOWN -> Link.UNKNOWN
        }
    }

    /** Receptions within [radiusM] of a spot: how many, and their median SNR (null when none had an SNR). */
    data class Evidence(val count: Int, val medianSnr: Double?)

    fun evidence(points: List<Triple<Double, Double, Double?>>, lat: Double, lon: Double, radiusM: Double = 500.0): Evidence {
        val near = points.filter { (la, lo, _) -> LinkPlan.distanceM(lat, lon, la, lo) <= radiusM }
        val snr = near.mapNotNull { it.third }.sorted()
        val med = if (snr.isEmpty()) null else if (snr.size % 2 == 1) snr[snr.size / 2] else (snr[snr.size / 2 - 1] + snr[snr.size / 2]) / 2
        return Evidence(near.size, med)
    }

    /** A box around the candidates, widened by [padM], for one database query: latMin, latMax, lonMin, lonMax. */
    fun bbox(cands: List<Candidate>, padM: Double = 600.0): DoubleArray? {
        if (cands.isEmpty()) return null
        val dLat = padM / 111_320.0
        val midLat = cands.map { it.lat }.average()
        val dLon = padM / (111_320.0 * cos(midLat * PI / 180).coerceAtLeast(0.05))
        return doubleArrayOf(cands.minOf { it.lat } - dLat, cands.maxOf { it.lat } + dLat, cands.minOf { it.lon } - dLon, cands.maxOf { it.lon } + dLon)
    }

    /** One compared spot. Nulls are unknown, never zero. */
    data class Row(
        val candidate: Candidate,
        val groundM: Double?,
        val links: List<Pair<Target, Link>>,
        val winterSunMin: Int?, val sunFlatAssumed: Boolean,
        val fromHereM: Double?, val climbM: Double?,
        val evidence: Evidence,
    ) {
        val clearLinks get() = links.count { it.second == Link.CLEAR }
        val usableLinks get() = links.count { it.second == Link.CLEAR || it.second == Link.FRESNEL }
        val unknownLinks get() = links.count { it.second == Link.UNKNOWN }
    }

    /** Which candidates lead one row: all the ones tied for the best known value (none when no value is known). */
    fun leaders(rows: List<Row>, value: (Row) -> Double?, higherIsBetter: Boolean = true): Set<String> {
        val known = rows.mapNotNull { r -> value(r)?.let { r.candidate.id to it } }
        if (known.size < 2) return emptySet()
        val best = if (higherIsBetter) known.maxOf { it.second } else known.minOf { it.second }
        return known.filter { it.second == best }.map { it.first }.toSet()
    }
}
