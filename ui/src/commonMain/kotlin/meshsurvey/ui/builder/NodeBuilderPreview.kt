@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package meshsurvey.ui.builder

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.hardware.Glb
import meshsurvey.core.hardware.GlbModel
import meshsurvey.core.hardware.PartCamera
import meshsurvey.core.hardware.PartCheck
import meshsurvey.core.hardware.PartPreview
import meshsurvey.core.hardware.PartReport
import meshsurvey.core.hardware.PartScene
import meshsurvey.core.hardware.PartSidecar
import meshsurvey.core.hardware.SoftRender
import meshsurvey.ui.Pal
import meshsurvey.ui.PickedFile
import meshsurvey.ui.network.imageFromArgb
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A part read from disk: its model, its sidecar if one came with it, the checks, and the slot A placement. */
class LoadedPart(val fileName: String, val model: GlbModel, val sidecar: PartSidecar?, val report: PartReport, val mount: PartCheck.Mount?,
                 val notes: List<String>) {
    val alone: PartScene = PartPreview.alone(model, sidecar)
    val onSlot: PartScene? = if (sidecar != null && mount != null) PartPreview.onSlot(model, sidecar, mount) else null

    companion object {
        /** Reads the .glb (and .json, when picked with it). Throws with a plain message when the files can't be used. */
        fun from(files: List<PickedFile>): LoadedPart {
            val glb = files.firstOrNull { it.name.endsWith(".glb", ignoreCase = true) }
                ?: throw IllegalArgumentException("Pick the part's .glb file, with its .json if it has one.")
            val json = files.firstOrNull { it.name.endsWith(".json", ignoreCase = true) }
            val model = Glb.read(glb.read())
            val side = json?.let { PartSidecar.parse(it.read().decodeToString()) }
            val notes = buildList {
                if (side == null) add("No .json picked: sizes are shown as loaded, with nothing to check them against, and no slot placement.")
                val stem = glb.name.substringBeforeLast('.')
                if (side != null && !stem.equals(side.sku, ignoreCase = true)) add("The .json is for ${side.sku} but the model file is ${glb.name}.")
            }
            val mount = side?.let { PartCheck.mount(model, it, "A") }
            return LoadedPart(glb.name, model, side, PartCheck.report(model, side), mount, notes)
        }
    }
}

private class Frame(val image: ImageBitmap, val gizmo: FloatArray?, val scale: Float)

/**
 * Settings > Node builder preview (pre-alpha). Loads one part's .glb and .json from this device, shows it alone or on
 * RAK19007 slot A over a placeholder board, turns with a drag, and lists sizes and importer warnings. Reads files only:
 * nothing here talks to a radio, and no part files ship with the app.
 */
@Composable
fun NodeBuilderPreviewPage(pickFiles: ((List<PickedFile>) -> Unit) -> Unit, phone: Boolean, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var part by remember { mutableStateOf<LoadedPart?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var slotView by remember { mutableStateOf(false) }
    var az by remember { mutableStateOf(35.0) }
    var el by remember { mutableStateOf(30.0) }
    var dragging by remember { mutableStateOf(false) }

    fun open() = pickFiles { files ->
        if (files.isEmpty()) return@pickFiles
        busy = true; message = null
        scope.launch {
            withContext(Dispatchers.Default) { runCatching { LoadedPart.from(files) } }
                .onSuccess { part = it; slotView = false; az = 35.0; el = 30.0 }
                .onFailure { message = "Couldn't load it: ${it.message ?: it}" }
            busy = false
        }
    }

    Surface(Modifier.fillMaxSize().testTag("nodeBuilderPreview"), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = if (phone) 12.dp else 20.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Node builder preview", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Pre-alpha · reads part files from this device only", fontSize = 12.sp, color = Pal.muted)
                }
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(vertical = 6.dp)) {
                Button(onClick = { open() }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (busy) "Loading…" else if (part == null) "Open part files" else "Open another")
                }
                val p = part
                if (p != null) {
                    FilterChip(selected = !slotView, onClick = { slotView = false }, label = { Text("Alone") })
                    FilterChip(selected = slotView, onClick = { slotView = true }, enabled = p.onSlot != null,
                        label = { Text("On RAK19007 slot A") })
                }
            }
            val p = part
            if (p == null) {
                Text("Pick a part's .glb file and its .json together. The model is read at 1 unit = 1 metre and checked against " +
                    "the sizes in the .json.", fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                message?.let { Text(it, color = Pal.bad, fontSize = 13.sp) }
                return@Column
            }
            val scene = if (slotView) p.onSlot ?: p.alone else p.alone
            PartViewport(scene, az, el, dragging, gizmoMm = if (slotView) 10.0 else 6.0,
                onDrag = { dx, dy -> az -= dx * 0.4; el = (el + dy * 0.4).coerceIn(-89.0, 89.0) },
                onDragging = { dragging = it },
                modifier = Modifier.fillMaxWidth().weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(Triple("Angle", 35.0, 30.0), Triple("Top", 0.0, 89.0), Triple("Front", 0.0, 0.0), Triple("Under", 0.0, -89.0))
                    .forEach { (label, a, e) -> TextButton(onClick = { az = a; el = e }) { Text(label) } }
            }
            Column(Modifier.fillMaxWidth().heightIn(max = if (phone) 170.dp else 220.dp).verticalScroll(rememberScrollState())) {
                message?.let { Text(it, color = Pal.bad, fontSize = 12.sp) }
                Text(p.fileName, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                (p.notes + p.report.lines()).forEach { Text(it, fontSize = 12.sp) }
                if (slotView) p.mount?.let { m ->
                    Text("Slot A: turned ${m.yawDeg}° about +Y", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    m.notes.forEach { Text(it, fontSize = 12.sp, color = Pal.muted) }
                }
                Text("Axes: X red, Y green, Z blue. Drag the picture to turn it.", fontSize = 12.sp, color = Pal.muted)
            }
        }
    }
}

/** The software-rendered picture, redrawn off the main thread at the latest angle; rougher while a drag is under way. */
@Composable
private fun PartViewport(scene: PartScene, az: Double, el: Double, dragging: Boolean, gizmoMm: Double,
                         onDrag: (Float, Float) -> Unit, onDragging: (Boolean) -> Unit, modifier: Modifier) {
    val tm = rememberTextMeasurer()
    val density = LocalDensity.current
    val azNow by rememberUpdatedState(az); val elNow by rememberUpdatedState(el); val dragNow by rememberUpdatedState(dragging)
    val drag by rememberUpdatedState(onDrag); val draggingNow by rememberUpdatedState(onDragging)
    BoxWithConstraints(modifier) {
        val wPx = with(density) { maxWidth.toPx() }.roundToInt().coerceAtLeast(1)
        val hPx = with(density) { maxHeight.toPx() }.roundToInt().coerceAtLeast(1)
        // render at most 720 px on the long side, then scale up to the box
        val scale = max(1f, max(wPx, hPx) / 720f)
        val rw = (wPx / scale).roundToInt().coerceAtLeast(1); val rh = (hPx / scale).roundToInt().coerceAtLeast(1)
        // one zoom for every angle, so turning the part doesn't make it grow and shrink
        val fit = remember(scene, rw, rh) {
            val tries = listOf(0.0, 45.0, 90.0, 135.0, 180.0, 225.0, 270.0, 315.0).flatMap { a -> listOf(a to 30.0, a to 89.0) }
            val fits = tries.map { (a, e) -> SoftRender.fit(scene, a, e, rw, rh, 0.1) }
            fits.first().first to fits.minOf { it.second }
        }
        var frame by remember(scene) { mutableStateOf<Frame?>(null) }
        LaunchedEffect(scene, rw, rh, gizmoMm) {
            snapshotFlow { Triple(azNow, elNow, dragNow) }.conflate().collect { (a, e, d) ->
                val img = withContext(Dispatchers.Default) {
                    SoftRender.render(scene, PartCamera(fit.first, a, e, fit.second), rw, rh, if (d) 1 else 2, gizmoMm)
                }
                frame = Frame(imageFromArgb(img.width, img.height, img.argb), img.gizmo, scale)
            }
        }
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            detectDragGestures(onDragStart = { draggingNow(true) }, onDragEnd = { draggingNow(false) }, onDragCancel = { draggingNow(false) }) { ch, d ->
                ch.consume(); drag(d.x, d.y)
            }
        }) {
            val f = frame ?: return@Canvas
            drawImage(f.image, IntOffset.Zero, IntSize(f.image.width, f.image.height), IntOffset.Zero,
                IntSize((f.image.width * f.scale).roundToInt(), (f.image.height * f.scale).roundToInt()))
            f.gizmo?.let { g ->
                listOf(Triple("X", Color(0xFFC8140F), 0), Triple("Y", Color(0xFF0A8214), 1), Triple("Z", Color(0xFF0F32D2), 2)).forEach { (l, c, i) ->
                    val dx = g[2 + i * 2] - g[0]; val dy = g[3 + i * 2] - g[1]; val len = kotlin.math.hypot(dx, dy)
                    if (len > 3) {
                        val lay = tm.measure(l, TextStyle(fontSize = 14.sp, color = c, fontWeight = FontWeight.Bold))
                        val x = (g[2 + i * 2] + dx / len * 10) * f.scale - lay.size.width / 2f
                        val y = (g[3 + i * 2] + dy / len * 10) * f.scale - lay.size.height / 2f
                        drawText(lay, topLeft = Offset(min(max(x, 0f), size.width - lay.size.width), min(max(y, 0f), size.height - lay.size.height)))
                    }
                }
            }
        }
    }
}
