package meshsurvey.ui

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.admin.McAdminDemo
import meshsurvey.core.admin.McAdminState
import meshsurvey.core.admin.McLine
import meshsurvey.core.admin.McLogin
import meshsurvey.core.admin.MeshCoreAdmin
import meshsurvey.core.engine.NoiseMonitor
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.NoiseFloor
import meshsurvey.core.radio.RadioState

/**
 * Field Edition "Node admin": the connected MeshCore radio's own noise floor (a local question, nothing on the air), then
 * remote administration of a MeshCore repeater, room server or sensor: log in, status, telemetry and a CLI console where
 * reading commands go straight away and changing commands are confirmed by node name. Meshtastic remote admin stays in
 * Link test > More. The demo shows made-up data only.
 */
@Composable
fun NodeAdminScreen(model: UiModel) {
    val all by model.station.receivers.collectAsState()
    val mc = all.filter { it.radioStatus.collectAsState().value.let { s -> s.state == RadioState.READY && s.info.protocol == MeshProtocol.MESHCORE } }
    var pick by remember { mutableStateOf(0) }
    val e = mc.getOrNull(pick) ?: mc.firstOrNull()
    val demo = model.adminDemo
    val now = model.station.clock.wallMs()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            demo -> {
                AdminTitle("MESHCORE · DEMO", demo = true)
                val st = remember { McAdminDemo.state(now) }
                var console by remember { mutableStateOf(st.console) }
                NoisePanel(remember { McAdminDemo.noise(now) }, liveNote = null)
                AdminPanel(st.copy(console = console), demo = true,
                    onSelect = {}, onLogin = { null }, onStatus = { null }, onTelemetry = { null },
                    onCli = { c, _ -> console = console + McLine(now, true, c) + McLine(now, false, "(demo: not sent)"); null })
                OutlinedButton(onClick = { model.adminDemo = false }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Leave the demo") }
            }
            e == null -> {
                AdminTitle("NO MESHCORE RADIO", demo = false)
                Text("Connect a MeshCore radio in Radios. This screen then shows that radio's noise floor, and lets you log in to " +
                    "your own MeshCore repeaters, room servers and sensors to read their status and run commands.", fontSize = 14.sp)
                Text("For Meshtastic nodes, remote admin is in Link test, under More.", fontSize = 13.sp, color = Pal.muted)
                OutlinedButton(onClick = { model.adminDemo = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Show a demo") }
            }
            else -> {
                val info = e.radioStatus.collectAsState().value.info
                AdminTitle("MESHCORE · ${radioName(info.protocol, info.myNodeNum ?: 0, info.preset)}", demo = false)
                if (mc.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    mc.forEachIndexed { i, r -> val inf = r.radioStatus.collectAsState().value.info
                        GearPill(radioName(inf.protocol, inf.myNodeNum ?: 0, null), r == e) { pick = i } }
                }
                val noise by e.noise.flow.collectAsState()
                NoisePanel(noise, liveNote = "Asked every ${e.noise.intervalMs / 1000} s over the cable or Bluetooth. Nothing is sent over the air.")
                val st by e.mcAdmin.flow.collectAsState()
                AdminPanel(st, demo = false,
                    onSelect = { e.mcAdmin.select(it) }, onLogin = { e.mcAdmin.login(it) },
                    onStatus = { e.mcAdmin.requestStatus() }, onTelemetry = { e.mcAdmin.requestTelemetry() },
                    onCli = { c, k -> e.mcAdmin.cli(c, k) })
                // CLI answers arrive in the radio's message inbox: they only show here while this is on (review M2)
                if (st.target != null) McInboxSwitch(e)
            }
        }
    }
}

@Composable
private fun AdminTitle(source: String, demo: Boolean) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            if (!LocalCompact.current) Text("05 / $source", fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("NODE ADMIN", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
        }
        if (demo) GearLamp("SIMULATED", StageInk.tx)
    }
}

@Composable
internal fun GearLamp(label: String, color: Color) {
    if (Field.on) {
        // a lit indicator: a glowing LED beside a stencilled label in a hairline frame
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.background(color.copy(alpha = 0.08f)).border(1.dp, color.copy(alpha = 0.75f)).padding(horizontal = 8.dp, vertical = 3.dp)) {
            Led(color, 8.dp)
            Text(label, style = Condensed, fontSize = 14.sp, letterSpacing = 1.2.sp, color = color, maxLines = 1)
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.border(1.dp, color, RoundedCornerShape(3.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(label, style = Condensed, fontSize = 13.sp, color = color, maxLines = 1)
    }
}

/** An LED: a bright core with a soft halo of its own colour. */
@Composable
internal fun Led(color: Color, size: Dp = 8.dp, lit: Float = 1f) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2
        drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(color.copy(alpha = 0.55f * lit), Color.Transparent), center, r * 1.9f), r * 1.9f)
        drawCircle(color.copy(alpha = 0.35f + 0.65f * lit), r * 0.78f)
        drawCircle(Color.White.copy(alpha = 0.55f * lit), r * 0.28f, center = center + androidx.compose.ui.geometry.Offset(-r * 0.22f, -r * 0.22f))
    }
}

@Composable
internal fun GearPill(label: String, on: Boolean, onClick: () -> Unit) {
    val a = StageInk.rx
    if (Field.on) {
        // a latching panel key: lit bar along its foot when on
        Box(Modifier.heightIn(min = 40.dp).background(if (on) a.copy(alpha = 0.13f) else Color.Black.copy(alpha = 0.18f))
            .border(1.dp, if (on) a.copy(alpha = 0.9f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
            .drawBehind { if (on) drawRect(a, topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - 3.dp.toPx()),
                size = androidx.compose.ui.geometry.Size(size.width, 3.dp.toPx())) }
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center) {
            Text(label.uppercase(), style = Condensed, fontSize = 16.sp, letterSpacing = 1.sp,
                color = if (on) a else MaterialTheme.colorScheme.onSurface, maxLines = 1)
        }
        return
    }
    Box(Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(4.dp)).background(if (on) a.copy(alpha = 0.16f) else Color.Transparent)
        .border(1.dp, if (on) a else Pal.divider, RoundedCornerShape(4.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center) {
        Text(label.uppercase(), style = Condensed, fontSize = 15.sp, color = if (on) a else MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

/** A titled equipment panel: in the Field Edition a recessed instrument panel with an accent rail and corner marks. */
@Composable
internal fun GearPanel(code: String, title: String, right: (@Composable () -> Unit)? = null, foldedSummary: String? = null, body: @Composable ColumnScope.() -> Unit) {
    // foldedSummary != null makes the panel foldable: it starts closed, shows this one line under the title, and opens on a tap.
    // It keeps long pages to about one scroll. A panel without it behaves exactly as before.
    var open by remember { mutableStateOf(foldedSummary == null) }
    val foldable = foldedSummary != null
    val toggle = if (foldable) Modifier.clickable { open = !open } else Modifier
    val chevron: @Composable () -> Unit = { if (foldable) Text(if (open) "▾" else "▸", color = Pal.muted, fontSize = 16.sp) }
    val summaryLine: @Composable () -> Unit = {
        if (foldable && !open) Text(foldedSummary!!, fontSize = 13.sp, color = Pal.muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp))
    }
    if (Field.on) {
        Column(Modifier.fillMaxWidth().fieldPanel()) {
            Row(Modifier.fillMaxWidth().then(toggle).padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = if (foldable && !open) 4.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(code, fontFamily = MonoFamily, fontSize = 11.sp, color = StageInk.rx.copy(alpha = 0.85f),
                    modifier = Modifier.border(1.dp, StageInk.rx.copy(alpha = 0.45f)).padding(horizontal = 4.dp, vertical = 1.dp))
                Text(title, style = Condensed, fontSize = 19.sp, letterSpacing = 1.1.sp, modifier = Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                right?.invoke()
                chevron()
            }
            summaryLine()
            if (open) {
                Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)))
                Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = body)
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth().background(Pal.overlay.copy(alpha = 0.35f), RoundedCornerShape(4.dp))
        .border(1.dp, Pal.divider, RoundedCornerShape(4.dp))) {
        Row(Modifier.fillMaxWidth().then(toggle).background(Pal.divider.copy(alpha = 0.35f)).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(code, fontFamily = MonoFamily, fontSize = 11.sp, color = Pal.muted)
            Text(title, style = Condensed, fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            right?.invoke()
            chevron()
        }
        if (foldable && !open) Column(Modifier.padding(top = 8.dp)) { summaryLine() }
        if (open) Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = body)
    }
}

/** One readout: a small label over a large monospace value (in the Field Edition, on a recessed display). */
@Composable
internal fun GearReadout(label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface, width: Dp = 108.dp) {
    if (Field.on) {
        Column(Modifier.width(width)) {
            Text(label.uppercase(), style = Condensed, fontSize = 12.sp, letterSpacing = 1.2.sp, color = Pal.muted, maxLines = 1)
            Text(value, fontFamily = MonoFamily, fontWeight = FontWeight.Medium, fontSize = 20.sp, color = color, maxLines = 1,
                modifier = Modifier.padding(top = 2.dp).fillMaxWidth().fieldWell().padding(horizontal = 6.dp, vertical = 2.dp))
        }
        return
    }
    Column(Modifier.width(width)) {
        Text(label.uppercase(), style = Condensed, fontSize = 11.sp, color = Pal.muted, maxLines = 1)
        Text(value, fontFamily = MonoFamily, fontSize = 18.sp, color = color, maxLines = 1)
    }
}

// ------------------------------------------------------------------ noise floor

@Composable
private fun NoisePanel(s: NoiseMonitor.State, liveNote: String?) {
    val ready = s.baseline as? NoiseFloor.BaselineState.Ready
    val last = s.samples.lastOrNull { it.valid }
    val above = if (ready != null && last != null) NoiseFloor.aboveBaseline(last, ready.b) else null
    val tone = when { above == null -> MaterialTheme.colorScheme.onSurface; above >= 10 -> Pal.bad; above >= 5 -> Pal.warn; else -> Pal.ok }
    GearPanel("A1", "THIS RADIO · NOISE FLOOR", right = {
        when (s.supported) { true -> GearLamp("LIVE", StageInk.rx); false -> GearLamp("NOT SUPPORTED", Pal.muted); null -> GearLamp("WAITING", Pal.muted) }
    }) {
        if (s.supported == false) {
            Text("This radio's firmware did not answer the stats question, so it can't report its noise floor. Newer MeshCore " +
                "companion firmware does.", fontSize = 13.sp)
            return@GearPanel
        }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearReadout("Noise now", last?.noiseDbm?.let { "$it dBm" } ?: "--", tone)
            GearReadout("Quiet level", ready?.b?.dbm?.let { "${it.toInt()} dBm" } ?: "--")
            GearReadout("Above quiet", above?.let { (if (it >= 0) "+" else "") + it.toInt() + " dB" } ?: "--", tone)
            s.last?.let { GearReadout("Last packet", "${it.lastRssiDbm} dBm") }
        }
        NoiseChart(s.samples, ready?.b?.dbm, Modifier.fillMaxWidth().height(120.dp))
        val words = when (val b = s.baseline) {
            is NoiseFloor.BaselineState.Building -> b.text()
            is NoiseFloor.BaselineState.Ready -> when {
                above == null -> "Waiting for a reading."
                above >= 10 -> "Much noisier than usual for this radio. Something nearby may be transmitting, or a cable or power supply is noisy."
                above >= 5 -> "A little noisier than this radio's usual quiet level."
                else -> "Quiet. This is about this radio's usual level."
            }
            null -> "Waiting for the first reading."
        }
        Text(words, fontSize = 13.sp)
        Text("Compare this radio with itself over time. Different radios read differently, so levels are not compared across radios." +
            (liveNote?.let { " $it" } ?: ""), fontSize = 12.sp, color = Pal.muted)
    }
}

/** Noise readings over time, with the quiet level as a dashed line. */
@Composable
private fun NoiseChart(samples: List<NoiseFloor.Sample>, quiet: Double?, modifier: Modifier) {
    val v = samples.filter { it.valid && it.noiseDbm != null }
    val line = StageInk.rx; val grid = Pal.divider; val q = StageInk.tx
    Box(modifier.background(Color.Black.copy(alpha = if (Pal.dark) 0.35f else 0.05f), RoundedCornerShape(3.dp)).border(1.dp, Pal.divider, RoundedCornerShape(3.dp))) {
        if (v.size < 2) { Text("The chart fills in as readings arrive.", fontSize = 12.sp, color = Pal.muted, modifier = Modifier.align(Alignment.Center)); return@Box }
        val lo = (v.minOf { it.noiseDbm!! } - 3).toFloat(); val hi = (v.maxOf { it.noiseDbm!! } + 3).toFloat()
        val t0 = v.first().ms; val t1 = v.last().ms.coerceAtLeast(t0 + 1)
        Canvas(Modifier.fillMaxSize().padding(8.dp)) {
            fun y(d: Float) = size.height * (1 - (d - lo) / (hi - lo))
            fun x(ms: Long) = size.width * (ms - t0).toFloat() / (t1 - t0)
            for (i in 1..3) drawLine(grid, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), 1f)
            quiet?.let { drawLine(q, Offset(0f, y(it.toFloat())), Offset(size.width, y(it.toFloat())), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))) }
            val p = Path()
            v.forEachIndexed { i, s -> val px = x(s.ms); val py = y(s.noiseDbm!!.toFloat()); if (i == 0) p.moveTo(px, py) else p.lineTo(px, py) }
            drawPath(p, line, style = Stroke(width = 3f))
            drawCircle(line, 5f, Offset(x(v.last().ms), y(v.last().noiseDbm!!.toFloat())))
        }
        Text("${hi.toInt()}", fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp))
        Text("${lo.toInt()} dBm", fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp))
    }
}

// ------------------------------------------------------------------ remote admin

@Composable
private fun AdminPanel(st: McAdminState, demo: Boolean, onSelect: (String) -> Unit, onLogin: (String) -> String?, onStatus: () -> String?,
                       onTelemetry: () -> String?, onCli: (String, String?) -> String?) {
    var err by remember { mutableStateOf<String?>(null) }
    GearPanel("B1", "REMOTE NODE", right = { LoginLamp(st.login) }) {
        if (st.nodes.isEmpty()) {
            Text("Your radio doesn't know any repeaters, room servers or sensors yet. They show up here once your radio has heard " +
                "their advert and added them to its contacts.", fontSize = 13.sp)
            return@GearPanel
        }
        Text("NODE", style = Condensed, fontSize = 11.sp, color = Pal.muted)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            st.nodes.forEach { n -> GearPill((n.name ?: n.keyHex.take(8)) + " · " + n.kind, n.keyHex == st.target?.keyHex) { err = null; onSelect(n.keyHex) } }
        }
        val t = st.target
        if (t == null) { Text("Pick one of your own nodes to log in to it.", fontSize = 13.sp, color = Pal.muted); return@GearPanel }
        Text("Key ${t.keyHex.take(16)}…", fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted)
        if (st.login != McLogin.ADMIN && st.login != McLogin.GUEST) {
            var pw by remember(t.keyHex) { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(pw, { pw = it.take(15) }, label = { Text("Node password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.weight(1f))
                Button(enabled = st.login != McLogin.SENDING, onClick = { err = onLogin(pw) }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Log in") }
            }
            Text("The password is sent to the node once and never saved. Logging in sends one packet over the air.", fontSize = 12.sp, color = Pal.muted)
        }
        StatusBlock(st, onStatus = { err = onStatus() }, onTelemetry = { err = onTelemetry() })
        if (st.login == McLogin.ADMIN) Console(st, demo, onCli = { c, k -> onCli(c, k).also { err = it } })
        st.waiting?.let { Text("Waiting for the answer to $it…", fontSize = 13.sp, color = Pal.warn) }
        (err ?: st.message)?.let { Text(it, fontSize = 13.sp, color = if (err != null) Pal.bad else Pal.muted) }
    }
}

@Composable
private fun LoginLamp(l: McLogin) = when (l) {
    McLogin.ADMIN -> GearLamp("ADMIN", Pal.ok)
    McLogin.GUEST -> GearLamp("GUEST", StageInk.rx)
    McLogin.SENDING -> GearLamp("LOGGING IN", Pal.warn)
    McLogin.FAILED -> GearLamp("REFUSED", Pal.bad)
    McLogin.NONE -> GearLamp("LOGGED OUT", Pal.muted)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusBlock(st: McAdminState, onStatus: () -> Unit, onTelemetry: () -> Unit) {
    val logged = st.login == McLogin.ADMIN || st.login == McLogin.GUEST
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = logged && st.waiting == null, onClick = onStatus, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Ask for status") }
        OutlinedButton(enabled = logged && st.waiting == null, onClick = onTelemetry, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Ask for sensors") }
    }
    st.status?.let { s ->
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val v = s.batteryMv / 1000.0
            GearReadout("Battery", "${(v * 100).toInt() / 100.0} V", if (v < 3.5) Pal.bad else if (v < 3.7) Pal.warn else Pal.ok)
            GearReadout("Up for", uptime(s.uptimeS))
            GearReadout("Its noise", "${s.noiseFloorDbm} dBm")
            GearReadout("Last heard", "${s.lastRssiDbm} dBm")
            s.lastSnrDb?.let { GearReadout("Last SNR", "$it dB") }
            GearReadout("Heard / sent", "${s.packetsReceived} / ${s.packetsSent}", width = 150.dp)
            GearReadout("Air time", "${s.airtimeS / 60} min")
            GearReadout("Queue", "${s.txQueue}", if (s.txQueue > 4) Pal.warn else MaterialTheme.colorScheme.onSurface)
            s.floodDuplicates?.let { GearReadout("Duplicates", "$it") }
        }
    }
    st.telemetry?.let { r ->
        if (r.isEmpty()) Text("The node answered with no sensor readings.", fontSize = 13.sp, color = Pal.muted)
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            r.forEach { GearReadout(it.label, "${it.value} ${it.unit}".trim()) }
        }
    }
}

private fun uptime(s: Long): String { val d = s / 86_400; val h = (s % 86_400) / 3600; val m = (s % 3600) / 60
    return if (d > 0) "${d}d ${h}h" else if (h > 0) "${h}h ${m}m" else "${m}m" }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Console(st: McAdminState, demo: Boolean, onCli: (String, String?) -> String?) {
    var cmd by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<String?>(null) }
    val t = st.target!!
    Text("COMMANDS", style = Condensed, fontSize = 11.sp, color = Pal.muted)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("ver", "clock", "get radio", "get tx", "get repeat", "get advert.interval", "neighbors").forEach { c ->
            OutlinedButton(enabled = st.waiting == null, onClick = { onCli(c, null) }) { Text(c, fontFamily = MonoFamily, fontSize = 12.sp) }
        }
    }
    Column(Modifier.fillMaxWidth().heightIn(min = 120.dp).background(Color.Black.copy(alpha = if (Pal.dark) 0.45f else 0.06f), RoundedCornerShape(3.dp))
        .border(1.dp, Pal.divider, RoundedCornerShape(3.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (st.console.isEmpty()) Text("Answers from the node show here.", fontSize = 12.sp, color = Pal.muted)
        st.console.takeLast(40).forEach { l ->
            Text((if (l.mine) "> " else "") + l.text, fontFamily = MonoFamily, fontSize = 13.sp,
                color = if (l.mine) StageInk.tx else StageInk.rx)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(cmd, { cmd = it.take(120) }, label = { Text("Command") }, singleLine = true, modifier = Modifier.weight(1f),
            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = MonoFamily))
        Button(enabled = cmd.isNotBlank() && st.waiting == null, modifier = Modifier.heightIn(min = Dimens.touch), onClick = {
            when (MeshCoreAdmin.kind(cmd)) {
                "change" -> confirm = cmd.trim()
                else -> if (onCli(cmd, null) == null) cmd = ""
            }
        }) { Text("Send") }
    }
    val k = MeshCoreAdmin.kind(cmd)
    Text(when { cmd.isBlank() -> "Reading commands go straight away. Commands that change the node ask you first. Password, radio, erase and firmware-update commands are not offered."
        k == "read" -> "Reads only."; k == "change" -> "Changes the node: you'll be asked to confirm."; else -> "Not offered here." },
        fontSize = 12.sp, color = if (cmd.isNotBlank() && k == null) Pal.bad else Pal.muted)
    confirm?.let { c ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text("Change ${t.name ?: "this node"}?") },
            text = { Text("Send \"$c\" to ${t.name ?: "the node"} (${t.kind}, key ${t.keyHex.take(8)}). This changes the node itself" +
                (if (c.startsWith("reboot")) " and restarts it, so it is off the air for a moment." else ".") + if (demo) " (Demo: nothing is sent.)" else "") },
            confirmButton = { Button(onClick = { if (onCli(c, t.keyHex) == null) cmd = ""; confirm = null }) { Text("Send to ${t.name ?: "node"}") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}
