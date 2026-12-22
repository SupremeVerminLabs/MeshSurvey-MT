@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package meshsurvey.ui

import androidx.compose.foundation.clickable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import meshsurvey.core.export.Bundle
import meshsurvey.core.export.Csv
import meshsurvey.core.export.GeoJson
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.RadioLink
import meshsurvey.core.radio.RadioState

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SettingsDialog(model: UiModel, onClose: () -> Unit) {
    val engine = model.engine
    val platform = model.platform
    val scope = rememberCoroutineScope()
    val radio by engine.radioStatus.collectAsState()
    var msg by remember { mutableStateOf<String?>(null) }
    var manualLat by remember { mutableStateOf("") }
    var manualLon by remember { mutableStateOf("") }
    var manualAcc by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmRemoveMaps by remember { mutableStateOf(false) }
    var pickingMap by remember { mutableStateOf(false) }
    var summaries by remember { mutableStateOf(engine.logger.config.storeSummaries) }
    var importMsg by remember { mutableStateOf<String?>(null) }
    var pendingBundle by remember { mutableStateOf<LineSource?>(null) }
    var exportOpen by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(model.settingsFold) }

    val tileTemplate = model.tiles.urlTemplate
    val activeMap = tileTemplate.takeIf { it.startsWith("mbtiles:") }?.removePrefix("mbtiles:")?.substringBefore('#')
    LaunchedEffect(activeMap) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { platform.retainMbtiles(activeMap) }
    }

    val phone = LocalUiVariant.current == UiVariant.ANDROID
    // The same groups and handlers on both: a full-screen page on phones, a dialog on desktop.
    val body: @Composable () -> Unit = {
                msg?.let { Text(it, color = Pal.warn, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp)) }
                GroupHeader("General")
                Fold("Appearance", model.theme.label + " · visual detail " + model.visual.level.label.lowercase(), open, { open = it }) {
                val toolkit = meshsurvey.core.toolkit.BuildVariant.fieldEdition
                if (toolkit) Text("Field Edition", fontSize = 12.sp, color = Pal.muted)
                if (toolkit) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ThemeMode.field.forEach { t -> androidx.compose.material3.FilterChip(model.theme == t, { model.updateTheme(t) }, { Text(t.label) }, modifier = Modifier.heightIn(min = 48.dp)) }
                }
                if (toolkit) Text("Classic", fontSize = 12.sp, color = Pal.muted)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ThemeMode.classic.forEach { t -> androidx.compose.material3.FilterChip(model.theme == t, { model.updateTheme(t) }, { Text(t.label) }, modifier = Modifier.heightIn(min = 48.dp)) }
                }
                if (toolkit) Text("Map colours mean the same in every theme. The theme is kept on this device only.", fontSize = 11.sp, color = Pal.muted)
                if (toolkit) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Colour-blind friendly signal colours")
                        Text("Strong to weak runs yellow, green, teal, blue, indigo instead of green to red. Same bands.", fontSize = 11.sp, color = Pal.muted)
                    }
                    androidx.compose.material3.Switch(model.signalPalette == meshsurvey.core.map.SignalPalette.COLOUR_SAFE,
                        { model.updateSignalPalette(if (it) meshsurvey.core.map.SignalPalette.COLOUR_SAFE else meshsurvey.core.map.SignalPalette.STANDARD) })
                }
                if (model.platform.canKeepScreenOn) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    androidx.compose.material3.Switch(model.keepScreenOn, { model.updateKeepScreenOn(it) })
                    Column(Modifier.weight(1f)) {
                        Text("Keep the screen on")
                        Text("While MeshSurvey is in front. For drives with the phone on a mount; uses more battery.", fontSize = 11.sp, color = Pal.muted)
                    }
                }
                if (!meshsurvey.core.toolkit.BuildVariant.fieldEdition) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Start-up animation")
                        Text("The short galaxy shown the first time MeshSurvey opens. A still picture when your system asks for less motion.",
                            fontSize = 11.sp, color = Pal.muted)
                    }
                    androidx.compose.material3.TextButton({ model.settingsOpen = false; model.replayOrbitIntro() },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("Play again") }
                }
                meshsurvey.ui.instruments.VisualDetail(model.visual) { model.saveVisual(it) }
                meshsurvey.ui.instruments.InstrumentViews(model.instruments, model.visual.level) { model.saveInstruments(it) }
                }
                GroupHeader("Radios and position")
                Fold("Radios", activeReceivers(model).joinToString { it.radioLabel() }.ifEmpty { "no radio connected" }, open, { open = it }) {
                ConnectionSection(model)
                if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    androidx.compose.material3.Switch(model.linkCues, { model.updateLinkCues(it) })
                    Column(Modifier.weight(1f)) {
                        Text("Sound when a radio drops or comes back")
                        Text("After 5 seconds without the link, and again when it is back. Not when you disconnect it yourself. " +
                            "Works while the app is open; the phone's volume and Do Not Disturb apply.", fontSize = 11.sp, color = Pal.muted)
                    }
                }
                }
                Fold("Radio settings", (if (engine.configEditor.savedFor(radio.info.myNodeNum) != null) "saved copy kept" else "no saved copy") +
                    " · edit preset, region, power, role", open, { open = it }) {
                RadioSettingsSection(model)
                }
                Fold("Position source", (model.gpsOption?.label?.let { "$it · " } ?: "") + gpsLabel(engine.fix.collectAsState().value, engine, model), open, { open = it }) {
                Text(model.gpsStatus, fontSize = 13.sp)
                (listOf(RADIO_GPS_OPTION) + platform.gpsOptions()).forEach { g ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(g.label); if (model.gpsOption?.id == g.id) g.note?.let { Text(it, fontSize = 11.sp, color = Pal.muted) }
                        }
                        Button(onClick = {
                            val manual = if (g.needsManual) {
                                val la = manualLat.toDoubleOrNull(); val lo = manualLon.toDoubleOrNull()
                                if (la == null || lo == null) { msg = "Enter latitude and longitude"; return@Button }
                                Triple(la, lo, manualAcc.toDoubleOrNull())
                            } else null
                            model.startGps(g, manual)
                        }) { Text(if (model.gpsOption?.id == g.id) "Active" else "Use") }
                    }
                    if (g.needsManual) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(manualLat, { manualLat = it }, label = { Text("Lat") }, singleLine = true, keyboardOptions = DoneKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(120.dp))
                        OutlinedTextField(manualLon, { manualLon = it }, label = { Text("Lon") }, singleLine = true, keyboardOptions = DoneKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(120.dp))
                        OutlinedTextField(manualAcc, { manualAcc = it }, label = { Text("± m (optional)") }, singleLine = true, keyboardOptions = DecimalKeyboard, keyboardActions = doneActions(), modifier = Modifier.width(130.dp))
                    }
                }
                if (model.gpsOption?.id == RADIO_GPS_ID) (model.radioGpsEngine ?: engine).radioGps.heldPosition()?.let { h ->
                    OutlinedButton(onClick = {
                        manualLat = fmt(h.lat, 6); manualLon = fmt(h.lon, 6)
                        platform.gpsOptions().firstOrNull { it.needsManual }?.let { g -> model.startGps(g, Triple(h.lat, h.lon, null)) }
                        engine.event("Fixed reference position confirmed by the user from the radio's reported position ${fmt(h.lat, 6)}, ${fmt(h.lon, 6)}")
                    }) { Text("Confirm as fixed reference position") }
                    Text("Copies the radio's current position into a fixed position (source MANUAL) that you have confirmed; " +
                        "the confirmation is recorded in the event log.", fontSize = 11.sp, color = Pal.muted)
                }
                PositionCheckHost(model, manualLat, manualLon)
                if (model.gpsOption != null) OutlinedButton(onClick = { model.stopGps() }) { Text("Stop GPS") }
                }
                Fold("Equipment profile", engine.profiles.collectAsState().value.firstOrNull { it.id == engine.activeProfileId.collectAsState().value }?.name ?: "none", open, { open = it }) {
                EquipmentSection(model)
                }
                Fold("Sending (RX only)", (if (model.station.shared.rxOnly.collectAsState().value) "RX only: this app never sends" else "tests you start may send") + " · ${engine.appTx.collectAsState().value.count} sent", open, { open = it }) {
                val rxOnly by model.station.shared.rxOnly.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("RX-only mode", modifier = Modifier.weight(1f))
                    Switch(rxOnly, { model.station.setRxOnly(it) })
                }
                Text("On: this app sends nothing on any connected radio (no tests, no temporary preset changes), and sends still waiting " +
                    "in the app are dropped. A packet the radio already accepted may still be transmitted by its firmware. " +
                    "Restoring a radio's original settings stays possible. Radios still transmit by themselves as configured " +
                    "(node info, telemetry, position, relaying others' packets): that is firmware behaviour, not this app.", fontSize = 11.sp, color = Pal.muted)
                val tx by engine.appTx.collectAsState()
                Text("This session: ${tx.count} transmission(s) requested by the app on ${engine.radioLabel()}, " +
                    "estimated ${fmt(tx.estAirtimeMs / 1000, 1)} s airtime (first transmissions only; ACK retries can add up to 2 more each).", fontSize = 12.sp)
                }
                GroupHeader("Logging")
                Fold("Background logging", "screen-off logging, battery", open, { open = it }) {
                Text("While a radio is connected, logging continues with the screen locked (Android shows a notification). " +
                    "Automated test sessions and DM answers keep going for up to ${meshsurvey.core.abtest.AbTestController.BACKGROUND_GRACE_MS / 60_000} min after the app " +
                    "leaves the screen, then stop. Use STOP to end them at once.", fontSize = 12.sp)
                val bgStatus by platform.backgroundStatus.collectAsState()
                if (bgStatus != meshsurvey.core.background.BackgroundStatus.NotNeeded)
                    Text("Status: " + bgStatus.summary, fontSize = 12.sp, color = if (bgStatus.isProblem) Pal.warn else androidx.compose.ui.graphics.Color.Unspecified)
                if (bgStatus is meshsurvey.core.background.BackgroundStatus.Failed)
                    OutlinedButton(onClick = { platform.retryBackground() }) { Text("Retry background logging") }
                OutlinedButton(onClick = { if (!platform.openBatterySettings()) msg = "Not needed on this platform" }) {
                    Text("Battery settings (allow unrestricted background use)")
                }
                }
                Fold("Logging", if (summaries) "packet summaries on" else "packet summaries off", open, { open = it }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(summaries, { summaries = it; engine.setLoggerConfig(engine.logger.config.copy(storeSummaries = it)) })
                    Text("  Store decoded summaries of non-text packets (telemetry, node info). Off by default. Text message contents are never stored.",
                        fontSize = 12.sp)
                }
                }
                GroupHeader("Map and sharing")
                Fold("Map tiles", if (model.offlineMode) "offline mode" else model.tiles.attribution, open, { open = it }) {
                OutlinedTextField(model.tiles.urlTemplate, { model.tiles.urlTemplate = it; model.tiles.clearMemory() },
                    label = { Text("Tile URL template ({z}/{x}/{y}); file:// for a local tile folder") }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(model.offlineMode, { model.updateOfflineMode(it) })
                    Text("  Offline mode: map tiles only from the cache or a local MBTiles file or folder, and no community requests " +
                        "(no community map download, upload, withdrawal or report). Saved community squares and your own data stay on the map. " +
                        "Radio connections, including TCP, are not affected.", fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(model.plannerEnabled, { model.updatePlannerEnabled(it) })
                    Text("  Propagation planner in Tools: a virtual radio on a route over 3D terrain with predicted coverage. Off hides it; " +
                        "nothing else changes.", fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(model.terrainAuto, { model.updateTerrainAuto(it) })
                    Text("  Download terrain automatically: when a tool needs height data for an area (prediction, site finder, link " +
                        "plan, network simulator), the missing 1° tiles are fetched from the public AWS terrain tiles (anywhere on land, " +
                        "about 11 MB each, kept at 90 m, about 1.5 MB). Not in offline mode.", fontSize = 12.sp)
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(enabled = !pickingMap, onClick = {
                        pickingMap = true
                        platform.pickMbtiles { path ->
                            pickingMap = false
                            if (path == null) return@pickMbtiles
                            val m = platform.openMbtiles(path)
                            when {
                                m == null -> msg = "Could not open $path as MBTiles"
                                !m.isRaster -> { msg = m.describe(); m.close() }
                                else -> {
                                    model.tiles.urlTemplate = "mbtiles:$path#{z}/{x}/{y}"
                                    model.tiles.attribution = m.attribution ?: m.name
                                    model.tiles.clearMemory()
                                    msg = "Using offline map: ${m.describe()}"
                                    m.bounds?.let { b -> model.map.centerOn((b[1] + b[3]) / 2, (b[0] + b[2]) / 2, (m.minZoom ?: 10).toDouble().coerceAtLeast(10.0)) }
                                    m.close()
                                }
                            }
                        }
                    }) { Text("Use MBTiles file…") }
                    OutlinedButton(onClick = { model.useBaseMap(BaseMap.STREETS) }) { Text("Online OSM tiles") }
                    OutlinedButton(onClick = { model.useBaseMap(BaseMap.SATELLITE) }) { Text("USGS satellite") }
                    if (platform.managesMbtilesCopies) TextButton(enabled = !pickingMap, onClick = { confirmRemoveMaps = true }) {
                        Text("Remove unused map copies…")
                    }
                }
                if (confirmRemoveMaps) AlertDialog(onDismissRequest = { confirmRemoveMaps = false },
                    title = { Text("Remove unused map copies?") },
                    text = { Text("This removes the app’s inactive MBTiles copies. Your original files and the active map are kept.") },
                    dismissButton = { TextButton(onClick = { confirmRemoveMaps = false }) { Text("Cancel") } },
                    confirmButton = { TextButton(onClick = {
                        confirmRemoveMaps = false
                        msg = runCatching { platform.removeUnusedMbtiles(activeMap) }
                            .fold({ "Removed $it unused map copies" }, { "Could not remove map copies: ${it.message}" })
                    }) { Text("Remove copies") } })
                Text("Viewed online tiles are cached for offline use. Bulk downloading from tile.openstreetmap.org is not allowed by its usage policy. " +
                    "For offline areas use a raster MBTiles file (PNG/JPEG/WebP; vector .pbf MBTiles are not supported), your own tile server, " +
                    "or a local file:// {z}/{x}/{y} folder.", fontSize = 11.sp, color = Pal.muted)
                }
                Fold("Community", model.shareSettings.let { c -> if (c.destination == meshsurvey.core.community.Destination.OFF) "off"
                    else c.destinationLabel + " · upload when you choose" }, open, { open = it }) {
                    CommunitySettings(model)
                }
                GroupHeader("Data and app")
                Fold("Data", "export, import, sessions, delete", open, { open = it }) {
                // Exports and the import read or write the whole log: built off the UI thread, errors reported (review GUI-08/FN-10)
                fun export(name: String, mime: String, build: () -> String) {
                    msg = "Preparing $name…"
                    scope.launch {
                        val text = try { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { build() } }
                            catch (e: Exception) { msg = "Export failed: ${e.message}"; return@launch }
                            // a full bundle of a big log can exceed a phone's memory: say so instead of closing the app
                            catch (e: OutOfMemoryError) { msg = "Export failed: the log is too big to export in one file on this device"; return@launch }
                        platform.saveText(name, mime, text) { msg = it?.let { p -> "Saved $p" } ?: "Not saved" }
                    }
                }
                // One Export button -> a labelled list: every format reachable on phones and desktop alike (same shared exporters)
                OutlinedButton(onClick = { exportOpen = true }) { Text("Export…") }
                if (exportOpen) AlertDialog(onDismissRequest = { exportOpen = false },
                    confirmButton = { TextButton(onClick = { exportOpen = false }) { Text("Cancel") } },
                    title = { Text("Export") },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            @Composable fun exportRow(label: String, note: String, go: () -> Unit) {
                                OutlinedButton(onClick = { exportOpen = false; go() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                    Column(Modifier.fillMaxWidth()) { Text(label); Text(note, fontSize = 11.sp, color = Pal.muted) }
                                }
                            }
                            exportRow("Observations (CSV)", "every logged reception, for spreadsheets") { export("meshsurvey-observations.csv", "text/csv") { Csv.observations(engine.store.observations()) } }
                            exportRow("Tests (CSV)", "controlled-test sends and results") { export("meshsurvey-tests.csv", "text/csv") { Csv.tests(engine.store.testTx()) } }
                            exportRow("Probes (CSV)", "TX pings, discovery, traces and traceroutes with what answered") { export("meshsurvey-probes.csv", "text/csv") { Csv.probes(engine.store.probes(limit = Int.MAX_VALUE)) } }
                            exportRow("Map data (GeoJSON)", "observations, track, tests and probes for GIS tools") { export("meshsurvey.geojson", "application/geo+json") {
                                GeoJson.export(engine.store.observations(), engine.store.track(), engine.store.testTx(), engine.store.probes(limit = Int.MAX_VALUE)) } }
                            exportRow("Full bundle (JSON)", "everything, to import on another device") {
                                val name = "meshsurvey-${engine.deviceId}.bundle.json"
                                msg = "Saving $name…"
                                // written a page at a time straight to the file: a big log no longer has to fit in memory
                                platform.saveLines(name, "application/json", { line -> Bundle.write(engine.store, engine.deviceId, engine.appVersion, engine.clock.wallMs(), out = line) }) {
                                    msg = it?.let { p -> "Saved $p" } ?: "Not saved" }
                            }
                            exportRow("Redacted bundle (JSON)", "to share: no notes, summaries or equipment descriptions, nothing inside your privacy zones") {
                                val name = "meshsurvey-${engine.deviceId}.redacted.bundle.json"
                                val red = meshsurvey.core.export.Redaction(model.shareSettings.zones)
                                msg = "Saving $name…"
                                platform.saveLines(name, "application/json", { line -> Bundle.write(engine.store, engine.deviceId, engine.appVersion, engine.clock.wallMs(), red, line) }) {
                                    msg = it?.let { p -> "Saved $p" + if (red.zones.isEmpty()) ". You have no privacy zones, so positions were kept; set them in Community." else "" } ?: "Not saved" }
                            }
                        }
                    })
                // Pick a bundle, see what it would add (a dry run stores nothing), then import or cancel.
                OutlinedButton(onClick = { platform.openLines { file ->
                  if (file == null) importMsg = "No file chosen (or it could not be read)"
                  else {
                    importMsg = "Checking the file…"; pendingBundle = null
                    scope.launch {
                        val r = try { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            Bundle.import(file, engine.store, engine.deviceId, engine.clock.wallMs(), dryRun = true) } }
                            catch (e: Exception) { meshsurvey.core.export.ImportResult(false, false, null, error = "Can't read the file: ${e.message}") }
                            catch (e: OutOfMemoryError) { meshsurvey.core.export.ImportResult(false, false, null, error = "The file is too big to import on this device") }
                        importMsg = r.previewText
                        if (r.error == null && !r.duplicateFile) pendingBundle = file
                    }
                  } } }) { Text("Import JSON bundle…") }
                pendingBundle?.let { file -> Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { pendingBundle = null; importMsg = "Importing…"
                        scope.launch {
                            importMsg = try {
                                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Bundle.import(file, engine.store, engine.deviceId, engine.clock.wallMs()) }
                                if (r.error == null && !r.duplicateFile) model.bundleImportVersion++
                                r.error ?: if (r.duplicateFile) "Already imported" else "Imported ${r.observations} observations, ${r.track} track points, ${r.testTx} tests, ${r.testRx} test receptions" +
                                    (if (r.alreadyHere > 0) " (${r.alreadyHere} already here, skipped)" else "")
                            } catch (e: Exception) { "Import failed: ${e.message}" }
                            catch (e: OutOfMemoryError) { "Import failed: the file is too big to import on this device (nothing was imported)" }
                        } }) { Text("Import it") }
                    TextButton(onClick = { pendingBundle = null; importMsg = "Not imported" }) { Text("Cancel") }
                } }
                importMsg?.let { Text(it, fontSize = 12.sp, color = Pal.warn) }
                ExternalImportsSection(model)
                SessionList(model)
                var contrib by remember { mutableStateOf(false) }
                TextButton(onClick = { contrib = !contrib }) { Text(if (contrib) "Hide community status" else "Community upload status…") }
                if (contrib) { SessionContributions(model, model.station.store.sessions().take(30)); DeletedSessionUploads(model) }
                if (!confirmDelete) TextButton(onClick = { confirmDelete = true }) { Text("Delete all logged data…", color = Pal.bad) }
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Delete all receptions, tracks, tests, probes, heard nodes and predictions? Settings, devices and the records needed " +
                        "to withdraw an upload are kept.", modifier = Modifier.weight(1f), fontSize = 12.sp)
                    TextButton(onClick = { confirmDelete = false
                        msg = if (engine.store.clearAll()) "All logged data deleted"
                            else "Not deleted: a session or an A/B test is still recording. Disconnect the radios first." }) { Text("Delete", color = Pal.bad) }
                    TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
                }
                }
                Fold("Quick checks", "${meshsurvey.ui.quick.QuickChecks.done(model.quickCheckResults(), engine.appVersion)} of " +
                    "${meshsurvey.ui.quick.QuickChecks.all.size} checked on this build", open, { open = it }) {
                Text("A minute or two of sample pictures to look at. For each, tap Looks right or Something's off, with a note if you " +
                    "like. Build, screen size and frame rate are filled in for you. Nothing here touches a radio.", fontSize = 12.sp)
                Button(onClick = { model.settingsOpen = false; model.quickChecksOpen = true },
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Start quick checks") }
                }
                Fold("Node builder preview", "Pre-alpha · look at a WisBlock part model from this device", open, { open = it }) {
                Text("Open a part's .glb and .json (for example from Astra's hardware pack) to see it at real size, alone or on " +
                    "RAK19007 slot A, with its measurements and any problems reading it. Part files stay on this device and nothing " +
                    "here touches a radio.", fontSize = 12.sp)
                Button(onClick = { model.settingsOpen = false; model.nodeBuilderOpen = true },
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Open node builder preview") }
                }
                val capPlatform = capabilityPlatform(platform.platformName)
                Fold("Radios and sources", sourcesSummary(capPlatform), open, { open = it }) { SourcesSection(capPlatform) }
                Fold("Updates", updatesSummary(model), open, { open = it }) { UpdatesSection(model) }
                Fold("About", "${engine.appVersion} · schema v${engine.store.schemaVersion()}", open, { open = it }) {
                if (meshsurvey.core.toolkit.BuildVariant.toolkitPrealpha) Text(meshsurvey.core.toolkit.BuildVariant.TOOLKIT_LABEL + ": an " +
                    "experimental build with its own data, separate from the stable app. It does not update itself and does not share to the community map.",
                    fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                if (meshsurvey.core.toolkit.BuildVariant.fieldEdition) TextButton(onClick = { model.settingsOpen = false; model.showWelcome = true }) { Text("Show the welcome again") }
                Text("MeshSurvey ${engine.edition} ${engine.appVersion} on ${platform.platformName} · device id ${engine.deviceId} · database schema v${engine.store.schemaVersion()}", fontSize = 12.sp)
                Text("Passive by default: this app only transmits when you start a controlled test to a device you registered. " +
                    "Map colours show measurements only; nothing is interpolated.", fontSize = 12.sp, color = Pal.muted)
                LicenseCreditsBlock()
                }
    }
    if (phone) androidx.compose.ui.window.Dialog(onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Settings", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp)) { body() }
            }
        }
    }
    // Desktop: wider than the default alert width (rows such as the tile URL and manual position wrapped badly) and taller.
    else AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
        modifier = Modifier.widthIn(min = 520.dp, max = 680.dp),
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        title = { Text("Settings") },
        text = { Column(Modifier.heightIn(max = 640.dp).verticalScroll(rememberScrollState())) { body() } })
}

/** A short heading above a group of settings rows. */
@Composable
private fun GroupHeader(title: String) {
    Text(title.uppercase(), style = androidx.compose.material3.MaterialTheme.typography.labelMedium, color = Pal.muted,
        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
}

/** One settings group: a header line with the current state; tapping opens it (one group open at a time). */
@Composable
private fun Fold(title: String, summary: String, open: String?, setOpen: (String?) -> Unit, content: @Composable () -> Unit) {
    val isOpen = open == title
    HorizontalDivider(color = Pal.divider)
    val phone = LocalUiVariant.current == UiVariant.ANDROID
    Row(Modifier.fillMaxWidth().heightIn(min = if (phone) 56.dp else 0.dp).clickable { setOpen(if (isOpen) null else title) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = if (phone) 16.sp else androidx.compose.ui.unit.TextUnit.Unspecified)
            if (!isOpen) Text(summary, fontSize = if (phone) 14.sp else 12.sp, color = Pal.muted, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Text(if (isOpen) "▾" else "▸", color = Pal.muted)
    }
    if (isOpen) Column(Modifier.padding(start = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

/** Selects the simulated GPS when the simulated radio is connected and no GPS is active. */
fun UiModel.gpsOptionsSim() { platform.gpsOptions().firstOrNull { it.id == SIM_GPS_ID }?.let { startGps(it) } }

const val SIM_GPS_ID = "sim"

/** Recent survey sessions of the shown radio's database, each deletable on its own (with confirmation). */
@Composable
private fun SessionList(model: UiModel) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) { Text(if (open) "Hide sessions" else "Sessions…") }
    if (open) SessionRows(model, limit = 30)
}

/** Sessions, newest first, each with a confirm-to-delete (a running session cannot be deleted). Used by Settings and History. */
@Composable
internal fun SessionRows(model: UiModel, limit: Int, onDeleted: () -> Unit = {}) {
    val store = model.engine.store
    var version by remember { mutableStateOf(0) }
    var confirm by remember { mutableStateOf<String?>(null) }
    val sessions = remember(version) { store.sessions().take(limit) }
    val counts = remember(version) { store.observationCountsBySession() }
    if (sessions.isEmpty()) Text("No sessions yet.", fontSize = 12.sp, color = Pal.muted)
    sessions.forEach { s ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${model.platform.formatDateTime(s.startedMs)} · ${s.preset ?: "?"} · ${counts[s.id] ?: 0} receptions", fontSize = 12.sp)
                Text(listOfNotNull(s.receiverNode?.let { meshsurvey.core.proto.MeshEnums.nodeId(it) }, s.protocol.takeIf { it != "meshtastic" },
                    s.status.name.lowercase(), s.originDevice?.let { "imported from $it" }, if (s.source == meshsurvey.core.model.Source.SIMULATED) "SIMULATED" else null)
                    .joinToString(" · "), fontSize = 11.sp, color = Pal.muted)
            }
            if (s.status == meshsurvey.core.model.SessionStatus.ACTIVE && s.originDevice == null) Text("logging", fontSize = 11.sp, color = Pal.ok)
            else if (confirm == s.id) {
                TextButton(onClick = { store.deleteSession(s.id); confirm = null; version++; onDeleted() }) { Text("Delete", color = Pal.bad) }
                TextButton(onClick = { confirm = null }) { Text("Keep") }
            } else TextButton(onClick = { confirm = s.id }) { Text("Delete…", color = Pal.bad) }
        }
    }
}

