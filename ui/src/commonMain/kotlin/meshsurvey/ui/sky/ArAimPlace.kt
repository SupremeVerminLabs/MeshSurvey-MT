@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui.sky

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import meshsurvey.core.model.KnownNode
import meshsurvey.core.plan.Clearance
import meshsurvey.core.sky.AimTrack
import meshsurvey.core.sky.Basis
import meshsurvey.core.sky.Breadcrumbs
import meshsurvey.core.sky.NodeSignal
import meshsurvey.core.sky.RepeaterPlacement
import meshsurvey.core.sky.RidgeFinder
import meshsurvey.core.sky.SunArc
import meshsurvey.core.sky.TerrainScan
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.toolkit.AntennaAim
import meshsurvey.core.toolkit.BearingSweep
import meshsurvey.ui.BearingSweepRose
import meshsurvey.ui.UiModel
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * AR antenna alignment (item 8) and AR repeater placement (item 9). Alignment only listens: it reads receptions already logged
 * and never asks a radio to send or change anything. Placement is drawing and terrain arithmetic only.
 */

private val Ink = Color(0xFFF0FBFF); private val Dim = Color(0xFF9FB6C4); private val Sel = Color(0xFF71F3CD); private val Amber = Color(0xFFFFBC70)
private val Panel = Color(0xFF112434)

/** Snapshot of the alignment layer for the screen, with its actions. */
class ArAim(
    /** Nodes heard directly in the last 15 minutes: heard id to packet count. */
    val choices: List<Pair<String, Int>>,
    val name: (String) -> String,
    val target: String?,
    val running: Boolean,
    val bins: List<BearingSweep.Bin>,
    val earlier: List<BearingSweep.Bin>?,
    val recent: List<AntennaAim.Reading>,
    /** Why alignment can't run, if it can't. */
    val note: String?,
    val onPick: (String) -> Unit = {}, val onStart: () -> Unit = {}, val onStop: () -> Unit = {},
    val onKeep: () -> Unit = {}, val onClear: () -> Unit = {},
) {
    val peak: BearingSweep.Bin? get() = BearingSweep.peak(bins)
}

/** Snapshot of the placement layer: the spot, what it could see, and the actions. */
class ArPlace(
    val report: RepeaterPlacement.Report?,
    val busy: Boolean,
    val mastM: Double,
    val note: String?,
    val onTap: (bearingDeg: Double, elevationDeg: Double) -> Unit = { _, _ -> },
    val onMast: (Double) -> Unit = {},
    val onClear: () -> Unit = {},
)

/** A heard id as a name: the known node it matches ("likely" when only a short prefix matches), else the id. */
fun aimName(id: String, known: List<KnownNode>): String {
    val hits = known.filter { NodeSignal.matches(id, it) }
    val n = hits.firstOrNull()?.let { it.name ?: it.nodeId } ?: return id
    return when { id.startsWith("mt:!") -> n; hits.size == 1 -> "likely $n"; else -> "possibly $n" }
}

/**
 * Alignment state for Ridge Finder: the radio's recent direct transmitters, the readings from the chosen one since the sweep
 * started, and the heading samples the screen feeds in. Polls the log every second while the layer is on.
 */
@Composable
fun rememberArAim(model: UiModel, known: List<KnownNode>, on: Boolean, headings: MutableList<AimTrack.Heading>): ArAim? {
    if (!on) return null
    val store = model.station.store
    val all by model.station.receivers.collectAsState()
    val receiver = all.firstOrNull { !model.station.isSimulated(it) && it.radio.info.myNodeNum != null }?.radio?.info?.myNodeNum
    var tick by remember { mutableStateOf(model.engine.clock.wallMs()) }
    LaunchedEffect(Unit) { while (true) { tick = model.engine.clock.wallMs(); delay(1000) } }
    var target by remember { mutableStateOf<String?>(null) }
    var from by remember { mutableStateOf(0L) }
    var earlier by remember { mutableStateOf(AimTrack.decode(runCatching { store.getMeta(AimTrack.META_KEY) }.getOrNull())) }
    // database reads and the heading sort run off the main thread, so the camera overlay keeps its frame rate
    val choices by produceState(emptyList<Pair<String, Int>>(), receiver, tick / 5000) {
        val now = tick
        value = receiver?.let { r -> withContext(Dispatchers.Default) { runCatching { AntennaAim.aimable(store.observations(ObsFilter(fromMs = now - 15 * 60_000L, toMs = now, receiverNode = r))) }.getOrNull() } } ?: emptyList()
    }
    val sweep by produceState(emptyList<AntennaAim.Reading>() to BearingSweep.bins(emptyList()), receiver, target, from, tick / 1000) {
        val r = receiver; val t = target; val start = from; val now = tick
        val hs = headings.toList()   // copied here on the main thread, where the screen adds to it
        value = if (r != null && t != null && start > 0) withContext(Dispatchers.Default) {
            val rs = runCatching { AntennaAim.readings(store.observations(ObsFilter(fromMs = start, toMs = now, receiverNode = r)), t) }.getOrDefault(emptyList())
            rs to BearingSweep.bins(AimTrack.directions(rs, hs))
        } else emptyList<AntennaAim.Reading>() to BearingSweep.bins(emptyList())
    }
    val readings = sweep.first; val bins = sweep.second
    val note = when {
        receiver == null -> "Connect a radio to aim an antenna. Alignment only listens: nothing is sent."
        choices.isEmpty() && target == null -> "No node heard directly in the last 15 minutes yet. Alignment needs packets from the node you aim at."
        else -> null
    }
    return ArAim(choices, { aimName(it, known) }, target, from > 0, bins, earlier, readings.takeLast(AntennaAim.RECENT), note,
        onPick = { target = it; from = 0L; headings.clear() },
        onStart = { from = model.engine.clock.wallMs(); headings.clear() },
        onStop = { from = 0L },
        onKeep = { val text = AimTrack.encode(bins); runCatching { store.setMeta(AimTrack.META_KEY, text) }; earlier = AimTrack.decode(text) },
        onClear = { from = 0L; headings.clear() })
}

/** Placement state: a tap places the spot (on the terrain where tiles cover it), the mast slider sets its height. */
@Composable
fun rememberArPlace(ar: ArData?, targets: List<RidgeFinder.Target>, on: Boolean, nowMs: Long): ArPlace? {
    if (!on) return null
    var spot by remember { mutableStateOf<RepeaterPlacement.Spot?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var mast by remember { mutableStateOf(6.0) }
    val ground = ar?.ground
    val report by produceState<RepeaterPlacement.Report?>(null, spot, mast, ground) {
        val s = spot
        // a mast drag changes the height every metre: wait for it to rest, so the stale runs are cancelled before they start
        if (s != null) delay(250)
        value = if (s == null || ar == null) null else withContext(Dispatchers.Default) {
            val here = ground?.invoke(ar.fromLat, ar.fromLon)
            val eyeAbove = if (here != null && ar.eyeAltM != null) (ar.eyeAltM - here).coerceIn(1.0, 60.0) else 1.5
            RepeaterPlacement.report(ground, ar.fromLat, ar.fromLon, eyeAbove, s, mast,
                targets.filter { it.kind != "saved site" }.map { Triple(it.name, it.lat, it.lon) }, SunArc.yearOf(nowMs))
        }
    }
    return ArPlace(report?.takeIf { it.spot == spot && it.mastM == mast }, spot != null && (report?.spot != spot || report?.mastM != mast), mast,
        note ?: if (spot == null) "Tap the ground in the camera view to place a virtual repeater there." else null,
        onTap = { b, e -> if (ar != null) {
            val d = ar
            val g = d.ground; val eye = d.eyeAltM
            val hit = if (g != null && eye != null) RepeaterPlacement.hit(g, d.fromLat, d.fromLon, eye, b, e, 30_000.0) else null
            spot = hit ?: RepeaterPlacement.along(d.fromLat, d.fromLon, b, 500.0).let { s ->
                val gm = g?.invoke(s.lat, s.lon)
                if (gm != null) s.copy(groundM = gm, basis = Basis.PREDICTED) else s
            }
            note = when {
                hit != null -> null
                g == null -> "No terrain tiles here, so the spot is 500 m out on that bearing and its height is unknown."
                else -> "That point is sky or beyond 30 km, so the spot is 500 m out on that bearing."
            }
        } },
        onMast = { mast = it }, onClear = { spot = null; note = null })
}

/** Alignment controls and record under the camera view: node choice, start/stop, the sweep rose and its verdict. */
@Composable
fun ArAimPanel(aim: ArAim, aimAt: RidgeFinder.Placed?) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel).padding(12.dp).testTag("ar.aim"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("ANTENNA ALIGNMENT", color = Sel, fontSize = 12.sp, letterSpacing = 1.sp)
        Text("Hold the phone along the antenna boom and turn slowly. Each packet from the node you pick is filed under the way the camera pointed when it arrived. It only listens: nothing is sent.",
            color = Dim, fontSize = 12.sp)
        aim.note?.let { Text(it, color = Amber, fontSize = 13.sp) }
        if (aim.choices.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            aim.choices.take(8).forEach { (id, n) -> Btn("${aim.name(id)} · $n", id == aim.target, "ar.aim.pick.$id") { aim.onPick(id) } }
        }
        if (aim.target != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (aim.running) Btn("Stop sweep", true, "ar.aim.stop") { aim.onStop() } else Btn("Start sweep", false, "ar.aim.start") { aim.onStart() }
            if (aim.bins.any { it.count > 0 }) { Btn("Keep as earlier pass", false, "ar.aim.keep") { aim.onKeep() }; Btn("Clear", false, "ar.aim.clear") { aim.onClear() } }
        }
        val filled = aim.bins.count { it.count > 0 }
        if (filled > 0 || aim.earlier != null) {
            BearingSweepRose(aim.bins, aim.earlier, aim.peak?.index, {}, Modifier.fillMaxWidth().aspectRatio(1.4f))
            Text(aim.peak?.let { "Best sampled so far: ${BearingSweep.label(it.index)} (median SNR ${(it.medianSnr!! * 10).roundToInt() / 10.0} dB over ${it.count} packets, measured). This describes your antenna here; it doesn't locate the node." }
                ?: "Not enough packets in any direction yet: a direction needs ${AntennaAim.MIN_SURE} before it can be the best.",
                color = Ink, fontSize = 13.sp, modifier = Modifier.testTag("ar.aim.verdict"))
            if (aim.earlier != null) Text("The outline is the pass you kept earlier.", color = Dim, fontSize = 12.sp)
        }
        aimAt?.let { Text("Aim guide: ${it.target.name} is at ${RidgeFinder.bearing(it.bearingDeg)} (its reported position).", color = Dim, fontSize = 12.sp) }
    }
}

/** Placement readout: where the spot is, what it could see with this mast, and its sunlight. */
@Composable
fun ArPlacePanel(place: ArPlace) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel).padding(12.dp).testTag("ar.place"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("PLACE A REPEATER", color = Sel, fontSize = 12.sp, letterSpacing = 1.sp)
        place.note?.let { Text(it, color = Amber, fontSize = 13.sp) }
        Text("Mast ${place.mastM.roundToInt()} m", color = Ink, fontSize = 14.sp)
        Slider(place.mastM.toFloat(), { place.onMast(it.roundToInt().toDouble()) }, valueRange = 2f..30f, modifier = Modifier.testTag("ar.place.mast"))
        if (place.busy) Text("Working out what it could see…", color = Dim, fontSize = 13.sp)
        place.report?.let { r -> placeLines(r).forEach { Text(it, color = Ink, fontSize = 13.sp) } }
        if (place.report != null) Btn("Remove", false, "ar.place.clear") { place.onClear() }
        Text("A sketch for comparing spots: bare-earth terrain only (no trees or buildings), and the node antennas are assumed ${RepeaterPlacement.NODE_ANTENNA_M.roundToInt()} m up.",
            color = Dim, fontSize = 11.sp)
    }
}

/** The readout sentences for a placement, each naming its basis. */
fun placeLines(r: RepeaterPlacement.Report): List<String> = buildList {
    val s = r.spot
    add("Spot ${RidgeFinder.distance(s.distanceM)} away at ${RidgeFinder.bearing(s.bearingDeg)}" +
        (s.groundM?.let { ", ground ${it.roundToInt()} m above sea level (predicted from terrain tiles)." } ?: ", ground height unknown (no terrain tiles)."))
    r.fromHere?.let { add("From where you stand: ${it.label.lowercase()} (predicted).") }
    if (s.groundM != null) add(if (r.checked == 0) "No known nodes within ${RidgeFinder.distance(r.rangeM)} to check against."
        else "With this mast it would have terrain line of sight to ${r.seen.size} of ${r.checked} known nodes within ${RidgeFinder.distance(r.rangeM)} (predicted)" +
            (if (r.seen.isNotEmpty()) ": ${r.seen.take(4).joinToString(", ")}${if (r.seen.size > 4) " and ${r.seen.size - 4} more" else ""}." else "."))
    val w = r.winter; val su = r.summer
    if (w != null && su != null) add("Sun clear of the terrain at the mast top: ${RepeaterPlacement.hm(w.clearMin)} of ${RepeaterPlacement.hm(w.aboveHorizonMin)} daylight on the shortest day, " +
        "${RepeaterPlacement.hm(su.clearMin)} of ${RepeaterPlacement.hm(su.aboveHorizonMin)} on the longest (calculated; clouds and trees not included).")
}

@Composable
private fun Btn(text: String, on: Boolean, tag: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, if (on) Sel else Ink.copy(alpha = .6f), RoundedCornerShape(6.dp))
        .background(if (on) Sel.copy(alpha = .16f) else Color.Transparent).clickable(onClick = onClick).testTag(tag).padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center) { Text(text, color = Ink, fontSize = 13.sp, maxLines = 1) }
}

/** Screen x of a true bearing on the compass tape (linear across the field of view, as Ridge Finder's tape). */
private fun ArFrame.tapeX(bearing: Double, w: Float): Float = (w / 2 + RidgeFinder.turn(bearing, trueBearingDeg!!) / hFovDeg * w).toFloat()

/**
 * Alignment over the camera: the sweep's bins as a coloured band under the compass tape (the best bin outlined, the kept pass as
 * thin ticks), an aim line to the selected target with the turn to make, and the last few readings as a small chart.
 */
internal fun DrawScope.drawAimLayer(tm: TextMeasurer, f: ArFrame, aim: ArAim, aimAt: RidgeFinder.Placed?, topPx: Float) {
    val w = size.width; val h = size.height
    val bandTop = topPx + 2.dp.toPx(); val bandH = 18.dp.toPx()
    val half = BearingSweep.BIN_DEG / 2.0
    fun span(i: Int): Pair<Float, Float>? {
        val c = i * BearingSweep.BIN_DEG.toDouble()
        if (abs(RidgeFinder.turn(c, f.trueBearingDeg!!)) > f.hFovDeg / 2 + half) return null
        return f.tapeX(c - half, w) to f.tapeX(c + half, w)
    }
    aim.earlier?.filter { it.count > 0 }?.forEach { b ->
        val (x0, x1) = span(b.index) ?: return@forEach
        drawRect(Ink.copy(alpha = .55f), Offset(x0 + 1, bandTop + bandH + 2.dp.toPx()), Size(x1 - x0 - 2, 2.dp.toPx()))
    }
    val peak = aim.peak
    for (b in aim.bins) {
        if (b.count == 0) continue
        val (x0, x1) = span(b.index) ?: continue
        val ink = CRUMB_INK[Breadcrumbs.step(b.medianSnr)]
        drawRect(ink.copy(alpha = if (b.count >= AntennaAim.MIN_SURE) .85f else .4f), Offset(x0 + 1, bandTop), Size(x1 - x0 - 2, bandH))
        if (b.index == peak?.index) drawRect(Sel, Offset(x0, bandTop - 2), Size(x1 - x0, bandH + 4), style = Stroke(3f))
        b.medianSnr?.let { snr ->
            val l = tm.measure("${(snr * 10).roundToInt() / 10.0}", TextStyle(color = Color(0xFF0B1620), fontSize = 10.sp))
            if (l.size.width < x1 - x0 - 4) drawText(l, topLeft = Offset((x0 + x1) / 2 - l.size.width / 2f, bandTop + (bandH - l.size.height) / 2))
        }
    }
    // aim line to the selected target, and the turn to make
    if (aimAt != null) {
        val turn = RidgeFinder.turn(aimAt.bearingDeg, f.trueBearingDeg!!)
        if (abs(turn) <= f.hFovDeg / 2) {
            val x = f.tapeX(aimAt.bearingDeg, w)
            drawLine(Sel, Offset(x, bandTop + bandH), Offset(x, h), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f)))
        }
        val words = when { abs(turn) < 2 -> "On target: ${aimAt.target.name}"; turn > 0 -> "Turn ${turn.roundToInt()}° right for ${aimAt.target.name}"; else -> "Turn ${(-turn).roundToInt()}° left for ${aimAt.target.name}" }
        val l = tm.measure(words, TextStyle(color = Ink, fontSize = 13.sp, background = Color(0xCC0B1620)))
        drawText(l, topLeft = Offset(w / 2 - l.size.width / 2f, h - l.size.height - 10.dp.toPx()))
    }
    // live reception history: the last few packets' SNR, oldest left
    if (aim.recent.isNotEmpty()) {
        val bw = 120.dp.toPx(); val bh = 42.dp.toPx(); val x0 = 8.dp.toPx(); val y0 = h - bh - 40.dp.toPx()
        drawRect(Color(0xCC0B1620), Offset(x0, y0), Size(bw, bh))
        val step = bw / AntennaAim.RECENT
        aim.recent.forEachIndexed { i, r ->
            val snr = r.snr ?: return@forEachIndexed
            val frac = ((snr + 20) / 32).coerceIn(.05, 1.0).toFloat()
            drawRect(CRUMB_INK[Breadcrumbs.step(snr)], Offset(x0 + i * step + 2, y0 + bh * (1 - frac)), Size(step - 4, bh * frac))
        }
        val l = tm.measure("last ${aim.recent.size} SNR", TextStyle(color = Dim, fontSize = 9.sp))
        drawText(l, topLeft = Offset(x0 + 3, y0 + 1))
    }
}

/** The virtual repeater: a mast from the ground to the mast top with a small enclosure and whip, labelled; dashed where its ground is unknown. */
internal fun DrawScope.drawPlaceLayer(tm: TextMeasurer, f: ArFrame, place: ArPlace, eyeAltM: Double?, topPx: Float) {
    val r = place.report ?: return
    val s = r.spot
    if (abs(RidgeFinder.turn(s.bearingDeg, f.trueBearingDeg!!)) > f.hFovDeg / 2 + 5) return
    val w = size.width; val h = size.height
    val baseEl: Double; val topEl: Double
    if (s.groundM != null && eyeAltM != null) {
        baseEl = TerrainScan.angleTo(eyeAltM, s.groundM!!, s.distanceM); topEl = TerrainScan.angleTo(eyeAltM, s.groundM!! + r.mastM, s.distanceM)
    } else {
        baseEl = kotlin.math.atan2(-1.5, s.distanceM) * 180 / kotlin.math.PI; topEl = kotlin.math.atan2(r.mastM - 1.5, s.distanceM) * 180 / kotlin.math.PI
    }
    val base = f.toScreen(s.bearingDeg, baseEl, w, h) ?: return
    val top = f.toScreen(s.bearingDeg, topEl, w, h) ?: return
    val len = (base.y - top.y).coerceAtLeast(14.dp.toPx())
    val topPt = Offset(top.x, base.y - len)
    val unknown = s.groundM == null
    val ink = Ink
    drawOval(Color(0x66000000), Offset(base.x - 10.dp.toPx(), base.y - 3.dp.toPx()), Size(20.dp.toPx(), 6.dp.toPx()))
    drawLine(ink.copy(alpha = .9f), base, topPt, 3f, pathEffect = if (unknown) PathEffect.dashPathEffect(floatArrayOf(8f, 6f)) else null)
    val box = (len * .18f).coerceIn(6.dp.toPx(), 22.dp.toPx())
    drawRoundRect(Color(0xFF2B6FA8), Offset(topPt.x - box * .45f, topPt.y + box * .3f), Size(box * .9f, box * 1.2f), androidx.compose.ui.geometry.CornerRadius(2f))
    drawRoundRect(ink, Offset(topPt.x - box * .45f, topPt.y + box * .3f), Size(box * .9f, box * 1.2f), androidx.compose.ui.geometry.CornerRadius(2f), style = Stroke(1.5f))
    drawLine(ink, topPt, Offset(topPt.x, topPt.y - box * 1.3f), 2.5f)
    val tri = Path().apply { moveTo(base.x, base.y + 2); lineTo(base.x - 6.dp.toPx(), base.y + 10.dp.toPx()); lineTo(base.x + 6.dp.toPx(), base.y + 10.dp.toPx()); close() }
    drawPath(tri, Sel)
    val label = "VIRTUAL REPEATER · ${RidgeFinder.distance(s.distanceM)} · mast ${r.mastM.roundToInt()} m" +
        (r.fromHere?.let { "\n${if (it == Clearance.Status.OBSTRUCTED) "no line of sight from here" else "line of sight from here"} · sees ${r.seen.size}/${r.checked} nodes" } ?: "")
    val l = tm.measure(label, TextStyle(color = Ink, fontSize = 11.sp, background = Color(0xCC0B1620)))
    val ly = (topPt.y - box * 1.3f - l.size.height - 4.dp.toPx()).coerceAtLeast(topPx + 4.dp.toPx())
    drawText(l, topLeft = Offset((topPt.x - l.size.width / 2f).coerceIn(4f, w - l.size.width - 4f), ly))
}
