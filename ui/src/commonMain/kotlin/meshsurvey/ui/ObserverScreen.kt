package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.model.SurveySession
import meshsurvey.core.observer.ObserverRover
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.store.ObsFilter

/**
 * Field Edition Observer and rover: pick a fixed receiver's recording (the observer, for example a Windows PC on a roof,
 * imported here) and a moving one (the rover), and see which packets the rover also heard, where it missed them, and the
 * ones that can't be judged. Works on recordings only; nothing is sent.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ObserverScreen(model: UiModel) {
    val store = model.station.store
    val demo = model.observerDemo
    val sessions = remember(demo) { if (demo) emptyList() else store.sessions().filter { it.endedMs != null || it.startedMs > 0 }.sortedByDescending { it.startedMs }.take(30) }
    var refId by remember { mutableStateOf<String?>(null) }
    var roverId by remember { mutableStateOf<String?>(null) }
    var result by remember(demo) { mutableStateOf<ObserverRover.Result?>(null) }
    var track by remember(demo) { mutableStateOf<List<Pair<Double, Double>>>(emptyList()) }
    if (demo && result == null) {
        val (ref, rov, win) = remember { ObserverRover.demo(model.station.clock.wallMs() - 3_000_000L) }
        result = ObserverRover.compare(ref, rov, win); track = rov.mapNotNull { o -> o.lat?.let { it to o.lon!! } }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("08 / " + if (demo) "DEMO · MADE-UP RECORDINGS" else "RECORDINGS ONLY · NOTHING SENT", fontFamily = MonoFamily,
                    fontSize = 12.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("OBSERVER AND ROVER", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 2)
            }
            if (demo) GearLamp("SIMULATED", StageInk.tx)
        }
        if (Field.on) AlwaysOnPanel(model, demo)
        if (!demo) {
            Text("The observer is a radio that stayed put (for example a PC on a roof; import its recording in History). The rover is the one " +
                "you drove or walked with. Both must be the same kind of radio.", fontSize = 13.sp, color = Pal.muted)
            if (sessions.size < 2) {
                Text("You need two recordings for this. Record or import another one, or look at a demo.", fontSize = 14.sp)
            } else {
                SessionPicker("O1", "OBSERVER (STAYED PUT)", sessions, refId, model) { refId = it; result = null }
                SessionPicker("O2", "ROVER (MOVED)", sessions.filter { it.id != refId }, roverId, model) { roverId = it; result = null }
                Button(onClick = {
                    val ref = store.observations(ObsFilter(sessionId = refId))
                    val rov = store.observations(ObsFilter(sessionId = roverId))
                    val s = sessions.first { it.id == roverId }
                    result = ObserverRover.compare(ref, rov, listOf(s.startedMs..(s.endedMs ?: Long.MAX_VALUE)))
                    track = rov.mapNotNull { o -> o.lat?.let { it to o.lon!! } }
                }, enabled = refId != null && roverId != null && refId != roverId, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Compare") }
            }
            OutlinedButton(onClick = { model.observerDemo = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Show a demo") }
        }
        result?.let { r -> ResultPanels(r, track) }
        if (demo) OutlinedButton(onClick = { model.observerDemo = false }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Leave the demo") }
    }
}

@Composable
private fun SessionPicker(code: String, title: String, sessions: List<SurveySession>, picked: String?, model: UiModel, onPick: (String) -> Unit) {
    GearPanel(code, title) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            sessions.forEach { s ->
                val who = s.originDevice ?: "this device"
                GearPill("${model.platform.formatDateTime(s.startedMs)} · ${s.protocol} · $who", picked == s.id) { onPick(s.id) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultPanels(r: ObserverRover.Result, track: List<Pair<Double, Double>>) {
    GearPanel("O3", "RESULT · ${r.protocol?.uppercase() ?: "--"}") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearReadout("Rover heard", r.heardShare?.let { "${(it * 100).toInt()} %" } ?: "--", StageInk.rx, width = 100.dp)
            GearReadout("Both heard", "${r.matched.size}", width = 92.dp)
            GearReadout("Missed", "${r.misses.size}", if (r.misses.isNotEmpty()) StageInk.tx else MaterialTheme.colorScheme.onSurface, width = 80.dp)
            GearReadout("Can't judge", "${r.unjudged.values.sum()}", Pal.muted, width = 96.dp)
            GearReadout("Rover only", "${r.roverOnly}", width = 88.dp)
        }
        Text(r.offsetMs?.let { o -> "Rover clock is ${secs(kotlin.math.abs(o))} ${if (o >= 0) "ahead of" else "behind"} the observer's, give or take " +
            "${secs(r.offsetSpreadMs ?: 0)}, worked out from ${r.offsetPairs} packets both heard." }
            ?: "Only ${r.offsetPairs} packets were heard by both, too few to line up the two clocks, so misses can't be judged.",
            fontSize = 13.sp)
        if (r.duplicatesIgnored > 0) Text("${r.duplicatesIgnored} repeat copies of the same packet were counted once.", fontSize = 12.sp, color = Pal.muted)
        if (r.unjudged.isNotEmpty()) {
            Text("Seen at the observer only, can't be judged:", fontSize = 13.sp)
            r.unjudged.forEach { (u, n) -> Text("• $n · ${u.label}", fontSize = 12.sp, color = Pal.muted) }
        }
    }
    if (track.isNotEmpty()) GearPanel("O4", "WHERE THE ROVER WAS") {
        TrackPlot(track, r)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(StageInk.rx); Text("both heard", fontSize = 12.sp)
            Dot(StageInk.tx); Text("rover missed", fontSize = 12.sp)
        }
        Text("Missed packets are placed at the rover's own position from a reception close in time; none are filled in across gaps.",
            fontSize = 12.sp, color = Pal.muted)
    }
    if (r.misses.isNotEmpty()) GearPanel("O5", "MISSED, NEWEST FIRST", foldedSummary = "${r.misses.size} packet${if (r.misses.size == 1) "" else "s"} the rover missed; the newest ${minOf(12, r.misses.size)} are listed.") {
        r.misses.sortedByDescending { it.refRxMs }.take(12).forEach { m ->
            Text("${MeshEnums.nodeId(m.fromNode)} · packet ${m.packetId} · time known to ±${secs(m.timeUncertaintyMs)}" +
                (m.refSnr?.let { " · observer SNR ${(it * 10).toInt() / 10.0}" } ?: ""), fontFamily = MonoFamily, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Dot(c: androidx.compose.ui.graphics.Color) = Box(Modifier.size(10.dp).background(c, CircleShape))

@Composable
private fun TrackPlot(track: List<Pair<Double, Double>>, r: ObserverRover.Result) {
    val grid = Pal.divider; val line = Pal.muted; val hit = StageInk.rx; val miss = StageInk.tx
    Canvas(Modifier.fillMaxWidth().height(220.dp).background(Pal.overlay.copy(alpha = 0.4f), RoundedCornerShape(4.dp))) {
        val all = track + r.misses.map { it.lat to it.lon }
        val minLat = all.minOf { it.first }; val maxLat = all.maxOf { it.first }
        val minLon = all.minOf { it.second }; val maxLon = all.maxOf { it.second }
        val k = kotlin.math.cos((minLat + maxLat) / 2 * kotlin.math.PI / 180)
        val spanX = ((maxLon - minLon) * k).coerceAtLeast(1e-6); val spanY = (maxLat - minLat).coerceAtLeast(1e-6)
        val pad = 16f
        val scale = minOf((size.width - 2 * pad) / spanX.toFloat(), (size.height - 2 * pad) / spanY.toFloat())
        // Centre the drive in the box so a mostly north-south drive doesn't hug the left edge.
        val ox = (size.width - 2 * pad - spanX.toFloat() * scale) / 2; val oy = (size.height - 2 * pad - spanY.toFloat() * scale) / 2
        fun p(lat: Double, lon: Double) = Offset(pad + ox + ((lon - minLon) * k).toFloat() * scale, size.height - pad - oy - (lat - minLat).toFloat() * scale)
        for (i in 1..3) { val y = size.height * i / 4; drawLine(grid, Offset(0f, y), Offset(size.width, y), 1f) }
        track.zipWithNext().forEach { (a, b) -> drawLine(line.copy(alpha = 0.5f), p(a.first, a.second), p(b.first, b.second), 2f) }
        // Misses first, so on an out-and-back drive the packets heard on the same road still show on top.
        r.misses.forEach { m -> drawCircle(miss, 5f, p(m.lat, m.lon)) }
        r.matched.forEach { m -> val la = m.lat; val lo = m.lon; if (la != null && lo != null) drawCircle(hit, 4f, p(la, lo)) }
    }
}

private fun secs(ms: Long): String = if (ms < 1000) "$ms ms" else if (ms < 120_000) "${(ms / 100) / 10.0} s" else "${ms / 60_000} min"
