package meshsurvey.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.external.AprsImport
import meshsurvey.core.external.ChirpStackImport
import meshsurvey.core.external.ReticulumImport
import meshsurvey.core.external.ExternalObservation
import meshsurvey.core.radio.Capabilities

/**
 * Settings > Data: files from other networks (ChirpStack uplink events so far). Each importer shows only when the capability
 * matrix says this platform can read its files. Imported rows are listed by event with every receiver's own values; they are
 * kept out of MeshSurvey's own receptions, maps of mesh coverage and delivery figures.
 */
@Composable
fun ExternalImportsSection(model: UiModel) {
    val engine = model.engine
    val platform = capabilityPlatform(model.platform.platformName)
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    var version by remember { mutableStateOf(0) }
    val canChirp = Capabilities.enabled(Capabilities.Technology.LORAWAN, platform, Capabilities.Transport.FILE)
    val canAprs = Capabilities.enabled(Capabilities.Technology.APRS, platform, Capabilities.Transport.FILE)
    val canRns = Capabilities.enabled(Capabilities.Technology.RETICULUM, platform, Capabilities.Transport.FILE)
    if (!canChirp && !canAprs && !canRns) return
    Text("Files from other networks", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
    Text("Saved files only: nothing connects to a server, broker, APRS-IS or radio. These records stay separate from your own " +
        "radio receptions. Map > Layers > Imported from other networks shows their positions.", fontSize = 12.sp)
    fun importWith(run: (String) -> String) = model.platform.openText { text ->
        if (text == null) msg = "No file chosen (or it could not be read)"
        else { msg = "Importing…"; scope.launch {
            msg = try { withContext(Dispatchers.Default) { run(text) }.also { version++; model.bundleImportVersion++ } }
                catch (e: Exception) { "Import failed: ${e.message}" }
        } }
    }
    if (canChirp) OutlinedButton(onClick = { importWith { ChirpStackImport.import(it, engine.store).message } }) { Text("Import ChirpStack uplinks…") }
    if (canAprs) OutlinedButton(onClick = { importWith { AprsImport.import(it, engine.store).message } }) { Text("Import APRS station log (Dire Wolf)…") }
    if (canRns) OutlinedButton(onClick = { importWith { ReticulumImport.import(it, engine.store).message } }) { Text("Import Reticulum event export…") }
    msg?.let { Text(it, fontSize = 12.sp, color = Pal.warn) }
    val rows = remember(version) { engine.store.externalObservations(ChirpStackImport.TECHNOLOGY, limit = 200) }
    if (rows.isNotEmpty()) UplinkList(rows, model.platform::formatDateTime)
    val aprs = remember(version) { engine.store.externalCount(AprsImport.TECHNOLOGY) }
    if (aprs > 0) Text("$aprs APRS receptions imported", fontSize = 12.sp, color = Pal.muted, modifier = Modifier.padding(top = 4.dp))
    val rns = remember(version) { engine.store.externalCount(ReticulumImport.TECHNOLOGY) }
    if (rns > 0) Text("$rns Reticulum announces imported (only those on a radio interface count as heard over the air)", fontSize = 12.sp,
        color = Pal.muted, modifier = Modifier.padding(top = 4.dp))
}

/** The latest imported uplinks: device, time, and each gateway that heard it with its own RSSI and SNR. */
@Composable
private fun UplinkList(rows: List<ExternalObservation>, fmt: (Long) -> String) {
    val events = rows.groupBy { it.eventId }.entries.take(10)
    Text("Latest imported uplinks (${rows.map { it.eventId }.toSet().size} shown of the newest ${rows.size} gateway receptions)", fontSize = 12.sp,
        color = Pal.muted, modifier = Modifier.padding(top = 6.dp))
    for ((_, obs) in events) {
        val first = obs.first()
        Column(Modifier.padding(top = 4.dp)) {
            val name = first.detail?.takeIf { it.startsWith("device ") }?.removePrefix("device ")?.substringBefore(" · ")
            Text((name ?: first.identity) + (first.sourceMs?.let { " · ${fmt(it)}" } ?: "") +
                " · heard by ${obs.size} gateway" + (if (obs.size == 1) "" else "s") + (if ((first.hops ?: 0) > 0) " · through a relay" else ""),
                fontSize = 12.sp, fontWeight = FontWeight.Medium)
            obs.forEach { o ->
                Text("  ${o.observer?.removePrefix("gw:") ?: "unknown gateway"}: " +
                    (o.rssi?.let { "RSSI ${it.toInt()} dBm" } ?: "RSSI not given") + ", " +
                    (o.snr?.let { "SNR $it dB" } ?: "SNR not given") +
                    (if (o.observerLat == null) " · no gateway location" else ""), fontSize = 12.sp)
            }
        }
    }
}
