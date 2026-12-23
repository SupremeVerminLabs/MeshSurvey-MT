package meshsurvey.core.planner

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import meshsurvey.core.plan.LinkCheck

/**
 * The radio side of a node as the planner models it, whatever its protocol: power, antenna, feedline, frequency and receiver limit
 * (given directly, or from bandwidth and spreading factor). [protocol] is information only: the propagation maths is the same for
 * every radio, and no profile implies that two protocols can talk to each other.
 *
 * Node Builder builds reach the planner as equipment profiles, which the planner lists as radios. [costUsd] is a build's
 * estimated cost, for network totals.
 */
data class RadioProfile(
    val id: String,
    val name: String,
    val protocol: String? = null,
    val txPowerDbm: Double = 22.0,
    val antennaGainDbi: Double = 2.15,
    /** Feedline and connectors, dB. */
    val cableLossDb: Double = 0.0,
    val freqMhz: Double = 915.0,
    val bandwidthKHz: Double? = 250.0,
    val spreadingFactor: Int? = 11,
    /** A measured or datasheet receiver limit, dBm; when null it is estimated from bandwidth and spreading factor. */
    val sensitivityDbm: Double? = null,
    val noiseFigureDb: Double = 6.0,
    /** Usual antenna height above the ground for this kind of install, m. */
    val antennaM: Double = 1.5,
    val costUsd: Double? = null,
    /** "built-in", "user", "node-builder" or "radio" (read from a connected radio). */
    val source: String = "built-in",
) {
    val receiverLimitDbm: Double get() = sensitivityDbm ?: run {
        val bw = bandwidthKHz; val sf = spreadingFactor
        if (bw != null && sf != null) LinkCheck.estimatedSensitivityDbm(bw, sf, noiseFigureDb) else LinkCheck.DEFAULT_RADIO.sensitivityDbm
    }

    fun problems(): List<String> = buildList {
        if (!(txPowerDbm in -10.0..47.0)) add("Transmit power must be -10 to 47 dBm")
        if (!(antennaGainDbi in -10.0..30.0)) add("Antenna gain must be -10 to 30 dBi")
        if (!(cableLossDb in 0.0..30.0)) add("Feedline loss must be 0 to 30 dB")
        if (!(freqMhz in 20.0..6_000.0)) add("Frequency must be 20 to 6000 MHz")
        if (!(antennaM in 0.5..300.0)) add("Antenna height must be 0.5 to 300 m")
        sensitivityDbm?.let { if (!(it in -160.0..-40.0)) add("Receiver limit must be -160 to -40 dBm") }
    }

    /**
     * This radio transmitting to [listener] (a handheld by default): the planner's radio for coverage from it. The weaker direction of
     * a two-way link is checked with [twoWayMarginDb].
     */
    fun toward(listener: RadioProfile = HANDHELD, listenerM: Double = listener.antennaM, clutterM: Double = 0.0): PlannerRadio = PlannerRadio(
        txPowerDbm = txPowerDbm, txGainDbi = antennaGainDbi, rxGainDbi = listener.antennaGainDbi, cableLossDb = cableLossDb + listener.cableLossDb,
        sensitivityDbm = listener.receiverLimitDbm, freqMhz = freqMhz, antennaM = antennaM, listenerM = listenerM, clutterM = clutterM)

    /** For a basic transmission loss, the margin in the weaker direction between this radio and [other], dB. */
    fun twoWayMarginDb(other: RadioProfile, lossDb: Double): Double =
        minOf(toward(other).marginDb(lossDb), other.toward(this).marginDb(lossDb))

    companion object {
        /** A handheld on Meshtastic Long Fast: the default listener. */
        val HANDHELD = RadioProfile("handheld", "Handheld node (22 dBm, 2.15 dBi)", null)
    }
}

/** Built-in generic profiles, and the JSON form scenarios save them in. Generic on purpose: real builds come from Node Builder. */
object RadioProfiles {
    val builtIn: List<RadioProfile> = listOf(
        RadioProfile.HANDHELD,
        RadioProfile("vehicle", "Vehicle node, roof antenna (22 dBm, 5 dBi, 1 dB cable)", null, antennaGainDbi = 5.0, cableLossDb = 1.0, antennaM = 2.0),
        RadioProfile("solar-repeater", "Solar repeater on a 6 m mast (22 dBm, 5.8 dBi)", null, antennaGainDbi = 5.8, cableLossDb = 0.5, antennaM = 6.0),
        RadioProfile("high-power", "High-power node on a mast (30 dBm, 5.8 dBi, 1.5 dB cable)", null, txPowerDbm = 30.0, antennaGainDbi = 5.8, cableLossDb = 1.5, antennaM = 10.0),
        RadioProfile("mt-medium-fast", "Meshtastic Medium Fast (250 kHz, SF9)", "meshtastic", spreadingFactor = 9),
        RadioProfile("mt-short-fast", "Meshtastic Short Fast (250 kHz, SF7)", "meshtastic", spreadingFactor = 7),
        RadioProfile("mt-long-moderate", "Meshtastic Long Moderate (125 kHz, SF11)", "meshtastic", bandwidthKHz = 125.0),
    )

    fun toJson(p: RadioProfile): JsonObject = buildJsonObject {
        put("id", p.id); put("name", p.name); p.protocol?.let { put("protocol", it) }
        put("tx", p.txPowerDbm); put("gain", p.antennaGainDbi); put("cable", p.cableLossDb); put("freq", p.freqMhz)
        p.bandwidthKHz?.let { put("bw", it) }; p.spreadingFactor?.let { put("sf", it) }; p.sensitivityDbm?.let { put("sens", it) }
        put("nf", p.noiseFigureDb); put("height", p.antennaM); p.costUsd?.let { put("cost", it) }; put("source", p.source)
    }

    fun fromJson(o: JsonObject): RadioProfile? = runCatching {
        fun s(k: String) = (o[k] as? JsonPrimitive)?.content
        fun d(k: String) = s(k)?.toDoubleOrNull()
        RadioProfile(s("id")!!, s("name") ?: s("id")!!, s("protocol"), d("tx") ?: 22.0, d("gain") ?: 2.15, d("cable") ?: 0.0, d("freq") ?: 915.0,
            d("bw"), s("sf")?.toIntOrNull(), d("sens"), d("nf") ?: 6.0, d("height") ?: 1.5, d("cost"), s("source") ?: "user")
    }.getOrNull()?.takeIf { it.problems().isEmpty() }
}
