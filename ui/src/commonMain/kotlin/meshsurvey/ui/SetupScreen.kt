@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui

import androidx.compose.foundation.clickable
import meshsurvey.core.analysis.DualSetup
import meshsurvey.core.radio.MeshProtocol
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.model.TestRole
import meshsurvey.core.radio.RadioState

/**
 * Setup tab: 1 radios, 2 position, 3 what to do. Everything about connecting lives here so the other tabs stay uncluttered.
 */
@Composable
fun SetupScreen(model: UiModel, onSettings: () -> Unit, onChoose: (Tab, TestRole?) -> Unit) {
    // Astra themes on phones: frames 02–09 (the shell draws the page title, so no RADIOS heading here)
    if (Ax.on && LocalUiVariant.current == UiVariant.ANDROID) { AxRadiosScreen(model, onSettings, onChoose); return }
    var connectOpen by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(model.connectRequest) { if (model.connectRequest) { connectOpen = true; model.connectRequest = false } }
    val radios = activeReceivers(model)
    val fix by model.engine.fix.collectAsState()
    val phone = LocalUiVariant.current == UiVariant.ANDROID
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(if (phone) Dimens.gutter else 8.dp),
        verticalArrangement = Arrangement.spacedBy(if (phone) 12.dp else 8.dp)) {
        // Phone: the Radios tab carries Settings in its header (the status bar shows status only).
        if (phone) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (Field.on) Column(Modifier.weight(1f)) {
                if (!LocalCompact.current) Text("02 / UP TO 4 RADIOS", fontFamily = MonoFamily, fontSize = 11.sp, letterSpacing = 1.sp, color = Pal.muted)
                Text("RADIOS", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
            } else Text("Radios", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            // Phone redesign: how many radios are linked, beside the title
            if (Field.on && radios.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Led(Pal.ok, 9.dp)
                Text("${radios.size} LINKED", style = Condensed, fontSize = 15.sp, letterSpacing = 1.sp, color = Pal.ok)
            }
            // Settings is the gear in the status bar above, so no second Settings button here (every theme)
        }
        if (Field.on && phone) {
            PhoneRadios(model, radios, onConnect = { connectOpen = true })
        } else if (Field.on) {
            FieldRadios(model, radios, onConnect = { connectOpen = true })
        } else Step("1", "Radio") {
            if (rackOffered(model)) RackToggle(model)
            if (rackOffered(model) && model.instruments.radiosAsRack) RackSection(model, radios, onConnect = { connectOpen = true })
            else if (radios.isEmpty()) Text("No radio connected.", fontSize = 13.sp, color = Pal.muted)
            if (!(rackOffered(model) && model.instruments.radiosAsRack)) radios.forEach { e ->
                val st by e.radioStatus.collectAsState()
                val m by e.radioMetrics.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { model.engine = e }) {
                        Text((if (e === model.engine) "▸ " else "") + e.radioLabel() + " · " + radioLabel(st.state) + batteryLabel(m),
                            fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(st.info.preset, st.info.linkKind?.label, st.detail.takeIf { st.state != RadioState.READY })
                            .joinToString(" · "), fontSize = 12.sp, color = Pal.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        ConnectProgressView(st.progress, Modifier.padding(top = 2.dp), compact = true)
                    }
                    TextButton(onClick = { model.engine = e; model.disconnectSelected() }) { Text("Disconnect") }
                }
            }
            if (!(rackOffered(model) && model.instruments.radiosAsRack)) Button(onClick = { connectOpen = true }) { Text(if (radios.isEmpty()) "Connect radio" else "Connect another radio") }
        }
        if (Field.on && phone) {
            PhonePosition(model, fix != null, onSettings)
            PhoneWhatToDo(model, onChoose)
        } else Step("2", "Position") {
            // the same short GPS state as the map pill (off, no permission, location off, waiting, stale, accuracy)
            Text(if (fix != null) gpsShort(model) else gpsShort(model) + ": receptions are logged without a position until a fix arrives.",
                fontSize = if (phone) 15.sp else 13.sp)
            if (model.gpsStatus.isNotBlank() && model.gpsStatus != "GPS off") Text(model.gpsStatus, fontSize = 12.sp, color = Pal.muted, maxLines = 3,
                overflow = TextOverflow.Ellipsis)
            (listOf(RADIO_GPS_OPTION) + model.platform.gpsOptions()).filter { !it.needsManual }.forEach { g ->
                Row(Modifier.fillMaxWidth().clickable { model.startGps(g) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(model.gpsOption?.id == g.id, { model.startGps(g) })
                    Text(g.label, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            TextButton(onClick = onSettings) { Text("Fixed position and more in Settings") }
        }
        if (!(Field.on && phone)) Step("3", "What to do") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = { onChoose(Tab.MAP, null) }) { Text("Just listen") }
                OutlinedButton(onClick = { onChoose(Tab.TEST, TestRole.A_SURVEY) }) { Text("Send tests (A)") }
                OutlinedButton(onClick = { onChoose(Tab.TEST, TestRole.B_REFERENCE) }) { Text("Receive tests (B)") }
            }
            Text("Listening never transmits. Tests are short private messages to one radio whose operator takes part.", fontSize = 12.sp, color = Pal.muted)
        }
        if (!phone) OutlinedButton(onClick = onSettings) { Text("Settings") }
    }
    if (connectOpen) ConnectDialog(model) { connectOpen = false }
}

/** Field Edition: one device card per connected radio, then an empty slot for each place left (up to four radios). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FieldRadios(model: UiModel, radios: List<meshsurvey.core.engine.SurveyEngine>, onConnect: () -> Unit) {
    val max = 4
    GearPanel("R1", "RADIOS · ${radios.size} OF $max CONNECTED", right = { if (rackOffered(model)) RackToggle(model) }) {
        if (rackOffered(model) && model.instruments.radiosAsRack) {
            Text(if (radios.size > 1) "Tap a unit to make it the radio the other screens use." else "Up to $max radios at once, MeshCore and Meshtastic together.",
                fontSize = 13.sp, color = Pal.muted)
            RackSection(model, radios, onConnect)
            return@GearPanel
        }
        Text(if (radios.size > 1) "Tap a card to make it the radio the other screens use."
            else "Up to $max radios at once, MeshCore and Meshtastic together.", fontSize = 13.sp, color = Pal.muted)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = maxWidth < 600.dp
        val cardMod = if (narrow) Modifier.fillMaxWidth() else Modifier
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            radios.forEach { e ->
                androidx.compose.runtime.key(e) {
                    FieldRadioCard(model, e, selected = e === model.engine && radios.size > 1, modifier = cardMod) {
                        // why it failed, right on the card (it used to show only "FAILED")
                        val rs by e.radioStatus.collectAsState()
                        ConnectProgressView(rs.progress, Modifier.widthIn(max = 420.dp), compact = true)
                        val status = meshsurvey.ui.review.receiverStatus(model, e)
                        if (rs.state == RadioState.READY) Text(status.headline, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            color = if (status.kind == meshsurvey.core.review.ReceiverStatus.Kind.RECEIVING) Pal.ok else Pal.warn,
                            modifier = Modifier.widthIn(max = 420.dp))
                        if (rs.state == RadioState.FAILED && rs.detail.isNotBlank())
                            Text(rs.detail, fontSize = 12.sp, color = Pal.bad, modifier = Modifier.widthIn(max = 420.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (e !== model.engine) OutlinedButton(onClick = { model.engine = e }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Use this one") }
                            var details by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                            TextButton(onClick = { details = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Details") }
                            if (details) meshsurvey.ui.review.ReceiverDetailDialog(model, e) { details = false }
                            TextButton(onClick = { model.engine = e; model.disconnectSelected() }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Disconnect") }
                        }
                    }
                }
            }
            // one free place is enough to show; the count says how many more fit
            if (radios.size < max) EmptySlot(radios.isEmpty(), max - radios.size, cardMod, onConnect)
        }
        }
    }
}

/** The next free place for a radio: a dashed outline with a connect button. */
@Composable
private fun EmptySlot(first: Boolean, left: Int, modifier: Modifier, onConnect: () -> Unit) {
    val line = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    Column(modifier.widthIn(min = 280.dp, max = 400.dp).heightIn(min = 120.dp).drawBehind {
            drawRect(line, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx(),
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))))
        }.clickable(onClickLabel = "Connect a radio", onClick = onConnect).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (first) "NO RADIO YET" else "ADD A RADIO", style = Condensed, fontSize = 16.sp, letterSpacing = 1.2.sp, color = Pal.muted)
        Text(if (first) "Bluetooth, USB or network. One radio is enough to start." else "Room for $left more.", fontSize = 13.sp, color = Pal.muted)
        OutlinedButton(onClick = onConnect, modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (first) "Connect a radio" else "Connect another radio") }
    }
}

@Composable
private fun Step(n: String, title: String, content: @Composable () -> Unit) {
    if (Field.on) {
        GearPanel("0$n", title.uppercase()) { content() }
        return
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("$n  $title", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            content()
        }
    }
}

/** Cards or Rack: how the Radios tab shows the connected radios. Saved with the instrument settings. */
@Composable
private fun RackToggle(model: UiModel) {
    val rack = model.instruments.radiosAsRack
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        GearPill("Cards", !rack) { model.saveInstruments(model.instruments.copy(radiosAsRack = false)) }
        GearPill("Rack", rack) { model.saveInstruments(model.instruments.copy(radiosAsRack = true)) }
    }
}

/**
 * Phone redesign (Astra pack 14): Cards / Rack and a Pair key on one line, then one short card per radio: picture, model,
 * protocol and link, a ⋯ menu (use this one, details, disconnect), and a foot line with its state, the latest signal and battery.
 */
@Composable
private fun PhoneRadios(model: UiModel, radios: List<meshsurvey.core.engine.SurveyEngine>, onConnect: () -> Unit) {
    val rackOn = rackOffered(model) && model.instruments.radiosAsRack
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { if (rackOffered(model)) RackToggle(model) }
        OutlinedButton(onClick = onConnect, enabled = radios.size < 4, modifier = Modifier.heightIn(min = Dimens.touch)
            .semantics { contentDescription = "Pair a radio: Bluetooth, USB or network. Up to 4 at once." }) {
            Text("+  PAIR", style = Condensed, fontSize = 16.sp, letterSpacing = 1.sp)
        }
    }
    if (rackOn) { RackSection(model, radios, onConnect); return }
    if (radios.isEmpty()) EmptySlot(true, 4, Modifier.fillMaxWidth(), onConnect)
    radios.forEach { e -> androidx.compose.runtime.key(e) { PhoneRadioCard(model, e, selected = e === model.engine && radios.size > 1) } }
}

@Composable
private fun PhoneRadioCard(model: UiModel, e: meshsurvey.core.engine.SurveyEngine, selected: Boolean) {
    val st by e.radioStatus.collectAsState()
    val m by e.radioMetrics.collectAsState()
    val recent by e.recent.collectAsState()
    val stats by e.stats.collectAsState()
    val noise by e.noise.flow.collectAsState()
    val chat by e.chat.state.collectAsState()
    val info = st.info
    val status = meshsurvey.ui.review.receiverStatus(model, e)
    val receiving = status.kind == meshsurvey.core.review.ReceiverStatus.Kind.RECEIVING
    val (word, tone) = when (st.state) {
        RadioState.READY -> (if (receiving) "RECEIVING" else "STANDBY") to (if (receiving) Pal.ok else Pal.warn)
        RadioState.DISCONNECTED -> "OFF" to Pal.muted
        RadioState.FAILED -> "FAILED" to Pal.bad
        else -> st.state.name.replace('_', ' ') to Pal.warn
    }
    val (pic, art) = radioPicture(model, info)
    val name = DualSetup.modelName(info) ?: art.label
    var menu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().fieldPanel(tone, ticks = false).then(if (selected) Modifier.border(2.dp, StageInk.rx) else Modifier)
        .clickable(onClickLabel = "Use $name on the other screens") { model.engine = e }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            androidx.compose.foundation.layout.Box(Modifier.width(44.dp).height(62.dp).fieldWell(), contentAlignment = Alignment.Center) {
                if (pic != null) androidx.compose.foundation.Image(pic, contentDescription = art.label, contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.padding(4.dp).matchParentSize())
            }
            Column(Modifier.weight(1f)) {
                Text(name.uppercase(), style = Condensed, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(if (info.protocol == MeshProtocol.MESHCORE) "MeshCore" else "Meshtastic", info.linkKind?.label,
                    info.myNodeNum?.let { radioName(info.protocol, it, null) }).joinToString(" · "), fontSize = 14.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            androidx.compose.foundation.layout.Box {
                TextButton(onClick = { menu = true }, modifier = Modifier.heightIn(min = Dimens.touch).semantics { contentDescription = "More for $name" }) {
                    Text("⋯", fontSize = 22.sp)
                }
                androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (e !== model.engine) androidx.compose.material3.DropdownMenuItem(text = { Text("Use this one") }, onClick = { menu = false; model.engine = e })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("Details") }, onClick = { menu = false; details = true })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("Disconnect") }, onClick = { menu = false; model.engine = e; model.disconnectSelected() })
                }
            }
        }
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.divider))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Led(tone, 9.dp, if (st.state == RadioState.READY) 1f else 0.5f)
            Text(word, style = Condensed, fontSize = 14.sp, letterSpacing = 1.sp, color = tone, modifier = Modifier.weight(1f), maxLines = 1)
            recent.firstOrNull()?.rssi?.let { Text("$it dBm", fontFamily = MonoFamily, fontSize = 13.sp) }
            val batt = m?.batteryLevel?.let { if (it > 100) "USB" else "$it %" } ?: m?.voltage?.takeIf { it > 0 }?.let { "${kotlin.math.round(it * 100) / 100} V" }
            if (batt != null) Text("▮ $batt", fontFamily = MonoFamily, fontSize = 13.sp)
        }
        // the rest of what the big card showed, kept short: preset, channel use, packets logged, noise floor
        val n = noise.samples.lastOrNull { it.valid }?.noiseDbm
        Text(listOfNotNull(info.preset, m?.channelUtilPct?.let { "Ch ${it.toInt()} %" }, "Logged ${stats.logged}",
            n?.takeIf { info.protocol == MeshProtocol.MESHCORE }?.let { "Noise $it dBm" }).joinToString(" · "),
            fontFamily = MonoFamily, fontSize = 11.sp, color = Pal.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        ConnectProgressView(st.progress, Modifier.fillMaxWidth(), compact = true)
        if (st.state == RadioState.READY && !receiving) Text(status.headline, fontSize = 12.sp, color = Pal.warn)
        if (st.state == RadioState.FAILED && st.detail.isNotBlank()) Text(st.detail, fontSize = 12.sp, color = Pal.bad)
        val unread = chat.unread.values.sum()
        if (unread > 0) TextButton(onClick = { model.engine = e; model.tabRequest = Tab.CHAT }) { Text("$unread new message" + if (unread == 1) "" else "s") }
        (noise.baseline as? meshsurvey.core.radio.NoiseFloor.BaselineState.Ready)?.let { b ->
            val above = noise.samples.lastOrNull { it.valid }?.let { meshsurvey.core.radio.NoiseFloor.aboveBaseline(it, b.b) }
            if (above != null && above >= 10) Text("Much noisier than usual right now.", fontSize = 12.sp, color = Pal.bad)
        }
    }
    if (details) meshsurvey.ui.review.ReceiverDetailDialog(model, e) { details = false }
}

/** Phone: where the position comes from as one row; a tap opens the choices (the same ones the big card listed). */
@Composable
private fun PhonePosition(model: UiModel, hasFix: Boolean, onSettings: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    PhoneSection("Position")
    PhoneListCard {
        PhoneRow(model.gpsOption?.label ?: "Position", if (hasFix) gpsShort(model) else gpsShort(model) + ": logged without a position until a fix arrives",
            onClick = { open = !open }, clickLabel = if (open) "Hide position choices" else "Choose where the position comes from", lead = { PhoneGlyph("◎") })
        if (open) {
            PhoneRowDivider()
            Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                if (model.gpsStatus.isNotBlank() && model.gpsStatus != "GPS off") Text(model.gpsStatus, fontSize = 12.sp, color = Pal.muted, maxLines = 3,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp))
                (listOf(RADIO_GPS_OPTION) + model.platform.gpsOptions()).filter { !it.needsManual }.forEach { g ->
                    Row(Modifier.fillMaxWidth().heightIn(min = Dimens.touch).clickable { model.startGps(g) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(model.gpsOption?.id == g.id, { model.startGps(g) })
                        Text(g.label, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(onClick = onSettings) { Text("Fixed position and more in Settings") }
            }
        }
    }
}

/** Phone: what to do next as a short list. Listening comes first; the two test roles say who takes part. */
@Composable
private fun PhoneWhatToDo(model: UiModel, onChoose: (Tab, TestRole?) -> Unit) {
    PhoneSection("What to do")
    PhoneListCard {
        PhoneRow("Open live map", "Just listen · nothing is sent", onClick = { onChoose(Tab.MAP, null) }, lead = { PhoneGlyph("▦") })
        PhoneRowDivider()
        PhoneRow("Compare radios", "Match packets across receivers", onClick = { model.tabRequest = Tab.DUAL }, lead = { PhoneGlyph("▥") })
        PhoneRowDivider()
        PhoneRow("Send tests (A)", "Short private messages to one radio whose operator takes part", onClick = { onChoose(Tab.TEST, TestRole.A_SURVEY) }, lead = { PhoneGlyph("▲") })
        PhoneRowDivider()
        PhoneRow("Receive tests (B)", "Answer the tests the other operator sends", onClick = { onChoose(Tab.TEST, TestRole.B_REFERENCE) }, lead = { PhoneGlyph("▼") })
    }
}
