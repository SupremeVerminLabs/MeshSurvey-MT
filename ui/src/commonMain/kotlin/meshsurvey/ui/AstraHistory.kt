package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.history.DayRecord
import meshsurvey.core.history.History
import meshsurvey.core.history.HistoryPage
import meshsurvey.core.review.ReviewLoader
import meshsurvey.core.review.ReviewTimeline
import meshsurvey.core.store.ObsFilter
import meshsurvey.ui.review.AxMinuteBars
import meshsurvey.ui.review.AxSubHeader
import meshsurvey.ui.review.axGapTitle
import meshsurvey.ui.review.axGaps
import meshsurvey.ui.review.axHm
import meshsurvey.ui.review.axSnrColor

/*
 * Astra frames 31 (Survey history) and 32 (Session summary and minute chart) on phones in the Standard and Bright sun themes.
 * Everything comes from the day records the History tab already reads and from the review timeline for one day; nothing is
 * sent and nothing is written except what the user saves (imports, bookmarks, session deletes go through the existing code).
 */

private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

/** Local calendar (year, month 1–12, day) of [ms], from the platform's UTC offset at that moment. */
internal fun axCivil(model: UiModel, ms: Long): Triple<Int, Int, Int> {
    val days = Math.floorDiv(ms + model.platform.utcOffsetMs(ms), 86_400_000L)
    // days since 1970-01-01 to a civil date (H. Hinnant's algorithm)
    val z = days + 719_468
    val era = Math.floorDiv(z, 146_097L)
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
    val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
    val y = (yoe + era * 400 + if (m <= 2) 1 else 0).toInt()
    return Triple(y, m, d)
}

/** "Dec 18" (with the year when it isn't this year). */
internal fun axMonthDay(model: UiModel, ms: Long): String {
    val (y, m, d) = axCivil(model, ms)
    val nowY = axCivil(model, model.engine.clock.wallMs()).first
    return MONTHS[m - 1].take(3) + " $d" + if (y != nowY) ", $y" else ""
}

private fun axMonthHeader(model: UiModel, ms: Long): String {
    val (y, m, _) = axCivil(model, ms)
    val nowY = axCivil(model, model.engine.clock.wallMs()).first
    return MONTHS[m - 1] + if (y != nowY) " $y" else ""
}

/** 18m 42s under an hour, 54 min, 2 h 05 min. */
internal fun axDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "${s}s"
        s < 20 * 60 -> "${s / 60}m ${(s % 60).toString().padStart(2, '0')}s"
        s < 3600 -> "${(s + 30) / 60} min"
        else -> "${s / 3600} h ${((s % 3600) / 60).toString().padStart(2, '0')} min"
    }
}

private fun dayLine(d: DayRecord): String = listOf(
    "${d.receivers.size} radio${if (d.receivers.size == 1) "" else "s"}",
    "${d.receptions} reception${if (d.receptions == 1) "" else "s"}",
    axDuration(d.lastMs - d.firstMs),
).joinToString(" · ")

private fun dayName(model: UiModel, d: DayRecord) = axMonthDay(model, d.firstMs) + " · " + History.title(d)

/**
 * Frame 31: Days / Sessions / Bookmarks. Days groups the stored days by month, the newest as a card with a sketch of its track
 * and signal squares, older ones as rows. Sessions lists sessions (with delete) as before; Bookmarks opens a saved minute.
 */
@Composable
internal fun AxHistoryHome(
    model: UiModel, page: HistoryPage?, loadingOlder: Boolean,
    onOpen: (DayRecord) -> Unit, onOlder: () -> Unit, onRefresh: () -> Unit, onSessionDeleted: () -> Unit,
) {
    val t = Ax.tk
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AxSegmented(listOf("Days", "Sessions", "Bookmarks"), tab) { tab = it }
        when (tab) {
            1 -> AxPanel {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Deleting a session removes its receptions, track and probes from this device. Exports you already saved stay.",
                        fontSize = 13.sp, color = t.secondary)
                    SessionRows(model, limit = 200, onDeleted = onSessionDeleted)
                }
            }
            2 -> AxBookmarkList(model)
            else -> {
                val list = page?.days
                when {
                    list == null -> Text("Reading the log…", fontSize = 15.sp, color = t.secondary)
                    list.isEmpty() -> Text("Nothing logged yet. Connect a radio and survey; each day then appears here.", fontSize = 15.sp, color = t.secondary)
                    else -> {
                        var lastMonth: String? = null
                        list.forEachIndexed { i, day ->
                            val month = axMonthHeader(model, day.firstMs)
                            if (month != lastMonth) {
                                Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(top = if (lastMonth == null) 4.dp else 10.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(month.uppercase(), style = axLabel(15.sp), color = t.secondary, modifier = Modifier.weight(1f))
                                    if (lastMonth == null) Text("Local records", style = androidx.compose.ui.text.TextStyle(fontSize = 15.sp), color = t.accent,
                                        fontWeight = FontWeight.Bold)
                                }
                                lastMonth = month
                            }
                            if (i == 0) AxNewestDay(model, day) { onOpen(day) } else AxDayRow(model, day) { onOpen(day) }
                        }
                        page?.olderBeforeMs?.let {
                            AxSecondaryButton(if (loadingOlder) "Reading older days…" else "Load older days", Modifier.fillMaxWidth(),
                                enabled = !loadingOlder, onClick = onOlder)
                        }
                    }
                }
                AxImportSurvey(model)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Place names: GeoNames (CC BY 4.0), looked up offline.", fontSize = 12.sp, color = t.secondary, modifier = Modifier.weight(1f))
                    Box(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "Refresh", onClick = onRefresh).padding(start = 12.dp),
                        contentAlignment = Alignment.CenterEnd) { Text("Refresh", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.accent) }
                }
            }
        }
    }
}

@Composable
private fun AxNewestDay(model: UiModel, d: DayRecord, onClick: () -> Unit) {
    val t = Ax.tk
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Open ${dayName(model, d)}", onClick = onClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(10.dp)).background(t.raised)
            .border(t.outlineWidth.dp, t.stroke.copy(alpha = 0.75f), RoundedCornerShape(10.dp))) {
            AxDaySketch(model, d, Modifier.fillMaxSize())
            Row(Modifier.padding(10.dp).clip(RoundedCornerShape(8.dp)).background(t.panel).border(1.dp, t.stroke, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AxIcon("map", size = 18.dp, tint = t.text)
                Text(History.title(d), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (d.simulated) Box(Modifier.align(Alignment.TopEnd).padding(10.dp)) { AxTag("Simulated", t.warning) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(dayName(model, d), style = Condensed.copy(fontSize = 27.sp), color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            AxIcon("right", size = 24.dp, tint = t.text)
        }
        Text(dayLine(d).replace(" · ", "  /  "), fontSize = 16.sp, color = t.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AxDayRow(model: UiModel, d: DayRecord, onClick: () -> Unit) {
    val t = Ax.tk
    AxPanel(Modifier.clickable(onClickLabel = "Open ${dayName(model, d)}", onClick = onClick)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(t.selectedSurface), contentAlignment = Alignment.Center) {
                AxIcon("history", size = 22.dp, tint = t.accent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(dayName(model, d) + if (d.simulated) " · SIMULATED" else "", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = t.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(dayLine(d), fontSize = 14.sp, color = t.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            AxIcon("right", size = 22.dp, tint = t.secondary)
        }
    }
}

/** The newest day's preview: its recorded track and its receptions binned into squares in the signal colours (best SNR per square). */
@Composable
private fun AxDaySketch(model: UiModel, d: DayRecord, modifier: Modifier) {
    val t = Ax.tk
    val store = model.engine.store
    var sk by remember(d.dayKey, d.lastMs) { mutableStateOf<Sketch?>(null) }
    LaunchedEffect(d.dayKey, d.lastMs) {
        sk = withContext(Dispatchers.Default) {
            runCatching {
                val tr = store.track(d.firstMs, d.lastMs + 1).filter { it.originDevice == null }
                val trStep = tr.size / 1200 + 1
                val tk = tr.filterIndexed { i, _ -> i % trStep == 0 }
                val obs = store.observations(ObsFilter(fromMs = d.firstMs, toMs = d.lastMs + 1)).filter { it.lat != null && it.lon != null }
                val obStep = obs.size / 20_000 + 1
                val ok = obs.filterIndexed { i, _ -> i % obStep == 0 }
                Sketch(DoubleArray(tk.size * 2) { i -> if (i % 2 == 0) tk[i / 2].lat else tk[i / 2].lon },
                    DoubleArray(ok.size * 2) { i -> if (i % 2 == 0) ok[i / 2].lat!! else ok[i / 2].lon!! },
                    DoubleArray(ok.size) { i -> ok[i].snr ?: Double.NaN })
            }.getOrNull()
        }
    }
    val s = sk
    if (s == null || (s.track.size < 4 && s.heard.isEmpty())) {
        if (s != null) Box(modifier, contentAlignment = Alignment.Center) {
            Text("No positions recorded this day", fontSize = 14.sp, color = t.secondary)
        }
        return
    }
    val line = t.secondary.copy(alpha = 0.55f); val grid = t.divider.copy(alpha = 0.5f)
    Canvas(modifier.semantics { contentDescription = "Sketch of the day's track and signal squares" }) {
        var la0 = Double.MAX_VALUE; var la1 = -Double.MAX_VALUE; var lo0 = Double.MAX_VALUE; var lo1 = -Double.MAX_VALUE
        fun take(a: DoubleArray) { var i = 0; while (i < a.size) { la0 = minOf(la0, a[i]); la1 = maxOf(la1, a[i]); lo0 = minOf(lo0, a[i + 1]); lo1 = maxOf(lo1, a[i + 1]); i += 2 } }
        take(s.track); take(s.heard)
        val k = kotlin.math.cos(Math.toRadians((la0 + la1) / 2))
        val pad = 18.dp.toPx()
        val spanX = ((lo1 - lo0) * k).coerceAtLeast(1e-5); val spanY = (la1 - la0).coerceAtLeast(1e-5)
        val sc = minOf((size.width - 2 * pad) / spanX, (size.height - 2 * pad) / spanY)
        val ox = (size.width - spanX * sc) / 2; val oy = (size.height - spanY * sc) / 2
        fun x(lo: Double) = (ox + (lo - lo0) * k * sc).toFloat()
        fun y(la: Double) = (size.height - oy - (la - la0) * sc).toFloat()
        // faint grid so an empty stretch still reads as a map area
        val g = 32.dp.toPx(); var gx = g; while (gx < size.width) { drawLine(grid, Offset(gx, 0f), Offset(gx, size.height), 1f); gx += g }
        var gy = g; while (gy < size.height) { drawLine(grid, Offset(0f, gy), Offset(size.width, gy), 1f); gy += g }
        if (s.track.size >= 4) {
            val p = Path(); var i = 0
            while (i < s.track.size) { val px = x(s.track[i + 1]); val py = y(s.track[i]); if (i == 0) p.moveTo(px, py) else p.lineTo(px, py); i += 2 }
            drawPath(p, line, style = Stroke(2.dp.toPx()))
        }
        val cell = 10.dp.toPx()
        val best = HashMap<Long, Double>()
        var i = 0
        while (i < s.heard.size) {
            val cx = (x(s.heard[i + 1]) / cell).toInt(); val cy = (y(s.heard[i]) / cell).toInt()
            val key = cx.toLong() * 100_000L + cy
            val v = s.snr[i / 2]
            val cur = best[key]
            if (cur == null || (!v.isNaN() && (cur.isNaN() || v > cur))) best[key] = v
            i += 2
        }
        val sq = cell * 0.78f
        best.forEach { (key, v) ->
            val cx = (key / 100_000L).toInt(); val cy = (key % 100_000L).toInt()
            drawRect(axSnrColor(if (v.isNaN()) null else v), Offset(cx * cell + (cell - sq) / 2, cy * cell + (cell - sq) / 2), Size(sq, sq))
        }
    }
}

/** A day's sketch data: track and reception positions as lat, lon pairs, and each reception's SNR (NaN when unknown). */
private class Sketch(val track: DoubleArray, val heard: DoubleArray, val snr: DoubleArray)

/** Saved minutes, newest first: open one (it opens the review on that minute) or delete it after a second tap. */
@Composable
private fun AxBookmarkList(model: UiModel) {
    val r = model.review
    val t = Ax.tk
    if (r.bookmarks.isEmpty()) {
        Text("No bookmarks yet. Review a minute and tap Bookmark to keep it here.", fontSize = 15.sp, color = t.secondary)
        return
    }
    var confirm by remember { mutableStateOf<Long?>(null) }
    AxPanel {
        r.bookmarks.take(100).forEachIndexed { i, b ->
            if (i > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(t.divider))
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable(onClickLabel = "Open bookmark") { r.open(b) }.padding(start = 14.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AxIcon("flagmark", size = 20.dp, tint = t.accent)
                    Column(Modifier.weight(1f)) {
                        Text(model.platform.formatDateTime(b.fromMs), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1)
                        if (b.note.isNotBlank()) Text(b.note, fontSize = 14.sp, color = t.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (confirm == b.id) Box(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "Delete bookmark") { r.deleteBookmark(b.id); confirm = null }
                    .padding(horizontal = 14.dp), contentAlignment = Alignment.Center) { Text("Delete", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.alertText) }
                else AxIconButton("delete", "Delete bookmark", tint = t.secondary) { confirm = b.id }
            }
        }
    }
}

/** Import a saved survey (JSON bundle): pick a file, see what it holds, then import it. Same steps as Settings › Import. */
@Composable
private fun AxImportSurvey(model: UiModel) {
    val t = Ax.tk
    val engine = model.engine
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<LineSource?>(null) }
    AxSecondaryButton("Import a saved survey", Modifier.fillMaxWidth(), icon = "import") {
        model.platform.openLines { file ->
            if (file == null) msg = "No file chosen (or it could not be read)"
            else {
                msg = "Checking the file…"; pending = null
                scope.launch {
                    val r = try { withContext(Dispatchers.Default) {
                        meshsurvey.core.export.Bundle.import(file, engine.store, engine.deviceId, engine.clock.wallMs(), dryRun = true) } }
                    catch (e: Exception) { meshsurvey.core.export.ImportResult(false, false, null, error = "Can't read the file: ${e.message}") }
                    catch (e: OutOfMemoryError) { meshsurvey.core.export.ImportResult(false, false, null, error = "The file is too big to import on this device") }
                    msg = r.previewText
                    if (r.error == null && !r.duplicateFile) pending = file
                }
            }
        }
    }
    msg?.let { Text(it, fontSize = 14.sp, color = t.secondary) }
    pending?.let { file ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AxSecondaryButton("Cancel", Modifier.weight(1f)) { pending = null; msg = "Not imported" }
            AxPrimaryButton("Import it", Modifier.weight(1f), icon = "import") {
                pending = null; msg = "Importing…"
                scope.launch {
                    msg = try {
                        val r = withContext(Dispatchers.Default) { meshsurvey.core.export.Bundle.import(file, engine.store, engine.deviceId, engine.clock.wallMs()) }
                        if (r.error == null && !r.duplicateFile) model.bundleImportVersion++
                        r.error ?: if (r.duplicateFile) "Already imported" else "Imported ${r.observations} observations, ${r.track} track points, ${r.testTx} tests, ${r.testRx} test receptions" +
                            (if (r.alreadyHere > 0) " (${r.alreadyHere} already here, skipped)" else "")
                    } catch (e: Exception) { "Import failed: ${e.message}" }
                    catch (e: OutOfMemoryError) { "Import failed: the file is too big to import on this device (nothing was imported)" }
                }
            }
        }
    }
}

/**
 * Frame 32: one day's summary. Totals, receptions per minute for the whole day (or a 30-minute window of a longer one), the
 * selected minute's receiver gap if it had one, Compare radios, and Review hh:mm, which starts the review on that minute.
 */
@Composable
internal fun AxDaySummary(model: UiModel, d: DayRecord, onBack: () -> Unit, onMap: () -> Unit) {
    val t = Ax.tk
    PlatformBackHandler(enabled = true, onBack = onBack)
    var data by remember(d.dayKey, d.lastMs) { mutableStateOf<ReviewLoader.Data?>(null) }
    var failed by remember(d.dayKey, d.lastMs) { mutableStateOf(false) }
    var sel by remember(d.dayKey) { mutableStateOf<Long?>(null) }
    var winStart by remember(d.dayKey) { mutableStateOf<Int?>(null) }
    LaunchedEffect(d.dayKey, d.lastMs) {
        val now = model.engine.clock.wallMs()
        val open = model.station.receivers.value.mapNotNull { it.openWindow(now) }
        val loaded = withContext(Dispatchers.Default) { runCatching { ReviewLoader.load(model.engine.store, d.firstMs, d.lastMs + 1, now, open) }.getOrNull() }
        data = loaded; failed = loaded == null
        if (loaded != null && sel == null) {
            val ms = loaded.minutes
            sel = (ms.firstOrNull { m -> m.observers.any { it.coverage == ReviewTimeline.Coverage.PARTIAL } }
                ?: ms.lastOrNull { it.total > 0 } ?: ms.lastOrNull())?.startMs
        }
    }
    val title = History.title(d) + if (d.simulated) " · SIMULATED" else ""
    val sub = "${axMonthDay(model, d.firstMs)}  /  ${axHm(model, d.firstMs)}–${axHm(model, d.lastMs)}  /  Local time"
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    // a phone on its side: the whole page scrolls instead of pinning the actions under a sliver of chart
    val compact = maxHeight < 460.dp
    Column(Modifier.fillMaxSize()) {
        AxSubHeader(title, sub, onBack)
        Column(Modifier.weight(1f).fillMaxWidth().then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
        Column((if (compact) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()))
            .padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AxStats(listOf("Receptions" to "${d.receptions}", "Nodes" to "${d.nodesHeard}", "Radios" to "${d.receivers.size}"))
            val dd = data
            if (dd == null) { Text(if (failed) "The minutes of this day could not be read." else "Reading the minutes…", fontSize = 15.sp, color = t.secondary); return@Column }
            val all = dd.minutes
            val window = 30
            val selIdx = all.indexOfFirst { it.startMs == sel }.coerceAtLeast(0)
            val start = if (all.size <= window) 0 else (winStart ?: (selIdx - window / 2)).coerceIn(0, all.size - window)
            val shown = all.subList(start, minOf(all.size, start + window))
            val selM = all.firstOrNull { it.startMs == sel }
            AxPanel {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Receptions per minute", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text, modifier = Modifier.weight(1f))
                        if (all.size > window) {
                            AxIconButton("left", "Earlier minutes", tint = if (start > 0) t.text else t.disabled) { winStart = (start - window / 2).coerceAtLeast(0) }
                            AxIconButton("right", "Later minutes", tint = if (start + window < all.size) t.text else t.disabled) {
                                winStart = (start + window / 2).coerceAtMost(all.size - window) }
                        }
                        Text(selM?.let { axHm(model, it.startMs) } ?: "", fontFamily = MonoFamily, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = t.warning)
                    }
                    AxMinuteBars(model, shown, sel, Modifier.fillMaxWidth().height(150.dp)) { sel = it }
                    if (shown.isNotEmpty()) Row(Modifier.fillMaxWidth()) {
                        Text(axHm(model, shown.first().startMs), fontFamily = MonoFamily, fontSize = 13.sp, color = t.secondary)
                        Spacer(Modifier.weight(1f))
                        if (selM != null && selM in shown) Text(axHm(model, selM.startMs), fontFamily = MonoFamily, fontSize = 13.sp, color = t.warning)
                        Spacer(Modifier.weight(1f))
                        Text(axHm(model, shown.last().startMs), fontFamily = MonoFamily, fontSize = 13.sp, color = t.secondary)
                    }
                }
            }
            val gapTitle = selM?.let { axGapTitle(axGaps(dd, it)) }
            val gapMinutes = remember(dd) { all.filter { m -> m.observers.any { it.coverage == ReviewTimeline.Coverage.PARTIAL } } }
            when {
                selM != null && gapTitle != null -> AxCardRow("triangle", true, "${axHm(model, selM.startMs)} · Receiver gap", gapTitle) {
                    model.review.enter(d.firstMs, d.lastMs + 1, selM.startMs) }
                gapMinutes.isNotEmpty() -> AxCardRow("triangle", true, "${gapMinutes.size} minute${if (gapMinutes.size == 1) "" else "s"} with a receiver gap",
                    "First at ${axHm(model, gapMinutes.first().startMs)}. Tap to select it.") {
                    sel = gapMinutes.first().startMs; winStart = null }
            }
            if (dd.observers.size >= 2) AxCardRow("compare", false, "Compare radios", "Open the side-by-side comparison") { model.tabRequest = Tab.DUAL }
            Text(if (all.size <= window) "The chart shows the whole day, ${all.size} minute${if (all.size == 1) "" else "s"}. Striped: a receiver was not logging."
                else "The chart shows ${shown.size} of ${all.size} minutes. Striped: a receiver was not logging.", fontSize = 14.sp, color = t.secondary)
        }
        AxActionRow("Open on map", validSel(data, sel)?.let { "Review ${axHm(model, it)}" } ?: "Review", primaryIcon = "history", secondaryIcon = "map",
            onSecondary = onMap, onPrimary = { model.review.enter(d.firstMs, d.lastMs + 1, sel ?: d.firstMs) })
        }
    }
    }
}

private fun validSel(d: ReviewLoader.Data?, sel: Long?): Long? = sel?.takeIf { s -> d?.minutes?.any { it.startMs == s } == true }

/** A tappable panel row: an icon in a tinted square, a title and one line, and a chevron (frame 32's gap and compare rows). */
@Composable
private fun AxCardRow(icon: String, warn: Boolean, title: String, body: String, onClick: () -> Unit) {
    val t = Ax.tk
    AxPanel(Modifier.clickable(onClickLabel = title, onClick = onClick)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(if (warn) t.warningSurface else t.selectedSurface), contentAlignment = Alignment.Center) {
                AxIcon(icon, size = 22.dp, tint = if (warn) t.warning else t.accent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(body, fontSize = 14.sp, color = t.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            AxIcon("right", size = 22.dp, tint = t.secondary)
        }
    }
}
