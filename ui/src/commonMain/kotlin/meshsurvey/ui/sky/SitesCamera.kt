package meshsurvey.ui.sky

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.plan.SiteFinder
import meshsurvey.core.sky.LookAngle
import meshsurvey.core.sky.ViewGeometry
import meshsurvey.core.sky.norm180
import meshsurvey.ui.TextButton
import meshsurvey.ui.UiModel
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** How far from the scan spot heights from the scan still stand for where you are. Further away, pins are bearing-only. */
private const val SAME_SPOT_M = 150.0

/**
 * Candidate repeater sites from the site finder, pinned in the live camera at their true bearing and look angle (ground plus
 * mast top). These are terrain candidates, not working repeaters. The selection is shared with the result list ([onSelect]).
 */
@Composable
fun SitesCamera(model: UiModel, r: SiteFinder.Result, selected: Int, onSelect: (Int) -> Unit, onClose: () -> Unit) {
    val fix by model.engine.fix.collectAsState()
    val tm = rememberTextMeasurer()
    var lastFrame by remember { mutableStateOf<ArFrame?>(null) }
    val f0 = fix
    val fromScan = f0?.let { LookAngle.of(r.request.originLat, r.request.originLon, null, it.lat, it.lon, null).distanceM }
    val sameSpot = fromScan != null && fromScan <= SAME_SPOT_M
    data class Pin(val i: Int, val bearing: Double, val elevation: Double?, val distanceM: Double)
    val pins = if (f0 == null) emptyList() else r.sites.mapIndexed { i, s ->
        val eye = if (sameSpot) s.profile.firstOrNull()?.let { it + r.request.originAntennaM } else null
        val la = LookAngle.of(f0.lat, f0.lon, eye, s.lat, s.lon, s.groundM + r.request.siteMastM)
        Pin(i, la.bearingDeg, la.elevationDeg, la.distanceM)
    }
    Column(Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ArCameraView(fix, Modifier.fillMaxWidth()) { f ->
            lastFrame = f
            // not pointerInput keys: they change with every small hand movement, and a new key cancels a tap in progress
            val now by rememberUpdatedState(f)
            val pinsNow by rememberUpdatedState(pins)
            Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures { o ->
                    val f = now?.takeIf { it.usable } ?: return@detectTapGestures
                    // the nearest pin within a finger's width
                    val hit = pinsNow.mapNotNull { p ->
                        ViewGeometry.project(f.trueBearingDeg!!, f.elevationDeg!!, f.rollDeg!!, f.hFovDeg, f.vFovDeg, p.bearing, p.elevation ?: 0.0)?.let { (u, v) ->
                            p.i to hypot((u + 1) / 2 * size.width - o.x, (1 - v) / 2 * size.height - o.y)
                        }
                    }.minByOrNull { it.second }
                    if (hit != null && hit.second < 64.dp.toPx()) onSelect(hit.first)
                }
            }) {
                if (f == null || !f.usable) return@Canvas
                val w = size.width; val h = size.height
                // labels placed in order, nudged down when they would overlap a previous one
                val used = ArrayList<Pair<Float, Float>>()
                pins.sortedBy { it.i == selected }.forEach { p ->
                    val uv = ViewGeometry.project(f.trueBearingDeg!!, f.elevationDeg!!, f.rollDeg!!, f.hFovDeg, f.vFovDeg, p.bearing, p.elevation ?: 0.0) ?: return@forEach
                    if (abs(uv.first) > 1.1 || abs(uv.second) > 1.1) return@forEach
                    val o = Offset(((uv.first + 1) / 2 * w).toFloat(), ((1 - uv.second) / 2 * h).toFloat())
                    val sel = p.i == selected
                    val c = if (sel) Color(0xFF59E38A) else Color.White
                    if (p.elevation == null) {
                        // height unknown: a vertical bearing line instead of a point
                        drawLine(c, Offset(o.x, 0f), Offset(o.x, h), if (sel) 4f else 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
                    } else drawCircle(c, if (sel) 16f else 11f, o, style = Stroke(if (sel) 5f else 3f))
                    var ly = o.y - 44f
                    while (used.any { abs(it.first - o.x) < 120f && abs(it.second - ly) < 26f }) ly += 28f
                    used += o.x to ly
                    drawText(tm, "${p.i + 1} · ${(p.distanceM / 1000 * 10).roundToInt() / 10.0} km", Offset(o.x + 14f, ly),
                        TextStyle(color = c, fontSize = if (sel) 15.sp else 13.sp, fontWeight = FontWeight.Bold, background = Color.Black.copy(alpha = 0.55f)))
                }
                drawLine(Color.White, Offset(w / 2 - 14f, h / 2), Offset(w / 2 + 14f, h / 2), 2f)
                drawLine(Color.White, Offset(w / 2, h / 2 - 14f), Offset(w / 2, h / 2 + 14f), 2f)
            }
        }
        val f = lastFrame
        f?.problem?.let { Text(it, color = Color(0xFFFFB020), fontSize = 13.sp) }
        if (f0 == null) Text("No GPS fix: pins need to know where you are.", color = Color(0xFFFFB020), fontSize = 13.sp)
        else if (!sameSpot) Text("These sites were found from a spot ${fromScan!!.roundToInt()} m away, so their heights don't fit here: pins show direction only " +
            "(dashed lines). Scan again from here for look angles.", color = Color(0xFFFFB020), fontSize = 13.sp)
        pins.firstOrNull { it.i == selected }?.let { p ->
            val s = r.sites[p.i]
            Text("Site ${p.i + 1}: ${(p.distanceM / 1000 * 10).roundToInt() / 10.0} km at ${p.bearing.roundToInt()}° true" +
                (p.elevation?.let { " · mast top ${((it * 10).roundToInt() / 10.0)}° up" } ?: " · height not known here") +
                " · adds ${((s.reach.addedM2 / 1e6) * 10).roundToInt() / 10.0} km² of terrain reach", color = Color.White, fontSize = 14.sp)
            if (f != null && f.usable) {
                val turn = norm180(p.bearing - f.trueBearingDeg!!)
                if (abs(turn) > f.hFovDeg / 2) Text("Off screen: turn ${if (turn > 0) "right" else "left"} ${abs(turn).roundToInt()}°", color = Color.White, fontSize = 13.sp)
            }
        }
        Text("A terrain candidate, not a working repeater: nothing here was received or tested. Check against a known landmark before trusting the line-up.",
            color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp)
        r.sites.indices.forEach { i ->
            val p = pins.firstOrNull { it.i == i }
            Row(Modifier.fillMaxWidth().clickable { onSelect(i) }.background(if (i == selected) Color(0x3359E38A) else Color.Transparent).padding(6.dp)) {
                Text("${i + 1}. " + (p?.let { "${(it.distanceM / 1000 * 10).roundToInt() / 10.0} km at ${it.bearing.roundToInt()}°" } ?: "needs a fix"),
                    color = Color.White, fontSize = 13.sp)
            }
        }
        TextButton(onClick = onClose) { Text("Done") }
    }
}
