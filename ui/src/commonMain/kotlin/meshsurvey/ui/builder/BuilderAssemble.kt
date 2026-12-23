package meshsurvey.ui.builder

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.hardware.Assembly
import meshsurvey.core.hardware.BuildLine
import meshsurvey.core.hardware.BuilderPart
import meshsurvey.core.hardware.GlbModel
import meshsurvey.core.hardware.GlbWriter
import meshsurvey.core.hardware.HwCategory
import meshsurvey.core.hardware.HwItem
import meshsurvey.core.hardware.NodeBuild
import meshsurvey.core.hardware.PartScene
import meshsurvey.core.hardware.PartSidecar
import meshsurvey.ui.Pal
import meshsurvey.ui.decodeImage

/**
 * The WisBlock assembly from the installed packs: the base board fills the screen with a circle on each slot. Tapping a
 * circle lists the modules that can go in that slot; ones that would clash with what is already placed are grayed out with
 * the reason. Models load only when a module is placed. Fit only: nothing here checks wiring, power or firmware.
 */
/** The slot assembly alone, from the packs that come with the app, for the rendered review screens. */
@Composable
fun SlotAssemblyReview(store: meshsurvey.core.store.SqlStore, phone: Boolean, demo: SlotDemo) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val lib = remember { BuilderLibrary(store, null) }
        val builds = remember { BuildsState(store) }
        var v by remember { mutableStateOf(0) }
        LaunchedEffect(Unit) { lib.reload(); v = 1 }
        if (v > 0) SlotAssembly(lib, v, phone, builds, { 0L }, null, {}, {}, Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp), demo)
    }
}

/** A starting layout for the rendered review screens: the base, what is placed where, the slot picked and the side shown. */
class SlotDemo(val base: String, val placed: Map<String, String>, val pick: String? = null, val top: Boolean = true)

@Composable
fun SlotAssembly(lib: BuilderLibrary, libVersion: Int, phone: Boolean, builds: BuildsState, nowMs: () -> Long,
                 viewInAr: ((String, ByteArray) -> String?)?, onSavedBuild: (String) -> Unit, onOpenFiles: () -> Unit,
                 modifier: Modifier, demo: SlotDemo? = null) {
    val scope = rememberCoroutineScope()
    val bases = remember(libVersion) { lib.slotBases() }
    var baseSku by remember(libVersion) { mutableStateOf(demo?.base ?: bases.firstOrNull()?.sku) }
    val base = bases.firstOrNull { it.sku == baseSku } ?: bases.firstOrNull()
    val allModules = remember(libVersion) { lib.slotModules() }
    val modules = remember(base, allModules) {
        if (base == null) emptyList() else allModules.filter { m -> base.slots.keys.any { Assembly.fitReason(base, m, it) == null } }
    }
    val unplaced = remember(libVersion) { lib.unplacedModules() }
    val anchors = remember(base, modules) { base?.let { Assembly.slotAnchors(it, modules) } ?: emptyMap() }
    var baseModel by remember(base) { mutableStateOf<GlbModel?>(null) }
    val models = remember(libVersion) { mutableStateMapOf<String, GlbModel>() }
    var placed by remember(base) { mutableStateOf<Map<String, PartSidecar>>(emptyMap()) }
    var pick by remember(base) { mutableStateOf(demo?.takeIf { it.base == base?.sku }?.pick) }
    var details by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // A phone held upright shows the board lengthwise (turned a quarter), so it fills the screen; a computer, at an angle.
    val homeAz = if (phone) 90.0 else 30.0
    val homeEl = if (phone) 62.0 else 55.0
    var az by remember { mutableStateOf(homeAz) }
    var el by remember { mutableStateOf(if (demo?.top == false) -homeEl else homeEl) }
    var dragging by remember { mutableStateOf(false) }

    fun load(m: PartSidecar) {
        if (m.sku in models) return
        scope.launch { lib.partModel(m.sku)?.let { models[m.sku] = it } ?: run { message = "Couldn't read the model for ${m.sku}" } }
    }
    LaunchedEffect(base) {
        val b = base ?: return@LaunchedEffect
        baseModel = null
        baseModel = lib.partModel(b.sku)
        val d = demo?.takeIf { it.base == b.sku }
        if (d != null && placed.isEmpty()) {
            var next = emptyMap<String, PartSidecar>()
            for ((slot, sku) in d.placed) modules.firstOrNull { it.sku == sku }?.let { m -> runCatching { next = Assembly.place(b, m, slot, next).first; load(m) } }
            placed = next
        }
        // A node needs a core: start with the first one the pack places, so the board isn't bare (none on a locked base).
        if (placed.isEmpty() && "CORE" in b.slots) modules.filter { Assembly.refuse(b, it, "CORE", emptyMap()) == null }
            .minByOrNull { if (it.sku.equals("RAK4631", true)) 0 else 1 }?.let { core -> placed = mapOf("CORE" to core); load(core) }
    }

    if (base == null) {
        Column(modifier.padding(vertical = 8.dp)) {
            Text("No pack here has a WisBlock base with slot positions yet. Open part files to look at parts one by one.", fontSize = 13.sp)
            OutlinedButton(onClick = onOpenFiles, modifier = Modifier.heightIn(min = 48.dp)) { Text("Open part files") }
        }
        return
    }
    val bm = baseModel
    val top = el >= 0
    val hasUnderside = base.slots.values.any { it.side == "bottom" }
    val scene: PartScene? = remember(bm, placed, models.toMap()) {
        bm?.let { m -> Assembly.scene(BuilderPart(m, base), placed.mapNotNull { (slot, s) -> models[s.sku]?.let { slot to BuilderPart(it, s) } }.toMap()) }
    }
    val covers = remember(base, placed) { Assembly.occupancy(base, placed) }
    val markers = anchors.filter { (slot, _) -> (base.slots[slot]?.side == "bottom") != top }.map { (slot, at) ->
        val owner = covers[slot]
        ViewMarker(slot, slot, owner?.let { if (placed[slot]?.sku == it) it else "($it)" }, at, owner != null, selected = slot == pick)
    }

    Column(modifier) {
        if (bases.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            bases.forEach { b -> FilterChip(b.sku == base.sku, { baseSku = b.sku }, { Text(if (b.previewOnly) "${b.sku} (look only)" else b.sku) }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            if (hasUnderside) TextButton(onClick = { el = if (top) -homeEl else homeEl }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (top) "Show underside" else "Show top side")
            }
            TextButton(onClick = { az = homeAz; el = if (top) homeEl else -homeEl }) { Text("Reset view") }
            TextButton(onClick = { details = !details }) { Text(if (details) "Hide details" else "Details") }
            if (viewInAr != null && scene != null) TextButton(onClick = { message = viewInAr("WisBlock build", GlbWriter.write(scene, "WisBlock build")) }) { Text("View in AR") }
            TextButton(onClick = {
                val now = nowMs(); val id = builds.newId(now)
                val lines = listOf(BuildLine(base.sku.lowercase())) + placed.entries.map { (slot, m) -> BuildLine(m.sku.lowercase(), slot = slot) }
                builds.save(NodeBuild(id, "${base.sku} build", lines), now)
                onSavedBuild(id)
            }) { Text("Save as a build") }
            if (placed.isNotEmpty()) TextButton(onClick = { placed = emptyMap(); pick = null }) { Text("Clear") }
            TextButton(onClick = onOpenFiles) { Text("Open part files") }
        }
        Text("${if (top) "Top side" else "Underside"} of ${base.sku}. " +
            if (base.previewOnly) "This board is for looking at only: every slot is locked until its revision is checked." else "Tap a circle to choose what goes in that slot.",
            fontSize = 12.sp, color = Pal.muted)
        message?.let { Text(it, fontSize = 12.sp, color = Pal.bad) }
        if (details) Column(Modifier.fillMaxWidth().heightIn(max = if (phone) 140.dp else 200.dp).verticalScroll(rememberScrollState())) {
            Assembly.notes(base, placed).forEach { Text(it, fontSize = 12.sp) }
            Text("Every position is an estimate from the pack, not checked against a real board. Nothing here is a wiring, power or firmware check.",
                fontSize = 12.sp, color = Pal.muted)
        }
        val slot = pick
        val view: @Composable (Modifier) -> Unit = { m ->
            Box(m) {
                if (scene != null) PartViewport(scene, az, el, dragging, gizmoMm = 0.0,
                    onDrag = { dx, dy -> az -= dx * 0.4; el = (el + dy * 0.4).coerceIn(-89.0, 89.0) }, onDragging = { dragging = it },
                    modifier = Modifier.fillMaxSize().testTag("slotAssemblyView"), markers = markers, onTapMarker = { pick = it }, fitToView = true)
                else Text("Loading ${base.sku}…", fontSize = 13.sp, modifier = Modifier.padding(12.dp))
            }
        }
        val picker: @Composable (Modifier) -> Unit = { m ->
            if (slot != null) SlotPicker(lib, base, slot, modules, placed, unplaced, phone, m,
                onPick = { mod -> placed = Assembly.place(base, mod, slot, placed).first; load(mod) },
                onRemove = { anchor -> placed = placed - anchor },
                onClose = { pick = null })
        }
        if (slot == null) view(Modifier.fillMaxWidth().weight(1f))
        else if (phone) {
            // The board stays in view above the list, re-fitted to the space that is left.
            view(Modifier.fillMaxWidth().weight(0.4f))
            picker(Modifier.fillMaxWidth().weight(0.6f))
        } else Row(Modifier.fillMaxWidth().weight(1f)) {
            view(Modifier.weight(1f).fillMaxHeight())
            picker(Modifier.width(380.dp).fillMaxHeight())
        }
    }
}

/** One slot's list: what's in it now, the modules that fit (grouped as the pack groups them) and those that are locked or would clash. */
@Composable
private fun SlotPicker(lib: BuilderLibrary, base: PartSidecar, slot: String, modules: List<PartSidecar>, placed: Map<String, PartSidecar>,
                       unplaced: List<HwItem>, phone: Boolean, modifier: Modifier, onPick: (PartSidecar) -> Unit, onRemove: (String) -> Unit,
                       onClose: () -> Unit) {
    var filter by remember(slot, base.sku) { mutableStateOf("") }
    val choices = remember(slot, placed, modules, base) { Assembly.choices(base, modules, slot, placed) }
    val here = placed[slot]
    // A module anchored in another slot that also covers this one: name it and offer to take it off.
    val coverer = placed.entries.firstOrNull { (s, m) -> s != slot && slot in Assembly.reserves(base, m, s) }
    val shown = choices.filter { c ->
        filter.isBlank() || c.module.sku.contains(filter, true) || c.module.name.contains(filter, true) ||
            (lib.catalog[c.module.sku.lowercase()]?.summary?.contains(filter, true) == true)
    }
    val groups = shown.groupBy { groupOf(lib.catalog[it.module.sku.lowercase()]) }.toList().sortedBy { it.first }
    val noData = unplaced.filter { (slot == "CORE") == (it.category == HwCategory.CORE) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(slot, base.sku) { if (!phone && choices.size > 10) runCatching { focus.requestFocus() } }
    Surface(modifier.testTag("slotPicker"), shape = if (phone) RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp) else RoundedCornerShape(0.dp),
        tonalElevation = 6.dp, shadowElevation = 8.dp, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Slot $slot", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("${if (base.slots[slot]?.side == "bottom") "Underside" else "Top side"} of ${base.sku} · ${choices.count { it.fits }} of ${choices.size} fit now",
                        fontSize = 12.sp, color = Pal.muted)
                }
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close") }
            }
            if (here != null) Row(verticalAlignment = Alignment.CenterVertically) {
                val also = Assembly.reserves(base, here, slot) - slot
                Text("Installed: ${here.sku}${if (also.isNotEmpty()) ", also covering ${also.joinToString(" and ")}" else ""}",
                    fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                TextButton(onClick = { onRemove(slot) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Remove") }
            } else if (coverer != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${coverer.value.sku} in ${coverer.key} also covers $slot. Remove it to use this slot.", fontSize = 12.sp, color = Pal.bad,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = { onRemove(coverer.key) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Remove ${coverer.value.sku}") }
            }
            if (choices.size > 10) OutlinedTextField(filter, { filter = it }, label = { Text("Search") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().focusRequester(focus))
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                for ((group, list) in groups) {
                    item(key = "g-$group") { Text(group, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Pal.muted, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)) }
                    items(list, key = { it.module.sku }) { c -> ChoiceRow(lib, c, here?.sku == c.module.sku) { onPick(c.module) } }
                }
                if (shown.isEmpty()) item { Text(if (filter.isBlank()) "Nothing in your packs goes in slot $slot on ${base.sku}." else "Nothing matches \"$filter\".", fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp)) }
                if (noData.isNotEmpty() && filter.isBlank()) item(key = "nodata") {
                    Text("Not on a WisBlock slot: ${noData.joinToString { it.model }}. These connect by header or cable, so they're in the catalog but not on the board.",
                        fontSize = 12.sp, color = Pal.muted, modifier = Modifier.padding(vertical = 10.dp))
                }
            }
        }
    }
}

@Composable
private fun ChoiceRow(lib: BuilderLibrary, c: Assembly.Choice, current: Boolean, onPick: () -> Unit) {
    val item = lib.catalog[c.module.sku.lowercase()]
    var img by remember(c.module.sku) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(c.module.sku) { if (item?.icon != null) img = withContext(Dispatchers.Default) { lib.icon(item)?.let { decodeImage(it) } } }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = c.fits && !current, onClick = onPick).padding(vertical = 4.dp)) {
        Box(Modifier.size(44.dp).alpha(if (c.fits || current) 1f else 0.45f)) { img?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) } }
        Column(Modifier.weight(1f).alpha(if (c.fits || current) 1f else 0.6f)) {
            Text(item?.summary?.takeIf { it.isNotBlank() } ?: c.module.name.ifBlank { c.module.sku }, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(if (c.reason != null && !current) "${c.module.sku} · ${c.reason}" else c.module.sku, fontSize = 12.sp, color = if (c.fits || current) Pal.muted else Pal.bad)
        }
        when {
            current -> Text("Installed", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            c.fits -> Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp)) {
                    Box(contentAlignment = Alignment.Center) { Text("+", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary) }
                }
            }
            else -> LockGlyph(Modifier.size(20.dp))
        }
    }
}

/** A small padlock, drawn, for rows the pack locks or that would clash. */
@Composable
private fun LockGlyph(modifier: Modifier) {
    val color = Pal.muted
    Canvas(modifier) {
        val w = size.width; val h = size.height
        drawRoundRect(color, Offset(w * 0.18f, h * 0.45f), Size(w * 0.64f, h * 0.5f), CornerRadius(w * 0.08f))
        drawArc(color, 180f, 180f, false, Offset(w * 0.3f, h * 0.12f), Size(w * 0.4f, h * 0.62f), style = Stroke(width = w * 0.11f))
    }
}

/** The pack's own group for a part (Sensors, Storage …), from its category tag. */
private fun groupOf(item: HwItem?): String {
    val tag = item?.tags?.firstOrNull { it in GROUPS } ?: return if (item?.category == HwCategory.CORE) "Cores" else "Other"
    return GROUPS.getValue(tag)
}

private val GROUPS = mapOf("cores" to "Cores", "sensors" to "Sensors", "gnss" to "GNSS", "storage" to "Storage", "audio" to "Audio",
    "power" to "Power", "displays-controls" to "Displays & controls", "interfaces-drivers" to "Interfaces & drivers",
    "radio-network" to "Radio & network")
