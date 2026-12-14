package meshsurvey.core.plan

import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.util.Geo
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class RoutePoint(val lat: Double, val lon: Double)

/** A route to plan around (Field Edition route planning): a line imported from a GPX or KML file. Never uploaded. */
data class Route(val id: Long, val name: String, val points: List<RoutePoint>) {
    val lengthM: Double get() = points.zipWithNext().sumOf { (a, b) -> Geo.distanceM(a.lat, a.lon, b.lat, b.lon) }

    /** south, west, north, east */
    fun box(): DoubleArray = doubleArrayOf(points.minOf { it.lat }, points.minOf { it.lon }, points.maxOf { it.lat }, points.maxOf { it.lon })

    /**
     * As a recorded trip, so the toolkit's "along a trip" limit ([meshsurvey.core.toolkit.Corridor]) can use it too. Long straight
     * stretches are filled in every [stepM] metres, because the corridor treats a big jump between points as a new start.
     */
    fun asTrack(stepM: Double = 100.0): List<TrackPoint> {
        val dense = ArrayList<RoutePoint>()
        points.forEachIndexed { i, p ->
            dense += p
            val q = points.getOrNull(i + 1) ?: return@forEachIndexed
            val n = kotlin.math.ceil(Geo.distanceM(p.lat, p.lon, q.lat, q.lon) / stepM).toInt().coerceAtMost(5_000)
            for (s in 1 until n) { val f = s.toDouble() / n; dense += RoutePoint(p.lat + (q.lat - p.lat) * f, p.lon + (q.lon - p.lon) * f) }
        }
        return dense.mapIndexed { i, p ->
            TrackPoint(sessionId = null, ms = i * 1_000L, lat = p.lat, lon = p.lon, accuracyM = null, radioReady = true, source = Source.IMPORTED)
        }
    }
}

/** A named map spot (a GPX waypoint, a KML point, or one saved on the map). */
data class Bookmark(val id: Long, val name: String, val lat: Double, val lon: Double, val zoom: Double? = null)

/**
 * Reads routes and spots from GPX and KML text. A small hand-written reader rather than a full XML library: it only looks
 * for the handful of elements these files use for lines and points, and never runs anything in the file.
 *  - GPX: each `<trk>` (all its segments joined) and each `<rte>` is a route; each `<wpt>` is a spot.
 *  - KML: each Placemark with a `<LineString>` or `<gx:Track>` is a route; each Placemark with a `<Point>` is a spot.
 * Points outside valid latitude and longitude are dropped. Long routes are thinned to [MAX_POINTS] by keeping evenly spaced points.
 */
object RouteImport {
    const val MAX_POINTS = 4_000
    const val MAX_ROUTES = 20

    data class Parsed(val routes: List<Route>, val spots: List<Bookmark>, val notes: List<String>) {
        val empty get() = routes.isEmpty() && spots.isEmpty()
    }

    fun parse(fileName: String, text: String): Parsed {
        val head = text.take(4_000).lowercase()
        val base = fileName.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').ifBlank { "Route" }
        return when {
            "<gpx" in head -> gpx(base, text)
            "<kml" in head -> kml(base, text)
            else -> Parsed(emptyList(), emptyList(), listOf("This doesn't look like a GPX or KML file."))
        }
    }

    private fun gpx(base: String, text: String): Parsed {
        val notes = ArrayList<String>()
        val routes = ArrayList<Route>()
        var dropped = 0
        fun pts(block: String, tag: String): List<RoutePoint> = elements(block, tag).mapNotNull { (attrs, _) ->
            val la = attr(attrs, "lat"); val lo = attr(attrs, "lon")
            point(la, lo) ?: run { dropped++; null }
        }
        for ((i, b) in (blocks(text, "trk") + blocks(text, "rte")).withIndex()) {
            val p = pts(b, "trkpt") + pts(b, "rtept")
            val name = name(firstText(b, "name")) ?: "$base ${i + 1}"
            route(routes, notes, name, p)
        }
        val spots = elements(text, "wpt").mapIndexedNotNull { i, (attrs, body) ->
            val p = point(attr(attrs, "lat"), attr(attrs, "lon")) ?: run { dropped++; return@mapIndexedNotNull null }
            Bookmark(0, name(firstText(body, "name")) ?: "Spot ${i + 1}", p.lat, p.lon)
        }
        if (dropped > 0) notes += "$dropped points had no valid position and were left out."
        return finish(routes, spots, notes)
    }

    private fun kml(base: String, text: String): Parsed {
        val notes = ArrayList<String>()
        val routes = ArrayList<Route>()
        val spots = ArrayList<Bookmark>()
        for ((i, pm) in blocks(text, "Placemark").withIndex()) {
            val name = name(firstText(pm, "name"))
            val lines = blocks(pm, "LineString").mapNotNull { firstText(it, "coordinates") }
            val track = elements(pm, "gx:coord").map { it.second }
            when {
                lines.isNotEmpty() -> lines.forEachIndexed { j, c ->
                    route(routes, notes, (name ?: "$base ${i + 1}") + if (lines.size > 1) " (${j + 1})" else "", coords(c))
                }
                track.isNotEmpty() -> route(routes, notes, name ?: "$base ${i + 1}", track.mapNotNull { c ->
                    val p = c.trim().split(Regex("\\s+")); point(p.getOrNull(1), p.getOrNull(0))
                })
                else -> blocks(pm, "Point").firstNotNullOfOrNull { firstText(it, "coordinates") }?.let { coords(it).firstOrNull() }
                    ?.let { spots += Bookmark(0, name ?: "Spot ${spots.size + 1}", it.lat, it.lon) }
            }
        }
        return finish(routes, spots, notes)
    }

    private fun route(out: MutableList<Route>, notes: MutableList<String>, name: String, p: List<RoutePoint>) {
        val clean = p.zipWithNext().filter { (a, b) -> a != b }.map { it.second }.let { if (p.isEmpty()) p else listOf(p.first()) + it }
        if (clean.size < 2) { notes += "\"$name\" has fewer than two points, so it was left out."; return }
        val thin = if (clean.size <= MAX_POINTS) clean else {
            notes += "\"$name\" had ${clean.size} points; kept $MAX_POINTS evenly spaced ones."
            List(MAX_POINTS) { i -> clean[(i.toLong() * (clean.size - 1) / (MAX_POINTS - 1)).toInt()] }
        }
        out += Route(0, name, thin)
    }

    private fun finish(routes: List<Route>, spots: List<Bookmark>, notes: MutableList<String>): Parsed {
        if (routes.size > MAX_ROUTES) notes += "The file has ${routes.size} routes; only the first $MAX_ROUTES were kept."
        if (routes.isEmpty() && spots.isEmpty() && notes.isEmpty()) notes += "No routes or spots were found in this file."
        return Parsed(routes.take(MAX_ROUTES), spots.take(Bookmarks.MAX), notes)
    }

    /** KML coordinates: "lon,lat[,alt]" groups separated by spaces or new lines. */
    private fun coords(s: String): List<RoutePoint> = s.trim().split(Regex("\\s+")).mapNotNull { g ->
        val p = g.split(","); point(p.getOrNull(1), p.getOrNull(0))
    }

    private fun point(lat: String?, lon: String?): RoutePoint? {
        val la = lat?.trim()?.toDoubleOrNull() ?: return null
        val lo = lon?.trim()?.toDoubleOrNull() ?: return null
        if (la.isNaN() || lo.isNaN() || la !in -90.0..90.0 || lo !in -180.0..180.0) return null
        return RoutePoint(la, lo)
    }

    /** Inner text of every `<tag ...>...</tag>` (any namespace prefix in [tag] is matched literally). */
    private fun blocks(s: String, tag: String): List<String> =
        Regex("<$tag(?:\\s[^>]*)?>(.*?)</$tag\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).findAll(s).map { it.groupValues[1] }.toList()

    /** Attributes and inner text of every `<tag .../>` or `<tag ...>...</tag>`. */
    private fun elements(s: String, tag: String): List<Pair<String, String>> =
        Regex("<$tag(\\s[^>]*?)?(?:/>|>(.*?)</$tag\\s*>)", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .findAll(s).map { it.groupValues[1] to it.groupValues[2] }.toList()

    private fun firstText(s: String, tag: String): String? = blocks(s, tag).firstOrNull()

    private fun attr(attrs: String, name: String): String? =
        Regex("\\b$name\\s*=\\s*[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)

    /** Plain text: CDATA unwrapped, the five XML entities decoded, tags and control characters removed, at most 60 characters. */
    fun name(raw: String?): String? {
        if (raw == null) return null
        val t = raw.replace(Regex("<!\\[CDATA\\[(.*?)]]>", RegexOption.DOT_MATCHES_ALL), "$1").replace(Regex("<[^>]*>"), "")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
            .replace(Regex("[\\u0000-\\u001f|;]"), " ").replace(Regex("\\s+"), " ").trim().take(60)
        return t.ifBlank { null }
    }
}

/** Saved routes, kept in the local database's key-value table. One line per route; damaged lines are skipped. */
object SavedRoutes {
    const val META_KEY = "plan_routes"
    const val MAX = 20
    private const val VERSION = "r1"

    fun encode(list: List<Route>): String = list.joinToString("\n") { r ->
        "$VERSION|${r.id}|${r.name.replace('|', ' ')}|" + r.points.joinToString(";") { "${round6(it.lat)},${round6(it.lon)}" }
    }

    fun decode(text: String?): List<Route> = text.orEmpty().lines().mapNotNull { line ->
        val p = line.split("|")
        if (p.size != 4 || p[0] != VERSION) return@mapNotNull null
        runCatching {
            val pts = p[3].split(";").map { val c = it.split(","); RoutePoint(c[0].toDouble(), c[1].toDouble()) }
            Route(p[1].toLong(), p[2], pts)
        }.getOrNull()?.takeIf { r -> r.points.size >= 2 && r.points.all { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 } }
    }

    /** Adds [new] routes with fresh ids, keeping the newest [MAX]. */
    fun add(list: List<Route>, new: List<Route>): List<Route> {
        var id = (list.maxOfOrNull { it.id } ?: 0L)
        return (list + new.map { it.copy(id = ++id) }).takeLast(MAX)
    }

    private fun round6(v: Double) = kotlin.math.round(v * 1e6) / 1e6
}

/** Map bookmarks: named spots to jump to on the map. Kept locally, never uploaded. */
object Bookmarks {
    const val META_KEY = "map_bookmarks"
    const val MAX = 50
    private const val VERSION = "b1"

    fun encode(list: List<Bookmark>): String = list.joinToString("\n") { b ->
        listOf(VERSION, b.id, b.name.replace('|', ' '), b.lat, b.lon, b.zoom ?: "").joinToString("|")
    }

    fun decode(text: String?): List<Bookmark> = text.orEmpty().lines().mapNotNull { line ->
        val p = line.split("|")
        if (p.size != 6 || p[0] != VERSION) return@mapNotNull null
        runCatching { Bookmark(p[1].toLong(), p[2], p[3].toDouble(), p[4].toDouble(), p[5].toDoubleOrNull()) }.getOrNull()
            ?.takeIf { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }
    }

    /** Adds [new] with fresh ids. The same spot (within about a metre) saved again replaces the old one. Keeps the newest [MAX]. */
    fun add(list: List<Bookmark>, new: List<Bookmark>): List<Bookmark> {
        var id = list.maxOfOrNull { it.id } ?: 0L
        var out = list
        for (b in new) {
            out = out.filterNot { abs(it.lat - b.lat) < 1e-5 && abs(it.lon - b.lon) < 1e-5 } + b.copy(id = ++id, name = RouteImport.name(b.name) ?: "Spot")
        }
        return out.takeLast(MAX)
    }

    fun remove(list: List<Bookmark>, id: Long) = list.filterNot { it.id == id }
}

/**
 * Offline readiness for an area (a route or a spot): is everything needed out of signal on this device? Terrain tiles for the
 * site finder and predictions, and an offline map file that covers the area. Read only; downloads nothing.
 */
object PackReadiness {
    enum class State { READY, PARTLY, MISSING }
    data class Item(val what: String, val state: State, val detail: String)

    /**
     * [box] is south, west, north, east; [padM] widens it (a corridor, a study radius). [terrainTiles] are the (south, west)
     * tiles stored on this device. [mapBounds] is the active offline map's west, south, east, north, or null when the map is online.
     */
    fun check(box: DoubleArray, padM: Double, terrainTiles: Set<Pair<Int, Int>>, mapBounds: List<Double>?, mapName: String?): List<Item> {
        val dLat = padM / 111_320.0
        val midLat = (box[0] + box[2]) / 2
        val dLon = padM / (111_320.0 * max(0.05, kotlin.math.cos(midLat * kotlin.math.PI / 180)))
        val s = max(-89.999, box[0] - dLat); val n = min(89.999, box[2] + dLat)
        val w = max(-179.999, box[1] - dLon); val e = min(179.999, box[3] + dLon)
        val need = meshsurvey.core.predict.Terrain.tilesInBox(s, w, n + 1e-9, e + 1e-9).distinct()
        val have = need.count { it in terrainTiles }
        val missing = need.filter { it !in terrainTiles }.map { meshsurvey.core.predict.Terrain.tileName(it.first, it.second) }
        val terrain = when {
            missing.isEmpty() -> Item("Terrain", State.READY, "All ${need.size} terrain tile${if (need.size == 1) "" else "s"} are on this device.")
            have == 0 -> Item("Terrain", State.MISSING, "None of the ${need.size} terrain tiles are on this device (${missing.take(4).joinToString()}${if (missing.size > 4) ", …" else ""}).")
            else -> Item("Terrain", State.PARTLY, "$have of ${need.size} terrain tiles are on this device; missing ${missing.take(4).joinToString()}${if (missing.size > 4) ", …" else ""}.")
        }
        val map = when {
            mapBounds == null -> Item("Map", State.MISSING, "The map is online, so it won't show out of signal. Pick an offline map file in Settings.")
            else -> {
                val (mw, ms, me, mn) = mapBounds
                val inside = s >= ms && n <= mn && w >= mw && e <= me
                val overlap = s < mn && n > ms && w < me && e > mw
                when {
                    inside -> Item("Map", State.READY, "The offline map${mapName?.let { " \"$it\"" } ?: ""} covers the whole area.")
                    overlap -> Item("Map", State.PARTLY, "The offline map${mapName?.let { " \"$it\"" } ?: ""} covers only part of the area.")
                    else -> Item("Map", State.MISSING, "The offline map${mapName?.let { " \"$it\"" } ?: ""} doesn't cover this area.")
                }
            }
        }
        return listOf(terrain, map)
    }

    fun overall(items: List<Item>): State = when {
        items.all { it.state == State.READY } -> State.READY
        items.all { it.state == State.MISSING } -> State.MISSING
        else -> State.PARTLY
    }
}
