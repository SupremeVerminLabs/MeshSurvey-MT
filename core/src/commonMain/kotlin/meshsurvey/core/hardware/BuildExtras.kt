package meshsurvey.core.hardware

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** Parts the user already owns, by catalog id and count. Kept on this device. */
object Inventory {
    const val META_KEY = "builder_inventory"
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(m: Map<String, Int>): String = buildJsonObject { m.filterValues { it > 0 }.forEach { (k, v) -> put(k, v) } }.toString()
    fun decode(text: String?): Map<String, Int> = runCatching {
        (json.parseToJsonElement(text ?: return emptyMap()) as JsonObject).mapNotNull { (k, v) -> (v as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }?.let { k to it } }.toMap()
    }.getOrDefault(emptyMap())

    /** What a build still needs once the parts already owned are counted: catalog id to count. */
    fun toBuy(b: NodeBuild, owned: Map<String, Int>): Map<String, Int> {
        val need = b.lines.groupBy { it.itemId }.mapValues { e -> e.value.sumOf { it.qty } }
        return need.mapValues { (id, n) -> (n - (owned[id] ?: 0)).coerceAtLeast(0) }.filterValues { it > 0 }
    }
}

/**
 * An installation checklist made from a build's parts, plus a plain-text report of the build. The checklist is general
 * good practice for the kinds of parts in the build, not advice for one site; the report says every estimate is a model.
 */
object BuildExtras {
    fun checklist(b: NodeBuild, cat: HardwareCatalog): List<String> {
        val parts = b.lines.mapNotNull { cat[it.itemId] }
        val kinds = parts.map { it.category }.toSet()
        return buildList {
            add("Set the region and preset on the radio before it goes up")
            if (HwCategory.ANTENNA in kinds) add("Fit the antenna before powering the radio, so it never sends without one")
            if (parts.any { it.feedline != null } || HwCategory.CONNECTOR in kinds) add("Weatherproof every outdoor connector (self-amalgamating tape, then UV-proof tape)")
            if (parts.any { it.feedline != null }) add("Leave a drip loop in the cable below the case")
            if (HwCategory.ENCLOSURE in kinds) add("Add a vent or a desiccant pack to the case, and point cable glands down")
            if (HwCategory.SOLAR_PANEL in kinds) add("Face the panel toward the equator and check nothing shades it in winter")
            if (parts.any { it.battery?.chemistry?.contains("LiFePO4", true) == true }) add("Use a charger made for LiFePO4 batteries")
            if (parts.any { it.battery != null } && b.cold) add("Keep lithium cells from charging below freezing")
            if (HwCategory.MOUNT in kinds || b.antennaHeightM != null) add("Check the mast or mount is secure and the antenna is clear of metal and walls")
            if (b.antennaHeightM != null && b.antennaHeightM >= 3) add("Work at height safely, and keep clear of power lines")
            if (parts.any { HwCategory.MODULE == it.category }) add("Seat each WisBlock module and fit its screw")
            add("Note the install in Deployments with a photo, so the twin and visits are recorded")
        }
    }

    private fun f(d: Double?): String = when {
        d == null || !d.isFinite() -> "not known"
        kotlin.math.abs(d) >= 100 -> kotlin.math.round(d).toLong().toString()
        else -> (kotlin.math.round(d * 100) / 100.0).toString()
    }

    /** A plain-text report of the build: parts, settings, estimates with their sources, what to buy and the checklist. */
    fun report(b: NodeBuild, cat: HardwareCatalog, owned: Map<String, Int> = emptyMap()): String = buildString {
        val perf = BuildPerformance.run(b, cat)
        appendLine("# ${b.name}")
        appendLine()
        appendLine("Made with MeshSurvey's node builder. Every estimate is a model from rough catalog figures and the settings below, not a measurement.")
        appendLine()
        appendLine("## Parts")
        b.lines.forEach { l ->
            val i = cat[l.itemId]
            val price = b.priceUsd[l.itemId] ?: i?.costUsd
            appendLine("- ${l.qty} × ${i?.name ?: l.itemId}" + (l.metres?.let { ", ${f(it)} m" } ?: "") + (price?.let { ", $${f(it)} each" } ?: ""))
        }
        appendLine()
        appendLine("## Settings")
        appendLine("- Antenna height: ${b.antenna()}")
        appendLine("- Set output: ${b.txDbm?.let { "${f(it)} dBm" } ?: "the chip's top power"}; frequency ${f(b.mhz)} MHz")
        appendLine("- Busy: ${meshsurvey.core.plan.SolarPlan.roles.firstOrNull { it.id == b.role }?.name ?: b.role}; GPS ${if (b.gpsOn) "on" else "off"}")
        appendLine("- Peak sun hours: ${f(b.worstSunH)} in the darkest month, ${f(b.bestSunH)} in the brightest")
        appendLine()
        appendLine("## Estimates")
        perf.figures.forEach { fig ->
            append("- ${fig.label}: ${if (fig.known) "${f(fig.value)} ${fig.unit}" else "not known"}")
            if (fig.known && fig.from.isNotEmpty()) append(" (from ${fig.from.joinToString(", ")})")
            if (fig.missing.isNotEmpty()) append(if (fig.known) "; left out ${fig.missing.joinToString(", ")}" else "; needs ${fig.missing.joinToString(", ")}")
            appendLine()
        }
        perf.notes.forEach { appendLine("- $it") }
        val buy = Inventory.toBuy(b, owned)
        if (owned.isNotEmpty()) {
            appendLine()
            appendLine("## Still to get")
            if (buy.isEmpty()) appendLine("- Nothing: you have every part") else buy.forEach { (id, n) -> appendLine("- $n × ${cat[id]?.name ?: id}") }
        }
        appendLine()
        appendLine("## Installation checklist")
        checklist(b, cat).forEach { appendLine("- [${if (it in b.checked) "x" else " "}] $it") }
        if (b.notes.isNotBlank()) { appendLine(); appendLine("## Notes"); appendLine(b.notes) }
    }

    private fun NodeBuild.antenna() = antennaHeightM?.let { "${f(it)} m" } ?: "not set"
}
