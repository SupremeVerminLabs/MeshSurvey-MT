package meshsurvey.core.map

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.math.cos

/**
 * Map areas saved for use with no signal. The user picks an area (the part of the map on screen), the layers and how close in
 * to go; the app downloads those tiles once and keeps them until the area is deleted. Only map services whose terms allow
 * saving tiles ahead of time are offered: the USGS National Map (US Government work, public domain). OpenStreetMap's own tile
 * servers forbid bulk downloads, so street maps for offline use come from an MBTiles file instead.
 */
object OfflineAreas {
    const val VERSION = 1
    /** One area may hold at most this many tiles, so a download stays polite to the free map service and fits on a phone. */
    const val MAX_TILES = 6_000
    const val MIN_ZOOM = 6
    const val MAX_ZOOM = 16

    /** A layer that may be saved, with a rough size per tile for the estimate shown before downloading. */
    enum class Layer(val label: String, val avgKb: Int) {
        TOPO("Topo", 24), SATELLITE("Satellite", 34), SATELLITE_ROADS("Satellite + roads", 38), RELIEF("Terrain shading", 9)
    }

    enum class State { DOWNLOADING, PAUSED, READY, PARTIAL }

    data class Area(
        val id: Long, val name: String,
        val west: Double, val south: Double, val east: Double, val north: Double,
        val minZoom: Int, val maxZoom: Int, val layers: List<Layer>,
        val createdMs: Long, val tiles: Int, val saved: Int = 0, val failed: Int = 0, val bytes: Long = 0,
        val state: State = State.PAUSED,
    ) {
        val done get() = saved + failed >= tiles
        val fraction get() = if (tiles == 0) 1f else (saved + failed).toFloat() / tiles
        fun contains(lat: Double, lon: Double) = lat in south..north && lon in west..east
    }

    data class Bounds(val west: Double, val south: Double, val east: Double, val north: Double)

    fun tileX(lon: Double, z: Int): Int = floor((lon + 180.0) / 360.0 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
    fun tileY(lat: Double, z: Int): Int {
        val r = lat.coerceIn(-85.05, 85.05) * PI / 180
        return floor((1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
    }

    /** Tiles per zoom level covering [b]; the area may not cross the date line (the map view never needs it to). */
    fun ranges(b: Bounds, minZoom: Int, maxZoom: Int): List<Triple<Int, IntRange, IntRange>> = (minZoom..maxZoom).map { z ->
        Triple(z, tileX(b.west, z)..tileX(b.east, z), tileY(b.north, z)..tileY(b.south, z))
    }

    /** Tiles of one layer. */
    fun count(b: Bounds, minZoom: Int, maxZoom: Int): Long =
        ranges(b, minZoom, maxZoom).sumOf { (_, xs, ys) -> (xs.last - xs.first + 1).toLong() * (ys.last - ys.first + 1) }

    fun totalTiles(b: Bounds, minZoom: Int, maxZoom: Int, layers: List<Layer>) = count(b, minZoom, maxZoom) * layers.size

    fun estimateBytes(b: Bounds, minZoom: Int, maxZoom: Int, layers: List<Layer>): Long =
        count(b, minZoom, maxZoom) * layers.sumOf { it.avgKb } * 1024L

    /** Every tile of the area as (z, x, y), widest view first so the overview is usable early. */
    fun tiles(b: Bounds, minZoom: Int, maxZoom: Int): Sequence<Triple<Int, Int, Int>> = sequence {
        ranges(b, minZoom, maxZoom).forEach { (z, xs, ys) -> for (x in xs) for (y in ys) yield(Triple(z, x, y)) }
    }

    /** The deepest zoom that keeps all [layers] of [b] under [MAX_TILES], starting from [minZoom]; null if even one level is too big. */
    fun deepestAllowed(b: Bounds, minZoom: Int, layers: List<Layer>, limit: Int = MAX_TILES): Int? {
        if (layers.isEmpty()) return MAX_ZOOM
        var best: Int? = null
        for (z in minZoom..MAX_ZOOM) { if (totalTiles(b, minZoom, z, layers) <= limit) best = z else break }
        return best
    }

    /** Plain words for an area's size on the ground, like "12 × 8 km". */
    fun extent(b: Bounds): String {
        val midLat = (b.north + b.south) / 2
        val wKm = (b.east - b.west) * 111.32 * cos(midLat * PI / 180)
        val hKm = (b.north - b.south) * 110.57
        fun r(v: Double) = if (v >= 10) "${v.toInt()}" else "${(v * 10).toInt() / 10.0}"
        return "${r(wKm)} × ${r(hKm)} km"
    }

    fun sizeText(bytes: Long): String = when {
        bytes >= 1_073_741_824L -> "${(bytes / 107_374_182.4).toInt() / 10.0} GB"
        bytes >= 1_048_576L -> "${(bytes / 104_857.6).toInt() / 10.0} MB"
        bytes >= 1024L -> "${bytes / 1024} KB"
        else -> "$bytes B"
    }

    fun nextId(list: List<Area>) = (list.maxOfOrNull { it.id } ?: 0L) + 1
    fun upsert(list: List<Area>, a: Area) = if (list.any { it.id == a.id }) list.map { if (it.id == a.id) a else it } else list + a

    /** A download stopped by closing the app is shown as paused, so it can be carried on. */
    fun afterRestart(list: List<Area>) = list.map { if (it.state == State.DOWNLOADING) it.copy(state = State.PAUSED) else it }

    fun encode(list: List<Area>): String = buildJsonObject {
        put("v", VERSION)
        put("items", buildJsonArray {
            list.forEach { a ->
                add(buildJsonObject {
                    put("id", a.id); put("name", a.name)
                    put("w", a.west); put("s", a.south); put("e", a.east); put("n", a.north)
                    put("z0", a.minZoom); put("z1", a.maxZoom)
                    put("layers", buildJsonArray { a.layers.forEach { add(JsonPrimitive(it.name)) } })
                    put("created", a.createdMs); put("tiles", a.tiles); put("saved", a.saved); put("failed", a.failed)
                    put("bytes", a.bytes); put("state", a.state.name)
                })
            }
        })
    }.toString()

    /** Entries that don't parse are skipped, so one damaged record never loses the others. */
    fun decode(text: String?): List<Area> {
        if (text.isNullOrBlank()) return emptyList()
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return emptyList()
        val items = (root["items"] as? JsonArray) ?: return emptyList()
        return items.mapNotNull { el ->
            runCatching {
                val o = el.jsonObject
                fun p(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
                fun d(k: String) = p(k)!!.toDouble()
                val layers = (o["layers"] as? JsonArray)?.mapNotNull { l ->
                    (l as? JsonPrimitive)?.content?.let { n -> Layer.entries.firstOrNull { it.name == n } }
                } ?: emptyList()
                val w = d("w"); val s = d("s"); val e = d("e"); val n = d("n")
                require(s < n && w < e && s >= -90 && n <= 90 && w >= -180 && e <= 180 && layers.isNotEmpty())
                Area(p("id")!!.toLong(), p("name").orEmpty().ifBlank { "Saved area" }, w, s, e, n,
                    p("z0")!!.toInt().coerceIn(0, MAX_ZOOM), p("z1")!!.toInt().coerceIn(0, MAX_ZOOM), layers,
                    p("created")?.toLongOrNull() ?: 0L, p("tiles")!!.toInt(), p("saved")?.toIntOrNull() ?: 0,
                    p("failed")?.toIntOrNull() ?: 0, p("bytes")?.toLongOrNull() ?: 0L,
                    State.entries.firstOrNull { it.name == p("state") } ?: State.PAUSED)
            }.getOrNull()
        }
    }
}
