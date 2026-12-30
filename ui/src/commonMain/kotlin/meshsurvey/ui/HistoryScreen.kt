package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import meshsurvey.core.history.DayRecord
import meshsurvey.core.history.History
import meshsurvey.core.history.HistoryPage
import meshsurvey.core.proto.MeshEnums
import kotlin.math.ln
import kotlin.math.max

/**
 * Past survey days, newest first, each named by its date and the place it mostly covered. Opening a day shows the map for
 * that day only (tracks, coverage, receptions), with the same layers, filters and prediction comparison as the Map tab.
 */
@Composable
fun HistoryScreen(model: UiModel) {
    val store = model.engine.store
    var refresh by remember { mutableStateOf(0) }
    var page by remember(store, refresh, model.bundleImportVersion) { mutableStateOf<HistoryPage?>(null) }
    var beforeMs by remember(store, refresh, model.bundleImportVersion) { mutableStateOf<Long?>(null) }
    var open by remember(store) { mutableStateOf<DayRecord?>(null) }
    var sessionsOpen by remember { mutableStateOf(false) }
    var allSessionsOpen by remember { mutableStateOf(false) }

    LaunchedEffect(store, refresh, model.bundleImportVersion, beforeMs) {
        val cursor = beforeMs
        val next = withContext(Dispatchers.Default) {
            store.historyPage(cursor, model.platform::localDayStart, model.platform::utcOffsetMs, model.places())
        }
        page = if (cursor == null) next else next.copy(days = page?.days.orEmpty() + next.days)
    }
    // the day window applies only inside History
    DisposableEffect(Unit) { onDispose { model.mapFilter = model.mapFilter.copy(window = null) } }

    // Astra phone layout (frames 31–37): the list, a day's summary with its minute chart, and "Review one minute" while reviewing.
    // The day's map with drive replay stays one tap away (Open on map).
    val ax = Ax.on && LocalUiVariant.current == UiVariant.ANDROID
    var dayMap by remember(open) { mutableStateOf(false) }
    if (ax && model.review.reviewing) { meshsurvey.ui.review.AxReviewMinute(model); return }
    val d = open
    if (d != null && ax && !dayMap) {
        AxDaySummary(model, d, onBack = { open = null; model.mapFilter = model.mapFilter.copy(window = null) }, onMap = { dayMap = true })
        return
    }
    if (d != null) {
        if (ax) PlatformBackHandler(enabled = true) { dayMap = false }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().background(Pal.overlay).padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { if (ax) dayMap = false else { open = null; model.mapFilter = model.mapFilter.copy(window = null) } }) {
                    Text(if (ax) "‹ Summary" else "‹ Days") }
                Column(Modifier.weight(1f)) {
                    Text(dayTitle(model, d), fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                    Text(daySummary(model, d), fontSize = 11.sp, color = Pal.muted, maxLines = 2)
                }
                TextButton(onClick = { model.review.enter(d.firstMs, d.lastMs + 1, d.firstMs) }) { Text("Follow a minute") }
                if (!d.simulated) TextButton(onClick = { sessionsOpen = true }) { Text("Sessions") }
            }
            ReplayBar(model, d)
            if (sessionsOpen) androidx.compose.material3.AlertDialog(onDismissRequest = { sessionsOpen = false },
                confirmButton = { TextButton(onClick = { sessionsOpen = false }) { Text("Close") } },
                title = { Text("Sessions on this day") },
                text = {
                    Column(Modifier.androidxVerticalScroll()) {
                        val daySessions = remember(d) { store.sessions().filter { it.startedMs <= d.lastMs && (it.endedMs ?: Long.MAX_VALUE) >= d.firstMs } }
                        SessionResults(model, daySessions)
                        SessionContributions(model, daySessions)
                    }
                })
            MapScreen(model)
        }
        return
    }

    if (ax) {
        AxHistoryHome(model, page, loadingOlder = beforeMs != null && beforeMs == page?.olderBeforeMs,
            onOpen = { day ->
                open = day
                model.mapFilter = model.mapFilter.copy(window = day.firstMs..day.lastMs, range = TimeRange.ALL)
                day.bbox?.let { b -> model.map.centerOn((b[0] + b[1]) / 2, (b[2] + b[3]) / 2, zoomFor(b)) }
                model.centeredOnce = true
            },
            onOlder = { page?.olderBeforeMs?.let { beforeMs = it } },
            onRefresh = { beforeMs = null; refresh++ },
            onSessionDeleted = { beforeMs = null; refresh++ })
        return
    }

    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Survey history", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { allSessionsOpen = true }) { Text("Sessions") }
            TextButton(onClick = { refresh++ }) { Text("Refresh") }
        }
        if (allSessionsOpen) androidx.compose.material3.AlertDialog(onDismissRequest = { allSessionsOpen = false },
            confirmButton = { TextButton(onClick = { allSessionsOpen = false }) { Text("Close") } },
            title = { Text("All sessions") },
            text = {
                Column(Modifier.androidxVerticalScroll(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Deleting a session removes its receptions, track and probes from this device. Exports you already saved stay.",
                        fontSize = 11.sp, color = Pal.muted)
                    SessionRows(model, limit = 200, onDeleted = { beforeMs = null; refresh++ })
                }
            })
        val list = page?.days
        when {
            list == null -> Text("Reading the log…", color = Pal.muted)
            list.isEmpty() -> Text("Nothing logged yet. Connect a radio and survey; each day then appears here.", color = Pal.muted)
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(list, key = { it.dayKey }) { day ->
                    Card(Modifier.fillMaxWidth().clickable {
                        open = day
                        model.mapFilter = model.mapFilter.copy(window = day.firstMs..day.lastMs, range = TimeRange.ALL)
                        day.bbox?.let { b -> model.map.centerOn((b[0] + b[1]) / 2, (b[2] + b[3]) / 2, zoomFor(b)) }
                        model.centeredOnce = true
                    }) {
                        Column(Modifier.padding(10.dp)) {
                            Text(dayTitle(model, day), fontWeight = FontWeight.Bold)
                            Text(daySummary(model, day), fontSize = 12.sp, color = Pal.muted)
                            if (day.places.size > 1) Text("Also: " + day.places.drop(1).take(4).joinToString(", ") { it.first }, fontSize = 11.sp, color = Pal.muted)
                        }
                    }
                }
                page?.olderBeforeMs?.let { cursor ->
                    item {
                        TextButton(enabled = beforeMs != cursor, onClick = { beforeMs = cursor }) {
                            Text(if (beforeMs == cursor) "Reading older days…" else "Load older days")
                        }
                    }
                }
            }
        }
        Text("Place names: GeoNames (CC BY 4.0), looked up offline.", fontSize = 10.sp, color = Pal.muted)
    }
}

private fun dayTitle(model: UiModel, d: DayRecord) =
    model.platform.formatDay(d.firstMs) + " · " + History.title(d) + if (d.simulated) " · SIMULATED" else ""

private fun daySummary(model: UiModel, d: DayRecord): String = listOfNotNull(
    "${model.platform.formatTime(d.firstMs).take(5)}–${model.platform.formatTime(d.lastMs).take(5)}",
    "${d.receptions} receptions" + if (d.receptions > 0) " (${d.withPosition} with position)" else "",
    "${d.nodesHeard} nodes",
    d.bestSnr?.let { "best SNR ${fmt(it, 1)} dB" },
    if (d.distanceKm >= 0.1) "${fmt(d.distanceKm, 1)} km travelled" else null,
    d.presets.takeIf { it.isNotEmpty() }?.joinToString("/"),
    d.receivers.takeIf { it.size > 1 }?.let { "${it.size} radios" } ?: d.receivers.singleOrNull()?.let { MeshEnums.nodeId(it) },
    if ("meshcore" in d.protocols) (if (d.protocols.size > 1) "Meshtastic + MeshCore" else "MeshCore") else null,
).joinToString(" · ")

/** Map zoom that fits a bounding box (latMin, latMax, lonMin, lonMax) in roughly 600 px. */
private fun zoomFor(b: DoubleArray): Double {
    val span = max(b[3] - b[2], (b[1] - b[0]) * 1.4).coerceAtLeast(0.002)
    return (ln(600.0 / 256 * 360 / span) / ln(2.0) - 0.3).coerceIn(3.0, 16.0)
}

@Composable
private fun Modifier.androidxVerticalScroll(): Modifier = this.heightIn(max = 480.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())

/**
 * Drive replay: plays the day back on the map (track, points and tiles up to the moment shown), skipping idle gaps.
 * Dragging the slider scrubs; the end of the slider is the whole day.
 */
@Composable
private fun ReplayBar(model: UiModel, d: DayRecord) {
    val store = model.engine.store
    var t by remember(d) { mutableStateOf(d.lastMs) }
    var playing by remember(d) { mutableStateOf(false) }
    var speed by remember { mutableStateOf(120) }
    var stamps by remember(d) { mutableStateOf<List<Long>>(emptyList()) }
    // the signal trail under the slider: direct SNR over the day, with the stretches that have no GPS position hatched
    var trail by remember(d) { mutableStateOf<meshsurvey.ui.studies.Trail.Result?>(null) }
    LaunchedEffect(d) {
        val (st, tr) = withContext(Dispatchers.Default) {
            val track = store.track(d.firstMs, d.lastMs)
            val obs = store.observations(meshsurvey.core.store.ObsFilter(fromMs = d.firstMs, toMs = d.lastMs))
            (track.map { it.ms } + obs.map { it.rxMs }).sorted() to meshsurvey.ui.studies.Trail.build(track, obs, d.firstMs, d.lastMs)
        }
        stamps = st; trail = tr
    }
    LaunchedEffect(playing, speed, d) {
        if (!playing) return@LaunchedEffect
        if (t >= d.lastMs) t = d.firstMs
        while (playing && t < d.lastMs) {
            kotlinx.coroutines.delay(1000)
            var next = minOf(d.lastMs, t + speed * 1000L)
            // nothing recorded in this step: jump to the next recorded moment instead of playing an empty gap
            if (stamps.none { it in (t + 1)..next }) stamps.firstOrNull { it > next }?.let { next = it }
            t = minOf(d.lastMs, next)
        }
        playing = false
    }
    LaunchedEffect(t, d) { model.mapFilter = model.mapFilter.copy(window = d.firstMs..t) }
    val span = (d.lastMs - d.firstMs).coerceAtLeast(1)
    Column(Modifier.fillMaxWidth().background(Pal.overlay)) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { playing = !playing }) { Text(if (playing) "Pause" else "Replay") }
        androidx.compose.material3.Slider(value = ((t - d.firstMs).toFloat() / span), onValueChange = { playing = false; t = d.firstMs + (it * span).toLong() },
            modifier = Modifier.weight(1f))
        Text(model.platform.formatTime(t), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp))
        Menu("${speed}×", listOf(30, 120, 600).map { v -> "${v}× speed" to { speed = v } })
    }
    trail?.let { tr ->
        meshsurvey.ui.studies.TrailStrip(tr, t, { ms -> playing = false; t = ms.coerceIn(d.firstMs, d.lastMs) },
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 6.dp))
    }
    }
}
