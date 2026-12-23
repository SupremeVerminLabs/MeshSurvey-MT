package meshsurvey.ui.builder

import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.hardware.FieldBuilds
import meshsurvey.core.hardware.Glb
import meshsurvey.core.hardware.GlbModel
import meshsurvey.core.hardware.GlbWriter
import meshsurvey.core.proto.NodeRecord
import meshsurvey.ui.Pal
import meshsurvey.ui.PickedFile
import kotlin.math.max
import kotlin.math.round

internal const val FIELD_MARKER = "field/variants.json"

/** The pack's own export of each default variant, shown as it came when picked. */
private val DESIGNER_EXPORTS = listOf("assemblies/MiniV2-Standard-estimate.glb", "assemblies/MiniV2-GPS-estimate.glb", "assemblies/MiniV2-HighPower-estimate.glb")

/**
 * Builder > Solar field kit: estimated WisMesh Repeater Mini V2 layouts (standard, GNSS, 30 dBm) in the published case, with
 * lid off, separation, cell position, wall or pole bracket, a box-overlap check, a solar energy estimate, a model export,
 * AR (the same handoff as builds) and a deployment record. Every position is an estimate and nothing is approved by RAK.
 * Models come from an installed pack or picked files; without them each piece is a plain block.
 */
@Composable
internal fun FieldTab(lib: BuilderLibrary, libVersion: Int, phone: Boolean, nowMs: () -> Long, pickFiles: ((List<PickedFile>) -> Unit) -> Unit,
                      saveText: (String, String, String, (String?) -> Unit) -> Unit, saveBytes: (String, String, ByteArray, (String?) -> Unit) -> Unit,
                      viewInAr: ((String, ByteArray) -> String?)?, nodes: () -> Map<Long, NodeRecord>, myNodeNum: () -> Long?, modifier: Modifier) {
    val uri = LocalUriHandler.current
    var picked by remember { mutableStateOf<List<PickedFile>>(emptyList()) }
    var files by remember { mutableStateOf<PackFiles?>(null) }
    var field by remember { mutableStateOf(FieldBuilds.load(FieldBuilds.BUILT_IN_VARIANTS)!!) }
    var models by remember { mutableStateOf<Map<String, GlbModel>>(emptyMap()) }
    var designer by remember { mutableStateOf<Map<Int, GlbModel>>(emptyMap()) }
    var variantIx by remember { mutableStateOf(1) }
    var mount by remember { mutableStateOf(FieldBuilds.Mount.NONE) }
    var separation by remember { mutableStateOf(0f) }
    var lidOff by remember { mutableStateOf(false) }
    var cellOffset by remember { mutableStateOf(23f) }
    var showDesigner by remember { mutableStateOf(false) }
    var energy by remember { mutableStateOf(FieldBuilds.Energy(capacityMah = field.capacityMah ?: 3200.0)) }
    var message by remember { mutableStateOf<String?>(null) }
    var az by remember { mutableStateOf(35.0) }
    var el by remember { mutableStateOf(30.0) }
    var dragging by remember { mutableStateOf(false) }

    LaunchedEffect(libVersion, picked) {
        val f = PackFiles.picked(picked)?.takeIf { picked.isNotEmpty() } ?: PackFiles.installed(lib, FIELD_MARKER)
        files = f
        val loaded = withContext(Dispatchers.Default) {
            val v = (f?.text(FIELD_MARKER) ?: f?.text("variants.json"))?.let { FieldBuilds.load(it) }
            val keys = FieldBuilds.FIELD_MODELS + setOf("RAK19003", "RAK4631", "RAK12501", "RAK19007", "RAK13302")
            val m = if (f == null) emptyMap() else keys.mapNotNull { k ->
                f.read(FieldBuilds.modelPath(k))?.let { bytes -> runCatching { k to Glb.read(bytes) }.getOrNull() }
            }.toMap()
            val d = if (f == null) emptyMap() else DESIGNER_EXPORTS.mapIndexedNotNull { i, p -> f.read(p)?.let { b -> runCatching { i to Glb.read(b) }.getOrNull() } }.toMap()
            Triple(v, m, d)
        }
        loaded.first?.let { field = it; it.capacityMah?.let { c -> energy = energy.copy(capacityMah = c) } }
        models = loaded.second; designer = loaded.third
        if (variantIx !in field.variants.indices) variantIx = 0
        if (picked.isNotEmpty() && loaded.second.isEmpty() && loaded.first == null) message = "Those files had no field models or variants.json."
    }

    val variant = field.variants[variantIx.coerceIn(field.variants.indices)]
    val pieces = remember(variant, cellOffset, mount) { FieldBuilds.layout(variant, cellOffset.toDouble(), mount) }
    val bounds = remember(pieces, models) { FieldBuilds.boundsFor(pieces, models) }
    val issues = remember(pieces, bounds) { FieldBuilds.check(pieces, bounds) }
    val overall = remember(pieces, bounds) { FieldBuilds.overallMm(pieces, bounds) }
    val plain = pieces.map { it.key }.filter { it !in models }.distinct()
    val designerModel = designer[variantIx]?.takeIf { showDesigner }
    val scene = remember(pieces, models, separation, lidOff, designerModel) {
        designerModel?.let { m -> meshsurvey.core.hardware.PartScene().apply { add(m) } }
            ?: FieldBuilds.scene(pieces, models, separation.toDouble(), lidOff)
    }

    Column(modifier.verticalScroll(rememberScrollState()).testTag("builderField")) {
        Text("Estimated layouts · not approved by RAK", fontSize = 12.sp, color = Pal.warn)
        Text(files?.label?.let { "Models from $it" + if (plain.isNotEmpty()) "; plain blocks for ${plain.joinToString { FieldBuilds.name(it) }}" else "" }
            ?: "Pack models couldn't be read; showing plain blocks at published sizes. Pick the pack's field and hardware files to try again.",
            fontSize = 12.sp, color = Pal.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            field.variants.forEachIndexed { i, v -> FilterChip(variantIx == i, { variantIx = i }, { Text(v.name) }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            FieldBuilds.Mount.entries.forEach { m -> FilterChip(mount == m, { mount = m }, { Text(m.label) }) }
            FilterChip(lidOff, { lidOff = !lidOff }, { Text(if (lidOff) "Lid off" else "Lid on") })
            if (designer.containsKey(variantIx)) FilterChip(showDesigner, { showDesigner = !showDesigner }, { Text("Designer's export") })
        }
        PartViewport(scene, az, el, dragging, gizmoMm = 20.0,
            onDrag = { dx, dy -> az -= dx * 0.4; el = (el + dy * 0.4).coerceIn(-89.0, 89.0) },
            onDragging = { dragging = it },
            modifier = Modifier.fillMaxWidth().height(if (phone) 300.dp else 420.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            listOf(Triple("Angle", 35.0, 30.0), Triple("Top", 0.0, 89.0), Triple("Front", 0.0, 0.0), Triple("Under", 35.0, -45.0))
                .forEach { (label, a, e) -> TextButton(onClick = { az = a; el = e }) { Text(label) } }
        }
        if (designerModel != null) Text("The pack's own assembled export of this variant. Separation, lid and cell controls apply to the live layout.",
            fontSize = 12.sp, color = Pal.muted)
        Text("Separate layers: ${separation.toInt()} %", fontSize = 13.sp)
        Slider(separation, { separation = it }, valueRange = 0f..100f)
        Text("Cell position: ${if (cellOffset >= 0) "+" else ""}${cellOffset.toInt()} mm along the case", fontSize = 13.sp)
        Slider(cellOffset, { cellOffset = round(it) }, valueRange = -42f..42f)

        Text("Fit check (assembled positions, even when separated)", fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
        val real = issues.filter { !it.startsWith("Not checked") }
        if (real.isEmpty()) Text("No cell or cavity conflict found in this estimate.", fontSize = 13.sp, color = Pal.ok)
        else real.forEach { Text("• $it", fontSize = 13.sp, color = Pal.bad) }
        issues.filter { it.startsWith("Not checked") }.forEach { Text(it, fontSize = 12.sp, color = Pal.muted) }
        Text("The check compares boxes only: the cell against each board and every part against an estimated cavity. Wiring, posts, screws, " +
            "lid flex and connector mating aren't checked.", fontSize = 12.sp, color = Pal.muted)
        overall?.let { Text("Overall estimate X × Y × Z: ${it.joinToString(" × ") { v -> v.toInt().toString() }} mm" +
            if (variant.high) " · RAK3401 shown as a plain stand-in" else "", fontSize = 12.sp) }
        FieldBuilds.notes(field, variant).forEach { Text("• $it", fontSize = 12.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            variant.parts.forEach { p ->
                val link = field.links[p]
                if (link != null) TextButton(onClick = { runCatching { uri.openUri(link) } }) { Text(p) } else Text(p, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
            }
            field.source?.let { s -> TextButton(onClick = { runCatching { uri.openUri(s) } }) { Text("Mini V2 page") } }
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text("Energy with and without sun", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("Enter battery-side currents including every accessory. Only the battery capacity comes from the pack (RAK's listing); the rest are examples " +
            "and don't change with the variant.", fontSize = 12.sp, color = Pal.muted)
        val e = energy
        val inputs = listOf(
            EnergyInput("Battery mAh", e.capacityMah) { v -> e.copy(capacityMah = v) }, EnergyInput("Nominal V", e.volts) { v -> e.copy(volts = v) },
            EnergyInput("Usable %", e.usablePct, 100.0) { v -> e.copy(usablePct = v) }, EnergyInput("Idle mA", e.idleMa) { v -> e.copy(idleMa = v) },
            EnergyInput("Active mA", e.activeMa) { v -> e.copy(activeMa = v) }, EnergyInput("Active %", e.activePct, 100.0) { v -> e.copy(activePct = v) },
            EnergyInput("Panel W", e.panelW) { v -> e.copy(panelW = v) }, EnergyInput("Peak sun h", e.sunHours) { v -> e.copy(sunHours = v) },
            EnergyInput("Solar yield %", e.yieldPct, 100.0) { v -> e.copy(yieldPct = v) })
        inputs.chunked(if (phone) 2 else 3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { i -> EnergyField(i.label, i.value, i.max, field.capacityMah) { v -> energy = i.set(v) } }
            }
        }
        EnergyBars(energy)
        energy.summary().forEach { Text(it, fontSize = 13.sp) }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        val reading = myNodeNum()?.let { nodes()[it] }?.let { n ->
            n.metrics?.let { m ->
                val values = buildMap {
                    m.batteryLevel?.let { put("batteryLevelPct", it.toString()) }
                    m.voltage?.let { put("voltageV", it.toString()) }
                    m.channelUtilization?.let { put("channelUtilizationPct", it.toString()) }
                }
                if (values.isEmpty()) null else FieldBuilds.Reading("!" + n.num.toString(16).padStart(8, '0'), (n.lastHeard ?: 0L) * 1000, values)
            }
        }
        Text(reading?.let { "The deployment record adds the last device metrics your connected radio reported (${it.source}), labelled as reported." }
            ?: "No connected radio has reported device metrics, so the record has no reading. Nothing is simulated.", fontSize = 12.sp, color = Pal.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            Button(onClick = {
                val text = FieldBuilds.record(field, variant, mount, cellOffset.toDouble(), overall, issues.filter { !it.startsWith("Not checked") }, plain,
                    energy, reading, isoNow(nowMs()))
                saveText("Mini-V2-deployment.json", "application/json", text) { where -> message = if (where != null) "Saved $where" else "Not saved" }
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Save deployment record") }
            OutlinedButton(onClick = {
                saveBytes("Mini-V2-estimate.glb", "model/gltf-binary", GlbWriter.write(scene, "Mini V2 estimate")) { where -> message = if (where != null) "Saved $where" else "Not saved" }
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Save model (.glb)") }
            if (viewInAr != null) OutlinedButton(onClick = { message = viewInAr("Mini V2 estimate", GlbWriter.write(scene, "Mini V2 estimate")) },
                modifier = Modifier.heightIn(min = 48.dp)) { Text("View in AR") }
            OutlinedButton(onClick = { pickFiles { picked = it; message = null } }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Pick pack files") }
        }
        Text("The model and AR use what's on screen, including separation and the bracket. Put the lid back and separation at 0 for an assembled model. " +
            "AR places it on a table at real size (1 unit = 1 metre); brackets are tabletop previews with no wall or pole alignment.",
            fontSize = 12.sp, color = Pal.muted)
        message?.let { Text(it, fontSize = 12.sp, color = Pal.muted, modifier = Modifier.padding(bottom = 12.dp)) }
    }
}

private class EnergyInput(val label: String, val value: Double, val max: Double = Double.MAX_VALUE, val set: (Double) -> FieldBuilds.Energy)

/** A number box; a value below 0 or over [max] (100 for percentages) is shown as an error and not used. [reset] refills it from [value]. */
@Composable
private fun EnergyField(label: String, value: Double, max: Double, reset: Any?, onValue: (Double) -> Unit) {
    var text by remember(label, reset) { mutableStateOf(trim(value)) }
    val bad = text.toDoubleOrNull()?.let { it < 0 || it > max } ?: true
    OutlinedTextField(text, { t -> text = t; t.toDoubleOrNull()?.takeIf { it >= 0 && it <= max && it.isFinite() }?.let(onValue) },
        label = { Text(label, fontSize = 11.sp) }, isError = bad, singleLine = true, modifier = Modifier.width(150.dp))
}

private fun trim(d: Double) = if (d == kotlin.math.floor(d)) d.toLong().toString() else d.toString()

/** Daily use against daily solar, as two bars. */
@Composable
private fun EnergyBars(e: FieldBuilds.Energy) {
    val use = e.loadWhPerDay; val sun = e.harvestWhPerDay
    val top = max(0.001, max(use, sun))
    Text("Use ${r2(use)} Wh/day · Solar ${r2(sun)} Wh/day · ${if (e.netWhPerDay >= 0) "+" else ""}${r2(e.netWhPerDay)} Wh/day",
        fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (e.netWhPerDay < 0) Pal.bad else Pal.ok)
    Canvas(Modifier.fillMaxWidth().height(40.dp).padding(vertical = 4.dp)) {
        val h = size.height / 2 - 3
        drawRoundRect(Color(0xFFE8875F), Offset.Zero, Size((size.width * use / top).toFloat(), h), CornerRadius(6f))
        drawRoundRect(Color(0xFF2FB58F), Offset(0f, h + 6), Size((size.width * sun / top).toFloat(), h), CornerRadius(6f))
    }
}

private fun r2(d: Double) = (round(d * 100) / 100).toString()

/** UTC time like 2026-12-23T02:00:00Z from epoch milliseconds, without a date library. */
internal fun isoNow(ms: Long): String {
    val s = ms / 1000; val days = s / 86400; val rem = s % 86400
    // Civil-from-days (Howard Hinnant's algorithm).
    val z = days + 719468; val era = (if (z >= 0) z else z - 146096) / 146097; val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365; val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153; val d = doy - (153 * mp + 2) / 5 + 1; val m = if (mp < 10) mp + 3 else mp - 9
    val y = yoe + era * 400 + if (m <= 2) 1 else 0
    fun p(v: Long) = v.toString().padStart(2, '0')
    return "$y-${p(m)}-${p(d)}T${p(rem / 3600)}:${p(rem % 3600 / 60)}:${p(rem % 60)}Z"
}
