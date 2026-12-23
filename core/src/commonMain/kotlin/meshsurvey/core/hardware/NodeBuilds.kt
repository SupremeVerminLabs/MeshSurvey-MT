package meshsurvey.core.hardware

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import meshsurvey.core.model.AntennaType
import meshsurvey.core.model.EquipmentProfile
import meshsurvey.core.model.Mounting
import meshsurvey.core.model.Placement
import meshsurvey.core.plan.RfCalc
import meshsurvey.core.plan.SolarPlan
import meshsurvey.core.radio.LoraParams
import kotlin.math.min

/** One line of a build: a catalog part, how many, and (for a cable) its length or (for a module) its slot. */
data class BuildLine(val itemId: String, val qty: Int = 1, val slot: String? = null, val metres: Double? = null)

/**
 * A virtual node: catalog parts plus the few settings the estimates need. Kept in the app's database as JSON on this device;
 * a build never talks to a radio. [priceUsd] holds prices the user typed, by catalog id, which win over catalog prices.
 */
data class NodeBuild(
    val id: String,
    val name: String,
    val lines: List<BuildLine> = emptyList(),
    val antennaHeightM: Double? = null,
    /** The radio's set output in dBm; null uses the chip's top power. */
    val txDbm: Double? = null,
    val mhz: Double = 915.0,
    /** A [SolarPlan.roles] id: how busy the node is. */
    val role: String = "quiet",
    val gpsOn: Boolean = false,
    val screenShare: Double = 0.0,
    /** Peak sun hours in the darkest and brightest months, as typed (or from the solar planner). */
    val worstSunH: Double = 2.0,
    val bestSunH: Double = 6.0,
    val southern: Boolean = false,
    val cold: Boolean = false,
    /** Measured currents that replace the catalog's rough ones. */
    val measuredListenMa: Double? = null,
    val measuredTxExtraMa: Double? = null,
    val priceUsd: Map<String, Double> = emptyMap(),
    val outdoor: Boolean = true,
    val notes: String = "",
    val createdMs: Long = 0,
    val updatedMs: Long = 0,
    /** Installation checklist lines the user has ticked, by their text. */
    val checked: Set<String> = emptySet(),
) {
    fun withLine(line: BuildLine) = copy(lines = lines + line)
    fun without(index: Int) = copy(lines = lines.filterIndexed { i, _ -> i != index })
}

/** Builds in the database: encode and decode, tolerant of fields it doesn't know. */
object NodeBuilds {
    const val META_KEY = "builder_builds"
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(list: List<NodeBuild>): String = buildJsonObject {
        put("version", 1)
        put("builds", buildJsonArray { list.forEach { add(toJson(it)) } })
    }.toString()

    fun toJson(b: NodeBuild) = buildJsonObject {
        put("id", b.id); put("name", b.name)
        put("lines", buildJsonArray { b.lines.forEach { l -> add(buildJsonObject { put("item", l.itemId); if (l.qty != 1) put("qty", l.qty)
            l.slot?.let { put("slot", it) }; l.metres?.let { put("metres", it) } }) } })
        b.antennaHeightM?.let { put("antennaHeightM", it) }; b.txDbm?.let { put("txDbm", it) }
        put("mhz", b.mhz); put("role", b.role); put("gpsOn", b.gpsOn); put("screenShare", b.screenShare)
        put("worstSunH", b.worstSunH); put("bestSunH", b.bestSunH); put("southern", b.southern); put("cold", b.cold)
        b.measuredListenMa?.let { put("measuredListenMa", it) }; b.measuredTxExtraMa?.let { put("measuredTxExtraMa", it) }
        if (b.priceUsd.isNotEmpty()) put("priceUsd", buildJsonObject { b.priceUsd.forEach { (k, v) -> put(k, v) } })
        put("outdoor", b.outdoor)
        if (b.notes.isNotBlank()) put("notes", b.notes)
        put("createdMs", b.createdMs); put("updatedMs", b.updatedMs)
        if (b.checked.isNotEmpty()) put("checked", buildJsonArray { b.checked.forEach { add(JsonPrimitive(it)) } })
    }

    fun decode(text: String?): List<NodeBuild> {
        if (text.isNullOrBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return emptyList()
        return (root["builds"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::fromJson) } ?: emptyList()
    }

    private fun JsonObject.p(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.d(k: String) = p(k)?.doubleOrNull?.takeIf { it.isFinite() }

    fun fromJson(o: JsonObject): NodeBuild? {
        val id = o.p("id")?.contentOrNull ?: return null
        val lines = (o["lines"] as? JsonArray)?.mapNotNull { e ->
            val l = e as? JsonObject ?: return@mapNotNull null
            BuildLine(l.p("item")?.contentOrNull ?: return@mapNotNull null, (l.p("qty")?.intOrNull ?: 1).coerceIn(1, 999),
                l.p("slot")?.contentOrNull, l.d("metres")?.takeIf { it > 0 })
        } ?: emptyList()
        return NodeBuild(
            id, o.p("name")?.contentOrNull ?: "Build", lines, o.d("antennaHeightM"), o.d("txDbm"), o.d("mhz") ?: 915.0,
            o.p("role")?.contentOrNull ?: "quiet", o.p("gpsOn")?.booleanOrNull ?: false, (o.d("screenShare") ?: 0.0).coerceIn(0.0, 1.0),
            o.d("worstSunH") ?: 2.0, o.d("bestSunH") ?: 6.0, o.p("southern")?.booleanOrNull ?: false, o.p("cold")?.booleanOrNull ?: false,
            o.d("measuredListenMa"), o.d("measuredTxExtraMa"),
            (o["priceUsd"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.doubleOrNull?.let { k to it } }?.toMap() ?: emptyMap(),
            o.p("outdoor")?.booleanOrNull ?: true, o.p("notes")?.contentOrNull ?: "",
            o.p("createdMs")?.longOrNull ?: 0, o.p("updatedMs")?.longOrNull ?: 0,
            (o["checked"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet() ?: emptySet(),
        )
    }

    fun upsert(list: List<NodeBuild>, b: NodeBuild) = if (list.any { it.id == b.id }) list.map { if (it.id == b.id) b else it } else list + b

    /**
     * Builds read from a file (for moving them between a computer and a phone). Ids that clash with builds already here get a
     * new id, so importing never overwrites a build; returns the merged list and how many were added.
     */
    fun importFile(existing: List<NodeBuild>, text: String, newId: (Int) -> String): Pair<List<NodeBuild>, Int> {
        val incoming = decode(text)
        var out = existing
        incoming.forEachIndexed { i, b -> out = out + (if (out.any { it.id == b.id }) b.copy(id = newId(i)) else b) }
        return out to incoming.size
    }
}

/**
 * Estimates for a build: power use, battery and solar, the antenna side and cost. Every figure is a model built from the
 * catalog's rough figures and the user's settings, and each comes with what it was worked out from and what was missing,
 * so the screen never shows a number without saying how firm it is. Changing one part changes only the figures that use it.
 */
object BuildPerformance {
    private val RADIO_KINDS = listOf(HwCategory.CORE, HwCategory.DEVICE, HwCategory.HANDHELD, HwCategory.SOLAR_REPEATER, HwCategory.DEV_BOARD, HwCategory.TRANSCEIVER)

    class Figure(val key: String, val label: String, val value: Double?, val unit: String, val from: List<String>, val missing: List<String> = emptyList()) {
        val known get() = value != null && value.isFinite()
    }

    class Result(
        val radio: HwItem?,
        val figures: List<Figure>,
        val solar: SolarPlan.Result?,
        val unknownParts: List<String>,
        val notes: List<String>,
    ) {
        operator fun get(key: String): Figure? = figures.firstOrNull { it.key == key }
    }

    /** Parts of the build with their catalog entries; ids not in the catalog are listed as unknown. */
    private fun parts(b: NodeBuild, cat: HardwareCatalog) = b.lines.mapNotNull { l -> cat[l.itemId]?.let { l to it } }

    fun run(b: NodeBuild, cat: HardwareCatalog, params: LoraParams = LoraParams(250.0, 11, 5)): Result {
        val parts = parts(b, cat)
        val unknown = b.lines.map { it.itemId }.filter { cat[it] == null }
        val notes = mutableListOf<String>()
        val radio = parts.map { it.second }.firstOrNull { it.category in RADIO_KINDS && (it.radio != null || it.power != null) }
            ?: parts.map { it.second }.firstOrNull { it.category in RADIO_KINDS }
        val radios = parts.count { it.second.category in RADIO_KINDS }
        if (radios > 1) notes += "More than one radio board in this build; the figures use ${radio?.name}"
        if (radio == null) notes += "No radio board in this build yet"

        // --- power ---
        val p = radio?.power
        val listen = b.measuredListenMa ?: p?.listenMa
        val txExtra = b.measuredTxExtraMa ?: p?.txExtraMa
        val powerMissing = buildList {
            if (listen == null) add("the radio board's listening current")
            if (txExtra == null) add("the extra current while sending")
            parts.filter { it.second.category == HwCategory.MODULE && it.second.power == null }.forEach { add("${it.second.model}'s own draw") }
        }
        val role = SolarPlan.roles.firstOrNull { it.id == b.role } ?: SolarPlan.roles[1]
        val moduleMa = parts.filter { it.second.category == HwCategory.MODULE }.sumOf { (l, i) -> (i.power?.listenMa ?: 0.0) * l.qty }
        // --- storage and panel ---
        val batteries = parts.filter { it.second.battery != null }
        val batteryMah = batteries.sumOf { (l, i) -> i.battery!!.mah * l.qty }.takeIf { batteries.isNotEmpty() }
        val batteryV = batteries.firstOrNull()?.second?.battery?.volts ?: 3.7
        if (batteries.map { it.second.battery!!.volts }.distinct().size > 1) notes += "Batteries of different voltages; the figures treat them as one pack at ${batteryV} V"
        val panels = parts.filter { it.second.solar != null }
        val panelW = panels.sumOf { (l, i) -> i.solar!!.watts * l.qty }
        val charger = parts.firstOrNull { it.second.charger != null }?.second
        val eff = charger?.charger?.efficiency ?: 0.6
        if (panels.isNotEmpty() && charger == null) notes += "No charger part, so 60 % of the panel's rated output is counted (a simple board charger)"
        BuildExport.solarVoltageWarning(b, cat)?.let { notes += it }
        val solar = if (listen != null && txExtra != null) SolarPlan.run(SolarPlan.Inputs(
            listenMa = listen + moduleMa, txExtraMa = txExtra, gpsMa = p?.gpsMa ?: 0.0, gpsOn = b.gpsOn, screenMa = p?.screenMa ?: 0.0,
            screenShare = b.screenShare, sendsPerHour = role.sendsPerHour, params = params, batteryMah = batteryMah ?: 0.0, batteryV = batteryV,
            cold = b.cold, panelW = panelW, worstSunH = b.worstSunH, bestSunH = b.bestSunH, efficiency = eff, southern = b.southern)) else null
        val from = listOfNotNull(radio?.name?.let { "$it (${if (b.measuredListenMa != null) "your measured current" else "catalog's rough current"})" }, "${role.name.lowercase()} (${role.sendsPerHour} sends an hour)")

        // --- antenna side ---
        val ant = parts.firstOrNull { it.second.antenna != null }?.second
        val gain = ant?.antenna?.gainDbi
        val cableLoss = parts.filter { it.second.feedline != null }.sumOf { (l, i) ->
            val coax = RfCalc.Coax.entries.firstOrNull { it.name.equals(i.feedline!!.coax, true) }
            val m = (l.metres ?: i.feedline!!.metres ?: 1.0) * l.qty
            coax?.lossDb(m, b.mhz) ?: run { notes += "${i.model}: cable type ${i.feedline!!.coax} isn't in the RF calculator's list"; 0.0 }
        }
        val connectors = parts.filter { it.second.category == HwCategory.CONNECTOR }.sumOf { it.first.qty }
        val lineLoss = cableLoss + connectors * RfCalc.CONNECTOR_DB
        val chipMax = radio?.radio?.maxTxDbm
        val tx = when {
            b.txDbm != null && chipMax != null -> min(b.txDbm, chipMax)
            else -> b.txDbm ?: chipMax
        }
        if (b.txDbm != null && chipMax != null && b.txDbm > chipMax) notes += "Set output ${b.txDbm} dBm is above the chip's ${chipMax} dBm, so ${chipMax} dBm is used"
        val eirp = if (tx != null && gain != null) tx + gain - lineLoss else null

        // --- cost ---
        val priced = parts.map { (l, i) -> Triple(l, i, b.priceUsd[i.id] ?: i.costUsd) }
        val noPrice = priced.filter { it.third == null }.map { it.second.model }.distinct()
        val cost = priced.sumOf { (l, _, c) -> (c ?: 0.0) * l.qty }.takeIf { priced.any { it.third != null } }

        val figures = listOf(
            Figure("avgMa", "Average draw", solar?.averageMa, "mA", from, powerMissing),
            Figure("whDay", "Energy a day", solar?.loadWhPerDay, "Wh", from, powerMissing),
            Figure("noSunDays", "Days on a full battery with no sun", solar?.noSunDays?.takeIf { batteryMah != null }, "days",
                batteries.map { it.second.name }, listOfNotNull("a battery".takeIf { batteryMah == null }) + powerMissing),
            Figure("winterBalance", "Darkest month, panel minus use", solar?.worstBalanceWh?.takeIf { panels.isNotEmpty() }, "Wh/day",
                panels.map { it.second.name } + listOfNotNull(charger?.name) + "${b.worstSunH} peak sun hours",
                listOfNotNull("a solar panel".takeIf { panels.isEmpty() }) + powerMissing),
            Figure("panelNeeded", "Panel that would cover the darkest month", solar?.panelNeededW, "W", from, powerMissing),
            Figure("txDbm", "Radio output", tx, "dBm", listOfNotNull(radio?.name, "your setting".takeIf { b.txDbm != null }), listOfNotNull("the radio's top power".takeIf { tx == null })),
            Figure("gain", "Antenna gain", gain, "dBi", listOfNotNull(ant?.name), listOfNotNull("an antenna with a gain figure".takeIf { gain == null })),
            Figure("horizonGain", "Antenna gain toward the horizon", ant?.antenna?.gainToward(0.0), "dBi", listOfNotNull(ant?.name?.let { "$it's beam widths (a model)" }),
                listOfNotNull("the antenna's vertical beam width".takeIf { ant?.antenna?.beamV == null })),
            Figure("lineLoss", "Cable and connector loss", lineLoss, "dB", parts.filter { it.second.feedline != null || it.second.category == HwCategory.CONNECTOR }.map { it.second.name }),
            Figure("eirp", "Effective radiated power (EIRP)", eirp, "dBm", listOfNotNull(radio?.name, ant?.name), listOfNotNull("radio output".takeIf { tx == null }, "antenna gain".takeIf { gain == null })),
            Figure("height", "Antenna height", b.antennaHeightM, "m", listOf("your setting"), listOfNotNull("an antenna height".takeIf { b.antennaHeightM == null })),
            Figure("cost", "Parts cost", cost, "USD", priced.filter { it.third != null }.map { it.second.name }, noPrice.map { "a price for $it" }),
        )
        return Result(radio, figures, solar, unknown, notes)
    }

    /** One row of a comparison: the figure in each build and the change, plus which parts differ. */
    class Row(val key: String, val label: String, val unit: String, val a: Double?, val b: Double?) {
        val delta: Double? get() = if (a != null && b != null) b - a else null
    }

    class Comparison(val rows: List<Row>, val onlyInA: List<String>, val onlyInB: List<String>)

    fun compare(a: NodeBuild, b: NodeBuild, cat: HardwareCatalog): Comparison {
        val ra = run(a, cat); val rb = run(b, cat)
        val rows = ra.figures.map { f -> Row(f.key, f.label, f.unit, f.value, rb[f.key]?.value) }
        fun ids(x: NodeBuild) = x.lines.groupBy { it.itemId }.mapValues { e -> e.value.sumOf { it.qty } }
        val ia = ids(a); val ib = ids(b)
        fun name(id: String) = cat[id]?.name ?: id
        val onlyA = (ia.keys + ib.keys).filter { (ia[it] ?: 0) > (ib[it] ?: 0) }.map { "${name(it)} ×${(ia[it] ?: 0) - (ib[it] ?: 0)}" }
        val onlyB = (ia.keys + ib.keys).filter { (ib[it] ?: 0) > (ia[it] ?: 0) }.map { "${name(it)} ×${(ib[it] ?: 0) - (ia[it] ?: 0)}" }
        return Comparison(rows, onlyA, onlyB)
    }

    /** Which figures change when one part is swapped for another: the keys whose value differs. */
    fun changedBy(build: NodeBuild, index: Int, replacement: String, cat: HardwareCatalog): List<Row> {
        val swapped = build.copy(lines = build.lines.mapIndexed { i, l -> if (i == index) l.copy(itemId = replacement) else l })
        return compare(build, swapped, cat).rows.filter { r -> r.a != r.b }
    }

    /**
     * The build as an equipment profile, so surveys, link checks and the propagation planner can use its radio, antenna,
     * height and cable. Only what the build actually says is filled in; the rest stays unknown.
     */
    fun toEquipmentProfile(b: NodeBuild, cat: HardwareCatalog, id: String, nowMs: Long): EquipmentProfile {
        val parts = parts(b, cat).map { it.second }
        val radio = parts.firstOrNull { it.category in RADIO_KINDS }
        val ant = parts.firstOrNull { it.antenna != null }
        val cable = parts(b, cat).firstOrNull { it.second.feedline != null }
        val box = parts.firstOrNull { it.category == HwCategory.ENCLOSURE }
        val handheld = radio?.category == HwCategory.HANDHELD
        return EquipmentProfile(
            id = id, name = b.name, radioMake = radio?.manufacturer?.ifBlank { null }, radioModel = radio?.model,
            chipset = radio?.radio?.chip?.ifBlank { null }, antennaMake = ant?.manufacturer?.ifBlank { null }, antennaModel = ant?.model,
            antennaGainDbi = ant?.antenna?.gainDbi, antennaType = if (ant != null) AntennaType.EXTERNAL else null,
            placement = if (b.outdoor) Placement.OUTDOOR else Placement.INDOOR,
            mounting = when { handheld -> Mounting.HANDHELD; b.antennaHeightM != null -> Mounting.STATIONARY; else -> null },
            antennaHeightM = b.antennaHeightM, feedlineType = cable?.second?.feedline?.coax,
            feedlineLengthM = cable?.let { (l, i) -> l.metres ?: i.feedline?.metres }, enclosure = box?.name,
            notes = "From node builder build \"${b.name}\"", createdMs = nowMs, updatedMs = nowMs,
        )
    }
}
