package meshsurvey.core.review

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * A 60-second incident bookmark (Astra 07, PR 1 item 5): the minute, the map cell and the filters you were looking at, and a
 * note. It points at the stored log (session ids); it never copies raw receptions. Opened weeks later it says which build saved
 * it and, if the recording was deleted since, keeps the note and says why replay is not available.
 */
data class IncidentBookmark(
    val id: Long,
    val createdMs: Long,
    val fromMs: Long,
    val toMs: Long,
    /** Map grid cell key, if a cell was selected. */
    val cell: Long? = null,
    /** The filters as plain name/value pairs (preset, protocol, receiver...), so they can be put back. */
    val filters: Map<String, String> = emptyMap(),
    val note: String = "",
    /** App build number (version code) that saved it. */
    val build: Int? = null,
    val sessions: List<String> = emptyList(),
    val observers: List<String> = emptyList(),
)

object IncidentBookmarks {
    const val META_KEY = "review.bookmarks"
    const val MAX = 200
    const val NOTE_MAX = 500

    fun make(id: Long, nowMs: Long, minuteMs: Long, cell: Long?, filters: Map<String, String>, note: String, build: Int?,
             sessions: List<String>, observers: List<String>): IncidentBookmark {
        val s = ReviewTimeline.binStart(minuteMs)
        return IncidentBookmark(id, nowMs, s, s + ReviewTimeline.BIN_MS, cell, filters, note.trim().take(NOTE_MAX), build,
            sessions.distinct(), observers.distinct())
    }

    /** Adds [b] (newest first), keeping at most [MAX]. */
    fun add(list: List<IncidentBookmark>, b: IncidentBookmark): List<IncidentBookmark> = (listOf(b) + list.filter { it.id != b.id }).take(MAX)

    sealed class Replay {
        object Available : Replay()
        /** Some of the sessions are gone; the rest can still be shown. */
        data class Partial(val missing: Int) : Replay()
        data class Unavailable(val why: String) : Replay()
    }

    fun replay(b: IncidentBookmark, existingSessions: Set<String>): Replay {
        if (b.sessions.isEmpty()) return Replay.Unavailable("Nothing was being recorded in that minute, so there is nothing to replay. The note is kept.")
        val missing = b.sessions.count { it !in existingSessions }
        return when {
            missing == 0 -> Replay.Available
            missing == b.sessions.size -> Replay.Unavailable("The recording of that minute was deleted from this device, so it can't be replayed. The note is kept.")
            else -> Replay.Partial(missing)
        }
    }

    /** "Saved in build 512; this is build 560." or null when the builds match or are unknown. */
    fun buildNote(b: IncidentBookmark, currentBuild: Int?): String? {
        val then = b.build ?: return null
        if (currentBuild == null || currentBuild == then) return null
        return "Saved in build $then; this is build $currentBuild. Screens may look different, the recorded data is the same."
    }

    fun encode(list: List<IncidentBookmark>): String = buildJsonObject {
        put("version", 1)
        put("bookmarks", buildJsonArray {
            list.forEach { b ->
                add(buildJsonObject {
                    put("id", b.id); put("created", b.createdMs); put("from", b.fromMs); put("to", b.toMs)
                    b.cell?.let { put("cell", it) }
                    put("filters", JsonObject(b.filters.mapValues { JsonPrimitive(it.value) }))
                    put("note", b.note)
                    b.build?.let { put("build", it) }
                    put("sessions", JsonArray(b.sessions.map { JsonPrimitive(it) }))
                    put("observers", JsonArray(b.observers.map { JsonPrimitive(it) }))
                })
            }
        })
    }.toString()

    /** Unknown fields are ignored; a damaged list opens empty rather than failing. */
    fun decode(text: String?): List<IncidentBookmark> {
        if (text.isNullOrBlank()) return emptyList()
        return try {
            Json.parseToJsonElement(text).jsonObject["bookmarks"]?.jsonArray?.mapNotNull { el ->
                runCatching {
                    val o = el.jsonObject
                    fun l(k: String) = o[k]?.jsonPrimitive?.longOrNull
                    fun strs(k: String) = (o[k] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                    IncidentBookmark(l("id")!!, l("created")!!, l("from")!!, l("to")!!, l("cell"),
                        (o["filters"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty(),
                        o["note"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["build"]?.jsonPrimitive?.intOrNull, strs("sessions"), strs("observers"))
                }.getOrNull()
            }.orEmpty()
        } catch (_: Exception) { emptyList() }
    }
}
