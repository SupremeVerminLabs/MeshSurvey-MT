package meshsurvey.ui.studies

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.plan.LinkPlan
import meshsurvey.core.toolkit.NetSim
import meshsurvey.ui.fmt
import meshsurvey.ui.studies.StudyInk.amber
import meshsurvey.ui.studies.StudyInk.blue
import meshsurvey.ui.studies.StudyInk.cream
import meshsurvey.ui.studies.StudyInk.grid
import meshsurvey.ui.studies.StudyInk.lime
import meshsurvey.ui.studies.StudyInk.muted
import meshsurvey.ui.studies.StudyInk.pink
import meshsurvey.ui.studies.StudyInk.red
import meshsurvey.ui.studies.StudyInk.teal
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private fun signed(v: Double, d: Int = 1) = (if (v > 0.04) "+" else "") + fmt(v, d).replace('-', '−')

private fun snrColor(v: Double) = when { v < -8 -> red; v < 0 -> amber; else -> teal }

private fun clock(h: Double): String {
    val m = ((h % 24 + 24) % 24 * 60).roundToInt() % (24 * 60)
    return "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
}

// ---------------------------------------------------------------- Signal waterfall (Monitor)

/** Direct packets of the last 15 minutes as stacked SNR ridges, newest at the front. */
@Composable
fun WaterfallStudy(w: Waterfall.Result, still: Boolean, modifier: Modifier = Modifier) {
    val stats = listOf(
        StudyStat("Direct copies", w.counted.toString(), tone = teal),
        StudyStat("Most at", w.modeDb?.let { signed(it.toDouble(), 0) } ?: "–", "dB"),
        StudyStat("Slice", (w.sliceMs / 1000).toString(), "s"),
        StudyStat("Window", "15", "min", lime),
    )
    val left = buildList {
        if (w.notDirect > 0) add("${w.notDirect} relayed or unknown-path copies")
        if (w.outOfRange > 0) add("${w.outOfRange} outside ${w.minDb} to +${w.minDb + w.bins} dB")
        if (w.noSnr > 0) add("${w.noSnr} without an SNR")
    }
    StudyFrame("Live packets", "Signal waterfall", still, stats, "studyWaterfall",
        "Signal waterfall: ${w.counted} direct packets in the last 15 minutes by SNR", modifier, height = 230.dp, scrub = false,
        note = "How many direct packets arrived at each SNR, 20 seconds per row, newest in front. Height is packets per 1 dB step, " +
            "not signal strength. Only direct copies count, because a relayed copy's SNR belongs to the last repeater." +
            (if (left.isNotEmpty()) " Left out: ${left.joinToString(", ")}." else "")) { u, tm -> drawWaterfall(w, u, tm) }
}

private fun DrawScope.drawWaterfall(w: Waterfall.Result, u: Float, tm: TextMeasurer) {
    val W = size.width; val H = size.height
    val x0 = W * 0.17f; val x1 = W * 0.86f; val zBack = H * 0.12f; val zFront = H * 0.80f
    val skew = W * 0.10f
    fun pp(x: Float, z: Float) = Offset(x0 + (x1 - x0) * x - skew * z + skew, zBack + (zFront - zBack) * z - H * 0.05f * x)
    for (i in 0..8) drawLine(grid, pp(i / 8f, 0f), pp(i / 8f, 1f))
    val n = w.slices
    if (w.counted == 0) studyText(tm, "No direct packets with an SNR in the last 15 minutes", W / 2, H * 0.45f, 12f, muted, 0)
    val peak = max(1, w.peak).toFloat()
    val hMax = H * 0.42f
    for (j in 0 until n) {
        val z = (j + 1f) / n
        val row = w.counts[j]
        val pts = (0 until w.bins).map { b ->
            val x = (b + 0.5f) / w.bins
            val base = pp(x, z)
            Offset(base.x, base.y - row[b] / peak * hMax)
        }
        val path = Path().apply {
            moveTo(pp(0f, z).x, pp(0f, z).y)
            pts.forEach { lineTo(it.x, it.y) }
            lineTo(pp(1f, z).x, pp(1f, z).y); close()
        }
        val newest = j == n - 1
        val c = if (newest) lime else Color.hsl(196f - 40f * z, 0.85f, 0.41f + 0.24f * z)
        drawPath(path, StudyInk.panel.copy(alpha = 0.85f))
        val line = Path().apply { pts.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
        drawPath(line, c.copy(alpha = if (newest) 0.6f + 0.4f * sin(u * 2 * PI.toFloat()).let { abs(it) } else 0.9f),
            style = Stroke(if (j % 5 == 4 || newest) 2f else 1.1f))
    }
    for (i in 0..4) {
        val db = w.minDb + w.bins * i / 4
        val p = pp(i / 4f, 1f)
        studyText(tm, signed(db.toDouble(), 0), p.x, p.y + 12, 10f, cream, 0)
    }
    listOf("−15 min" to 0f, "−10" to 1 / 3f, "−5" to 2 / 3f, "now" to 1f).forEach { (s, z) ->
        val p = pp(1f, z); studyText(tm, s, p.x + 6, p.y, 10f, if (z == 1f) lime else muted)
    }
    studyText(tm, "SNR dB", 6f, H - 10, 10f, muted)
}

// ---------------------------------------------------------------- Remove a repeater (network simulator)

/**
 * The made-up network with one node taken out and put back: who stops hearing a message from the source, and which path takes
 * over. Every link and hop count comes from the simulator's own flood.
 */
@Composable
fun OutageStudy(nodes: List<NetSim.Node>, links: List<NetSim.Link>, r: Outage.Result, still: Boolean, modifier: Modifier = Modifier) {
    val byId = nodes.associateBy { it.id }
    fun name(id: Int?) = id?.let { byId[it]?.name } ?: "–"
    val stats = listOf(
        StudyStat("Reached", "${r.before.size - (if (r.removed in r.before) 1 else 0)} → ${r.after.size}", tone = lime),
        StudyStat("Cut off", r.cutOff.size.toString(), tone = if (r.cutOff.isEmpty()) cream else red),
        StudyStat("Rerouted", r.rerouted.size.toString(), tone = if (r.rerouted.isEmpty()) cream else amber),
        StudyStat("To ${name(r.target)}", (if (r.pathBefore.isEmpty()) "–" else "${r.pathBefore.size - 1}") + " → " +
            (if (r.pathAfter.isEmpty()) "lost" else "${r.pathAfter.size - 1}"), "hops", teal),
    )
    StudyFrame("Simulator", "Remove ${name(r.removed)}", still, stats, "studyOutage",
        "Remove a repeater: without ${name(r.removed)}, ${r.cutOff.size} nodes are cut off and ${r.rerouted.size} take another path", modifier,
        height = 260.dp,
        note = "Messages from ${name(r.source)}. ${name(r.removed)} goes off part way through the loop and comes back at the end. " +
            "This is the simulator's copy of the network only; no real radio is changed.") { u, tm -> drawOutage(nodes, links, r, u, tm) }
}

private fun DrawScope.drawOutage(nodes: List<NetSim.Node>, links: List<NetSim.Link>, r: Outage.Result, u: Float, tm: TextMeasurer) {
    if (nodes.isEmpty()) return
    val off = u > 0.3f && u < 0.86f
    val reach = if (off) r.after else r.before
    val minLat = nodes.minOf { it.lat }; val maxLat = nodes.maxOf { it.lat }
    val minLon = nodes.minOf { it.lon }; val maxLon = nodes.maxOf { it.lon }
    val k = cos((minLat + maxLat) / 2 * PI / 180)
    val spanX = max(1e-6, (maxLon - minLon) * k); val spanY = max(1e-6, maxLat - minLat)
    val pad = 34f
    val s = min((size.width - 2 * pad) / spanX, (size.height - 2 * pad - 14) / spanY)
    val ox = (size.width - spanX * s) / 2; val oy = (size.height - 14 - spanY * s) / 2
    val pos = nodes.associate { n -> n.id to Offset(((n.lon - minLon) * k * s + ox).toFloat(), ((maxLat - n.lat) * s + oy).toFloat()) }
    val usable = links.filter { it.marginAB >= 0 || it.marginBA >= 0 }
    fun edge(a: Int, b: Int) = if (a < b) a to b else b to a
    val path = if (off) r.pathAfter else r.pathBefore
    val hot = path.zipWithNext { a, b -> edge(a, b) }.toSet()
    for (l in usable) {
        val a = pos[l.a] ?: continue; val b = pos[l.b] ?: continue
        val cut = off && (l.a == r.removed || l.b == r.removed)
        val dead = (l.a != r.source && l.a !in reach) || (l.b != r.source && l.b !in reach)
        val isHot = edge(l.a, l.b) in hot
        val c = when { isHot -> lime; cut -> red.copy(alpha = 0.55f); dead -> red.copy(alpha = 0.35f); else -> teal.copy(alpha = 0.45f) }
        if (isHot) drawLine(lime.copy(alpha = 0.2f), a, b, 9f, StrokeCap.Round)
        drawLine(c, a, b, if (isHot) 2.6f else 1.4f, pathEffect = if (cut) PathEffect.dashPathEffect(floatArrayOf(6f, 7f)) else null)
    }
    // the message travelling the traced path
    if (path.size >= 2) {
        val segs = path.size - 1
        val t = (u * 4.5f) % 1f
        val f = t * segs; val i = floor(f).toInt().coerceAtMost(segs - 1)
        val a = pos[path[i]]!!; val b = pos[path[i + 1]]!!
        val p = a + (b - a) * (f - i)
        drawCircle(cream.copy(alpha = 0.25f), 11f, p); drawCircle(cream, 4.5f, p)
    }
    val collapse = if (off) smooth((u - 0.3f) * 8) else 0f
    for (n in nodes) {
        val p = pos[n.id] ?: continue
        val gone = off && n.id == r.removed
        val lost = !gone && n.id != r.source && n.id !in reach
        val c = when { n.id == r.source -> lime; gone || lost -> red; n.id == r.target -> lime; else -> teal }
        val rad = if (n.id == r.removed) 9f else if (n.role.relays) 7f else 5f
        drawCircle(c.copy(alpha = 0.18f), rad * 2.6f, p)
        drawCircle(c, rad, p)
        if (gone) {
            drawCircle(red.copy(alpha = 0.5f * (1 - collapse) + 0.2f), rad + 6 + 26 * collapse, p, style = Stroke(1.4f))
            drawLine(StudyInk.ink, p + Offset(-5f, -5f), p + Offset(5f, 5f), 2.4f); drawLine(StudyInk.ink, p + Offset(-5f, 5f), p + Offset(5f, -5f), 2.4f)
        }
        if (n.id == r.source || n.id == r.removed || n.id == r.target || lost)
            studyText(tm, (if (gone) "${n.name} OFF" else n.name).uppercase(), p.x, p.y - rad - 10, 9f, c, 0, bg = StudyInk.ink.copy(alpha = 0.75f))
    }
    studyText(tm, if (off) "${nodes.first { it.id == r.removed }.name.uppercase()} OFF" else "ALL ON", 8f, size.height - 9, 10f,
        if (off) red else lime, bold = true)
}

// ---------------------------------------------------------------- Packet split (Compare)

/** The last packets in order: each one travels to the radio or radios that logged it. Left-out packets stay grey. */
@Composable
fun SplitStudy(cells: List<Split.Cell>, labelA: String, labelB: String, still: Boolean, modifier: Modifier = Modifier, downtime: String? = null) {
    val both = cells.count { it.kind == Split.Kind.BOTH }; val a = cells.count { it.kind == Split.Kind.A_ONLY }
    val b = cells.count { it.kind == Split.Kind.B_ONLY }; val gap = cells.count { it.kind == Split.Kind.LEFT_OUT }
    val stats = listOf(StudyStat("A only", a.toString(), tone = blue), StudyStat("Both", both.toString(), tone = lime),
        StudyStat("B only", b.toString(), tone = pink), StudyStat("Left out", gap.toString(), tone = muted))
    StudyFrame("Compare", "Packet split", still, stats, "studySplit",
        "Packet split of the last ${cells.size} packets: $both heard by both, $a only by A, $b only by B, $gap left out", modifier,
        height = 210.dp, loopMs = max(6_000L, cells.size * 900L),
        note = "The last ${cells.size} packets, matched by packet ID, played in the order they came. Left out means no fair match " +
            "(for example one radio was disconnected or on other settings), so it counts for neither radio." +
            (downtime?.let { " Radio link downtime, kept apart from the packets: $it." } ?: "")) { u, tm ->
        drawSplit(cells, labelA, labelB, u, tm)
    }
}

private fun DrawScope.drawSplit(cells: List<Split.Cell>, labelA: String, labelB: String, u: Float, tm: TextMeasurer) {
    val W = size.width; val H = size.height
    val top = Offset(W / 2, H * 0.18f)
    val pa = Offset(W * 0.16f, H * 0.52f); val pb = Offset(W * 0.84f, H * 0.52f)
    if (cells.isEmpty()) { studyText(tm, "No matched packets yet", W / 2, H / 2, 12f, muted, 0); return }
    val f = u * cells.size; val idx = floor(f).toInt().coerceIn(0, cells.size - 1); val part = f - idx
    val cur = cells[idx]
    val toA = cur.kind == Split.Kind.BOTH || cur.kind == Split.Kind.A_ONLY
    val toB = cur.kind == Split.Kind.BOTH || cur.kind == Split.Kind.B_ONLY
    fun lane(to: Offset, yes: Boolean, c: Color) {
        val ctrl = Offset((top.x + to.x) / 2, top.y - H * 0.05f)
        val path = Path().apply { moveTo(top.x, top.y); quadraticTo(ctrl.x, ctrl.y, to.x, to.y) }
        drawPath(path, if (yes) c.copy(alpha = 0.8f) else muted.copy(alpha = 0.3f), style = Stroke(if (yes) 2.4f else 1.2f,
            pathEffect = if (yes) null else PathEffect.dashPathEffect(floatArrayOf(5f, 8f))))
        if (yes && cur.kind != Split.Kind.LEFT_OUT) {
            val t = (part * 1.3f).coerceIn(0f, 1f)
            val q = Offset((1 - t) * (1 - t) * top.x + 2 * (1 - t) * t * ctrl.x + t * t * to.x, (1 - t) * (1 - t) * top.y + 2 * (1 - t) * t * ctrl.y + t * t * to.y)
            if (t < 1f) { drawCircle(c.copy(alpha = 0.3f), 10f, q); drawCircle(cream, 3.6f, q) }
        }
        val lit = yes && part > 0.7f
        drawCircle(c.copy(alpha = if (lit) 0.35f else 0.1f), 26f, to)
        drawCircle(if (yes) c else muted, 13f, to, style = Stroke(2f))
        if (lit) drawCircle(c, 6f, to)
    }
    lane(pa, toA, blue); lane(pb, toB, pink)
    drawCircle(StudyInk.ink, 14f, top); drawCircle(cream, 14f, top, style = Stroke(1.5f))
    for (i in 0..2) drawCircle(cream.copy(alpha = 0.3f * (1 - ((part + i) / 3f))), 16f + ((part + i) / 3f) * 30f, top, style = Stroke(1f))
    studyText(tm, "A  $labelA".take(28), pa.x, pa.y + 26, 10f, blue, 0, bold = true)
    studyText(tm, if (toA) cur.snrA?.let { "${signed(it)} dB" } ?: "heard" else "not logged", pa.x, pa.y + 40, 10f, if (toA) cream else muted, 0)
    studyText(tm, "B  $labelB".take(28), pb.x, pb.y + 26, 10f, pink, 0, bold = true)
    studyText(tm, if (toB) cur.snrB?.let { "${signed(it)} dB" } ?: "heard" else "not logged", pb.x, pb.y + 40, 10f, if (toB) cream else muted, 0)
    val (word, c) = when (cur.kind) {
        Split.Kind.BOTH -> "BOTH HEARD" to lime; Split.Kind.A_ONLY -> "A ONLY" to blue
        Split.Kind.B_ONLY -> "B ONLY" to pink; Split.Kind.LEFT_OUT -> "LEFT OUT" to muted
    }
    studyText(tm, word, W / 2, H * 0.48f, 17f, c, 0, bold = true)
    studyText(tm, "packet ${idx + 1} of ${cells.size}", W / 2, H * 0.48f + 18, 10f, muted, 0)
    // the strip: every packet, A row over B row
    val cw = min(14f, (W - 40) / cells.size); val sx = (W - cw * cells.size) / 2; val y = H * 0.80f
    cells.forEachIndexed { i, cl ->
        val x = sx + i * cw
        val aOn = cl.kind == Split.Kind.BOTH || cl.kind == Split.Kind.A_ONLY
        val bOn = cl.kind == Split.Kind.BOTH || cl.kind == Split.Kind.B_ONLY
        val gap = cl.kind == Split.Kind.LEFT_OUT
        drawRect(if (gap) muted.copy(alpha = 0.25f) else if (aOn) blue else grid, Offset(x, y), Size(cw - 3, 10f))
        drawRect(if (gap) muted.copy(alpha = 0.25f) else if (bOn) pink else grid, Offset(x, y + 13), Size(cw - 3, 10f))
        if (i == idx) drawRect(cream, Offset(x - 1, y - 2), Size(cw - 1, 27f), style = Stroke(1.2f))
    }
    studyText(tm, "A", sx - 12, y + 5, 9f, blue); studyText(tm, "B", sx - 12, y + 18, 9f, pink)
}

// ---------------------------------------------------------------- Ridge clearance (Plan a link)

/** The planned link with the antenna at B rising: the ground stays, the path and the space the signal needs move. */
@Composable
fun RidgeStudy(base: LinkPlan.Result, frames: List<LinkPlan.Result>, needed: Double?, still: Boolean, modifier: Modifier = Modifier) {
    val charts = frames.mapNotNull { it.chart }
    if (charts.size != frames.size || charts.isEmpty()) {
        Text("The profile is incomplete, so the mast study can't be drawn: some terrain on this path is not on this device.",
            fontSize = 12.sp, color = meshsurvey.ui.Pal.warn, modifier = modifier.testTag("studyRidgeMissing"))
        return
    }
    val minY = charts.minOf { it.minY }; val maxY = charts.maxOf { it.maxY }
    val lastIdx = frames.lastIndex
    StudyFrame("Plan a link", "Ridge clearance", still, emptyList(), "studyRidge",
        "Ridge clearance: raising the antenna at ${base.request.b.label} from ${fmt(frames.first().request.heightBM, 1)} m to " +
            "${fmt(frames.last().request.heightBM, 1)} m" + (needed?.let { "; it clears at ${fmt(it, 1)} m" } ?: ""), modifier, height = 210.dp,
        note = (needed?.let { "With ${base.request.a.label} at ${fmt(base.request.heightAM, 1)} m, the antenna at ${base.request.b.label} needs " +
            "${fmt(it, 1)} m to keep 60 % of the first Fresnel zone clear. " } ?: "No height up to ${RidgeSweep.MAX_HEIGHT_M.roundToInt()} m at " +
            "${base.request.b.label} clears this path. ") + "Worked out by the planner's clearance check at every step. Terrain only; " +
            "trees and buildings are not in it.") { u, tm ->
        // up for 70 % of the loop, hold, then back down
        val up = when { u < 0.7f -> smooth(u / 0.7f); u < 0.85f -> 1f; else -> 1f - smooth((u - 0.85f) / 0.15f) }
        drawRidge(frames[(up * lastIdx).roundToInt().coerceIn(0, lastIdx)], minY, maxY, tm)
    }
}

private fun DrawScope.drawRidge(r: LinkPlan.Result, minY: Double, maxY: Double, tm: TextMeasurer) {
    val c = r.chart ?: return
    val W = size.width; val H = size.height
    val l = 12f; val rgt = W - 12f; val t = 26f; val b = H - 30f
    val span = max(1.0, maxY - minY) * 1.08
    fun X(d: Double) = (l + (rgt - l) * d / c.totalM).toFloat()
    fun Y(v: Double) = (b - (b - t) * (v - minY) / span).toFloat()
    val ground = Path().apply {
        moveTo(X(c.distM[0]), b)
        c.distM.indices.forEach { lineTo(X(c.distM[it]), Y(c.ground[it])) }
        lineTo(X(c.totalM), b); close()
    }
    drawPath(ground, Color(0xFF1C393C))
    val edge = Path().apply { c.distM.indices.forEach { if (it == 0) moveTo(X(c.distM[it]), Y(c.ground[it])) else lineTo(X(c.distM[it]), Y(c.ground[it])) } }
    drawPath(edge, Color(0xFFBDD5A8), style = Stroke(1.8f))
    val ok = r.complete && r.minMarginM >= 0
    val zc = if (ok) teal else red
    val zone = Path().apply {
        c.distM.indices.forEach { if (it == 0) moveTo(X(c.distM[it]), Y(c.ray[it])) else lineTo(X(c.distM[it]), Y(c.ray[it])) }
        c.distM.indices.reversed().forEach { lineTo(X(c.distM[it]), Y(c.fresnelLow[it])) }
        close()
    }
    drawPath(zone, zc.copy(alpha = 0.18f))
    val low = Path().apply { c.distM.indices.forEach { if (it == 0) moveTo(X(c.distM[it]), Y(c.fresnelLow[it])) else lineTo(X(c.distM[it]), Y(c.fresnelLow[it])) } }
    drawPath(low, zc, style = Stroke(1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))))
    drawLine(cream, Offset(X(0.0), Y(c.ray.first())), Offset(X(c.totalM), Y(c.ray.last())), 1.6f)
    for (i in c.distM.indices) if (c.fresnelLow[i] < c.ground[i]) drawLine(red.copy(alpha = 0.7f), Offset(X(c.distM[i]), Y(c.ground[i])), Offset(X(c.distM[i]), Y(c.fresnelLow[i])), 2f)
    // the two masts
    drawLine(cream, Offset(X(0.0), Y(c.ground.first())), Offset(X(0.0), Y(c.ray.first())), 3f)
    drawLine(lime, Offset(X(c.totalM), Y(c.ground.last())), Offset(X(c.totalM), Y(c.ray.last())), 3f)
    studyText(tm, "A ${fmt(r.request.heightAM, 1)} m", X(0.0) + 4, Y(c.ray.first()) - 10, 10f, cream)
    studyText(tm, "B ${fmt(r.request.heightBM, 1)} m", X(c.totalM) - 4, Y(c.ray.last()) - 10, 11f, lime, 1, bold = true)
    if (c.worst >= 0) {
        val wx = X(c.distM[c.worst])
        drawLine(zc, Offset(wx, Y(c.ground[c.worst])), Offset(wx, Y(c.fresnelLow[c.worst])), 2.4f)
        val m = r.minMarginM
        studyText(tm, if (m >= 0) "CLEAR +${fmt(m, 1)} m" else "BLOCKED · ${fmt(-m, 1)} m short", wx, b + 14, 10f, StudyInk.ink, 0, bold = true, bg = zc)
    }
    // the same metres per pixel would flatten the hills: say how much they are stretched
    val ex = (c.totalM / (rgt - l)) / (span / (b - t))
    studyText(tm, "${fmt(c.totalM / 1000, 2)} km · heights ×${fmt(ex, 0)}", l, 11f, 9f, muted)
}

// ---------------------------------------------------------------- Signal trail (History replay)

/**
 * Under the replay slider: direct SNR through the day, gaps with no GPS hatched, and the moment shown. Tap or drag to move the
 * replay. Nothing is drawn where nothing was heard.
 */
@Composable
fun TrailStrip(r: Trail.Result, atMs: Long, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val tm = rememberTextMeasurer()
    val span = max(1L, r.toMs - r.fromMs)
    val now = Trail.at(r, atMs)
    val gap = Trail.inGap(r, atMs)
    val read = when {
        now != null -> "SNR ${signed(now.snr)} dB, direct" + if (gap) " · no GPS here" else ""
        gap -> "No GPS position here"
        else -> "No direct packet in the last 2 minutes"
    }
    Column(modifier.fillMaxWidth().background(StudyInk.ink).testTag("studyTrail")) {
        Canvas(Modifier.fillMaxWidth().height(46.dp).semantics { contentDescription = "Signal trail: $read" }
            .pointerInput(r) { detectTapGestures { o -> onSeek(r.fromMs + (o.x / size.width * span).toLong().coerceIn(0, span)) } }
            .pointerInput(r) { detectDragGestures { ch, _ -> onSeek(r.fromMs + (ch.position.x / size.width * span).toLong().coerceIn(0, span)) } }) {
            val W = size.width; val H = size.height
            val mid = H * 0.62f
            fun x(ms: Long) = (ms - r.fromMs).toFloat() / span * W
            for (g in r.gaps) {
                val a = x(g.fromMs); val b = x(g.toMs)
                drawRect(muted.copy(alpha = 0.14f), Offset(a, 0f), Size(max(1f, b - a), H))
                var hx = a; while (hx < b) { drawLine(muted.copy(alpha = 0.25f), Offset(hx, H), Offset(min(b, hx + 8), H - 8)); hx += 6 }
            }
            drawLine(grid, Offset(0f, mid), Offset(W, mid))
            for (s in r.samples) {
                val sx = x(s.ms); val past = s.ms <= atMs
                val h = (s.snr.coerceIn(-20.0, 15.0) * 1.4).toFloat()
                drawLine(if (past) snrColor(s.snr) else muted.copy(alpha = 0.5f), Offset(sx, mid), Offset(sx, mid - h), 2f)
            }
            val cx = x(atMs)
            drawLine(cream, Offset(cx, 0f), Offset(cx, H), 1.6f); drawCircle(cream, 3f, Offset(cx, 3f))
            studyText(tm, read, 6f, 9f, 10f, if (now != null) snrColor(now.snr) else muted, bg = StudyInk.ink.copy(alpha = 0.7f))
        }
    }
}

// ---------------------------------------------------------------- Winter sun (Solar planner)

@Composable
fun WinterSunStudy(r: WinterDay.Result, still: Boolean, modifier: Modifier = Modifier) {
    StudyFrame("Solar planner", "Winter sun", still, listOf(
        StudyStat("Daylight", fmt(r.dayLengthH, 1), "h"),
        StudyStat("Harvest", fmt(r.harvestWh, 1), "Wh", amber),
        StudyStat("Use", fmt(r.loadWh, 1), "Wh"),
        StudyStat("Lowest", fmt(r.lowestPct, 0), "%", if (r.lowestPct < 20) red else lime),
    ), "studyWinterSun", "Winter sun: the darkest day hour by hour; battery lowest ${fmt(r.lowestPct, 0)} %", modifier, height = 220.dp,
        note = buildString {
            append("The darkest month's sun hours you entered, spread over the ${fmt(r.dayLengthH, 1)} h day of ${if (r.southern) "June 21" else "December 21"} at ")
            append(if (r.latitudeAssumed) "an assumed ${fmt(r.latitudeDeg, 0)}° latitude (no GPS fix)" else "your latitude (${fmt(r.latitudeDeg, 0)}°)")
            append(". Daylight is not sun hours: the day's energy comes from your sun hours, the day length only shapes it. ")
            if (r.capped) append("More sun hours than this short day can give at the panel's rating, so the peak is capped. ")
            append(if (r.keepsUp) "This is the day that repeats once the battery settles." else "Harvest is short of use: shown from a full battery; it drops each day like this.")
        }) { u, tm -> drawWinter(r, u, tm) }
}

private fun DrawScope.drawWinter(r: WinterDay.Result, u: Float, tm: TextMeasurer) {
    val W = size.width; val H = size.height
    val hour = u * 24.0
    val day = r.sunrise < hour && hour < r.sunset
    val skyTop = H * 0.62f
    val sunF = if (r.dayLengthH > 0) ((hour - r.sunrise) / r.dayLengthH).toFloat() else -1f
    val light = if (day) sin(PI * sunF).toFloat() else 0f
    drawRect(Color(0xFF071324).copy(alpha = 1f), Offset.Zero, Size(W, skyTop))
    drawRect(Color(0xFF28607B).copy(alpha = 0.8f * light), Offset.Zero, Size(W, skyTop))
    // the sun's arc between sunrise and sunset
    // on the same 24-hour scale as the chart below, so the sun sits right above the moment marked there
    fun cx(h: Double) = (W * 0.04f + (W * 0.92f) * (h / 24.0)).toFloat()
    val ax0 = cx(r.sunrise); val ax1 = cx(r.sunset); val ah = skyTop * 0.72f
    val arc = Path().apply { for (i in 0..60) { val f = i / 60f; val p = Offset(ax0 + (ax1 - ax0) * f, skyTop - 6 - ah * sin(PI * f).toFloat()); if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
    drawPath(arc, cream.copy(alpha = 0.5f), style = Stroke(1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f))))
    if (day) {
        val sp = Offset(ax0 + (ax1 - ax0) * sunF, skyTop - 6 - ah * sin(PI * sunF).toFloat())
        drawCircle(amber.copy(alpha = 0.25f), 26f, sp); drawCircle(Color(0xFFFFF2C9), 10f, sp)
    }
    studyText(tm, "sunrise ${clock(r.sunrise)}", ax0 - 6, skyTop - 10, 9f, muted, 1)
    studyText(tm, "sunset ${clock(r.sunset)}", ax1 + 6, skyTop - 10, 9f, muted)
    // the day below: panel output (amber) and battery (green) over 24 hours, with the moment shown
    val cTop = skyTop + 8; val cBot = H - 14
    val pk = max(r.peakW, r.points.maxOf { it.loadW }).coerceAtLeast(1e-6)
    val pv = Path(); val bat = Path()
    r.points.forEachIndexed { i, p ->
        val py = (cBot - (cBot - cTop) * p.panelW / pk).toFloat()
        val by = (cBot - (cBot - cTop) * (if (r.usableWh > 0) p.batteryWh / r.usableWh else 0.0)).toFloat()
        if (i == 0) { pv.moveTo(cx(p.hour), py); bat.moveTo(cx(p.hour), by) } else { pv.lineTo(cx(p.hour), py); bat.lineTo(cx(p.hour), by) }
    }
    drawLine(grid, Offset(cx(0.0), cBot), Offset(cx(24.0), cBot))
    val ly = (cBot - (cBot - cTop) * r.points.first().loadW / pk).toFloat()
    drawLine(muted, Offset(cx(0.0), ly), Offset(cx(24.0), ly), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 4f)))
    drawPath(pv, amber, style = Stroke(1.8f)); drawPath(bat, lime, style = Stroke(1.8f))
    drawLine(cream, Offset(cx(hour), cTop - 4), Offset(cx(hour), cBot), 1.2f)
    val p = r.points[(u * (r.points.size - 1)).roundToInt().coerceIn(0, r.points.lastIndex)]
    val pct = if (r.usableWh > 0) p.batteryWh / r.usableWh * 100 else 0.0
    studyText(tm, clock(hour), 8f, 12f, 14f, amber, bold = true)
    studyText(tm, "panel ${fmt(p.panelW, 2)} W · use ${fmt(p.loadW, 2)} W · battery ${fmt(pct, 0)} %", W - 8, 12f, 10f, cream, 1)
}

// ---------------------------------------------------------------- Skyline (saved sites)

/**
 * A compass tape with the true bearing of each saved site. With a compass the tape follows the phone; without one, Play turns
 * to each site in turn and the slider turns the tape by hand.
 */
@Composable
fun SkylineStudy(targets: List<Skyline.Target>, heading: Float?, fixAgeS: Long?, still: Boolean, modifier: Modifier = Modifier) {
    val order = remember(targets) { targets.sortedBy { it.bearingDeg } }
    fun headingAt(u: Float): Double {
        if (heading != null) return heading.toDouble()
        if (order.isEmpty()) return u * 360.0
        val f = u * order.size; val i = floor(f).toInt() % order.size; val part = f - floor(f)
        val a = order[i].bearingDeg; val b = order[(i + 1) % order.size].bearingDeg
        val move = smooth(((part - 0.55f) / 0.45f))
        return (a + Skyline.turn(a, b) * move + 360) % 360
    }
    val h0 = headingAt(0f)
    val near0 = Skyline.nearest(h0, targets)
    StudyFrame("Saved sites", "Skyline", still && heading == null, listOfNotNull(
        StudyStat("Heading", if (heading != null) "${heading.roundToInt().toString().padStart(3, '0')}°" else "no compass", if (heading != null) "T" else ""),
        near0?.let { StudyStat("Sites", targets.size.toString()) },
        fixAgeS?.let { StudyStat("Your fix", if (it < 90) "${it} s" else "${it / 60} min", "old", if (it > 300) amber else cream) },
    ), "studySkyline", "Skyline: bearings to ${targets.size} saved sites from your position", modifier, height = 150.dp,
        loopMs = max(8_000L, order.size * 2_500L), scrub = heading == null,
        note = "True bearings from your GPS position to the sites you saved." + (if (heading == null)
            " This device has no compass, so Play turns to each site in turn; the slider turns by hand." else " The tape follows the phone's compass.")) { u, tm -> drawSkyline(targets, headingAt(u), tm) }
}

private fun DrawScope.drawSkyline(targets: List<Skyline.Target>, heading: Double, tm: TextMeasurer) {
    val W = size.width; val H = size.height
    val ppd = W / 120f   // 120° across the tape
    val cx = W / 2
    drawRect(Color(0xFF235372).copy(alpha = 0.5f), Offset.Zero, Size(W, H * 0.62f))
    drawLine(cream.copy(alpha = 0.6f), Offset(0f, H * 0.62f), Offset(W, H * 0.62f), 1.2f)
    val start = floor(heading - 60).toInt()
    for (d in start..start + 121) {
        val x = cx + ((d - heading) * ppd).toFloat()
        val dd = ((d % 360) + 360) % 360
        if (dd % 5 != 0) continue
        drawLine(cream, Offset(x, 4f), Offset(x, if (dd % 15 == 0) 18f else 11f), 1.2f)
        if (dd % 15 == 0) studyText(tm, when (dd) { 0 -> "N"; 90 -> "E"; 180 -> "S"; 270 -> "W"; else -> dd.toString().padStart(3, '0') }, x, 28f, 9f, cream, 0)
    }
    drawPath(Path().apply { moveTo(cx - 7, 0f); lineTo(cx + 7, 0f); lineTo(cx, 9f); close() }, lime)
    val near = Skyline.nearest(heading, targets)
    targets.forEachIndexed { i, t ->
        val d = Skyline.turn(heading, t.bearingDeg)
        if (abs(d) > 62) return@forEachIndexed
        val x = cx + (d * ppd).toFloat()
        val isNear = t === near && abs(d) < 4
        val c = if (isNear) lime else cream
        val y = H * 0.62f
        drawLine(c.copy(alpha = 0.7f), Offset(x, 40f + (i % 2) * 18f), Offset(x, y), 1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 3f)))
        drawCircle(c, 5f, Offset(x, y))
        studyText(tm, "${t.name} · ${fmt(t.distanceM / 1000, 1)} km · ${t.bearingDeg.roundToInt()}°", x, 44f + (i % 2) * 18f, 9f,
            if (isNear) StudyInk.ink else cream, 0, bold = isNear, bg = if (isNear) lime else StudyInk.ink.copy(alpha = 0.8f))
    }
    near?.let {
        val d = Skyline.turn(heading, it.bearingDeg)
        studyText(tm, "${heading.roundToInt().toString().padStart(3, '0')}°  ·  ${it.name}: ${Skyline.turnText(d)}", cx, H - 12, 11f,
            if (abs(d) < 4) lime else amber, 0, bold = true)
    } ?: studyText(tm, "No saved sites", cx, H - 12, 11f, muted, 0)
}
