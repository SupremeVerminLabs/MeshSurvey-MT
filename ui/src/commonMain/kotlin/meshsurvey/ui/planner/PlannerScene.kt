package meshsurvey.ui.planner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.plan.RoutePoint
import meshsurvey.core.planner.AreaGrid
import meshsurvey.core.planner.Contours
import meshsurvey.core.planner.Footprint
import meshsurvey.core.view3d.Ground
import meshsurvey.core.view3d.Orbit
import meshsurvey.core.view3d.P2
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * The 3D stage: terrain with the predicted coverage draped over it (surface), stacked translucent layers for higher listeners
 * (volume) or a coloured mesh with threshold lines (wireframe), the route, the virtual radio, known nodes and locked links.
 * Drag turns the view, pinch zooms, a tap locks or unlocks a node, or adds a route point while drawing.
 */
@Composable
internal fun PlannerScene(st: PlannerState, modifier: Modifier = Modifier) {
    val tm = rememberTextMeasurer()
    val cur = rememberUpdatedState(st.orbit)
    // Projected node markers and grid vertices from the last draw, for taps.
    val hits = remember { mutableStateOf<List<Pair<String, Offset>>>(emptyList()) }
    val verts = remember { mutableStateOf<List<Triple<Int, Int, Offset>>>(emptyList()) }
    Canvas(modifier.testTag("planner.scene")
        .pointerInput(Unit) { detectTransformGestures { _, pan, zoom, _ -> st.orbit = cur.value.turned(pan.x, -pan.y).zoomed(zoom) } }
        .pointerInput(Unit) {
            detectTapGestures { p ->
                val g = st.grid ?: return@detectTapGestures
                if (st.drawing) {
                    val v = verts.value.minByOrNull { (_, _, o) -> hypot(o.x - p.x, o.y - p.y) } ?: return@detectTapGestures
                    st.points = st.points + RoutePoint(g.frame.lat(g.yOf(v.second)), g.frame.lon(g.xOf(v.first)))
                    return@detectTapGestures
                }
                val hit = hits.value.minByOrNull { (_, o) -> hypot(o.x - p.x, o.y - p.y) }?.takeIf { (_, o) -> hypot(o.x - p.x, o.y - p.y) < 30.dp.toPx() }
                hit?.let { (id, _) -> st.nodes.firstOrNull { it.target.id == id }?.let { st.toggleLock(it.target) } }
            }
        }) {
        val g = st.grid ?: return@Canvas
        val o = st.orbit
        val w = size.width; val h = size.height
        val hg = g.heightGrid()
        val zMid = (g.min + g.max) / 2
        val span = (g.max - g.min).coerceAtLeast(30.0)
        val fp = st.footprint
        val scale = st.scale
        fun proj(x: Double, y: Double, z: Double): P2? = o.project(x, y, z, g.halfM, zMid, w, h)
        fun projLL(lat: Double, lon: Double, lift: Double = 0.0): P2? {
            val x = g.frame.x(lon); val y = g.frame.y(lat)
            if (abs(x) > g.halfM || abs(y) > g.halfM) return null
            return proj(x, y, g.at(x, y) + lift)
        }
        // Ground, tinted by the prediction in surface and volume views.
        val tinted = st.view != PlannerView.WIREFRAME && fp != null
        val mesh = Ground.mesh(hg, o, w, h, tint = { i, j -> if (tinted) cellColour(fp!!, scale, i, j) else if (st.view == PlannerView.WIREFRAME) 0x0B1620 else null })
        val path = Path()
        for (q in 0 until mesh.size) {
            val p = mesh.positions; val k = q * 8
            path.reset(); path.moveTo(p[k], p[k + 1]); path.lineTo(p[k + 2], p[k + 3]); path.lineTo(p[k + 4], p[k + 5]); path.lineTo(p[k + 6], p[k + 7]); path.close()
            val c = rgb(mesh.colors[q])
            drawPath(path, c); drawPath(path, c, style = Stroke(0.8f))
        }
        val lift = span * 0.012
        if (st.view == PlannerView.WIREFRAME && fp != null) drawWire(g, fp, scale, ::proj, lift)
        if (st.view == PlannerView.VOLUME) st.volume.forEachIndexed { k, layer -> drawLayer(g, layer, scale, ::proj, span * 0.08 * (k + 1) + layer.listenerM, 0.24f) }
        // Signal threshold outline (0 dB) in every view: where a link stops being likely.
        if (fp != null) drawContour(g, fp, 0f, ::proj, lift * 1.5, Color.White.copy(alpha = .85f), 2f)
        // Route.
        val pts = (if (st.drawing) st.points else st.route?.let { r -> List(r.size) { RoutePoint(r.lat[it], r.lon[it]) } } ?: emptyList())
            .mapNotNull { projLL(it.lat, it.lon, lift * 2)?.let { p -> Offset(p.x, p.y) } }
        if (pts.size > 1) {
            val rp = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
            drawPath(rp, Color.Black.copy(alpha = .6f), style = Stroke(6.dp.toPx()))
            drawPath(rp, Color.White, style = Stroke(2.5.dp.toPx(), pathEffect = if (st.drawing) PathEffect.dashPathEffect(floatArrayOf(10f, 7f)) else null))
        }
        if (st.drawing) pts.forEach { drawCircle(PInk.sel, 4.dp.toPx(), it) }
        // Grid vertices for taps while drawing (every other one is plenty).
        if (st.drawing) verts.value = buildList { for (j in 0 until g.n step 2) for (i in 0 until g.n step 2) proj(g.xOf(i), g.yOf(j), g[i, j])?.let { add(Triple(i, j, Offset(it.x, it.y))) } }
        // Known nodes: reachable ones green, others grey; locked ones get a label.
        val nodeHits = ArrayList<Pair<String, Offset>>()
        val exag = o.exaggeration
        for (n in st.nodes) {
            val p = projLL(n.target.lat, n.target.lon, n.target.heightM * exag) ?: continue
            val locked = st.locked.any { it.id == n.target.id }
            val reach = st.reach[n.target.id]
            val c = when (reach) { true -> Color(0xFF3DFF6E); false -> Color(0xFFF0453A); null -> PInk.dim }
            val op = Offset(p.x, p.y)
            nodeHits += n.target.id to op
            drawCircle(Color(0xFF0B1620), if (locked) 8.dp.toPx() else 6.dp.toPx(), op)
            drawCircle(c, if (locked) 6.dp.toPx() else 4.dp.toPx(), op)
            if (locked) label(tm, n.target.name.uppercase().take(18), op + Offset(0f, -14.dp.toPx()), PInk.sel)
        }
        hits.value = nodeHits
        // The virtual radio and its links.
        val pos = st.position()
        if (pos != null) {
            val ground = projLL(pos.lat, pos.lon, 0.0)
            val top = projLL(pos.lat, pos.lon, max(st.radio.antennaM * exag, span * 0.05))
            if (ground != null && top != null) {
                for (l in st.links) {
                    val t = projLL(l.target.lat, l.target.lon, l.target.heightM * exag) ?: continue
                    val col = linkColour(l.state)
                    drawLine(Color.Black.copy(alpha = .5f), Offset(top.x, top.y), Offset(t.x, t.y), 6f)
                    drawLine(col, Offset(top.x, top.y), Offset(t.x, t.y), 3f)
                }
                drawLine(Color.White, Offset(ground.x, ground.y), Offset(top.x, top.y), 3f)
                drawCircle(Color(0xFF0B1620), 9.dp.toPx(), Offset(top.x, top.y))
                drawCircle(PInk.sel, 7.dp.toPx(), Offset(top.x, top.y))
                label(tm, "RADIO  ${fmtM(st.radio.antennaM)}", Offset(top.x, top.y - 12.dp.toPx()), Color.White)
            }
        }
        // North arrow.
        val c0 = o.project(0.0, 0.0, zMid, g.halfM, zMid, w, h); val c1 = o.project(0.0, g.halfM * .2, zMid, g.halfM, zMid, w, h)
        if (c0 != null && c1 != null) {
            val dx = c1.x - c0.x; val dy = c1.y - c0.y; val len = hypot(dx, dy).coerceAtLeast(1f)
            val a = Offset(w - 34.dp.toPx(), 76.dp.toPx()); val tip = a + Offset(dx / len, dy / len) * 16.dp.toPx()
            drawLine(PInk.text, a, tip, 2.5f); drawCircle(PInk.text, 3f, tip)
            drawText(tm, "N", a + Offset(-20.dp.toPx(), -8.dp.toPx()), TextStyle(color = PInk.text, fontSize = 14.sp))
        }
    }
}

/** Colour of the quad whose south-west corner is (i, j): the worst of its four corners, so shadows never look better than they are. */
private fun cellColour(fp: Footprint, scale: meshsurvey.core.planner.BandScale, i: Int, j: Int): Int {
    val n = fp.n
    var v = fp[i, j]
    for ((a, b) in arrayOf(i + 1 to j, i to j + 1, i + 1 to j + 1)) if (a < n && b < n) {
        val x = fp[a, b]
        if (x.isNaN() || v.isNaN()) { v = Float.NaN; break }
        if (x < v) v = x
    }
    return scale.of(v.toDouble())
}

/** A volume layer: covered cells (0 dB or better) as translucent quads lifted [liftM] above the ground, back to front. */
private fun DrawScope.drawLayer(g: AreaGrid, fp: Footprint, scale: meshsurvey.core.planner.BandScale, proj: (Double, Double, Double) -> P2?, liftM: Double, alpha: Float) {
    val s = 2
    class Q(val p: Array<Offset>, val d: Float, val c: Int)
    val qs = ArrayList<Q>()
    for (j in 0 until g.n - s step s) for (i in 0 until g.n - s step s) {
        val m = fp[i, j]
        if (m.isNaN() || m < 0f) continue
        val a = proj(g.xOf(i), g.yOf(j), g[i, j] + liftM) ?: continue
        val b = proj(g.xOf(i + s), g.yOf(j), g[i + s, j] + liftM) ?: continue
        val c = proj(g.xOf(i + s), g.yOf(j + s), g[i + s, j + s] + liftM) ?: continue
        val d = proj(g.xOf(i), g.yOf(j + s), g[i, j + s] + liftM) ?: continue
        qs += Q(arrayOf(Offset(a.x, a.y), Offset(b.x, b.y), Offset(c.x, c.y), Offset(d.x, d.y)), (a.depth + c.depth) / 2, scale.of(m.toDouble()))
    }
    qs.sortByDescending { it.d }
    val path = Path()
    for (q in qs) {
        path.reset(); path.moveTo(q.p[0].x, q.p[0].y); for (k in 1..3) path.lineTo(q.p[k].x, q.p[k].y); path.close()
        drawPath(path, rgb(q.c, alpha))
    }
}

/** Wireframe: every other grid line, each segment coloured by the margin there, plus a 10 dB threshold line. */
private fun DrawScope.drawWire(g: AreaGrid, fp: Footprint, scale: meshsurvey.core.planner.BandScale, proj: (Double, Double, Double) -> P2?, lift: Double) {
    val n = g.n
    fun pt(i: Int, j: Int) = proj(g.xOf(i), g.yOf(j), g[i, j] + lift)
    for (j in 0 until n step 2) for (i in 0 until n - 1) {
        val a = pt(i, j) ?: continue; val b = pt(i + 1, j) ?: continue
        drawLine(rgb(scale.of(fp[i, j].toDouble()), .9f), Offset(a.x, a.y), Offset(b.x, b.y), 1.4f)
    }
    for (i in 0 until n step 2) for (j in 0 until n - 1) {
        val a = pt(i, j) ?: continue; val b = pt(i, j + 1) ?: continue
        drawLine(rgb(scale.of(fp[i, j].toDouble()), .9f), Offset(a.x, a.y), Offset(b.x, b.y), 1.4f)
    }
    drawContour(g, fp, 10f, proj, lift * 1.5, Color(0xFFFFE04A), 2f)
}

/** A margin threshold as a line draped over the terrain. */
private fun DrawScope.drawContour(g: AreaGrid, fp: Footprint, level: Float, proj: (Double, Double, Double) -> P2?, lift: Double, colour: Color, width: Float) {
    val seg = Contours.segments(fp.margin, fp.n, level)
    var k = 0
    while (k + 3 < seg.size) {
        val x1 = -g.halfM + seg[k] * g.step; val y1 = -g.halfM + seg[k + 1] * g.step
        val x2 = -g.halfM + seg[k + 2] * g.step; val y2 = -g.halfM + seg[k + 3] * g.step
        val a = proj(x1, y1, g.at(x1, y1) + lift); val b = proj(x2, y2, g.at(x2, y2) + lift)
        if (a != null && b != null) drawLine(colour, Offset(a.x, a.y), Offset(b.x, b.y), width)
        k += 4
    }
}

internal fun DrawScope.label(tm: TextMeasurer, text: String, bottomCentre: Offset, color: Color) {
    val l = tm.measure(text, TextStyle(color = PInk.text, fontSize = 12.sp, letterSpacing = 1.sp))
    val pad = 6.dp.toPx()
    val tl = Offset(bottomCentre.x - l.size.width / 2f - pad, bottomCentre.y - l.size.height - pad * 1.6f)
    val sz = Size(l.size.width + pad * 2, l.size.height + pad * 1.6f)
    drawRoundRect(Color(0xF00B1620), tl, sz, CornerRadius(6.dp.toPx()))
    drawRoundRect(color, tl, sz, CornerRadius(6.dp.toPx()), style = Stroke(1.5f))
    drawText(l, topLeft = tl + Offset(pad, pad * .8f))
}
