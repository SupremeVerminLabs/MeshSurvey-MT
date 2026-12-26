@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import meshsurvey.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import meshsurvey.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.review.IncidentBookmarks
import meshsurvey.core.review.ReviewLoader
import meshsurvey.core.review.ReviewTimeline
import meshsurvey.core.review.ReviewTimeline.Coverage
import meshsurvey.ui.Dimens
import meshsurvey.ui.LocalUiVariant
import meshsurvey.ui.UiVariant
import meshsurvey.ui.Pal
import meshsurvey.ui.UiModel
import meshsurvey.ui.activeReceivers
import meshsurvey.ui.gpsShort

/** Colours per receiver row, in order (same family as the live signal chart). */
internal val reviewColors = listOf(Color(0xFF3CC47C), Color(0xFF4E9AF1), Color(0xFFE0559A), Color(0xFFE8A33C))

/**
 * Loads the range under review off the UI thread whenever it changes (or new data arrives for a range that reaches now). An
 * older load is cancelled when a newer one starts; moving the playhead never reloads.
 */
@Composable
fun ReviewDataEffect(model: UiModel) {
    val r = model.review
    val version by model.engine.dataVersion.collectAsState()
    val now = model.engine.clock.wallMs()
    val live = r.reviewing && r.toMs >= now - 60_000
    LaunchedEffect(r.reviewing, r.fromMs, r.toMs, r.reloadKey, if (live) version else 0L, model.engine) {
        if (r.fixed) return@LaunchedEffect
        if (!r.reviewing) { r.data = null; return@LaunchedEffect }
        r.loading = true
        val from = r.fromMs; val to = r.toMs
        val open = model.station.receivers.value.mapNotNull { it.openWindow(model.engine.clock.wallMs()) }
        val d = withContext(Dispatchers.Default) { runCatching { ReviewLoader.load(model.engine.store, from, to, model.engine.clock.wallMs(), open) }.getOrNull() }
        r.data = d
        r.loading = false
    }
}

private fun hm(model: UiModel, ms: Long) = model.platform.formatTime(ms).let { if (it.length >= 5) it.substring(0, 5) else it }

/**
 * The collapsed strip under the map: time, receivers, GPS age and an explicit Live / Reviewing switch. Drag it up (or tap the
 * handle) for the timeline. [docked]: on a wide Windows window the timeline opens beside the map instead of under it.
 */
@Composable
fun ReviewStrip(model: UiModel, docked: Boolean, modifier: Modifier = Modifier) {
    val r = model.review
    val receivers = activeReceivers(model)
    val gps = gpsShort(model)
    var now by remember { mutableStateOf(model.engine.clock.wallMs()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1_000); now = model.engine.clock.wallMs() } }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    var dragged by remember { mutableStateOf(0f) }
    Column(modifier.fillMaxWidth().background(Pal.overlay)
        .draggable(rememberDraggableState { d -> dragged += d / density }, Orientation.Vertical,
            onDragStopped = { if (dragged < -24f) r.expanded = true else if (dragged > 24f) r.expanded = false; dragged = 0f })) {
        // the handle: a wide, 48 dp tall target
        Box(Modifier.fillMaxWidth().height(14.dp).clickable { r.expanded = !r.expanded }
            .semantics { contentDescription = if (r.expanded) "Close the timeline" else "Open the timeline; or drag the strip up" },
            contentAlignment = Alignment.Center) {
            Box(Modifier.width(40.dp).height(4.dp).background(Pal.muted.copy(alpha = 0.6f)))
        }
        if (LocalUiVariant.current == UiVariant.ANDROID) {
            // Phone redesign (Astra pack 14): one line. A lamp with LIVE and the time (or the minute under review), the receivers,
            // then Review / Back to live and Timeline. GPS is on the map's status pill above.
            val minute = r.selectedMinute()
            val paused = model.engine.capturePaused.collectAsState().value
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(9.dp).background(if (paused) Pal.warn else if (r.reviewing) Pal.muted else Pal.ok, androidx.compose.foundation.shape.CircleShape))
                Text(when {
                    r.reviewing && minute != null -> "REVIEW ${hm(model, minute.startMs)}–${hm(model, minute.endMs)}"
                    paused -> "PAUSED"
                    else -> "LIVE ${hm(model, now)}"
                }, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (paused) Pal.warn else if (r.reviewing) MaterialTheme.colorScheme.onSurface else Pal.ok, maxLines = 1)
                Text("· ${receivers.size} receiver${if (receivers.size == 1) "" else "s"}" + if (r.reviewing && r.loading) " · reading…" else "",
                    fontSize = 13.sp, color = Pal.muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(onClick = { if (r.reviewing) r.backToLive() else r.enterFromStrip(model.engine.clock.wallMs()) },
                    modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (r.reviewing) "Live" else "Review") }
                TextButton(onClick = { r.expanded = !r.expanded }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                    Text(if (r.expanded) "Hide ›" else "Timeline ›")
                }
            }
        } else FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ModeSwitch(r.reviewing, { r.enterFromStrip(model.engine.clock.wallMs()) }, { r.backToLive() })
            val minute = r.selectedMinute()
            Text(if (r.reviewing && minute != null) "Reviewing ${hm(model, minute.startMs)}–${hm(model, minute.endMs)}" else "Live ${hm(model, now)}",
                fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text("${receivers.size} receiver${if (receivers.size == 1) "" else "s"}" + if (r.reviewing) " logging now" else "", fontSize = 13.sp, color = Pal.muted)
            // phone: the map's status dot already shows GPS, so the strip stays one line
            if (LocalUiVariant.current != UiVariant.ANDROID) Text("GPS: $gps", fontSize = 13.sp, color = Pal.muted)
            if (model.engine.capturePaused.collectAsState().value) Text("PAUSED", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Pal.warn)
            if (r.reviewing && r.loading) Text("reading the log…", fontSize = 12.sp, color = Pal.muted)
            if (!docked || !r.expanded) TextButton(onClick = { r.expanded = !r.expanded }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                Text(if (r.expanded) "Hide timeline" else "Timeline")
            }
        }
        if (r.expanded) FieldControls(model)
    }
}

/** Live / Reviewing history: two buttons, each a full touch target, the current one marked. Live is always an explicit tap. */
@Composable
private fun ModeSwitch(reviewing: Boolean, onReview: () -> Unit, onLive: () -> Unit) {
    Row(Modifier.border(1.dp, Pal.muted.copy(alpha = 0.5f))) {
        listOf(false to "Live", true to "Reviewing history").forEach { (isReview, label) ->
            val on = reviewing == isReview
            Box(Modifier.heightIn(min = Dimens.touch).background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else Color.Transparent)
                .clickable { if (isReview && !reviewing) onReview() else if (!isReview && reviewing) onLive() }
                .semantics { stateDescription = if (on) "selected" else "not selected" }
                .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(if (!isReview && reviewing) "Back to live" else label, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, fontSize = 14.sp)
            }
        }
    }
}

/**
 * The timeline and the evidence for the selected minute. One playhead: tap or drag across the chart, use the step buttons or the
 * arrow keys (Shift = 10 minutes). The table shows the same minutes with the same actions.
 */
@Composable
fun ReviewPanel(model: UiModel, modifier: Modifier = Modifier, cell: Long? = null) {
    val r = model.review
    // Astra phone themes: the same minute in the pack's stepper and chart, with the full review (frames 33–37) one tap away
    if (meshsurvey.ui.Ax.on && LocalUiVariant.current == UiVariant.ANDROID && r.reviewing) { AxReviewPanel(model, modifier, cell); return }
    Column(modifier.background(MaterialTheme.colorScheme.surface).padding(8.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!r.reviewing) {
            Text("Live: logging goes on as usual.", fontWeight = FontWeight.Bold)
            Text("Pick Reviewing history to follow one minute across the map, the receiver comparison and the network view. " +
                "Live logging keeps running while you look back.", fontSize = 13.sp, color = Pal.muted)
            BookmarkList(model)
            return@Column
        }
        val d = r.data
        if (d == null) { Text(if (r.loading) "Reading the log…" else "Nothing could be read for this range.", color = Pal.muted); return@Column }
        if (d.observers.isEmpty()) {
            Text("No receiver logged anything between ${hm(model, d.fromMs)} and ${hm(model, d.toMs)}.", color = Pal.muted)
            BookmarkList(model)
            return@Column
        }
        r.openedBookmark?.let { b -> BookmarkHeader(model, b) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = { r.step(-1) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("◀ 1 min") }
            OutlinedButton(onClick = { r.step(1) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("1 min ▶") }
            TextButton(onClick = { r.updateTable(!r.table) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (r.table) "Show as chart" else "Show as table") }
        }
        if (r.table) MinuteTable(model, d) else MinuteChart(model, d)
        val m = r.selectedMinute()
        if (m == null) { Text("Pick a minute on the timeline.", color = Pal.muted); return@Column }
        EvidenceDrawer(model, d, m, cell)
    }
}

@Composable
private fun MinuteChart(model: UiModel, d: ReviewLoader.Data) {
    val r = model.review
    val focus = remember { FocusRequester() }
    val minutes = d.minutes
    val rowH = 40.dp
    val axis = 22.dp
    val maxCount = (minutes.maxOfOrNull { m -> m.observers.maxOfOrNull { it.unique } ?: 0 } ?: 0).coerceAtLeast(1)
    val sel = r.playheadMs
    val selM = r.selectedMinute()
    val describe = selM?.let { m -> "Selected ${hm(model, m.startMs)}. " + m.observers.joinToString(". ") { o ->
        "${o.observer.label}: " + if (o.coverage == Coverage.FULL) "${o.unique} heard" else o.coverage.label } } ?: "No minute selected"
    val good = Pal.ok; val gapInk = Pal.muted; val head = MaterialTheme.colorScheme.primary; val changeInk = Pal.warn
    Column {
        d.observers.forEachIndexed { i, o ->
            Text(o.label + (o.protocol?.let { " · $it" } ?: ""), fontSize = 12.sp, color = reviewColors[i % reviewColors.size])
        }
        Canvas(Modifier.fillMaxWidth().height(rowH * d.observers.size + axis).focusRequester(focus).focusable()
            .semantics { contentDescription = "Timeline. Left and right arrow keys move one minute, with Shift ten. $describe" }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionLeft -> { r.step(if (e.isShiftPressed) -10 else -1); true }
                    Key.DirectionRight -> { r.step(if (e.isShiftPressed) 10 else 1); true }
                    else -> false
                }
            }
            .pointerInput(minutes) {
                detectTapGestures { p -> focus.requestFocus(); if (minutes.isNotEmpty()) r.setPlayhead(minutes[(p.x / size.width * minutes.size).toInt().coerceIn(0, minutes.size - 1)].startMs) }
            }
            .pointerInput(minutes) {
                detectDragGestures { ch, _ -> ch.consume(); if (minutes.isNotEmpty()) r.setPlayhead(minutes[(ch.position.x / size.width * minutes.size).toInt().coerceIn(0, minutes.size - 1)].startMs) }
            }) {
            if (minutes.isEmpty()) return@Canvas
            val w = size.width / minutes.size
            val rh = rowH.toPx()
            minutes.forEachIndexed { mi, m ->
                val x = mi * w
                m.observers.forEachIndexed { oi, om ->
                    val top = oi * rh
                    when (om.coverage) {
                        Coverage.NONE -> {
                            // a gap is hatched, never drawn as an empty (zero) bar
                            drawRect(gapInk.copy(alpha = 0.18f), Offset(x, top + 2f), Size(w, rh - 4f))
                            var hx = x + 3f
                            while (hx < x + w) { drawLine(gapInk.copy(alpha = 0.55f), Offset(hx, top + rh - 3f), Offset(minOf(hx + 4f, x + w), top + 3f), 1f); hx += 6f }
                        }
                        else -> {
                            val col = reviewColors[oi % reviewColors.size]
                            val bh = (rh - 6f) * om.unique / maxCount
                            drawRect(col.copy(alpha = if (om.coverage == Coverage.FULL) 0.85f else 0.4f), Offset(x + w * 0.1f, top + rh - 3f - bh), Size(w * 0.8f, bh))
                            if (om.coverage == Coverage.PARTIAL) drawRect(gapInk.copy(alpha = 0.6f), Offset(x, top + 2f), Size(w, rh - 4f), style = Stroke(1f))
                        }
                    }
                }
                if (m.changes.isNotEmpty() || m.clockEvents.isNotEmpty()) drawCircle(changeInk, 4f, Offset(x + w / 2, rh * d.observers.size + 6f))
                if (m.gpsAgeMs == null || (m.gpsAgeMs ?: 0) > ReviewTimeline.STALE_GPS_MS) drawRect(gapInk.copy(alpha = 0.4f), Offset(x, rh * d.observers.size + 14f), Size(w, 4f))
                else drawRect(good.copy(alpha = 0.5f), Offset(x, rh * d.observers.size + 14f), Size(w, 4f))
            }
            sel?.let { s ->
                val i = minutes.indexOfFirst { it.startMs == s }
                if (i >= 0) {
                    drawRect(head.copy(alpha = 0.18f), Offset(i * w, 0f), Size(w, size.height))
                    drawLine(head, Offset(i * w + w / 2, 0f), Offset(i * w + w / 2, size.height), 2.5f)
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(hm(model, d.minutes.first().startMs), fontSize = 11.sp, color = Pal.muted)
            Spacer(Modifier.weight(1f))
            Text(hm(model, d.minutes.last().endMs), fontSize = 11.sp, color = Pal.muted)
        }
        Text("Hatched: not logging. Orange dot: a setting or clock change. Green line: position fresh.", fontSize = 11.sp, color = Pal.muted)
    }
}

@Composable
private fun MinuteTable(model: UiModel, d: ReviewLoader.Data) {
    val r = model.review
    val rows = d.minutes.filter { it.total > 0 || it.anyGap || it.changes.isNotEmpty() || it.startMs == r.playheadMs }.takeLast(240)
    Text("Minutes with receptions, gaps or changes (newest last). Tap a row to select it.", fontSize = 12.sp, color = Pal.muted)
    Column {
        rows.forEach { m ->
            val on = m.startMs == r.playheadMs
            Row(Modifier.fillMaxWidth().heightIn(min = Dimens.touch).background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                .clickable { r.setPlayhead(m.startMs) }.padding(horizontal = 6.dp)
                .semantics { stateDescription = if (on) "selected" else "" }, verticalAlignment = Alignment.CenterVertically) {
                Text(hm(model, m.startMs), fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.width(56.dp))
                Text(m.observers.joinToString("   ") { o -> "${o.observer.label}: " + if (o.coverage == Coverage.FULL) "${o.unique}" else o.coverage.label } +
                    if (m.changes.isNotEmpty()) "   · change logged" else "", fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun EvidenceDrawer(model: UiModel, d: ReviewLoader.Data, m: ReviewTimeline.Minute, cell: Long?) {
    val r = model.review
    var note by remember(m.startMs) { mutableStateOf<String?>(null) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(onClick = { r.drawer = if (r.drawer == "check") null else "check" }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("What should I check?") }
        OutlinedButton(onClick = { r.drawer = if (r.drawer == "evidence") null else "evidence" }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Show evidence") }
        OutlinedButton(onClick = { note = "" }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Bookmark this minute") }
    }
    val advice = remember(m, d) { ReviewTimeline.advise(m, d.minutes) }
    Text(advice.headline, fontWeight = FontWeight.Bold)
    when (r.drawer) {
        "check" -> {
            advice.lines.forEach { Text(it, fontSize = 13.sp) }
            advice.checks.forEach { Text(it, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        }
        "evidence" -> {
            Text("Confidence: ${advice.confidence}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            ReviewTimeline.evidence(m).forEach { e ->
                Column(Modifier.fillMaxWidth().border(1.dp, Pal.muted.copy(alpha = 0.3f)).padding(6.dp)) {
                    Text(e.observer, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("Source: ${e.source}", fontSize = 12.sp)
                    Text("Last reception: " + (e.lastEvent?.let { model.platform.formatTime(it) } ?: "none in this range"), fontSize = 12.sp)
                    Text("Observation window: ${e.window}", fontSize = 12.sp)
                    Text("Samples: ${e.samples}", fontSize = 12.sp)
                    e.excluded?.let { Text("Left out of comparisons: $it", fontSize = 12.sp, color = Pal.warn) }
                }
            }
            Text("GPS: " + (m.gpsAgeMs?.let { a -> "newest position ${(a + 500) / 1000} s old at the end of the minute" +
                (m.bestAccuracyM?.let { ", best ${it.toInt()} m" } ?: "") + ", ${m.trackPoints} point${if (m.trackPoints == 1) "" else "s"} in the minute" }
                ?: "no position recorded by then"), fontSize = 12.sp)
            Text("Timestamps: " + if (m.clockEvents.isEmpty()) "no clock jump or pause logged in this minute" else
                "${m.clockEvents.size} clock event${if (m.clockEvents.size == 1) "" else "s"} logged; times may not line up", fontSize = 12.sp)
            if (m.changes.isNotEmpty()) m.changes.forEach { Text("Change: ${it.text}", fontSize = 12.sp) }
            Text("Counts are unique receptions (sender + packet id), not a delivery rate: only a sender's own log of what it sent can give one.",
                fontSize = 11.sp, color = Pal.muted)
        }
    }
    note?.let { text ->
        AlertDialog(onDismissRequest = { note = null },
            title = { Text("Bookmark ${hm(model, m.startMs)}–${hm(model, m.endMs)}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Keeps this minute, the selected map square and the filters, with your note. It points at the recording; nothing is copied.",
                        fontSize = 12.sp, color = Pal.muted)
                    OutlinedTextField(text, { note = it.take(IncidentBookmarks.NOTE_MAX) }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = { r.bookmark(text, cell, model.engine.clock.wallMs()); note = null }) { Text("Save bookmark") } },
            dismissButton = { TextButton(onClick = { note = null }) { Text("Cancel") } })
    }
    BookmarkList(model)
}

@Composable
private fun BookmarkHeader(model: UiModel, b: meshsurvey.core.review.IncidentBookmark) {
    val r = model.review
    val sessions = r.data?.sessions?.map { it.id }?.toSet().orEmpty()
    Column(Modifier.fillMaxWidth().border(1.dp, Pal.muted.copy(alpha = 0.4f)).padding(6.dp)) {
        Text("Bookmark: ${model.platform.formatDateTime(b.fromMs)}", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        if (b.note.isNotBlank()) Text(b.note, fontSize = 13.sp)
        IncidentBookmarks.buildNote(b, r.currentBuild)?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
        when (val rp = IncidentBookmarks.replay(b, sessions)) {
            is IncidentBookmarks.Replay.Unavailable -> Text(rp.why, fontSize = 12.sp, color = Pal.warn)
            is IncidentBookmarks.Replay.Partial -> Text("${rp.missing} of the recordings in that minute were deleted since; the rest is shown.", fontSize = 12.sp, color = Pal.warn)
            IncidentBookmarks.Replay.Available -> {}
        }
    }
}

@Composable
private fun BookmarkList(model: UiModel) {
    val r = model.review
    if (r.bookmarks.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = !open }, modifier = Modifier.heightIn(min = Dimens.touch)) {
        Text((if (open) "Hide" else "Show") + " bookmarks (${r.bookmarks.size})")
    }
    if (open) r.bookmarks.take(50).forEach { b ->
        Row(Modifier.fillMaxWidth().heightIn(min = Dimens.touch), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { r.open(b) }.padding(4.dp)) {
                Text(model.platform.formatDateTime(b.fromMs), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                if (b.note.isNotBlank()) Text(b.note, fontSize = 12.sp, maxLines = 2)
            }
            TextButton(onClick = { r.deleteBookmark(b.id) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Delete") }
        }
    }
}

/**
 * The shared playhead on other screens (receiver comparison, network view): which minute is under review, what each receiver
 * logged then, and a way back to the map with the same minute. Shows nothing while live.
 */
@Composable
fun ReviewBanner(model: UiModel, onMap: (() -> Unit)? = null) {
    val r = model.review
    if (!r.reviewing) return
    val m = r.selectedMinute()
    Row(Modifier.fillMaxWidth().background(Pal.overlay).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(m?.let { "Reviewing ${hm(model, it.startMs)}–${hm(model, it.endMs)}" } ?: "Reviewing history", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            m?.let { mm -> Text(mm.observers.joinToString(" · ") { o -> "${o.observer.label}: " + if (o.coverage == Coverage.FULL) "${o.unique}" else o.coverage.label },
                fontSize = 12.sp, color = Pal.muted) }
        }
        TextButton(onClick = { r.step(-1) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("◀") }
        TextButton(onClick = { r.step(1) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("▶") }
        onMap?.let { TextButton(onClick = it, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("On the map") } }
        TextButton(onClick = { r.backToLive() }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Back to live") }
    }
}
