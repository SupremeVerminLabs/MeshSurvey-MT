package meshsurvey.core.hardware

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.max

/**
 * The hardware pack's per-part sidecar (schema 1 or 2): what the part is, its catalog and CAD sizes in mm, how its .glb is
 * scaled and oriented, and an example base with socket centres. Schema 2 adds the slots a module may use and, on a base,
 * each slot's module-to-base transform and the board outline. Only the fields the builder uses are read.
 */
class PartSidecar(
    val sku: String, val name: String, val slotType: String?, val schemaVersion: Int?,
    val sizeMm: DoubleArray?, val envelopeMm: DoubleArray?, val metersPerUnit: Double, val boundsMm: Pair<DoubleArray, DoubleArray>?,
    val base: BaseExample?,
    /** Schema 2: slots this module may use on [baseSku]; null when not reviewed. Empty on a base. */
    val allowedSlots: List<String>? = null,
    val baseSku: String? = null,
    /** Schema 2, bases only: the slots by name. */
    val slots: Map<String, BaseSlot> = emptyMap(),
    /** Schema 2, bases only: board outline in base STEP mm (x, y), in order. */
    val outlineStepMm: List<DoubleArray>? = null,
    /** Schema 2 modules: what each allowed slot also takes up (a long board in A covers B) and its bus options. */
    val placementBySlot: Map<String, SlotUse> = emptyMap(),
    /** Schema 2: the pack's own review state, e.g. mechanical = visual-estimate, electrical = not-verified. */
    val validation: Map<String, String> = emptyMap(),
    val chip: String? = null,
    /** Catalog packs: this module's own child-to-base transform for each slot, row by row (rows multiply column vectors). */
    val mounts: Map<String, DoubleArray> = emptyMap(),
    /** Catalog packs: the model's path inside its pack, when it isn't `SKU.glb`. */
    val modelFile: String? = null,
    /** Catalog bases (pack 14 on): each module's own child-to-base transform per slot on this base, by module SKU. */
    val childMounts: Map<String, Map<String, DoubleArray>> = emptyMap(),
    /** Catalog bases: other slots a module covers on this base, keyed "slot|SKU". */
    val covers: Map<String, List<String>> = emptyMap(),
    /** Catalog bases: placements the pack shows but locks, with the reason, keyed "slot|SKU". */
    val locked: Map<String, String> = emptyMap(),
    /** Catalog bases: where to draw each slot's marker, in the base's millimetres. */
    val markersMm: Map<String, DoubleArray> = emptyMap(),
    /** Catalog bases: the pack offers this base for looking at only; every placement on it is locked. */
    val previewOnly: Boolean = false,
    val notes: String? = null,
) {
    /** A module in one slot: every slot it covers (always including that slot) and the interfaces the pack lists for it. */
    class SlotUse(val reserves: List<String>, val interfaces: List<String>)

    /** Slots this module covers when it goes in [slot]. */
    fun reserves(slot: String): List<String> = placementBySlot[slot]?.reserves?.let { if (slot in it) it else listOf(slot) + it } ?: listOf(slot)

    class BaseExample(val sku: String, val slotsStepMm: Map<String, DoubleArray>, val mountVerified: Boolean, val allowedSlots: List<String>?)

    /**
     * One socket on a base. [moduleToBase] is the 4 × 4 transform from a module's own glTF metres to the base's, row by row
     * (rows multiply column vectors); null where no mate is supported yet, and such a slot stays unusable.
     */
    class BaseSlot(val name: String, val side: String?, val slotType: String?, val socketStepMm: DoubleArray?, val moduleToBase: DoubleArray?,
                   val status: String?)

    val isBase: Boolean get() = slotType == "base" || slots.isNotEmpty()

    companion object {
        fun parse(text: String): PartSidecar {
            val o = Json.parseToJsonElement(text).jsonObject
            fun JsonObject.nums(k: String) = (this[k] as? JsonArray)?.mapNotNull { it.jsonPrimitive.doubleOrNull }?.toDoubleArray()
            val size = o["sizeMm"] as? JsonObject
            val env = o["cadEnvelopeMm"] as? JsonObject
            val glb = o["glb"] as? JsonObject
            val bounds = (glb?.get("boundsMm") as? JsonArray)?.takeIf { it.size == 2 }?.let { b ->
                b[0].jsonArray.map { it.jsonPrimitive.doubleOrNull ?: 0.0 }.toDoubleArray() to b[1].jsonArray.map { it.jsonPrimitive.doubleOrNull ?: 0.0 }.toDoubleArray()
            }
            val be = o["baseExample"] as? JsonObject
            val base = be?.let {
                val slots = (it["slotCentersMm"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonArray)?.mapNotNull { n -> n.jsonPrimitive.doubleOrNull }
                    ?.takeIf { l -> l.size == 3 }?.let { l -> k to l.toDoubleArray() } }?.toMap() ?: emptyMap()
                BaseExample(it["sku"]?.jsonPrimitive?.contentOrNull ?: "base", slots,
                    it["mountTransformVerified"]?.jsonPrimitive?.booleanOrNull ?: false,
                    (it["allowedSlots"] as? JsonArray)?.map { s -> s.jsonPrimitive.content })
            }
            val slots = (o["slots"] as? JsonObject)?.mapNotNull { (k, v) ->
                val so = v as? JsonObject ?: return@mapNotNull null
                val rows = (so["moduleToBaseMeters"] as? JsonArray)?.takeIf { it.size == 4 }?.map { r ->
                    (r as? JsonArray)?.mapNotNull { n -> n.jsonPrimitive.doubleOrNull }?.takeIf { it.size == 4 } }
                val m = rows?.takeIf { r -> r.all { it != null } }?.flatMap { it!! }?.toDoubleArray()?.takeIf { a -> a.all { it.isFinite() } }
                k to BaseSlot(k, so["side"]?.jsonPrimitive?.contentOrNull, so["slotType"]?.jsonPrimitive?.contentOrNull,
                    so.nums("socketStepMm"), m, so["status"]?.jsonPrimitive?.contentOrNull)
            }?.toMap() ?: emptyMap()
            val outline = (o["outlineStepXYmm"] as? JsonArray)?.mapNotNull { (it as? JsonArray)?.mapNotNull { n -> n.jsonPrimitive.doubleOrNull }
                ?.takeIf { l -> l.size == 2 }?.toDoubleArray() }?.takeIf { it.size >= 3 }
            val allowed = o["allowedSlots"]?.let { if (it is JsonArray) it.map { s -> s.jsonPrimitive.content } else null }
            fun JsonElement?.strings() = (this as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
            val uses = (o["placementBySlot"] as? JsonObject)?.mapNotNull { (k, v) ->
                val u = v as? JsonObject ?: return@mapNotNull null
                k to SlotUse(u["reserves"].strings().ifEmpty { listOf(k) }, u["interfaces"].strings())
            }?.toMap() ?: emptyMap()
            fun rows(v: JsonElement?): DoubleArray? = (v as? JsonArray)?.takeIf { it.size == 4 }?.map { r ->
                (r as? JsonArray)?.mapNotNull { n -> n.jsonPrimitive.doubleOrNull }?.takeIf { it.size == 4 } }
                ?.takeIf { r -> r.all { it != null } }?.flatMap { it!! }?.toDoubleArray()?.takeIf { a -> a.all { it.isFinite() } }
            val mounts = (o["mountsToBaseMeters"] as? JsonObject)?.mapNotNull { (k, v) -> rows(v)?.let { k to it } }?.toMap() ?: emptyMap()
            val validation = (o["validation"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap() ?: emptyMap()
            val childMounts = (o["childMountsToBaseMeters"] as? JsonObject)?.mapNotNull { (sku, v) ->
                (v as? JsonObject)?.mapNotNull { (slot, m) -> rows(m)?.let { slot to it } }?.toMap()?.takeIf { it.isNotEmpty() }?.let { sku to it }
            }?.toMap() ?: emptyMap()
            fun keyed(k: String) = (o[k] as? JsonArray)?.mapNotNull { it as? JsonObject }?.mapNotNull { e ->
                val slot = e["slot"]?.jsonPrimitive?.contentOrNull; val id = e["id"]?.jsonPrimitive?.contentOrNull
                if (slot == null || id == null) null else "$slot|$id" to e
            } ?: emptyList()
            val covers = keyed("covers").associate { (k, e) -> k to e["reserves"].strings() }
            val locked = keyed("locked").associate { (k, e) -> k to (e["reason"]?.jsonPrimitive?.contentOrNull ?: "Locked by the pack") }
            val markers = (o["slotMarkersMm"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonArray)?.mapNotNull { n -> n.jsonPrimitive.doubleOrNull }
                ?.takeIf { it.size == 3 }?.let { k to it.toDoubleArray() } }?.toMap() ?: emptyMap()
            return PartSidecar(
                o["sku"]?.jsonPrimitive?.contentOrNull ?: "part", o["name"]?.jsonPrimitive?.contentOrNull ?: "",
                o["slotType"]?.jsonPrimitive?.contentOrNull, o["schemaVersion"]?.jsonPrimitive?.doubleOrNull?.toInt(),
                size?.let { doubleArrayOf(it.num("width"), it.num("depth"), it.num("pcbThickness")) },
                env?.let { doubleArrayOf(it.num("width"), it.num("depth"), it.num("height")) },
                glb?.get("metersPerUnit")?.jsonPrimitive?.doubleOrNull ?: 1.0, bounds, base,
                allowed ?: base?.allowedSlots, o["baseSku"]?.jsonPrimitive?.contentOrNull ?: base?.sku, slots, outline, uses, validation,
                (o["chip"] as? JsonPrimitive)?.contentOrNull, mounts, glb?.get("file")?.jsonPrimitive?.contentOrNull?.takeIf { HwJson.safePath(it) },
                childMounts, covers, locked, markers, o["previewOnly"]?.jsonPrimitive?.booleanOrNull ?: false,
                o["notes"]?.jsonPrimitive?.contentOrNull)
        }
        private fun JsonObject.num(k: String) = this[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.doubleOrNull ?: Double.NaN
    }
}

/** What the pilot reports back for one part: measured sizes, checks against the sidecar, and every warning in plain words. */
class PartReport(val sku: String, val name: String, val triangles: Int, val vertices: Int, val boundsMm: Pair<DoubleArray, DoubleArray>,
                 val sizeMm: DoubleArray, val checks: List<String>, val warnings: List<String>) {
    fun lines(): List<String> = buildList {
        add("$sku${if (name.isNotEmpty()) " · $name" else ""}")
        add("Loaded size: ${mm(sizeMm[0])} wide (X) × ${mm(sizeMm[1])} tall (Y) × ${mm(sizeMm[2])} deep (Z)")
        add("Bounds: X ${mm(boundsMm.first[0])} to ${mm(boundsMm.second[0])}, Y ${mm(boundsMm.first[1])} to ${mm(boundsMm.second[1])}, " +
            "Z ${mm(boundsMm.first[2])} to ${mm(boundsMm.second[2])}")
        add("$triangles triangles, $vertices vertices")
        addAll(checks)
        if (warnings.isEmpty()) add("No importer warnings") else warnings.forEach { add("Warning: $it") }
    }
    companion object {
        fun mm(v: Double): String {
            val r = kotlin.math.round(v * 1000) / 1000
            return "${(if (r == 0.0) 0.0 else r).toString().removeSuffix(".0")} mm"
        }
    }
}

object PartCheck {
    /** Bounds that differ from the sidecar by more than this are called out (mm). */
    const val TOLERANCE_MM = 0.01

    fun report(model: GlbModel, sidecar: PartSidecar?): PartReport {
        val scale = (sidecar?.metersPerUnit ?: 1.0) * 1000.0
        val lo = DoubleArray(3) { model.bounds.first[it] * scale }; val hi = DoubleArray(3) { model.bounds.second[it] * scale }
        val size = DoubleArray(3) { hi[it] - lo[it] }
        val checks = mutableListOf<String>(); val warnings = model.warnings.toMutableList()
        if (sidecar == null) warnings += "No sidecar loaded: sizes assume the model is in metres."
        if (sidecar != null) {
            if (sidecar.schemaVersion != null && sidecar.schemaVersion !in 1..2) warnings += "Sidecar schema ${sidecar.schemaVersion}; this build reads schemas 1 and 2."
            sidecar.boundsMm?.let { (slo, shi) ->
                val worst = (0..2).maxOf { max(abs(slo[it] - lo[it]), abs(shi[it] - hi[it])) }
                if (worst <= TOLERANCE_MM) checks += "Bounds match the sidecar (largest difference ${PartReport.mm(worst)})"
                else warnings += "Bounds differ from the sidecar by up to ${PartReport.mm(worst)}."
            } ?: warnings.add("The sidecar has no bounds to compare with.")
            sidecar.envelopeMm?.let { e ->
                if (abs(e[0] - size[0]) <= TOLERANCE_MM && abs(e[1] - size[2]) <= TOLERANCE_MM && abs(e[2] - size[1]) <= TOLERANCE_MM)
                    checks += "Size matches the CAD envelope ${PartReport.mm(e[0])} × ${PartReport.mm(e[1])} × ${PartReport.mm(e[2])}"
                else warnings += "Size differs from the CAD envelope (${PartReport.mm(e[0])} × ${PartReport.mm(e[1])} × ${PartReport.mm(e[2])})."
            }
            sidecar.sizeMm?.let { s -> if (!s[0].isNaN()) checks += "Catalog size ${PartReport.mm(s[0])} × ${PartReport.mm(s[1])}, board ${PartReport.mm(s[2])} thick" }
        }
        // a model drawn in mm but labelled metres shows up as a part a metre or more across
        if (size.max() > 500.0) warnings += "The part is ${PartReport.mm(size.max())} across: the model may be in millimetres, not metres."
        if (size.max() < 0.5) warnings += "The part is under half a millimetre across: check the scale."
        return PartReport(sidecar?.sku ?: "part", sidecar?.name ?: "", model.triangles, model.vertices, lo to hi, size, checks, warnings.distinct())
    }

    /** Base board outline in its STEP frame (mm, origin lower left, +Z up) when no base model is loaded yet. */
    class PlaceholderBase(val sku: String, val widthMm: Double, val depthMm: Double, val source: String)

    /** RAK19007 WisBlock Base Board 2nd Gen: 30 x 60 mm per RAK's datasheet. Outline only; no RAK geometry. */
    val RAK19007 = PlaceholderBase("RAK19007", 60.0, 30.0, "30 × 60 mm from RAK's RAK19007 datasheet")

    /**
     * Where a part sits on a base socket: its origin at the socket's outer surface, turned [yawDeg] about +Y.
     * [positionM] is in the base's glTF frame (metres, +Y up), from base STEP mm as (x, z, -y) / 1000.
     */
    class Mount(val slot: String, val positionM: DoubleArray, val yawDeg: Int, val overhangMm: Double, val notes: List<String>)

    fun stepToGltf(p: DoubleArray) = doubleArrayOf(p[0] / 1000.0, p[2] / 1000.0, -p[1] / 1000.0)

    /**
     * Pilot placement on [slot]: the socket centre from the sidecar, and of the four quarter turns the one that keeps the part's
     * footprint on the board. Insertion depth is not known yet, so the part's mating face sits on the socket's outer surface.
     */
    fun mount(model: GlbModel, sidecar: PartSidecar, slot: String, base: PlaceholderBase = RAK19007): Mount? {
        val centre = sidecar.base?.slotsStepMm?.get(slot) ?: return null
        val (lo, hi) = model.bounds
        val k = sidecar.metersPerUnit
        // footprint corners in the part's own XZ plane, metres
        val corners = listOf(lo[0] to lo[2], lo[0] to hi[2], hi[0] to lo[2], hi[0] to hi[2]).map { (x, z) -> x * k to z * k }
        val p = stepToGltf(centre)
        fun overhang(yaw: Int): Double {
            var worst = 0.0
            for ((x, z) in corners) {
                val (rx, rz) = rotY(x, z, yaw)
                val sx = (p[0] + rx) * 1000.0; val sy = -(p[2] + rz) * 1000.0 // back to base STEP mm
                worst = max(worst, max(max(-sx, sx - base.widthMm), max(-sy, sy - base.depthMm)))
            }
            return worst
        }
        val ranked = listOf(0, 90, 180, 270).map { it to overhang(it) }
        val best = ranked.minBy { it.second }
        val notes = mutableListOf<String>()
        notes += "Socket $slot centre ${fmt(centre)} mm in ${sidecar.base.sku} STEP axes → (${fmt(p.map { it * 1000 }.toDoubleArray())}) mm in glTF axes"
        notes += "Turn ${best.first}° about +Y keeps the part on the board (overhang ${PartReport.mm(best.second)}); " +
            ranked.filter { it.first != best.first }.joinToString { "${it.first}° overhangs ${PartReport.mm(it.second)}" }
        notes += "Board outline is a placeholder: ${base.source}"
        notes += "Insertion depth not applied: mating face sits on the socket's outer surface"
        if (!sidecar.base.mountVerified) notes += "Sidecar says this mount is not verified"
        if (sidecar.base.allowedSlots == null) notes += "Allowed slots not reviewed yet (null in the sidecar)"
        else if (slot !in sidecar.base.allowedSlots) notes += "Slot $slot is not in the sidecar's allowed slots"
        return Mount(slot, p, best.first, best.second, notes)
    }

    fun rotY(x: Double, z: Double, yawDeg: Int): Pair<Double, Double> = when (((yawDeg % 360) + 360) % 360) {
        90 -> z to -x
        180 -> -x to -z
        270 -> -z to x
        else -> x to z
    }

    private fun fmt(v: DoubleArray) = v.joinToString(", ") { (kotlin.math.round(it * 1000) / 1000).toString() }
}
