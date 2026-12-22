package meshsurvey.ui.terrain3d

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.view3d.Flythrough
import meshsurvey.core.view3d.Ground
import meshsurvey.core.view3d.HeightGrid
import meshsurvey.core.view3d.LocalFrame
import meshsurvey.core.view3d.Orbit
import meshsurvey.core.view3d.P2
import meshsurvey.core.view3d.snrBand
import meshsurvey.ui.UiModel
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/** One measured square for the Relief Atlas: its centre, median SNR over the receptions that had one, and how many there were. */
class ReliefCell(val key: Long, val lat: Double, val lon: Double, val medianSnr: Double?, val samples: Int, val receptions: Int)
class ReliefNode(val id: String, val name: String, val lat: Double, val lon: Double, val heard: Boolean)

/** What the 3D view shows: the area (centre and half-width in metres), the measured squares, saved nodes and your track. */
class ReliefScene(val centerLat: Double, val centerLon: Double, val halfM: Double, val cells: List<ReliefCell>,
                  val nodes: List<ReliefNode>, val track: List<Pair<Double, Double>>,
                  /** The recorded route with times, oldest first, for the flythrough. Empty: no FLY button. */
                  val flyTrack: List<ReliefFix> = emptyList(),
                  /** Receptions at their recorded places and times, shown as the flythrough reaches them. */
                  val events: List<ReliefEvent> = emptyList())
class ReliefFix(val ms: Long, val lat: Double, val lon: Double)
class ReliefEvent(val ms: Long, val lat: Double, val lon: Double, val snr: Double?)

/** What the camera is doing: the user's orbit, or following the recorded route. */
private class Fly(val track: List<Flythrough.Point>, val play: LongArray, val events: List<Flythrough.Event>)

private object Ink {
    val bg = Color(0xFF0E1D29); val panel = Color(0xFF112434); val line = Color(0xFF29455A)
    val text = Color(0xFFF0FBFF); val dim = Color(0xFF9FB6C4); val sel = Color(0xFF71F3CD); val review = Color(0xFFFFBC70)
}

private fun rgb(c: Int) = Color(0xFF000000 or c.toLong())

/**
 * The Relief Atlas (Astra 08, concept 01): measured squares on a raised terrain surface. Terrain comes from the tiles already on
 * this device (fetched automatically where that is switched on); with none, the ground is drawn flat and says so. Reads only
 * stored data: nothing is sent to a radio.
 */
@Composable
fun ReliefAtlas(model: UiModel, scene: ReliefScene, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val cells = meshsurvey.ui.groundCells(meshsurvey.ui.LocalQuality.current)
    var grid by remember(scene.centerLat, scene.centerLon, scene.halfM, cells) { mutableStateOf<HeightGrid?>(null) }
    var note by remember(scene.centerLat, scene.centerLon, scene.halfM) { mutableStateOf("Loading terrain…") }
    LaunchedEffect(scene.centerLat, scene.centerLon, scene.halfM, cells) {
        val (g, msg) = withContext(Dispatchers.Default) { loadGrid(model, scene, cells) }
        grid = g; note = msg
    }
    ReliefAtlasView(scene, grid, note, onClose, modifier, model.platform::utcOffsetMs)
}

private suspend fun loadGrid(model: UiModel, scene: ReliefScene, n: Int = 56): Pair<HeightGrid, String> {
    val frame = LocalFrame(scene.centerLat, scene.centerLon)
    val latR = scene.halfM / 111_320.0; val lonR = scene.halfM / (111_320.0 * cos(scene.centerLat * kotlin.math.PI / 180).coerceAtLeast(0.01))
    val store = model.platform.terrain
    val tiles = if (store == null) emptyList() else buildList {
        for (la in floor(scene.centerLat - latR).toInt()..floor(scene.centerLat + latR).toInt())
            for (lo in floor(scene.centerLon - lonR).toInt()..floor(scene.centerLon + lonR).toInt())
                runCatching { store.load(la, lo) }.getOrNull()?.let { add(it) }
    }
    val set = if (tiles.isEmpty()) null else runCatching { TerrainSet(tiles) }.getOrNull()
    val g = HeightGrid.sample(frame, n, scene.halfM) { la, lo -> set?.elevation(la, lo) }
    val msg = when {
        set == null -> "No terrain on this device for this area, so the ground is flat. Turn on Download terrain automatically in Settings, or add terrain in Offline maps."
        g.known < n * n -> "Part of this area has no terrain data; those parts sit at the average height."
        else -> ""
    }
    return g to msg
}

/** The view itself, given a height grid (tests pass a made-up one). */
@Composable
fun ReliefAtlasView(scene: ReliefScene, grid: HeightGrid?, note: String, onClose: () -> Unit, modifier: Modifier = Modifier,
                    utcOffsetMs: (Long) -> Long = { 0L }) {
    var orbit by remember { mutableStateOf(Orbit()) }
    // Opens on the weakest measured square, the one most worth a look; a tap picks another and live updates keep the choice.
    var selected by remember { mutableStateOf(scene.cells.minByOrNull { it.medianSnr ?: 99.0 }?.key) }
    var spin by remember { mutableStateOf(false) }
    var columns by remember { mutableStateOf(false) }
    var cinema by remember { mutableStateOf(false) }
    LaunchedEffect(spin) {
        while (spin && isActive) { withFrameMillis { }; orbit = orbit.copy(yawDeg = (orbit.yawDeg + 0.25) % 360) }
    }
    // Flythrough: built once per scene, played over FLY_MS (pausable and scrubbable). The orbit is kept and comes back after.
    val fly = remember(scene) {
        val f = LocalFrame(scene.centerLat, scene.centerLon)
        val t = scene.flyTrack.sortedBy { it.ms }.map { Flythrough.Point(it.ms, f.x(it.lon), f.y(it.lat)) }
        if (t.size < 2) null else Fly(t, Flythrough.playTimes(t), scene.events.map { Flythrough.Event(it.ms, f.x(it.lon), f.y(it.lat), it.snr) })
    }
    var flying by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var flyT by remember { mutableStateOf(0f) }
    var yaw by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(playing) {
        var last = 0L
        while (playing && isActive) {
            val now = withFrameMillis { it }
            if (last != 0L) flyT = (flyT + (now - last) / FLY_MS.toFloat()).coerceAtMost(1f)
            last = now
            // The camera turns smoothly toward the direction of travel, once per frame, so a sharp bend doesn't snap the view.
            fly?.let { f -> Flythrough.at(f.track, f.play, flyT.toDouble())?.let { p -> yaw = yaw?.let { Flythrough.ease(it, p.headingDeg, 0.08) } ?: p.headingDeg } }
            if (flyT >= 1f) playing = false
        }
    }
    val pose = if (flying && fly != null) Flythrough.at(fly.track, fly.play, flyT.toDouble()) else null
    val view = if (pose != null) Flythrough.camera(pose.copy(headingDeg = yaw ?: pose.headingDeg), orbit) else orbit
    val shown = if (pose != null && fly != null) Flythrough.shown(fly.events, pose.ms) else null
    val controls = Controls(orbit, { orbit = it }, spin, { spin = it }, columns, { columns = it }, fly != null, flying,
        { flying = it; playing = it; if (it) { flyT = 0f; yaw = null; spin = false } }, playing, { playing = it }, flyT, { flyT = it; yaw = null },
        pose, shown?.size, utcOffsetMs, onClose, { cinema = true; if (!flying) spin = true })
    BoxWithConstraints(modifier.background(Ink.bg).testTag("relief")) {
        val wide = maxWidth > 760.dp
        // Cinema: the scene alone, full size, turning slowly (or flying the route), for screen recordings. One faint chip brings the controls back.
        if (cinema) Box(Modifier.fillMaxSize()) {
            Scene(scene, grid, view, selected, columns, shown, pose, { if (!flying) orbit = it }, { selected = it })
            Box(Modifier.align(Alignment.TopEnd).padding(12.dp).clip8().background(Ink.bg.copy(alpha = .35f))
                .clickable { cinema = false; spin = false }.testTag("relief.cinema.exit").padding(horizontal = 10.dp, vertical = 6.dp)) {
                Text("EXIT", color = Ink.text.copy(alpha = .55f), fontSize = 11.sp, letterSpacing = 1.sp)
            }
        } else if (wide) Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) { Scene(scene, grid, view, selected, columns, shown, pose, { if (!flying) orbit = it }, { selected = it }) ; Overlay(controls) }
            Box(Modifier.width(320.dp).fillMaxHeight().background(Ink.panel).padding(20.dp)) { Inspector(scene, grid, selected, note) }
        } else Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) { Scene(scene, grid, view, selected, columns, shown, pose, { if (!flying) orbit = it }, { selected = it }); Overlay(controls) }
            Box(Modifier.fillMaxWidth().background(Ink.panel).padding(16.dp)) { Inspector(scene, grid, selected, note) }
        }
    }
}

/** Everything the overlay buttons read and change. */
private class Controls(val orbit: Orbit, val setOrbit: (Orbit) -> Unit, val spin: Boolean, val setSpin: (Boolean) -> Unit,
                       val columns: Boolean, val setColumns: (Boolean) -> Unit, val canFly: Boolean, val flying: Boolean,
                       val setFlying: (Boolean) -> Unit, val playing: Boolean, val setPlaying: (Boolean) -> Unit, val flyT: Float,
                       val setFlyT: (Float) -> Unit, val pose: Flythrough.Pose?, val shownCount: Int?, val utcOffsetMs: (Long) -> Long,
                       val onClose: () -> Unit, val onCinema: () -> Unit)

/** The flythrough plays a whole route in this long; pause and the slider take it anywhere. */
const val FLY_MS = 40_000L

@Composable
private fun BoxScope.Overlay(c: Controls) {
    val orbit = c.orbit
    Column(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("LOCAL RF / 3D", false) {}
            if (!c.flying) Chip(if (c.spin) "STOP" else "SPIN", c.spin, "relief.spin") { c.setSpin(!c.spin) }
            Chip("HEIGHT ×${orbit.exaggeration.roundToInt()}", false, "relief.height") {
                c.setOrbit(orbit.copy(exaggeration = when (orbit.exaggeration.roundToInt()) { 1 -> 2.0; 2 -> 4.0; else -> 1.0 }))
            }
        }
        Row(Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!c.flying) {
                Chip("TOP", false, "relief.view.top") { c.setOrbit(Orbit.TOP.copy(exaggeration = orbit.exaggeration)) }
                Chip("ANGLE", false, "relief.view.angle") { c.setOrbit(Orbit.OBLIQUE.copy(exaggeration = orbit.exaggeration)) }
                Chip("LOW", false, "relief.view.low") { c.setOrbit(Orbit.LOW.copy(exaggeration = orbit.exaggeration)) }
            }
            Chip("COLUMNS", c.columns, "relief.columns") { c.setColumns(!c.columns) }
            Chip("CINEMA", false, "relief.cinema") { c.onCinema() }
            if (c.canFly) Chip(if (c.flying) "END FLY" else "FLY ROUTE", c.flying, "relief.fly") { c.setFlying(!c.flying) }
        }
    }
    Row(Modifier.align(Alignment.TopEnd).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!c.flying) {
            Chip("−", false, "relief.out") { c.setOrbit(orbit.zoomed(1 / 1.25f)) }
            Chip("+", false, "relief.in") { c.setOrbit(orbit.zoomed(1.25f)) }
        }
        Chip("CLOSE 3D", true, "relief.close") { c.onClose() }
    }
    val sliderColors = SliderDefaults.colors(thumbColor = Ink.sel, activeTrackColor = Ink.sel, inactiveTrackColor = Ink.line)
    if (c.flying) Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(c.pose?.let { p -> "${clock(p.ms, c.utcOffsetMs)} · ${c.shownCount ?: 0} receptions so far · recorded, replayed" } ?: "",
            color = Ink.text, fontSize = 13.sp, modifier = Modifier.testTag("relief.fly.readout"))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip(if (c.playing) "PAUSE" else if (c.flyT >= 1f) "AGAIN" else "PLAY", c.playing, "relief.fly.play") {
                if (!c.playing && c.flyT >= 1f) c.setFlyT(0f); c.setPlaying(!c.playing)
            }
            Slider(c.flyT, { c.setPlaying(false); c.setFlyT(it) }, valueRange = 0f..1f,
                modifier = Modifier.weight(1f).padding(start = 12.dp).testTag("relief.fly.slider"), colors = sliderColors)
        }
    } else Row(Modifier.align(Alignment.BottomStart).padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 360.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("TILT", color = Ink.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 12.dp))
        Slider(orbit.pitchDeg.toFloat(), { c.setOrbit(orbit.copy(pitchDeg = it.toDouble())) }, valueRange = 8f..85f, modifier = Modifier.weight(1f).testTag("relief.tilt"),
            colors = sliderColors)
    }
}

/** "14:05": the local clock time of a recorded moment. */
private fun clock(ms: Long, utcOffsetMs: (Long) -> Long): String {
    val local = ms + utcOffsetMs(ms)
    val m = (local / 60_000) % 1440
    val hh = (m / 60).toString().padStart(2, '0'); val mm = (m % 60).toString().padStart(2, '0')
    return "$hh:$mm"
}

@Composable
private fun Chip(text: String, on: Boolean, tag: String = "", onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 40.dp).clip8().border(1.dp, if (on) Ink.sel else Ink.text.copy(alpha = .8f), RoundedCornerShape(8.dp))
        .background(if (on) Ink.sel.copy(alpha = .14f) else Ink.bg.copy(alpha = .75f)).clickable(onClick = onClick)
        .then(if (tag.isNotEmpty()) Modifier.testTag(tag) else Modifier).padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center) {
        Text(text, color = Ink.text, fontSize = 14.sp, letterSpacing = 1.sp)
    }
}

private fun Modifier.clip8() = this.clip(RoundedCornerShape(8.dp))

@Composable
private fun Scene(scene: ReliefScene, grid: HeightGrid?, orbit: Orbit, selected: Long?, columns: Boolean, shown: List<Flythrough.Event>?,
                  pose: Flythrough.Pose?, setOrbit: (Orbit) -> Unit, select: (Long?) -> Unit) {
    val tm = rememberTextMeasurer()
    val cur = rememberUpdatedState(orbit)
    val frame = remember(scene) { LocalFrame(scene.centerLat, scene.centerLon) }
    // Projected dots for tap hit-testing, refreshed on every draw.
    val dots = remember { mutableStateOf<List<Pair<Long, Offset>>>(emptyList()) }
    Canvas(Modifier.fillMaxSize().testTag("relief.scene")
        .pointerInput(Unit) { detectTransformGestures { _, pan, zoom, _ -> setOrbit(cur.value.turned(pan.x, -pan.y).zoomed(zoom)) } }
        .pointerInput(scene) {
            detectTapGestures { p ->
                val hit = dots.value.minByOrNull { (_, o) -> hypot(o.x - p.x, o.y - p.y) }?.takeIf { (_, o) -> hypot(o.x - p.x, o.y - p.y) < 28.dp.toPx() }
                select(hit?.first)
            }
        }) {
        val g = grid ?: return@Canvas
        val w = this.size.width; val h = this.size.height
        val zMid = (g.min + g.max) / 2
        fun proj(lat: Double, lon: Double, lift: Double = 0.0): P2? {
            val x = frame.x(lon); val y = frame.y(lat)
            if (abs(x) > g.halfM || abs(y) > g.halfM) return null
            return orbit.project(x, y, g.at(x, y) + lift, g.halfM, zMid, w, h)
        }
        val mesh = Ground.mesh(g, orbit, w, h)
        val path = Path()
        for (q in 0 until mesh.size) {
            val p = mesh.positions; val o = q * 8
            path.reset(); path.moveTo(p[o], p[o + 1]); path.lineTo(p[o + 2], p[o + 3]); path.lineTo(p[o + 4], p[o + 5]); path.lineTo(p[o + 6], p[o + 7]); path.close()
            val c = rgb(mesh.colors[q])
            drawPath(path, c); drawPath(path, c, style = Stroke(0.8f))   // the stroke hides hairline seams between quads
        }
        val lift = (g.max - g.min).coerceAtLeast(30.0) * 0.012
        // Track: white dashes draped on the ground.
        val trackPts = scene.track.mapNotNull { (la, lo) -> proj(la, lo, lift)?.let { Offset(it.x, it.y) } }
        if (trackPts.size > 1) {
            val tp = Path().apply { moveTo(trackPts[0].x, trackPts[0].y); trackPts.drop(1).forEach { lineTo(it.x, it.y) } }
            drawPath(tp, Color.Black.copy(alpha = .55f), style = Stroke(5.dp.toPx()))
            drawPath(tp, Color.White, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f))))
        }
        // Measured squares as dots, far ones first.
        val placed = scene.cells.mapNotNull { c -> proj(c.lat, c.lon, lift)?.let { c to it } }.sortedByDescending { it.second.depth }
        dots.value = placed.map { (c, p) -> c.key to Offset(p.x, p.y) }
        val r = 5.5.dp.toPx()
        // Columns: each measured square as a bar whose height follows its median SNR (−20 dB short, +10 dB tall). Measured only.
        if (columns) for ((c, _) in placed) {
            val snr = c.medianSnr ?: continue
            val up = (g.max - g.min).coerceAtLeast(60.0) * 0.5 * ((snr + 20) / 30).coerceIn(0.05, 1.0) / orbit.exaggeration.coerceAtLeast(1.0)
            val a = proj(c.lat, c.lon, lift) ?: continue; val b = proj(c.lat, c.lon, lift + up) ?: continue
            drawLine(Color(0xFF0B1620), Offset(a.x, a.y), Offset(b.x, b.y), 6.dp.toPx())
            drawLine(rgb(snrBand(snr)), Offset(a.x, a.y), Offset(b.x, b.y), 3.5.dp.toPx())
        }
        if (shown == null) for ((c, p) in placed) {
            val o = Offset(p.x, p.y)
            if (c.key == selected) { drawCircle(Ink.sel.copy(alpha = .25f), r * 3, o); drawCircle(Color.White, r * 1.35f, o) }
            else { drawCircle(Color(0xFF0B1620), r + 1.6f, o); drawCircle(rgb(snrBand(c.medianSnr)), r, o) }
        }
        // Saved nodes: a stem and a boxed label.
        for (n in scene.nodes) {
            val p = proj(n.lat, n.lon, lift) ?: continue
            val top = Offset(p.x, p.y - 70.dp.toPx())
            drawLine(Ink.sel.copy(alpha = if (n.heard) 1f else .5f), Offset(p.x, p.y), top, 1.5f)
            drawCircle(Ink.sel, 4.dp.toPx(), Offset(p.x, p.y), style = Stroke(2f))
            label(tm, n.name.uppercase(), top, Ink.sel.copy(alpha = if (n.heard) 1f else .55f))
        }
        selected?.let { k -> placed.firstOrNull { it.first.key == k }?.let { (c, p) ->
            label(tm, c.medianSnr?.let { "${fmt1(it)} dB" } ?: "NO SNR", Offset(p.x, p.y - 64.dp.toPx()), Color.White)
            drawLine(Color.White, Offset(p.x, p.y - 64.dp.toPx()), Offset(p.x, p.y - 8.dp.toPx()), 1.5f)
        } }
        // Flythrough: receptions appear where they were recorded as the replay reaches them; the newest few get a ring.
        if (shown != null) {
            val newest = shown.takeLast(6).toSet()
            for (e in shown) {
                val p = orbit.project(e.x, e.y, g.at(e.x, e.y) + lift, g.halfM, zMid, w, h) ?: continue
                val o = Offset(p.x, p.y)
                drawCircle(Color(0xFF0B1620), r + 1.6f, o); drawCircle(rgb(snrBand(e.snr)), r, o)
                if (e in newest) drawCircle(Color.White, r * 2.2f, o, style = Stroke(2f))
            }
        }
        pose?.let { p ->
            orbit.project(p.x, p.y, g.at(p.x, p.y) + lift, g.halfM, zMid, w, h)?.let { q ->
                val o = Offset(q.x, q.y)
                drawCircle(Ink.sel.copy(alpha = .3f), 16.dp.toPx(), o); drawCircle(Color.White, 6.dp.toPx(), o); drawCircle(Ink.sel, 4.dp.toPx(), o)
            }
        }
        // North arrow: where north points from this camera.
        val c0 = orbit.project(0.0, 0.0, zMid, g.halfM, zMid, w, h); val c1 = orbit.project(0.0, g.halfM * .2, zMid, g.halfM, zMid, w, h)
        if (c0 != null && c1 != null) {
            val dx = c1.x - c0.x; val dy = c1.y - c0.y; val len = hypot(dx, dy).coerceAtLeast(1f)
            val o = Offset(w - 36.dp.toPx(), 86.dp.toPx()); val tip = o + Offset(dx / len, dy / len) * 16.dp.toPx()
            drawLine(Ink.text, o, tip, 2.5f); drawCircle(Ink.text, 3f, tip)
            drawText(tm, "N", o + Offset(-22.dp.toPx(), -8.dp.toPx()), TextStyle(color = Ink.text, fontSize = 15.sp, fontWeight = FontWeight.Bold))
        }
    }
}

private fun DrawScope.label(tm: TextMeasurer, text: String, bottomCentre: Offset, color: Color) {
    val l = tm.measure(text, TextStyle(color = Ink.text, fontSize = 13.sp, letterSpacing = 1.sp))
    val pad = 8.dp.toPx()
    val tl = Offset(bottomCentre.x - l.size.width / 2f - pad, bottomCentre.y - l.size.height - pad * 1.6f)
    val sz = Size(l.size.width + pad * 2, l.size.height + pad * 1.6f)
    drawRoundRect(Color(0xF00B1620), tl, sz, CornerRadius(6.dp.toPx()))
    drawRoundRect(color, tl, sz, CornerRadius(6.dp.toPx()), style = Stroke(1.5f))
    drawText(l, topLeft = tl + Offset(pad, pad * .8f))
}

@Composable
private fun Inspector(scene: ReliefScene, grid: HeightGrid?, selected: Long?, note: String) {
    val c = scene.cells.firstOrNull { it.key == selected }
    Column(Modifier.testTag("relief.inspector"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("LOCAL RF  /  MEASURED SQUARES", color = Ink.review, fontSize = 12.sp, letterSpacing = 1.sp)
        if (c == null) {
            Text(if (scene.cells.isEmpty()) "No measured squares here yet" else "Tap a square", color = Ink.text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("relief.title"))
            Text(if (scene.cells.isEmpty()) "Squares appear as your radio hears other radios while you move. The terrain and saved nodes still show."
                else "Each dot is one measured square. Its colour is the median SNR of the receptions heard there.", color = Ink.dim, fontSize = 14.sp)
        } else {
            Text(c.medianSnr?.let { "${fmt1(it)} dB" } ?: "No SNR", color = rgb(snrBand(c.medianSnr)), fontSize = 40.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("relief.value"))
            Text("Median SNR in this square", color = Ink.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text("${c.receptions} receptions, ${c.samples} with an SNR value. Squares with no dot were not sampled: that is no data, not no signal.",
                color = Ink.dim, fontSize = 14.sp)
        }
        if (note.isNotEmpty()) Text(note, color = Ink.review, fontSize = 13.sp, modifier = Modifier.testTag("relief.note"))
        if (grid != null && grid.known > 0) Text("Ground ${grid.min.roundToInt()} to ${grid.max.roundToInt()} m. Heights drawn exaggerated; drag to turn, pinch or +/− to zoom.",
            color = Ink.dim, fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Key(0x71F3CD, "≥ 0 dB"); Key(0x72BDFF, "−6 to < 0"); Key(0xFFBC70, "< −6 dB")
        }
    }
}

@Composable
private fun Key(c: Int, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(10.dp).background(rgb(c), RoundedCornerShape(2.dp)))
    Text(" $text", color = Ink.dim, fontSize = 12.sp)
}

private fun fmt1(v: Double): String = ((v * 10).roundToInt() / 10.0).let { if (it > 0) "+$it" else it.toString().replace("-", "−") }
