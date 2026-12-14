package meshsurvey.core.plan

import meshsurvey.core.analysis.Lab
import meshsurvey.core.predict.CoveragePredictor
import meshsurvey.core.predict.Itm
import kotlin.math.log10
import kotlin.math.min

/**
 * "Check radio link" for the site finder (toolkit 2A, radio refinement). Terrain says a mast can see you; this asks whether the
 * radios can actually talk over that path, both ways, with a reserve. It uses the app's Irregular Terrain Model (the same
 * settings as Coverage prediction) on the real terrain profile, and each end's own power, antenna gain, cable loss and receiver
 * sensitivity. The weaker direction decides. Missing terrain anywhere on the path makes the result unknown, never a pass.
 */
object LinkCheck {
    /** One end of the link. [declared] false means the app's defaults were used, not the user's equipment. */
    data class Radio(val txPowerDbm: Double, val antennaGainDbi: Double, val cableLossDb: Double, val sensitivityDbm: Double,
                     val declared: Boolean = false)

    /** Thermal noise in the channel, plus a typical receiver noise figure, plus the LoRa demodulation limit for the spreading factor. */
    fun estimatedSensitivityDbm(bandwidthKHz: Double, spreadingFactor: Int, noiseFigureDb: Double = 6.0): Double =
        -174.0 + 10 * log10(bandwidthKHz * 1000) + noiseFigureDb + Lab.demodLimitDb(spreadingFactor)

    /** A typical node on Long Fast (250 kHz, SF11): 22 dBm, 2.15 dBi, no cable loss. */
    val DEFAULT_RADIO = Radio(22.0, 2.15, 0.0, estimatedSensitivityDbm(250.0, 11))

    data class Request(val origin: Radio = DEFAULT_RADIO, val site: Radio = DEFAULT_RADIO, val freqMHz: Double = 915.0,
                       /** Margin wanted above the receiver's limit for fading, bodies, foliage and bad days, dB. */
                       val reserveDb: Double = 10.0)

    class Direction(val lossDb: Double, val rxDbm: Double, val marginDb: Double)

    enum class Verdict(val label: String) {
        PASS("Works with your reserve"),
        WEAK("Works, but below your reserve"),
        FAIL("Too weak"),
        UNKNOWN("Can't tell"),
    }

    class Link(val toSite: Direction?, val toOrigin: Direction?, val verdict: Verdict, val note: String?) {
        val weakerMarginDb: Double? get() = if (toSite != null && toOrigin != null) min(toSite.marginDb, toOrigin.marginDb) else null
    }

    private fun itm(hTx: Double, hRx: Double, pfl: DoubleArray, fMhz: Double) =
        Itm.p2pTls(hTx, hRx, pfl, 5, 301.0, fMhz, Itm.POL_VERTICAL, 15.0, 0.005, CoveragePredictor.MDVAR, 90.0, CoveragePredictor.LOCATION_PCT, 50.0)

    /** [groundM] evenly spaced from the origin to the site, both ends included; antennas [hOriginM] and [hSiteM] above ground. */
    fun check(groundM: List<Double?>, totalM: Double, hOriginM: Double, hSiteM: Double, req: Request): Link {
        if (groundM.size < 2 || totalM <= 0) return Link(null, null, Verdict.UNKNOWN, "The path is too short to check.")
        if (groundM.any { it == null || !it.isFinite() }) return Link(null, null, Verdict.UNKNOWN, "Part of the path has no elevation data.")
        val g = groundM.map { it!! }
        val np = g.size - 1
        val fwd = DoubleArray(np + 3).also { it[0] = np.toDouble(); it[1] = totalM / np; for (i in g.indices) it[i + 2] = g[i] }
        val rev = DoubleArray(np + 3).also { it[0] = np.toDouble(); it[1] = totalM / np; for (i in g.indices) it[i + 2] = g[np - i] }
        val a = itm(hOriginM, hSiteM, fwd, req.freqMHz)
        val b = itm(hSiteM, hOriginM, rev, req.freqMHz)
        if (!a.ok || !b.ok) return Link(null, null, Verdict.UNKNOWN, "The terrain model could not handle this path (code ${if (!a.ok) a.error else b.error}).")
        val o = req.origin; val s = req.site
        val rxSite = o.txPowerDbm + o.antennaGainDbi - o.cableLossDb + s.antennaGainDbi - s.cableLossDb - a.lossDb
        val rxOrigin = s.txPowerDbm + s.antennaGainDbi - s.cableLossDb + o.antennaGainDbi - o.cableLossDb - b.lossDb
        val toSite = Direction(a.lossDb, rxSite, rxSite - s.sensitivityDbm)
        val toOrigin = Direction(b.lossDb, rxOrigin, rxOrigin - o.sensitivityDbm)
        val weaker = min(toSite.marginDb, toOrigin.marginDb)
        val v = when { weaker >= req.reserveDb -> Verdict.PASS; weaker >= 0 -> Verdict.WEAK; else -> Verdict.FAIL }
        return Link(toSite, toOrigin, v, null)
    }

    class Checked(val site: SiteFinder.Site, val link: Link, /** Was in the terrain-only top list. */ val wasShown: Boolean)

    /**
     * Sites ranked with the radio link as a requirement: passing sites by added area (terrain view from the mast), ties by the
     * weaker margin. Sites that fail are listed apart, and passing sites further down the shortlist fill their places.
     */
    class Ranking(val passing: List<Checked>, val notPassing: List<Checked>, val backfilled: Int, val request: Request)

    fun rank(result: SiteFinder.Result, elev: Elevation, req: Request, isCancelled: () -> Boolean = { false }): Ranking? {
        val shown = result.sites.toSet()
        val pool = result.shortlist.ifEmpty { result.sites }
        val checked = ArrayList<Checked>()
        for (site in pool) {
            if (isCancelled()) return null
            val g = result.grid
            val (prof, total) = SiteFinder.profile(g, elev, 0.0, 0.0, g.eastOf(site.lon), g.northOf(site.lat))
            checked += Checked(site, check(prof, total, result.request.originAntennaM, result.request.siteMastM, req), site in shown)
        }
        val passing = checked.filter { it.link.verdict == Verdict.PASS }
            .sortedWith(compareByDescending<Checked> { it.site.reach.addedM2 }.thenByDescending { it.link.weakerMarginDb ?: Double.NEGATIVE_INFINITY })
            .take(result.request.maxResults)
        val notPassing = checked.filter { it.wasShown && it.link.verdict != Verdict.PASS }
        return Ranking(passing, notPassing, passing.count { !it.wasShown }, req)
    }
}
