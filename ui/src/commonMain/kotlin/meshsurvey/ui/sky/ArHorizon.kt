@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui.sky

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.sky.ArLayer
import meshsurvey.core.sky.ArQuality
import meshsurvey.core.sky.ArSettings
import meshsurvey.core.sky.Basis
import meshsurvey.core.sky.Breadcrumbs
import meshsurvey.core.sky.LookAngle
import meshsurvey.core.sky.RidgeLines
import meshsurvey.core.sky.HorizonMark
import meshsurvey.core.sky.NetworkHorizon
import meshsurvey.core.sky.NodeSignal
import meshsurvey.core.sky.RidgeFinder
import meshsurvey.core.sky.TerrainScan
import meshsurvey.core.store.ObsFilter
import meshsurvey.ui.UiModel
import kotlin.math.roundToInt

/**
 * What the AR layers add to Ridge Finder, built from data already on the phone (known nodes, saved sites, past receptions and
 * cached terrain tiles). Nothing here downloads, transmits or touches a recording.
 */
class ArData(
    /** By Ridge Finder target id. */
    val marks: Map<String, HorizonMark>,
    val scan: TerrainScan?,
    val eyeBasis: Basis,
    /** A plain note about missing terrain, if any. */
    val terrainNote: String?,
    val nowMs: Long,
    /** Terrain height lookup (null without tiles), for the layers that place things on the ground. */
    val ground: ((Double, Double) -> Double?)? = null,
    val eyeAltM: Double? = null,
    val fromLat: Double = 0.0,
    val fromLon: Double = 0.0,
    /** Terrain see-through: ridgelines from the scan (empty without terrain). PREDICTED. */
    val ridges: List<RidgeLines.Line> = emptyList(),
    /** Survey breadcrumbs placed from here, nearest first. Signal MEASURED; height basis per crumb. */
    val crumbs: List<PlacedCrumb> = emptyList(),
    val crumbRadiusM: Double = 0.0,
)

/** A breadcrumb as seen from where you stand. [heightBasis] PREDICTED when terrain gave its ground height, UNKNOWN when flat ground was assumed. */
class PlacedCrumb(val crumb: Breadcrumbs.Crumb, val bearingDeg: Double, val elevationDeg: Double, val heightBasis: Basis)

/** Receptions with a position round a spot, newest first, for the breadcrumbs. Read-only, off the main thread. */
suspend fun loadCrumbObs(model: UiModel, lat: Double, lon: Double, radiusM: Double): List<Observation> = withContext(Dispatchers.Default) {
    runCatching {
        val dLat = radiusM / 111_320.0; val dLon = radiusM / (111_320.0 * kotlin.math.cos(lat * kotlin.math.PI / 180).coerceAtLeast(0.05))
        model.station.store.observations(ObsFilter(withPositionOnly = true, bbox = doubleArrayOf(lat - dLat, lat + dLat, lon - dLon, lon + dLon), limit = 20_000, newestFirst = true))
    }.getOrDefault(emptyList())
}

/** Places breadcrumbs: on the terrain where tiles cover them, else on flat ground [NetworkHorizon.EYE_ABOVE_GROUND_M] below the eye. */
fun placeCrumbs(crumbs: List<Breadcrumbs.Crumb>, lat: Double, lon: Double, eyeAltM: Double?, ground: ((Double, Double) -> Double?)?): List<PlacedCrumb> =
    crumbs.map { c ->
        val g = if (eyeAltM != null) ground?.invoke(c.lat, c.lon) else null
        val la = LookAngle.of(lat, lon, eyeAltM, c.lat, c.lon, g?.plus(1.0))
        val el = if (g != null && la.elevationDeg != null) la.elevationDeg!! else kotlin.math.atan2(-NetworkHorizon.EYE_ABOVE_GROUND_M, c.distanceM.coerceAtLeast(1.0)) * 180 / kotlin.math.PI
        PlacedCrumb(c, la.bearingDeg, el, if (g != null) Basis.PREDICTED else Basis.UNKNOWN)
    }

/** Height lookup over cached tiles: bilinear, null on a void or where no tile is cached. */
fun groundOf(set: TerrainSet): (Double, Double) -> Double? = { la, lo ->
    set.tileAt(la, lo)?.let { t -> if (t.nearestKnown(la, lo) == null) null else t.elevation(la, lo) }
}

/** The tiles [loadArTerrain] would look for round a point: when this set doesn't change, there is nothing new to load. */
fun arTilesFor(lat: Double, lon: Double, rangeM: Double): Set<Pair<Int, Int>> = Terrain.tilesFor(lat, lon, rangeM).toSet()

/** Cached tiles only (never downloads) round a point, at most [max] of them (stored tiles are 3 arc-second, about 3 MB each in memory). */
suspend fun loadArTerrain(model: UiModel, lat: Double, lon: Double, rangeM: Double, max: Int = 4): TerrainSet? {
    val store = model.platform.terrain ?: return null
    val cached = runCatching { store.list() }.getOrDefault(emptyList())
    val wanted = Terrain.tilesFor(lat, lon, rangeM).sortedBy { (la, lo) -> (la + .5 - lat) * (la + .5 - lat) + (lo + .5 - lon) * (lo + .5 - lon) }
        .mapNotNull { w -> cached.firstOrNull { it.latS == w.first && it.lonW == w.second } }.take(max)
    val tiles = wanted.mapNotNull { runCatching { store.load(it.latS, it.lonW) }.getOrNull() }
    return if (tiles.isEmpty()) null else runCatching { TerrainSet(tiles) }.getOrNull()
}

/** Receptions from the last 30 days with a "heard from" id, newest first, summarised per known node. Read-only, off the main thread. */
suspend fun loadSignals(model: UiModel, known: List<KnownNode>, nowMs: Long): Map<String, NodeSignal.Summary> = withContext(Dispatchers.Default) {
    runCatching {
        NodeSignal.summarize(model.station.store.observations(ObsFilter(fromMs = nowMs - 30L * 86_400_000L, toMs = nowMs, limit = 20_000, newestFirst = true)), known)
    }.getOrDefault(emptyMap())
}

/** Builds [ArData] off the main thread: terrain scan (when the terrain layer or the horizon needs it) and the placed marks. */
suspend fun buildArData(settings: ArSettings, lat: Double, lon: Double, gpsAltM: Double?, targets: List<RidgeFinder.Target>,
                        terrain: TerrainSet?, signals: Map<String, NodeSignal.Summary>, nowMs: Long,
                        crumbObs: List<Observation> = emptyList()): ArData = withContext(Dispatchers.Default) {
    val ground = terrain?.let { groundOf(it) }
    val (eye, eyeBasis) = NetworkHorizon.eye(gpsAltM, ground?.invoke(lat, lon))
    val q = settings.quality
    val scan = if (ground != null && eye != null) TerrainScan.scan(ground, lat, lon, eye, q.azStepDeg, q.rangeM) else null
    val marks = NetworkHorizon.marks(lat, lon, eye, targets, ground, signals, scan, nowMs) { t -> if (t.kind == "saved site") Basis.PREDICTED else Basis.REPORTED }
        .filter { it.placed.distanceM in 20.0..150_000.0 }.take(q.maxTargets)
    val note = when {
        terrain == null -> "No terrain tiles cached here, so heights are unknown and nothing is checked against ridges. Add terrain in Offline maps, or turn on Download terrain automatically in Settings."
        scan != null && scan.skyline(0.0) == null && scan.skyline(180.0) == null -> "The cached terrain doesn't cover where you stand."
        else -> null
    }
    val ridges = if (settings.has(ArLayer.TERRAIN) && scan != null) RidgeLines.of(scan) else emptyList()
    val crumbs = if (settings.has(ArLayer.CRUMBS)) placeCrumbs(Breadcrumbs.cells(crumbObs, lat, lon, q.crumbRadiusM, q.maxCrumbs), lat, lon, eye, ground) else emptyList()
    ArData(marks.associateBy { it.placed.target.id }, scan, eyeBasis, note, nowMs, ground, eye, lat, lon, ridges, crumbs, q.crumbRadiusM)
}

/** The layer switches and the quality setting. Only the layers this build draws are listed. */
@Composable
fun ArLayerChips(settings: ArSettings, layers: List<ArLayer>, onChange: (ArSettings) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().testTag("ar.layers"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        layers.forEach { l -> Chip(l.label, settings.has(l), "ar.layer.${l.key}") { onChange(settings.toggle(l)) } }
        val next = ArQuality.entries[(settings.quality.ordinal + 1) % ArQuality.entries.size]
        Chip("Quality: ${settings.quality.label}", false, "ar.quality") { onChange(settings.copy(quality = next)) }
    }
}

@Composable
private fun Chip(text: String, on: Boolean, tag: String, onClick: () -> Unit) {
    val ink = Color(0xFF71F3CD)
    Box(Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, if (on) ink else Color(0x99F0FBFF), RoundedCornerShape(6.dp))
        .background(if (on) ink.copy(alpha = .16f) else Color.Transparent).clickable(onClick = onClick).testTag(tag).padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center) { Text((if (on) "■ " else "□ ") + text, color = Color(0xFFF0FBFF), fontSize = 13.sp) }
}

/** The second label line in the camera: look angle, last heard and median SNR, in that order, whatever is known. */
fun horizonLine(m: HorizonMark, nowMs: Long): String = buildList {
    m.placed.elevationDeg?.let { add("${if (it >= 0) "▲" else "▼"}${(kotlin.math.abs(it) * 10).roundToInt() / 10.0}°") }
    m.signal?.let { s ->
        s.lastHeardMs?.let { add("heard ${RidgeFinder.age(((nowMs - it) / 1000).coerceAtLeast(0))}") }
        s.medianSnr?.let { add("SNR ${(it * 10).roundToInt() / 10.0}") }
    }
    NetworkHorizon.viewWord(m.hidden)?.let { add(it) }
}.joinToString(" · ")

/** Readout lines for the selected target, each naming where its figure came from. */
fun horizonReadout(m: HorizonMark, eyeBasis: Basis, nowMs: Long): List<String> = buildList {
    val alt = m.placed.target.altM
    add(when (m.heightBasis) {
        Basis.PREDICTED -> if (m.placed.target.kind == "saved site") "Height ${alt?.roundToInt()} m above sea level: the planned mast top (predicted)."
            else "Ground height ${alt?.roundToInt()} m from terrain tiles (predicted). Its antenna height isn't known."
        Basis.REPORTED, Basis.MEASURED -> "Height ${alt?.roundToInt()} m above sea level (${m.heightBasis.label})."
        Basis.UNKNOWN -> "Height unknown: no terrain tile covers it."
    })
    when (m.hidden) {
        true -> add("Terrain stands between you and it (predicted from terrain tiles). A signal can still bend over or reflect.")
        false -> add("No terrain in the way from here (predicted from terrain tiles; trees and buildings aren't in them).")
        null -> {}
    }
    if (m.placed.target.kind != "saved site") add(m.signal?.let { "Signal (measured): " + NodeSignal.line(it, nowMs) + "." } ?: "Your radios haven't heard it directly in the last 30 days.")
    add("Position: ${if (m.placed.target.kind == "saved site") "saved by you" else "as the node reports it (reported)"}.")
    if (eyeBasis == Basis.PREDICTED) add("Your eye height is the terrain under you plus ${NetworkHorizon.EYE_ABOVE_GROUND_M} m (predicted from terrain tiles), not GPS height.")
    else if (eyeBasis == Basis.MEASURED) add("Your eye height is the GPS height (no terrain tile here), which can be tens of metres off, so look angles are approximate.")
}
