package meshsurvey.core.fleet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import meshsurvey.core.plan.RfCalc
import kotlin.math.pow

/**
 * The feed line of one install: which cable, how long, how many connectors, the frequency and the radio's output, as the
 * user typed them. Kept beside the deployment records under its own key and version, keyed by record id, so older records
 * simply have none (every field null). Nothing here is read from free text, and nothing is ever written to a radio.
 */
data class FeedLine(
    val coax: RfCalc.Coax? = null,
    val metres: Double? = null,
    val connectors: Int? = null,
    val mhz: Double? = null,
    val inputMw: Double? = null,
) {
    /** True when every field needed for a loss figure has been given and is in range. */
    val complete: Boolean get() = coax != null && valid(metres, connectors, mhz, inputMw)

    /** Modelled loss in dB, or null when the line isn't complete. Typical maker figures, not a measurement. */
    val lossDb: Double? get() = if (!complete) null else coax!!.lossDb(metres!!, mhz!!) + connectors!! * RfCalc.CONNECTOR_DB

    /** Power left at the antenna in mW, or null when the line isn't complete. */
    val outputMw: Double? get() = lossDb?.let { inputMw!! * 10.0.pow(-it / 10.0) }

    companion object {
        fun valid(metres: Double?, connectors: Int?, mhz: Double?, inputMw: Double?) =
            metres != null && metres.isFinite() && metres in 0.0..500.0 &&
                connectors != null && connectors in 0..20 &&
                mhz != null && mhz.isFinite() && mhz in 100.0..6000.0 &&
                inputMw != null && inputMw.isFinite() && inputMw in 0.0..10_000.0
    }
}

object FeedLines {
    const val META_KEY = "deployments.feedlines"
    private const val VERSION = 1

    fun encode(lines: Map<Long, FeedLine>): String = buildJsonObject {
        put("v", VERSION)
        put("items", buildJsonObject {
            lines.forEach { (id, f) ->
                put(id.toString(), buildJsonObject {
                    f.coax?.let { put("coax", it.name) }
                    f.metres?.let { put("metres", it) }
                    f.connectors?.let { put("connectors", it) }
                    f.mhz?.let { put("mhz", it) }
                    f.inputMw?.let { put("inputMw", it) }
                })
            }
        })
    }.toString()

    /**
     * Nothing stored, a damaged record or a newer version all give an empty map, and an entry that doesn't parse is
     * skipped, so one bad line never loses the others. Out-of-range numbers come back as null, never clamped.
     */
    fun decode(text: String?): Map<Long, FeedLine> {
        if (text.isNullOrBlank()) return emptyMap()
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return emptyMap()
        if ((root["v"] as? JsonPrimitive)?.content?.toIntOrNull() != VERSION) return emptyMap()
        val items = root["items"] as? JsonObject ?: return emptyMap()
        return items.entries.mapNotNull { (k, el) ->
            val id = k.toLongOrNull() ?: return@mapNotNull null
            val o = el as? JsonObject ?: return@mapNotNull null
            fun d(key: String) = (o[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }
            id to FeedLine(
                coax = (o["coax"] as? JsonPrimitive)?.content?.let { n -> RfCalc.Coax.entries.firstOrNull { it.name == n } },
                metres = d("metres")?.takeIf { it in 0.0..500.0 },
                connectors = d("connectors")?.takeIf { it == kotlin.math.floor(it) && it in 0.0..20.0 }?.toInt(),
                mhz = d("mhz")?.takeIf { it in 100.0..6000.0 },
                inputMw = d("inputMw")?.takeIf { it in 0.0..10_000.0 },
            )
        }.toMap()
    }
}
