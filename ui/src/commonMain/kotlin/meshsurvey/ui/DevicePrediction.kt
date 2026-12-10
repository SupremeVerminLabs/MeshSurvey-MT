package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.model.KnownNode
import meshsurvey.core.predict.CoverageBands
import meshsurvey.core.predict.CoveragePredictor
import meshsurvey.core.predict.PredictParams
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.predict.TerrainTile

/** Where the predicted transmitter stands. [target] links the prediction to a heard node for the comparison. */
private class TxChoice(val label: String, val lat: Double, val lon: Double, val target: String?)

private val CLIMATES = listOf(1 to "Equatorial", 2 to "Continental subtropical", 3 to "Maritime subtropical", 4 to "Desert",
    5 to "Continental temperate", 6 to "Maritime temperate, over land", 7 to "Maritime temperate, over sea")

/** The comparison's transmitter key for a known node: Meshtastic by node, MeshCore by the first key byte. */
private fun targetKey(n: KnownNode): String? = when (n.protocol) {
    "meshtastic" -> "mt:" + n.nodeId.lowercase()
    "meshcore" -> if (n.nodeId.length >= 2) "mc:" + n.nodeId.take(2).lowercase() else null
    else -> null
}

/**
 * Coverage prediction computed on this device from terrain tiles kept on it (NTIA ITM, the model the Site Planner uses).
 * Terrain is downloaded only when asked; the result is stored and shown exactly like an imported Site Planner prediction.
 */
@Composable
fun DevicePredictionDialog(model: UiModel, onDone: (String) -> Unit, onClose: () -> Unit) {
    val store = model.platform.terrain ?: run { onClose(); return }
    val scope = rememberCoroutineScope()
    val fix by model.engine.fix.collectAsState()
    val known = remember { model.engine.store.knownNodes().filter { it.lat != null && it.lon != null } }
    val choices = remember(fix) {
        buildList {
            fix?.let { add(TxChoice("My position (GPS)", it.lat, it.lon, null)) }
            add(TxChoice("Centre of the map", Mercator.lat(model.map.cy), Mercator.lon(model.map.cx), null))
            known.forEach { n -> add(TxChoice((n.name ?: n.nodeId) + " · " + (if (n.protocol == "meshcore") "MeshCore" else "Meshtastic"), n.lat!!, n.lon!!, targetKey(n))) }
        }
    }
    var tx by remember { mutableStateOf(choices.first()) }
    // settings as text, so half-typed numbers are allowed while editing
    var hTx by remember { mutableStateOf("2") }
    var hRx by remember { mutableStateOf("1") }
    var power by remember { mutableStateOf("22") }
    var gTx by remember { mutableStateOf("2.15") }
    var gRx by remember { mutableStateOf("2.15") }
    var cable by remember { mutableStateOf("0") }
    var freq by remember { mutableStateOf("915") }
    var radius by remember { mutableStateOf("30") }
    var clutter by remember { mutableStateOf("0") }
    var floor by remember { mutableStateOf("-130") }
    var climate by remember { mutableStateOf(5) }
    var advanced by remember { mutableStateOf(false) }

    var stored by remember { mutableStateOf<List<TerrainStore.Entry>>(emptyList()) }
    var noData by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var job by remember { mutableStateOf<Job?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var confirmArea by remember { mutableStateOf<TerrainAreas.Area?>(null) }
    var showTiles by remember { mutableStateOf(false) }
    suspend fun refresh() { stored = store.list(); noData = store.noData() }
    LaunchedEffect(Unit) { refresh() }

    fun num(s: String) = s.trim().replace(',', '.').toDoubleOrNull()
    val params = run {
        val v = listOf(hTx, hRx, power, gTx, gRx, cable, freq, radius, clutter, floor).map { num(it) }
        if (v.any { it == null }) null else PredictParams(lat = tx.lat, lon = tx.lon, txHeightM = v[0]!!, rxHeightM = v[1]!!, txPowerDbm = v[2]!!,
            txGainDbi = v[3]!!, rxGainDbi = v[4]!!, cableLossDb = v[5]!!, freqMhz = v[6]!!, radiusM = v[7]!! * 1000, clutterM = v[8]!!,
            floorDbm = v[9]!!, climate = climate)
    }
    val problems = params?.problems() ?: listOf("Fill in every number.")
    val needed = params?.let { Terrain.tilesFor(it.lat, it.lon, it.radiusM) } ?: emptyList()
    val have = stored.map { it.latS to it.lonW }.toSet()
    val missing = needed.filter { it !in have && Terrain.tileName(it.first, it.second) !in noData }
    val txTile = kotlin.math.floor(tx.lat).toInt() to kotlin.math.floor(tx.lon).toInt()

    fun downloadTiles(tiles: List<Pair<Int, Int>>) {
        if (model.offlineMode) { msg = "Offline mode is on (Settings): terrain cannot be downloaded."; return }
        job = scope.launch {
            var saved = 0; var none = 0; val failed = ArrayList<String>()
            var cancelled = false
            try {
                for ((i, t) in tiles.withIndex()) {
                    busy = "Downloading terrain ${i + 1} of ${tiles.size} (${Terrain.tileName(t.first, t.second)})…"
                    progress = i.toFloat() / tiles.size
                    when (val r = store.download(t.first, t.second)) {
                        is TerrainStore.Result.Saved -> saved++
                        is TerrainStore.Result.NoData -> none++
                        is TerrainStore.Result.Failed -> failed += "${r.name}: ${r.reason}"
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelled = true
            } catch (e: Exception) {
                failed += e.message ?: e.toString()
            } finally {
                // always release the dialog, also when cancelled (the cancel button and Close wait for job == null)
                withContext(NonCancellable) { try { refresh() } catch (_: Exception) {} }
                busy = null; job = null
            }
            msg = (if (cancelled) "Cancelled. " else "") + "Terrain: $saved downloaded" +
                (if (none > 0) ", $none with no land data (ocean)" else "") +
                (if (failed.isNotEmpty()) ". Failed: " + failed.take(3).joinToString("; ") + (if (failed.size > 3) " …" else "") else ".")
        }
    }

    fun importFiles() {
        model.platform.openFiles { files ->
            if (files.isEmpty()) return@openFiles
            job = scope.launch {
                val lines = ArrayList<String>()
                try {
                    for ((i, f) in files.withIndex()) {
                        busy = "Importing ${f.name} (${i + 1} of ${files.size})…"
                        progress = i.toFloat() / files.size
                        val bytes = try { withContext(Dispatchers.Default) { f.read() } }
                            catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (e: Exception) { lines += "${f.name}: ${e.message}"; continue }
                        store.import(f.name, bytes).forEach { r ->
                            lines += when (r) {
                                is TerrainStore.Result.Saved -> "${r.name} stored"
                                is TerrainStore.Result.NoData -> "${r.name}: no data"
                                is TerrainStore.Result.Failed -> "${r.name}: ${r.reason}"
                            }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    lines += "Cancelled."
                } catch (e: Exception) {
                    lines += "Import stopped: ${e.message ?: e}"
                } finally {
                    withContext(NonCancellable) { try { refresh() } catch (_: Exception) {} }
                    busy = null; job = null
                }
                msg = lines.joinToString("\n")
            }
        }
    }

    fun predict(p: PredictParams) {
        val choice = tx // the transmitter this run was started for, even if the menu changes while it runs
        job = scope.launch {
            try {
                busy = "Loading terrain…"; progress = 0f
                val tiles = ArrayList<TerrainTile>()
                for (t in Terrain.tilesFor(p.lat, p.lon, p.radiusM)) store.load(t.first, t.second)?.let { tiles += it }
                val pred = withContext(Dispatchers.Default) { CoveragePredictor(p, TerrainSet(tiles)) }
                busy = "Predicting (${pred.radialCount} directions)…"
                val started = model.engine.clock.wallMs()
                val grid = pred.run(model.platform.predictionWorkers) { progress = it }
                busy = "Drawing bands…"
                val name = "${choice.label.substringBefore(" · ")} · ${fmt(p.radiusM / 1000, 0)} km · ${fmt(p.txHeightM, 1)} m · on device"
                val json = withContext(Dispatchers.Default) { CoverageBands.geoJson(grid, p, name) }
                val db = model.engine.store
                val id = db.insertPrediction(name, null, json, model.engine.clock.wallMs())
                choice.target?.let { db.setPredictionTarget(id, it) }
                model.mapFilter = model.mapFilter.copy(predictionId = id)
                val secs = (model.engine.clock.wallMs() - started) / 1000.0
                val st = pred.stats
                onDone("Predicted in ${fmt(secs, 0)} s: strongest ${fmt(grid.maxDbm.toDouble(), 0)} dBm, bands from ${fmt(p.floorDbm, 0)} dBm in " +
                    "${fmt(p.stepDb, 0)} dB steps." +
                    (if (st.missing > 0) " ${fmt(st.missingShare * 100, 1)} % of the area had no terrain and was counted as sea level." +
                        (if (st.missingShare > 0.2) " Download or import the missing tiles for a usable map." else "") else "") +
                    (if (st.itmErrors > 0) " The model refused ${st.itmErrors} of ${st.samples} points (left blank)." else "") +
                    (if (choice.target == null) " Choose its transmitter in the list to compare it with measurements." else ""))
            } catch (e: kotlinx.coroutines.CancellationException) {
                msg = "Prediction cancelled."; throw e
            } catch (e: Throwable) {
                msg = "Prediction failed: ${e.message ?: e}"
            } finally { busy = null; job = null }
        }
    }

    AlertDialog(onDismissRequest = { if (job == null) onClose() },
        confirmButton = {
            if (job == null) Button(enabled = params != null && problems.isEmpty() && txTile in have, onClick = { params?.let { predict(it) } }) { Text("Predict") }
            else TextButton(onClick = { job?.cancel() }) { Text("Cancel") }
        },
        dismissButton = { if (job == null) TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("Predict on this device") },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Same model as the Meshtastic Site Planner (Longley-Rice / ITM over SRTM terrain), computed here. Terrain stays on this " +
                    "device and is downloaded only when you ask.", fontSize = 12.sp)
                Menu("Transmitter: ${tx.label}", choices.map { c -> c.label to { tx = c } })
                Text("${fmt(tx.lat, 5)}, ${fmt(tx.lon, 5)}", fontSize = 11.sp, color = Pal.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NumField("Antenna height m", hTx, Modifier.weight(1f)) { hTx = it }
                    NumField("Power dBm", power, Modifier.weight(1f)) { power = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NumField("Antenna gain dBi", gTx, Modifier.weight(1f)) { gTx = it }
                    NumField("Frequency MHz", freq, Modifier.weight(1f)) { freq = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NumField("Radius km", radius, Modifier.weight(1f)) { radius = it }
                    NumField("Receiver height m", hRx, Modifier.weight(1f)) { hRx = it }
                }
                TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Fewer settings" else "More settings (receiver, clutter, climate)") }
                if (advanced) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NumField("Receiver gain dBi", gRx, Modifier.weight(1f)) { gRx = it }
                        NumField("Cable loss dB", cable, Modifier.weight(1f)) { cable = it }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NumField("Clutter m", clutter, Modifier.weight(1f)) { clutter = it }
                        NumField("Lowest band dBm", floor, Modifier.weight(1f)) { floor = it }
                    }
                    Menu("Climate: " + CLIMATES.first { it.first == climate }.second, CLIMATES.map { (k, l) -> l to { climate = k } })
                    Text("Clutter: average height of trees and buildings between you and the transmitter (not over water); you stand on " +
                        "the ground among it. Lowest band: about your receiver's sensitivity (LongFast ≈ −130 to −139 dBm).", fontSize = 11.sp, color = Pal.muted)
                }
                problems.forEach { Text(it, fontSize = 12.sp, color = Pal.warn) }
                HorizontalDivider()
                Text("Terrain for this prediction: ${needed.size} tile${if (needed.size == 1) "" else "s"} (" +
                    needed.joinToString { Terrain.tileName(it.first, it.second) } + ")", fontSize = 12.sp)
                if (missing.isEmpty() && needed.isNotEmpty()) Text("All on this device.", fontSize = 12.sp, color = Pal.ok)
                else if (missing.isNotEmpty()) {
                    Text("Missing: ${missing.joinToString { Terrain.tileName(it.first, it.second) }}" +
                        (if (txTile !in have) " — the transmitter's own tile is needed before predicting." else " — missing areas count as sea level."),
                        fontSize = 12.sp, color = Pal.warn)
                    OutlinedButton(enabled = job == null, onClick = { downloadTiles(missing) }) {
                        Text("Download ${missing.size} tile${if (missing.size == 1) "" else "s"} (about ${missing.size * 11} MB)")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(enabled = job == null, onClick = { importFiles() }) { Text("Import terrain files…") }
                }
                Text("Import: GeoTIFF from USGS EarthExplorer (SRTM 1 Arc-Second), .hgt, .hgt.gz or a .zip of them. 30 m tiles are " +
                    "reduced to 90 m.", fontSize = 11.sp, color = Pal.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TerrainAreas.ALL.forEach { a ->
                        val left = a.tiles.filter { it !in have && Terrain.tileName(it.first, it.second) !in noData }
                        OutlinedButton(enabled = job == null && left.isNotEmpty(), onClick = { confirmArea = a }, modifier = Modifier.weight(1f)) {
                            Text(if (left.isEmpty()) "${a.name}: done" else "${a.name} (${left.size})", fontSize = 12.sp)
                        }
                    }
                }
                TextButton(onClick = { showTiles = !showTiles }) {
                    Text("Terrain on this device: ${stored.size} tile${if (stored.size == 1) "" else "s"}, " +
                        "${fmt(stored.sumOf { it.bytes } / 1_048_576.0, 1)} MB " + (if (showTiles) "▲" else "▼"))
                }
                if (showTiles) stored.forEach { e ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${e.name} · ${fmt(e.bytes / 1_048_576.0, 1)} MB", fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(enabled = job == null, onClick = { scope.launch { store.delete(e.name); refresh() } }) { Text("Delete") }
                    }
                }
                busy?.let { b ->
                    Text(b, fontSize = 12.sp)
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
                msg?.let { Text(it, fontSize = 12.sp, color = Pal.warn) }
            }
        })

    confirmArea?.let { a ->
        val left = a.tiles.filter { it !in have && Terrain.tileName(it.first, it.second) !in noData }
        AlertDialog(onDismissRequest = { confirmArea = null },
            confirmButton = { Button(onClick = { confirmArea = null; downloadTiles(left) }) { Text("Download") } },
            dismissButton = { TextButton(onClick = { confirmArea = null }) { Text("Cancel") } },
            title = { Text("Download terrain: ${a.name}") },
            text = {
                Text("${left.size} tiles: about ${left.size * 11} MB to download (Wi-Fi recommended), about ${(left.size * 3 + 1) / 2} MB kept on " +
                    "this device. Tiles over open ocean have no data and are skipped. You can cancel at any time; finished tiles are kept.", fontSize = 13.sp)
            })
    }
}

@Composable
private fun NumField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    val bad = value.trim().replace(',', '.').toDoubleOrNull() == null
    OutlinedTextField(value, onChange, label = { Text(label, fontSize = 11.sp) }, singleLine = true, isError = bad, modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}
