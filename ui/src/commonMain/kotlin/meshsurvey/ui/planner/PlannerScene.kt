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
import meshsurvey.core.planner.PlannerMesh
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
    val ridgeHits = remember { mutableStateOf<List<Pair<Int, Offset>>>(emptyList()) }
    Canvas(modifier.testTag("planner.scene")
        .pointerInput(Unit) { detectTransformGestures { _, pan, zoom, _ -> st.orbit = cur.value.turned(pan.x, -pan.y).zoomed(zoom) } }
        .pointerInput(Unit) {
            detectTapGestures { p ->
                val g = st.grid ?: return@detectTapGestures
                if (st.drawing) {
                    val v = verts.value.minByOrNull { (_, _, o) -> hypot(o.x - p.x, o.y - p.y) } ?: return@detectTapGestures
                    val pt = RoutePoint(g.frame.lat(g.yOf(v.second)), g.frame.lon(g.xOf(v.first)))
                    if (st.drawFor == DrawFor.ROUTE) st.points = st.points + pt else st.ridgePts = st.ridgePts + pt
                    return@detectTapGestures
                }
                // a tap near a ranked ridge spot selects it
                st.ridge?.let { list ->
                    val k = ridgeHits.value.minByOrNull { (_, o) -> hypot(o.x - p.x, o.y - p.y) }?.takeIf { (_, o) -> hypot(o.x - p.x, o.y - p.y) < 24.dp.toPx() }?.first
                    if (k != null && k < list.size) { st.ridgeIndex = k; return@detectTapGestures }
                }
                val hit = hits.value.minByOrNull { (_, o) -> hypot(o.x - p.x, o.y - p.y) }?.takeIf { (_, o) -> hypot(o.x - p.x, o.y - p.y) < 30.dp.toPx() }
                hit?.let { (id, _) -> st.nodes.firstOrNull { it.target.id == id }?.let { st.toggleLock(it.target) } }
            }
        }) {
        val out = paintPlanner(st, tm)
        hits.value = out.nodes; ridgeHits.value = out.ridge; verts.value = out.verts
    }
}

/**
 * The first Fresnel zone of a link as rings around the direct path, from the radio to the target, with the earth's curvature taken
 * off the path (the scene's ground is flat), and red marks on the ground where terrain or clutter comes within 60 % of the zone.
 */
private fun DrawScope.drawFresnel(g: AreaGrid, l: meshsurvey.core.planner.PlannerLink, lat: Double, lon: Double, proj: (Double, Double, Double) -> P2?) {
    val e = l.envelope ?: return
    val x0 = g.frame.x(lon); val y0 = g.frame.y(lat)
    val x1 = g.frame.x(l.target.lon); val y1 = g.frame.y(l.target.lat)
    val dx = x1 - x0; val dy = y1 - y0
    val len = kotlin.math.hypot(dx, dy).coerceAtLeast(1.0)
    val ux = -dy / len; val uy = dx / len          // horizontal, across the path
    val m = e.distM.size
    if (m < 3) return
    val col = Color(0xFF72BDFF)
    val upper = ArrayList<Offset>(); val lower = ArrayList<Offset>()
    for (k in 0 until m) {
        val f = e.distM[k] / e.totalM
        val bulge = meshsurvey.core.plan.Clearance.earthBulge(e.distM[k], e.totalM - e.distM[k])
        val zc = e.rayM[k] - bulge
        val x = x0 + dx * f; val y = y0 + dy * f
        proj(x, y, zc + e.radiusM[k])?.let { upper += Offset(it.x, it.y) }
        proj(x, y, zc - e.radiusM[k])?.let { lower += Offset(it.x, it.y) }
        val intrudes = k in 1 until m - 1 && e.clutterM[k] > e.targetLowM[k]
        if (intrudes) proj(x, y, g.at(x, y))?.let { drawCircle(Color(0xFFF0453A), 3f, Offset(it.x, it.y)) }
    }
    fun line(pts: List<Offset>) { for (k in 1 until pts.size) drawLine(col.copy(alpha = .75f), pts[k - 1], pts[k], 1.6f) }
    line(upper); line(lower)
    // rings at a few places along the path
    val rings = 9
    for (r in 1 until rings) {
        val k = (m - 1) * r / rings
        val f = e.distM[k] / e.totalM
        val bulge = meshsurvey.core.plan.Clearance.earthBulge(e.distM[k], e.totalM - e.distM[k])
        val zc = e.rayM[k] - bulge
        val x = x0 + dx * f; val y = y0 + dy * f
        val rad = e.radiusM[k]
        val path = Path(); var first = true
        for (s in 0..16) {
            val a = 2 * kotlin.math.PI * s / 16
            val p = proj(x + ux * rad * kotlin.math.cos(a), y + uy * rad * kotlin.math.cos(a), zc + rad * kotlin.math.sin(a)) ?: continue
            if (first) { path.moveTo(p.x, p.y); first = false } else path.lineTo(p.x, p.y)
        }
        path.close()
        drawPath(path, col.copy(alpha = .10f)); drawPath(path, col.copy(alpha = .45f), style = Stroke(1.2f))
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
private fun DrawScope.drawContour(g: AreaGrid, fp: Footprint, level: Float, proj: (Double, Double, Double) -> P2?, lift: Double, colour: Color, width: Float) =
    drawSegments(g, Contours.segments(fp.margin, fp.n, level), proj, lift, colour, width)

private fun DrawScope.drawSegments(g: AreaGrid, seg: FloatArray, proj: (Double, Double, Double) -> P2?, lift: Double, colour: Color, width: Float) {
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


/** Where things were drawn, for taps: nodes by id, ranked ridge spots by rank, grid vertices while drawing. */
internal class PaintHits(val nodes: List<Pair<String, Offset>>, val ridge: List<Pair<Int, Offset>>, val verts: List<Triple<Int, Int, Offset>>)

/** Paints the planner scene into any draw scope: the screen, or an off-screen picture for a clip. */
internal fun DrawScope.paintPlanner(st: PlannerState, tm: TextMeasurer): PaintHits {
    val g = st.grid ?: return PaintHits(emptyList(), emptyList(), emptyList())
    val o = st.orbit
    val w = size.width; val h = size.height
    val zMid = (g.min + g.max) / 2
    val here = st.position()
    // The camera aims at the radio when following it, otherwise at the middle of the square.
    val cx = if (st.follow && here != null) g.frame.x(here.lon) else 0.0
    val cy = if (st.follow && here != null) g.frame.y(here.lat) else 0.0
    val span = (g.max - g.min).coerceAtLeast(30.0)
    val fp = st.footprint
    val scale = st.scale
    fun proj(x: Double, y: Double, z: Double): P2? = PlannerMesh.project(o, g, cx, cy, w, h, x, y, z)
    fun projLL(lat: Double, lon: Double, lift: Double = 0.0): P2? {
        val x = g.frame.x(lon); val y = g.frame.y(lat)
        if (abs(x) > g.halfM || abs(y) > g.halfM) return null
        return proj(x, y, g.at(x, y) + lift)
    }
    // Ground, tinted by the prediction in surface and volume views.
    val fpShown = if (st.ridgeCoverage && st.ridgeFootprint != null) st.ridgeFootprint else fp
    val tinted = st.view != PlannerView.WIREFRAME && fpShown != null
    val layer = st.layers?.takeIf { st.layerKind != null && it.n == g.n }
    val kind = st.layerKind
    val net = st.network?.takeIf { st.showNetwork && it.n == g.n }
    val mesh = PlannerMesh.build(g, o, w, h, cx, cy, if (tinted) 0.6 else 0.75) { i, j ->
        when {
            net != null -> net.coverCount[j * g.n + i].let { c -> when { c <= 0 -> 0x26313A; c == 1 -> scale.of(meshsurvey.core.planner.Band.FAVOURABLE); c == 2 -> 0x72BDFF; else -> 0xB98CFF } }
            layer != null && kind != null -> layer.colour(kind, i, j, scale) ?: 0x26313A
            tinted -> cellColour(fpShown!!, scale, i, j)
            st.view == PlannerView.WIREFRAME -> 0x0B1620
            else -> null
        }
    }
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
    // Trails: 0 dB outlines of earlier positions, fading with age (spec 8).
    st.trails.forEachIndexed { k, (seg, _) ->
        val a = 0.12f + 0.4f * (k + 1) / st.trails.size
        drawSegments(g, seg, ::proj, lift * 1.2, Color(0xFFB9F2EC).copy(alpha = a), 1.4f)
    }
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
    // The route coloured by its connectivity forecast (spec 4), and the best places to stop.
    val fc = st.forecast
    if (!st.drawing && fc != null) {
        val sp = fc.stations.map { s -> projLL(s.lat, s.lon, lift * 2.5)?.let { Offset(it.x, it.y) } }
        for (k in 1 until sp.size) {
            val a = sp[k - 1] ?: continue; val b = sp[k] ?: continue
            drawLine(rgb(scale.of(fc.stations[k].bestDb)), a, b, 4.dp.toPx())
        }
        for (s in fc.stops) projLL(s.lat, s.lon, lift * 2.5)?.let { p ->
            val c = Offset(p.x, p.y)
            drawLine(Color.White, c, c + Offset(0f, -22.dp.toPx()), 2f)
            drawRect(PInk.sel, c + Offset(0f, -22.dp.toPx()), Size(12.dp.toPx(), 8.dp.toPx()))
        }
    }
    if (st.drawing && st.drawFor == DrawFor.ROUTE) pts.forEach { drawCircle(PInk.sel, 4.dp.toPx(), it) }
    // Ridgeline or area being optimised, and the ranked spots as a heat scale (spec 7).
    val rp = st.ridgePts.mapNotNull { projLL(it.lat, it.lon, lift * 2)?.let { p -> Offset(p.x, p.y) } }
    if (rp.size > 1) {
        val path2 = Path().apply { moveTo(rp[0].x, rp[0].y); rp.drop(1).forEach { lineTo(it.x, it.y) }; if (st.ridgeArea) close() }
        drawPath(path2, Color(0xFFFFBC70), style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))))
    }
    if (st.drawing && st.drawFor == DrawFor.RIDGE) rp.forEach { drawCircle(Color(0xFFFFBC70), 4.dp.toPx(), it) }
    val ranked = st.ridge
    val rh = ArrayList<Pair<Int, Offset>>()
    if (ranked != null && ranked.isNotEmpty()) {
        val top = ranked.first().score; val low = ranked.last().score
        ranked.indices.reversed().forEach { k ->
            val c = ranked[k]
            val pp = projLL(c.lat, c.lon, lift * 3) ?: return@forEach
            val o2 = Offset(pp.x, pp.y)
            rh += k to o2
            val t = if (top - low < 1e-9) 1.0 else (c.score - low) / (top - low)
            val col = meshsurvey.core.view3d.Shade.mix(0x414487, 0xFDE725, t)
            drawCircle(Color(0xFF0B1620), 6.dp.toPx(), o2); drawCircle(rgb(col), 4.5.dp.toPx(), o2)
            if (k < 3) label(tm, "#${k + 1}", o2 + Offset(0f, -8.dp.toPx()), rgb(col))
            if (k == st.ridgeIndex) drawCircle(Color.White, 11.dp.toPx(), o2, style = Stroke(2.5f))
        }
    }
    // Grid vertices for taps while drawing (every other one is plenty).
    val vertsOut: List<Triple<Int, Int, Offset>> = if (!st.drawing) emptyList() else buildList { for (j in 0 until g.n step 2) for (i in 0 until g.n step 2) proj(g.xOf(i), g.yOf(j), g[i, j])?.let { add(Triple(i, j, Offset(it.x, it.y))) } }
    // Network plan nodes and their modelled links (platform spec 8): proposed amber, existing teal.
    val scn = st.scenario
    if (scn != null && st.showNetwork) {
        val at = scn.nodes.associate { it.id to projLL(it.lat, it.lon, it.profile.antennaM) }
        st.network?.links?.forEach { l -> val a = at[l.a]; val b = at[l.b]; if (a != null && b != null) drawLine(Color(0xFF72BDFF), Offset(a.x, a.y), Offset(b.x, b.y), 2f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))) }
        for (nd in scn.nodes) {
            val p = at[nd.id] ?: continue
            val c = if (nd.proposed) PInk.predicted else PInk.sel
            drawCircle(Color(0xFF0B1620), 8.dp.toPx(), Offset(p.x, p.y)); drawCircle(c.copy(alpha = if (nd.enabled) 1f else .4f), 6.dp.toPx(), Offset(p.x, p.y))
            label(tm, nd.name.uppercase().take(16), Offset(p.x, p.y - 12.dp.toPx()), c)
        }
    }
    // Measured versus predicted squares (spec 9): small tiles on the ground, kept apart from the prediction colours.
    val mv = st.mvp
    if (mv != null && st.mvpShow && !st.cinema) for (c in mv.cells) {
        if (c.kind == meshsurvey.core.planner.MeasuredVsPredicted.Kind.NEEDS_DATA && (c.i + c.j) % 2 == 1) continue
        val p = proj(g.xOf(c.i), g.yOf(c.j), g[c.i, c.j] + lift * 2) ?: continue
        val sz = if (c.kind == meshsurvey.core.planner.MeasuredVsPredicted.Kind.NEEDS_DATA) 3.dp.toPx() else 5.dp.toPx()
        drawRect(Color(0xFF0B1620), Offset(p.x - sz - 1, p.y - sz - 1), Size(2 * sz + 2, 2 * sz + 2))
        drawRect(rgb(c.kind.rgb), Offset(p.x - sz, p.y - sz), Size(2 * sz, 2 * sz))
    }
    // Known nodes: reachable ones green, others grey; locked ones get a label. Heights go in as metres: the projection
    // already applies the vertical exaggeration, so multiplying here too would float nodes above their Fresnel tubes.
    val nodeHits = ArrayList<Pair<String, Offset>>()
    for (n in st.nodes) {
        val p = projLL(n.target.lat, n.target.lon, n.target.heightM) ?: continue
        val locked = st.locked.any { it.id == n.target.id }
        val reach = st.reach[n.target.id]
        val c = when (reach) { true -> Color(0xFF3DFF6E); false -> Color(0xFFF0453A); null -> PInk.dim }
        val op = Offset(p.x, p.y)
        nodeHits += n.target.id to op
        drawCircle(Color(0xFF0B1620), if (locked) 8.dp.toPx() else 6.dp.toPx(), op)
        drawCircle(c, if (locked) 6.dp.toPx() else 4.dp.toPx(), op)
        if (locked) label(tm, n.target.name.uppercase().take(18), op + Offset(0f, -14.dp.toPx()), PInk.sel)
    }
    // Fresnel ellipsoid of the selected link and the terrain that intrudes into it (spec 3).
    val sel = st.selected()
    if (st.fresnel && sel != null && here != null) drawFresnel(g, sel, here.lat, here.lon, ::proj)
    sel?.obstruction?.let { ob ->
        if (sel.state != meshsurvey.core.planner.LinkState.FAVOURABLE) projLL(ob.lat, ob.lon, 0.0)?.let { p ->
            val c = Offset(p.x, p.y)
            drawCircle(Color(0xFFF0453A).copy(alpha = .3f), 16.dp.toPx(), c)
            drawCircle(Color(0xFFF0453A), 6.dp.toPx(), c)
            if (ob.deficitM > 0) label(tm, "${ob.deficitM.toInt()} M SHORT", c + Offset(0f, -12.dp.toPx()), Color(0xFFF0453A))
        }
    }
    // The virtual radio and its links.
    val pos = here
    if (pos != null) {
        val ground = projLL(pos.lat, pos.lon, 0.0)
        val top = projLL(pos.lat, pos.lon, max(st.radio.antennaM, span * 0.05))
        if (ground != null && top != null) {
            // In cinema, every node predicted reachable lights up a line to the radio (spec 10).
            if (st.cinema) for (n in st.nodes) if (st.reach[n.target.id] == true) {
                val t = projLL(n.target.lat, n.target.lon, n.target.heightM) ?: continue
                drawLine(Color(0xFF3DFF6E).copy(alpha = .25f), Offset(top.x, top.y), Offset(t.x, t.y), 7f)
                drawLine(Color(0xFF3DFF6E), Offset(top.x, top.y), Offset(t.x, t.y), 1.6f)
            }
            for (l in st.links) {
                val t = projLL(l.target.lat, l.target.lon, l.target.heightM) ?: continue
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
    return PaintHits(nodeHits, rh, vertsOut)
}