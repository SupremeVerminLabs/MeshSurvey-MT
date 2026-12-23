package meshsurvey.core.planner

import meshsurvey.core.plan.Clearance
import meshsurvey.core.plan.ClearanceLab
import meshsurvey.core.plan.Elevation
import meshsurvey.core.plan.LinkPlan
import meshsurvey.core.predict.CoveragePredictor
import meshsurvey.core.predict.Itm
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** A repeater (or any node) the virtual radio tries to reach. [heightM] is its antenna above the ground. */
data class PlannerTarget(val id: String, val name: String, val lat: Double, val lon: Double, val heightM: Double = 6.0)

/** Modelled condition of one link, for its line colour (spec 3). */
enum class LinkState(val label: String) {
    FAVOURABLE("Favourable"), MARGINAL("Marginal clearance"), UNFAVOURABLE("Unfavourable"), UNKNOWN("Unknown terrain")
}

/** The terrain point that limits a link most: where it is, how high, and how far short of 60 % Fresnel clearance (m, > 0 = short). */
class Obstruction(val lat: Double, val lon: Double, val fromRadioM: Double, val groundM: Double, val deficitM: Double)

class PlannerLink(
    val target: PlannerTarget,
    val distanceM: Double,
    val bearingDeg: Double,
    /** Predicted margin above the listener's limit, dB; NaN when the terrain is unknown. */
    val marginDb: Double,
    /** Loss above free space (diffraction and terrain), dB. */
    val excessLossDb: Double,
    val state: LinkState,
    val clearance: Clearance.Result,
    /** Drawing data for the cutaway (earth curvature already in the ground line); null when the profile is incomplete. */
    val chart: Clearance.Chart?,
    val obstruction: Obstruction?,
    /** Terrain at evenly spaced points from the radio to the target (ends included). */
    val profile: List<Double?>,
    val detailed: Boolean,
    /** Ground, clutter, the direct ray and the Fresnel radius along the path, for the cutaway and the 3D ellipsoid (Clearance Lab's). */
    val envelope: ClearanceLab.Envelope? = null,
    /** Lowest antenna height for the virtual radio that keeps 60 % of the Fresnel zone clear (terrain model run only); null if none to 300 m. */
    val minAntennaM: Double? = null,
) {
    val reachable get() = !marginDb.isNaN() && marginDb >= 0
}

/**
 * Links from the virtual radio to chosen repeaters: the terrain profile, line of sight and 60 % first-Fresnel clearance (reusing
 * the link planner's [Clearance]), and the margin from either the quick knife-edge estimate or the terrain model.
 */
object RepeaterLinks {
    /** The listening end of a link is the repeater: its height replaces the handheld listener. */
    fun evaluate(lat: Double, lon: Double, radio: PlannerRadio, t: PlannerTarget, elev: Elevation, detailed: Boolean,
                 stepM: Double = if (detailed) 30.0 else 90.0, maxPoints: Int = if (detailed) 600 else 200): PlannerLink {
        val d = LinkPlan.distanceM(lat, lon, t.lat, t.lon)
        val brg = LinkPlan.bearingDeg(lat, lon, t.lat, t.lon)
        val n = min(maxPoints, max(3, ceil(d / stepM).toInt() + 1))
        val pts = List(n) { i -> LinkPlan.pointAt(lat, lon, t.lat, t.lon, i.toDouble() / (n - 1)) }
        val prof = pts.map { (la, lo) -> elev.at(la, lo) }
        // Standing next to the node (under 20 m): no terrain between, so free space alone, and the link is favourable.
        if (d < 20) return PlannerLink(t, d, brg, radio.marginDb(PlannerMath.fsplDb(d, radio.freqMhz)), 0.0, LinkState.FAVOURABLE,
            Clearance.Result(Clearance.Status.UNKNOWN, Double.NaN, Double.NaN, -1), null, null, prof, detailed)
        val withClutter = if (radio.clutterM > 0) prof.mapIndexed { i, e -> if (i == 0 || i == n - 1 || e == null || e <= 0) e else e + radio.clutterM } else prof
        val cl = Clearance.analyze(withClutter, d, radio.freqMhz, radio.antennaM, t.heightM)
        val chart = Clearance.chart(withClutter, d, radio.freqMhz, radio.antennaM, t.heightM)
        if (cl.status == Clearance.Status.UNKNOWN) return PlannerLink(t, d, brg, Double.NaN, 0.0, LinkState.UNKNOWN, cl, null, null, prof, detailed)
        val fspl = PlannerMath.fsplDb(d, radio.freqMhz)
        var excess = knifeEdge(withClutter.map { it!! }, d, radio, t.heightM)
        if (detailed) {
            val np = n - 1
            val pfl = DoubleArray(np + 3).also { it[0] = np.toDouble(); it[1] = d / np; for (i in 0..np) it[i + 2] = withClutter[i]!! }
            val p = PlannerMath.ITM
            val r = Itm.p2pTls(radio.antennaM, t.heightM, pfl, p.climate, p.n0, radio.freqMhz, p.polarization, p.epsilon, p.sigma,
                CoveragePredictor.MDVAR, p.timePct, CoveragePredictor.LOCATION_PCT, p.situationPct)
            if (r.ok && r.lossDb.isFinite()) excess = r.lossDb - fspl
        }
        val margin = radio.marginDb(fspl + excess)
        val state = stateOf(margin, cl.status)
        val obs = if (cl.worstIndex in 1 until n - 1) {
            val (la, lo) = pts[cl.worstIndex]
            Obstruction(la, lo, d * cl.worstIndex / (n - 1), withClutter[cl.worstIndex]!!, -cl.minFresnelMarginM)
        } else null
        val setup = ClearanceLab.Setup(radio.antennaM.coerceIn(0.0, 300.0), t.heightM.coerceIn(0.0, 300.0), 0.6, radio.clutterM.coerceIn(0.0, 80.0))
        val env = ClearanceLab.envelope(prof, d, radio.freqMhz, setup, maxPoints = 200)
        val need = if (detailed) ClearanceLab.neededNear(prof, d, radio.freqMhz, setup) else null
        return PlannerLink(t, d, brg, margin, excess, state, cl, chart, obs, prof, detailed, env, need)
    }

    /**
     * Green when there is margin to spare and the Fresnel zone is clear, red when the model gives no link or terrain blocks the
     * line of sight with little margin, yellow in between.
     */
    fun stateOf(marginDb: Double, status: Clearance.Status): LinkState = when {
        marginDb.isNaN() || status == Clearance.Status.UNKNOWN -> LinkState.UNKNOWN
        marginDb < 0 -> LinkState.UNFAVOURABLE
        status == Clearance.Status.OBSTRUCTED && marginDb < Band.MARGINAL_DB -> LinkState.UNFAVOURABLE
        marginDb >= Band.FAVOURABLE_DB && status == Clearance.Status.CLEAR -> LinkState.FAVOURABLE
        else -> LinkState.MARGINAL
    }

    /** The worst single knife edge along a profile (earth curvature included), dB. */
    fun knifeEdge(g: List<Double>, d: Double, radio: PlannerRadio, targetM: Double): Double {
        val n = g.size - 1
        val a = g.first() + radio.antennaM; val b = g.last() + targetM
        var vMax = Double.NEGATIVE_INFINITY
        for (i in 1 until n) {
            val d1 = d * i / n; val d2 = d - d1
            val h = g[i] + Clearance.earthBulge(d1, d2) - (a + (b - a) * i / n)
            val v = PlannerMath.v(h, d1, d2, radio.wavelengthM)
            if (v > vMax) vMax = v
        }
        return if (vMax == Double.NEGATIVE_INFINITY) 0.0 else PlannerMath.knifeEdgeDb(vMax)
    }
}
