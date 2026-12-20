package meshsurvey.ui.projects

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import meshsurvey.core.projects.CoverageReplay
import meshsurvey.core.projects.CoverageReplay.CellState
import meshsurvey.core.projects.GridRow
import meshsurvey.core.projects.Project
import meshsurvey.ui.Button
import meshsurvey.ui.Condensed
import meshsurvey.ui.Dimens
import meshsurvey.ui.GearPanel
import meshsurvey.ui.GearPill
import meshsurvey.ui.MonoFamily
import meshsurvey.ui.OutlinedButton
import meshsurvey.ui.Pal
import meshsurvey.ui.StageInk
import meshsurvey.ui.TextButton
import meshsurvey.ui.UiModel
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Coverage Time Machine. The grid stays put across dates; Before and After show the share of known sends received per cell,
 * Change shows the difference in percentage points for cells tested on both dates with enough sends. Unobserved cells are
 * never painted as losses.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReplayPanel(model: UiModel, p: Project) {
    val st = model.projects
    val rows = p.grid
    var pending by remember { mutableStateOf<Pair<List<GridRow>, Boolean>?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    GearPanel("R0", "COVERAGE REPLAY") {
        Text("Compare a controlled coverage test before and after a change (a new antenna, a moved relay). Only squares tested on both dates " +
            "with enough sends are compared. Passive listening has no send count, so it can't go in here.", fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!st.demo) OutlinedButton(onClick = {
                model.platform.openText { text ->
                    if (text == null) return@openText
                    when (val r = CoverageReplay.parse(text)) {
                        is CoverageReplay.Parsed.Ok -> { pending = r.rows to r.restoresExample; msg = null }
                        is CoverageReplay.Parsed.Bad -> { pending = null; msg = "Not imported" + (if (r.line > 0) " (line ${r.line})" else "") + ": ${r.reason}. Nothing changed." }
                    }
                }
            }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Import CSV…") }
            if (!st.demo && rows.isEmpty()) OutlinedButton(onClick = { pending = CoverageReplay.EXAMPLE to true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Try the example") }
            if (rows.isNotEmpty()) OutlinedButton(onClick = {
                model.platform.saveText("meshsurvey-coverage.csv", "text/csv", CoverageReplay.csv(rows)) { msg = it?.let { p -> "Saved $p (private: has dates and cells)" } ?: "Not saved" }
            }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save CSV") }
        }
        Text("CSV: ${CoverageReplay.HEADER} · YYYY-MM-DD · one series word · whole-number cells · 1 to 1,000,000 sent · received 0 to sent · 2 to 60 dates",
            fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted)
        pending?.let { (newRows, ex) ->
            Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (ex) "This is the built-in example (made-up counts). Show it in this project?"
                    else "Use ${newRows.size} rows, series ${newRows.first().series}, ${CoverageReplay.dates(newRows).size} dates" +
                        (if (rows.isNotEmpty()) ", replacing the ${rows.size} rows here?" else "?"), fontSize = 13.sp, color = Pal.warn)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { st.update(p.copy(grid = newRows)); pending = null }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Use them") }
                    OutlinedButton(onClick = { pending = null }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Cancel") }
                }
            }
        }
        msg?.let { Text(it, fontSize = 12.sp, color = if (it.startsWith("Not imported")) Pal.bad else Pal.muted) }
    }
    if (rows.isNotEmpty() && CoverageReplay.validate(rows) == null) ReplayView(model, rows)
}

private enum class View(val label: String) { BEFORE("Before"), AFTER("After"), CHANGE("Change") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplayView(model: UiModel, rows: List<GridRow>) {
    val dates = remember(rows) { CoverageReplay.dates(rows) }
    var before by remember(rows) { mutableStateOf(0) }
    var after by remember(rows) { mutableStateOf(dates.size - 1) }
    var view by remember { mutableStateOf(View.CHANGE) }
    var threshold by remember { mutableStateOf(CoverageReplay.DEFAULT_THRESHOLD) }
    var playing by remember { mutableStateOf(false) }
    var picked by remember(rows) { mutableStateOf<Pair<Int, Int>?>(null) }
    var table by remember { mutableStateOf(false) }
    var showAgg by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        for (i in (before + 1) until dates.size) { after = i; delay(1_300) }
        playing = false
    }
    if (after <= before) after = (before + 1).coerceAtMost(dates.size - 1)
    val ok = before < after
    val summary = if (ok) CoverageReplay.compare(rows, dates[before], dates[after], threshold) else null
    val cells = if (ok) CoverageReplay.cells(rows, dates[before], dates[after], threshold) else emptyList()
    val example = rows.first().series == CoverageReplay.EXAMPLE_SERIES

    GearPanel("R1", if (example) "EXAMPLE · MADE-UP COUNTS" else "SERIES ${rows.first().series.uppercase()}") {
        Text("BASELINE (BEFORE)", style = Condensed, fontSize = 11.sp, color = Pal.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            dates.dropLast(1).forEachIndexed { i, d -> GearPill(d, i == before) { before = i; playing = false } }
        }
        Text("COMPARED DATE (AFTER)", style = Condensed, fontSize = 11.sp, color = Pal.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            dates.forEachIndexed { i, d -> if (i > before) GearPill(d, i == after) { after = i; playing = false } }
            if (dates.size > 2) GearPill(if (playing) "Stop" else "▶ Play dates", playing) { playing = !playing }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            View.entries.forEach { v -> GearPill(v.label, view == v) { view = v } }
            Text("Min sends", fontSize = 13.sp, color = Pal.muted)
            listOf(5, 10, 20).forEach { t -> GearPill("$t", threshold == t) { threshold = t } }
        }
        summary?.let { s ->
            Text("${s.paired} compared · ${s.missing} tested on one date only · ${s.thin} too few sends" +
                (s.meanChangePP?.let { " · mean change ${sign(it)} pp" } ?: " · no estimate (nothing to compare)"),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("${s.improved} better, ${s.declined} worse, ${s.unchanged} the same. This describes the change; it doesn't show what caused it. " +
                "Min sends is a display filter, not a significance test.", fontSize = 12.sp, color = Pal.muted)
        }
        val xs = rows.map { it.x }; val ys = rows.map { it.y }
        val minX = xs.min(); val maxX = xs.max(); val minY = ys.min(); val maxY = ys.max()
        val cols = maxX - minX + 1; val lines = maxY - minY + 1
        val shown = when (view) {
            View.BEFORE -> CoverageReplay.window(rows, dates[before]).counts.associate { (it.cell.east to it.cell.north) to it.percentage }
            View.AFTER -> CoverageReplay.window(rows, dates[after]).counts.associate { (it.cell.east to it.cell.north) to it.percentage }
            View.CHANGE -> emptyMap()
        }
        val byCell = cells.associateBy { it.x to it.y }
        val bad = Pal.bad; val warn = Pal.warn; val good = Pal.ok; val grid = Pal.divider; val muted = Pal.muted; val ink = MaterialTheme.colorScheme.onSurface
        // squares at most 44 dp, so a small test stays small and a big one still fits
        Canvas(Modifier.widthIn(max = (cols * 44).coerceAtMost(560).dp).fillMaxWidth().aspectRatio(cols.toFloat() / lines.coerceAtLeast(1))
            .semantics { contentDescription = "Coverage grid, ${view.label}. Use Show as table for every cell." }
            .pointerInput(cols, lines, minX, maxY) {
                detectTapGestures { o ->
                    val cw = size.width / cols.toFloat(); val ch = size.height / lines.toFloat()
                    picked = (minX + (o.x / cw).toInt()) to (maxY - (o.y / ch).toInt())
                }
            }) {
            val cw = size.width / cols; val ch = size.height / lines
            for (x in minX..maxX) for (y in minY..maxY) {
                val tl = Offset((x - minX) * cw, (maxY - y) * ch)
                val sz = Size(cw - 2f, ch - 2f)
                val fill: Color? = when (view) {
                    View.CHANGE -> byCell[x to y]?.let { c ->
                        when (c.state) {
                            CellState.PAIRED -> { val d = c.changePP!!; val a = (abs(d) / 40.0).coerceIn(0.15, 1.0).toFloat()
                                if (abs(d) < 0.5) muted.copy(alpha = 0.45f) else (if (d > 0) good else bad).copy(alpha = a) }
                            CellState.THIN -> muted.copy(alpha = 0.25f)
                            else -> null
                        }
                    }
                    else -> shown[x to y]?.let { pc -> val f = (pc / 100.0).toFloat(); if (f < 0.5f) lerp(bad, warn, f * 2) else lerp(warn, good, (f - 0.5f) * 2) }
                }
                if (fill != null) drawRect(fill, tl, sz)
                drawRect(grid, tl, sz, style = Stroke(1f))
                val cs = byCell[x to y]?.state
                // tested on one date only: a light cross, never a colour (an untested square is simply empty)
                if (view == View.CHANGE && (cs == CellState.MISSING_BEFORE || cs == CellState.MISSING_AFTER))
                    drawLine(muted, tl, Offset(tl.x + sz.width, tl.y + sz.height), 1.5f)
                if (picked == (x to y)) drawRect(ink, tl, sz, style = Stroke(3f))
            }
        }
        Text(when (view) {
            View.CHANGE -> "Green: better · red: worse · grey: about the same · faint: too few sends · crossed: tested on one date only · empty: not tested"
            else -> "Red to green: share of known sends received · empty: not tested on this date"
        }, fontSize = 11.sp, color = Pal.muted)
        picked?.let { (x, y) ->
            val c = byCell[x to y]
            Text("Square east $x, north $y: " + when {
                c == null -> "not tested on either date"
                else -> listOfNotNull(c.before?.let { "before ${it.received}/${it.sent} (${it.percentage.roundToInt()} %)" } ?: "not tested before",
                    c.after?.let { "after ${it.received}/${it.sent} (${it.percentage.roundToInt()} %)" } ?: "not tested after",
                    c.changePP?.let { "change ${sign(it)} pp" }, if (c.state == CellState.THIN) "too few sends to compare" else null).joinToString(" · ")
            }, fontSize = 13.sp, color = StageInk.rx)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { table = !table }) { Text(if (table) "Hide table" else "Show as table") }
            summary?.let { TextButton(onClick = { showAgg = !showAgg }) { Text(if (showAgg) "Hide shareable summary" else "Shareable summary") } }
        }
        if (table) SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                cells.forEach { c ->
                    Text("E ${c.x}, N ${c.y}: " + (c.before?.let { "${it.received}/${it.sent}" } ?: "-") + " → " + (c.after?.let { "${it.received}/${it.sent}" } ?: "-") +
                        " · " + when (c.state) { CellState.PAIRED -> "${sign(c.changePP!!)} pp"; CellState.THIN -> "too few sends"; CellState.MISSING_BEFORE -> "not tested before"; CellState.MISSING_AFTER -> "not tested after" },
                        fontFamily = MonoFamily, fontSize = 12.sp)
                }
            }
        }
        if (showAgg && summary != null) {
            val json = CoverageReplay.aggregateJson(summary, threshold)
            Text("The whole file: counts and the mean change only, no dates, squares, series or notes. Check even these numbers before sharing.", fontSize = 12.sp, color = Pal.muted)
            SelectionContainer { Text(json, fontFamily = MonoFamily, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().background(Pal.overlay.copy(alpha = 0.4f)).padding(8.dp)) }
            OutlinedButton(onClick = { model.platform.saveText("meshsurvey-coverage-change.json", "application/json", json) { msg = it?.let { p -> "Saved $p" } ?: "Not saved" } },
                modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save summary") }
        }
        msg?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
    }
}

private fun sign(v: Double): String { val r = (v * 10).roundToInt() / 10.0; return (if (r > 0) "+" else "") + r }
