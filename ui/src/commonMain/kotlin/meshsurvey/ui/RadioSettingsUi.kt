package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.preset.ConfigEdit
import meshsurvey.core.preset.ConfigEditor
import meshsurvey.core.preset.ConfigPlan
import meshsurvey.core.preset.ConfigWriteStatus
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.radio.Presets
import meshsurvey.core.radio.RadioState
import meshsurvey.core.radio.Regions

/**
 * The selected radio's own settings: what it is set to now, a saved copy per radio ("Restore last save"), and an editor
 * for the settings that matter for surveying. Every write is shown in full first and confirmed by reading the radio back.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RadioSettingsSection(model: UiModel) {
    val engine = model.engine
    val ed = engine.configEditor
    val status by engine.radioStatus.collectAsState()
    val write by ed.write.collectAsState()
    ed.saved.collectAsState().value   // recompose when the saved copy changes
    var msg by remember { mutableStateOf<String?>(null) }
    var review by remember { mutableStateOf<ConfigPlan?>(null) }
    var editing by remember { mutableStateOf(false) }
    val i = status.info
    if (status.state != RadioState.READY) { Text("Connect a radio to see and change its settings.", fontSize = 12.sp, color = Pal.muted); return }
    Text("Settings of ${engine.radioLabel()} (stored on the radio).", fontSize = 12.sp)
    val role = ConfigEditor.field(i.deviceRaw, ConfigEditor.DEVICE_ROLE).toInt()
    val posSecs = ConfigEditor.field(i.positionRaw, ConfigEditor.POS_BROADCAST_SECS).toInt()
    val smart = ConfigEditor.field(i.positionRaw, ConfigEditor.POS_SMART) != 0L
    listOf(
        "Preset" to (if (i.usePreset == false) "custom (set by hand)" else i.preset ?: "?"),
        "Region" to (i.region ?: "UNSET"),
        "Transmit power" to (i.txPowerDbm?.takeIf { it > 0 }?.let { "$it dBm" } ?: "default (region maximum)"),
        "Hop limit" to "${i.hopLimit ?: 3}",
        "Role" to (if (i.deviceRaw == null) "not reported" else ConfigEditor.roleName(role)),
        "Position broadcast" to (if (i.positionRaw == null) "not reported" else ConfigEditor.intervalLabel(posSecs) + if (smart) " · smart on" else " · smart off"),
    ).forEach { (k, v) -> Row { Text(k, fontSize = 12.sp, color = Pal.muted, modifier = Modifier.weight(0.45f)); Text(v, fontSize = 12.sp, modifier = Modifier.weight(0.55f)) } }

    val saved = ed.savedFor(i.myNodeNum)
    Text(saved?.let { "Saved copy: ${model.platform.formatDateTime(it.savedMs)}" + (it.firmware?.let { f -> " · firmware $f" } ?: "") }
        ?: "No saved copy of this radio's settings yet.", fontSize = 12.sp)
    var confirmReplace by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(onClick = { if (saved != null) confirmReplace = true else msg = ed.save() ?: "Current settings saved" }) {
            Text(if (saved == null) "Save current settings" else "Replace saved copy…")
        }
        OutlinedButton(enabled = saved != null, onClick = { review = ed.planRestore() }) { Text("Restore last save…") }
        OutlinedButton(onClick = { editing = !editing }) { Text(if (editing) "Close editor" else "Edit settings…") }
    }
    if (confirmReplace) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Replace the saved copy with the radio's current settings?", fontSize = 12.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = { msg = ed.save() ?: "Saved copy replaced"; confirmReplace = false }) { Text("Replace") }
        TextButton(onClick = { confirmReplace = false }) { Text("Cancel") }
    }
    write?.takeIf { it.nodeNum == i.myNodeNum }?.let { w ->
        Text((if (w.isRestore) "Restore: " else "Change: ") + w.status.label + (w.note?.let { " — $it" } ?: ""), fontSize = 12.sp,
            color = when (w.status) { ConfigWriteStatus.CONFIRMED -> Pal.ok; ConfigWriteStatus.WRITING -> Pal.muted; else -> Pal.warn })
    }
    msg?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }

    if (editing) {
        var preset by remember(i.modemPreset) { mutableStateOf(i.modemPreset ?: 0) }
        var region by remember(i.regionCode) { mutableStateOf(i.regionCode ?: 0) }
        var power by remember(i.txPowerDbm) { mutableStateOf(i.txPowerDbm ?: 0) }
        var hops by remember(i.hopLimit) { mutableStateOf(i.hopLimit ?: 3) }
        var newRole by remember(role) { mutableStateOf(role) }
        var secs by remember(posSecs) { mutableStateOf(posSecs) }
        var smartOn by remember(smart) { mutableStateOf(smart) }
        val limit = Regions.table[region]?.powerLimitDbm ?: 30
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (i.usePreset != false) Menu("Preset: ${MeshEnums.preset(preset)}", (0..9).filter { Presets.params(it) != null && it != 1 && it != 2 }
                .map { p -> MeshEnums.preset(p) to { preset = p } })
            Menu("Region: ${Regions.table[region]?.name ?: "UNSET"}", Regions.table.values.sortedBy { it.name }.map { r -> r.name to { region = r.code } })
            Menu("Power: ${if (power == 0) "default" else "$power dBm"}",
                (listOf(0) + listOf(10, 14, 17, 20, 22, 24, 27, 30).filter { it <= limit }).map { p -> (if (p == 0) "default (region max)" else "$p dBm") to { power = p } })
            Menu("Hops: $hops", (1..7).map { h -> "$h" to { hops = h } })
            if (i.deviceRaw != null) Menu("Role: ${ConfigEditor.roleName(newRole)}", ConfigEditor.ROLES.map { (v, n) -> n to { newRole = v } })
            if (i.positionRaw != null) Menu("Position: ${ConfigEditor.intervalLabel(secs)}", ConfigEditor.POSITION_INTERVALS.map { s -> ConfigEditor.intervalLabel(s) to { secs = s } })
        }
        if (i.positionRaw != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(smartOn, { smartOn = it }); Text("  Smart position broadcast (send when moved)", fontSize = 12.sp)
        }
        if (i.usePreset == false) Text("This radio uses a custom LoRa setup (bandwidth/spreading factor by hand), so the preset is not offered here.",
            fontSize = 11.sp, color = Pal.muted)
        Button(onClick = {
            review = ed.plan(ConfigEdit(preset = preset.takeIf { i.usePreset != false }, region = region, txPowerDbm = power, hopLimit = hops,
                role = newRole.takeIf { i.deviceRaw != null }, positionBroadcastSecs = secs.takeIf { i.positionRaw != null },
                smartPosition = smartOn.takeIf { i.positionRaw != null }))
        }) { Text("Review changes…") }
        Text("Only these settings change; everything else on the radio is kept exactly. Channels, keys and other settings are not edited here.",
            fontSize = 11.sp, color = Pal.muted)
    }

    review?.let { p ->
        AlertDialog(onDismissRequest = { review = null },
            title = { Text(if (p.isRestore) "Restore last save" else "Write settings to the radio") },
            text = {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (p.changes.isNotEmpty()) { Text("Changes", fontWeight = FontWeight.Bold); p.changes.forEach { Text("• $it", fontSize = 13.sp) } }
                    if (p.blockers.isNotEmpty()) { Text("Cannot write", fontWeight = FontWeight.Bold, color = Pal.bad); p.blockers.forEach { Text("• $it", fontSize = 12.sp, color = Pal.bad) } }
                    if (p.warnings.isNotEmpty() && p.canApply) { Text("Before you continue", fontWeight = FontWeight.Bold); p.warnings.forEach { Text("• $it", fontSize = 12.sp, color = Pal.muted) } }
                }
            },
            confirmButton = {
                Button(enabled = p.canApply, onClick = {
                    msg = ed.apply(p) ?: "Sent. The radio restarts; this shows when it confirms."
                    review = null; if (!p.isRestore) editing = false
                }) { Text(if (p.isRestore) "Restore" else "Write to radio") }
            },
            dismissButton = { TextButton(onClick = { review = null }) { Text("Cancel") } })
    }
}
