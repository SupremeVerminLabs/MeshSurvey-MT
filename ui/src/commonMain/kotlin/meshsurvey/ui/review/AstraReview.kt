package meshsurvey.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.model.Observation
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.review.IncidentBookmarks
import meshsurvey.core.review.ReviewLoader
import meshsurvey.core.review.ReviewTimeline
import meshsurvey.core.review.ReviewTimeline.Coverage
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.topology.Topology
import meshsurvey.ui.Ax
import meshsurvey.ui.AxActionRow
import meshsurvey.ui.AxBands
import meshsurvey.ui.AxIcon
import meshsurvey.ui.AxNotice
import meshsurvey.ui.AxPanel
import meshsurvey.ui.AxPrimaryButton
import meshsurvey.ui.AxSecondaryButton
import meshsurvey.ui.AxSection
import meshsurvey.ui.AxSegmented
import meshsurvey.ui.AxValueRow
import meshsurvey.ui.Condensed
import meshsurvey.ui.MonoFamily
import meshsurvey.ui.PlatformBackHandler
import meshsurvey.ui.Tab
import meshsurvey.ui.UiModel
import meshsurvey.ui.axLabel
import meshsurvey.ui.axMonthDay

/*
 * Astra frames 33–37 on phones in the Standard and Bright sun themes: "Review one minute". One stepper (‹ ▌▌ 14:26 LOCAL ›) moves the
 * shared playhead in ReviewState; Map, Receivers and Network show that same minute, so switching views never moves time. Table and
 * Bookmark use the same state (ReviewState.updateTable, ReviewState.bookmark). Everything is read from the review data already
 * loaded for the range (and, for the sketch and the network, from the store up to the end of the selected minute); nothing is sent.
 */

internal fun axHm(model: UiModel, ms: Long) = model.platform.formatTime(ms).let { if (it.length >= 5) it.substring(0, 5) else it }

/** A receiver's short name in this review: A, B, C… in the order the review lists them (the strip chart's order). */
internal fun axLetter(d: ReviewLoader.Data, key: String): String {
    val i = d.observers.indexOfFirst { it.key == key }
    return if (i in 0..25) "${'A' + i}" else "?"
}

/** Receivers that were not logging for the whole of [m]: letter, seconds missing, and whether they logged none of it. */
internal data class AxGap(val letter: String, val label: String, val missingS: Int, val loggedS: Int, val none: Boolean)

internal fun axGaps(d: ReviewLoader.Data, m: ReviewTimeline.Minute): List<AxGap> = m.observers.filter { it.coverage != Coverage.FULL }.map { o ->
    val logged = o.loggedMs.coerceIn(0L, ReviewTimeline.BIN_MS)
    AxGap(axLetter(d, o.observer.key), o.observer.label, ((ReviewTimeline.BIN_MS - logged + 500) / 1000).toInt(), ((logged + 500) / 1000).toInt(),
        o.coverage == Coverage.NONE)
}

private fun plural(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

/** The notice title for a minute with a receiver gap, or null when every receiver logged the whole minute. */
internal fun axGapTitle(gaps: List<AxGap>): String? = when {
    gaps.isEmpty() -> null
    gaps.size == 1 -> gaps[0].let { g -> if (g.none) "${g.letter} was not logging this minute" else "${g.letter} was not logging for ${g.missingS} seconds" }
    else -> gaps.joinToString(" and ") { it.letter } + " had gaps in this minute"
}

/** What the receivers that logged the whole minute heard, in one line. */
internal fun axFullLine(d: ReviewLoader.Data, m: ReviewTimeline.Minute): String {
    val full = m.observers.filter { it.coverage == Coverage.FULL }
    if (full.isEmpty()) return "No receiver logged the whole minute, so its counts are not compared."
    return full.joinToString(" ") { o -> "${axLetter(d, o.observer.key)} logged ${plural(o.unique, "reception")} in this minute." }
}

internal fun axKindLabel(k: ReviewTimeline.Kind): String = when (k) {
    ReviewTimeline.Kind.RECEIVER_GAP -> "Receiver gap"
    ReviewTimeline.Kind.BOTH_DIPPED -> "Both receivers dipped"
    ReviewTimeline.Kind.ONE_DIPPED -> "One receiver dipped"
    ReviewTimeline.Kind.USUAL -> "Usual minute"
    ReviewTimeline.Kind.NOT_ENOUGH_HISTORY -> "Selected minute"
    ReviewTimeline.Kind.NOTHING_LOGGED -> "Nothing logged"
}

/** Signal colour for an SNR, on the app's own band edges (−12 / −7 / 0 / +5 dB). */
internal fun axSnrColor(snr: Double?): Color = when {
    snr == null -> AxBands.quiet
    snr < -12 -> AxBands.colors[0]
    snr < -7 -> AxBands.colors[1]
    snr < 0 -> AxBands.colors[2]
    snr < 5 -> AxBands.colors[3]
    else -> AxBands.colors[4]
}

/** A small back row under the shell's page title: back arrow, the sub-page's name and one line of context. */
@Composable
internal fun AxSubHeader(title: String, sub: String?, onBack: () -> Unit) {
    if (meshsurvey.ui.LocalAxShellHeader.current) { meshsurvey.ui.AxRegisterSub(title, sub, onBack); return }
    val t = Ax.tk
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clickable(onClickLabel = "Back", onClick = onBack), contentAlignment = Alignment.Center) {
            AxIcon("left", size = 22.dp, tint = t.text, contentDescription = "Back")
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Condensed.copy(fontSize = 22.sp), color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, fontSize = 13.sp, color = t.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** ‹  ▌▌ 14:26 LOCAL  › : the selected minute in amber, stepped one minute at a time through ReviewState.step. */
@Composable
internal fun AxMinuteStepper(model: UiModel, modifier: Modifier = Modifier) {
    val r = model.review
    val t = Ax.tk
    val m = r.selectedMinute()
    val shape = RoundedCornerShape(8.dp)
    @Composable
    fun stepBox(icon: String, label: String, enabled: Boolean, onClick: () -> Unit) {
        Box(Modifier.size(52.dp).clip(shape).background(t.panel).border(t.outlineWidth.dp, t.stroke, shape)
            .clickable(enabled = enabled, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
            contentAlignment = Alignment.Center) { AxIcon(icon, size = 24.dp, tint = if (enabled) t.text else t.disabled) }
    }
    val atStart = r.playheadMs?.let { it <= ReviewTimeline.binStart(r.fromMs) } ?: true
    val atEnd = r.playheadMs?.let { it + ReviewTimeline.BIN_MS >= r.toMs } ?: true
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        stepBox("left", "Previous minute", !atStart) { r.step(-1) }
        Row(Modifier.weight(1f).height(52.dp).clip(shape).background(t.warningSurface).border(1.dp, t.warning.copy(alpha = 0.8f), shape)
            .semantics { contentDescription = "Selected minute " + (m?.let { axHm(model, it.startMs) } ?: "none") + ", local time" },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            AxIcon("pause", size = 18.dp, tint = t.warning)
            Spacer(Modifier.width(10.dp))
            Text(m?.let { axHm(model, it.startMs) } ?: "--:--", fontFamily = MonoFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = t.warning)
            Spacer(Modifier.width(8.dp))
            Text("LOCAL", style = axLabel(12.sp), color = t.warning)
        }
        stepBox("right", "Next minute", !atEnd) { r.step(1) }
    }
}

/**
 * The whole "Review one minute" page for phones (frames 33–37). Back steps out of the bookmark page, then the table, then the
 * review itself (Back to live), as the shell's Back does for child pages.
 */
@Composable
fun AxReviewMinute(model: UiModel) {
    val r = model.review
    val t = Ax.tk
    PlatformBackHandler(enabled = true) {
        when {
            r.phoneBookmarking -> r.phoneBookmarking = false
            r.table -> r.updateTable(false)
            else -> r.backToLive()
        }
    }
    val d = r.data
    val range = d?.let { "${axMonthDay(model, it.fromMs)} · ${axHm(model, it.fromMs)}–${axHm(model, it.toMs)} · Local time" }
    val page = when {
        r.phoneBookmarking && d != null && r.selectedMinute() != null -> 2
        r.table && d != null && d.observers.isNotEmpty() -> 1
        else -> 0
    }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        // a phone on its side: the shell leaves about 200 dp, so the whole page scrolls instead of pinning the stepper and actions
        val compact = maxHeight < 460.dp
        Column(Modifier.fillMaxSize()) {
            when (page) {
                2 -> AxSubHeader("Save a bookmark", range) { r.phoneBookmarking = false }
                1 -> AxSubHeader("Minute table", range) { r.updateTable(false) }
                else -> AxSubHeader("Review one minute", range) { r.backToLive() }
            }
            val body: @Composable ColumnScope.() -> Unit = {
                when {
                    page == 2 -> AxBookmarkPage(model, d!!, r.selectedMinute()!!, compact)
                    page == 1 -> AxMinuteTablePage(model, d!!, compact)
                    d == null -> AxPlain(if (r.loading) "Reading the log…" else "Nothing could be read for this range.")
                    d.observers.isEmpty() -> AxPlain("No receiver logged anything between ${axHm(model, d.fromMs)} and ${axHm(model, d.toMs)}.")
                    else -> AxReviewMain(model, d, compact)
                }
            }
            if (compact) Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) { body() } else body()
        }
    }
}

/** The scrolling middle of a page; in [compact] the whole page already scrolls, so it just takes its height. */
@Composable
private fun ColumnScope.bodyModifier(compact: Boolean): Modifier =
    if (compact) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())

@Composable
private fun AxPlain(text: String) {
    Text(text, fontSize = 15.sp, color = Ax.tk.secondary, modifier = Modifier.padding(16.dp))
}

@Composable
private fun ColumnScope.AxReviewMain(model: UiModel, d: ReviewLoader.Data, compact: Boolean) {
    val r = model.review
    val t = Ax.tk
    AxMinuteStepper(model)
    Spacer(Modifier.height(10.dp))
    AxSegmented(listOf("Map", "Receivers", "Network"), r.phoneView.coerceIn(0, 2), Modifier.padding(horizontal = 16.dp)) { r.phoneView = it }
    val m = r.selectedMinute()
    Column(bodyModifier(compact).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        r.openedBookmark?.let { b -> AxOpenedBookmark(model, b) }
        if (m == null) { Text("Pick a minute with the arrows.", fontSize = 15.sp, color = t.secondary); return@Column }
        when (r.phoneView) {
            1 -> AxReceiversView(model, d, m)
            2 -> AxNetworkView(model, d, m)
            else -> AxMapView(model, d, m)
        }
        Text("Selected minute stays fixed across tabs.", fontSize = 13.sp, color = t.secondary)
    }
    AxActionRow("Table", "Bookmark", primaryIcon = "flagmark", secondaryIcon = "table",
        onSecondary = { r.updateTable(true) }, onPrimary = { if (r.selectedMinute() != null) { r.phoneBookmarkCell = null; r.phoneBookmarking = true } })
}

/** A bookmark that was opened: when it was saved, its note, and whether its recordings are still all here. */
@Composable
private fun AxOpenedBookmark(model: UiModel, b: meshsurvey.core.review.IncidentBookmark) {
    val r = model.review
    val t = Ax.tk
    val sessions = r.data?.sessions?.map { it.id }?.toSet().orEmpty()
    AxPanel(highlight = true) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("BOOKMARK · ${model.platform.formatDateTime(b.fromMs)}", style = axLabel(12.sp), color = t.accent, maxLines = 1)
            if (b.note.isNotBlank()) Text(b.note, fontSize = 15.sp, color = t.text)
            IncidentBookmarks.buildNote(b, r.currentBuild)?.let { Text(it, fontSize = 13.sp, color = t.secondary) }
            when (val rp = IncidentBookmarks.replay(b, sessions)) {
                is IncidentBookmarks.Replay.Unavailable -> Text(rp.why, fontSize = 13.sp, color = t.warning)
                is IncidentBookmarks.Replay.Partial -> Text("${rp.missing} of the recordings in that minute were deleted since; the rest is shown.", fontSize = 13.sp, color = t.warning)
                IncidentBookmarks.Replay.Available -> {}
            }
        }
    }
}

@Composable
private fun AxGapNotice(d: ReviewLoader.Data, m: ReviewTimeline.Minute) {
    val gaps = axGaps(d, m)
    axGapTitle(gaps)?.let { AxNotice(it, axFullLine(d, m)) }
}

// ------------------------------------------------------------------ Map (33)

/**
 * Frame 33's map, honestly: a sketch of the recorded track over the range under review, the part up to the selected minute drawn
 * stronger, the minute itself in amber with its receptions as squares in the signal colours. The real map (with every layer) is one
 * tap away and shows the same minute.
 */
@Composable
private fun AxMapView(model: UiModel, d: ReviewLoader.Data, m: ReviewTimeline.Minute) {
    val r = model.review
    val t = Ax.tk
    val store = model.engine.store
    var track by remember(d.fromMs, d.toMs) { mutableStateOf<List<TrackPoint>?>(null) }
    var heard by remember(m.startMs) { mutableStateOf<List<Observation>>(emptyList()) }
    LaunchedEffect(d.fromMs, d.toMs) {
        track = withContext(Dispatchers.Default) {
            runCatching { store.track(d.fromMs, d.toMs).filter { it.originDevice == null } }.getOrDefault(emptyList()).let { l ->
                // a long day: keep at most ~1500 points for the sketch
                if (l.size <= 1500) l else l.filterIndexed { i, _ -> i % (l.size / 1500 + 1) == 0 }
            }
        }
    }
    LaunchedEffect(m.startMs) {
        heard = withContext(Dispatchers.Default) {
            runCatching { store.observations(ObsFilter(fromMs = m.startMs, toMs = m.endMs)) }.getOrDefault(emptyList())
                .filter { it.lat != null && it.lon != null }
        }
    }
    val tr = track
    val label = axHm(model, m.startMs)
    val tm = rememberTextMeasurer()
    Box(Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(10.dp)).background(t.raised)
        .border(t.outlineWidth.dp, t.stroke.copy(alpha = 0.75f), RoundedCornerShape(10.dp))
        .semantics { contentDescription = "Sketch of the recorded track with the selected minute marked" }) {
        if (tr == null) Text("Reading the track…", fontSize = 14.sp, color = t.secondary, modifier = Modifier.align(Alignment.Center))
        else if (tr.size < 2 && heard.isEmpty()) Text("No positions were recorded in this range.", fontSize = 14.sp, color = t.secondary,
            modifier = Modifier.align(Alignment.Center).padding(16.dp))
        else {
            val faint = t.secondary.copy(alpha = 0.35f); val past = t.detail.copy(alpha = 0.85f); val amber = t.warning
            val plate = t.panel; val ink = t.text; val edge = t.stroke
            Canvas(Modifier.fillMaxSize()) {
                val lats = tr.map { it.lat } + heard.map { it.lat!! }
                val lons = tr.map { it.lon } + heard.map { it.lon!! }
                val la0 = lats.minOf { it }; val la1 = lats.maxOf { it }; val lo0 = lons.minOf { it }; val lo1 = lons.maxOf { it }
                val k = kotlin.math.cos(Math.toRadians((la0 + la1) / 2))
                val pad = 22.dp.toPx()
                val spanX = ((lo1 - lo0) * k).coerceAtLeast(1e-5); val spanY = (la1 - la0).coerceAtLeast(1e-5)
                val s = minOf((size.width - 2 * pad) / spanX, (size.height - 2 * pad) / spanY).toFloat()
                val ox = (size.width - (spanX * s).toFloat()) / 2; val oy = (size.height - (spanY * s).toFloat()) / 2
                fun p(la: Double, lo: Double) = Offset(ox + ((lo - lo0) * k * s).toFloat(), size.height - oy - ((la - la0) * s).toFloat())
                fun line(pts: List<TrackPoint>, c: Color, w: Float) {
                    if (pts.size < 2) return
                    val path = Path()
                    pts.forEachIndexed { i, q -> val o = p(q.lat, q.lon); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
                    drawPath(path, c, style = Stroke(w))
                }
                line(tr, faint, 2.dp.toPx())
                line(tr.filter { it.ms < m.endMs }, past, 2.5.dp.toPx())
                val inMinute = tr.filter { it.ms >= m.startMs && it.ms < m.endMs }
                line(inMinute, amber, 5.dp.toPx())
                val sq = 9.dp.toPx()
                heard.forEach { o ->
                    val c = p(o.lat!!, o.lon!!)
                    drawRect(axSnrColor(o.snr), Offset(c.x - sq / 2, c.y - sq / 2), Size(sq, sq))
                }
                // where you were in the minute: the last position before its end
                val at = inMinute.lastOrNull() ?: tr.lastOrNull { it.ms < m.endMs }
                at?.let { q ->
                    val c = p(q.lat, q.lon)
                    drawCircle(amber, 13.dp.toPx(), c, style = Stroke(2.5.dp.toPx()))
                    val lay = tm.measure(label, TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ink, fontFamily = MonoFamily))
                    val w = lay.size.width + 14.dp.toPx(); val h = lay.size.height + 8.dp.toPx()
                    val x = (c.x - w / 2).coerceIn(4f, size.width - w - 4f)
                    val y = (c.y - 22.dp.toPx() - h).let { if (it < 4f) c.y + 18.dp.toPx() else it }
                    drawRoundRect(plate, Offset(x, y), Size(w, h), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
                    drawRoundRect(edge, Offset(x, y), Size(w, h), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()), style = Stroke(1.dp.toPx()))
                    drawText(lay, topLeft = Offset(x + 7.dp.toPx(), y + 4.dp.toPx()))
                }
            }
        }
    }
    AxGapNotice(d, m)
    AxSecondaryButton("Open this minute on the map", Modifier.fillMaxWidth(), icon = "map") { r.expanded = true; model.tabRequest = Tab.MAP }
}

// ------------------------------------------------------------------ Receivers (34)

/** Frame 34: each receiver's logging across the selected minute (striped where it logged nothing), then what each one heard. */
@Composable
private fun AxReceiversView(model: UiModel, d: ReviewLoader.Data, m: ReviewTimeline.Minute) {
    val r = model.review
    val t = Ax.tk
    AxSection("Receiver availability")
    AxPanel {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            m.observers.forEach { o ->
                val letter = axLetter(d, o.observer.key)
                val ranges = d.windows[o.observer.key]?.mapNotNull { (a, b) ->
                    val s = maxOf(a, m.startMs); val e = minOf(b, m.endMs); if (e > s) (s - m.startMs) to (e - m.startMs) else null }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(letter, style = Condensed.copy(fontSize = 17.sp), color = t.information, modifier = Modifier.width(24.dp))
                    AxAvailabilityBar(o.coverage, ranges, Modifier.weight(1f).height(16.dp)
                        .semantics { contentDescription = "$letter ${o.observer.label}: " + when (o.coverage) {
                            Coverage.FULL -> "logging the whole minute"; Coverage.NONE -> "not logging"
                            Coverage.PARTIAL -> "logging ${(o.loggedMs + 500) / 1000} seconds of the minute" } })
                }
                if (o.coverage == Coverage.PARTIAL && ranges == null) Text("Logged ${(o.loggedMs + 500) / 1000} s of this minute; when in the minute is not stored here.",
                    fontSize = 12.sp, color = t.secondary, modifier = Modifier.padding(start = 24.dp))
            }
            Row(Modifier.fillMaxWidth().padding(start = 24.dp)) {
                listOf(":00", ":30", ":60").forEachIndexed { i, s ->
                    Text(s, fontFamily = MonoFamily, fontSize = 12.sp, color = t.secondary)
                    if (i < 2) Spacer(Modifier.weight(1f))
                }
            }
            Text("STRIPED = NO RECEIVER DATA", style = axLabel(11.sp), color = t.warning)
        }
    }
    AxPanel {
        m.observers.forEachIndexed { i, o ->
            val letter = axLetter(d, o.observer.key)
            val value = when (o.coverage) {
                Coverage.FULL -> plural(o.unique, "reception")
                Coverage.NONE -> "not logging"
                Coverage.PARTIAL -> "${(o.loggedMs + 500) / 1000} s online" + if (o.unique > 0) " · ${o.unique} rx" else ""
            }
            AxValueRow("Radio $letter · ${o.observer.label}", value, if (o.coverage == Coverage.FULL) t.accent else t.warning,
                divider = i < m.observers.lastIndex)
        }
    }
    val advice = remember(m, d) { ReviewTimeline.advise(m, d.minutes) }
    Text(advice.headline, fontSize = 15.sp, color = t.secondary)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AxSecondaryButton(if (r.drawer == "check") "Hide checks" else "What to check", Modifier.weight(1f)) {
            r.drawer = if (r.drawer == "check") null else "check" }
        AxSecondaryButton(if (r.drawer == "evidence") "Hide evidence" else "Evidence", Modifier.weight(1f)) {
            r.drawer = if (r.drawer == "evidence") null else "evidence" }
    }
    when (r.drawer) {
        "check" -> AxPanel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                advice.lines.forEach { Text(it, fontSize = 14.sp, color = t.text) }
                advice.checks.forEach { Text(it, fontSize = 14.sp, color = t.text, fontWeight = FontWeight.Bold) }
            }
        }
        "evidence" -> AxPanel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Confidence: ${advice.confidence}", fontSize = 14.sp, color = t.text, fontWeight = FontWeight.Bold)
                ReviewTimeline.evidence(m).forEach { e ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(e.observer, fontSize = 14.sp, color = t.text, fontWeight = FontWeight.Bold)
                        Text("Source: ${e.source}", fontSize = 13.sp, color = t.secondary)
                        Text("Last reception: " + (e.lastEvent?.let { model.platform.formatTime(it) } ?: "none in this range"), fontSize = 13.sp, color = t.secondary)
                        Text("Observation window: ${e.window}", fontSize = 13.sp, color = t.secondary)
                        Text("Samples: ${e.samples}", fontSize = 13.sp, color = t.secondary)
                        e.excluded?.let { Text("Left out of comparisons: $it", fontSize = 13.sp, color = t.warning) }
                    }
                }
                Text("GPS: " + (m.gpsAgeMs?.let { a -> "newest position ${(a + 500) / 1000} s old at the end of the minute" +
                    (m.bestAccuracyM?.let { ", best ${it.toInt()} m" } ?: "") } ?: "no position recorded by then"), fontSize = 13.sp, color = t.secondary)
                if (m.clockEvents.isNotEmpty()) Text("${plural(m.clockEvents.size, "clock event")} logged; times may not line up.", fontSize = 13.sp, color = t.warning)
                m.changes.forEach { Text("Change: ${it.text}", fontSize = 13.sp, color = t.warning) }
                Text("Counts are unique receptions (sender + packet id), not a delivery rate.", fontSize = 12.sp, color = t.secondary)
            }
        }
    }
}

/** One receiver across one minute: solid where it was logging, amber stripes where there is no receiver data. */
@Composable
private fun AxAvailabilityBar(coverage: Coverage, ranges: List<Pair<Long, Long>>?, modifier: Modifier) {
    val t = Ax.tk
    val good = t.accent; val stripe = t.warning
    Canvas(modifier) {
        val w = size.width; val h = size.height
        fun stripes(x0: Float, x1: Float) {
            var x = x0
            while (x < x1) { drawLine(stripe, Offset(x, h), Offset(minOf(x + h * 0.6f, x1), 0f), 1.6.dp.toPx()); x += 5.dp.toPx() }
        }
        val spans: List<Pair<Float, Float>> = when {
            coverage == Coverage.FULL -> listOf(0f to w)
            coverage == Coverage.NONE -> emptyList()
            ranges == null -> emptyList()
            else -> ranges.map { (a, b) -> (a.toFloat() / ReviewTimeline.BIN_MS * w) to (b.toFloat() / ReviewTimeline.BIN_MS * w) }.sortedBy { it.first }
        }
        var cursor = 0f
        spans.forEach { (a, b) ->
            if (a > cursor + 0.5f) stripes(cursor, a)
            drawRoundRect(good, Offset(a, 0f), Size((b - a).coerceAtLeast(1f), h), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
            cursor = maxOf(cursor, b)
        }
        if (cursor < w - 0.5f) stripes(cursor, w)
    }
}

// ------------------------------------------------------------------ Network (35)

/**
 * Frame 35: the links known by the end of the selected minute, built the same way as the repeater web while reviewing (from the
 * start of the range to the end of the minute, so nothing later leaks in). Heard directly: solid; reported (traceroute, discovery):
 * solid blue; guessed from a relay byte: dashed amber.
 */
@Composable
private fun AxNetworkView(model: UiModel, d: ReviewLoader.Data, m: ReviewTimeline.Minute) {
    val r = model.review
    val t = Ax.tk
    val store = model.station.store
    var graph by remember(d.fromMs, m.endMs) { mutableStateOf<Topology.Graph?>(null) }
    var failed by remember(d.fromMs, m.endMs) { mutableStateOf(false) }
    LaunchedEffect(d.fromMs, m.endMs) {
        val from = d.fromMs; val to = m.endMs
        val g = withContext(Dispatchers.Default) {
            runCatching { Topology.build(store.observations(ObsFilter(fromMs = from, toMs = to)), store.probes(sinceMs = from, untilMs = to), store.knownNodes(), from) }.getOrNull()
        }
        graph = g; failed = g == null
    }
    val g = graph
    AxPanel {
        Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
            when {
                g == null -> Text(if (failed) "The links could not be read." else "Reading the links…", fontSize = 14.sp, color = t.secondary)
                g.links.isEmpty() -> Text("No links known by ${axHm(model, m.endMs)}. Links come from packets heard directly, traceroutes and discovery answers.",
                    fontSize = 14.sp, color = t.secondary, modifier = Modifier.padding(16.dp))
                else -> AxLinkSketch(g, Modifier.fillMaxSize())
            }
        }
    }
    AxSection("Through ${axHm(model, m.endMs)}")
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        AxLegendLine(t.accent, false, "Heard")
        AxLegendLine(t.information, false, "Reported")
        AxLegendLine(t.warning, true, "Guessed")
    }
    val gaps = axGaps(d, m)
    Text(if (gaps.isEmpty()) "Built from what was known by the end of this minute; nothing later is shown."
        else gaps.joinToString(" and ") { it.letter } + (if (gaps.size == 1) " has" else " have") +
            " a gap in this minute, so links only it hears may be missing. Its neighbours may still be online.", fontSize = 14.sp, color = t.secondary)
    AxSecondaryButton("Open the repeater web", Modifier.fillMaxWidth(), icon = "network") { model.tabRequest = Tab.TOPOLOGY }
}

@Composable
private fun AxLegendLine(c: Color, dashed: Boolean, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.width(22.dp).height(10.dp)) {
            drawLine(c, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(),
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(5f, 4f)) else null)
        }
        Text(label, fontSize = 14.sp, color = Ax.tk.text)
    }
}

/** Radios on rings by hop count from yours (yours in the middle), at most 14 of the most recently linked; labels under each. */
@Composable
private fun AxLinkSketch(g: Topology.Graph, modifier: Modifier) {
    val t = Ax.tk
    val tm = rememberTextMeasurer()
    val layout = remember(g) {
        val recent = g.links.sortedByDescending { it.lastMs }
        val keep = LinkedHashSet<String>()
        g.nodes.filter { it.isYours }.forEach { keep += it.id }
        for (l in recent) { if (keep.size >= 14) break; keep += l.from; if (keep.size < 14) keep += l.to }
        val hops = g.hops()
        val rings = keep.groupBy { id -> if (g.node(id)?.isYours == true) 0 else (hops[id] ?: 3).coerceIn(1, 3) }
        val angle = HashMap<String, Double>()
        rings.forEach { (ring, ids) ->
            val sorted = ids.sorted()
            sorted.forEachIndexed { i, id -> angle[id] = (if (ring == 0 && sorted.size == 1) 0.0 else 2 * Math.PI * i / sorted.size) + ring * 0.6 - Math.PI / 2 }
        }
        Triple(keep.toList(), rings.flatMap { (ring, ids) -> ids.map { it to ring } }.toMap(), angle)
    }
    val (ids, ring, angle) = layout
    val maxRing = (ring.values.maxOrNull() ?: 1).coerceAtLeast(1)
    val heard = t.accent; val reported = t.information; val guessed = t.warning
    val dot = t.secondary.copy(alpha = 0.18f); val nodeFill = t.panel; val nodeEdge = t.information; val mine = t.accent; val ink = t.text
    Canvas(modifier.semantics { contentDescription = "${ids.size} radios and the links known between them" }) {
        // dotted backdrop as in the frame
        val step = 16.dp.toPx()
        var y = step / 2
        while (y < size.height) { var x = step / 2; while (x < size.width) { drawCircle(dot, 1.dp.toPx(), Offset(x, y)); x += step }; y += step }
        val c = Offset(size.width / 2, size.height / 2 - 8.dp.toPx())
        val rad = minOf(size.width, size.height) / 2 - 34.dp.toPx()
        fun pos(id: String): Offset {
            val rg = ring[id] ?: maxRing
            val rr = if (rg == 0) (if (ids.count { ring[it] == 0 } > 1) rad * 0.22f else 0f) else rad * rg / maxRing
            val a = angle[id] ?: 0.0
            return Offset(c.x + (rr * kotlin.math.cos(a)).toFloat(), c.y + (rr * kotlin.math.sin(a)).toFloat())
        }
        val shown = ids.toSet()
        g.links.filter { it.from in shown && it.to in shown }.forEach { l ->
            val col = when (l.kind) { Topology.Kind.OBSERVED -> heard; Topology.Kind.REPORTED -> reported; Topology.Kind.INFERRED -> guessed }
            drawLine(col, pos(l.from), pos(l.to), 2.dp.toPx(),
                pathEffect = if (l.kind == Topology.Kind.INFERRED) PathEffect.dashPathEffect(floatArrayOf(8f, 6f)) else null)
        }
        val nr = 13.dp.toPx()
        ids.forEach { id ->
            val p = pos(id)
            val yours = g.node(id)?.isYours == true
            drawCircle(nodeFill, nr, p)
            drawCircle(if (yours) mine else nodeEdge, nr, p, style = Stroke(2.dp.toPx()))
            if (yours) drawCircle(mine.copy(alpha = 0.5f), nr + 5.dp.toPx(), p, style = Stroke(1.5.dp.toPx()))
            drawCircle(if (yours) mine else nodeEdge, 3.5.dp.toPx(), p)
            val lay = tm.measure((g.node(id)?.label ?: id).take(12), TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ink))
            drawText(lay, topLeft = Offset((p.x - lay.size.width / 2).coerceIn(0f, size.width - lay.size.width), p.y + nr + 3.dp.toPx()))
        }
    }
}

// ------------------------------------------------------------------ Table (37)

/** Frame 37: the same recorded minutes as a table; a row moves the playhead, Show selected minute goes back to the views. */
@Composable
private fun ColumnScope.AxMinuteTablePage(model: UiModel, d: ReviewLoader.Data, compact: Boolean) {
    val r = model.review
    val t = Ax.tk
    AxMinuteStepper(model)
    Spacer(Modifier.height(10.dp))
    val rows = remember(d, r.playheadMs) {
        d.minutes.filter { it.total > 0 || it.anyGap || it.changes.isNotEmpty() || it.startMs == r.playheadMs }.takeLast(240)
    }
    Column(bodyModifier(compact).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AxPanel {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text("MINUTE", style = axLabel(12.sp), color = t.secondary, modifier = Modifier.weight(1f))
                Text("ALL RX", style = axLabel(12.sp), color = t.secondary, modifier = Modifier.weight(0.8f))
                Text("LOWEST ONLINE", style = axLabel(12.sp), color = t.secondary, modifier = Modifier.weight(1.3f))
            }
            rows.forEach { m ->
                val on = m.startMs == r.playheadMs
                val low = m.observers.minByOrNull { it.loggedMs }
                val lowText = when {
                    low == null -> "—"
                    low.coverage == Coverage.FULL -> "60 s"
                    else -> "${axLetter(d, low.observer.key)} ${(low.loggedMs.coerceAtLeast(0) + 500) / 1000} s"
                }
                val ink = if (on) t.warning else if (m.anyGap) t.warning.copy(alpha = 0.85f) else t.text
                Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(t.divider))
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(if (on) t.warningSurface else Color.Transparent)
                    .clickable(onClickLabel = "Select ${axHm(model, m.startMs)}") { r.setPlayhead(m.startMs) }
                    .semantics { stateDescription = if (on) "selected" else "" }
                    .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(axHm(model, m.startMs), fontFamily = MonoFamily, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = ink, modifier = Modifier.weight(1f))
                    Text("${m.total}", fontFamily = MonoFamily, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = ink, modifier = Modifier.weight(0.8f))
                    Text(lowText + if (m.changes.isNotEmpty()) " · change" else "", fontFamily = MonoFamily, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        color = ink, modifier = Modifier.weight(1.3f), maxLines = 1)
                }
            }
        }
        Text("Minutes with receptions, gaps or changes, newest last. All RX counts unique receptions across receivers. " +
            "Choose a row to move the playhead.", fontSize = 13.sp, color = t.secondary)
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        AxPrimaryButton("Show selected minute", Modifier.fillMaxWidth(), icon = "history") { r.updateTable(false) }
    }
}

// ------------------------------------------------------------------ Bookmark (36)

/** Frame 36: saves the selected minute on this device with a note, the filters in use and the receivers that logged it. */
@Composable
private fun ColumnScope.AxBookmarkPage(model: UiModel, d: ReviewLoader.Data, m: ReviewTimeline.Minute, compact: Boolean) {
    val r = model.review
    val t = Ax.tk
    val advice = remember(m, d) { ReviewTimeline.advise(m, d.minutes) }
    val gaps = axGaps(d, m)
    var note by remember(m.startMs) { mutableStateOf(axGapTitle(gaps) ?: "") }
    var saved by remember(m.startMs) { mutableStateOf(false) }
    val session = d.sessions.firstOrNull { it.startedMs < m.endMs && (it.endedMs ?: Long.MAX_VALUE) >= m.startMs }
    Column(bodyModifier(compact).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AxPanel(highlight = true) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(axMonthDay(model, m.startMs).uppercase() + (session?.preset?.let { " / ${it.uppercase()}" } ?: ""),
                        style = axLabel(13.sp), color = t.accent, modifier = Modifier.weight(1f), maxLines = 1)
                    AxIcon("flagmark", size = 20.dp, tint = t.accent)
                }
                Text("${axHm(model, m.startMs)} · ${axKindLabel(advice.kind)}", style = Condensed.copy(fontSize = 26.sp), color = t.text, maxLines = 2)
                Text("Links back to this exact minute.", fontSize = 14.sp, color = t.secondary)
            }
        }
        AxPanel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("PRIVATE NOTE", style = axLabel(12.sp), color = t.secondary, modifier = Modifier.weight(1f))
                    AxIcon("edit", size = 18.dp, tint = t.accent)
                }
                BasicTextField(note, { note = it.take(IncidentBookmarks.NOTE_MAX); saved = false },
                    textStyle = TextStyle(fontSize = 15.sp, color = t.text), cursorBrush = SolidColor(t.accent),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp).semantics { contentDescription = "Private note" },
                    decorationBox = { inner ->
                        Box { if (note.isEmpty()) Text("What happened, what to check next time", fontSize = 15.sp, color = t.secondary); inner() }
                    })
            }
        }
        AxPanel {
            if (r.phoneBookmarkCell != null) AxValueRow("Include selected map square", "Yes", t.accent)
            AxValueRow("Receivers in this minute", m.observers.joinToString(" · ") { axLetter(d, it.observer.key) + " " + it.observer.label }.ifEmpty { "—" })
            AxValueRow("Filters kept", if (model.mapFilter.protocol != null || model.mapFilter.preset != null || model.mapFilter.receiverNode != null) "the map's filters" else "none",
                divider = false)
        }
        if (saved) AxPanel(highlight = true) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AxIcon("lock", size = 22.dp, tint = t.accent)
                Column {
                    Text("Saved to this device", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.accent)
                    Text("The bookmark does not send a report.", fontSize = 14.sp, color = t.text)
                }
            }
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AxIcon("lock", size = 18.dp, tint = t.secondary)
            Text("Kept on this device. A bookmark points at the recording; nothing is copied or sent.", fontSize = 13.sp, color = t.secondary)
        }
    }
    AxActionRow("Cancel", if (saved) "Done" else "Save bookmark", primaryIcon = if (saved) "check" else "flagmark",
        onSecondary = { r.phoneBookmarking = false; r.phoneBookmarkCell = null },
        onPrimary = {
            if (saved) { r.phoneBookmarking = false; r.phoneBookmarkCell = null }
            else if (r.bookmark(note.trim(), r.phoneBookmarkCell, model.engine.clock.wallMs()) != null) saved = true
        })
}

/** Frame 32's chart: receptions per minute (all receivers), minutes with a receiver gap in amber stripes, the selection marked. */
@Composable
fun AxMinuteBars(model: UiModel, minutes: List<ReviewTimeline.Minute>, selected: Long?, modifier: Modifier = Modifier, onPick: (Long) -> Unit) {
    val t = Ax.tk
    val max = (minutes.maxOfOrNull { it.total } ?: 0).coerceAtLeast(1)
    val bar = t.accent; val amber = t.warning; val grid = t.divider; val selFill = t.warningSurface
    Canvas(modifier.semantics { contentDescription = "Receptions per minute. " + (minutes.firstOrNull { it.startMs == selected }?.let { "Selected ${axHm(model, it.startMs)}, ${it.total} receptions" } ?: "") }
        .pointerTap(minutes, onPick)) {
        if (minutes.isEmpty()) return@Canvas
        val w = size.width / minutes.size
        val top = 14.dp.toPx(); val base = size.height - 4.dp.toPx()
        listOf(0.33f, 0.66f).forEach { f ->
            val y = base - (base - top) * f
            drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        }
        drawLine(grid, Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
        minutes.forEachIndexed { i, m ->
            val x = i * w
            val on = m.startMs == selected
            if (on) drawRoundRect(selFill, Offset(x + w * 0.04f, 0f), Size(w * 0.92f, size.height), androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
            val h = ((base - top) * m.total / max).coerceAtLeast(if (m.total > 0) 2.dp.toPx() else 0f)
            val bx = x + w * 0.14f; val bw = w * 0.72f
            if (m.anyGap) {
                // a gap is never drawn as a low bar: outline what was heard and stripe the column
                drawRect(amber.copy(alpha = 0.55f), Offset(bx, base - h), Size(bw, h))
                var sx = bx
                val stripeTop = base - maxOf(h, 10.dp.toPx())
                while (sx < bx + bw) { drawLine(amber, Offset(sx, base), Offset(minOf(sx + 5.dp.toPx(), bx + bw), stripeTop), 1.2.dp.toPx()); sx += 4.dp.toPx() }
            } else drawRect(bar, Offset(bx, base - h), Size(bw, h))
            if (on) {
                drawLine(amber, Offset(x + w / 2, top - 6.dp.toPx()), Offset(x + w / 2, base), 2.dp.toPx())
                drawCircle(amber, 4.dp.toPx(), Offset(x + w / 2, top - 6.dp.toPx()))
            }
        }
    }
}

/** Tap (or drag) across the chart to pick a minute. */
private fun Modifier.pointerTap(minutes: List<ReviewTimeline.Minute>, onPick: (Long) -> Unit): Modifier =
    this.pointerInput(minutes) {
        detectTapGestures { p ->
            if (minutes.isNotEmpty()) onPick(minutes[(p.x / size.width * minutes.size).toInt().coerceIn(0, minutes.size - 1)].startMs)
        }
    }

/**
 * Under the map while reviewing (phone, Astra themes): the stepper, the minute chart around the playhead and the gap notice, with
 * Receivers, Network, Table and Bookmark opening the full "Review one minute" page in History on the same minute.
 */
@Composable
internal fun AxReviewPanel(model: UiModel, modifier: Modifier, cell: Long?) {
    val r = model.review
    val t = Ax.tk
    val d = r.data
    Column(modifier.background(t.canvas).verticalScroll(rememberScrollState()).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (d == null || d.observers.isEmpty()) {
            Text(if (d == null) (if (r.loading) "Reading the log…" else "Nothing could be read for this range.")
                else "No receiver logged anything between ${axHm(model, d.fromMs)} and ${axHm(model, d.toMs)}.",
                fontSize = 15.sp, color = t.secondary, modifier = Modifier.padding(horizontal = 16.dp))
            return@Column
        }
        AxMinuteStepper(model)
        val all = d.minutes
        val window = 30
        val idx = all.indexOfFirst { it.startMs == r.playheadMs }.coerceAtLeast(0)
        val start = if (all.size <= window) 0 else (idx - window / 2).coerceIn(0, all.size - window)
        val shown = all.subList(start, minOf(all.size, start + window))
        AxMinuteBars(model, shown, r.playheadMs, Modifier.fillMaxWidth().height(84.dp).padding(horizontal = 16.dp)) { r.setPlayhead(it) }
        val m = r.selectedMinute()
        if (m != null) Column(Modifier.padding(horizontal = 16.dp)) {
            val title = axGapTitle(axGaps(d, m))
            if (title != null) AxNotice(title, axFullLine(d, m))
            else Text(remember(m, d) { ReviewTimeline.advise(m, d.minutes) }.headline, fontSize = 14.sp, color = t.secondary)
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AxSecondaryButton("Receivers", Modifier.weight(1f)) { r.phoneView = 1; r.updateTable(false); model.tabRequest = Tab.HISTORY }
            AxSecondaryButton("Network", Modifier.weight(1f)) { r.phoneView = 2; r.updateTable(false); model.tabRequest = Tab.HISTORY }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AxSecondaryButton("Table", Modifier.weight(0.8f), icon = "table") { r.updateTable(true); model.tabRequest = Tab.HISTORY }
            AxPrimaryButton("Bookmark", Modifier.weight(1.25f), icon = "flagmark", enabled = m != null) {
                r.phoneBookmarkCell = cell; r.phoneBookmarking = true; model.tabRequest = Tab.HISTORY }
        }
    }
}
