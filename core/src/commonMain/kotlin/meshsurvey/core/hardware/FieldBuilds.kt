package meshsurvey.core.hardware

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.max
import kotlin.math.min

/**
 * Estimated WisMesh Repeater Mini V2 layouts from a catalog pack's `field/variants.json`: the published 150 × 100 × 50 mm case
 * envelope with the panel on top, a cell and the boards inside, at positions the pack's designer estimated. Internal
 * placement, cable paths, fasteners, antenna, cell shape and mounts are provisional, so the fit check here only compares the
 * cell's box with each board's box and each box with an estimated cavity. It can't establish fit or weather sealing, and
 * nothing here is approved by RAK.
 */
object FieldBuilds {
    class Variant(val name: String, val parts: List<String>, val gps: Boolean, val high: Boolean)
    class Field(val variants: List<Variant>, val links: Map<String, String>, val source: String?, val shellMm: List<Double>, val capacityMah: Double?,
                val proxy: String?, val verified: Boolean)

    /** One piece in the case: model key (a field model or a catalog SKU), assembled position in mm, and how far it lifts when separated. */
    class Piece(val key: String, val x: Double, val y: Double, val z: Double, val lift: Double)

    enum class Mount(val label: String, val key: String?) { NONE("No mount", null), WALL("Wall bracket", "Wall"), POLE("Pole bracket", "Pole") }

    /** The enclosure and accessory models, which aren't catalog products. */
    val ENCLOSURE = setOf("Shell", "Lid", "Panel", "Blade", "Wall", "Pole")
    /** Field models whose files are in the pack's field folder rather than its catalog. */
    val FIELD_MODELS = setOf("Shell", "Lid", "Panel", "Blade", "Cell", "CoreProxy", "Wall", "Pole")
    /** The model that stands in for RAK3401, which has no catalog model. */
    const val PROXY_FOR = "RAK3401"

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The three published Mini V2 variants and their direct RAK store pages, so the layout can be looked at with plain
     * blocks before any pack is installed. A pack's own field/variants.json is used instead when there is one.
     */
    val BUILT_IN_VARIANTS = """
        {"variants": [{"name": "22 dBm · standard", "parts": ["RAK19003", "RAK4631"]},
                      {"name": "22 dBm · GNSS", "parts": ["RAK19003", "RAK4631", "RAK12501"], "gps": true},
                      {"name": "30 dBm · high power", "parts": ["RAK19007", "RAK3401", "RAK13302"], "high": true}],
         "links": {"RAK12501": "https://store.rakwireless.com/products/wisblock-rak12501-gnss-module",
                   "RAK13302": "https://store.rakwireless.com/products/rak13302-meshtastic-1w-lora-module",
                   "RAK19003": "https://store.rakwireless.com/products/wisblock-base-board-rak19003",
                   "RAK19007": "https://store.rakwireless.com/products/rak19007-wisblock-base-board-2nd-gen",
                   "RAK4631": "https://store.rakwireless.com/products/rak4631-lpwan-node"},
         "source": "https://store.rakwireless.com/products/wismesh-repeater-mini-v2",
         "verifiedByManufacturer": false, "shellMm": [150, 100, 50], "capacityMah": 3200}
    """.trimIndent()

    fun load(text: String): Field? {
        val o = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return null
        val variants = (o["variants"] as? JsonArray)?.mapNotNull { e ->
            val v = e as? JsonObject ?: return@mapNotNull null
            Variant((v["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                (v["parts"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
                (v["gps"] as? JsonPrimitive)?.booleanOrNull == true, (v["high"] as? JsonPrimitive)?.booleanOrNull == true)
        } ?: return null
        if (variants.isEmpty()) return null
        val links = (o["links"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("https://") }?.let { k to it } }?.toMap() ?: emptyMap()
        return Field(variants, links, (o["source"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("https://") },
            (o["shellMm"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull } ?: listOf(150.0, 100.0, 50.0),
            (o["capacityMah"] as? JsonPrimitive)?.doubleOrNull, (o["proxy"] as? JsonPrimitive)?.contentOrNull,
            (o["verifiedByManufacturer"] as? JsonPrimitive)?.booleanOrNull == true)
    }

    /** The designer's estimated layout (millimetres, +Y up, case centred on the origin), with the cell moved [cellOffsetMm] along Z. */
    fun layout(v: Variant, cellOffsetMm: Double, mount: Mount): List<Piece> = buildList {
        add(Piece("Shell", 0.0, 0.0, 0.0, 0.0)); add(Piece("Lid", 0.0, 0.0, 0.0, 65.0)); add(Piece("Panel", 0.0, 50.0, 0.0, 88.0))
        add(Piece("Blade", 84.0, 23.0, 0.0, 0.0)); add(Piece("Cell", 0.0, 4.0, cellOffsetMm, 21.0))
        mount.key?.let { add(Piece(it, 0.0, 0.0, 0.0, -25.0)) }
        if (v.high) {
            add(Piece("RAK19007", -6.0, 8.0, -15.0, 15.0)); add(Piece("CoreProxy", -14.0, 22.0, -15.0, 39.0)); add(Piece("RAK13302", 26.0, 20.0, -13.0, 39.0))
        } else {
            add(Piece("RAK19003", 0.0, 10.0, -15.0, 15.0)); add(Piece("RAK4631", 3.0, 19.0, -15.0, 39.0))
            if (v.gps) add(Piece("RAK12501", -11.0, 6.0, -15.0, 6.0))
        }
    }

    /** Estimated cavity inside the case, mm: X ±72, Y 3 to 45, Z ±47. */
    val CAVITY_MIN = doubleArrayOf(-72.0, 3.0, -47.0)
    val CAVITY_MAX = doubleArrayOf(72.0, 45.0, 47.0)

    /**
     * Box checks on the assembled layout (separation ignored): the cell against every other inside part, and every inside part
     * against the cavity. [boundsMm] gives each model's own min and max corner in mm; parts without a model are skipped and
     * listed. Wiring, posts, screws, lid flex and connector mating aren't checked.
     */
    fun check(pieces: List<Piece>, boundsMm: Map<String, Pair<DoubleArray, DoubleArray>>): List<String> {
        val inside = pieces.filter { it.key !in ENCLOSURE }
        fun box(p: Piece): Pair<DoubleArray, DoubleArray>? = boundsMm[p.key]?.let { (lo, hi) ->
            doubleArrayOf(lo[0] + p.x, lo[1] + p.y, lo[2] + p.z) to doubleArrayOf(hi[0] + p.x, hi[1] + p.y, hi[2] + p.z)
        }
        val issues = mutableListOf<String>()
        val missing = inside.filter { boundsMm[it.key] == null }.map { it.key }
        val cell = inside.firstOrNull { it.key == "Cell" }?.let { box(it) }
        for (p in inside) {
            val b = box(p) ?: continue
            if (p.key != "Cell" && cell != null && overlaps(b, cell)) issues += "The cell's box overlaps ${name(p.key)}'s box"
            if ((0..2).any { b.first[it] < CAVITY_MIN[it] || b.second[it] > CAVITY_MAX[it] }) issues += "${name(p.key)} reaches outside the estimated cavity"
        }
        if (missing.isNotEmpty()) issues += "Not checked (no model in the pack): ${missing.joinToString { name(it) }}"
        return issues
    }

    fun name(key: String) = if (key == "CoreProxy") "the RAK3401 stand-in" else if (key == "Cell") "the cell" else key

    private fun overlaps(a: Pair<DoubleArray, DoubleArray>, b: Pair<DoubleArray, DoubleArray>) =
        (0..2).all { a.first[it] < b.second[it] && b.first[it] < a.second[it] }

    /** Notes that go with a variant whatever the check says. */
    fun notes(f: Field, v: Variant): List<String> = buildList {
        if (v.high) {
            add("RAK13302 needs a RAK3401 core. RAK3401 has no model in the pack, so a plain block stands in for it.")
            add("Check the RAK13302 board revision (VC or VD) with RAK before buying.")
        }
        add("Layout, cable paths, fasteners, antenna and cell shape are estimates within the published ${f.shellMm.joinToString(" × ") { it.toInt().toString() }} mm case; " +
            "this can't show weather sealing or a real fit.")
        if (!f.verified) add("Not reviewed or approved by RAK.")
    }

    // ---- Energy, as the pack's bench page works it out ----

    data class Energy(
        val capacityMah: Double = 3200.0, val volts: Double = 3.7, val usablePct: Double = 80.0,
        val idleMa: Double = 16.0, val activeMa: Double = 130.0, val activePct: Double = 1.0,
        val panelW: Double = 1.0, val sunHours: Double = 4.0, val yieldPct: Double = 65.0,
    ) {
        /** Average battery-side current: idle plus the extra when active, for the active share of the time. */
        val averageMa get() = idleMa + (activeMa - idleMa) * activePct / 100.0
        val loadWhPerDay get() = volts * averageMa * 24.0 / 1000.0
        val harvestWhPerDay get() = panelW * sunHours * yieldPct / 100.0
        val storedWh get() = capacityMah * volts * usablePct / 100000.0
        val netWhPerDay get() = harvestWhPerDay - loadWhPerDay
        /** Days the battery lasts with no sun at all, from full; null with no load. */
        val daysWithoutSun get() = if (loadWhPerDay > 0) storedWh / loadWhPerDay else null
        /** Panel watts that just cover the daily load at the same sun and yield; null with no sun. */
        val breakEvenPanelW get() = (sunHours * yieldPct / 100.0).takeIf { it > 0 }?.let { loadWhPerDay / it }

        fun summary(): List<String> = buildList {
            fun r(d: Double, p: Int = 2): String { var m = 1.0; repeat(p) { m *= 10 }; return (kotlin.math.round(d * m) / m).toString() }
            add("Average ${r(averageMa, 1)} mA uses ${r(loadWhPerDay)} Wh a day; the panel brings about ${r(harvestWhPerDay)} Wh on an average day.")
            add(if (netWhPerDay >= 0) "That's ${r(netWhPerDay)} Wh a day to spare." else "That's ${r(-netWhPerDay)} Wh a day short, so the battery runs down.")
            daysWithoutSun?.let { add("A full battery (${r(storedWh, 1)} Wh usable) lasts about ${r(it, 1)} days with no sun.") }
            breakEvenPanelW?.let { add("A ${r(it)} W panel would just cover the load at this sun and yield.") }
            add("Only the 3200 mAh capacity comes from RAK's listing; the other starting values are examples. Charging limits, peak currents and cold aren't included.")
        }
    }

    /**
     * Plain box sizes (min and max corner in mm, each model's own origin) used when the pack's models aren't on this device:
     * the published 150 × 100 × 50 mm case split into shell and lid, the panel, a cell, and each board at its published
     * outline and an estimated height. They're plain blocks, not product models.
     */
    val PLAIN_BOUNDS: Map<String, Pair<DoubleArray, DoubleArray>> = mapOf(
        "Shell" to box(-81.0, 0.0, -50.0, 80.0, 35.0, 50.0), "Lid" to box(-75.0, 35.0, -50.0, 75.0, 50.0, 50.0),
        "Panel" to box(-67.0, 0.0, -42.0, 67.0, 0.3, 42.0), "Blade" to box(-6.0, -5.0, -8.6, 8.0, 162.0, 8.6),
        "Cell" to box(-33.3, 0.7, -9.3, 33.3, 19.5, 9.3), "CoreProxy" to box(-10.0, 0.0, -15.0, 10.0, 3.3, 15.0),
        "Wall" to box(-90.0, -5.0, -36.5, 90.0, 0.0, 36.5), "Pole" to box(-55.5, -61.0, -47.0, 55.5, 0.0, 47.0),
        "RAK19003" to box(-18.9, 0.0, -15.0, 18.9, 9.4, 15.0), "RAK4631" to box(-10.0, 0.0, -15.0, 10.0, 4.4, 15.0),
        "RAK12501" to box(-5.1, 0.0, -11.6, 5.1, 3.9, 11.6), "RAK19007" to box(-30.4, 0.0, -15.0, 30.4, 12.9, 15.0),
        "RAK13302" to box(-17.5, 0.0, -12.5, 17.5, 11.5, 12.5),
    )
    private fun box(a: Double, b: Double, c: Double, d: Double, e: Double, f: Double) = doubleArrayOf(a, b, c) to doubleArrayOf(d, e, f)

    /** Where each model's file lives in the pack, relative to its root. */
    fun modelPath(key: String) = if (key in FIELD_MODELS) "field/$key.glb" else "hardware/$key-lite.glb"

    /** Plain colours for the blocks drawn when a model isn't on this device. */
    private fun plainColour(key: String) = when (key) {
        "Shell", "Lid" -> GlbMaterial("case", 0.86f, 0.87f, 0.84f, 1f, 0f, 0.7f)
        "Panel" -> GlbMaterial("panel", 0.12f, 0.16f, 0.26f, 1f, 0.2f, 0.4f)
        "Blade" -> GlbMaterial("antenna", 0.1f, 0.1f, 0.1f, 1f, 0f, 0.6f)
        "Cell" -> GlbMaterial("cell", 0.25f, 0.45f, 0.75f, 1f, 0f, 0.5f)
        "Wall", "Pole" -> GlbMaterial("bracket", 0.45f, 0.45f, 0.47f, 1f, 0.5f, 0.5f)
        else -> GlbMaterial("board", 0.12f, 0.36f, 0.22f, 1f, 0f, 0.6f)
    }

    /**
     * The layout as a scene in metres. [separationPct] lifts each piece by its own amount (0 = assembled), [lidOff] hides the
     * lid and panel. Pieces with a model in [models] use it; the rest are plain blocks from [PLAIN_BOUNDS].
     */
    fun scene(pieces: List<Piece>, models: Map<String, GlbModel>, separationPct: Double, lidOff: Boolean): PartScene = PartScene().apply {
        for (p in pieces) {
            if (lidOff && (p.key == "Lid" || p.key == "Panel")) continue
            val y = p.y + p.lift * separationPct / 100.0
            val m = models[p.key]
            if (m != null) add(m, 1.0, 0, doubleArrayOf(p.x / 1000, y / 1000, p.z / 1000))
            else PLAIN_BOUNDS[p.key]?.let { (lo, hi) ->
                addBox(doubleArrayOf((lo[0] + p.x) / 1000, (lo[1] + y) / 1000, (lo[2] + p.z) / 1000),
                    doubleArrayOf((hi[0] + p.x) / 1000, (hi[1] + y) / 1000, (hi[2] + p.z) / 1000), plainColour(p.key))
            }
        }
    }

    /** Bounds for the check: each model's own bounds where loaded, plain box sizes otherwise. */
    fun boundsFor(pieces: List<Piece>, models: Map<String, GlbModel>): Map<String, Pair<DoubleArray, DoubleArray>> =
        pieces.mapNotNull { p -> (models[p.key]?.let { boundsMm(it) } ?: PLAIN_BOUNDS[p.key])?.let { p.key to it } }.toMap()

    /** The latest numbers a connected radio reported about itself, with where and when they came from. Never simulated. */
    class Reading(val source: String, val atMs: Long, val values: Map<String, String>)

    /**
     * The deployment record: variant, mount, cell offset, assembled size and check results (separation ignored), the energy
     * assumptions, links, and the last reported reading if there is one. The record may name a node.
     */
    fun record(f: Field, v: Variant, mount: Mount, cellOffsetMm: Double, overall: List<Double>?, issues: List<String>, plainBlocks: List<String>,
               energy: Energy, reading: Reading?, nowIso: String): String {
        fun num(d: Double): JsonElement = if (d.isNaN() || d.isInfinite()) JsonNull else JsonPrimitive(kotlin.math.round(d * 1000) / 1000.0)
        fun strings(l: List<String>) = JsonArray(l.map { JsonPrimitive(it) })
        val o = buildJsonObject {
            put("format", "meshsurvey-deployment-estimate"); put("made", nowIso); put("estimate", true); put("approvedByManufacturer", f.verified)
            put("assembly", buildJsonObject {
                put("variant", v.name); put("parts", strings(v.parts)); put("mount", mount.label); put("cellOffsetMm", num(cellOffsetMm))
                put("boundsXYZmm", overall?.let { JsonArray(it.map(::num)) } ?: JsonNull)
                put("issues", strings(issues)); put("plainBlocks", strings(plainBlocks))
            })
            put("notes", strings(notes(f, v)))
            put("assumptions", buildJsonObject {
                put("capacityMah", num(energy.capacityMah)); put("nominalV", num(energy.volts)); put("usablePct", num(energy.usablePct))
                put("idleMa", num(energy.idleMa)); put("activeMa", num(energy.activeMa)); put("activePct", num(energy.activePct))
                put("panelW", num(energy.panelW)); put("peakSunH", num(energy.sunHours)); put("yieldPct", num(energy.yieldPct))
                put("meanMa", num(energy.averageMa)); put("dailyLoadWh", num(energy.loadWhPerDay)); put("dailyHarvestWh", num(energy.harvestWhPerDay))
                put("usableWh", num(energy.storedWh)); put("netWh", num(energy.netWhPerDay))
            })
            put("links", buildJsonObject { v.parts.forEach { k -> f.links[k]?.let { put(k, it) } } })
            put("source", f.source?.let { JsonPrimitive(it) } ?: JsonNull)
            put("latest", reading?.let { r ->
                buildJsonObject {
                    put("kind", "reported"); put("source", r.source); put("atMs", r.atMs)
                    put("values", buildJsonObject { r.values.forEach { (k, v) -> put(k, v) } })
                }
            } ?: JsonNull)
        }
        return pretty.encodeToString(JsonObject.serializer(), o) + "\n"
    }

    private val pretty = Json { prettyPrint = true }

    /** Bounds of a model in mm, from its file units in metres. */
    fun boundsMm(m: GlbModel): Pair<DoubleArray, DoubleArray> {
        val (lo, hi) = m.bounds
        return DoubleArray(3) { lo[it] * 1000 } to DoubleArray(3) { hi[it] * 1000 }
    }

    /** Overall assembled size in mm (separation ignored), from the pieces that have bounds. */
    fun overallMm(pieces: List<Piece>, boundsMm: Map<String, Pair<DoubleArray, DoubleArray>>): List<Double>? {
        val lo = DoubleArray(3) { Double.MAX_VALUE }; val hi = DoubleArray(3) { -Double.MAX_VALUE }; var any = false
        for (p in pieces) { val (a, b) = boundsMm[p.key] ?: continue; any = true
            val o = doubleArrayOf(p.x, p.y, p.z); for (k in 0..2) { lo[k] = min(lo[k], a[k] + o[k]); hi[k] = max(hi[k], b[k] + o[k]) } }
        return if (any) (0..2).map { kotlin.math.round(hi[it] - lo[it]) } else null
    }
}
