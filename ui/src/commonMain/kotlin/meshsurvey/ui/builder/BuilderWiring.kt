package meshsurvey.ui.builder

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.hardware.WiringGuide
import meshsurvey.ui.Pal
import meshsurvey.ui.PickedFile

/** Pack files the wiring guide reads. */
internal const val WIRING_MARKER = "telemetry/profiles.json"
private const val CATALOG_PATH = "hardware/index.json"

/** Parses a hex colour like "#37e6cd" from the pack's role table; grey when it isn't one. */
internal fun hexColour(s: String, alpha: Float = 1f): Color {
    val v = s.removePrefix("#").toLongOrNull(16) ?: return Color(0xFF888888).copy(alpha = alpha)
    return Color(0xFF000000 or v).copy(alpha = alpha)
}

/**
 * Builder > Telemetry wiring: four-wire I²C between a Heltec V3.2 or XIAO nRF52840 Sense and one sensor breakout, drawn from
 * the pack's pad data. Tap a pad or a wire to follow it, Show all for every wire. A second sensor can be picked only to
 * compare assumed addresses, and stays out of the saved drawing. No live readings and nothing sent to a radio.
 */
@Composable
internal fun WiringTab(lib: BuilderLibrary, libVersion: Int, phone: Boolean, pickFiles: ((List<PickedFile>) -> Unit) -> Unit,
                       saveText: (String, String, String, (String?) -> Unit) -> Unit, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var picked by remember { mutableStateOf<List<PickedFile>>(emptyList()) }
    var guide by remember { mutableStateOf<WiringGuide.Guide?>(null) }
    var from by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var hostId by remember { mutableStateOf<String?>(null) }
    var moduleId by remember { mutableStateOf<String?>(null) }
    var compareId by remember { mutableStateOf<String?>(null) }
    var highlight by remember { mutableStateOf<String?>(null) }
    var zoom by remember { mutableStateOf(1f) }

    LaunchedEffect(libVersion, picked) {
        loading = true
        val files = PackFiles.picked(picked)?.takeIf { picked.isNotEmpty() } ?: PackFiles.installed(lib, WIRING_MARKER)
        val loaded = files?.let { f ->
            withContext(Dispatchers.Default) {
                val p = f.text(WIRING_MARKER) ?: f.text("profiles.json")
                p?.let { WiringGuide.load(it, f.text(CATALOG_PATH) ?: f.text("index.json")) }
            }
        }
        guide = loaded; from = files?.label.takeIf { loaded != null }
        if (picked.isNotEmpty() && loaded == null) message = "Those files didn't include profiles.json with its hardware index.json."
        loaded?.let { g ->
            if (hostId !in g.hosts) hostId = g.hosts.keys.firstOrNull()
            if (g.connection(hostId ?: "", moduleId ?: "") == null) moduleId = g.modulesFor(hostId ?: "").firstOrNull()?.id
        }
        loading = false
    }

    Column(modifier.verticalScroll(rememberScrollState()).testTag("builderWiring")) {
        val g = guide
        if (g == null) {
            Text(if (loading) "Looking for wiring data…" else "Telemetry wiring needs Astra's pack 13. Add it in Packs, or pick telemetry/profiles.json " +
                "and hardware/index.json from the unzipped pack.", fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
            if (!loading) Button(onClick = { pickFiles { picked = it; message = null } }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Pick pack files") }
            message?.let { Text(it, color = Pal.bad, fontSize = 13.sp) }
            return@Column
        }
        from?.let { Text("Wiring from $it · I²C logic and power only", fontSize = 12.sp, color = Pal.muted) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            g.hosts.values.forEach { h ->
                FilterChip(hostId == h.id, {
                    hostId = h.id; highlight = null
                    if (g.connection(h.id, moduleId ?: "") == null) moduleId = g.modulesFor(h.id).firstOrNull()?.id
                }, { Text(h.name) })
            }
        }
        val host = g.hosts[hostId] ?: return@Column
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            g.modulesFor(host.id).forEach { m -> FilterChip(moduleId == m.id, { moduleId = m.id; highlight = null; if (compareId == m.id) compareId = null }, { Text(m.label) }) }
        }
        val mod = g.modules[moduleId] ?: return@Column
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.horizontalScroll(rememberScrollState())) {
            FilterChip(highlight == null, { highlight = null }, { Text("Show all") })
            g.connection(host.id, mod.id)?.wires?.forEach { w ->
                FilterChip(highlight == w.role, { highlight = w.role }, {
                    Box(Modifier.size(10.dp).background(hexColour(g.roleColours[w.role] ?: ""), RoundedCornerShape(5.dp)))
                    Text("  ${g.roleNames[w.role] ?: w.signal}")
                })
            }
            TextButton(onClick = { zoom = (zoom / 1.4f).coerceAtLeast(0.6f) }) { Text("Smaller") }
            TextButton(onClick = { zoom = (zoom * 1.4f).coerceAtMost(4f) }) { Text("Bigger") }
        }
        val drawing = remember(g, host.id, mod.id, highlight) { WiringGuide.draw(g, host.id, mod.id, highlight) }
        if (drawing != null) WiringCanvas(drawing, zoom, phone, onRole = { highlight = it })
        Text("Tap a pad or a wire to follow it.", fontSize = 12.sp, color = Pal.muted)

        Text("Wires", fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        val conn = g.connection(host.id, mod.id)
        WiringGuide.wireLines(g, host.id, mod.id).forEachIndexed { i, line ->
            val role = conn?.wires?.getOrNull(i)?.role
            Text(line, fontSize = 12.sp, fontWeight = if (role != null && role == highlight) FontWeight.Bold else FontWeight.Normal,
                color = if (highlight == null || role == highlight) Color.Unspecified else Pal.muted)
        }
        Text("Before you wire", fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        WiringGuide.cautions(g, host.id, mod.id).forEach { Text("• $it", fontSize = 12.sp) }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text("Compare a second sensor's address", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("Only the assumed I²C addresses are compared. The second sensor isn't drawn and isn't in the saved drawing.", fontSize = 12.sp, color = Pal.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            FilterChip(compareId == null, { compareId = null }, { Text("None") })
            g.modules.values.filter { it.id != mod.id }.sortedBy { it.label }.forEach { m ->
                FilterChip(compareId == m.id, { compareId = m.id }, { Text("${m.label} ${m.assumedAddress ?: ""}".trim()) })
            }
        }
        g.modules[compareId]?.let { other ->
            val text = WiringGuide.addressCheck(mod, other)
            Text(text, fontSize = 13.sp, color = if (text.startsWith("Possible clash")) Pal.warn else Color.Unspecified)
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text("${mod.label}: ${mod.metrics}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        mod.relatedRak?.let { Text("WisBlock counterpart: $it. That compares the sensor only, not size, power or cost.", fontSize = 12.sp) }
        // The pack's credit points at a credits/ file the app can't open; show the licence's address instead (CC BY-SA 3.0 asks for it).
        mod.credit?.let { c ->
            val shown = if ("CC BY-SA" in c) c.replace(Regex("\\s*•\\s*see credits/\\S+"), "").replace("CC BY-SA", "CC BY-SA 3.0") +
                " • https://creativecommons.org/licenses/by-sa/3.0/" else c
            Text("Pad positions: $shown", fontSize = 12.sp, color = Pal.muted)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            Button(onClick = {
                val svg = WiringGuide.exportSvg(g, host.id, mod.id, highlight) ?: return@Button
                saveText(WiringGuide.fileName(g, host.id, mod.id), "image/svg+xml", svg) { where -> message = if (where != null) "Saved $where" else "Not saved" }
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Save drawing (SVG)") }
            mod.productUrl?.let { url -> OutlinedButton(onClick = { runCatching { uri.openUri(url) } }, modifier = Modifier.heightIn(min = 48.dp)) { Text("${mod.label} product page") } }
            OutlinedButton(onClick = { pickFiles { scope.launch { picked = it; message = null } } }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Pick other pack files") }
        }
        message?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
        Text("Host references: ${host.sources.joinToString(" · ")}", fontSize = 11.sp, color = Pal.muted, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
    }
}

/** The drawing at [zoom] × fit-to-width, scrolling sideways when it's wider than the screen. Taps pick the route under them. */
@Composable
private fun WiringCanvas(d: WiringGuide.Drawing, zoom: Float, phone: Boolean, onRole: (String) -> Unit) {
    val tm = rememberTextMeasurer()
    val density = LocalDensity.current
    val drawingNow by rememberUpdatedState(d)
    val pick by rememberUpdatedState(onRole)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        // Fit the width, but never so small that 2 mm labels drop below about 7 dp.
        val fitDpPerMm = (maxWidth.value / d.width.toFloat()).coerceAtLeast(if (phone) 3.6f else 3f)
        val dpPerMm = fitDpPerMm * zoom
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Canvas(Modifier.size((d.width * dpPerMm).dp, (d.height * dpPerMm).dp).testTag("wiringCanvas")
                .pointerInput(dpPerMm) {
                    detectTapGestures { p ->
                        val k = with(density) { dpPerMm.dp.toPx() }
                        drawingNow.roleAt(p.x / k.toDouble(), p.y / k.toDouble(), 3.0)?.let(pick)
                    }
                }) {
                val k = dpPerMm.dp.toPx()
                fun o(x: Double, y: Double) = Offset((x * k).toFloat(), (y * k).toFloat())
                drawRect(Color(0xFF0F1720))
                for (s in d.shapes) when (s) {
                    is WiringGuide.Shape.Box -> {
                        drawRoundRect(hexColour(s.fill), o(s.x, s.y), Size((s.w * k).toFloat(), (s.h * k).toFloat()), CornerRadius((s.radius * k).toFloat()))
                        drawRoundRect(hexColour(s.stroke), o(s.x, s.y), Size((s.w * k).toFloat(), (s.h * k).toFloat()), CornerRadius((s.radius * k).toFloat()),
                            style = Stroke((0.3 * k).toFloat()))
                    }
                    is WiringGuide.Shape.Pad -> {
                        drawCircle(hexColour(s.fill), (s.r * k).toFloat(), o(s.x, s.y))
                        drawCircle(hexColour(s.stroke), (s.r * k).toFloat(), o(s.x, s.y), style = Stroke((0.25 * k).toFloat()))
                    }
                    is WiringGuide.Shape.Lead -> {
                        val path = Path().apply { s.points.forEachIndexed { i, (x, y) -> val p = o(x, y); if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
                        drawPath(path, hexColour(s.colour, if (s.dim) 0.25f else 1f), style = Stroke((s.width * k).toFloat(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                    is WiringGuide.Shape.Label -> {
                        val layout = tm.measure(s.text, TextStyle(color = hexColour(s.colour), fontSize = with(density) { (s.size * k).toFloat().toSp() }))
                        val p = o(s.x, s.y)
                        val x = when (s.anchor) { "middle" -> p.x - layout.size.width / 2f; "end" -> p.x - layout.size.width; else -> p.x }
                        // The drawing's y is the text's baseline, as in SVG.
                        drawText(layout, topLeft = Offset(x, p.y - layout.firstBaseline))
                    }
                }
            }
        }
    }
}
