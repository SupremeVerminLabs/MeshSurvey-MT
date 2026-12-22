package meshsurvey.ui.planner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.plan.Clearance
import meshsurvey.core.planner.PlannerLink
import kotlin.math.roundToInt

/**
 * Terrain cutaway between the virtual radio and the selected node (spec 5): the ground with the earth's curvature, assumed trees
 * or buildings, the direct line, the first Fresnel zone and its 60 % edge, both antenna heights, and the controlling point. It
 * redraws as the slider moves, so hills rise into and drop out of the path. Predicted, from terrain only.
 */
@Composable
internal fun Cutaway(l: PlannerLink, modifier: Modifier = Modifier) {
    val e = l.envelope
    val tm = rememberTextMeasurer()
    Column(modifier.background(PInk.bg.copy(alpha = .9f), RoundedCornerShape(8.dp)).padding(10.dp).testTag("planner.cutaway")) {
        Row {
            Text("CUTAWAY  ${l.target.name.uppercase().take(20)}", color = PInk.predicted, fontSize = 11.sp, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
            Text(fmtKm(l.distanceM), color = PInk.dim, fontSize = 11.sp)
        }
        if (e == null) {
            Text("Part of this path has no terrain data, so it can't be drawn.", color = PInk.dim, fontSize = 12.sp)
            return@Column
        }
        Canvas(Modifier.fillMaxWidth().height(118.dp).padding(top = 4.dp)) {
            val w = size.width; val h = size.height
            val n = e.distM.size
            var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
            for (k in 0 until n) { lo = minOf(lo, e.groundM[k], e.rayM[k] - e.radiusM[k]); hi = maxOf(hi, e.clutterM[k], e.rayM[k] + e.radiusM[k]) }
            val pad = (hi - lo).coerceAtLeast(10.0) * 0.08
            lo -= pad; hi += pad
            fun X(d: Double) = (d / e.totalM * w).toFloat()
            fun Y(z: Double) = (h - (z - lo) / (hi - lo) * h).toFloat()
            // Fresnel zone band and its 60 % edge
            val band = Path().apply {
                moveTo(X(e.distM[0]), Y(e.rayM[0] + e.radiusM[0]))
                for (k in 1 until n) lineTo(X(e.distM[k]), Y(e.rayM[k] + e.radiusM[k]))
                for (k in n - 1 downTo 0) lineTo(X(e.distM[k]), Y(e.rayM[k] - e.radiusM[k]))
                close()
            }
            drawPath(band, Color(0xFF72BDFF).copy(alpha = .16f))
            for (k in 1 until n) drawLine(Color(0xFF72BDFF), Offset(X(e.distM[k - 1]), Y(e.targetLowM[k - 1])), Offset(X(e.distM[k]), Y(e.targetLowM[k])), 1.5f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)))
            // ground (with the earth's bulge), then clutter on top where assumed
            val ground = Path().apply {
                moveTo(0f, h); for (k in 0 until n) lineTo(X(e.distM[k]), Y(e.groundM[k])); lineTo(w, h); close()
            }
            drawPath(ground, Color(0xFF3C5A4A))
            if (e.setup.vegetationM > 0) for (k in 1 until n) drawLine(Color(0xFF6FA35A), Offset(X(e.distM[k - 1]), Y(e.clutterM[k - 1])), Offset(X(e.distM[k]), Y(e.clutterM[k])), 2f)
            // terrain inside 60 % of the zone in red
            for (k in 1 until n - 1) if (e.clutterM[k] > e.targetLowM[k]) drawCircle(Color(0xFFF0453A), 2.5f, Offset(X(e.distM[k]), Y(e.clutterM[k])))
            // direct line and masts
            drawLine(linkColour(l.state), Offset(0f, Y(e.rayM[0])), Offset(w, Y(e.rayM[n - 1])), 2.5f)
            drawLine(Color.White, Offset(1.5f, Y(e.groundM[0])), Offset(1.5f, Y(e.rayM[0])), 3f)
            drawLine(Color.White, Offset(w - 1.5f, Y(e.groundM[n - 1])), Offset(w - 1.5f, Y(e.rayM[n - 1])), 3f)
            if (e.worst > 0) drawCircle(Color.White, 4f, Offset(X(e.distM[e.worst]), Y(e.clutterM[e.worst])), style = Stroke(1.5f))
            val ts = TextStyle(color = PInk.text, fontSize = 10.sp)
            drawText(tm, "RADIO ${fmtM(e.setup.heightAM)}", Offset(4f, 2f), ts)
            val right = tm.measure("${fmtM(e.setup.heightBM)}", ts)
            drawText(right, topLeft = Offset(w - right.size.width - 4f, 2f))
        }
        val bulge = Clearance.earthBulge(l.distanceM / 2, l.distanceM / 2)
        val deficit = l.obstruction?.deficitM
        Text(buildString {
            append(if (deficit != null && deficit > 0) "Controlling point ${fmtKm(l.obstruction!!.fromRadioM)} out, ${deficit.roundToInt()} m short of 60 % clearance. "
                   else "60 % of the Fresnel zone clear. ")
            append("Loss above free space ${l.excessLossDb.roundToInt()} dB (${if (l.detailed) "terrain model" else "knife edge"}). ")
            append("Earth bulge ${bulge.roundToInt()} m at midpoint")
            if (e.setup.vegetationM > 0) append(", trees or buildings ${fmtM(e.setup.vegetationM)} assumed")
            append(".")
        }, color = PInk.dim, fontSize = 11.sp, modifier = Modifier.testTag("planner.cutaway.text"))
    }
}

/**
 * The route's ground profile under the view (spec 4), each stretch coloured by its forecast band, with the radio's place marked.
 * Tapping or dragging on it moves the radio there.
 */
@Composable
internal fun ElevationProfile(st: PlannerState, modifier: Modifier = Modifier) {
    val fc = st.forecast
    val route = st.route ?: return
    val g = st.grid
    val stations = fc?.stations
    // without a forecast, the ground from the planner grid
    val ground: List<Pair<Double, Double?>> = stations?.map { it.distM to it.groundM } ?: run {
        val n = minOf(120, route.size)
        List(n) { k ->
            val d = route.lengthM * k / (n - 1).coerceAtLeast(1)
            val p = route.atDistance(d)
            d to g?.let { gg -> val x = gg.frame.x(p.lon); val y = gg.frame.y(p.lat); if (gg.knownAt(x, y)) gg.at(x, y) else null }
        }
    }
    val cur = androidx.compose.runtime.rememberUpdatedState(st)
    val meas = rememberTextMeasurer()
    Canvas(modifier.background(PInk.bg.copy(alpha = .82f)).testTag("planner.profile")
        .pointerInput(Unit) {
            detectTapGestures { p -> cur.value.playing = false; cur.value.f = (p.x / size.width).coerceIn(0f, 1f) }
        }
        .pointerInput(Unit) {
            detectHorizontalDragGestures(onDragStart = { cur.value.playing = false; cur.value.dragging = true }, onDragEnd = { cur.value.dragging = false },
                onDragCancel = { cur.value.dragging = false }) { ch, _ -> cur.value.f = (ch.position.x / size.width).coerceIn(0f, 1f) }
        }) {
        val w = size.width; val h = size.height
        val known = ground.mapNotNull { it.second }
        if (known.isEmpty() || route.lengthM <= 0) return@Canvas
        val lo = known.min(); val hi = known.max().coerceAtLeast(lo + 10)
        fun X(d: Double) = (d / route.lengthM * w).toFloat()
        fun Y(z: Double) = (h - 4 - (z - lo) / (hi - lo) * (h - 14)).toFloat()
        for (k in 1 until ground.size) {
            val (d0, z0) = ground[k - 1]; val (d1, z1) = ground[k]
            if (z0 == null || z1 == null) continue
            val band = stations?.get(k)?.bestDb
            val c = if (band == null) PInk.line else rgb(st.scale.of(band), .75f)
            val poly = Path().apply { moveTo(X(d0), h); lineTo(X(d0), Y(z0)); lineTo(X(d1), Y(z1)); lineTo(X(d1), h); close() }
            drawPath(poly, c)
            drawLine(Color.White.copy(alpha = .8f), Offset(X(d0), Y(z0)), Offset(X(d1), Y(z1)), 1.5f)
        }
        val x = st.f * w
        drawLine(Color.White, Offset(x, 0f), Offset(x, h), 2f)
        drawCircle(PInk.sel, 4.dp.toPx(), Offset(x, 6f))
        drawText(meas, "${hi.roundToInt()} m", Offset(4f, 0f), TextStyle(color = PInk.dim, fontSize = 9.sp))
    }
}
