package meshsurvey.ui.builder

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
@Composable
internal fun SlotAssembly(lib: BuilderLibrary, libVersion: Int, phone: Boolean, builds: BuildsState, nowMs: () -> Long,
                          viewInAr: ((String, ByteArray) -> String?)?, onSavedBuild: (String) -> Unit, onOpenFiles: () -> Unit,
                          modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val base = remember(libVersion) { lib.slotBase() }
    val modules = remember(libVersion) { lib.slotModules() }
    val unplaced = remember(libVersion) { lib.unplacedModules() }
    val anchors = remember(base, modules) { base?.let { Assembly.slotAnchors(it, modules) } ?: emptyMap() }
    var baseModel by remember(base) { mutableStateOf<GlbModel?>(null) }
    val models = remember(libVersion) { mutableStateMapOf<String, GlbModel>() }
    var placed by remember(base) { mutableStateOf<Map<String, PartSidecar>>(emptyMap()) }
    var pick by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var az by remember { mutableStateOf(30.0) }
    var el by remember { mutableStateOf(55.0) }
    var dragging by remember { mutableStateOf(false) }

    fun load(m: PartSidecar) {
        if (m.sku in models) return
        scope.launch { lib.partModel(m.sku)?.let { models[m.sku] = it } ?: run { message = "Couldn't read the model for ${m.sku}" } }
    }
    LaunchedEffect(base) {
        val b = base ?: return@LaunchedEffect
        baseModel = lib.partModel(b.sku)
        // A node needs a core: start with the first one the pack places, so the board isn't bare.
        if (placed.isEmpty()) modules.filter { "CORE" in it.mounts }.minByOrNull { if (it.sku.equals("RAK4631", true)) 0 else 1 }?.let { core ->
            if (Assembly.fitReason(b, core, "CORE") == null) { placed = mapOf("CORE" to core); load(core) }
        }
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
    val scene: PartScene? = remember(bm, placed, models.toMap()) {
        bm?.let { m -> Assembly.scene(BuilderPart(m, base), placed.mapNotNull { (slot, s) -> models[s.sku]?.let { slot to BuilderPart(it, s) } }.toMap()) }
    }
    val covers = remember(placed) { Assembly.occupancy(placed) }
    val markers = anchors.filter { (slot, _) -> (base.slots[slot]?.side == "bottom") != top }.map { (slot, at) ->
        val owner = covers[slot]
        ViewMarker(slot, slot, owner?.let { if (placed[slot]?.sku == it) it else "($it)" }, at, owner != null)
    }

    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            FilterChip(top, { if (!top) el = 55.0 }, { Text("Top side") })
            FilterChip(!top, { if (top) el = -55.0 }, { Text("Underside") })
            TextButton(onClick = { az = 30.0; el = if (top) 55.0 else -55.0 }) { Text("Reset view") }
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
        Text(if (top) "Tap a circle to choose what goes in that slot. Underside shows slots C and D." else "Tap a circle to choose what goes in that slot. Top side shows the core, A, B and IO.",
            fontSize = 12.sp, color = Pal.muted)
        message?.let { Text(it, fontSize = 12.sp, color = Pal.bad) }
        if (details) Column(Modifier.fillMaxWidth().heightIn(max = if (phone) 140.dp else 200.dp).verticalScroll(rememberScrollState())) {
            Assembly.notes(base, placed).forEach { Text(it, fontSize = 12.sp) }
            Text("Models are the pack's lite versions, placed by its estimated slot transforms. Nothing here is a wiring, power or firmware check.",
                fontSize = 12.sp, color = Pal.muted)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val boxH = maxHeight
            if (scene != null) PartViewport(scene, az, el, dragging, gizmoMm = 0.0,
                onDrag = { dx, dy -> az -= dx * 0.4; el = (el + dy * 0.4).coerceIn(-89.0, 89.0) }, onDragging = { dragging = it },
                modifier = Modifier.fillMaxSize().testTag("slotAssemblyView"), markers = markers, onTapMarker = { pick = it })
            else Text("Loading ${base.sku}…", fontSize = 13.sp, modifier = Modifier.padding(12.dp))
            val slot = pick
            if (slot != null) {
                val panel = if (phone) Modifier.fillMaxWidth().heightIn(max = boxH * 0.62f).align(Alignment.BottomCenter)
                    else Modifier.width(380.dp).fillMaxHeight().align(Alignment.CenterEnd)
                SlotPicker(lib, base, slot, modules, placed, unplaced, panel,
                    onPick = { m -> placed = Assembly.place(base, m, slot, placed).first; load(m); pick = null },
                    onRemove = { placed = placed - slot; pick = null },
                    onClose = { pick = null })
            }
        }
    }
}

/** One slot's list: what's in it now, the modules that fit (grouped as the pack groups them) and those that would clash. */
@Composable
private fun SlotPicker(lib: BuilderLibrary, base: PartSidecar, slot: String, modules: List<PartSidecar>, placed: Map<String, PartSidecar>,
                       unplaced: List<HwItem>, modifier: Modifier, onPick: (PartSidecar) -> Unit, onRemove: () -> Unit, onClose: () -> Unit) {
    var filter by remember(slot) { mutableStateOf("") }
    val choices = remember(slot, placed, modules) { Assembly.choices(base, modules, slot, placed) }
    val coveredBy = Assembly.occupancy(placed - slot)[slot]
    val here = placed[slot]
    val shown = choices.filter { c ->
        filter.isBlank() || c.module.sku.contains(filter, true) || c.module.name.contains(filter, true) ||
            (lib.catalog[c.module.sku.lowercase()]?.summary?.contains(filter, true) == true)
    }
    val groups = shown.groupBy { groupOf(lib.catalog[it.module.sku.lowercase()]) }.toList().sortedBy { it.first }
    val noData = unplaced.filter { (slot == "CORE") == (it.category == HwCategory.CORE) }
    Surface(modifier.testTag("slotPicker"), shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 0.dp, bottomEnd = 0.dp),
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
                Text("In this slot: ${here.sku}", fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                TextButton(onClick = onRemove, modifier = Modifier.heightIn(min = 48.dp)) { Text("Take it off") }
            } else if (coveredBy != null) Text("$coveredBy also covers this slot, so nothing else can go here until it moves.", fontSize = 12.sp, color = Pal.bad)
            if (choices.size > 10) OutlinedTextField(filter, { filter = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                for ((group, list) in groups) {
                    item(key = "g-$group") { Text(group, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Pal.muted, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)) }
                    items(list, key = { it.module.sku }) { c -> ChoiceRow(lib, c, here?.sku == c.module.sku) { onPick(c.module) } }
                }
                if (shown.isEmpty()) item { Text(if (filter.isBlank()) "Nothing in your packs goes in slot $slot." else "Nothing matches \"$filter\".", fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp)) }
                if (noData.isNotEmpty() && filter.isBlank()) item(key = "nodata") {
                    Text("Not placeable yet: ${noData.joinToString { it.model }}. The pack has no slot position for these, so they're only in the catalog for now.",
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
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).alpha(if (c.fits) 1f else 0.4f)
            .clickable(enabled = c.fits && !current, onClick = onPick).padding(vertical = 4.dp)) {
        Box(Modifier.size(44.dp)) { img?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) } }
        Column(Modifier.weight(1f)) {
            Text(item?.summary?.takeIf { it.isNotBlank() } ?: c.module.name.ifBlank { c.module.sku }, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(when {
                current -> "${c.module.sku} · in this slot now"
                c.reason != null -> "${c.module.sku} · ${c.reason}"
                else -> c.module.sku
            }, fontSize = 12.sp, color = if (c.fits) Pal.muted else Pal.bad)
        }
        Spacer(Modifier.width(2.dp))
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
