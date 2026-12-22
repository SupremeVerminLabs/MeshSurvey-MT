package meshsurvey.ui.fieldviews

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import meshsurvey.core.plan.ClearanceLab
import meshsurvey.core.plan.LinkPlan
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Clearance Lab over a Plan a link result, full screen. */
@Composable
fun ClearanceLabDialog(result: LinkPlan.Result, onClose: () -> Unit, onSkyline: (() -> Unit)? = null) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = FvInk.bg) {
            ClearanceLabContent(result, onClose, Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), onSkyline)
        }
    }
}

/**
 * Astra 08 view 02: a side view through the hills between two pins, the whole first Fresnel zone, the chosen clear share of
 * it, and a draggable near-end mast compared with the current one. Terrain on this device only; recalculates from the profile
 * already read, so it is instant and offline. A missing tile suppresses the whole-path answer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClearanceLabContent(r: LinkPlan.Result, onClose: (() -> Unit)?, modifier: Modifier = Modifier, onSkyline: (() -> Unit)? = null) {
    var hA by remember(r) { mutableDoubleStateOf(r.request.heightAM) }
    var hB by remember(r) { mutableDoubleStateOf(r.request.heightBM) }
    var raise by remember(r) { mutableDoubleStateOf(8.0) }
    var whatIf by remember(r) { mutableStateOf(false) }
    var fraction by remember(r) { mutableDoubleStateOf(0.6) }
    var veg by remember(r) { mutableDoubleStateOf(0.0) }
    val base = remember(r, hA, hB, fraction, veg) { ClearanceLab.envelope(r, ClearanceLab.Setup(hA, hB, fraction, veg)) }
    val what = remember(r, hA, hB, raise, fraction, veg) {
        ClearanceLab.envelope(r, ClearanceLab.Setup((hA + raise).coerceIn(0.0, 300.0), hB, fraction, veg))
    }
    val shown = if (whatIf) what else base
    var cursor by remember(r) { mutableDoubleStateOf(base?.takeIf { it.worst >= 0 }?.let { it.minMarginAtM / it.totalM } ?: 0.5) }
    val a = r.request.a.label; val b = r.request.b.label

    Column(modifier.background(FvInk.bg).verticalScroll(rememberScrollState()).padding(12.dp).testTag("cl"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FvHeader("Link test · Profile", "Clearance Lab", "cl", onClose)
        Text("${LinkPlan.distText(r.distanceM)} from $a to $b, heading ${r.bearingDeg.roundToInt()}° true, ${r.request.freqMHz.roundToInt()} MHz. " +
            "Terrain on this device; the vertical scale is exaggerated.", color = FvInk.dim, fontSize = 13.sp)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 840.dp
            val profile: @Composable (Modifier) -> Unit = { m ->
                Profile(r, base, what, whatIf, fraction, veg, cursor, { cursor = it },
                    onMast = { dm -> whatIf = true; raise = (raise + dm).coerceIn(-hA, 300.0 - hA) }, m)
            }
            val panel: @Composable (Modifier) -> Unit = { m ->
                Column(m, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val value = shown?.takeIf { it.worst >= 0 }?.let { fvSigned(it.minMarginM) + " m" } ?: if (shown != null) "Clear" else "Unknown"
                    val col = when (ClearanceLab.verdict(shown)) {
                        ClearanceLab.Verdict.CLEAR -> FvInk.sel; ClearanceLab.Verdict.UNKNOWN -> FvInk.dim; else -> FvInk.review }
                    FvReadout("Profile model", value,
                        "Lowest clearance margin" + (shown?.takeIf { it.worst >= 0 }?.let { " · ${LinkPlan.distText(it.minMarginAtM)} from $a" } ?: ""),
                        ClearanceLab.summary(shown, a, r.unknownPoints, r.profile.size) +
                            (if (whatIf) ClearanceLab.compare(base, what)?.let { " $it" } ?: "" else ""), "cl.readout", col)
                    FvOption("Current mast · ${fmt1(hA)} m at $a", !whatIf, "cl.opt.current") { whatIf = false }
                    FvOption("${if (raise >= 0) "Raise" else "Lower"} near end ${fmt1(abs(raise))} m", whatIf, "cl.opt.raise") { whatIf = true }
                    if (onSkyline != null) FvPill("CHECK SKYLINE FROM $a".uppercase(), false, "cl.skyline", onSkyline)
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                profile(Modifier.weight(1.7f)); panel(Modifier.weight(1f))
            } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { profile(Modifier.fillMaxWidth()); panel(Modifier.fillMaxWidth()) }
        }
        CursorReadout(shown, cursor, a)
        FvLegend(buildList {
            add(Triple(FvInk.text, Swatch.LINE, "Line of sight"))
            add(Triple(FvInk.cmp, Swatch.DASH, "First Fresnel zone"))
            add(Triple(FvInk.sel, Swatch.LINE, "${(fraction * 100).roundToInt()} % target"))
            add(Triple(FvInk.terrainTop, Swatch.FILL, "Terrain model"))
            if (veg > 0) add(Triple(FvInk.alt, Swatch.FILL, "Trees, assumed ${fmt1(veg)} m"))
            if (whatIf) add(Triple(FvInk.dim, Swatch.DOT, "Current mast, for comparison"))
            add(Triple(FvInk.review, Swatch.FILL, "Tightest point"))
        }, "cl.legend")

        // Virtual elevation slider: the near-end antenna height and what it does to the tightest point.
        ElevationSlider(r, hA, hB, fraction, veg, raise, a) { whatIf = true; raise = it - hA }

        Text("ASSUMPTIONS", color = FvInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NumField("Antenna at $a", hA, "m", "cl.hA") { hA = it.coerceIn(0.0, 300.0) }
            NumField("Antenna at $b", hB, "m", "cl.hB") { hB = it.coerceIn(0.0, 300.0) }
            NumField("What-if change at $a", raise, "m", "cl.raise") { raise = it.coerceIn(-hA, 300.0 - hA) }
            NumField("Trees or clutter", veg, "m", "cl.veg") { veg = it.coerceIn(0.0, 80.0) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0.6, 0.8, 1.0).forEach { f -> FvPill("${(f * 100).roundToInt()} % CLEAR", fraction == f, "cl.frac.${(f * 100).roundToInt()}") { fraction = f } }
        }
        Text("Heights are above the ground at each end. The clear share is a rule of thumb, not a promise: 60 % of the first Fresnel " +
            "zone is the usual target. Trees are your own estimate on top of the bare-earth terrain (curvature k = ${fmt2(r.request.k)}). " +
            "A clear profile is a reason to try the link; a blocked one can still work by reflection, just weaker.", color = FvInk.dim, fontSize = 12.sp)
    }
}

@Composable
private fun Profile(r: LinkPlan.Result, base: ClearanceLab.Envelope?, what: ClearanceLab.Envelope?, whatIf: Boolean, fraction: Double, veg: Double,
                    cursor: Double, onCursor: (Double) -> Unit, onMast: (Double) -> Unit, modifier: Modifier) {
    val tm = rememberTextMeasurer()
    val e = if (whatIf) what else base
    if (e == null) {
        Column(modifier.clip(RoundedCornerShape(10.dp)).background(FvInk.panel).padding(16.dp).testTag("cl.profile")) {
            Text(if (!r.complete) "Incomplete profile: ${r.unknownPoints} of ${r.profile.size} points have no terrain on this device." else "Check the numbers below.",
                color = FvInk.review, fontSize = 14.sp)
            Text("Nothing is drawn as clear while terrain is missing. Get the missing tiles in Tools > Coverage prediction, then plan the link again.",
                color = FvInk.dim, fontSize = 13.sp)
        }
        return
    }
    // One vertical scale for both setups, so dragging the mast never rescales the picture.
    val all = listOfNotNull(base, what)
    val lo = all.minOf { env -> env.distM.indices.minOf { min(env.groundM[it], env.rayM[it] - env.radiusM[it]) } }
    val hi = all.maxOf { env -> env.distM.indices.maxOf { max(env.clutterM[it], env.rayM[it] + env.radiusM[it]) } }
    val pad = (hi - lo).coerceAtLeast(10.0) * 0.08
    val yLo = lo - pad; val yHi = hi + pad
    val cur by rememberUpdatedState(onCursor); val mast by rememberUpdatedState(onMast)
    Canvas(modifier.aspectRatio(1.7f).clip(RoundedCornerShape(10.dp)).background(FvInk.panel).testTag("cl.profile")
        .semantics { contentDescription = "Side view of the link: terrain, straight line between the antennas and the Fresnel zone. Drag the left mast to change its height." }
        .pointerInput(r) { detectTapGestures { o -> cur((o.x / size.width).toDouble().coerceIn(0.0, 1.0)) } }
        .pointerInput(r, yLo, yHi) {
            var onMastHandle = false
            detectDragGestures(onDragStart = { o -> onMastHandle = o.x < 48.dp.toPx() }) { ch, d ->
                if (onMastHandle) mast(-d.y / (size.height - 28.dp.toPx()) * (yHi - yLo))
                else cur((ch.position.x / size.width).toDouble().coerceIn(0.0, 1.0))
            }
        }) {
        val left = 18.dp.toPx(); val right = size.width - 18.dp.toPx(); val bottom = size.height - 28.dp.toPx(); val top = 8.dp.toPx()
        fvGrid(28.dp.toPx())
        fun x(dm: Double) = (left + dm / e.totalM * (right - left)).toFloat()
        fun y(v: Double) = (bottom - (v - yLo) / (yHi - yLo) * (bottom - top)).toFloat()
        fun band(env: ClearanceLab.Envelope, upper: (Int) -> Double, lower: (Int) -> Double) = Path().apply {
            env.distM.indices.forEach { if (it == 0) moveTo(x(env.distM[it]), y(upper(it))) else lineTo(x(env.distM[it]), y(upper(it))) }
            env.distM.indices.reversed().forEach { lineTo(x(env.distM[it]), y(lower(it))) }
            close()
        }
        // Full first Fresnel zone, then the chosen share of it.
        val full = band(e, { e.rayM[it] + e.radiusM[it] }, { e.rayM[it] - e.radiusM[it] })
        drawPath(full, FvInk.cmp.copy(alpha = .12f))
        drawPath(full, FvInk.cmp, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
        val target = band(e, { e.rayM[it] + fraction * e.radiusM[it] }, { e.targetLowM[it] })
        drawPath(target, FvInk.sel.copy(alpha = .10f))
        drawPath(target, FvInk.sel, style = Stroke(2.dp.toPx()))
        // Terrain (with the earth's curve), then the assumed trees on top as their own band.
        val ground = Path().apply {
            moveTo(x(0.0), bottom); e.distM.indices.forEach { lineTo(x(e.distM[it]), y(e.groundM[it])) }; lineTo(x(e.totalM), bottom); close()
        }
        drawPath(ground, FvInk.terrain.copy(alpha = .85f))
        val ridge = Path().apply { e.distM.indices.forEach { if (it == 0) moveTo(x(e.distM[it]), y(e.groundM[it])) else lineTo(x(e.distM[it]), y(e.groundM[it])) } }
        drawPath(ridge, FvInk.terrainTop, style = Stroke(1.2.dp.toPx()))
        if (veg > 0) drawPath(band(e, { e.clutterM[it] }, { e.groundM[it] }), FvInk.alt.copy(alpha = .38f))
        // The current mast stays visible, dotted, while a what-if height is shown.
        if (whatIf && base != null) {
            val dot = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx()))
            drawLine(FvInk.dim, Offset(x(0.0), y(base.antennaAM)), Offset(x(base.totalM), y(base.antennaBM)), 2.dp.toPx(), pathEffect = dot)
            val low = Path().apply { base.distM.indices.forEach { if (it == 0) moveTo(x(base.distM[it]), y(base.targetLowM[it])) else lineTo(x(base.distM[it]), y(base.targetLowM[it])) } }
            drawPath(low, FvInk.dim, style = Stroke(1.5.dp.toPx(), pathEffect = dot))
        }
        drawLine(FvInk.text, Offset(x(0.0), y(e.antennaAM)), Offset(x(e.totalM), y(e.antennaBM)), 2.5.dp.toPx())
        // Masts and ends; the near one has a handle.
        val gA = e.groundM.first(); val gB = e.groundM.last()
        drawLine(FvInk.text, Offset(x(0.0), y(gA)), Offset(x(0.0), y(e.antennaAM)), 3.dp.toPx())
        drawLine(FvInk.text, Offset(x(e.totalM), y(gB)), Offset(x(e.totalM), y(e.antennaBM)), 3.dp.toPx())
        drawCircle(FvInk.sel.copy(alpha = .25f), 14.dp.toPx(), Offset(x(0.0), y(e.antennaAM)))
        drawCircle(FvInk.sel, 6.dp.toPx(), Offset(x(0.0), y(e.antennaAM)))
        drawCircle(FvInk.sel, 6.dp.toPx(), Offset(x(e.totalM), y(e.antennaBM)))
        fvTag(tm, "A / ${r.request.a.label}".uppercase(), Offset(x(0.0) + 70.dp.toPx(), top + 14.dp.toPx()), FvInk.sel)
        fvTag(tm, "B / ${r.request.b.label}".uppercase(), Offset(x(e.totalM) - 70.dp.toPx(), top + 14.dp.toPx()), FvInk.sel)
        // Tightest point.
        if (e.worst >= 0) {
            val wx = x(e.distM[e.worst]); val wy = y(e.clutterM[e.worst])
            drawCircle(FvInk.review.copy(alpha = .3f), 11.dp.toPx(), Offset(wx, wy))
            drawCircle(FvInk.review, 5.dp.toPx(), Offset(wx, wy))
            val tx = if (wx > size.width * .6f) wx - 90.dp.toPx() else wx + 90.dp.toPx()
            val ty = (wy + 46.dp.toPx()).coerceAtMost(bottom - 16.dp.toPx())
            drawLine(FvInk.review, Offset(wx, wy), Offset(tx, ty), 1.5.dp.toPx())
            fvTag(tm, "${fvSigned(e.minMarginM)} m margin", Offset(tx, ty), FvInk.review)
        }
        // Cursor.
        val cx = (left + cursor * (right - left)).toFloat()
        drawLine(FvInk.text.copy(alpha = .8f), Offset(cx, top + 30.dp.toPx()), Offset(cx, bottom), 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
        fvTag(tm, LinkPlan.distText(cursor * e.totalM), Offset(cx, top + 44.dp.toPx()), FvInk.text)
        // Distance axis.
        val st = TextStyle(color = FvInk.dim, fontSize = 11.sp)
        for (q in 0..4) {
            val dm = e.totalM * q / 4; val xx = x(dm)
            drawLine(FvInk.dim, Offset(xx, bottom), Offset(xx, bottom + 5.dp.toPx()), 1f)
            val l = tm.measure(LinkPlan.distText(dm), st)
            drawText(l, topLeft = Offset((xx - l.size.width / 2f).coerceIn(0f, size.width - l.size.width), bottom + 7.dp.toPx()))
        }
        drawLine(FvInk.dim, Offset(left, bottom), Offset(right, bottom), 1f)
    }
}

@Composable
private fun CursorReadout(e: ClearanceLab.Envelope?, cursor: Double, from: String) {
    if (e == null) return
    val i = e.indexAt(cursor)
    val c = e.clearAt(i); val m = e.marginAt(i)
    Text("At ${LinkPlan.distText(e.distM[i])} from $from: terrain ${e.groundM[i].roundToInt()} m with the earth's curve" +
        (c?.let { ", straight line ${if (it >= 0) "${fmt1(it)} m above" else "${fmt1(-it)} m below"} the ${if (e.setup.vegetationM > 0) "treetops" else "ground"}" } ?: "") +
        (m?.let { ", ${fvSigned(it)} m against the ${(e.setup.fraction * 100).roundToInt()} % target" } ?: "") +
        (if (i in 1 until e.distM.size - 1) ", Fresnel radius ${fmt1(e.radiusM[i])} m" else "") + ".",
        color = FvInk.text, fontSize = 13.sp, modifier = Modifier.testTag("cl.cursor"))
}

/** Spec item 5: raise a hypothetical antenna at the near end and see the tightest point respond, with the height that first clears. */
@Composable
private fun ElevationSlider(r: LinkPlan.Result, hA: Double, hB: Double, fraction: Double, veg: Double, raise: Double, a: String, onHeight: (Double) -> Unit) {
    if (!r.complete) return
    val setup = ClearanceLab.Setup(hA, hB, fraction, veg)
    val needed = remember(r, hB, fraction, veg) { ClearanceLab.neededNear(r.profile, r.distanceM, r.request.freqMHz, setup, k = r.request.k) }
    val top = max(60.0, max(hA + raise, needed ?: 0.0) * 1.3).coerceAtMost(300.0)
    val sweep = remember(r, hB, fraction, veg, top) {
        ClearanceLab.sweepNear(r.profile, r.distanceM, r.request.freqMHz, setup, (0..40).map { top * it / 40 }, r.request.k)
    }
    val tm = rememberTextMeasurer()
    val h = (hA + raise).coerceIn(0.0, top)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FvInk.panel).padding(14.dp).testTag("cl.slider"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("VIRTUAL ELEVATION · ANTENNA AT $a".uppercase(), color = FvInk.review, fontSize = 11.sp, letterSpacing = 1.sp)
        Text("${fmt1(h)} m above the ground", color = FvInk.text, fontSize = 18.sp)
        Slider(h.toFloat(), { onHeight(it.toDouble()) }, valueRange = 0f..top.toFloat(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            colors = SliderDefaults.colors(thumbColor = FvInk.sel, activeTrackColor = FvInk.sel, inactiveTrackColor = FvInk.line))
        val vals = sweep.mapNotNull { it.second }
        if (vals.isNotEmpty()) Canvas(Modifier.fillMaxWidth().height(90.dp)
            .semantics { contentDescription = "Tightest-point margin as the antenna at $a goes up" }) {
            val mn = min(vals.min(), -2.0); val mx = max(vals.max(), 2.0)
            fun x(v: Double) = (v / top * size.width).toFloat()
            fun y(v: Double) = (size.height - (v - mn) / (mx - mn) * size.height).toFloat()
            drawLine(FvInk.dim, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
            val pts = sweep.filter { it.second != null }
            for (i in 0 until pts.size - 1) {
                val p = pts[i]; val q = pts[i + 1]
                drawLine(if (q.second!! >= 0) FvInk.sel else FvInk.review, Offset(x(p.first), y(p.second!!)), Offset(x(q.first), y(q.second!!)), 2.5.dp.toPx())
            }
            drawLine(FvInk.text, Offset(x(h), 0f), Offset(x(h), size.height), 1.5f)
            drawText(tm.measure("0 m margin", TextStyle(color = FvInk.dim, fontSize = 10.sp)), topLeft = Offset(4f, y(0.0) - 14.dp.toPx()))
        }
        Text(when {
            needed == null -> "Even at 300 m the ${(fraction * 100).roundToInt()} % target isn't met with $a's other end as it is."
            needed <= 0.0 -> "Any height at $a meets the ${(fraction * 100).roundToInt()} % target with the other end as it is."
            else -> "$a first meets the ${(fraction * 100).roundToInt()} % target at about ${fmt1(needed)} m, with the other end as it is."
        }, color = FvInk.dim, fontSize = 13.sp, modifier = Modifier.testTag("cl.needed"))
    }
}

@Composable
private fun NumField(label: String, value: Double, unit: String, tag: String, onValue: (Double) -> Unit) {
    var text by remember { mutableStateOf(fmt1(value)) }
    fun parse(t: String) = t.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
    // Follow changes made elsewhere (the mast handle, the slider) without fighting the user's typing.
    LaunchedEffect(value) { if (parse(text) != value) text = fmt1(value) }
    OutlinedTextField(text, { t -> text = t; parse(t)?.let(onValue) },
        label = { Text(label) }, suffix = { Text(unit) }, singleLine = true, modifier = Modifier.width(170.dp).testTag(tag),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = FvInk.text, unfocusedTextColor = FvInk.text,
            focusedBorderColor = FvInk.sel, unfocusedBorderColor = FvInk.line, focusedLabelColor = FvInk.sel, unfocusedLabelColor = FvInk.dim))
}

internal fun fmt1(v: Double): String = ((v * 10).roundToInt() / 10.0).let { if (it == -0.0) "0.0" else it.toString() }
internal fun fmt2(v: Double): String = ((v * 100).roundToInt() / 100.0).toString()
