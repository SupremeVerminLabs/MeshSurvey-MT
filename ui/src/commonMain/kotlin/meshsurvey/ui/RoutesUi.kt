package meshsurvey.ui

import meshsurvey.core.plan.Bookmark
import meshsurvey.core.plan.Bookmarks
import meshsurvey.core.plan.PackReadiness
import meshsurvey.core.plan.Route
import meshsurvey.core.plan.RoutePoint
import meshsurvey.core.plan.SavedRoutes
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max

internal fun UiModel.routes(): List<Route> =
    routesCache ?: SavedRoutes.decode(station.store.getMeta(SavedRoutes.META_KEY)).also { routesCache = it }

/** Saves straight away, so killing the app right after keeps the change. */
internal fun UiModel.setRoutes(list: List<Route>) {
    station.store.setMeta(SavedRoutes.META_KEY, SavedRoutes.encode(list))
    routesCache = list
    if (shownRoute != null && list.none { it.id == shownRoute!!.id } && !routesDemo) shownRoute = null
}

internal fun UiModel.bookmarks(): List<Bookmark> =
    bookmarksCache ?: Bookmarks.decode(station.store.getMeta(Bookmarks.META_KEY)).also { bookmarksCache = it }

internal fun UiModel.setBookmarks(list: List<Bookmark>) {
    station.store.setMeta(Bookmarks.META_KEY, Bookmarks.encode(list))
    bookmarksCache = list
}

/** Centres the map on a route, zoomed so the whole line fits on a phone screen. */
internal fun UiModel.showRoute(r: Route) {
    val b = r.box()
    val midLat = (b[0] + b[2]) / 2; val midLon = (b[1] + b[3]) / 2
    val spanM = max((b[2] - b[0]) * 111_320.0, (b[3] - b[1]) * 111_320.0 * cos(midLat * PI / 180)).coerceAtLeast(200.0)
    // metres per pixel at zoom z: 156 543 × cos(lat) / 2^z; fit the span into about 320 px.
    val z = (ln(156_543.0 * cos(midLat * PI / 180) * 320 / spanM) / ln(2.0)).coerceIn(3.0, 17.0)
    shownRoute = r
    map.centerOn(midLat, midLon, z)
    tabRequest = Tab.MAP
}

/** The active offline map's bounds (west, south, east, north) and name; null bounds when the map is online. */
internal fun UiModel.offlineMapBounds(): Pair<List<Double>?, String?> {
    val path = tiles.urlTemplate.takeIf { it.startsWith("mbtiles:") }?.removePrefix("mbtiles:")?.substringBefore('#') ?: return null to null
    val mb = platform.openMbtiles(path) ?: return null to null
    return try { (mb.bounds ?: listOf(-180.0, -85.0, 180.0, 85.0)) to mb.name } finally { mb.close() }
}

/** Offline check for an area, with terrain read from this device's store. Reads only. */
internal suspend fun UiModel.packCheck(box: DoubleArray, padM: Double): List<PackReadiness.Item> {
    val tiles = platform.terrain?.list()?.map { it.latS to it.lonW }?.toSet() ?: emptySet()
    val (bounds, name) = offlineMapBounds()
    return PackReadiness.check(box, padM, tiles, bounds, name)
}

/** Made-up routes and spots for the demo, placed around [lat], [lon]. Never saved. */
fun demoRoutes(lat: Double, lon: Double): Pair<List<Route>, List<Bookmark>> {
    val k = 111_320.0 * cos(lat * PI / 180)
    fun p(eM: Double, nM: Double) = RoutePoint(lat + nM / 111_320.0, lon + eM / k)
    val road = Route(-1, "Ridge road (demo)", List(41) { i -> val t = i / 40.0; p(-4_000 + 8_000 * t, 2_500 * kotlin.math.sin(t * PI * 1.5)) })
    val trail = Route(-2, "Creek trail (demo)", List(25) { i -> val t = i / 24.0; p(1_500 * kotlin.math.sin(t * PI * 2), -3_000 + 5_000 * t) })
    val spots = listOf(Bookmark(-1, "Trailhead (demo)", p(-4_000.0, 0.0).lat, p(-4_000.0, 0.0).lon, 14.0),
        Bookmark(-2, "Lookout (demo)", p(2_200.0, 1_800.0).lat, p(2_200.0, 1_800.0).lon, 15.0))
    return listOf(road, trail) to spots
}

/** The demo's routes and spots, placed where the demo was opened; null when the demo is off. */
internal fun UiModel.demoRoutesNow(): Pair<List<Route>, List<Bookmark>>? =
    if (!routesDemo) null else (routesDemoAt ?: (Mercator.lat(map.cy) to Mercator.lon(map.cx))).let { demoRoutes(it.first, it.second) }

internal fun lengthText(m: Double) = if (m < 1_000) "${m.toInt()} m" else "${fmt(m / 1000, 1)} km"
