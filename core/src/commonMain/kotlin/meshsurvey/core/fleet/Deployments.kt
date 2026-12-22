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
data class Visit(val ms: Long, val note: String, val kind: String = "visit")

/**
 * What was actually put up, at one confirmed install. Append-only: a later edit changes the plan, never an earlier install.
 * [n] counts from 1 (R1, R2, ...). Builder assemblies are not saved yet, so [parts] holds the boards and modules as written.
 */
data class Revision(
    val n: Int, val ms: Long, val heightM: Double?, val antenna: String, val power: String, val parts: String, val firmware: String,
    val note: String = "",
)

/** A photo kept on this device; the picture itself is stored under [Deployments.photoKey]. */
data class SitePhoto(val id: String, val ms: Long, val caption: String = "")

data class SiteTask(val text: String, val done: Boolean = false)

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
    // ---- Repeater Passport (all optional, so older records read as before) ----
    val projectId: String? = null,
    /** A random local lookup id for the printed tag. Visible to anyone; gives no access. */
    val tag: String? = null,
    /** Planned boards and modules (the plan; installs are in [installed]). */
    val parts: String = "",
    val firmware: String = "",
    val installed: List<Revision> = emptyList(),
    val photos: List<SitePhoto> = emptyList(),
    val tasks: List<SiteTask> = emptyList(),
    val spares: List<String> = emptyList(),
    /** Service visits every this many days, by the local calendar; null uses the screen's setting. */
    val serviceEveryDays: Int? = null,
    /** How often the node is expected to be heard, in minutes; null when it has no schedule. */
    val checkInEveryMin: Int? = null,
    val maintenance: Boolean = false,
    /** When the operator marked it down on purpose. */
    val operatorDownMs: Long? = null,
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
        OVERDUE("Missed its expected check-in", true),
        RECEIVER_GAP("Your receiver wasn't listening the whole time: can't tell", false),
        MAINTENANCE("Marked as in maintenance", false),
        OPERATOR_DOWN("Marked down by you", false),
        REVIEW("Heard after you marked it down: check it", true),
        LOW_BATTERY("Battery under 35 %", true),
        VISIT_DUE("Due a visit", false),
        NEVER_HEARD("Not in your radio's node list", false),
    }

    /**
     * Your own receiver: whether it is connected now and since when it has listened without a break (ms). A node can only be
     * called silent when the receiver listened the whole time; unplugging the receiver never turns installs into outages.
     */
    data class Receiver(val connected: Boolean, val listeningSinceMs: Long?)

    fun reminders(d: Deployment, node: NodeRecord?, nowMs: Long, visitEveryDays: Int = DEFAULT_VISIT_EVERY_DAYS, receiver: Receiver? = null): List<Reminder> {
        if (d.retired) return emptyList()
        val out = mutableListOf<Reminder>()
        if (d.maintenance) out += Reminder.MAINTENANCE
        if (d.nodeNum != null && !d.maintenance) {
            val heard = node?.lastHeard
            val downS = d.operatorDownMs?.let { it / 1000 }
            if (downS != null) out += if (heard != null && heard >= downS) Reminder.REVIEW else Reminder.OPERATOR_DOWN
            else if (heard == null) out += Reminder.NEVER_HEARD
            else if (receiver != null) {
                val h = meshsurvey.core.projects.ProjectEvidence.classify(nowMs / 1000, meshsurvey.core.projects.ProjectEvidence.Watch(
                    heard.coerceAtMost(nowMs / 1000), (d.checkInEveryMin?.times(60L)) ?: (6 * 3600L),
                    receiver.listeningSinceMs?.let { (it / 1000).coerceAtMost(nowMs / 1000) }, receiver.connected))
                when (h) {
                    meshsurvey.core.projects.ProjectEvidence.Health.OVERDUE -> out += if (d.checkInEveryMin != null) Reminder.OVERDUE else Reminder.SILENT
                    meshsurvey.core.projects.ProjectEvidence.Health.OBSERVER_GAP, meshsurvey.core.projects.ProjectEvidence.Health.UNKNOWN -> out += Reminder.RECEIVER_GAP
                    else -> {}
                }
            }
            else if (nowMs / 1000 - heard > 6 * 3600) out += Reminder.SILENT
            val b = node?.metrics?.batteryLevel
            if (b != null && b in 0..34) out += Reminder.LOW_BATTERY
        }
        if (nowMs - d.lastSeenInPersonMs > (d.serviceEveryDays ?: visitEveryDays) * DAY_MS) out += Reminder.VISIT_DUE
        return out
    }

    /** Records needing attention first (problems, then visits due), then by name. Retired ones go last. */
    fun sorted(list: List<Deployment>, nodes: Map<Long, NodeRecord>, nowMs: Long, visitEveryDays: Int = DEFAULT_VISIT_EVERY_DAYS, receiver: Receiver? = null) =
        list.sortedWith(compareBy<Deployment> { it.retired }
            .thenBy { d -> val r = reminders(d, d.nodeNum?.let(nodes::get), nowMs, d.serviceEveryDays ?: visitEveryDays, receiver); if (r.any { it.bad }) 0 else if (r.isNotEmpty()) 1 else 2 }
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
                    put("visits", buildJsonArray { d.visits.forEach { v -> add(buildJsonObject { put("ms", v.ms); put("note", v.note); if (v.kind != "visit") put("kind", v.kind) }) } })
                    d.projectId?.let { put("project", it) }; d.tag?.let { put("tag", it) }
                    if (d.parts.isNotEmpty()) put("parts", d.parts); if (d.firmware.isNotEmpty()) put("firmware", d.firmware)
                    if (d.installed.isNotEmpty()) put("installedRevs", buildJsonArray { d.installed.forEach { r -> add(buildJsonObject {
                        put("n", r.n); put("ms", r.ms); r.heightM?.let { put("height", it) }; put("antenna", r.antenna); put("power", r.power)
                        put("parts", r.parts); put("firmware", r.firmware); put("note", r.note) }) } })
                    if (d.photos.isNotEmpty()) put("photos", buildJsonArray { d.photos.forEach { ph -> add(buildJsonObject { put("id", ph.id); put("ms", ph.ms); put("caption", ph.caption) }) } })
                    if (d.tasks.isNotEmpty()) put("tasks", buildJsonArray { d.tasks.forEach { t -> add(buildJsonObject { put("text", t.text); put("done", t.done) }) } })
                    if (d.spares.isNotEmpty()) put("spares", buildJsonArray { d.spares.forEach { add(JsonPrimitive(it)) } })
                    d.serviceEveryDays?.let { put("serviceDays", it) }; d.checkInEveryMin?.let { put("checkInMin", it) }
                    if (d.maintenance) put("maintenance", true); d.operatorDownMs?.let { put("downMs", it) }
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
                    Visit(ms, (vo["note"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "",
                        (vo["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "visit")
                } ?: emptyList()
                fun objs(k: String) = (o[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
                fun os(x: JsonObject, k: String) = (x[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content ?: ""
                fun ol(x: JsonObject, k: String) = (x[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toLongOrNull()
                val revs = objs("installedRevs").mapNotNull { r -> runCatching {
                    Revision(ol(r, "n")!!.toInt(), ol(r, "ms")!!, (r["height"] as? JsonPrimitive)?.content?.toDoubleOrNull(), os(r, "antenna"), os(r, "power"),
                        os(r, "parts"), os(r, "firmware"), os(r, "note")) }.getOrNull() }.sortedBy { it.n }
                val photos = objs("photos").mapNotNull { p -> os(p, "id").takeIf { it.isNotBlank() }?.let { SitePhoto(it, ol(p, "ms") ?: 0L, os(p, "caption")) } }
                val tasks = objs("tasks").map { t -> SiteTask(os(t, "text"), (t["done"] as? JsonPrimitive)?.content == "true") }.filter { it.text.isNotBlank() }
                val spares = (o["spares"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf { s -> s.isNotBlank() } } ?: emptyList()
                Deployment(l("id")!!, s("name").ifBlank { "Unnamed node" }, s("site"), l("node"),
                    dd("lat")?.takeIf { it in -90.0..90.0 }, dd("lon")?.takeIf { it in -180.0..180.0 }, l("installed")!!, dd("height"),
                    s("antenna"), s("power"), s("notes"), visits.sortedBy { it.ms }, (o["retired"] as? JsonPrimitive)?.content == "true",
                    s("project").ifBlank { null }, s("tag").ifBlank { null }, s("parts"), s("firmware"), revs, photos, tasks, spares,
                    l("serviceDays")?.toInt()?.takeIf { it > 0 }, l("checkInMin")?.toInt()?.takeIf { it > 0 },
                    (o["maintenance"] as? JsonPrimitive)?.content == "true", l("downMs"))
            }.getOrNull()
        }
    }

    fun photoKey(id: String) = "deploy.photo.$id"

    fun nextId(list: List<Deployment>) = (list.maxOfOrNull { it.id } ?: 0L) + 1

    /** [current] with the plan and settings typed in the edit form ([form]); everything recorded since the form opened stays. */
    fun withPlan(current: Deployment, form: Deployment) = current.copy(name = form.name, site = form.site, nodeNum = form.nodeNum, lat = form.lat,
        lon = form.lon, installedMs = form.installedMs, heightM = form.heightM, antenna = form.antenna, power = form.power, notes = form.notes,
        parts = form.parts, firmware = form.firmware, spares = form.spares, serviceEveryDays = form.serviceEveryDays,
        checkInEveryMin = form.checkInEveryMin, projectId = form.projectId)

    /** The one or two words on an install's card for its reminders [r]. */
    fun status(r: List<Reminder>): String = when {
        r.any { it.bad } -> "NEEDS A LOOK"
        Reminder.OPERATOR_DOWN in r -> "MARKED DOWN"
        Reminder.MAINTENANCE in r -> "MAINTENANCE"
        Reminder.VISIT_DUE in r -> "VISIT DUE"
        r.isNotEmpty() -> "CAN'T TELL"
        else -> "FINE"
    }

    fun upsert(list: List<Deployment>, d: Deployment) = if (list.any { it.id == d.id }) list.map { if (it.id == d.id) d else it } else list + d

    fun addVisit(list: List<Deployment>, id: Long, visit: Visit) =
        list.map { if (it.id == id) it.copy(visits = (it.visits + visit).sortedBy { v -> v.ms }) else it }

    /** A plain-text list to save or print, newest visit last under each record. [fmt] formats a time. */
    fun report(list: List<Deployment>, nodes: Map<Long, NodeRecord>, nowMs: Long, receiver: Receiver? = null, fmt: (Long) -> String): String = buildString {
        appendLine("MeshSurvey deployment records")
        appendLine("Saved ${fmt(nowMs)} · ${list.count { !it.retired }} in service, ${list.count { it.retired }} retired")
        sorted(list, nodes, nowMs, receiver = receiver).forEach { d ->
            appendLine()
            appendLine(d.name + (if (d.retired) " (retired)" else "") + (if (d.site.isNotBlank()) " · ${d.site}" else ""))
            appendLine("  Installed ${fmt(d.installedMs)}")
            val la = d.lat; val lo = d.lon
            if (la != null && lo != null) appendLine("  Position ${fmt6(la)}, ${fmt6(lo)}")
            d.heightM?.let { appendLine("  Antenna height ${trim(it)} m above ground") }
            if (d.antenna.isNotBlank()) appendLine("  Antenna: ${d.antenna}")
            if (d.power.isNotBlank()) appendLine("  Power: ${d.power}")
            if (d.notes.isNotBlank()) appendLine("  Notes: ${d.notes}")
            val r = reminders(d, d.nodeNum?.let(nodes::get), nowMs, receiver = receiver)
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
                listOf(Visit(nowMs - 220 * d, "Cleaned panel, battery 13.2 V"), Visit(nowMs - 40 * d, "Swapped coax connector, SNR up 3 dB")),
                tag = "MS-7K3P-Q9WD", parts = "RAK19007 + RAK4631", firmware = "2.5",
                installed = listOf(Revision(1, nowMs - 400 * d, 4.0, "Stock whip", "10 W panel, 20 Ah LiFePO4, MPPT", "RAK19007 + RAK4631", "2.3", "First install"),
                    Revision(2, nowMs - 40 * d, 6.0, "5.8 dBi fibreglass omni, 3 m LMR-240", "10 W panel, 20 Ah LiFePO4, MPPT", "RAK19007 + RAK4631", "2.5", "New mast and antenna")),
                tasks = listOf(SiteTask("Check the mast guy lines"), SiteTask("Photo of the new coax run", done = true)),
                spares = listOf("N-type connector", "Self-amalgamating tape"), serviceEveryDays = 180, checkInEveryMin = 180),
            Deployment(2, "Ridge North", "Ridge road turnout", 0x0d000002, 38.934, -120.774, nowMs - 260 * d, 3.0,
                "3 dBi whip on L-bracket", "2 W panel, 18650 x2", "Shaded after 3 pm in winter.",
                listOf(Visit(nowMs - 230 * d, "Checked after storm, fine")), tag = "MS-2HXA-41MT", parts = "Heltec V3",
                installed = listOf(Revision(1, nowMs - 260 * d, 3.0, "Stock whip", "2 W panel, 18650 x2", "Heltec V3", "", "First install")),
                tasks = listOf(SiteTask("Fit the 3 dBi whip")), spares = listOf("n-type connector", "18650 cell")),
            Deployment(3, "Water Tower", "Water tower catwalk", 0x0d000003, 38.901, -120.795, nowMs - 120 * d, 12.0,
                "3 dBi whip on L-bracket", "Mains 5 V adapter", ""),
            Deployment(4, "Trailhead Repeater", "Trailhead kiosk roof", 0x0d000004, null, null, nowMs - 30 * d, 2.5,
                "Stock whip", "1 W panel, 3000 mAh", "Temporary until the pole goes in."),
            Deployment(5, "Old Cabin Node", "Cabin porch", null, null, null, nowMs - 700 * d, 2.0, "Stock whip", "USB from cabin",
                "Moved to Hilltop.", listOf(Visit(nowMs - 410 * d, "Taken down")), retired = true),
        )
    }

}
