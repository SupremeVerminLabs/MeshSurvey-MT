package meshsurvey.core.plan

import meshsurvey.core.radio.Airtime
import meshsurvey.core.radio.LoraParams
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Field Edition RF calculators: plain textbook formulas, no radio needed. Every answer is a model (free space, typical cable
 * figures, the LoRa receiver formula) and the screen says so; real links lose more to terrain, trees, bodies and buildings.
 */
object RfCalc {
    /** Free-space path loss in dB for [km] at [mhz]. */
    fun fspl(km: Double, mhz: Double): Double = 20 * log10(km) + 20 * log10(mhz) + 32.44

    /** Distance in km at which free-space loss reaches [lossDb] (the inverse of [fspl]). */
    fun fsplDistanceKm(lossDb: Double, mhz: Double): Double = 10.0.pow((lossDb - 32.44 - 20 * log10(mhz)) / 20)

    /** SNR a LoRa receiver still decodes at, by spreading factor (Semtech datasheet figures). */
    fun snrLimitDb(sf: Int): Double = when (sf) { 5 -> -2.5; 6 -> -5.0; 7 -> -7.5; 8 -> -10.0; 9 -> -12.5; 10 -> -15.0; 11 -> -17.5; else -> -20.0 }

    /** Receiver sensitivity in dBm: thermal noise in the bandwidth, plus the radio's noise figure, plus the SF's SNR limit. */
    fun sensitivityDbm(bwKHz: Double, sf: Int, noiseFigureDb: Double = 6.0): Double =
        -174 + 10 * log10(bwKHz * 1000) + noiseFigureDb + snrLimitDb(sf)

    data class Budget(val eirpDbm: Double, val pathLossDb: Double, val rxDbm: Double, val sensitivityDbm: Double, val marginDb: Double,
                      val freeSpaceRangeKm: Double)

    /** One-way link budget: what arrives at the far radio, and how much is left over its sensitivity. */
    fun budget(txDbm: Double, txGainDbi: Double, txCableDb: Double, rxGainDbi: Double, rxCableDb: Double, km: Double, mhz: Double,
               p: LoraParams, extraLossDb: Double = 0.0, noiseFigureDb: Double = 6.0): Budget {
        val eirp = txDbm + txGainDbi - txCableDb
        val loss = fspl(km, mhz) + extraLossDb
        val rx = eirp - loss + rxGainDbi - rxCableDb
        val sens = sensitivityDbm(p.bandwidthKHz, p.spreadingFactor, noiseFigureDb)
        val maxLoss = eirp + rxGainDbi - rxCableDb - sens - extraLossDb
        return Budget(eirp, loss, rx, sens, rx - sens, fsplDistanceKm(maxLoss, mhz))
    }

    /** Radius in metres of the first Fresnel zone at a point [d1Km] from one end and [d2Km] from the other. */
    fun fresnelM(d1Km: Double, d2Km: Double, mhz: Double): Double = 17.32 * sqrt(d1Km * d2Km / ((mhz / 1000) * (d1Km + d2Km)))

    /** Radio horizon in km between two antennas at [h1M] and [h2M] above flat ground (4/3 earth). */
    fun horizonKm(h1M: Double, h2M: Double): Double = 4.12 * (sqrt(h1M) + sqrt(h2M))

    /** Typical coax loss per 100 m at 900 MHz (maker tables), scaled with the square root of frequency elsewhere. */
    enum class Coax(val label: String, val dbPer100mAt900: Double) {
        RG174("RG-174", 70.0), RG58("RG-58", 40.0), LMR195("LMR-195", 36.4), LMR240("LMR-240", 25.9),
        LMR400("LMR-400", 12.8), LMR600("LMR-600", 8.2), HELIAX_HALF("1/2\" Heliax", 7.0);
        fun lossDb(m: Double, mhz: Double): Double = dbPer100mAt900 * sqrt(mhz / 900) * m / 100
    }

    /** Each connector or adapter, a typical figure. */
    const val CONNECTOR_DB = 0.15

    fun mw(dbm: Double): Double = 10.0.pow(dbm / 10)
    fun dbm(mw: Double): Double = 10 * log10(mw)

    data class Vswr(val returnLossDb: Double, val reflectedPct: Double, val mismatchLossDb: Double)
    fun vswr(v: Double): Vswr {
        require(v >= 1.0)
        val g = (v - 1) / (v + 1)
        val refl = g * g
        return Vswr(if (g == 0.0) Double.POSITIVE_INFINITY else -20 * log10(g), refl * 100, -10 * log10(1 - refl))
    }

    data class AirBudget(val airtimeMs: Double, val perHour: Int?, val channelPctAt: (Int) -> Double)

    /** One message's airtime, and how many fit an hour under a duty-cycle limit (null when the region has none). */
    fun airBudget(payloadBytes: Int, p: LoraParams, dutyCyclePct: Int?): AirBudget {
        val ms = Airtime.ms(payloadBytes, p)
        val per = dutyCyclePct?.takeIf { it < 100 }?.let { floor(3_600_000.0 * it / 100 / ms).toInt() }
        return AirBudget(ms, per) { perHour -> perHour * ms / 3_600_000.0 * 100 }
    }
}
