@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package meshsurvey.ui.builder

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.hardware.HwCategory
import meshsurvey.core.hardware.HwItem
import meshsurvey.core.hardware.HwVisuals
import meshsurvey.core.hardware.PartScene
import meshsurvey.core.hardware.VisualLevel
import meshsurvey.ui.Pal
import meshsurvey.ui.PickedFile
import meshsurvey.ui.decodeImage

/** Plain words shown under every affiliate link. */
const val AFFILIATE_DISCLOSURE = "Affiliate link: the app's maker may earn a commission if you buy through it. It doesn't change the price, " +
    "and the builder lists and compares parts the same way whether or not they have one."

/** The catalog: search and filter every part on this device, then open one to see its figures and its shape at each level. */
@Composable
fun CatalogTab(lib: BuilderLibrary, version: Int, phone: Boolean, onAddToBuild: ((HwItem) -> Unit)?, modifier: Modifier,
               viewInAr: ((String, ByteArray) -> String?)? = null) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<HwCategory?>(null) }
    var open by remember { mutableStateOf<HwItem?>(null) }
    val shown = remember(version, query, category) { lib.catalog.search(query, category) }
    val o = open
    if (o != null) { CatalogDetail(lib, o, phone, onAddToBuild, viewInAr, { open = null }, modifier); return }
    Column(modifier) {
        OutlinedTextField(query, { query = it }, label = { Text("Search parts") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(category == null, { category = null }, { Text("All") })
            lib.catalog.categories.forEach { c -> FilterChip(category == c, { category = if (category == c) null else c }, { Text(c.label) }) }
        }
        Text("${shown.size} of ${lib.catalog.items.size} parts", fontSize = 12.sp, color = Pal.muted)
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            shown.forEach { item ->
                Row(Modifier.fillMaxWidth().clickable { open = item }.heightIn(min = 48.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ItemIcon(lib, item)
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(item.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(listOf(item.category.label, item.summary).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = Pal.muted, maxLines = 2)
                    }
                    if (item.links.any { it.affiliate }) Text("Affiliate", fontSize = 11.sp, color = Pal.muted)
                }
                HorizontalDivider()
            }
            if (shown.isEmpty()) Text("Nothing matches. Try fewer words, or another kind.", fontSize = 13.sp, modifier = Modifier.padding(8.dp))
        }
    }
}

@Composable
private fun ItemIcon(lib: BuilderLibrary, item: HwItem) {
    var img by remember(item.id, item.icon) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(item.id, item.icon) { if (item.icon != null) img = withContext(Dispatchers.Default) { lib.icon(item)?.let { decodeImage(it) } } }
    val i = img
    if (i != null) Image(i, contentDescription = null, modifier = Modifier.size(40.dp))
    else Text(item.category.label.take(1), fontSize = 18.sp, color = Pal.muted, modifier = Modifier.size(40.dp).padding(top = 8.dp, start = 12.dp))
}

@Composable
private fun CatalogDetail(lib: BuilderLibrary, item: HwItem, phone: Boolean, onAddToBuild: ((HwItem) -> Unit)?,
                          viewInAr: ((String, ByteArray) -> String?)?, onBack: () -> Unit, modifier: Modifier) {
    var arNote by remember(item.id) { mutableStateOf<String?>(null) }
    var level by remember(item.id) { mutableStateOf(VisualLevel.POPULATED) }
    var scene by remember(item.id) { mutableStateOf<PartScene?>(null) }
    var fromModel by remember(item.id) { mutableStateOf(false) }
    var az by remember { mutableStateOf(35.0) }
    var el by remember { mutableStateOf(30.0) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(item.id, level) {
        val m = lib.model(item, level)
        scene = withContext(Dispatchers.Default) {
            if (m != null) PartScene().apply {
                val o = m.second.offsetMm
                add(m.first, m.second.scaleToMeters, (m.second.rotationDeg?.getOrNull(1) ?: 0.0).toInt(),
                    doubleArrayOf((o?.get(0) ?: 0.0) / 1000, (o?.get(1) ?: 0.0) / 1000, (o?.get(2) ?: 0.0) / 1000))
            } else HwVisuals.placeholder(item, level)
        }
        fromModel = m != null
    }
    val uri = LocalUriHandler.current
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("Back to catalog") }
            if (onAddToBuild != null) OutlinedButton(onClick = { onAddToBuild(item) }) { Text("Add to build") }
            if (viewInAr != null) TextButton(onClick = {
                val s = scene ?: return@TextButton
                arNote = viewInAr(item.name, meshsurvey.core.hardware.GlbWriter.write(s, item.name)) ?: "Pick an AR viewer to place it at real size."
            }) { Text("View in AR") }
        }
        arNote?.let { Text(it, fontSize = 12.sp) }
        Text(item.name, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(listOf(item.category.label, lib.sourceLabel(item.source)).joinToString(" · "), fontSize = 12.sp, color = Pal.muted)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VisualLevel.entries.forEach { l -> FilterChip(level == l, { level = l }, { Text(l.label + if (item.assets.containsKey(l)) " ●" else "") }) }
        }
        val sc = scene
        if (sc != null) PartViewport(sc, az, el, dragging, gizmoMm = 10.0,
            onDrag = { dx, dy -> az -= dx * 0.4; el = (el + dy * 0.4).coerceIn(-89.0, 89.0) }, onDragging = { dragging = it },
            modifier = Modifier.fillMaxWidth().weight(1f))
        else Text("Drawing…", fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(if (fromModel) "Model from ${lib.sourceLabel(item.assets[level]?.pack ?: item.source)}." else
            "Plain shape: no model for this level yet." + (HwVisuals.placeholderNote(item)?.let { " $it." } ?: ""), fontSize = 11.sp, color = Pal.muted)
        Column(Modifier.fillMaxWidth().heightIn(max = if (phone) 220.dp else 300.dp).verticalScroll(rememberScrollState())) {
            if (item.summary.isNotBlank()) Text(item.summary, fontSize = 13.sp)
            facts(item).forEach { (k, v) ->
                Row { Text("$k: ", fontSize = 12.sp, fontWeight = FontWeight.Bold); Text(v ?: "not filled in", fontSize = 12.sp, color = if (v == null) Pal.muted else androidx.compose.material3.MaterialTheme.colorScheme.onSurface) }
            }
            if (item.notes.isNotBlank()) Text(item.notes, fontSize = 12.sp, color = Pal.muted)
            Text("Figures differ by revision and firmware; check the maker's page before you buy or plan with them.", fontSize = 11.sp, color = Pal.muted)
            item.links.forEach { l ->
                TextButton(onClick = { runCatching { uri.openUri(l.url) } }) { Text(l.label + if (l.affiliate) " (affiliate link)" else "") }
            }
            if (item.links.any { it.affiliate }) Text(AFFILIATE_DISCLOSURE, fontSize = 11.sp, color = Pal.muted)
        }
    }
}

private fun n(d: Double) = if (d == kotlin.math.floor(d)) d.toLong().toString() else ((d * 100).toLong() / 100.0).toString()

/** The figures shown for a part, with null meaning "not filled in". Only kinds that matter for the part's category are listed. */
fun facts(i: HwItem): List<Pair<String, String?>> = buildList {
    add("Maker" to i.manufacturer.ifBlank { null })
    add("Revision" to i.revision)
    add("Size" to i.sizeMm?.let { s -> s.joinToString(" × ") { n(it) } + " mm" + if (s.size < 3) " (height not filled in)" else "" })
    add("Weight" to i.massG?.let { "${n(it)} g" })
    val board = i.category in setOf(HwCategory.CORE, HwCategory.DEVICE, HwCategory.HANDHELD, HwCategory.SOLAR_REPEATER, HwCategory.DEV_BOARD, HwCategory.TRANSCEIVER)
    if (board || i.radio != null) add("Radio" to i.radio?.let { r -> listOfNotNull(r.chip.ifBlank { null }, r.maxTxDbm?.let { "up to ${n(it)} dBm at the chip" },
        r.bandsMhz.takeIf { it.isNotEmpty() }?.joinToString("/", postfix = " MHz")).joinToString(", ") })
    if (board || i.power != null) add("Power" to i.power?.let { p -> listOfNotNull(p.listenMa?.let { "listening ${n(it)} mA" }, p.txExtraMa?.let { "+${n(it)} mA sending" },
        p.sleepMa?.let { "sleep ${n(it)} mA" }, p.gpsMa?.let { "GPS ${n(it)} mA" }, p.screenMa?.let { "screen ${n(it)} mA" }, p.inputVolts).joinToString(", ").ifBlank { null } })
    if (i.category == HwCategory.ANTENNA || i.antenna != null) add("Antenna" to i.antenna?.let { a -> listOfNotNull(a.gainDbi?.let { "${n(it)} dBi" }, a.kind, a.bandMhz?.let { "$it MHz" }, a.connector,
        a.beamV?.let { "beam ${a.beamH?.let { h -> n(h) } ?: "360"}° across, ${n(it)}° up and down" }, a.downtiltDeg?.let { "tilted ${n(it)}° down" }).joinToString(", ") })
    i.feedline?.let { add("Cable" to it.coax) }
    if (i.category == HwCategory.BATTERY || i.battery != null) add("Battery" to i.battery?.let { "${n(it.mah)} mAh at ${n(it.volts)} V, ${it.chemistry}" })
    if (i.category == HwCategory.SOLAR_PANEL || i.solar != null) add("Panel" to i.solar?.let { s -> "${n(s.watts)} W" + (s.volts?.let { " at ${n(it)} V" } ?: "") })
    if (i.category == HwCategory.CHARGER || i.charger != null) add("Charger" to i.charger?.let { "${it.kind}, about ${(it.efficiency * 100).toInt()} % reaches the battery" })
    if (board || i.firmware.isNotEmpty()) add("Firmware listed" to i.firmware.takeIf { it.isNotEmpty() }?.joinToString(", "))
    if (i.fitsWith.isNotEmpty()) add("Fits" to i.fitsWith.joinToString(", "))
    if (i.connectors.isNotEmpty()) add("Connectors" to i.connectors.joinToString(", ") { "${it.name} (${it.kind})" })
    if (i.mounts.isNotEmpty()) add("Mounting points" to i.mounts.joinToString(", ") { it.name })
    add("Price" to i.costUsd?.let { "$${n(it)}" + (i.costNote?.let { " ($it)" } ?: "") })
}

/** Hardware packs and the user's own hardware file: import, remove, export, and what went wrong with any pack. */
@Composable
fun PacksTab(lib: BuilderLibrary, pickFiles: ((List<PickedFile>) -> Unit) -> Unit, saveText: (String, String) -> Unit,
             onChanged: () -> Unit, modifier: Modifier, stepImport: StepImportSupport? = null, todayText: () -> String = { "" }) {
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<String?>(null) }
    val store = lib.packStore
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Hardware packs", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text("A pack adds parts, models and pictures without updating the app. Packs are checked, kept on this device only and never " +
            "run anything. Pick a pack's .zip, or all its files at once.", fontSize = 12.sp)
        if (store == null) Text("This device can't keep packs.", fontSize = 12.sp, color = Pal.bad) else {
            Text("Kept in ${store.folderHint}. On a computer you can also copy a pack folder in there.", fontSize = 11.sp, color = Pal.muted)
            OutlinedButton(enabled = !busy, onClick = {
                pickFiles { files ->
                    if (files.isEmpty()) return@pickFiles
                    busy = true
                    scope.launch {
                        message = runCatching { store.install(files) }.fold({ r ->
                            listOf(when { r.unchanged -> "${r.pack.name} is already kept here; nothing changed."
                                r.replacedVersion -> "Updated ${r.pack.name}: ${r.pack.items.size} parts."
                                else -> "Added ${r.pack.name}: ${r.pack.items.size} parts." }) +
                                (if (!r.pack.checked) listOf("Its files had no checksums to check.") else emptyList()) + r.pack.notes
                        }, { e -> listOf("Not added: ${e.message ?: e}", "Any pack already kept here is unchanged.") })
                        busy = false; onChanged()
                    }
                }
            }) { Text(if (busy) "Checking…" else "Import a pack") }
            message.forEach { Text(it, fontSize = 12.sp) }
            lib.packs.forEach { p ->
                HorizontalDivider()
                Text(p.name, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(listOfNotNull("${p.items.size} parts", p.sidecars.size.takeIf { it > 0 }?.let { "$it with slot layouts" },
                    if (p.checked) "files checked" else "no checksums", if (p.deviceOnly) "device only" else null).joinToString(" · "), fontSize = 12.sp, color = Pal.muted)
                if (lib.isBuiltIn(p)) Text("Comes with the app. Importing this pack again takes its place.", fontSize = 12.sp, color = Pal.muted)
                else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (confirmRemove == p.id) {
                        OutlinedButton(onClick = { scope.launch { store.remove(p.id); confirmRemove = null; onChanged() } }) { Text("Remove it") }
                        TextButton(onClick = { confirmRemove = null }) { Text("Keep") }
                    } else TextButton(onClick = { confirmRemove = p.id }) { Text("Remove") }
                }
            }
            lib.problems.forEach { Text(it, fontSize = 12.sp, color = Pal.bad) }
            if (stepImport != null) {
                HorizontalDivider()
                StepImportSection(stepImport, store, pickFiles, todayText, onChanged)
            }
        }
        HorizontalDivider()
        Text("Your hardware file", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text("Your own parts, in the same JSON as packs, without models. ${lib.userItems.size} parts so far. An entry with the same id as " +
            "another part adds to it.", fontSize = 12.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = {
                pickFiles { files ->
                    val f = files.firstOrNull { it.name.endsWith(".json", true) } ?: return@pickFiles
                    val r = lib.importUserFile(f.read().decodeToString())
                    message = listOf("Read ${r.items.size} parts from ${f.name}.") + r.problems.take(8)
                    onChanged()
                }
            }) { Text("Add from a file") }
            OutlinedButton(onClick = { saveText("my-hardware.json", lib.exportUserFile()) }) { Text("Save my file") }
            OutlinedButton(onClick = { saveText("hardware-template.json", BuilderLibrary.TEMPLATE) }) { Text("Save a template") }
            if (lib.userItems.isNotEmpty()) TextButton(onClick = { lib.clearUserFile(); onChanged() }) { Text("Clear my file") }
        }
    }
}

