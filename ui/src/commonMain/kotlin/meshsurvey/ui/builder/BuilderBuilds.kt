@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package meshsurvey.ui.builder

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import meshsurvey.core.hardware.BuildExtras
import meshsurvey.core.hardware.BuildPerformance
import meshsurvey.core.hardware.Inventory
import meshsurvey.core.hardware.BuildScene
import meshsurvey.core.hardware.GlbWriter
import meshsurvey.core.hardware.NodeBuild
import meshsurvey.core.hardware.NodeBuilds
import meshsurvey.core.hardware.PartScene
import meshsurvey.core.hardware.VisualLevel
import meshsurvey.core.model.EquipmentProfile
import meshsurvey.core.plan.SolarPlan
import meshsurvey.core.store.SqlStore
import meshsurvey.ui.Pal
import kotlin.math.abs
import kotlin.math.roundToLong

/** Builds kept in the database, shared by the tabs so the catalog can add parts to the open build. */
class BuildsState(private val store: SqlStore) {
    var builds by mutableStateOf(NodeBuilds.decode(store.getMeta(NodeBuilds.META_KEY)))
        private set
    var openId by mutableStateOf<String?>(null)
    val open: NodeBuild? get() = builds.firstOrNull { it.id == openId }

    fun save(b: NodeBuild, nowMs: Long) {
        builds = NodeBuilds.upsert(builds, b.copy(updatedMs = nowMs, createdMs = if (b.createdMs == 0L) nowMs else b.createdMs))
        store.setMeta(NodeBuilds.META_KEY, NodeBuilds.encode(builds))
    }

    fun delete(id: String) {
        builds = builds.filterNot { it.id == id }
        store.setMeta(NodeBuilds.META_KEY, NodeBuilds.encode(builds))
        if (openId == id) openId = null
    }

    fun newId(nowMs: Long): String = "b" + nowMs.toString(36) + (builds.size + 1)

    var owned by mutableStateOf(Inventory.decode(store.getMeta(Inventory.META_KEY)))
        private set
    fun setOwned(id: String, n: Int) {
        owned = if (n <= 0) owned - id else owned + (id to n.coerceAtMost(999))
        store.setMeta(Inventory.META_KEY, Inventory.encode(owned))
    }

    /** Adds builds from a file; clashing ids get new ones. Returns how many were read. */
    fun importFile(text: String, nowMs: Long): Int {
        val (merged, n) = NodeBuilds.importFile(builds, text) { i -> "b" + nowMs.toString(36) + "i" + i }
        builds = merged
        store.setMeta(NodeBuilds.META_KEY, NodeBuilds.encode(builds))
        return n
    }
}

private fun num(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
private fun show(d: Double?): String = when {
    d == null -> ""
    abs(d - d.roundToLong()) < 1e-9 -> d.roundToLong().toString()
    abs(d) >= 100 -> d.roundToLong().toString()
    abs(d) >= 10 -> ((d * 10).roundToLong() / 10.0).toString()
    else -> ((d * 100).roundToLong() / 100.0).toString()
}

/** A figure as a line: value and unit, or what it still needs. */
private fun figureText(f: BuildPerformance.Figure): String =
    f.value?.takeIf { it.isFinite() }?.let { "${show(it)} ${f.unit}" } ?: ("not known" + (f.missing.firstOrNull()?.let { ", needs $it" } ?: ""))

/**
 * My builds: virtual nodes made of catalog parts, with power, solar, antenna and cost estimates, a real-size picture, a
 * comparison with another build, and a way to use a build as an equipment profile for link checks and the planner.
 */
@Composable
fun BuildsTab(lib: BuilderLibrary, state: BuildsState, version: Int, phone: Boolean, nowMs: () -> Long,
              onAddParts: () -> Unit, saveProfile: (EquipmentProfile) -> Unit, saveBytes: (String, ByteArray) -> Unit,
              viewInAr: ((String, ByteArray) -> String?)?, modifier: Modifier,
              saveText: (String, String) -> Unit = { _, _ -> }, pickFiles: ((List<meshsurvey.ui.PickedFile>) -> Unit) -> Unit = { it(emptyList()) }) {
    val b = state.open
    if (b == null) { BuildList(lib, state, version, nowMs, saveText, pickFiles, modifier); return }
    BuildDetail(lib, state, b, version, phone, nowMs, onAddParts, saveProfile, saveBytes, viewInAr, saveText, modifier)
}

@Composable
private fun BuildList(lib: BuilderLibrary, state: BuildsState, version: Int, nowMs: () -> Long, saveText: (String, String) -> Unit,
                      pickFiles: ((List<meshsurvey.ui.PickedFile>) -> Unit) -> Unit, modifier: Modifier) {
    var confirm by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("A build is a node made of catalog parts. It estimates power, battery and solar, the antenna side and cost, and " +
            "draws the parts at real size. Estimates are models from rough figures, never measurements.", fontSize = 12.sp)
        Button(onClick = {
            val id = state.newId(nowMs())
            state.save(NodeBuild(id, "Build ${state.builds.size + 1}"), nowMs()); state.openId = id
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text("New build") }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (state.builds.isNotEmpty()) OutlinedButton(onClick = { saveText("node-builds.json", NodeBuilds.encode(state.builds)) }) { Text("Save builds to a file") }
            OutlinedButton(onClick = {
                pickFiles { files ->
                    val f = files.firstOrNull { it.name.endsWith(".json", true) } ?: return@pickFiles
                    val n = state.importFile(f.read().decodeToString(), nowMs())
                    note = if (n == 0) "No builds found in ${f.name}." else "Added $n builds from ${f.name}. Parts not in this device's catalog show as unknown until their pack is added."
                }
            }) { Text("Add builds from a file") }
        }
        val scope = rememberCoroutineScope()
        val examples = remember(version) { lib.packs.firstOrNull { "telemetry/builds.json" in it.files } }
        if (examples != null) OutlinedButton(onClick = {
            scope.launch {
                val text = lib.packText("telemetry/builds.json")?.second ?: return@launch
                val base = lib.catalog["rak19007"]?.id ?: "rak19007"
                val list = meshsurvey.core.hardware.CatalogRecipes.builds(text, base, nowMs())
                list.forEach { state.save(it, nowMs()) }
                note = if (list.isEmpty()) "${examples.name} has no example builds." else
                    "Added ${list.size} example builds from ${examples.name}. Adding them again replaces them; they're placement examples, not checked combinations."
            }
        }) { Text("Add the pack's example builds") }
        note?.let { Text(it, fontSize = 12.sp) }
        Text("Moving builds between a computer and a phone: save them to a file on one and add them on the other.", fontSize = 11.sp, color = Pal.muted)
        state.builds.forEach { b ->
            HorizontalDivider()
            val r = remember(b, version) { BuildPerformance.run(b, lib.catalog) }
            Row(Modifier.fillMaxWidth().clickable { state.openId = b.id }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(b.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(listOfNotNull("${b.lines.sumOf { it.qty }} parts", r.radio?.name, r["avgMa"]?.value?.let { "${show(it)} mA average" },
                        r["eirp"]?.value?.let { "${show(it)} dBm EIRP" }, r["cost"]?.value?.let { "$${show(it)}" }).joinToString(" · "), fontSize = 12.sp, color = Pal.muted)
                }
                if (confirm == b.id) {
                    TextButton(onClick = { state.delete(b.id); confirm = null }) { Text("Delete it") }
                    TextButton(onClick = { confirm = null }) { Text("Keep") }
                } else {
                    TextButton(onClick = {
                        val id = state.newId(nowMs()); state.save(b.copy(id = id, name = b.name + " copy", createdMs = 0), nowMs())
                    }) { Text("Copy") }
                    TextButton(onClick = { confirm = b.id }) { Text("Delete") }
                }
            }
        }
        if (state.builds.isEmpty()) Text("No builds yet.", fontSize = 13.sp, color = Pal.muted)
    }
}

@Composable
private fun BuildDetail(lib: BuilderLibrary, state: BuildsState, b: NodeBuild, version: Int, phone: Boolean, nowMs: () -> Long,
                        onAddParts: () -> Unit, saveProfile: (EquipmentProfile) -> Unit, saveBytes: (String, ByteArray) -> Unit,
                        viewInAr: ((String, ByteArray) -> String?)?, saveText: (String, String) -> Unit, modifier: Modifier) {
    fun update(nb: NodeBuild) = state.save(nb, nowMs())
    val perf = remember(b, version) { BuildPerformance.run(b, lib.catalog) }
    var layout by remember { mutableStateOf(BuildScene.Layout.ASSEMBLED) }
    var level by remember { mutableStateOf(VisualLevel.ENCLOSED) }
    var scene by remember { mutableStateOf<PartScene?>(null) }
    var az by remember { mutableStateOf(35.0) }
    var el by remember { mutableStateOf(25.0) }
    var dragging by remember { mutableStateOf(false) }
    var expanded by remember(b.id) { mutableStateOf<Int?>(null) }
    var trying by remember(b.id) { mutableStateOf<Pair<Int, String>?>(null) }
    var compareWith by remember(b.id) { mutableStateOf<String?>(null) }
    var message by remember(b.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(b, layout, level, version) {
        val ids = b.lines.map { it.itemId }.distinct()
        val models = ids.mapNotNull { id -> lib.catalog[id]?.let { item -> lib.model(item, level)?.let { id to it } } }.toMap()
        val baseId = ids.firstOrNull { lib.catalog[it]?.category == meshsurvey.core.hardware.HwCategory.BASEBOARD }
        val mounts = ids.associateWith { lib.mounts(it, baseId) }.filterValues { it.isNotEmpty() }
        scene = withContext(Dispatchers.Default) { BuildScene.scene(b, lib.catalog, level, layout, BuildScene.Models(models, mounts)) }
    }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { state.openId = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text("All builds") }
            OutlinedButton(onClick = onAddParts) { Text("Add parts") }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(b.name, { update(b.copy(name = it.take(60))) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            // ---- picture ----
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BuildScene.Layout.entries.forEach { l -> FilterChip(layout == l, { layout = l }, { Text(l.label) }) }
                VisualLevel.entries.forEach { l -> FilterChip(level == l, { level = l }, { Text(l.label) }) }
            }
            val sc = scene
            if (sc != null && sc.triangleCount > 0) PartViewport(sc, az, el, dragging, gizmoMm = 20.0,
                onDrag = { dx, dy -> az -= dx * 0.4; el = (el + dy * 0.4).coerceIn(-89.0, 89.0) }, onDragging = { dragging = it },
                modifier = Modifier.fillMaxWidth().height(if (phone) 240.dp else 320.dp))
            else Text(if (b.lines.isEmpty()) "Add parts to see the build." else "Drawing…", fontSize = 12.sp, color = Pal.muted)
            Text("Real size. Positions in \"Put together\" are a rough picture, not a fit check.", fontSize = 11.sp, color = Pal.muted)
            // ---- parts ----
            Text("Parts", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            b.lines.forEachIndexed { idx, line ->
                val item = lib.catalog[line.itemId]
                Row(Modifier.fillMaxWidth().clickable { expanded = if (expanded == idx) null else idx }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item?.name ?: "${line.itemId} (not in the catalog on this device)", fontSize = 13.sp)
                        Text(listOfNotNull(item?.category?.label, line.metres?.let { "${show(it)} m" }, (b.priceUsd[line.itemId] ?: item?.costUsd)?.let { "$${show(it)} each" },
                            state.owned[line.itemId]?.let { "you have $it" }).joinToString(" · "), fontSize = 11.sp, color = Pal.muted)
                    }
                    TextButton(onClick = { update(b.copy(lines = b.lines.mapIndexed { i, l -> if (i == idx) l.copy(qty = (l.qty - 1).coerceAtLeast(1)) else l })) }) { Text("−") }
                    Text("${line.qty}", fontSize = 13.sp)
                    TextButton(onClick = { update(b.copy(lines = b.lines.mapIndexed { i, l -> if (i == idx) l.copy(qty = (l.qty + 1).coerceAtMost(99)) else l })) }) { Text("+") }
                    TextButton(onClick = { update(b.without(idx)); expanded = null; trying = null }) { Text("Remove") }
                }
                if (expanded == idx && item != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val feed = item.feedline
                        if (feed != null) NumberField("Length, m", line.metres ?: feed.metres) { v ->
                            update(b.copy(lines = b.lines.mapIndexed { i, l -> if (i == idx) l.copy(metres = v?.takeIf { it > 0 && it < 1000 }) else l }))
                        }
                        NumberField("Your price, USD", b.priceUsd[item.id]) { v ->
                            update(b.copy(priceUsd = if (v == null || v < 0) b.priceUsd - item.id else b.priceUsd + (item.id to v)))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val have = state.owned[item.id] ?: 0
                        Text("You have $have", fontSize = 12.sp)
                        TextButton(onClick = { state.setOwned(item.id, have - 1) }) { Text("−") }
                        TextButton(onClick = { state.setOwned(item.id, have + 1) }) { Text("+") }
                    }
                    val alternatives = lib.catalog.inCategory(item.category).filter { it.id != item.id }.take(12)
                    if (alternatives.isNotEmpty()) {
                        Text("Try another ${item.category.label.lowercase().removeSuffix("s")}:", fontSize = 12.sp)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            alternatives.forEach { a -> FilterChip(trying == idx to a.id, { trying = if (trying == idx to a.id) null else idx to a.id }, { Text(a.model) }) }
                        }
                        val t = trying
                        if (t != null && t.first == idx) {
                            val rows = remember(b, t, version) { BuildPerformance.changedBy(b, idx, t.second, lib.catalog) }
                            if (rows.isEmpty()) Text("No estimate changes with that swap.", fontSize = 12.sp, color = Pal.muted)
                            rows.forEach { r ->
                                Text("${r.label}: ${r.a?.let { show(it) } ?: "not known"} → ${r.b?.let { show(it) } ?: "not known"} ${r.unit}" +
                                    (r.delta?.let { d -> " (${if (d >= 0) "+" else ""}${show(d)})" } ?: ""), fontSize = 12.sp)
                            }
                            OutlinedButton(onClick = { update(b.copy(lines = b.lines.mapIndexed { i, l -> if (i == idx) l.copy(itemId = t.second) else l })); trying = null }) {
                                Text("Swap it in")
                            }
                        }
                    }
                }
                HorizontalDivider()
            }
            if (b.lines.isEmpty()) Text("No parts yet. Use Add parts to pick them from the catalog.", fontSize = 12.sp, color = Pal.muted)
            // ---- settings ----
            Text("Settings for the estimates", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NumberField("Antenna height, m", b.antennaHeightM) { update(b.copy(antennaHeightM = it?.takeIf { v -> v >= 0 && v < 1000 })) }
                NumberField("Set output, dBm", b.txDbm) { update(b.copy(txDbm = it?.takeIf { v -> v > -10 && v < 40 })) }
                NumberField("Frequency, MHz", b.mhz) { update(b.copy(mhz = it?.takeIf { v -> v in 100.0..6000.0 } ?: 915.0)) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SolarPlan.roles.forEach { r -> FilterChip(b.role == r.id, { update(b.copy(role = r.id)) }, { Text(r.name) }) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(b.gpsOn, { update(b.copy(gpsOn = !b.gpsOn)) }, { Text("GPS on") })
                FilterChip(b.cold, { update(b.copy(cold = !b.cold)) }, { Text("Below freezing") })
                FilterChip(b.southern, { update(b.copy(southern = !b.southern)) }, { Text("Southern hemisphere") })
                FilterChip(b.outdoor, { update(b.copy(outdoor = !b.outdoor)) }, { Text("Outdoors") })
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NumberField("Sun hours, darkest month", b.worstSunH) { update(b.copy(worstSunH = it?.coerceIn(0.0, 12.0) ?: 2.0)) }
                NumberField("Sun hours, brightest month", b.bestSunH) { update(b.copy(bestSunH = it?.coerceIn(0.0, 14.0) ?: 6.0)) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NumberField("Measured listening, mA", b.measuredListenMa) { update(b.copy(measuredListenMa = it?.takeIf { v -> v > 0 && v < 2000 })) }
                NumberField("Measured extra sending, mA", b.measuredTxExtraMa) { update(b.copy(measuredTxExtraMa = it?.takeIf { v -> v >= 0 && v < 5000 })) }
            }
            Text("Peak sun hours are the panel's rated output for that many hours, which is less than daylight. Leave measured " +
                "currents empty to use the catalog's rough figures.", fontSize = 11.sp, color = Pal.muted)
            // ---- estimates ----
            Text("Estimates", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            perf.figures.forEach { f ->
                Text("${f.label}: ${figureText(f)}", fontSize = 13.sp, fontWeight = if (f.known) FontWeight.Medium else FontWeight.Normal)
                if (f.known && f.from.isNotEmpty()) Text("From ${f.from.joinToString(", ")}", fontSize = 11.sp, color = Pal.muted)
                if (f.known && f.missing.isNotEmpty()) Text("Left out: ${f.missing.joinToString(", ")}", fontSize = 11.sp, color = Pal.muted)
            }
            perf.solar?.let { s ->
                Text(when (s.verdict) {
                    SolarPlan.Verdict.RUNS_ALL_YEAR -> "On these figures the panel keeps up all year."
                    SolarPlan.Verdict.TIGHT -> "On these figures it's tight: little to spare in the darkest month."
                    SolarPlan.Verdict.SHORT_IN_WINTER -> "On these figures the panel falls short in winter."
                    SolarPlan.Verdict.SHORT_ALL_YEAR -> "On these figures the panel falls short all year."
                }, fontSize = 12.sp)
                if (b.lines.any { id -> lib.catalog[id.itemId]?.solar != null }) {
                    val names = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
                    Text("Panel minus use by month, Wh a day: " + s.months.joinToString("  ") { m ->
                        val v = m.balanceWh; names[m.index] + " " + (if (v >= 0) "+" else "") + show(v)
                    }, fontSize = 11.sp, color = Pal.muted)
                }
            }
            val solarWarning = meshsurvey.core.hardware.BuildExport.solarVoltageWarning(b, lib.catalog)
            (perf.notes + perf.unknownParts.map { "$it isn't in the catalog on this device" }).forEach {
                Text(it, fontSize = 12.sp, color = if (it == solarWarning) Pal.bad else Pal.muted)
            }
            if (state.owned.isNotEmpty() && b.lines.isNotEmpty()) {
                val buy = Inventory.toBuy(b, state.owned)
                Text(if (buy.isEmpty()) "You have every part for this build." else "Still to get: " +
                    buy.entries.joinToString(", ") { (id, n) -> "$n × ${lib.catalog[id]?.model ?: id}" }, fontSize = 12.sp)
            }
            // ---- checklist ----
            if (b.lines.isNotEmpty()) {
                Text("Installation checklist", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                BuildExtras.checklist(b, lib.catalog).forEach { line ->
                    val done = line in b.checked
                    Row(Modifier.fillMaxWidth().clickable { update(b.copy(checked = if (done) b.checked - line else b.checked + line)) }.heightIn(min = 40.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(if (done) "☑" else "☐", fontSize = 16.sp, modifier = Modifier.padding(end = 6.dp))
                        Text(line, fontSize = 12.sp, color = if (done) Pal.muted else androidx.compose.material3.MaterialTheme.colorScheme.onSurface)
                    }
                }
                Text("General good practice for these kinds of parts, not advice for one site.", fontSize = 11.sp, color = Pal.muted)
            }
            // ---- compare ----
            val others = state.builds.filter { it.id != b.id }
            if (others.isNotEmpty()) {
                Text("Compare with", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    others.forEach { o -> FilterChip(compareWith == o.id, { compareWith = if (compareWith == o.id) null else o.id }, { Text(o.name) }) }
                }
                others.firstOrNull { it.id == compareWith }?.let { o ->
                    val cmp = remember(b, o, version) { BuildPerformance.compare(b, o, lib.catalog) }
                    cmp.rows.filter { it.a != it.b }.forEach { r ->
                        Text("${r.label}: ${r.a?.let { show(it) } ?: "—"} here, ${r.b?.let { show(it) } ?: "—"} in ${o.name} ${r.unit}", fontSize = 12.sp)
                    }
                    if (cmp.onlyInA.isNotEmpty()) Text("Only here: ${cmp.onlyInA.joinToString(", ")}", fontSize = 12.sp, color = Pal.muted)
                    if (cmp.onlyInB.isNotEmpty()) Text("Only in ${o.name}: ${cmp.onlyInB.joinToString(", ")}", fontSize = 12.sp, color = Pal.muted)
                }
            }
            // ---- use it ----
            Text("Use it", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = {
                    saveProfile(BuildPerformance.toEquipmentProfile(b, lib.catalog, "build-" + b.id, nowMs()))
                    message = "Saved as the equipment profile \"${b.name}\". Pick it in Settings > Equipment, and link checks and plans use its antenna, height and cable."
                }) { Text("Use as equipment profile") }
                OutlinedButton(onClick = {
                    val s = scene ?: return@OutlinedButton
                    saveBytes(b.name.replace(Regex("[^A-Za-z0-9 _-]"), "").ifBlank { "build" } + ".glb", GlbWriter.write(s, b.name))
                }) { Text("Save as 3D model") }
                OutlinedButton(onClick = {
                    val s = scene ?: return@OutlinedButton
                    val (centre, ppmm) = meshsurvey.core.hardware.SoftRender.fit(s, az, el, 1600, 1200, 0.08)
                    val img = meshsurvey.core.hardware.SoftRender.render(s, meshsurvey.core.hardware.PartCamera(centre, az, el, ppmm), 1600, 1200, 2, 20.0)
                    val png = meshsurvey.ui.encodePng(meshsurvey.ui.network.imageFromArgb(img.width, img.height, img.argb))
                    if (png != null) saveBytes(b.name.replace(Regex("[^A-Za-z0-9 _-]"), "").ifBlank { "build" } + ".png", png)
                    else message = "Couldn't make a picture on this device."
                }) { Text("Save picture") }
                OutlinedButton(onClick = {
                    saveText(b.name.replace(Regex("[^A-Za-z0-9 _-]"), "").ifBlank { "build" } + " report.md", BuildExtras.report(b, lib.catalog, state.owned))
                }) { Text("Save report") }
                OutlinedButton(onClick = {
                    saveText(b.name.replace(Regex("[^A-Za-z0-9 _-]"), "").ifBlank { "build" } + " parts.json",
                        meshsurvey.core.hardware.BuildExport.json(b, lib.catalog) { id ->
                            lib.mounts(id, b.lines.firstOrNull { lib.catalog[it.itemId]?.category == meshsurvey.core.hardware.HwCategory.BASEBOARD }?.itemId) })
                }) { Text("Save parts list (JSON)") }
                if (viewInAr != null) OutlinedButton(onClick = {
                    val s = scene ?: return@OutlinedButton
                    message = viewInAr(b.name, GlbWriter.write(s, b.name)) ?: "Pick an AR viewer to place it at real size; the 3D model is 1 unit to 1 metre."
                }) { Text("View in AR") }
            }
            message?.let { Text(it, fontSize = 12.sp) }
            // The solar-voltage warning shows in red with the estimates above, so only the part rules here.
            meshsurvey.core.hardware.BuildExport.warnings(b).forEach { Text(it, fontSize = 12.sp, color = Pal.bad) }
            OutlinedTextField(b.notes, { update(b.copy(notes = it.take(2000))) }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun NumberField(label: String, value: Double?, onValue: (Double?) -> Unit) {
    var text by remember(label) { mutableStateOf(show(value)) }
    OutlinedTextField(text, { t -> text = t; if (t.isBlank()) onValue(null) else num(t)?.let(onValue) }, label = { Text(label, fontSize = 11.sp) },
        singleLine = true, modifier = Modifier.width(170.dp))
}
