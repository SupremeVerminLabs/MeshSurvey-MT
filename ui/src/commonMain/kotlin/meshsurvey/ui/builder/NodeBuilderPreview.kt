@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package meshsurvey.ui.builder

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.horizontalScroll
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
import meshsurvey.core.hardware.Assembly
import meshsurvey.core.hardware.BuilderPart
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
import meshsurvey.ui.PlatformServices
import meshsurvey.core.store.SqlStore
import androidx.compose.material3.OutlinedButton
import meshsurvey.ui.network.imageFromArgb
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A part read from disk: its model, its sidecar if one came with it, the checks, and the slot A placement. */
class LoadedPart(val fileName: String, val model: GlbModel, val sidecar: PartSidecar?, val report: PartReport, val mount: PartCheck.Mount?,
                 val notes: List<String>) {
    val sku: String get() = sidecar?.sku ?: fileName.substringBeforeLast('.')
    val isBase: Boolean get() = sidecar?.isBase == true
    val builder: BuilderPart? get() = sidecar?.let { BuilderPart(model, it) }
    val alone: PartScene by lazy { PartPreview.alone(model, sidecar) }
    val onSlot: PartScene? by lazy { if (sidecar != null && mount != null) PartPreview.onSlot(model, sidecar, mount) else null }

    companion object {
        /**
         * Reads every .glb picked, each with the .json of the same name when there is one (a lone .json goes with a lone .glb).
         * Throws with a plain message when nothing can be used.
         */
        fun all(files: List<PickedFile>): List<LoadedPart> {
            val glbs = files.filter { it.name.endsWith(".glb", ignoreCase = true) }
            if (glbs.isEmpty()) throw IllegalArgumentException("Pick the parts' .glb files, each with its .json.")
            val jsons = files.filter { it.name.endsWith(".json", ignoreCase = true) }
            fun stem(f: PickedFile) = f.name.substringBeforeLast('.').lowercase()
            return glbs.map { glb ->
                val json = jsons.firstOrNull { stem(it) == stem(glb) } ?: jsons.singleOrNull()?.takeIf { glbs.size == 1 }
                one(glb, json)
            }
        }

        private fun one(glb: PickedFile, json: PickedFile?): LoadedPart {
            val model = Glb.read(glb.read())
            val side = json?.let { PartSidecar.parse(it.read().decodeToString()) }
            val notes = buildList {
                if (side == null) add("No .json picked for ${glb.name}: sizes are shown as loaded, with nothing to check them against, and no slot placement.")
                val stem = glb.name.substringBeforeLast('.')
                if (side != null && !stem.equals(side.sku, ignoreCase = true)) add("The .json is for ${side.sku} but the model file is ${glb.name}.")
            }
            val mount = side?.takeIf { !it.isBase }?.let { PartCheck.mount(model, it, "A") }
            return LoadedPart(glb.name, model, side, PartCheck.report(model, side), mount, notes)
        }
    }
}

private class Frame(val image: ImageBitmap, val gizmo: FloatArray?, val scale: Float, val cam: PartCamera)

private enum class View { ALONE, SLOT_A, ASSEMBLY }

private enum class BuilderTab(val label: String) { CATALOG("Catalog"), BUILDS("My builds"), RADIOS("My radios"), ASSEMBLE("WisBlock assembly"),
    WIRING("Telemetry wiring"), FIELD("Solar field kit"), PACKS("Packs") }

/**
 * Settings > Node builder preview (pre-alpha). Loads part .glb and .json files from this device. With a base sidecar
 * (schema 2) among them, shows the modules on the base in their slots, using the slots each module's sidecar allows;
 * otherwise one part alone or on RAK19007 slot A over a placeholder board. Turns with a drag and lists sizes and warnings.
 * Reads files only: nothing here talks to a radio.
 */
@Composable
fun NodeBuilderPreviewPage(platform: PlatformServices, store: SqlStore, phone: Boolean, nowMs: () -> Long,
                           saveProfile: (meshsurvey.core.model.EquipmentProfile) -> Unit,
                           nodes: () -> Map<Long, meshsurvey.core.proto.NodeRecord> = { emptyMap() }, myNodeNum: () -> Long? = { null },
                           onClose: () -> Unit) {
    val pickFiles: ((List<PickedFile>) -> Unit) -> Unit = { done -> platform.openFiles(done) }
    val scope = rememberCoroutineScope()
    val lib = remember { BuilderLibrary(store, platform.hardwarePacks) }
    var libVersion by remember { mutableStateOf(0) }
    LaunchedEffect(libVersion) { runCatching { lib.reload() }; if (libVersion == 0) libVersion = 1 }
    var tab by remember { mutableStateOf(BuilderTab.CATALOG) }
    var filesMode by remember { mutableStateOf(false) } // WisBlock assembly from picked part files instead of the packs
    val builds = remember { BuildsState(store) }
    var addNote by remember { mutableStateOf<String?>(null) }
    val ar: ((String, ByteArray) -> String?)? = if (platform.canViewInAr) { name, bytes -> platform.viewModelInAr(name, bytes) } else null
    var parts by remember { mutableStateOf<List<LoadedPart>>(emptyList()) }
    var shown by remember { mutableStateOf(0) }
    var placed by remember { mutableStateOf<Map<String, String>>(emptyMap()) } // slot -> module sku
    var message by remember { mutableStateOf<String?>(null) }
    var bumpNote by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf(View.ALONE) }
    var az by remember { mutableStateOf(35.0) }
    var el by remember { mutableStateOf(30.0) }
    var dragging by remember { mutableStateOf(false) }

    val base = parts.firstOrNull { it.isBase }
    val modules = parts.filter { !it.isBase && it.sidecar != null }
    val placedSides = placed.mapNotNull { (slot, sku) -> modules.firstOrNull { it.sku == sku }?.sidecar?.let { slot to it } }.toMap()

    fun load(files: List<PickedFile>) {
        if (files.isEmpty()) return
        busy = true; message = null
        scope.launch {
            withContext(Dispatchers.Default) { runCatching { LoadedPart.all(files) } }
                .onSuccess { loaded ->
                    parts = loaded; shown = 0; az = 35.0; el = 30.0
                    val b = loaded.firstOrNull { it.isBase }?.sidecar
                    placed = if (b != null) Assembly.autoPlace(b, loaded.mapNotNull { p -> p.sidecar?.takeIf { !it.isBase } })
                        .mapValues { it.value.sku } else emptyMap()
                    bumpNote = null
                    view = if (b != null) View.ASSEMBLY else View.ALONE
                }
                .onFailure { message = "Couldn't load it: ${it.message ?: it}" }
            busy = false
        }
    }
    fun open() = pickFiles { load(it) }

    Surface(Modifier.fillMaxSize().testTag("nodeBuilderPreview"), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = if (phone) 12.dp else 20.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Node builder", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Pre-alpha · parts, packs and builds kept on this device", fontSize = 12.sp, color = Pal.muted)
                }
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                BuilderTab.entries.forEach { t -> FilterChip(tab == t, { tab = t }, { Text(t.label) }) }
            }
            when (tab) {
                BuilderTab.CATALOG -> {
                    val open = builds.open
                    if (open != null) Text(addNote ?: "Adding to ${open.name}: open a part and use Add to build.", fontSize = 12.sp, color = Pal.muted)
                    val add: ((meshsurvey.core.hardware.HwItem) -> Unit)? = if (open == null) null else { item ->
                        builds.open?.let { cur ->
                            builds.save(cur.withLine(meshsurvey.core.hardware.BuildLine(item.id)), nowMs())
                            addNote = "Added ${item.name} to ${cur.name}."
                        }
                    }
                    CatalogTab(lib, libVersion, phone, add, Modifier.fillMaxWidth().weight(1f), ar)
                    return@Column
                }
                BuilderTab.RADIOS -> {
                    TwinsTab(lib, builds, store, libVersion, phone, nowMs, nodes, myNodeNum,
                        onOpenBuild = { id -> builds.openId = id; tab = BuilderTab.BUILDS }, modifier = Modifier.fillMaxWidth().weight(1f))
                    return@Column
                }
                BuilderTab.BUILDS -> {
                    BuildsTab(lib, builds, libVersion, phone, nowMs, onAddParts = { addNote = null; tab = BuilderTab.CATALOG }, saveProfile = saveProfile,
                        saveBytes = { name, bytes -> platform.saveBytes(name, if (name.endsWith(".png")) "image/png" else "model/gltf-binary", bytes) {} }, viewInAr = ar,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        saveText = { name, text -> platform.saveText(name, if (name.endsWith(".md")) "text/markdown" else "application/json", text) {} },
                        pickFiles = pickFiles)
                    return@Column
                }
                BuilderTab.PACKS -> {
                    PacksTab(lib, pickFiles, { name, text -> platform.saveText(name, "application/json", text) {} }, { libVersion++ },
                        Modifier.fillMaxWidth().weight(1f), stepImport = platform.stepImport, todayText = { platform.formatDateTime(nowMs()) })
                    return@Column
                }
                BuilderTab.WIRING -> {
                    WiringTab(lib, libVersion, phone, pickFiles, saveText = { name, mime, text, done -> platform.saveText(name, mime, text, done) },
                        modifier = Modifier.fillMaxWidth().weight(1f))
                    return@Column
                }
                BuilderTab.FIELD -> {
                    FieldTab(lib, libVersion, phone, nowMs, pickFiles,
                        saveText = { name, mime, text, done -> platform.saveText(name, mime, text, done) },
                        saveBytes = { name, mime, bytes, done -> platform.saveBytes(name, mime, bytes, done) },
                        viewInAr = ar, nodes = nodes, myNodeNum = myNodeNum, modifier = Modifier.fillMaxWidth().weight(1f))
                    return@Column
                }
                BuilderTab.ASSEMBLE -> if (!filesMode && libVersion > 0 && lib.slotBase() != null) {
                    SlotAssembly(lib, libVersion, phone, builds, nowMs, ar, onSavedBuild = { id -> builds.openId = id; tab = BuilderTab.BUILDS },
                        onOpenFiles = { filesMode = true }, modifier = Modifier.fillMaxWidth().weight(1f))
                    return@Column
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(vertical = 6.dp).horizontalScroll(rememberScrollState())) {
                Button(onClick = { open() }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (busy) "Loading…" else if (parts.isEmpty()) "Open part files" else "Open others")
                }
                if (lib.slotBase() != null) OutlinedButton(onClick = { filesMode = false }, enabled = !busy,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Back to the slot picker") }
                if (parts.isNotEmpty()) {
                    if (base != null) FilterChip(selected = view == View.ASSEMBLY, onClick = { view = View.ASSEMBLY },
                        label = { Text("On ${base.sku}") })
                    FilterChip(selected = view == View.ALONE, onClick = { view = View.ALONE }, label = { Text("One part") })
                    val cur = parts.getOrNull(shown)
                    if (base == null && cur?.onSlot != null) FilterChip(selected = view == View.SLOT_A, onClick = { view = View.SLOT_A },
                        label = { Text("On RAK19007 slot A") })
                }
            }
            if (parts.isEmpty()) {
                Text("Pick a part's .glb file and its .json together, or several parts at once. Include a base board's files " +
                    "to see modules in its slots. Models are read at 1 unit = 1 metre and checked against the sizes in each .json.",
                    fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                message?.let { Text(it, color = Pal.bad, fontSize = 13.sp) }
                return@Column
            }
            val cur = parts[shown.coerceIn(parts.indices)]
            if (view == View.ALONE && parts.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())) {
                parts.forEachIndexed { i, p -> FilterChip(selected = i == shown, onClick = { shown = i; view = View.ALONE }, label = { Text(p.sku) }) }
            }
            if (view == View.ASSEMBLY && base != null) {
                val bs = base.sidecar!!
                val covers = Assembly.occupancy(bs, placedSides)
                modules.forEach { m ->
                    val ms = m.sidecar!!
                    val mine = placed.entries.firstOrNull { it.value == m.sku }?.key
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        Text(m.sku, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        FilterChip(selected = mine == null, onClick = { placed = placed.filterValues { it != m.sku }; bumpNote = null },
                            label = { Text("Off") })
                        val slots = (ms.allowedSlots ?: emptyList()).ifEmpty { bs.slots.keys.toList() }
                        slots.forEach { slot ->
                            val never = Assembly.fitReason(bs, ms, slot)
                            val other = covers[slot]?.takeIf { it != m.sku }
                            FilterChip(selected = mine == slot, enabled = never == null,
                                onClick = {
                                    val (next, off) = Assembly.place(bs, ms, slot, placedSides)
                                    placed = next.mapValues { it.value.sku }
                                    bumpNote = if (off.isEmpty()) null else "Took ${off.joinToString(" and ")} off to make room for ${m.sku} in $slot"
                                },
                                label = { Text(if (other != null && mine != slot) "$slot ($other)" else slot) })
                        }
                    }
                }
            }
            val scene = remember(parts, view, shown, placed) {
                when (view) {
                    View.ASSEMBLY -> base?.builder?.let { b ->
                        Assembly.scene(b, placed.mapNotNull { (slot, sku) -> modules.firstOrNull { it.sku == sku }?.builder?.let { slot to it } }.toMap())
                    } ?: cur.alone
                    View.SLOT_A -> cur.onSlot ?: cur.alone
                    View.ALONE -> cur.alone
                }
            }
            PartViewport(scene, az, el, dragging, gizmoMm = if (view == View.ALONE) 6.0 else 10.0,
                onDrag = { dx, dy -> az -= dx * 0.4; el = (el + dy * 0.4).coerceIn(-89.0, 89.0) },
                onDragging = { dragging = it },
                modifier = Modifier.fillMaxWidth().weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                listOf(Triple("Angle", 35.0, 30.0), Triple("Top", 0.0, 89.0), Triple("Front", 0.0, 0.0), Triple("Under", 35.0, -35.0))
                    .forEach { (label, a, e) -> TextButton(onClick = { az = a; el = e }) { Text(label) } }
                if (ar != null) TextButton(onClick = { message = ar("WisBlock build", meshsurvey.core.hardware.GlbWriter.write(scene, "WisBlock build")) }) { Text("View in AR") }
                if (view == View.ASSEMBLY && base != null) TextButton(onClick = {
                    val now = nowMs()
                    val id = builds.newId(now)
                    val lines = listOf(meshsurvey.core.hardware.BuildLine(base.sku.lowercase())) +
                        placed.entries.map { (slot, sku) -> meshsurvey.core.hardware.BuildLine(sku.lowercase(), slot = slot) }
                    builds.save(meshsurvey.core.hardware.NodeBuild(id, "${base.sku} build", lines), now)
                    builds.openId = id; tab = BuilderTab.BUILDS
                }) { Text("Save as a build") }
            }
            Column(Modifier.fillMaxWidth().heightIn(max = if (phone) 170.dp else 220.dp).verticalScroll(rememberScrollState())) {
                message?.let { Text(it, color = Pal.bad, fontSize = 12.sp) }
                if (view == View.ASSEMBLY && base != null) {
                    bumpNote?.let { Text(it, fontSize = 12.sp, color = Pal.bad) }
                    Assembly.notes(base.sidecar!!, placedSides).forEach { Text(it, fontSize = 12.sp) }
                    modules.filter { m -> placed.values.none { it == m.sku } }.forEach { m ->
                        val ms = m.sidecar!!
                        val reasons = (ms.allowedSlots ?: listOf("A")).mapNotNull { Assembly.refuse(base.sidecar!!, ms, it, placedSides) }
                        val line = if (reasons.size == (ms.allowedSlots ?: listOf("A")).size) ": ${reasons.joinToString("; ")}" else ""
                        Text("${m.sku} is off the board$line", fontSize = 12.sp, color = Pal.muted)
                    }
                    parts.filter { it.sidecar == null }.forEach { Text("${it.fileName} has no .json, so it can't be placed", fontSize = 12.sp, color = Pal.muted) }
                    parts.forEach { p -> p.notes.forEach { Text(it, fontSize = 12.sp, color = Pal.muted) } }
                } else {
                    Text(cur.fileName, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    (cur.notes + cur.report.lines()).forEach { Text(it, fontSize = 12.sp) }
                    if (view == View.SLOT_A) cur.mount?.let { m ->
                        Text("Slot A: turned ${m.yawDeg}° about +Y", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        m.notes.forEach { Text(it, fontSize = 12.sp, color = Pal.muted) }
                    }
                }
                Text("Axes: X red, Y green, Z blue. Drag the picture to turn it.", fontSize = 12.sp, color = Pal.muted)
            }
        }
    }
}

/** A tappable spot drawn over the 3D view: a slot circle with its label, at a point in the scene (metres). */
internal class ViewMarker(val key: String, val label: String, val caption: String?, val at: DoubleArray, val filled: Boolean, val selected: Boolean = false)

/**
 * The software-rendered picture, redrawn off the main thread at the latest angle. It is drawn at the screen's own resolution
 * (up to 1600 px on the long side) and smoothed when still; while a drag is under way a quicker, coarser picture stands in.
 * [markers] are drawn over it and [onTapMarker] gets the key of the one tapped.
 */
@Composable
internal fun PartViewport(scene: PartScene, az: Double, el: Double, dragging: Boolean, gizmoMm: Double,
                         onDrag: (Float, Float) -> Unit, onDragging: (Boolean) -> Unit, modifier: Modifier,
                         markers: List<ViewMarker> = emptyList(), onTapMarker: ((String) -> Unit)? = null, fitToView: Boolean = false) {
    val tm = rememberTextMeasurer()
    val density = LocalDensity.current
    val azNow by rememberUpdatedState(az); val elNow by rememberUpdatedState(el); val dragNow by rememberUpdatedState(dragging)
    val drag by rememberUpdatedState(onDrag); val draggingNow by rememberUpdatedState(onDragging)
    val markersNow by rememberUpdatedState(markers); val tapNow by rememberUpdatedState(onTapMarker)
    BoxWithConstraints(modifier) {
        val wPx = with(density) { maxWidth.toPx() }.roundToInt().coerceAtLeast(1)
        val hPx = with(density) { maxHeight.toPx() }.roundToInt().coerceAtLeast(1)
        // render at the box's own pixels, at most 1600 on the long side, then scale up to the box
        val scale = max(1f, max(wPx, hPx) / 1600f)
        val rw = (wPx / scale).roundToInt().coerceAtLeast(1); val rh = (hPx / scale).roundToInt().coerceAtLeast(1)
        // One zoom for every angle, so turning the part doesn't make it grow and shrink; or, with [fitToView], a zoom that fills
        // the box at the angle the view settles on, kept while a drag is under way.
        var settled by remember { mutableStateOf(az to el) }
        LaunchedEffect(dragging, az, el) { if (!dragging) settled = az to el }
        val fit = remember(scene, rw, rh, if (fitToView) settled else null) {
            if (fitToView) SoftRender.fit(scene, settled.first, settled.second, rw, rh, 0.06)
            else {
                val tries = listOf(0.0, 45.0, 90.0, 135.0, 180.0, 225.0, 270.0, 315.0).flatMap { a -> listOf(a to 30.0, a to 89.0) }
                val fits = tries.map { (a, e) -> SoftRender.fit(scene, a, e, rw, rh, 0.1) }
                fits.first().first to fits.minOf { it.second }
            }
        }
        var frame by remember(scene) { mutableStateOf<Frame?>(null) }
        LaunchedEffect(scene, rw, rh, gizmoMm, fit) {
            snapshotFlow { Triple(azNow, elNow, dragNow) }.conflate().collect { (a, e, d) ->
                // still: full size, smoothed when that stays under about 1.2 million pixels; turning: half size, unsmoothed
                val div = if (d) 2 else 1
                val w = (rw / div).coerceAtLeast(1); val h = (rh / div).coerceAtLeast(1)
                val ss = if (d) 1 else if (rw.toLong() * rh <= 1_200_000L) 2 else 1
                val cam = PartCamera(fit.first, a, e, fit.second / div)
                val img = withContext(Dispatchers.Default) { SoftRender.render(scene, cam, w, h, ss, gizmoMm) }
                frame = Frame(imageFromArgb(img.width, img.height, img.argb), img.gizmo, scale * div, cam)
            }
        }
        val circle = with(density) { 20.dp.toPx() }
        // Markers off the picture (an IO marker past the board's edge, say) are pulled back inside it, so they stay tappable.
        val inset = with(density) { 24.dp.toPx() }
        fun spots(f: Frame): List<Pair<ViewMarker, Offset>> = markersNow.map { m ->
            val p = SoftRender.toScreen(f.cam, f.image.width, f.image.height, m.at)
            val x = (p[0] * f.scale).toFloat().coerceIn(inset, max(inset, wPx - inset)); val y = (p[1] * f.scale).toFloat().coerceIn(inset, max(inset, hPx - inset))
            m to Offset(x, y)
        }
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            detectDragGestures(onDragStart = { draggingNow(true) }, onDragEnd = { draggingNow(false) }, onDragCancel = { draggingNow(false) }) { ch, d ->
                ch.consume(); drag(d.x, d.y)
            }
        }.pointerInput(Unit) {
            detectTapGestures { at ->
                val f = frame ?: return@detectTapGestures
                val tap = tapNow ?: return@detectTapGestures
                spots(f).minByOrNull { (_, o) -> (o - at).getDistance() }?.takeIf { (_, o) -> (o - at).getDistance() <= circle * 1.6f }?.let { tap(it.first.key) }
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
            val accent = Color(0xFF1F6FEB)
            for ((m, o) in spots(f)) {
                if (m.selected) drawCircle(Color(0xFFFFB000), circle + 9f, o, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 5f))
                drawCircle(Color.White.copy(alpha = 0.92f), circle + 3f, o)
                drawCircle(if (m.filled) accent else Color.White, circle, o)
                drawCircle(accent, circle, o, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f))
                val lay = tm.measure(m.label, TextStyle(fontSize = 13.sp, color = if (m.filled) Color.White else accent, fontWeight = FontWeight.Bold))
                drawText(lay, topLeft = Offset(o.x - lay.size.width / 2f, o.y - lay.size.height / 2f))
                m.caption?.let { c ->
                    val cl = tm.measure(c, TextStyle(fontSize = 11.sp, color = Color(0xFF111111), fontWeight = FontWeight.Medium))
                    val tl = Offset((o.x - cl.size.width / 2f).coerceIn(0f, max(0f, size.width - cl.size.width)), o.y + circle + 4f)
                    drawRoundRect(Color.White.copy(alpha = 0.9f), Offset(tl.x - 4f, tl.y - 1f), androidx.compose.ui.geometry.Size(cl.size.width + 8f, cl.size.height + 2f),
                        androidx.compose.ui.geometry.CornerRadius(6f, 6f))
                    drawText(cl, topLeft = tl)
                }
            }
        }
    }
}
