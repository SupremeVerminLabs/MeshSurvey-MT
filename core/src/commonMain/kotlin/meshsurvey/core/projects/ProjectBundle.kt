package meshsurvey.core.projects

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import meshsurvey.core.fleet.Deployment
import meshsurvey.core.fleet.Deployments
import meshsurvey.core.fleet.SiteTask
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * A private project file: the project, its installs (Passport records) and their photos, in plain JSON with a format name
 * and version. Survey logs are not inside: the project lists their ids, and the logs move with the full log export.
 *
 * Import never changes anything by itself: [read] checks the whole file and returns a [Preview] (or the reason it was
 * refused); only [apply] changes data, and the screen asks first. A refused file leaves everything as it was. Opening a file
 * over a project that is already here never removes an install, visit, photo, link run or survey recorded since.
 */
object ProjectBundle {
    const val MAX_PHOTO_CHARS = 3_000_000
    const val MAX_PHOTOS = 200

    fun write(p: Project, sites: List<Deployment>, photos: Map<String, String>, nowMs: Long): String = buildJsonObject {
        put("format", Projects.FORMAT); put("v", Projects.VERSION); put("exported", nowMs)
        put("project", Projects.encodeProject(p))
        put("sites", Json.parseToJsonElement(Deployments.encode(sites)))
        put("photos", buildJsonObject { photos.forEach { (k, v) -> put(k, v) } })
    }.toString()

    data class Preview(
        val project: Project,
        val sites: List<Deployment>,
        val photos: Map<String, String>,
        /** Title of the project on this device this file would replace, when the ids match. */
        val replaces: String?,
        val sessionsHere: Int,
        val sessionsMissing: Int,
        /** Photos the records list that aren't in the file (they were already missing when it was saved). */
        val photosMissing: Int = 0,
    ) {
        /** What opening the file does, given the projects and install records on this device. */
        fun lines(projects: List<Project> = emptyList(), sitesHere: List<Deployment> = emptyList()): List<String> = buildList {
            add("Project: ${project.title}" + if (replaces != null) " (replaces \"$replaces\" on this device)" else " (new on this device)")
            add("${sites.size} install record(s), ${photos.size} photo(s), ${project.runs.size} link run(s), ${project.grid.size} coverage row(s)")
            add("${project.sessionIds.size} survey session(s) listed: $sessionsHere on this device" +
                if (sessionsMissing > 0) ", $sessionsMissing not here (import their logs to see them)" else "")
            if (photosMissing > 0) add("$photosMissing photo(s) listed in the records aren't in the file")
            val here = projects.firstOrNull { it.id == project.id } ?: return@buildList
            val local = sitesHere.filter { it.projectId == project.id }
            val matched = sites.mapNotNull { match(it, local) }.toSet()
            local.filter { it !in matched }.takeIf { it.isNotEmpty() }?.let { only ->
                add("${only.size} install(s) here aren't in the file and stay: " + only.joinToString(", ") { it.name })
            }
            if (matched.isNotEmpty()) add("Matching installs take the file's plan. Visits, photos and confirmed installs from both are kept")
            if (here.grid.isNotEmpty() && project.grid.isNotEmpty() && here.grid != project.grid)
                add("The ${here.grid.size} coverage row(s) here are replaced by the file's ${project.grid.size}")
        }
    }

    sealed interface Result {
        data class Ok(val preview: Preview) : Result
        data class Refused(val reason: String) : Result
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun read(text: String, nowMs: Long, existing: List<Project>, knownSessions: Set<String>): Result {
        if (text.length > Projects.MAX_FILE_CHARS) return Result.Refused("the file is too big (over ${Projects.MAX_FILE_CHARS / 1_000_000} MB)")
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return Result.Refused("this isn't a project file (not JSON)")
        if ((root["format"] as? JsonPrimitive)?.content != Projects.FORMAT) return Result.Refused("this isn't a MeshSurvey project file")
        val v = (root["v"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return Result.Refused("the file has no version")
        if (v > Projects.VERSION) return Result.Refused("the file is from a newer app (version $v); update this app first")
        if (v < 1) return Result.Refused("unsupported file version $v")
        val project = try { Projects.decodeProject(root["project"] as? JsonObject ?: return Result.Refused("the file has no project"), nowMs) }
            catch (e: IllegalArgumentException) { return Result.Refused(e.message ?: "a project field is damaged") }
        val siteItems = ((root["sites"] as? JsonObject)?.get("items") as? JsonArray) ?: JsonArray(emptyList())
        val sites = Deployments.decode((root["sites"] as? JsonObject)?.toString())
        if (sites.size != siteItems.size) return Result.Refused("${siteItems.size - sites.size} install record(s) are damaged")
        if (sites.size != sites.map { it.id }.toSet().size) return Result.Refused("two install records share an id")
        val tags = sites.mapNotNull { it.tag }
        if (tags.size != tags.toSet().size) return Result.Refused("two install records share a tag")
        for (d in sites) {
            val times = listOf(d.installedMs) + d.visits.map { it.ms } + d.installed.map { it.ms }
            if (times.any { runCatching { Projects.checkTime(it, nowMs, "") }.isFailure }) return Result.Refused("${d.name} has an impossible date")
            if (d.installed.map { it.n } != (1..d.installed.size).toList()) return Result.Refused("${d.name} has a gap in its install revisions")
        }
        val photoObj = root["photos"] as? JsonObject ?: JsonObject(emptyMap())
        if (photoObj.size > MAX_PHOTOS) return Result.Refused("more than $MAX_PHOTOS photos")
        val photos = LinkedHashMap<String, String>()
        for ((k, el) in photoObj) {
            val b = (el as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return Result.Refused("photo $k is damaged")
            if (b.length > MAX_PHOTO_CHARS) return Result.Refused("photo $k is too big")
            val bytes = runCatching { Base64.decode(b) }.getOrNull() ?: return Result.Refused("photo $k is damaged")
            if (!isImage(bytes)) return Result.Refused("photo $k isn't a PNG or JPEG picture")
            photos[k] = b
        }
        val referenced = sites.flatMap { d -> d.photos.map { it.id } }.toSet()
        val stamped = sites.map { it.copy(projectId = project.id) }
        val here = project.sessionIds.count { it in knownSessions }
        return Result.Ok(Preview(project, stamped, photos.filterKeys { it in referenced }, existing.firstOrNull { it.id == project.id }?.title,
            here, project.sessionIds.size - here, (referenced - photos.keys).size))
    }

    /**
     * New lists after importing [p]. The project's details come from the file; link runs and surveys from both are kept. An
     * install that is in both is merged ([merge]) and keeps its local id; an install only here stays; one only in the file is
     * added with a fresh local id. Returns the projects, the records and the photos to store.
     */
    fun apply(p: Preview, projects: List<Project>, sites: List<Deployment>): Triple<List<Project>, List<Deployment>, Map<String, String>> {
        val local = sites.filter { it.projectId == p.project.id }.toMutableList()
        val out = sites.toMutableList()
        var next = Deployments.nextId(sites)
        for (f in p.sites) {
            val l = match(f, local)
            val merged = l?.let { merge(it, f) }
            when {
                l == null -> out += f.copy(id = next++)
                // two different install histories can't both be R2: keep this device's record and add the file's beside it
                merged == null -> out += f.copy(id = next++, name = "${f.name} (from the file)", tag = null)
                else -> out[out.indexOfFirst { it.id == l.id }] = merged
            }
            if (l != null) local.remove(l)
        }
        val old = projects.firstOrNull { it.id == p.project.id }
        val project = if (old == null) p.project else p.project.copy(
            sessionIds = (p.project.sessionIds + old.sessionIds).distinct(),
            runs = (p.project.runs + old.runs).distinctBy { it.id }.sortedBy { it.ms },
            grid = p.project.grid.ifEmpty { old.grid }, route = p.project.route ?: old.route)
        return Triple(Projects.upsert(projects, project), out, p.photos)
    }

    /** The record on this device that [f] from a file is a copy of: the same tag, or the same name with the same id or install date. */
    private fun match(f: Deployment, here: List<Deployment>): Deployment? =
        here.firstOrNull { f.tag != null && it.tag == f.tag }
            ?: here.firstOrNull { (f.tag == null || it.tag == null) && it.name == f.name && (it.id == f.id || it.installedMs == f.installedMs) }

    /** The file's plan with the visits, photos, tasks and installs of both; null when the two install histories disagree. */
    private fun merge(here: Deployment, f: Deployment): Deployment? {
        val (short, long) = listOf(here.installed, f.installed).sortedBy { it.size }
        if (long.take(short.size) != short) return null
        return f.copy(id = here.id, tag = f.tag ?: here.tag, installed = long,
            visits = (f.visits + here.visits).distinct().sortedBy { it.ms },
            photos = (f.photos + here.photos).distinctBy { it.id },
            // a task ticked off on either side stays ticked off
            tasks = (f.tasks + here.tasks).groupBy { it.text }.map { (t, both) -> SiteTask(t, both.any { it.done }) })
    }

    private fun isImage(b: ByteArray): Boolean =
        (b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()) ||
            (b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte())
}
