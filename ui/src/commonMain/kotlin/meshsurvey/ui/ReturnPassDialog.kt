package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.analysis.ReturnPass
import meshsurvey.core.map.Grid
import meshsurvey.core.model.Source
import meshsurvey.core.store.ObsFilter
import kotlin.math.roundToInt

/** A survey run to compare: its id, a label and how many receptions it holds. */
class RunChoice(val id: String, val label: String, val receptions: Int)

/** Return pass from the Tools list: pick a baseline run and a return run of the same route. Reads stored data only. */
@Composable
fun ReturnPassDialog(model: UiModel, onClose: () -> Unit) {
    val store = model.engine.store
    var runs by remember { mutableStateOf<List<RunChoice>?>(null) }
    LaunchedEffect(Unit) {
        runs = withContext(Dispatchers.Default) {
            store.sessions().sortedByDescending { it.startedMs }.take(40).mapNotNull { s ->
                val n = store.countObservations(ObsFilter(sessionId = s.id, sources = setOf(Source.LOCAL_RF)))
                if (n == 0) null else RunChoice(s.id, model.platform.formatDateTime(s.startedMs).take(16), n)
            }
        }
    }
    var base by remember { mutableStateOf<String?>(null) }
    var back by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ReturnPass.Result?>(null) }
    val grid = remember(model.mapFilter.cellM) { Grid(model.mapFilter.cellM.toDouble()) }
    LaunchedEffect(base, back, grid) {
        result = null
        val a = base; val b = back
        if (a != null && b != null && a != b) result = withContext(Dispatchers.Default) {
            ReturnPass.compare(store.observations(ObsFilter(sessionId = a)), store.observations(ObsFilter(sessionId = b)), grid)
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Return pass", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                ReturnPassBody(runs, base, back, { base = it }, { back = it }, result, model.mapFilter.cellM,
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp))
            }
        }
    }
}

/** The body, given the runs and a result (tests pass their own). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReturnPassBody(runs: List<RunChoice>?, base: String?, back: String?, onBase: (String) -> Unit, onBack: (String) -> Unit,
                   result: ReturnPass.Result?, cellM: Int, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val up = Color(0xFF2E7D32); val down = Color(0xFFB3261E)
    Column(modifier.testTag("rp"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Survey the same route again after a change, then compare the two runs square by square ($cellM m squares). " +
            "A square counts only when both runs have at least ${ReturnPass.MIN_SAMPLES} receptions there with a fix within ${ReturnPass.MAX_ACCURACY_M.roundToInt()} m.",
            fontSize = 13.sp, color = muted)
        if (runs == null) { Text("Reading your runs…"); return@Column }
        if (runs.size < 2) { Text("You need two runs with receptions. Survey the route once more and come back.", modifier = Modifier.testTag("rp.need")); return@Column }
        listOf("Baseline run" to (base to onBase), "Return run" to (back to onBack)).forEach { (title, pick) ->
            Text(title, fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                runs.take(12).forEach { r ->
                    FilterChip(pick.first == r.id, { pick.second(r.id) }, { Text("${r.label} · ${r.receptions}") },
                        modifier = Modifier.heightIn(min = Dimens.touch).testTag("rp.${if (title.startsWith("B")) "base" else "back"}.${r.id}"))
                }
            }
        }
        if (base != null && base == back) Text("Pick two different runs.", color = MaterialTheme.colorScheme.error)
        val r = result ?: return@Column
        r.warnings.forEach { Text(it, color = Pal.warn, fontSize = 13.sp) }
        val worst = r.worst
        val n = r.cells.size
        // Only a real drop counts as a drop and only a real gain as a gain: one square that got worse has no "biggest gain".
        val moves = if (n == 0) emptyList() else listOfNotNull(worst!!.change.takeIf { it < 0 }?.let { "biggest drop ${fmtDb(it)}" },
            r.best!!.change.takeIf { it > 0 }?.let { "biggest gain ${fmtDb(it)}" })
        Text(if (n == 0) "No square has enough from both runs to compare." else
            "$n square${if (n == 1) "" else "s"} compared. ${moves.joinToString(", ").replaceFirstChar { it.uppercase() }.ifEmpty { "No change" }} (return minus baseline, median SNR).",
            fontWeight = FontWeight.Bold, modifier = Modifier.testTag("rp.summary"))
        r.cells.sortedBy { it.change }.take(30).forEach { c ->
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f)).padding(8.dp)) {
                Text(fmtDb(c.change), color = if (c.change < 0) down else up, fontWeight = FontWeight.Bold, modifier = Modifier.width(76.dp))
                Text("${fmtDb(c.baseMedian)} → ${fmtDb(c.returnMedian)} · ${c.baseN} and ${c.returnN} receptions", fontSize = 13.sp)
            }
        }
        if (r.excluded.isNotEmpty()) {
            Text("${r.excluded.size} squares can't be compared yet", fontWeight = FontWeight.Bold, modifier = Modifier.testTag("rp.excluded"))
            r.excluded.groupBy { it.why }.forEach { (why, list) -> Text("${list.size} · ${why.words}", fontSize = 13.sp, color = muted) }
            Text("Visit these again first. A change between runs is a measurement, not proof of what caused it.", fontSize = 12.sp, color = muted)
        }
    }
}

private fun fmtDb(v: Double) = ((v * 10).roundToInt() / 10.0).let { (if (it > 0) "+" else "") + it.toString().replace("-", "−") + " dB" }
