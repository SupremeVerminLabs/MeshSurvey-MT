package meshsurvey.ui.fieldviews

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.plan.LinkPlan
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.predict.TerrainTile
import meshsurvey.core.sky.Skyline
import meshsurvey.core.sky.SkylineCheck
import meshsurvey.core.sky.ViewGeometry
import meshsurvey.core.sky.norm180
import meshsurvey.ui.UiModel
import meshsurvey.ui.sky.ArCameraView
import meshsurvey.ui.sky.ArFrame
import meshsurvey.ui.sky.arCameraSupported
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * What Skyline Check looks at: one viewpoint (end A of a link), one target (end B's antenna), the terrain horizon toward it
 * from the exact link profile, and a fan of terrain horizons around it for the panorama (null while it is being read).
 */
class SkylineScene(
    val viewpoint: String, val target: String, val lat: Double, val lon: Double,
    val targetBearingDeg: Double, val targetDistM: Double, val eyeHeightM: Double,
    /** The far antenna's angle above the eye's horizontal; null while an end has no terrain. */
    val targetAngleDeg: Double?,
    val terrainAtTarget: SkylineCheck.Horizon?,
    /** Bearing to terrain horizon angle (null where terrain is missing); null while not read yet. */
    val panorama: List<Pair<Double, Double?>>? = null,
    /**
     * The far antenna's angle seen from a phone held at end A ([SkylineCheck.PHONE_EYE_M] above the ground), where the canopy is
     * traced. The canopy verdict and the camera use this one, so both angles come from the same eye; the terrain comparison keeps
     * [targetAngleDeg] from the mast top.
     */
    val targetFromPhoneDeg: Double? = targetAngleDeg,
) {
    fun withPanorama(p: List<Pair<Double, Double?>>) = SkylineScene(viewpoint, target, lat, lon, targetBearingDeg, targetDistM, eyeHeightM,
        targetAngleDeg, terrainAtTarget, p, targetFromPhoneDeg)

    companion object {
        fun from(r: LinkPlan.Result): SkylineScene = SkylineScene(r.request.a.label, r.request.b.label, r.request.a.lat, r.request.a.lon,
            r.bearingDeg, r.distanceM, r.request.heightAM,
            SkylineCheck.targetAngle(r.profile, r.distanceM, r.request.heightAM, r.request.heightBM, r.request.k),
            SkylineCheck.horizon(r.profile, r.distanceM, r.request.heightAM, r.request.k),
            targetFromPhoneDeg = SkylineCheck.targetAngle(r.profile, r.distanceM, SkylineCheck.PHONE_EYE_M, r.request.heightBM, r.request.k))
    }
}

/** Skyline Check from a Plan a link result: reads the panorama's terrain, keeps the trace with the viewpoint. */
@Composable
fun SkylineCheckDialog(model: UiModel, result: LinkPlan.Result, onClose: () -> Unit) {
    val store = model.station.store
    var scene by remember(result) { mutableStateOf(SkylineScene.from(result)) }
    LaunchedEffect(result) {
        val terrain = model.platform.terrain ?: return@LaunchedEffect
        val s = scene
        val tiles = ArrayList<TerrainTile>()
        for (t in Terrain.tilesFor(s.lat, s.lon, s.targetDistM)) terrain.load(t.first, t.second)?.let { tiles += it }
        val set = TerrainSet(tiles)
        val step = max(30.0, s.targetDistM / 1500)
        val pano = withContext(Dispatchers.Default) {
            SkylineCheck.fan(s.targetBearingDeg).map { b ->
                b to SkylineCheck.horizonAlong({ la, lo -> set.known(la, lo) }, s.lat, s.lon, s.eyeHeightM, b, s.targetDistM, step, result.request.k)?.angleDeg
            }
        }
        scene = s.withPanorama(pano)
    }
    var saved by remember { mutableStateOf(Skyline.decode(store.getMeta(Skyline.META_KEY))) }
    val here = Skyline.nearest(saved, scene.lat, scene.lon)
    var trace by remember(here?.savedMs) { mutableStateOf(here) }
    val undo = remember { mutableStateListOf<Skyline?>() }
    var uncertainty by remember { mutableDoubleStateOf(0.3) }
    var msg by remember { mutableStateOf<String?>(null) }
    val fix by model.engine.fix.collectAsState()
    val atViewpoint = fix?.let { Skyline(scene.lat, scene.lon, 0).validAt(it.lat, it.lon) } == true
    fun change(t: Skyline?) { undo.add(trace); if (undo.size > 50) undo.removeAt(0); trace = t; msg = null }
    val cam: (@Composable (overlay: @Composable BoxScope.(ArFrame?) -> Unit) -> Unit)? =
        if (arCameraSupported && atViewpoint) ({ overlay -> ArCameraView(fix, Modifier.fillMaxWidth()) { f -> overlay(f) } }) else null
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = FvInk.bg) {
            SkylineCheckContent(scene, trace, uncertainty, { uncertainty = it },
                onMark = { az, el -> change((trace ?: Skyline(scene.lat, scene.lon, 0, label = "")).with(az, el)) },
                onClear = { az -> trace?.let { change(it.without(az)) } },
                onReset = { change(null) },
                onUndo = if (undo.isNotEmpty()) ({ trace = undo.removeAt(undo.size - 1) }) else null,
                onNote = { n -> trace?.let { trace = it.copy(label = n) } },
                onSave = if (trace != null && trace != here) ({
                    val t = trace!!.copy(savedMs = model.station.clock.wallMs())
                    saved = saved.filterNot { it.validAt(t.lat, t.lon) } + t
                    store.setMeta(Skyline.META_KEY, Skyline.encode(saved)); trace = t; undo.clear()
                    msg = "Trace saved with viewpoint ${scene.viewpoint}. Solar Window uses the same trace for this spot."
                }) else null,
                message = msg,
                cameraNote = when {
                    !arCameraSupported -> "Camera tracing runs on Android. Here you can adjust the trace on the panorama."
                    !atViewpoint -> "Stand within ${Skyline.MAX_MOVE_M.roundToInt()} m of ${scene.viewpoint} to trace with the camera; you can trace on the panorama from anywhere."
                    else -> null
                },
                camera = cam,
                onClose = onClose, modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing))
        }
    }
}

/** The screen itself (tests pass their own scene and trace). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SkylineCheckContent(
    scene: SkylineScene, trace: Skyline?, uncertaintyDeg: Double, onUncertainty: (Double) -> Unit,
    onMark: (Double, Double) -> Unit, onClear: (Double) -> Unit, onReset: () -> Unit, onUndo: (() -> Unit)?, onNote: (String) -> Unit,
    onSave: (() -> Unit)?, message: String?, cameraNote: String?,
    camera: (@Composable (overlay: @Composable BoxScope.(ArFrame?) -> Unit) -> Unit)?,
    onClose: (() -> Unit)?, modifier: Modifier = Modifier,
) {
    val canopyAtTarget = trace?.elevationAt(scene.targetBearingDeg)
    var showCanopy by remember { mutableStateOf(canopyAtTarget != null) }
    var editing by remember { mutableStateOf(false) }
    var cameraOn by remember { mutableStateOf(false) }
    val terrainGap = SkylineCheck.gap(scene.targetAngleDeg, scene.terrainAtTarget?.angleDeg, uncertaintyDeg)
    // The canopy was traced with the phone at eye height, so it is compared with the target seen from there, not from the mast top.
    val canopyGap = SkylineCheck.gap(scene.targetFromPhoneDeg, canopyAtTarget, uncertaintyDeg)
    val useCanopy = showCanopy
    val g = if (useCanopy) canopyGap else terrainGap
    val bearing = "${scene.targetBearingDeg.roundToInt().toString().padStart(3, '0')}° T"

    Column(modifier.background(FvInk.bg).verticalScroll(rememberScrollState()).padding(12.dp).testTag("sk"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FvHeader("Camera · Line of sight", "Skyline Check", "sk", onClose)
        Text("From ${scene.viewpoint} toward ${scene.target}: $bearing, ${LinkPlan.distText(scene.targetDistM)}. The terrain horizon is " +
            "the bare-earth model; a traced skyline adds the trees or buildings the model misses. Optical only, apart from the radio clearance.",
            color = FvInk.dim, fontSize = 13.sp)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 840.dp
            val view: @Composable (Modifier) -> Unit = { m ->
                Column(m, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (cameraOn && camera != null) camera { f -> CameraOverlay(f, scene, trace, editing, onMark) }
                    else Panorama(scene, trace, useCanopy, editing, onMark, onClear, Modifier.fillMaxWidth().aspectRatio(1.65f))
                }
            }
            val panel: @Composable (Modifier) -> Unit = { m ->
                Column(m, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val (label, body) = when (g.status) {
                        SkylineCheck.Status.UNKNOWN -> (if (useCanopy) "Canopy" else "Terrain") + " comparison unavailable" to
                            (if ((if (useCanopy) scene.targetFromPhoneDeg else scene.targetAngleDeg) == null || (!useCanopy && scene.terrainAtTarget == null)) "Part of the profile has no terrain on this device, so " +
                                "the modelled skyline isn't drawn as clear. Get the missing tiles, then check again." else "Trace the tree line at $bearing first.")
                        SkylineCheck.Status.UNRESOLVED -> "Unresolved: closer than the alignment" to
                            "The gap is smaller than the ±${fmtUnc(uncertaintyDeg)} you set for how well the view lined up. Line up on a known landmark and trace again."
                        SkylineCheck.Status.ABOVE -> (if (useCanopy) "Target above traced canopy" else "Target above modeled skyline") to
                            (if (useCanopy) "The far antenna clears your traced tree line at $bearing." else "The terrain profile clears the target direction. " +
                                "Foreground trees aren't in this model: trace them to check.")
                        SkylineCheck.Status.BELOW -> (if (useCanopy) "Target below traced canopy" else "Target below modeled skyline") to
                            (if (useCanopy) "Your traced obstruction overlaps the target. Save the trace with this viewpoint for a later check."
                            else "The terrain itself blocks the view of the far antenna from here.")
                    }
                    FvReadout("Optical model", g.deg?.let { SkylineCheck.degText(it, uncertaintyDeg) } ?: "—", label, body, "sk.readout",
                        when (g.status) { SkylineCheck.Status.ABOVE -> FvInk.sel; SkylineCheck.Status.BELOW -> FvInk.review; else -> FvInk.dim })
                    FvOption("Terrain trace" + (scene.terrainAtTarget?.let { " · ${SkylineCheck.degText(it.angleDeg, uncertaintyDeg)}" } ?: ""), !useCanopy, "sk.opt.terrain") { showCanopy = false }
                    FvOption("Tree line noted" + (canopyAtTarget?.let { " · ${SkylineCheck.degText(it, uncertaintyDeg)}" } ?: " · not traced"), useCanopy, "sk.opt.canopy") { showCanopy = true }
                    Text("Target ${scene.targetAngleDeg?.let { SkylineCheck.degText(it, uncertaintyDeg) } ?: "unknown"} above your horizontal" +
                        (scene.terrainAtTarget?.let { ", terrain horizon ${LinkPlan.distText(it.atM)} away" } ?: "") + ".",
                        color = FvInk.dim, fontSize = 12.sp, modifier = Modifier.testTag("sk.facts"))
                    if (useCanopy) Text("The tree line is judged from where you stood to trace it (phone about ${fmtEye(SkylineCheck.PHONE_EYE_M)} up): " +
                        "the target is ${scene.targetFromPhoneDeg?.let { SkylineCheck.degText(it, uncertaintyDeg) } ?: "unknown"} from there. " +
                        "A ${fmtEye(scene.eyeHeightM)} mast sees nearby trees lower, so it may clear what blocks the view from the ground.",
                        color = FvInk.dim, fontSize = 12.sp, modifier = Modifier.testTag("sk.eye"))
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { view(Modifier.weight(1.7f)); panel(Modifier.weight(1f)) }
            else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { view(Modifier.fillMaxWidth()); panel(Modifier.fillMaxWidth()) }
        }
        FvLegend(listOf(Triple(FvInk.text, Swatch.FILL, "Target elevation"), Triple(FvInk.sel, Swatch.DASH, "Terrain horizon"),
            Triple(FvInk.review, Swatch.LINE, "Manual canopy trace")), "sk.legend")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FvPill(if (editing) "STOP TRACING" else "TRACE THE SKYLINE", editing, "sk.trace") { editing = !editing }
            if (camera != null) FvPill(if (cameraOn) "PANORAMA" else "CAMERA", cameraOn, "sk.camera") { cameraOn = !cameraOn }
            if (onUndo != null) FvPill("UNDO", false, "sk.undo", onUndo)
            if (trace != null) FvPill("DELETE TRACE", false, "sk.reset", onReset)
            if (onSave != null) FvPill("SAVE WITH VIEWPOINT", false, "sk.save", onSave)
        }
        if (editing) Text(if (cameraOn) "Tap or drag along the top of the trees or buildings in the camera view." else
            "Tap or drag on the panorama to set the top of the trees or buildings at each direction. Long-press a direction to clear it.",
            color = FvInk.dim, fontSize = 12.sp)
        cameraNote?.let { Text(it, color = FvInk.dim, fontSize = 12.sp, modifier = Modifier.testTag("sk.cameranote")) }
        message?.let { Text(it, color = FvInk.sel, fontSize = 13.sp) }
        if (trace != null) OutlinedTextField(trace.label, onNote, label = { Text("Obstruction note for this viewpoint") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("sk.note"),
            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = FvInk.text, unfocusedTextColor = FvInk.text,
                focusedBorderColor = FvInk.sel, unfocusedBorderColor = FvInk.line, focusedLabelColor = FvInk.sel, unfocusedLabelColor = FvInk.dim))
        Text("ALIGNMENT · HOW WELL THE VIEW LINED UP WITH A KNOWN LANDMARK", color = FvInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0.2, 0.3, 0.5, 1.0, 2.0).forEach { u -> FvPill("±${fmtUnc(u)}", uncertaintyDeg == u, "sk.unc.$u") { onUncertainty(u) } }
        }
        Text("Gaps smaller than the alignment read as unresolved, and decimals only show below ±1°. Deleting the trace brings back the terrain-only answer.",
            color = FvInk.dim, fontSize = 12.sp)
    }
}

private fun fmtUnc(u: Double) = if (u >= 1.0) "${u.roundToInt()}°" else "$u°"
private fun fmtEye(m: Double) = if (m == m.roundToInt().toDouble()) "${m.roundToInt()} m" else "${(m * 10).roundToInt() / 10.0} m"

/** Bearing across (target ± 30°), elevation up, both scaled to the scene. */
@Composable
private fun Panorama(scene: SkylineScene, trace: Skyline?, useCanopy: Boolean, editing: Boolean, onMark: (Double, Double) -> Unit,
                     onClear: (Double) -> Unit, modifier: Modifier) {
    val tm = rememberTextMeasurer()
    val half = 30.0
    val vals = buildList {
        (if (useCanopy) scene.targetFromPhoneDeg else scene.targetAngleDeg)?.let { add(it) }; scene.terrainAtTarget?.let { add(it.angleDeg) }
        scene.panorama?.forEach { (_, a) -> a?.let { add(it) } }
        trace?.bins?.forEach { (b, el) -> if (abs(norm180(Skyline.binCentre(b) - scene.targetBearingDeg)) <= half) add(el) }
    }
    val lo0 = (vals.minOrNull() ?: -1.0) - 1.5; val hi0 = (vals.maxOrNull() ?: 2.0) + 1.5
    val span = max(4.0, hi0 - lo0); val mid = (lo0 + hi0) / 2
    val lo = mid - span / 2; val hi = mid + span / 2
    val mark by rememberUpdatedState(onMark); val clear by rememberUpdatedState(onClear)
    Canvas(modifier.clip(RoundedCornerShape(10.dp)).testTag("sk.pano")
        .semantics { contentDescription = "Panorama toward the target: bearing across, angle up; terrain horizon, traced skyline and the target." }
        .pointerInput(editing, lo, hi) {
            if (editing) detectTapGestures(onLongPress = { o -> clear(scene.targetBearingDeg + (o.x / size.width - .5) * 2 * half) }) { o ->
                val tape = 44.dp.toPx()
                mark(scene.targetBearingDeg + (o.x / size.width - .5) * 2 * half, hi - (o.y - tape) / (size.height - tape) * (hi - lo))
            }
        }
        .pointerInput(editing, lo, hi) {
            if (editing) detectDragGestures { ch, _ ->
                val tape = 44.dp.toPx()
                mark(scene.targetBearingDeg + (ch.position.x / size.width - .5) * 2 * half, hi - (ch.position.y - tape) / (size.height - tape) * (hi - lo))
            }
        }) {
        val tape = 44.dp.toPx()
        fun x(b: Double) = ((norm180(b - scene.targetBearingDeg) / (2 * half) + .5) * size.width).toFloat()
        fun y(a: Double) = (tape + (hi - a) / (hi - lo) * (size.height - tape)).toFloat()
        drawRect(Brush.verticalGradient(listOf(Color(0xFF1B3A55), Color(0xFF0E1D29))), Offset.Zero, size)
        // Terrain horizon across the fan, filled below; gaps where terrain is missing.
        val pano = scene.panorama
        if (pano != null) {
            var prev: Pair<Double, Double>? = null
            val fill = Path(); var open = false
            for ((b, a) in pano) {
                if (a == null) { if (open) { fill.lineTo(x(prev!!.first), size.height); fill.close(); open = false }; prev = null; continue }
                if (!open) { fill.moveTo(x(b), size.height); fill.lineTo(x(b), y(a)); open = true } else fill.lineTo(x(b), y(a))
                prev?.let { p -> drawLine(FvInk.sel, Offset(x(p.first), y(p.second)), Offset(x(b), y(a)), 2.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx()))) }
                prev = b to a
            }
            if (open && prev != null) { fill.lineTo(x(prev.first), size.height); fill.close() }
            drawPath(fill, FvInk.terrain.copy(alpha = .55f))
            if (pano.any { it.second == null }) fvTag(tm, "NO TERRAIN IN PART OF THIS VIEW", Offset(size.width / 2, size.height - 20.dp.toPx()), FvInk.review)
        } else drawText(tm.measure("Reading terrain for the panorama…", TextStyle(color = FvInk.dim, fontSize = 12.sp)), topLeft = Offset(12.dp.toPx(), size.height - 26.dp.toPx()))
        // The traced canopy.
        trace?.let { t -> drawTrace(t, scene.targetBearingDeg, half, ::x, ::y) }
        // Bearing tape.
        drawRect(Color(0xCC0E1D29), Offset.Zero, Size(size.width, tape))
        val first = ((scene.targetBearingDeg - half) / 5).toInt() * 5 - 5
        var d = first
        while (d <= scene.targetBearingDeg + half + 5) {
            val px = x(d.toDouble())
            if (px in 0f..size.width) {
                val big = d % 15 == 0
                drawLine(FvInk.text.copy(alpha = if (big) .9f else .45f), Offset(px, tape), Offset(px, tape - if (big) 12.dp.toPx() else 6.dp.toPx()), 1.5f)
                if (big) {
                    val l = tm.measure("${(((d % 360) + 360) % 360).toString().padStart(3, '0')}°", TextStyle(color = FvInk.text, fontSize = 11.sp))
                    drawText(l, topLeft = Offset(px - l.size.width / 2f, 4.dp.toPx()))
                }
            }
            d += 1
        }
        // Target, its line down to the horizon, and the bracket to the selected obstacle.
        val tx = x(scene.targetBearingDeg)
        drawPath(Path().apply { moveTo(tx, tape + 8.dp.toPx()); lineTo(tx - 6.dp.toPx(), tape); lineTo(tx + 6.dp.toPx(), tape); close() }, FvInk.sel)
        drawLine(FvInk.text.copy(alpha = .6f), Offset(tx, tape), Offset(tx, size.height), 1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)))
        // The canopy comparison sees the target from the phone's height, the terrain one from the mast top.
        (if (useCanopy) scene.targetFromPhoneDeg else scene.targetAngleDeg)?.let { ta ->
            val ty = y(ta)
            val obst = if (useCanopy) trace?.elevationAt(scene.targetBearingDeg) else scene.terrainAtTarget?.angleDeg
            obst?.let { o ->
                val c = if (ta > o) FvInk.sel else FvInk.review
                drawLine(c, Offset(tx + 16.dp.toPx(), ty), Offset(tx + 16.dp.toPx(), y(o)), 3.dp.toPx())
                drawLine(c, Offset(tx + 10.dp.toPx(), y(o)), Offset(tx + 22.dp.toPx(), y(o)), 2.dp.toPx())
                fvTag(tm, (if (useCanopy) "CANOPY " else "TERRAIN ") + fvSigned(o) + "°", Offset(tx - 110.dp.toPx(), y(o) + 40.dp.toPx()), c)
            }
            drawLine(FvInk.text, Offset(tx - 50.dp.toPx(), ty), Offset(tx + 50.dp.toPx(), ty), 1.5f)
            drawCircle(FvInk.bg, 7.dp.toPx(), Offset(tx, ty)); drawCircle(FvInk.text, 7.dp.toPx(), Offset(tx, ty), style = Stroke(2.dp.toPx()))
            fvTag(tm, "${scene.targetBearingDeg.roundToInt().toString().padStart(3, '0')}° T / ${fvSigned(ta)}°", Offset(tx, ty - 34.dp.toPx()), FvInk.text)
        }
    }
}

private fun DrawScope.drawTrace(t: Skyline, centre: Double, half: Double, x: (Double) -> Float, y: (Double) -> Float) {
    val pts = t.bins.keys.filter { abs(norm180(Skyline.binCentre(it) - centre)) <= half + Skyline.BIN_DEG }
        .sortedBy { norm180(Skyline.binCentre(it) - centre) }
    for (i in 0 until pts.size - 1) {
        val a = pts[i]; val b = pts[i + 1]
        if ((b - a + 180) % 180 != 1) continue
        drawLine(FvInk.review, Offset(x(Skyline.binCentre(a)), y(t.bins.getValue(a))), Offset(x(Skyline.binCentre(b)), y(t.bins.getValue(b))), 3.dp.toPx())
    }
    pts.forEach { drawCircle(FvInk.review, 3.5.dp.toPx(), Offset(x(Skyline.binCentre(it)), y(t.bins.getValue(it)))) }
}

/** The live camera with the terrain horizon, the target and the trace projected from the phone's pose; tap or drag to trace. */
@Composable
private fun BoxScope.CameraOverlay(f: ArFrame?, scene: SkylineScene, trace: Skyline?, editing: Boolean, onMark: (Double, Double) -> Unit) {
    val now by rememberUpdatedState(f); val mark by rememberUpdatedState(onMark)
    val tm = rememberTextMeasurer()
    fun dir(o: Offset, w: Float, h: Float): Pair<Double, Double>? {
        val fr = now?.takeIf { it.usable && it.headingSettled } ?: return null
        return ViewGeometry.direction(fr.trueBearingDeg!!, fr.elevationDeg!!, fr.rollDeg!!, fr.hFovDeg, fr.vFovDeg, o.x / w * 2.0 - 1.0, 1.0 - o.y / h * 2.0)
    }
    Canvas(Modifier.fillMaxSize()
        .pointerInput(editing) { if (editing) detectTapGestures { o -> dir(o, size.width.toFloat(), size.height.toFloat())?.let { (b, e) -> mark(b, e) } } }
        .pointerInput(editing) { if (editing) detectDragGestures { ch, _ -> dir(ch.position, size.width.toFloat(), size.height.toFloat())?.let { (b, e) -> mark(b, e) } } }) {
        val fr = f ?: return@Canvas
        if (!fr.usable) return@Canvas
        fun px(b: Double, a: Double): Offset? = ViewGeometry.project(fr.trueBearingDeg!!, fr.elevationDeg!!, fr.rollDeg!!, fr.hFovDeg, fr.vFovDeg, b, a)
            ?.takeIf { abs(it.first) < 2 && abs(it.second) < 2 }?.let { Offset(((it.first + 1) / 2 * size.width).toFloat(), ((1 - it.second) / 2 * size.height).toFloat()) }
        scene.panorama?.let { pano ->
            for (i in 0 until pano.size - 1) {
                val a = pano[i]; val b = pano[i + 1]
                val p = a.second?.let { px(a.first, it) }; val q = b.second?.let { px(b.first, it) }
                if (p != null && q != null) drawLine(FvInk.sel, p, q, 3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx())))
            }
        }
        trace?.let { t ->
            val keys = t.bins.keys.sorted()
            for (i in 0 until keys.size - 1) if (keys[i + 1] - keys[i] == 1) {
                val p = px(Skyline.binCentre(keys[i]), t.bins.getValue(keys[i])); val q = px(Skyline.binCentre(keys[i + 1]), t.bins.getValue(keys[i + 1]))
                if (p != null && q != null) drawLine(FvInk.review, p, q, 4.dp.toPx())
            }
        }
        // The camera is the phone at eye height, so the target is drawn where it appears from there.
        val ta = scene.targetFromPhoneDeg
        val tp = if (ta != null) px(scene.targetBearingDeg, ta) else null
        if (tp != null) {
            drawCircle(FvInk.text, 9.dp.toPx(), tp, style = Stroke(3.dp.toPx()))
            fvTag(tm, "${scene.target.uppercase()} · ${fvSigned(ta!!)}°", tp + Offset(0f, -30.dp.toPx()), FvInk.text)
        } else {
            val turn = norm180(scene.targetBearingDeg - fr.trueBearingDeg!!)
            fvTag(tm, "${scene.target} is ${abs(turn).roundToInt()}° ${if (turn > 0) "right" else "left"}", Offset(size.width / 2, 40.dp.toPx()), FvInk.text)
        }
        if (!fr.headingSettled) fvTag(tm, "COMPASS NOT SETTLED · TRACING PAUSED", Offset(size.width / 2, size.height - 30.dp.toPx()), FvInk.review)
        drawLine(Color.White, Offset(size.width / 2 - 14f, size.height / 2), Offset(size.width / 2 + 14f, size.height / 2), 2f)
        drawLine(Color.White, Offset(size.width / 2, size.height / 2 - 14f), Offset(size.width / 2, size.height / 2 + 14f), 2f)
    }
}

