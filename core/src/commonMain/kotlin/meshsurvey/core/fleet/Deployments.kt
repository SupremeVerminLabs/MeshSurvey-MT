package meshsurvey.core.fleet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import meshsurvey.core.proto.NodeRecord

/**
 * Field Edition deployment records: where each node of yours went up, when, on what mast, antenna and power, and every visit
 * since. Kept in the local database's key-value table as JSON and never uploaded. A record can be tied to a node your radio
 * knows, so the list also says when that node was last heard and whether it's due a visit.
 */
data class Visit(val ms: Long, val note: String)

data class Deployment(
    val id: Long,
    val name: String,
    val site: String = "",
    /** The node this record is for, by node number, when it's tied to one the radio knows. */
    val nodeNum: Long? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val installedMs: Long,
    val heightM: Double? = null,
    val antenna: String = "",
    val power: String = "",
    val notes: String = "",
    val visits: List<Visit> = emptyList(),
    val retired: Boolean = false,
) {
    /** The newest of the install and the visits: when someone last stood next to it. */
    val lastSeenInPersonMs: Long get() = maxOf(installedMs, visits.maxOfOrNull { it.ms } ?: installedMs)
}

object Deployments {
    const val META_KEY = "deployments"
    private const val VERSION = 1
    const val DAY_MS = 86_400_000L
    /** Visit reminders come after this long without one, unless the screen sets another. */
    const val DEFAULT_VISIT_EVERY_DAYS = 180

    enum class Reminder(val label: String, val bad: Boolean) {
        SILENT("Not heard for over 6 hours", true),
        LOW_BATTERY("Battery under 35 %", true),
        VISIT_DUE("Due a visit", false),
        NEVER_HEARD("Not in your radio's node list", false),
    }

    fun reminders(d: Deployment, node: NodeRecord?, nowMs: Long, visitEveryDays: Int = DEFAULT_VISIT_EVERY_DAYS): List<Reminder> {
        if (d.retired) return emptyList()
        val out = mutableListOf<Reminder>()
        if (d.nodeNum != null) {
            val heard = node?.lastHeard
            if (heard == null) out += Reminder.NEVER_HEARD
            else if (nowMs / 1000 - heard > 6 * 3600) out += Reminder.SILENT
            val b = node?.metrics?.batteryLevel
            if (b != null && b in 0..34) out += Reminder.LOW_BATTERY
        }
        if (nowMs - d.lastSeenInPersonMs > visitEveryDays * DAY_MS) out += Reminder.VISIT_DUE
        return out
    }

    /** Records needing attention first (problems, then visits due), then by name. Retired ones go last. */
    fun sorted(list: List<Deployment>, nodes: Map<Long, NodeRecord>, nowMs: Long, visitEveryDays: Int = DEFAULT_VISIT_EVERY_DAYS) =
        list.sortedWith(compareBy<Deployment> { it.retired }
            .thenBy { d -> val r = reminders(d, d.nodeNum?.let(nodes::get), nowMs, visitEveryDays); if (r.any { it.bad }) 0 else if (r.isNotEmpty()) 1 else 2 }
            .thenBy { it.name.lowercase() })

    fun encode(list: List<Deployment>): String = buildJsonObject {
        put("v", VERSION)
        put("items", buildJsonArray {
            list.forEach { d ->
                add(buildJsonObject {
                    put("id", d.id); put("name", d.name); put("site", d.site)
                    d.nodeNum?.let { put("node", it) }; d.lat?.let { put("lat", it) }; d.lon?.let { put("lon", it) }
                    put("installed", d.installedMs); d.heightM?.let { put("height", it) }
                    put("antenna", d.antenna); put("power", d.power); put("notes", d.notes); put("retired", d.retired)
                    put("visits", buildJsonArray { d.visits.forEach { v -> add(buildJsonObject { put("ms", v.ms); put("note", v.note) }) } })
                })
            }
        })
    }.toString()

    /** Entries that don't parse are skipped, so one damaged record never loses the others. */
    fun decode(text: String?): List<Deployment> {
        if (text.isNullOrBlank()) return emptyList()
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return emptyList()
        val items = (root["items"] as? JsonArray) ?: return emptyList()
        return items.mapNotNull { el ->
            runCatching {
                val o = el.jsonObject
                fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content ?: ""
                fun l(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toLongOrNull()
                fun dd(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toDoubleOrNull()
                val visits = (o["visits"] as? JsonArray)?.mapNotNull { v ->
                    val vo = v as? JsonObject ?: return@mapNotNull null
                    val ms = (vo["ms"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return@mapNotNull null
                    Visit(ms, (vo["note"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "")
                } ?: emptyList()
                Deployment(l("id")!!, s("name").ifBlank { "Unnamed node" }, s("site"), l("node"),
                    dd("lat")?.takeIf { it in -90.0..90.0 }, dd("lon")?.takeIf { it in -180.0..180.0 }, l("installed")!!, dd("height"),
                    s("antenna"), s("power"), s("notes"), visits.sortedBy { it.ms }, (o["retired"] as? JsonPrimitive)?.content == "true")
            }.getOrNull()
        }
    }

    fun nextId(list: List<Deployment>) = (list.maxOfOrNull { it.id } ?: 0L) + 1

    fun upsert(list: List<Deployment>, d: Deployment) = if (list.any { it.id == d.id }) list.map { if (it.id == d.id) d else it } else list + d

    fun addVisit(list: List<Deployment>, id: Long, visit: Visit) =
        list.map { if (it.id == id) it.copy(visits = (it.visits + visit).sortedBy { v -> v.ms }) else it }

    /** A plain-text list to save or print, newest visit last under each record. [fmt] formats a time. */
    fun report(list: List<Deployment>, nodes: Map<Long, NodeRecord>, nowMs: Long, fmt: (Long) -> String): String = buildString {
        appendLine("MeshSurvey deployment records")
        appendLine("Saved ${fmt(nowMs)} · ${list.count { !it.retired }} in service, ${list.count { it.retired }} retired")
        sorted(list, nodes, nowMs).forEach { d ->
            appendLine()
            appendLine(d.name + (if (d.retired) " (retired)" else "") + (if (d.site.isNotBlank()) " · ${d.site}" else ""))
            appendLine("  Installed ${fmt(d.installedMs)}")
            val la = d.lat; val lo = d.lon
            if (la != null && lo != null) appendLine("  Position ${fmt6(la)}, ${fmt6(lo)}")
            d.heightM?.let { appendLine("  Antenna height ${trim(it)} m above ground") }
            if (d.antenna.isNotBlank()) appendLine("  Antenna: ${d.antenna}")
            if (d.power.isNotBlank()) appendLine("  Power: ${d.power}")
            if (d.notes.isNotBlank()) appendLine("  Notes: ${d.notes}")
            val r = reminders(d, d.nodeNum?.let(nodes::get), nowMs)
            if (r.isNotEmpty()) appendLine("  Needs: " + r.joinToString("; ") { it.label.lowercase() })
            d.visits.forEach { v -> appendLine("  Visit ${fmt(v.ms)}: ${v.note}") }
        }
    }

    private fun fmt6(v: Double) = ((v * 1e6).let { kotlin.math.round(it) } / 1e6).toString()
    private fun trim(v: Double) = if (v == kotlin.math.floor(v)) v.toLong().toString() else v.toString()

    /** Made-up records tied to [Fleet.demoNodes], for the demo and screenshots. Positions are invented. */
    fun demo(nowMs: Long): List<Deployment> {
        val d = DAY_MS
        return listOf(
            Deployment(1, "Hilltop Router", "Hilltop, north side of the water tank", 0x0d000001, 38.912, -120.811, nowMs - 400 * d, 6.0,
                "5.8 dBi fibreglass omni, 3 m LMR-240", "10 W panel, 20 Ah LiFePO4, MPPT", "Key needed for the gate.",
                listOf(Visit(nowMs - 220 * d, "Cleaned panel, battery 13.2 V"), Visit(nowMs - 40 * d, "Swapped coax connector, SNR up 3 dB"))),
            Deployment(2, "Ridge North", "Ridge road turnout", 0x0d000002, 38.934, -120.774, nowMs - 260 * d, 3.0,
                "Stock whip", "2 W panel, 18650 x2", "Shaded after 3 pm in winter.",
                listOf(Visit(nowMs - 230 * d, "Checked after storm, fine"))),
            Deployment(3, "Water Tower", "Water tower catwalk", 0x0d000003, 38.901, -120.795, nowMs - 120 * d, 12.0,
                "3 dBi whip on L-bracket", "Mains 5 V adapter", ""),
            Deployment(4, "Trailhead Repeater", "Trailhead kiosk roof", 0x0d000004, null, null, nowMs - 30 * d, 2.5,
                "Stock whip", "1 W panel, 3000 mAh", "Temporary until the pole goes in."),
            Deployment(5, "Old Cabin Node", "Cabin porch", null, null, null, nowMs - 700 * d, 2.0, "Stock whip", "USB from cabin",
                "Moved to Hilltop.", listOf(Visit(nowMs - 410 * d, "Taken down")), retired = true),
        )
    }
}
