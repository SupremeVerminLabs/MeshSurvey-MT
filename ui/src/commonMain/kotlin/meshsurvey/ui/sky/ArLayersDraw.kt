package meshsurvey.ui.sky

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.sky.Breadcrumbs
import meshsurvey.core.sky.RidgeFinder
import meshsurvey.core.sky.RidgeLines
import meshsurvey.core.sky.ViewGeometry
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

/*
 * Drawing for the AR layers that sit under Ridge Finder's markers: terrain see-through (item 7) and survey breadcrumbs (item 10).
 * Everything is placed by the camera pose in [ArFrame]; nothing here reads sensors or data on its own.
 */

/** Screen point of a world direction in the displayed camera frame, or null behind the camera. */
internal fun ArFrame.toScreen(bearingDeg: Double, elevationDeg: Double, w: Float, h: Float): Offset? =
    ViewGeometry.project(trueBearingDeg!!, this.elevationDeg!!, rollDeg!!, hFovDeg, vFovDeg, bearingDeg, elevationDeg)
        ?.let { (u, v) -> Offset(((u + 1) / 2 * w).toFloat(), ((1 - v) / 2 * h).toFloat()) }

private fun ArFrame.inView(bearingDeg: Double, slackDeg: Double = 8.0) = abs(RidgeFinder.turn(bearingDeg, trueBearingDeg!!)) <= hFovDeg / 2 + slackDeg

/** Ridgeline colour by distance band: warm near, cool far. */
internal val BAND_INK = listOf(Color(0xFFFFE3A8), Color(0xFFBDF5D9), Color(0xFF8FD3FF), Color(0xFFB9A8FF), Color(0xFFD8D8E0))

/** SNR colours for breadcrumbs, by [Breadcrumbs.step]. */
internal val CRUMB_INK = listOf(Color(0xFF71F3CD), Color(0xFFE8F07A), Color(0xFFFFBC70), Color(0xFFFF6B6B), Color(0xFF9FB6C4))

/**
 * Terrain see-through: ridgelines as a wireframe. Ridges in view are solid; ridges standing behind nearer ground are dashed and
 * the three highest in view get a label, so the phone shows what the visible hills hide.
 */
internal fun DrawScope.drawTerrainLayer(tm: TextMeasurer, f: ArFrame, ridges: List<RidgeLines.Line>, topPx: Float) {
    val w = size.width; val h = size.height
    val dash = PathEffect.dashPathEffect(floatArrayOf(9f, 7f))
    val labels = ArrayList<Pair<RidgeLines.Point, Int>>()
    for (line in ridges) {
        val ink = BAND_INK[line.band.coerceIn(0, BAND_INK.lastIndex)]
        var prev: Pair<RidgeLines.Point, Offset>? = null
        for (p in line.points) {
            val o = if (f.inView(p.azimuthDeg)) f.toScreen(p.azimuthDeg, p.elevationDeg, w, h) else null
            val pv = prev
            if (o != null && pv != null && abs(RidgeFinder.turn(p.azimuthDeg, pv.first.azimuthDeg)) < 5) {
                val seen = p.visible && pv.first.visible
                if (o.y > topPx || pv.second.y > topPx)
                    drawLine(ink.copy(alpha = if (seen) .85f else .6f), pv.second, o, if (seen) 2.4f else 1.6f, pathEffect = if (seen) null else dash)
            }
            prev = if (o != null) p to o else null
        }
        if (line.hidden) line.points.filter { f.inView(it.azimuthDeg, 0.0) }.maxByOrNull { it.elevationDeg }?.let { labels += it to line.band }
    }
    labels.sortedByDescending { it.first.elevationDeg }.take(3).forEach { (p, band) ->
        val o = f.toScreen(p.azimuthDeg, p.elevationDeg, w, h) ?: return@forEach
        if (o.y < topPx) return@forEach
        val l = tm.measure("hidden ridge · ${RidgeFinder.distance(p.distanceM)}", TextStyle(color = BAND_INK[band.coerceIn(0, BAND_INK.lastIndex)], fontSize = 11.sp, background = Color(0x990B1620)))
        drawText(l, topLeft = Offset(o.x - l.size.width / 2f, o.y - l.size.height - 3.dp.toPx()))
    }
}

/** Survey breadcrumbs: a dot where receptions were logged, coloured by median SNR, smaller further away; the nearest four labelled. */
internal fun DrawScope.drawCrumbLayer(tm: TextMeasurer, f: ArFrame, crumbs: List<PlacedCrumb>, topPx: Float) {
    val w = size.width; val h = size.height
    var labelled = 0
    // far first, so near dots sit on top
    for (c in crumbs.asReversed()) {
        if (!f.inView(c.bearingDeg, 2.0)) continue
        val o = f.toScreen(c.bearingDeg, c.elevationDeg, w, h) ?: continue
        if (o.y < topPx || o.y > h || o.x < 0 || o.x > w) continue
        val r = (11.0 - 3.0 * log10((c.crumb.distanceM / 10.0).coerceAtLeast(1.0))).coerceIn(3.0, 11.0).dp.toPx()
        val ink = CRUMB_INK[Breadcrumbs.step(c.crumb.medianSnr)]
        drawCircle(Color(0xCC0B1620), r + 1.5f, o)
        drawCircle(ink.copy(alpha = .9f), r, o, style = if (c.heightBasis == meshsurvey.core.sky.Basis.UNKNOWN) Stroke(2f) else androidx.compose.ui.graphics.drawscope.Fill)
    }
    for (c in crumbs) {
        if (labelled >= 4) break
        if (!f.inView(c.bearingDeg, 0.0)) continue
        val o = f.toScreen(c.bearingDeg, c.elevationDeg, w, h) ?: continue
        if (o.y < topPx || o.y > h) continue
        val text = (c.crumb.medianSnr?.let { "SNR ${(it * 10).roundToInt() / 10.0}" } ?: "no SNR") + " · ${c.crumb.count}"
        val l = tm.measure(text, TextStyle(color = Color(0xFFF0FBFF), fontSize = 10.sp, background = Color(0x990B1620)))
        drawText(l, topLeft = Offset(o.x + 8.dp.toPx(), o.y - l.size.height / 2f))
        labelled++
    }
}

/** Plain summary lines under the view for the terrain and breadcrumb layers. */
internal fun terrainSummary(ar: ArData): String? = when {
    ar.scan == null -> null
    ar.ridges.isEmpty() -> "Terrain see-through: no distinct ridges within range (predicted from terrain tiles)."
    else -> "Terrain see-through: ${ar.ridges.size} ridgelines, ${ar.ridges.count { it.hidden }} of them behind nearer ground (dashed). " +
        "Predicted from terrain tiles: trees and buildings aren't in them."
}

internal fun crumbSummary(ar: ArData): String {
    val r = RidgeFinder.distance(ar.crumbRadiusM)
    if (ar.crumbs.isEmpty()) return "Survey breadcrumbs: no receptions with a GPS position logged within $r of here yet."
    val newest = ar.crumbs.maxOf { it.crumb.newestMs }
    return "Survey breadcrumbs: ${ar.crumbs.size} spots within $r where your radios heard packets, newest ${RidgeFinder.age(((ar.nowMs - newest) / 1000).coerceAtLeast(0))} ago (measured). " +
        "Colour is the median SNR there: teal 5 dB or more, yellow 0 to 5, amber −7 to 0, red below −7, grey none. " +
        (if (ar.crumbs.any { it.heightBasis == meshsurvey.core.sky.Basis.UNKNOWN }) "Hollow dots: no terrain there, so flat ground is assumed." else "")
}
