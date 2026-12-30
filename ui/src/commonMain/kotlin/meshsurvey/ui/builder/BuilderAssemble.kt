package meshsurvey.ui.builder

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import meshsurvey.ui.AxIcon
import meshsurvey.ui.AxNotice
import meshsurvey.ui.AxPanel
import meshsurvey.ui.AxPrimaryButton
import meshsurvey.ui.AxSecondaryButton
import meshsurvey.ui.AxSection
import meshsurvey.ui.AxStandard
import meshsurvey.ui.AxSun
import meshsurvey.ui.AxTag
import meshsurvey.ui.AxTokens
import meshsurvey.ui.Condensed
import meshsurvey.ui.LocalAx
import meshsurvey.ui.PlatformBackHandler
import meshsurvey.ui.axLabel
import meshsurvey.ui.decodeImage

/**
 * Colours for the builder in the redesign's style: the Astra tokens of the theme in use, or, under the older themes, the
 * Astra set that matches their light or dark ground, so the builder reads the same everywhere.
 */
@Composable
internal fun builderTokens(): AxTokens = LocalAx.current ?: if (MaterialTheme.colorScheme.background.luminance() > 0.5f) AxSun else AxStandard

/** The slot assembly alone, from the packs that come with the app, for the rendered review screens. */
@Composable
fun SlotAssemblyReview(store: meshsurvey.core.store.SqlStore, phone: Boolean, demo: SlotDemo) {
    val t = builderTokens()
    Surface(Modifier.fillMaxSize(), color = t.canvas, contentColor = t.text) {
        val lib = remember { BuilderLibrary(store, null) }
        val builds = remember { BuildsState(store) }
        var v by remember { mutableStateOf(0) }
        LaunchedEffect(Unit) { lib.reload(); v = 1 }
        if (v > 0) SlotAssembly(lib, v, phone, builds, { 0L }, null, {}, {}, Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp), demo)
    }
}

/**
 * A starting layout for the rendered review screens: the base, what is placed where, the slot picked, the side shown and a
 * module being previewed in the picked slot.
 */
class SlotDemo(val base: String, val placed: Map<String, String>, val pick: String? = null, val top: Boolean = true, val preview: String? = null)

/**
 * The WisBlock assembly from the installed packs (Astra's pack 14 frames and the redesign's builder frames 42, 43, L05, W07):
 * the base board fills the view with a circle on each slot, outlined when free and filled when taken. Tapping a circle opens
 * that slot's list; tapping a module previews it on the board, hatched where it sits, and nothing changes until Place. A
 * module that covers a second slot is hatched in amber when that slot is picked. Fit only: nothing here checks wiring,
 * power or firmware, and every position is the pack's estimate.
 */
@Composable
fun SlotAssembly(lib: BuilderLibrary, libVersion: Int, phone: Boolean, builds: BuildsState, nowMs: () -> Long,
                 viewInAr: ((String, ByteArray) -> String?)?, onSavedBuild: (String) -> Unit, onOpenFiles: () -> Unit,
                 modifier: Modifier, demo: SlotDemo? = null) {
    val t = builderTokens()
    CompositionLocalProvider(LocalAx provides t) { SlotAssemblyBody(t, lib, libVersion, phone, builds, nowMs, viewInAr, onSavedBuild, onOpenFiles, modifier, demo) }
}

@Composable
private fun SlotAssemblyBody(t: AxTokens, lib: BuilderLibrary, libVersion: Int, phone: Boolean, builds: BuildsState, nowMs: () -> Long,
                             viewInAr: ((String, ByteArray) -> String?)?, onSavedBuild: (String) -> Unit, onOpenFiles: () -> Unit,
                             modifier: Modifier, demo: SlotDemo?) {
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
    // The slot last closed stays ringed, so the eye (and the keyboard user) finds where they were.
    var lastPick by remember(base) { mutableStateOf<String?>(null) }
    var preview by remember(base, pick) { mutableStateOf<PartSidecar?>(null) }
    var details by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var basesMenu by remember { mutableStateOf(false) }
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
    fun close() { lastPick = pick; pick = null; preview = null }
    LaunchedEffect(base) {
        val b = base ?: return@LaunchedEffect
        baseModel = null
        baseModel = lib.partModel(b.sku)
        val d = demo?.takeIf { it.base == b.sku }
        if (d != null && placed.isEmpty()) {
            var next = emptyMap<String, PartSidecar>()
            for ((slot, sku) in d.placed) modules.firstOrNull { it.sku == sku }?.let { m -> runCatching { next = Assembly.place(b, m, slot, next).first; load(m) } }
            placed = next
            d.preview?.let { sku -> modules.firstOrNull { it.sku == sku }?.let { preview = it; load(it) } }
        }
        // A node needs a core: start with the first one the pack places, so the board isn't bare (none on a locked base).
        if (placed.isEmpty() && "CORE" in b.slots) modules.filter { Assembly.refuse(b, it, "CORE", emptyMap()) == null }
            .minByOrNull { if (it.sku.equals("RAK4631", true)) 0 else 1 }?.let { core -> placed = mapOf("CORE" to core); load(core) }
    }
    PlatformBackHandler(pick != null || details) { if (pick != null) close() else details = false }

    if (base == null) {
        Column(modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("No pack here has a WisBlock base with slot positions yet. Open part files to look at parts one by one.", fontSize = 15.sp, color = t.text)
            AxSecondaryButton("Open part files", icon = "file", onClick = onOpenFiles)
        }
        return
    }
    val bm = baseModel
    val top = el >= 0
    val hasUnderside = base.slots.values.any { it.side == "bottom" }
    val slot = pick
    // What the board shows: the placement, with the previewed module put in (and anything it would push off taken out).
    val shown = remember(base, placed, slot, preview) {
        val p = preview
        if (slot == null || p == null) placed else runCatching { Assembly.place(base, p, slot, placed).first }.getOrDefault(placed)
    }
    val scene: PartScene? = remember(bm, shown, models.toMap()) {
        bm?.let { m -> Assembly.scene(BuilderPart(m, base), shown.mapNotNull { (s, side) -> models[side.sku]?.let { s to BuilderPart(it, side) } }.toMap()) }
    }
    val covers = remember(base, shown) { Assembly.occupancy(base, shown) }
    val markers = anchors.filter { (s, _) -> (base.slots[s]?.side == "bottom") != top }.map { (s, at) ->
        val owner = covers[s]
        val anchored = shown[s]
        ViewMarker(s, s, anchored?.sku, at, filled = anchored != null, selected = s == pick || (pick == null && s == lastPick),
            covered = owner != null && anchored == null, locked = base.previewOnly)
    }.let { list -> if (pick == null) list else list.map { m -> if (m.key == pick) ViewMarker(m.key, m.label, m.caption, m.at, m.filled, true, m.covered, m.locked, ghost = true) else m } }
    val footprints = buildList {
        if (slot != null) {
            val p = preview
            val here = placed[slot]
            if (p != null) {
                val why = Assembly.refuse(base, p, slot, placed - slot)
                Assembly.footprint(base, p, slot)?.let { add(ViewFootprint(it, if (why == null) t.accent else t.warning)) }
                // Whatever the preview would push off, hatched in amber where it sits now.
                runCatching { Assembly.place(base, p, slot, placed).second }.getOrDefault(emptyList()).forEach { sku ->
                    placed.entries.firstOrNull { it.value.sku == sku && it.key != slot }?.let { (s, m) -> Assembly.footprint(base, m, s)?.let { add(ViewFootprint(it, t.warning)) } }
                }
            } else if (here != null) Assembly.footprint(base, here, slot)?.let { add(ViewFootprint(it, t.accent)) }
            if (p == null) Assembly.coverer(base, slot, placed)?.let { (s, m) -> Assembly.footprint(base, m, s)?.let { add(ViewFootprint(it, t.warning)) } }
        }
    }
    val freeCount = base.slots.keys.count { it !in Assembly.occupancy(base, placed) }

    val saveBuild = {
        val now = nowMs(); val id = builds.newId(now)
        val lines = listOf(BuildLine(base.sku.lowercase())) + placed.entries.map { (s, m) -> BuildLine(m.sku.lowercase(), slot = s) }
        builds.save(NodeBuild(id, "${base.sku} build", lines), now)
        onSavedBuild(id)
    }

    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 760.dp
        Column(Modifier.fillMaxSize()) {
            // ---- header: the base (a menu when the packs have more than one), what's on it, and the side shown
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Column(Modifier.clip(RoundedCornerShape(8.dp)).then(if (bases.size > 1) Modifier.clickable(onClickLabel = "Choose the base board") { basesMenu = true } else Modifier)
                        .padding(vertical = 4.dp, horizontal = 2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(base.sku, style = Condensed.copy(fontSize = 26.sp, letterSpacing = 0.3.sp), color = t.text, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).testTag("builderBase"))
                            if (bases.size > 1) AxIcon("down", size = 22.dp, tint = t.text, modifier = Modifier.padding(start = 4.dp))
                        }
                        Text(if (base.previewOnly) "Look only · every slot locked" else "${placed.size} placed · $freeCount free",
                            fontSize = 13.sp, color = t.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(basesMenu, { basesMenu = false }) {
                        bases.forEach { b ->
                            DropdownMenuItem(text = { Text(if (b.previewOnly) "${b.sku} (look only)" else b.sku, fontWeight = if (b.sku == base.sku) FontWeight.Bold else null) },
                                onClick = { basesMenu = false; baseSku = b.sku })
                        }
                    }
                }
                AxTag(if (top) "Top side" else "Underside", color = t.accent)
                Box {
                    Box(Modifier.size(48.dp).clickable(onClickLabel = "More") { menu = true }, contentAlignment = Alignment.Center) {
                        AxIcon("more", size = 24.dp, tint = t.text, contentDescription = "More")
                    }
                    DropdownMenu(menu, { menu = false }) {
                        if (!wide) DropdownMenuItem(text = { Text(if (details) "Hide details" else "Details and checks") },
                            onClick = { menu = false; val open = !details; close(); details = open })
                        DropdownMenuItem(text = { Text("Save as a build") }, onClick = { menu = false; saveBuild() })
                        if (viewInAr != null && scene != null) DropdownMenuItem(text = { Text("View in AR") },
                            onClick = { menu = false; message = viewInAr("WisBlock build", GlbWriter.write(scene, "WisBlock build")) })
                        if (placed.isNotEmpty()) DropdownMenuItem(text = { Text("Clear the board") }, onClick = { menu = false; placed = emptyMap(); close() })
                        DropdownMenuItem(text = { Text("Open part files") }, onClick = { menu = false; onOpenFiles() })
                    }
                }
            }
            message?.let { Text(it, fontSize = 13.sp, color = t.alertText, modifier = Modifier.padding(bottom = 4.dp)) }

            val view: @Composable (Modifier) -> Unit = { m ->
                BoardView(t, m, scene, base.sku, az, el, dragging, markers, footprints, hasUnderside, top,
                    onDrag = { dx, dy -> az -= dx * 0.4; el = (el + dy * 0.4).coerceIn(-89.0, 89.0) }, onDragging = { dragging = it },
                    onTap = { s -> if (s == pick) close() else { pick = s; details = false } },
                    onFlip = { el = if (top) -homeEl else homeEl }, onReset = { az = homeAz; el = if (top) homeEl else -homeEl })
            }
            val picker: @Composable (Modifier) -> Unit = { m ->
                if (slot != null) SlotSheet(t, lib, base, slot, modules, placed, unplaced, phone && !wide, preview, m,
                    onPreview = { mod -> preview = if (preview?.sku == mod.sku) null else mod.also { load(it) } },
                    onPlace = { mod ->
                        val (next, off) = Assembly.place(base, mod, slot, placed)
                        placed = next; load(mod); preview = null
                        message = if (off.isEmpty()) null else "Took ${off.joinToString(" and ")} off to make room for ${mod.sku} in $slot."
                    },
                    onRemove = { anchor -> placed = placed - anchor; preview = null },
                    onClose = { close() })
            }
            if (wide) Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                view(Modifier.weight(1f).fillMaxHeight())
                Box(Modifier.width(380.dp).fillMaxHeight()) {
                    if (slot != null) picker(Modifier.fillMaxSize())
                    else SlotReview(t, base, placed, Modifier.fillMaxSize(), onPick = { pick = it }, onSave = saveBuild)
                }
            } else if (slot != null) {
                // The board stays in view above the list, re-fitted to the space that is left.
                view(Modifier.fillMaxWidth().weight(0.4f))
                picker(Modifier.fillMaxWidth().weight(0.6f))
            } else if (details) {
                view(Modifier.fillMaxWidth().weight(0.42f))
                Spacer(Modifier.height(8.dp))
                SlotReview(t, base, placed, Modifier.fillMaxWidth().weight(0.58f), onPick = { pick = it; details = false }, onSave = saveBuild,
                    onClose = { details = false })
            } else {
                view(Modifier.fillMaxWidth().weight(1f))
                Text(if (base.previewOnly) "This board is for looking at only: every slot is locked until its revision is checked."
                    else "Tap a circle to choose what goes in that slot. Positions are estimates from the pack.",
                    fontSize = 13.sp, color = t.secondary, modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AxSecondaryButton("Details", Modifier.weight(0.8f), icon = "list") { details = true }
                    AxPrimaryButton("Save build", Modifier.weight(1.2f), icon = "save", enabled = placed.isNotEmpty(), onClick = saveBuild)
                }
            }
        }
    }
}

/** The board on Astra's gridded panel, with the side key and a reset button over its corners. */
@Composable
private fun BoardView(t: AxTokens, modifier: Modifier, scene: PartScene?, sku: String, az: Double, el: Double, dragging: Boolean,
                      markers: List<ViewMarker>, footprints: List<ViewFootprint>, hasUnderside: Boolean, top: Boolean,
                      onDrag: (Float, Float) -> Unit, onDragging: (Boolean) -> Unit, onTap: (String) -> Unit, onFlip: () -> Unit, onReset: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val grid = t.divider.copy(alpha = if (t.dark) 0.45f else 0.35f)
    Box(modifier.clip(shape).background(t.panel).border(t.outlineWidth.dp, t.stroke.copy(alpha = if (t.dark) 0.75f else 1f), shape).drawBehind {
        // the pack's diagonal grid behind the board
        val step = 28.dp.toPx()
        var x = -size.height
        while (x < size.width) {
            drawLine(grid, Offset(x, size.height), Offset(x + size.height, 0f), 1f)
            drawLine(grid, Offset(x, 0f), Offset(x + size.height, size.height), 1f)
            x += step
        }
    }) {
        if (scene != null) PartViewport(scene, az, el, dragging, gizmoMm = 0.0, onDrag = onDrag, onDragging = onDragging,
            modifier = Modifier.fillMaxSize().padding(top = 56.dp).testTag("slotAssemblyView"), markers = markers, onTapMarker = onTap, fitToView = true,
            background = t.panel.copy(alpha = 0f).toArgb(), footprints = footprints,
            markerColors = MarkerColors(accent = t.accent, onAccent = t.primaryText, ring = t.text, face = t.canvas, dim = t.stroke,
                tagFill = t.raised.copy(alpha = 0.94f), tagText = t.text))
        else Text("Loading $sku…", fontSize = 15.sp, color = t.secondary, modifier = Modifier.padding(14.dp))
        if (hasUnderside) Box(Modifier.align(Alignment.TopStart).padding(8.dp)) {
            OverlayKey(t, if (top) "Show underside" else "Show top side", "layers", onFlip)
        }
        Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) { OverlayKey(t, null, "aim", onReset, label = "Reset view") }
    }
}

/** A small key over the board (Astra's map rail style): an icon, with words when [text] is given. */
@Composable
private fun OverlayKey(t: AxTokens, text: String?, icon: String, onClick: () -> Unit, label: String? = text) {
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.heightIn(min = 44.dp).widthIn(min = 44.dp).clip(shape).background(t.raised.copy(alpha = 0.94f)).border(t.outlineWidth.dp, t.stroke, shape)
        .clickable(onClickLabel = label ?: text, onClick = onClick).padding(horizontal = if (text != null) 12.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        AxIcon(icon, size = 20.dp, tint = t.text, contentDescription = if (text == null) label else null)
        if (text != null) { Spacer(Modifier.width(6.dp)); Text(text, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1) }
    }
}

/**
 * Every slot of the base with what is in it (W07's slot review): installed, covered by a module in another slot, locked or
 * empty. Tapping one opens its list. Below it, the pack's notes and the estimate warning.
 */
@Composable
private fun SlotReview(t: AxTokens, base: PartSidecar, placed: Map<String, PartSidecar>, modifier: Modifier, onPick: (String) -> Unit,
                       onSave: () -> Unit, onClose: (() -> Unit)? = null) {
    val covers = Assembly.occupancy(base, placed)
    val order = base.slots.keys.sortedWith(compareBy({ it != "CORE" }, { base.slots[it]?.side == "bottom" }, { it }))
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AxPanel {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                AxIcon("board", size = 22.dp, tint = t.accent)
                Spacer(Modifier.width(10.dp))
                Text("Slot review", style = Condensed.copy(fontSize = 21.sp), color = t.text, modifier = Modifier.weight(1f), maxLines = 1)
                Text("Estimated fit", fontSize = 13.sp, color = t.secondary, maxLines = 1, modifier = Modifier.padding(end = if (onClose == null) 10.dp else 0.dp))
                if (onClose != null) Box(Modifier.size(48.dp).clickable(onClickLabel = "Close", onClick = onClose), contentAlignment = Alignment.Center) {
                    AxIcon("close", size = 22.dp, tint = t.text, contentDescription = "Close")
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(t.divider))
            order.forEachIndexed { i, s ->
                val anchored = placed[s]
                val owner = covers[s]
                val (value, color) = when {
                    base.previewOnly -> "Locked" to t.secondary
                    anchored != null -> anchored.sku to t.text
                    owner != null -> "Covered by $owner" to t.warning
                    else -> "Empty" to t.secondary
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = "Slot $s") { onPick(s) }.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Slot $s", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = t.text)
                        Text(if (base.slots[s]?.side == "bottom") "Underside" else "Top side", fontSize = 12.sp, color = t.secondary)
                    }
                    Text(value, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 200.dp).padding(start = 8.dp))
                    AxIcon("right", size = 18.dp, tint = t.secondary, modifier = Modifier.padding(start = 6.dp))
                }
                if (i < order.size - 1) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(t.divider))
            }
        }
        AxNotice("Estimated placement", "Positions come from the pack. Fit, wiring and power are not checked here.", icon = "cube")
        val notes = Assembly.notes(base, placed)
        if (notes.isNotEmpty()) AxPanel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("NOTES", style = axLabel(13.sp), color = t.secondary)
                notes.forEach { Text(it, fontSize = 14.sp, color = t.text) }
            }
        }
        AxPrimaryButton("Save build", Modifier.fillMaxWidth(), icon = "save", enabled = placed.isNotEmpty(), onClick = onSave)
    }
}

/**
 * One slot's list (pack 14 frame 02, Windows frame 04): the module in it now pinned at the top, a search field when the list
 * is long, the modules that fit grouped as the pack groups them and, grayed with the reason, those that are locked or would
 * clash. Tapping a row previews it on the board; the bar at the foot places it. Escape (or Back) closes the sheet.
 */
@Composable
private fun SlotSheet(t: AxTokens, lib: BuilderLibrary, base: PartSidecar, slot: String, modules: List<PartSidecar>, placed: Map<String, PartSidecar>,
                      unplaced: List<HwItem>, sheet: Boolean, preview: PartSidecar?, modifier: Modifier,
                      onPreview: (PartSidecar) -> Unit, onPlace: (PartSidecar) -> Unit, onRemove: (String) -> Unit, onClose: () -> Unit) {
    var filter by remember(slot, base.sku) { mutableStateOf("") }
    val choices = remember(slot, placed, modules, base) { Assembly.choices(base, modules, slot, placed) }
    val here = placed[slot]
    // A module anchored in another slot that also covers this one: name it and offer to take it off.
    val coverer = Assembly.coverer(base, slot, placed)
    val listed = choices.filter { c -> c.module.sku != here?.sku }.filter { c ->
        filter.isBlank() || c.module.sku.contains(filter, true) || c.module.name.contains(filter, true) ||
            (lib.catalog[c.module.sku.lowercase()]?.summary?.contains(filter, true) == true)
    }
    val groups = listed.groupBy { groupOf(lib.catalog[it.module.sku.lowercase()]) }.toList().sortedBy { it.first }
    val noData = unplaced.filter { (slot == "CORE") == (it.category == HwCategory.CORE) }
    val focus = remember { FocusRequester() }
    val searchable = choices.size > 8
    LaunchedEffect(slot, base.sku) { if (!sheet && searchable) runCatching { focus.requestFocus() } }
    val kind = base.slots[slot]?.slotType?.takeIf { it.isNotBlank() && it != "base" }?.replace('-', ' ')
    val shape = if (sheet) RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp) else RoundedCornerShape(10.dp)
    Column(modifier.testTag("slotPicker").clip(shape).background(t.panel).border(t.outlineWidth.dp, t.stroke.copy(alpha = if (t.dark) 0.75f else 1f), shape)
        .onPreviewKeyEvent { if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) { onClose(); true } else false }) {
        if (sheet) Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(t.stroke))
        }
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (kind != null) "SLOT $slot  /  ${kind.uppercase()}" else "SLOT $slot", style = Condensed.copy(fontSize = 23.sp, letterSpacing = 0.4.sp),
                    color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${if (base.slots[slot]?.side == "bottom") "Underside" else "Top side"} · ${choices.count { it.fits }} of ${choices.size} fit",
                    fontSize = 13.sp, color = t.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(48.dp).clickable(onClickLabel = "Close", onClick = onClose), contentAlignment = Alignment.Center) {
                AxIcon("close", size = 24.dp, tint = t.text, contentDescription = "Close")
            }
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (here != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { ChoiceRow(t, lib, Assembly.Choice(here, null), current = true, previewing = false) {} }
                    if (preview == null) Box(Modifier.size(48.dp).clickable(onClickLabel = "Remove ${here.sku}") { onRemove(slot) }, contentAlignment = Alignment.Center) {
                        AxIcon("delete", size = 22.dp, tint = t.text, contentDescription = "Remove ${here.sku}")
                    }
                }
            } else if (coverer != null) {
                AxNotice("Slot $slot is covered", "${coverer.second.sku} in ${coverer.first} also covers $slot. Take it off to free both slots.")
                AxSecondaryButton("Take off ${coverer.second.sku}", Modifier.fillMaxWidth(), icon = "minus") { onRemove(coverer.first) }
            }
            if (searchable) SearchField(t, filter, { filter = it }, Modifier.fillMaxWidth().focusRequester(focus))
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp)) {
            for ((group, list) in groups) {
                item(key = "g-$group") { AxSection(group, modifier = Modifier.padding(top = 6.dp)) }
                items(list, key = { it.module.sku }) { c -> ChoiceRow(t, lib, c, current = false, previewing = preview?.sku == c.module.sku) { onPreview(c.module) } }
            }
            if (listed.isEmpty()) item {
                Text(when {
                    filter.isNotBlank() -> "Nothing matches \"$filter\"."
                    here != null -> "Nothing else in your packs goes in slot $slot on ${base.sku}."
                    else -> "Nothing in your packs goes in slot $slot on ${base.sku}."
                }, fontSize = 14.sp, color = t.secondary, modifier = Modifier.padding(vertical = 10.dp))
            }
            if (noData.isNotEmpty() && filter.isBlank()) item(key = "nodata") {
                Text("Not on a WisBlock slot: ${noData.joinToString { it.model }}. These connect by header or cable, so they're in the catalog but not on the board.",
                    fontSize = 13.sp, color = t.secondary, modifier = Modifier.padding(vertical = 12.dp))
            }
        }
        if (preview != null) PreviewBar(t, base, slot, preview, placed, onPlace = { onPlace(preview) }, onCancel = { onPreview(preview) })
    }
}

/**
 * The foot of the sheet while a module is previewed: what Place will do (and what it would take off), or why it can't go
 * in. Nothing on the board changes until Place.
 */
@Composable
private fun PreviewBar(t: AxTokens, base: PartSidecar, slot: String, module: PartSidecar, placed: Map<String, PartSidecar>,
                       onPlace: () -> Unit, onCancel: () -> Unit) {
    val locked = base.locked["$slot|${module.sku}"] ?: if (base.previewOnly) "${base.sku} is for looking at only" else null
    val bumped = remember(base, module, slot, placed) { runCatching { Assembly.place(base, module, slot, placed).second }.getOrDefault(emptyList()) }
    val replaces = placed[slot]?.takeIf { it.sku != module.sku }
    val others = bumped.filter { it != replaces?.sku }
    Column(Modifier.fillMaxWidth().background(t.raised).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            locked != null -> AxNotice("${module.sku} is locked in $slot", locked, icon = "lock")
            others.isNotEmpty() -> AxNotice("Takes the place of ${others.joinToString(" and ")}",
                "${module.sku} in $slot needs the space ${others.joinToString(" and ")} uses. Place takes ${if (others.size > 1) "them" else "it"} off.")
            else -> Text(buildString {
                append("Previewing ${module.sku} in slot $slot")
                if (replaces != null) append(", in place of ${replaces.sku}")
                append(". Nothing changes until you place it.")
            }, fontSize = 14.sp, color = t.text)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AxSecondaryButton("Cancel", Modifier.weight(if (locked != null) 1f else 0.8f), onClick = onCancel)
            if (locked == null) AxPrimaryButton(if (others.isNotEmpty()) "Take off and place" else "Place ${module.sku}", Modifier.weight(1.25f), icon = "plus", onClick = onPlace)
        }
    }
}

/** The search field pinned above a long list, in the pack's style (a magnifier and an outlined 48 dp box). */
@Composable
private fun SearchField(t: AxTokens, value: String, onChange: (String) -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.heightIn(min = 48.dp).clip(shape).background(t.canvas).border(t.outlineWidth.dp, t.stroke, shape).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AxIcon("search", size = 20.dp, tint = t.secondary)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
            if (value.isEmpty()) Text("Search modules or SKU", fontSize = 15.sp, color = t.secondary, maxLines = 1)
            BasicTextField(value, onChange, singleLine = true, textStyle = TextStyle(fontSize = 15.sp, color = t.text), cursorBrush = SolidColor(t.accent),
                modifier = Modifier.fillMaxWidth().testTag("slotSearch"))
        }
        if (value.isNotEmpty()) Box(Modifier.size(40.dp).clickable(onClickLabel = "Clear search") { onChange("") }, contentAlignment = Alignment.Center) {
            AxIcon("close", size = 18.dp, tint = t.secondary)
        }
    }
}

@Composable
private fun ChoiceRow(t: AxTokens, lib: BuilderLibrary, c: Assembly.Choice, current: Boolean, previewing: Boolean, onTap: () -> Unit) {
    val item = lib.catalog[c.module.sku.lowercase()]
    var img by remember(c.module.sku) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(c.module.sku) { if (item?.icon != null) img = withContext(Dispatchers.Default) { lib.icon(item)?.let { decodeImage(it) } } }
    val lit = c.fits || current
    val shape = RoundedCornerShape(8.dp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 2.dp).clip(shape)
            .then(if (current || previewing) Modifier.background(t.selectedSurface).border(1.dp, (if (previewing && !c.fits) t.warning else t.accent).copy(alpha = 0.7f), shape) else Modifier)
            .clickable(enabled = !current, onClickLabel = if (c.fits) "Preview ${c.module.sku}" else "Why ${c.module.sku} can't go here", onClick = onTap)
            .padding(horizontal = 8.dp, vertical = 6.dp)) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)).background(t.raised).alpha(if (lit) 1f else 0.5f), contentAlignment = Alignment.Center) {
            img?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
        }
        Column(Modifier.weight(1f).alpha(if (lit) 1f else 0.75f)) {
            Text(item?.summary?.takeIf { it.isNotBlank() } ?: c.module.name.ifBlank { c.module.sku }, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                color = t.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (c.reason != null && !current) "${c.module.sku} · ${c.reason}" else c.module.sku, fontSize = 13.sp,
                color = if (lit) t.secondary else t.alertText, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        when {
            current -> AxTag("Installed")
            c.fits -> AxIcon(if (previewing) "check" else "plus", size = 22.dp, tint = t.accent)
            else -> AxIcon("lock", size = 20.dp, tint = t.secondary)
        }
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
