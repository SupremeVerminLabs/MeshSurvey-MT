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
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * A private project file: the project, its installs (Passport records) and their photos, in plain JSON with a format name
 * and version. Survey logs are not inside: the project lists their ids, and the logs move with the full log export.
 *
 * Import never changes anything by itself: [read] checks the whole file and returns a [Preview] (or the reason it was
 * refused); only [apply] replaces data, and the screen asks first. A refused file leaves everything as it was.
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
    ) {
        fun lines(): List<String> = buildList {
            add("Project: ${project.title}" + if (replaces != null) " (replaces \"$replaces\" on this device)" else " (new on this device)")
            add("${sites.size} install record(s), ${photos.size} photo(s), ${project.runs.size} link run(s), ${project.grid.size} coverage row(s)")
            add("${project.sessionIds.size} survey session(s) listed: $sessionsHere on this device" +
                if (sessionsMissing > 0) ", $sessionsMissing not here (import their logs to see them)" else "")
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
        if (!photos.keys.containsAll(referenced)) return Result.Refused("a record points at a photo that isn't in the file")
        val stamped = sites.map { it.copy(projectId = project.id) }
        val here = project.sessionIds.count { it in knownSessions }
        return Result.Ok(Preview(project, stamped, photos.filterKeys { it in referenced }, existing.firstOrNull { it.id == project.id }?.title,
            here, project.sessionIds.size - here))
    }

    /**
     * New lists after importing [p]: the project replaces one with the same id; its install records replace that project's
     * records (other records are untouched) and get fresh local ids. Returns the projects, the records and the photos to store.
     */
    fun apply(p: Preview, projects: List<Project>, sites: List<Deployment>): Triple<List<Project>, List<Deployment>, Map<String, String>> {
        val keep = sites.filter { it.projectId != p.project.id }
        var next = Deployments.nextId(keep)
        val added = p.sites.map { it.copy(id = next++) }
        return Triple(Projects.upsert(projects, p.project), keep + added, p.photos)
    }

    private fun isImage(b: ByteArray): Boolean =
        (b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()) ||
            (b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte())
}
