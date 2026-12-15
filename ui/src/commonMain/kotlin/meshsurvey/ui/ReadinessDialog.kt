package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import meshsurvey.core.predict.Terrain
import meshsurvey.core.radio.RadioState
import meshsurvey.core.status.StatusText
import meshsurvey.core.toolkit.Readiness

/**
 * Field Edition "Ready to survey?" (section 4): the radio, firmware, what is being heard, GPS, logging, sending, map and
 * terrain on one screen, each with the step that fixes it. Reads what the app already knows; asks the radios nothing.
 */
@Composable
fun ReadinessDialog(model: UiModel, onClose: () -> Unit) {
    val all by model.station.receivers.collectAsState()
    val fix by model.engine.fix.collectAsState()
    val stats by model.engine.stats.collectAsState()
    val expTx by model.station.shared.experimentalTx.collectAsState()
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2_000); tick++ } }
    val cLat = Mercator.lat(model.map.cy); val cLon = Mercator.lon(model.map.cx)
    // Terrain within 20 km of the map centre: what planning tools would need here
    val need = remember(cLat.toInt(), cLon.toInt()) { Terrain.tilesFor(cLat, cLon, 20_000.0) }
    var have by remember { mutableStateOf<Set<Pair<Int, Int>>?>(null) }
    LaunchedEffect(Unit) { have = model.platform.terrain?.list()?.map { it.latS to it.lonW }?.toSet() ?: emptySet() }

    val radios = all.mapNotNull { e ->
        val st = e.radioStatus.collectAsState().value
        val wanted = e.connectionWanted.collectAsState().value
        if (!wanted && st.state == RadioState.DISCONNECTED) return@mapNotNull null
        val recent = e.recent.collectAsState().value
        val now = e.clock.wallMs().also { tick.hashCode() }
        Readiness.Radio(
            label = e.radioLabel() + if (model.station.isSimulated(e)) " (demo)" else "",
            protocol = st.info.protocol.tag,
            ready = st.state == RadioState.READY,
            connecting = st.state == RadioState.CONNECTING || st.state == RadioState.DOWNLOADING_CONFIG,
            failed = st.state == RadioState.FAILED,
            firmware = st.info.firmware, preset = st.info.preset, region = st.info.region,
            lastHeardS = recent.maxOfOrNull { it.rxMs }?.let { ((now - it) / 1000).coerceAtLeast(0) })
    }
    val g = gpsState(fix, model.engine)
    val input = Readiness.Input(
        radios = radios,
        gps = when (g) { StatusText.Gps.FRESH -> Readiness.Gps.FRESH; StatusText.Gps.FIXED -> Readiness.Gps.TYPED
            StatusText.Gps.STALE -> Readiness.Gps.STALE; StatusText.Gps.MISSING -> Readiness.Gps.NONE },
        gpsAccuracyM = fix?.accuracyM, gpsAgeS = fix?.let { model.engine.logger.fixAgeMs(it) }?.div(1000),
        rxOnly = rxOnly, experimentalTx = expTx, offlineMap = model.offlineMode, mapFile = model.tiles.urlTemplate.startsWith("mbtiles:"),
        terrainHere = have?.let { h -> need.count { it in h } } ?: need.size, terrainNeeded = need.size,
        savedThisSession = stats.logged)
    val items = Readiness.check(input)
    val summary = Readiness.summary(items)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Ready to survey?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("A quick look before you head out. It reads what the app already knows and asks the radios nothing.",
                        fontSize = 13.sp, color = Pal.muted)
                    val problems = items.count { it.state == Readiness.State.CHECK || it.state == Readiness.State.MISSING }
                    Text(summary, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = if (problems == 0) Pal.ok else Pal.warn)
                    HorizontalDivider()
                    items.forEach { ReadinessRow(it) }
                    HorizontalDivider()
                    SnapshotSection(model, all.filter { it.radioStatus.collectAsState().value.state == RadioState.READY })
                    HorizontalDivider()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (items.first { it.key == "radio" }.state != Readiness.State.READY)
                            OutlinedButton(onClick = { onClose(); model.tabRequest = Tab.SETUP }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Open Radios") }
                    }
                    Text("Free storage space is not checked here. Firmware versions are shown, not judged: the app has no list of good or bad versions.",
                        fontSize = 12.sp, color = Pal.muted)
                }
            }
        }
    }
}

@Composable
private fun ReadinessRow(i: Readiness.Item) {
    val (mark, c) = when (i.state) {
        Readiness.State.READY -> "✓" to Pal.ok
        Readiness.State.CHECK -> "▲" to Pal.warn
        Readiness.State.MISSING -> "○" to Pal.bad
        Readiness.State.INFO -> "i" to Pal.muted
    }
    val said = when (i.state) { Readiness.State.READY -> "ready"; Readiness.State.CHECK -> "check"; Readiness.State.MISSING -> "missing"; Readiness.State.INFO -> "note" }
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "${i.title}, $said. ${i.detail} ${i.fix ?: ""}" },
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val markIcon = if (Field.on) when (i.state) { Readiness.State.READY -> "check"; Readiness.State.CHECK -> "warning"; else -> null } else null
        if (markIcon != null) FieldIcon(markIcon, Modifier.width(18.dp), size = 18.dp, tint = c)
        else Text(mark, color = c, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(i.title, fontWeight = FontWeight.Bold)
            Text(i.detail, fontSize = 13.sp)
            i.fix?.let { Text(it, fontSize = 13.sp, color = Pal.muted) }
        }
    }
}

/**
 * "Changes on your radio": each ready radio's reported settings against the reference saved on this device. Read-only to the
 * radio; the only write is the reference itself, kept in this app's own settings.
 */
@Composable
private fun SnapshotSection(model: UiModel, ready: List<meshsurvey.core.engine.SurveyEngine>) {
    Text("Changes on your radio", fontWeight = FontWeight.Bold)
    if (ready.isEmpty()) { Text("Connect a radio to compare its settings with last time.", fontSize = 13.sp, color = Pal.muted); return }
    var version by remember { mutableStateOf(0) }
    ready.forEach { e ->
        val info = e.radioStatus.collectAsState().value.info
        val key = meshsurvey.core.toolkit.RadioSnapshot.metaKey(info) ?: return@forEach
        val store = model.station.store
        val now = meshsurvey.core.toolkit.RadioSnapshot.fields(info)
        val saved = remember(key, version) { meshsurvey.core.toolkit.RadioSnapshot.decode(store.getMeta(key)) }
        val savedAt = remember(key, version) { store.getMeta("$key.at")?.toLongOrNull() }
        val label = e.radioLabel()
        fun save() { store.setMeta(key, meshsurvey.core.toolkit.RadioSnapshot.encode(now)); store.setMeta("$key.at", e.clock.wallMs().toString()); version++ }
        val changes = meshsurvey.core.toolkit.RadioSnapshot.diff(saved, now)
        val since = savedAt?.let { " (saved " + model.platform.formatDateTime(it).take(16) + ")" } ?: ""
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            when {
                saved.isEmpty() -> {
                    Text("$label: nothing saved to compare with yet.", fontSize = 13.sp)
                    Text("Save its settings now, and next time this screen shows anything that changed (firmware, preset, power, hop limit…).",
                        fontSize = 13.sp, color = Pal.muted)
                    OutlinedButton(onClick = ::save, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Remember these settings") }
                }
                changes.isEmpty() -> Text("✓ $label: same settings as last saved$since.", fontSize = 13.sp, color = Pal.ok)
                else -> {
                    Text("▲ $label: ${changes.size} change${if (changes.size == 1) "" else "s"} since last saved$since", fontSize = 13.sp, color = Pal.warn)
                    changes.forEach { Text("· " + it.text(), fontSize = 13.sp) }
                    Text("Results from before and after a change may not compare like for like.", fontSize = 12.sp, color = Pal.muted)
                    OutlinedButton(onClick = ::save, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Use these as the new reference") }
                }
            }
        }
    }
}
