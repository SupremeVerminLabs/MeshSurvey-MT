package meshsurvey.core.sky

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.math.floor

/**
 * The Sun's path over one local day at one place, and how a traced skyline shades it. Everything here is CALCULATED geometry:
 * clouds, refraction, panel output and battery are outside it.
 */
object SunArc {
    const val STEP_MIN = 5

    data class Sample(val ms: Long, val azimuthDeg: Double, val elevationDeg: Double)

    /**
     * Samples from [dayStartMs] to [nextDayStartMs] (local midnights, so a 23- or 25-hour day is handled by the caller's
     * calendar) every [STEP_MIN] minutes. Cache by date and place: it only changes when those do.
     */
    fun day(dayStartMs: Long, nextDayStartMs: Long, lat: Double, lon: Double): List<Sample> {
        require(nextDayStartMs > dayStartMs)
        val out = ArrayList<Sample>()
        var t = dayStartMs
        while (t <= nextDayStartMs) { val (az, el) = SunPosition.at(t, lat, lon); out += Sample(t, az, el); t += STEP_MIN * 60_000L }
        return out
    }

    /** Calendar year (UTC) of [epochMs]. */
    fun yearOf(epochMs: Long): Int {
        // civil from days (Howard Hinnant)
        val z = floor(epochMs / 86_400_000.0).toLong() + 719_468L
        val era = (if (z >= 0) z else z - 146_096) / 146_097
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val m = if (mp < 10) mp + 3 else mp - 9
        return (yoe + era * 400 + if (m <= 2) 1 else 0).toInt()
    }

    enum class Sky { BELOW_HORIZON, CLEAR, BLOCKED, UNSURVEYED }

    /** Minutes of the day in each state. [skyline] null means a flat horizon was assumed, and nothing counts as unsurveyed. */
    data class Exposure(val aboveHorizonMin: Int, val clearMin: Int, val blockedMin: Int, val unsurveyedMin: Int, val flatAssumed: Boolean)

    fun state(s: Sample, skyline: Skyline?): Sky {
        if (s.elevationDeg <= 0.0) return Sky.BELOW_HORIZON
        if (skyline == null) return Sky.CLEAR
        val top = skyline.elevationAt(s.azimuthDeg) ?: return Sky.UNSURVEYED
        return if (s.elevationDeg > top) Sky.CLEAR else Sky.BLOCKED
    }

    fun exposure(samples: List<Sample>, skyline: Skyline?): Exposure {
        var above = 0; var clear = 0; var blocked = 0; var unknown = 0
        // each sample stands for the step after it; the last sample (next midnight) closes the day
        samples.dropLast(1).forEach { s ->
            when (state(s, skyline)) {
                Sky.CLEAR -> { above += STEP_MIN; clear += STEP_MIN }
                Sky.BLOCKED -> { above += STEP_MIN; blocked += STEP_MIN }
                Sky.UNSURVEYED -> { above += STEP_MIN; unknown += STEP_MIN }
                Sky.BELOW_HORIZON -> {}
            }
        }
        return Exposure(above, clear, blocked, unknown, skyline == null)
    }
}

/**
 * A skyline traced at one spot: the top of the trees or ridge, as measured elevation (degrees) by true azimuth, in [BIN_DEG]
 * bins. A bin nobody measured stays empty (unsurveyed); it is never filled in. A trace belongs to the spot it was taken at:
 * [validAt] says whether it still applies after moving.
 */
data class Skyline(val lat: Double, val lon: Double, val savedMs: Long, val bins: Map<Int, Double> = emptyMap(), val label: String = "") {
    fun elevationAt(azimuthDeg: Double): Double? = bins[binOf(azimuthDeg)]

    fun with(azimuthDeg: Double, elevationDeg: Double): Skyline = copy(bins = bins + (binOf(azimuthDeg) to elevationDeg.coerceIn(-10.0, 90.0)))
    fun without(azimuthDeg: Double): Skyline = copy(bins = bins - binOf(azimuthDeg))

    val surveyedDeg: Int get() = bins.size * BIN_DEG.toInt()

    /** Within [MAX_MOVE_M] of where it was traced. */
    fun validAt(lat2: Double, lon2: Double): Boolean = LookAngle.of(lat, lon, null, lat2, lon2, null).distanceM <= MAX_MOVE_M

    companion object {
        const val BIN_DEG = 2.0
        const val MAX_MOVE_M = 30.0
        const val META_KEY = "skylines"

        fun binOf(azimuthDeg: Double): Int = (floor(norm360(azimuthDeg) / BIN_DEG).toInt()) % (360 / BIN_DEG.toInt())
        fun binCentre(bin: Int): Double = bin * BIN_DEG + BIN_DEG / 2

        fun encode(list: List<Skyline>): String = buildJsonObject {
            put("v", 1)
            put("items", buildJsonArray {
                list.forEach { s -> add(buildJsonObject {
                    put("lat", s.lat); put("lon", s.lon); put("saved", s.savedMs); put("label", s.label)
                    put("bins", buildJsonObject { s.bins.entries.sortedBy { it.key }.forEach { (k, v) -> put(k.toString(), v) } })
                }) }
            })
        }.toString()

        fun decode(text: String?): List<Skyline> {
            if (text.isNullOrBlank()) return emptyList()
            val items = runCatching { Json.parseToJsonElement(text).jsonObject["items"] as? JsonArray }.getOrNull() ?: return emptyList()
            return items.mapNotNull { el -> runCatching {
                val o = el.jsonObject
                fun d(k: String) = (o[k] as JsonPrimitive).content.toDouble()
                val bins = (o["bins"] as? JsonObject)?.mapNotNull { (k, v) -> k.toIntOrNull()?.takeIf { it in 0 until 180 }?.let { b -> (v as? JsonPrimitive)?.content?.toDoubleOrNull()?.let { b to it } } }?.toMap() ?: emptyMap()
                Skyline(d("lat"), d("lon"), (o["saved"] as JsonPrimitive).content.toLong(), bins, (o["label"] as? JsonPrimitive)?.content ?: "")
            }.getOrNull() }
        }

        /** The saved trace nearest to here that still applies, if any. */
        fun nearest(list: List<Skyline>, lat: Double, lon: Double): Skyline? =
            list.filter { it.validAt(lat, lon) }.minByOrNull { LookAngle.of(it.lat, it.lon, null, lat, lon, null).distanceM }
    }
}
