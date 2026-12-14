package meshsurvey.core.plan

import meshsurvey.core.radio.Airtime
import meshsurvey.core.radio.LoraParams
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Field Edition solar and battery planner for a node left out on its own: how much power it uses a day, what a panel brings
 * back in the darkest month, how long the battery lasts with no sun, and what panel and battery would be enough.
 *
 * Every figure is a model. The board currents are rough typical figures for a common setup (screen off, Bluetooth on, no
 * Wi-Fi) and differ by firmware, settings and board revision; the screen lets you type a measured figure instead. Sun hours
 * are what you type: "peak sun hours" means the panel's rated output for that many hours, which is less than daylight.
 */
object SolarPlan {
    /** A board's rough currents at 3.7 V: listening with the radio on, the extra while sending at full power, GPS and screen. */
    data class Board(val id: String, val name: String, val listenMa: Double, val txExtraMa: Double, val gpsMa: Double, val screenMa: Double)

    val boards = listOf(
        Board("rak4631", "RAK WisBlock 4631", 11.0, 110.0, 25.0, 0.0),
        Board("techo", "LilyGO T-Echo", 9.0, 110.0, 25.0, 0.0),
        Board("nrf-tracker", "nRF52 tracker (T1000-E, XIAO)", 8.0, 110.0, 20.0, 0.0),
        Board("heltec-v3", "Heltec V3", 48.0, 110.0, 0.0, 12.0),
        Board("tbeam", "LilyGO T-Beam", 55.0, 110.0, 30.0, 12.0),
        Board("custom", "Measured by me", 0.0, 0.0, 0.0, 0.0),
    )

    /** How busy the node is: messages it sends an hour, its own and those it repeats for others. */
    data class Role(val id: String, val name: String, val sendsPerHour: Int)

    val roles = listOf(
        Role("client", "Client, own updates only", 4),
        Role("quiet", "Repeater, quiet mesh", 30),
        Role("busy", "Repeater, busy mesh", 200),
    )

    data class Inputs(
        val listenMa: Double,
        val txExtraMa: Double,
        val gpsMa: Double = 0.0,
        val gpsOn: Boolean = false,
        val screenMa: Double = 0.0,
        /** Share of the day the screen is lit, 0..1. */
        val screenShare: Double = 0.0,
        val sendsPerHour: Int,
        val messageBytes: Int = 40,
        val params: LoraParams,
        val batteryMah: Double,
        val batteryV: Double = 3.7,
        /** Below freezing, a lithium cell gives less and must not be charged; the planner then counts only 60 % as usable. */
        val cold: Boolean = false,
        val panelW: Double,
        /** Peak sun hours in the darkest month. */
        val worstSunH: Double,
        /** Peak sun hours in the brightest month. */
        val bestSunH: Double,
        /** Charger, wiring, panel angle and dirt together: about 0.6 for a small board charger, 0.75 with an MPPT charger. */
        val efficiency: Double = 0.6,
        val southern: Boolean = false,
        /** Days in a row of heavy cloud to plan for, when the panel brings in only [CLOUDY_SHARE] of the darkest month's figure. */
        val cloudyDays: Int = 3,
        /** Days the battery should carry the node with no sun at all. */
        val autonomyDays: Int = 3,
    )

    const val CLOUDY_SHARE = 0.2
    private const val SAFETY = 1.5

    data class Month(val index: Int, val sunH: Double, val harvestWh: Double, val loadWh: Double) { val balanceWh get() = harvestWh - loadWh }

    data class Result(
        val averageMa: Double,
        val txShare: Double,
        val loadWhPerDay: Double,
        val usableBatteryWh: Double,
        /** Days a full battery lasts with no sun at all. */
        val noSunDays: Double,
        val worstHarvestWh: Double,
        /** Harvest minus use in the darkest month, per day. */
        val worstBalanceWh: Double,
        /** Days to empty in the darkest month if the balance is negative; null when the panel keeps up. */
        val worstMonthDaysToEmpty: Double?,
        /** Lowest charge, 0..1, after [Inputs.cloudyDays] of heavy cloud in the darkest month, starting full. */
        val lowestAfterCloud: Double,
        val months: List<Month>,
        /** Panel watts that would cover the darkest month with half again to spare. */
        val panelNeededW: Double,
        /** Battery mAh that would carry the node for [Inputs.autonomyDays] with no sun. */
        val batteryNeededMah: Double,
        val verdict: Verdict,
    )

    enum class Verdict { RUNS_ALL_YEAR, TIGHT, SHORT_IN_WINTER, SHORT_ALL_YEAR }

    /** Peak sun hours for month [m] (0 = January), a smooth curve from the darkest month (December, or June in the south). */
    fun sunHours(m: Int, worst: Double, best: Double, southern: Boolean): Double {
        val darkest = if (southern) 5 else 11
        val phase = 2 * PI * ((m - darkest + 12) % 12) / 12.0
        return worst + (best - worst) * (1 - cos(phase)) / 2
    }

    fun run(i: Inputs): Result {
        val airtimeMs = Airtime.ms(i.messageBytes + Airtime.MESH_HEADER_BYTES, i.params)
        val txShare = min(1.0, i.sendsPerHour * airtimeMs / 3_600_000.0)
        val avgMa = i.listenMa + (if (i.gpsOn) i.gpsMa else 0.0) + i.screenMa * i.screenShare.coerceIn(0.0, 1.0) + i.txExtraMa * txShare
        val load = avgMa * i.batteryV * 24 / 1000.0
        val usable = i.batteryMah * i.batteryV / 1000.0 * (if (i.cold) 0.6 else 0.8)
        val eff = i.efficiency.coerceIn(0.05, 1.0)
        val worstHarvest = i.panelW * i.worstSunH * eff
        val balance = worstHarvest - load
        val months = (0 until 12).map { m ->
            val s = sunHours(m, i.worstSunH, i.bestSunH, i.southern)
            Month(m, s, i.panelW * s * eff, load)
        }
        // Heavy cloud in the darkest month: start full, then day by day lose the use and gain a fifth of the usual harvest.
        var charge = usable
        var lowest = usable
        repeat(max(0, i.cloudyDays)) {
            charge = (charge - load + worstHarvest * CLOUDY_SHARE).coerceIn(0.0, usable)
            lowest = min(lowest, charge)
        }
        val noSun = if (load > 0) usable / load else Double.POSITIVE_INFINITY
        val toEmpty = if (balance < 0) usable / -balance else null
        val panelNeeded = if (i.worstSunH > 0) load * SAFETY / (i.worstSunH * eff) else Double.POSITIVE_INFINITY
        val battNeeded = load * max(1, i.autonomyDays) / (i.batteryV * (if (i.cold) 0.6 else 0.8)) * 1000
        val bestBalance = months.maxOf { it.balanceWh }
        val verdict = when {
            bestBalance < 0 -> Verdict.SHORT_ALL_YEAR
            balance < 0 -> Verdict.SHORT_IN_WINTER
            worstHarvest < load * SAFETY || (usable > 0 && lowest / usable < 0.3) -> Verdict.TIGHT
            else -> Verdict.RUNS_ALL_YEAR
        }
        return Result(avgMa, txShare, load, usable, noSun, worstHarvest, balance, toEmpty,
            if (usable > 0) lowest / usable else 0.0, months, panelNeeded, ceil(battNeeded / 100) * 100, verdict)
    }
}
