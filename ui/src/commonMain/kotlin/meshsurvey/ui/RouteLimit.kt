@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.map.Grid
import meshsurvey.core.model.SurveySession
import meshsurvey.core.toolkit.Corridor

/** "Along a trip" (toolkit): one recorded trip used as a route, and the squares along it once worked out. */
class RouteLimit {
    var trip by mutableStateOf<SurveySession?>(null)
    var corridor by mutableStateOf<Set<Long>?>(null)
}

/** The trip choice for [limit]: the latest recorded trips as chips, and a line on what counts as "along" it. */
@Composable
fun TripChips(model: UiModel, grid: Grid, limit: RouteLimit) {
    val store = model.engine.store
    var trips by remember { mutableStateOf<List<SurveySession>?>(null) }
    LaunchedEffect(Unit) {
        trips = withContext(Dispatchers.Default) { store.sessions().take(10) }
        if (limit.trip == null) limit.trip = trips?.firstOrNull()   // start with the newest trip
    }
    LaunchedEffect(limit.trip, grid) {
        val s = limit.trip
        limit.corridor = null
        limit.corridor = s?.let { withContext(Dispatchers.Default) { Corridor.cells(grid, store.track(sessionId = it.id)) } }
    }
    val l = trips
    if (l == null) { Text("Reading your trips…", color = Pal.muted, fontSize = 13.sp); return }
    if (l.isEmpty()) { Text("No recorded trips yet. A trip you record can then be used as the route.", fontSize = 13.sp); return }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        l.forEach { s ->
            FilterChip(limit.trip?.id == s.id, { limit.trip = s }, { Text("${model.platform.formatDateTime(s.startedMs)} · ${s.preset ?: "?"}") },
                modifier = Modifier.heightIn(min = Dimens.touch))
        }
    }
    Text(when {
        limit.trip == null || limit.corridor == null -> "Working out the route…"
        limit.corridor!!.isEmpty() -> "That trip has no positions with the radio ready, so it can't be used as a route."
        else -> "Only squares this trip passed through, and one square either side, count. Everything else is left out."
    }, fontSize = 12.sp, color = Pal.muted)
}
