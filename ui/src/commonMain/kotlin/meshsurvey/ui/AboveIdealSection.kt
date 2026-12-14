package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.plan.SiteFinder
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.predict.TerrainTile

/**
 * Site finder "above ideal" (2A): the same scan with a taller mast, shown as an explicit what-if next to the planned height.
 * Origin, handheld, study area and radio settings stay the same; only the mast changes. Sites that appear only with the
 * taller mast are marked, and the map can switch between the two.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboveIdealSection(model: UiModel, planned: SiteFinder.Result, scanBusy: Boolean) {
    val scope = rememberCoroutineScope()
    var height by remember { mutableStateOf<Double?>(null) }
    var ideal by remember(planned.grid) { mutableStateOf<SiteFinder.Result?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var msg by remember { mutableStateOf<String?>(null) }
    val plannedM = planned.request.siteMastM
    val choices = listOf(10.0, 15.0, 20.0, 30.0).filter { it > plannedM }

    fun run(h: Double) {
        msg = null; ideal = null; height = h
        job = scope.launch {
            try {
                val r = planned.request.copy(siteMastM = h)
                val tiles = ArrayList<TerrainTile>()
                for (t in Terrain.tilesFor(r.originLat, r.originLon, r.studyRadiusM)) model.platform.terrain?.load(t.first, t.second)?.let { tiles += it }
                val set = TerrainSet(tiles)
                val ctx = coroutineContext
                val res = withContext(Dispatchers.Default) { SiteFinder.run(r, { la, lo -> set.known(la, lo) }, { !ctx.isActive }) { progress = it } }
                if (res == null) msg = "Cancelled." else ideal = res
            } catch (e: kotlinx.coroutines.CancellationException) { msg = "Cancelled."; throw e
            } catch (e: Throwable) { msg = "Failed: ${e.message ?: e}"
            } finally { job = null }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("What if the mast were taller?", fontWeight = FontWeight.Bold)
        Text("An optimistic what-if: the same scan with only the mast height changed. Everything else stays as planned " +
            "(${fmt(plannedM, 0)} m mast). Terrain only: no extra power is assumed and nothing here promises reception.", fontSize = 13.sp)
        if (choices.isEmpty()) Text("Your planned mast is already 30 m or more.", fontSize = 13.sp, color = Pal.muted)
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { h -> FilterChip(height == h, { if (job == null && !scanBusy) run(h) }, { Text("${fmt(h, 0)} m mast") }, Modifier.heightIn(min = Dimens.touch)) }
        }
        if (job != null) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Cancel") }
        }
        msg?.let { Text(it, fontSize = 13.sp) }
        val id = ideal; val h = height
        if (id != null && h != null) {
            val cmp = SiteFinder.compareMasts(planned, id)
            Text("With a ${fmt(h, 0)} m mast (assumed)", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
            id.emptyReason?.let { Text(it, fontSize = 13.sp, color = Pal.warn) }
            cmp.pairs.forEachIndexed { i, (s, p) ->
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("${i + 1}. ${fmt(s.distanceM / 1000, 1)} km ${compass(s.bearingDeg)} · adds ${km2(s.reach.addedM2)}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(if (p == null) "Only with the ${fmt(h, 0)} m mast: gone at your planned ${fmt(plannedM, 0)} m"
                        else "Also at ${fmt(plannedM, 0)} m, where it adds ${km2(p.reach.addedM2)}",
                        fontSize = 13.sp, color = if (p == null) Pal.warn else Pal.muted)
                }
            }
            if (cmp.plannedOnly.isNotEmpty()) Text("${cmp.plannedOnly.size} of your planned sites dropped out of this list because other sites " +
                "gained more from the taller mast. They still work at ${fmt(plannedM, 0)} m.", fontSize = 12.sp, color = Pal.muted)
            val onMap = model.siteFinder?.request?.siteMastM
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(onMap == plannedM, { model.siteFinder = planned; model.siteFinderPick = 0 }, { Text("Map: planned ${fmt(plannedM, 0)} m") }, Modifier.heightIn(min = Dimens.touch))
                FilterChip(onMap == h, { model.siteFinder = id; model.siteFinderPick = 0 }, { Text("Map: ${fmt(h, 0)} m what-if") }, Modifier.heightIn(min = Dimens.touch))
            }
            Text("Trees, buildings, where the antenna sits and the terrain data's 30 m squares can all change this order.", fontSize = 12.sp, color = Pal.muted)
        }
    }
}
