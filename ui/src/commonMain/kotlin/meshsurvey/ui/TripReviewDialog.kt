@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.map.Grid
import meshsurvey.core.model.SurveySession
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.toolkit.SignalDistance
import meshsurvey.core.toolkit.TripReview

/**
 * Field Edition "Trip review": pick a recorded session and see what it covered: time, distance, how much of the GPS was
 * good, radio gaps, squares and new squares, receptions and nodes heard, with plain notes on anything that weakens it.
 * Read-only and offline; exports stay in Past surveys, as a separate explicit step.
 */
@Composable
fun TripReviewDialog(model: UiModel, onClose: () -> Unit) {
    val store = model.engine.store
    var sessions by remember { mutableStateOf<List<SurveySession>?>(null) }
    var pick by remember { mutableStateOf<SurveySession?>(null) }
    var review by remember { mutableStateOf<TripReview.Review?>(null) }
    val now = remember { model.engine.clock.wallMs() }
    var debriefFor by remember { mutableStateOf<String?>(null) }
    debriefFor?.let { id -> meshsurvey.ui.fieldviews.SurveyDebriefDialog(model, id) { debriefFor = null } }
    LaunchedEffect(Unit) {
        sessions = withContext(Dispatchers.Default) { store.sessions().take(20) }
        if (model.tripReviewFirst) { pick = sessions?.firstOrNull(); model.tripReviewFirst = false }
    }
    val grid = remember(model.mapFilter.cellM) { Grid(model.mapFilter.cellM.toDouble()) }
    LaunchedEffect(pick) {
        val s = pick ?: return@LaunchedEffect
        review = null
        review = withContext(Dispatchers.Default) {
            val end = s.endedMs ?: now
            TripReview.review(grid, s.startedMs, end, store.track(sessionId = s.id), store.observations(ObsFilter(sessionId = s.id)),
                store.track(toMs = s.startedMs), store.observations(ObsFilter(toMs = s.startedMs)))
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Trip review", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    if (model.station.isSimulated(model.engine)) Text("SIMULATED", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Pal.warn)
                    if (pick != null) TextButton(onClick = { pick = null }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Other trip") }
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val p = pick
                    if (p == null) {
                        Text("What one recorded trip covered. Read-only; nothing leaves this device. To share or back up a trip, use Past surveys.",
                            fontSize = 13.sp, color = Pal.muted)
                        val l = sessions
                        if (l == null) { Text("Reading your trips…", color = Pal.muted); return@Column }
                        if (l.isEmpty()) { Text("No recorded trips yet. Start a survey with a radio connected and it shows here.", fontSize = 13.sp); return@Column }
                        l.forEach { s ->
                            OutlinedButton(onClick = { pick = s }, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) {
                                Text("${model.platform.formatDateTime(s.startedMs)} · ${s.preset ?: "?"}" + if (s.endedMs == null) " · still running" else "",
                                    modifier = Modifier.weight(1f))
                            }
                        }
                        return@Column
                    }
                    Text("${model.platform.formatDateTime(p.startedMs)} · ${p.preset ?: "?"}", fontWeight = FontWeight.Bold)
                    val r = review
                    if (r == null) { Text("Working it out…", color = Pal.muted); return@Column }
                    val mins = r.durationMs / 60_000
                    listOf(
                        "Time" to (if (mins >= 60) "${mins / 60} h ${mins % 60} min" else "$mins min"),
                        "Distance" to SignalDistance.km(r.distanceM),
                        "Good GPS" to (r.usableGpsShare?.let { "${(it * 100).toInt()} % of positions within ${TripReview.USABLE_ACCURACY_M.toInt()} m" } ?: "no track"),
                        "Radio gaps" to if (r.gaps.isEmpty()) "none of 2 min or more" else "${r.gaps.size}, ${r.gaps.sumOf { it.minutes }.toInt()} min in all",
                        "Squares" to "${r.squares} (${model.mapFilter.cellM} m), ${r.newSquares} new",
                        "Heard" to "${r.receptions} packets from ${r.heardNodes} node IDs",
                    ).forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth()) { Text(k, Modifier.weight(0.35f), color = Pal.muted); Text(v, Modifier.weight(0.65f)) }
                    }
                    if (r.lines.isNotEmpty()) { HorizontalDivider(); r.lines.forEach { Text(it, fontSize = 13.sp) } }
                    Button(onClick = { debriefFor = p.id }, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) {
                        Text("Open the debrief: strongest areas, gaps and what to measure next")
                    }
                    OutlinedButton(onClick = { model.tabRequest = Tab.HISTORY; onClose() }, modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) {
                        Text("Export or back up in Past surveys")
                    }
                }
            }
        }
    }
}
