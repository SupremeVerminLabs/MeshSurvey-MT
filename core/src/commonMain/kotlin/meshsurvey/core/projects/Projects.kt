package meshsurvey.core.projects

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * A project ties the work for one goal together ("can I reach my sister's place from here?"): the survey sessions that
 * belong to it, its link-check runs, its coverage replay rows and (through [meshsurvey.core.fleet.Deployment.projectId])
 * its installs. Sessions are referenced by id only: nothing is copied out of the log, and removing a session from a project
 * never deletes the session. A session in no project is "Unfiled".
 *
 * Kept in the local database's key-value table, like deployment records, so the database schema does not change and an
 * older app that does not know about projects keeps working on the same database (it ignores the key).
 */
data class Project(
    val id: String,
    val title: String,
    val goal: String = "",
    val createdMs: Long,
    val openedMs: Long = createdMs,
    val sessionIds: List<String> = emptyList(),
    val archived: Boolean = false,
    /** The three of ten interests a beginner picked, in order; empty when skipped. */
    val interests: List<String> = emptyList(),
    val experience: Experience? = null,
    val route: LinkRoute? = null,
    val runs: List<LinkRun> = emptyList(),
    val grid: List<GridRow> = emptyList(),
    val notes: String = "",
)

enum class Experience(val label: String) { NEW("I'm new"), HAVE_RADIO("I have a radio"), RUN_MESH("I run a mesh") }

/** The three places of a two-way link check. Labels stay private: the shared report never contains them. */
data class LinkRoute(val home: String, val relay: String, val destination: String)

/**
 * One completed run in one direction. [testSessionId] is set when the run came from a recorded link test (its own
 * known sends and confirmed receipts); otherwise it was typed in and counts as an operator report.
 */
data class LinkRun(
    val id: String,
    val ms: Long,
    val direction: DirectionReview.Direction,
    val protocol: String,
    /** Everything held the same for the experiment (preset, antennas, boards), as the operator described it. */
    val setup: String,
    /** Where the radio under test was. Identical labels make one controlled experiment. */
    val placement: String,
    val knownSends: Int?,
    val received: Int,
    val completeWindow: Boolean = true,
    val testSessionId: String? = null,
    val simulated: Boolean = false,
) {
    init {
        require(received >= 0) { "received below zero" }
        require(knownSends == null || (knownSends > 0 && received <= knownSends)) { "more received than sent" }
    }
    val source: String get() = if (testSessionId != null) "recorded link test" else if (simulated) "example" else "typed in"
}

/** One day and cell of a controlled coverage test, as the replay CSV has it. */
data class GridRow(val date: String, val series: String, val x: Int, val y: Int, val sent: Int, val received: Int)

object Projects {
    const val META_KEY = "projects"
    const val PREV_KEY = "projects.prev"
    const val CURRENT_KEY = "project.current"
    const val FORMAT = "meshsurvey-project"
    const val VERSION = 1
    /** A project file over this size is refused before it is parsed. */
    const val MAX_FILE_CHARS = 25_000_000
    const val MAX_TEXT = 400

    fun newProject(id: String, title: String, nowMs: Long, goal: String = "") =
        Project(id, title.trim().take(80).ifBlank { "Untitled project" }, goal.trim().take(MAX_TEXT), nowMs, nowMs)

    fun upsert(list: List<Project>, p: Project) = if (list.any { it.id == p.id }) list.map { if (it.id == p.id) p else it } else list + p

    /** Adds [sessionId] to [projectId] (a session can be in several projects). Never touches the session itself. */
    fun attach(list: List<Project>, projectId: String, sessionId: String) =
        list.map { if (it.id == projectId && sessionId !in it.sessionIds) it.copy(sessionIds = it.sessionIds + sessionId) else it }

    fun detach(list: List<Project>, projectId: String, sessionId: String) =
        list.map { if (it.id == projectId) it.copy(sessionIds = it.sessionIds - sessionId) else it }

    /** Sessions in no project. */
    fun unfiled(all: List<String>, list: List<Project>): List<String> {
        val filed = list.flatMap { it.sessionIds }.toSet()
        return all.filter { it !in filed }
    }

    // ---- encoding ----

    fun encodeProject(p: Project): JsonObject = buildJsonObject {
        put("id", p.id); put("title", p.title); put("goal", p.goal); put("created", p.createdMs); put("opened", p.openedMs)
        put("archived", p.archived); put("notes", p.notes)
        p.experience?.let { put("experience", it.name) }
        put("interests", buildJsonArray { p.interests.forEach { add(JsonPrimitive(it)) } })
        put("sessions", buildJsonArray { p.sessionIds.forEach { add(JsonPrimitive(it)) } })
        p.route?.let { r -> put("route", buildJsonObject { put("home", r.home); put("relay", r.relay); put("destination", r.destination) }) }
        put("runs", buildJsonArray {
            p.runs.forEach { r ->
                add(buildJsonObject {
                    put("id", r.id); put("ms", r.ms); put("direction", r.direction.name); put("protocol", r.protocol)
                    put("setup", r.setup); put("placement", r.placement); r.knownSends?.let { put("sent", it) }
                    put("received", r.received); put("complete", r.completeWindow); r.testSessionId?.let { put("test", it) }
                    if (r.simulated) put("simulated", true)
                })
            }
        })
        put("grid", buildJsonArray {
            p.grid.forEach { g ->
                add(buildJsonObject { put("date", g.date); put("series", g.series); put("x", g.x); put("y", g.y); put("sent", g.sent); put("received", g.received) })
            }
        })
    }

    /**
     * Throws [IllegalArgumentException] with a plain reason when a field is missing or impossible. [nowMs] null skips the check
     * of times against the clock: right for this device's own list, where a wrong clock must never hide a project.
     */
    fun decodeProject(o: JsonObject, nowMs: Long?): Project {
        fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content
        fun l(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toLongOrNull()
        val id = s("id")?.takeIf { it.isNotBlank() && it.length <= 64 } ?: throw IllegalArgumentException("a project has no id")
        val created = l("created") ?: throw IllegalArgumentException("project $id has no creation time")
        val opened = l("opened") ?: created
        checkTime(created, nowMs, "creation time"); checkTime(opened, nowMs, "last-opened time")
        val sessions = strings(o["sessions"])
        require(sessions.size == sessions.toSet().size) { "project $id lists a session twice" }
        val runs = (o["runs"] as? JsonArray)?.map { decodeRun(it.jsonObject, nowMs) } ?: emptyList()
        require(runs.size == runs.map { it.id }.toSet().size) { "project $id has two link runs with the same id" }
        val grid = (o["grid"] as? JsonArray)?.map { el ->
            val g = el.jsonObject
            fun gs(k: String) = (g[k] as? JsonPrimitive)?.content ?: throw IllegalArgumentException("a coverage row has no $k")
            fun gi(k: String) = gs(k).toIntOrNull() ?: throw IllegalArgumentException("a coverage row has a bad $k")
            GridRow(gs("date"), gs("series"), gi("x"), gi("y"), gi("sent"), gi("received"))
        } ?: emptyList()
        CoverageReplay.validate(grid)?.let { throw IllegalArgumentException("coverage rows: $it") }
        val route = (o["route"] as? JsonObject)?.let { r ->
            fun rs(k: String) = (r[k] as? JsonPrimitive)?.content.orEmpty()
            LinkRoute(rs("home"), rs("relay"), rs("destination"))
        }
        return Project(id, s("title")?.take(80).orEmpty().ifBlank { "Untitled project" }, s("goal")?.take(MAX_TEXT).orEmpty(),
            created, opened, sessions, (o["archived"] as? JsonPrimitive)?.content == "true", strings(o["interests"]).take(3),
            s("experience")?.let { e -> Experience.entries.firstOrNull { it.name == e } }, route, runs, grid, s("notes")?.take(2000).orEmpty())
    }

    private fun decodeRun(r: JsonObject, nowMs: Long?): LinkRun {
        fun s(k: String) = (r[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
        val id = s("id")?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("a link run has no id")
        val ms = s("ms")?.toLongOrNull() ?: throw IllegalArgumentException("link run $id has no time")
        checkTime(ms, nowMs, "link run time")
        val dir = DirectionReview.Direction.entries.firstOrNull { it.name == s("direction") }
            ?: throw IllegalArgumentException("link run $id has an unknown direction")
        val sent = s("sent")?.toIntOrNull()
        val got = s("received")?.toIntOrNull() ?: throw IllegalArgumentException("link run $id has no received count")
        return try {
            LinkRun(id, ms, dir, s("protocol").orEmpty(), s("setup").orEmpty(), s("placement").orEmpty(), sent, got,
                s("complete") != "false", s("test"), s("simulated") == "true")
        } catch (e: IllegalArgumentException) { throw IllegalArgumentException("link run $id: ${e.message}") }
    }

    private fun strings(e: JsonElement?): List<String> =
        (e as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()

    /** Times before 2000 or more than a day ahead are refused: they come from a broken clock or a damaged file. */
    fun checkTime(ms: Long, nowMs: Long?, what: String) =
        require(nowMs == null || ms in 946_684_800_000L..nowMs + 86_400_000L) { "impossible $what" }

    /** [unread]: entries that could not be read, written back as they were so a save never throws them away. */
    fun encodeList(list: List<Project>, unread: List<JsonElement> = emptyList()): String = buildJsonObject {
        put("v", VERSION); put("items", buildJsonArray { list.forEach { add(encodeProject(it)) }; unread.forEach { add(it) } })
    }.toString()

    /** The entries of a saved list that [decodeList] skips. */
    fun unreadable(text: String?): List<JsonElement> =
        (runCatching { Json.parseToJsonElement(text.orEmpty()).jsonObject }.getOrNull()?.get("items") as? JsonArray)
            ?.filter { el -> runCatching { decodeProject(el.jsonObject, null) }.isFailure } ?: emptyList()

    /** Damaged entries are skipped one by one, so one bad record never loses the rest; null when the text is not a list at all. */
    fun decodeList(text: String?, nowMs: Long? = null): List<Project>? {
        if (text.isNullOrBlank()) return emptyList()
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val items = root["items"] as? JsonArray ?: return null
        return items.mapNotNull { runCatching { decodeProject(it.jsonObject, nowMs) }.getOrNull() }
            .distinctBy { it.id }
    }
}

/**
 * Loads and saves projects. Each save is one database write, so it lands whole or not at all; the copy it replaces is kept
 * under [Projects.PREV_KEY]. If the saved list can't be read (a damaged write, a bad import), the last good copy is used and
 * [recovered] says so.
 */
class ProjectStore(private val get: (String) -> String?, private val set: (String, String) -> Unit) {
    var recovered = false
        private set

    fun load(): List<Project> {
        val main = get(Projects.META_KEY)
        Projects.decodeList(main)?.let { recovered = false; return it }
        recovered = true
        return Projects.decodeList(get(Projects.PREV_KEY)) ?: emptyList()
    }

    fun save(list: List<Project>) {
        val old = get(Projects.META_KEY)
        if (old != null && Projects.decodeList(old) != null) set(Projects.PREV_KEY, old)
        set(Projects.META_KEY, Projects.encodeList(list, Projects.unreadable(old)))
        recovered = false
    }

    var currentId: String?
        get() = get(Projects.CURRENT_KEY)?.takeIf { it.isNotBlank() }
        set(v) = set(Projects.CURRENT_KEY, v ?: "")
}
