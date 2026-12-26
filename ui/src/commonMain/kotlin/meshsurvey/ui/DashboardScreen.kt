package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.NoiseFloor
import meshsurvey.core.radio.RadioState
import meshsurvey.core.toolkit.ToolCatalog
import meshsurvey.core.analysis.DualSetup
import kotlin.math.roundToInt

/**
 * Field Edition home: favourite tools, then one card per radio (state, battery, channel use, noise, packets), then a short
 * row of what is going on (logging, GPS, chat, sending). Everything here is a summary with a way into the full screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(model: UiModel) {
    // Astra frame 01 on a phone in the Standard and Bright sun themes (AstraHome.kt); other themes and desktop keep this page
    if (Ax.on && LocalUiVariant.current == UiVariant.ANDROID) { AxHome(model); return }
    val receivers by model.station.receivers.collectAsState()
    // radios that are connected or being connected; an idle, never-connected slot is not a radio yet
    val all = receivers.filter { e -> e.radioStatus.collectAsState().value.state != RadioState.DISCONNECTED || e.connectionWanted.collectAsState().value }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val phone = LocalUiVariant.current == UiVariant.ANDROID
        // Phone redesign: the status bar above already names the screen, so a phone shows only the Simulated lamp here
        if (phone) { if (all.any { model.station.isSimulated(it) }) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { GearLamp("SIMULATED", StageInk.tx) } }
        else Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                if (!LocalCompact.current) Text("00 / FIELD EDITION · OVERVIEW", fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted, maxLines = 1)
                Text("DASHBOARD", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            if (all.any { model.station.isSimulated(it) }) GearLamp("SIMULATED", StageInk.tx)
        }
        Instruments(all)
        // Phone redesign (Astra pack 14): one big Start survey key. Logging is passive and starts by itself with a radio and a
        // position, so the key opens the map with the ready check; nothing is sent.
        if (phone) Button(onClick = { model.tabRequest = Tab.MAP; model.openReadiness = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).semantics { contentDescription = "Start survey: open the map and check you're ready. Passive; nothing is sent." }) {
            Text("▷  START SURVEY", style = Condensed, fontSize = 22.sp, letterSpacing = 1.5.sp)
        }
        Favourites(model, phone)
        if (phone) { PhoneRadiosReady(model, all); PhoneLastSurvey(model) } else DesktopRadiosAndStatus(model, all)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopRadiosAndStatus(model: UiModel, all: List<SurveyEngine>) {
        val ready = all.filter { it.radioStatus.collectAsState().value.state == RadioState.READY }
        GearPanel("D2", "RADIOS · ${ready.size} OF ${all.size} READY", right = {
            TextButton(onClick = { model.tabRequest = Tab.SETUP }) { Text("Radios") }
        }) {
            if (all.isEmpty()) {
                Text("No radio yet. Connect one in Radios; you can connect up to 4 at once and compare them.", fontSize = 14.sp)
                Button(onClick = { model.connectRequest = true; model.tabRequest = Tab.SETUP }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Connect a radio") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                all.forEach { e -> androidx.compose.runtime.key(e) { FieldRadioCard(model, e) } }
            }
        }
        Activity(model)
}

/**
 * Live instruments across every connected radio: packets in the latest minute heard, best SNR of the latest packet,
 * busiest channel, lowest battery and (MeshCore) the noise floor; then packets per 10 s over the latest five minutes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Instruments(all: List<SurveyEngine>) {
    val recents = all.map { it.recent.collectAsState().value }
    val metrics = all.map { it.radioMetrics.collectAsState().value }
    val noises = all.map { it.noise.flow.collectAsState().value }
    val obs = recents.flatten()
    val newest = obs.maxOfOrNull { it.rxMs }
    val perMin = newest?.let { n -> obs.count { it.rxMs > n - 60_000 } }
    val bestSnr = recents.mapNotNull { r -> r.firstOrNull()?.snr }.maxOrNull()
    val chan = metrics.mapNotNull { it?.channelUtilPct }.maxOrNull()
    val batt = metrics.mapNotNull { it?.batteryLevel?.takeIf { b -> b in 0..100 } }.minOrNull()
    val noise = noises.mapNotNull { n -> n.samples.lastOrNull { it.valid }?.noiseDbm }.minOrNull()
    val buckets = newest?.let { n -> (29 downTo 0).map { k -> obs.count { it.rxMs <= n - k * 10_000L && it.rxMs > n - (k + 1) * 10_000L } } }.orEmpty()
    if (LocalUiVariant.current == UiVariant.ANDROID) {
        // Phone redesign (Astra pack 14): four small dials in one framed strip, no heading and no bar chart (Live packets has
        // the chart). The third dial is channel use, or the noise floor when only MeshCore radios report (they have no channel use).
        val showNoise = chan == null && noise != null
        Box(Modifier.fillMaxWidth().fieldPanel(ticks = false).padding(horizontal = 6.dp, vertical = 8.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gap = 4.dp
                val w = (maxWidth - gap * 3 - 2.dp) / 4
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    InstrumentGauge("Pkt/min", perMin?.toFloat(), 0f, 30f, perMin?.toString(), "PKT", modifier = Modifier.width(w), majors = 6)
                    InstrumentGauge("Best SNR", bestSnr?.toFloat(), -20f, 12f, bestSnr?.let { (if (it > 0) "+" else "") + ((it * 10).roundToInt() / 10.0) }, "dB",
                        listOf(GaugeZone(-20f, -10f, Pal.bad), GaugeZone(-10f, -2f, Pal.warn), GaugeZone(-2f, 12f, Pal.ok)), Modifier.width(w), majors = 8)
                    if (showNoise) InstrumentGauge("Noise", noise?.toFloat(), -130f, -80f, noise?.toString(), "dBm",
                        listOf(GaugeZone(-130f, -110f, Pal.ok), GaugeZone(-110f, -95f, Pal.warn), GaugeZone(-95f, -80f, Pal.bad)), Modifier.width(w))
                    else InstrumentGauge("Ch. use", chan?.toFloat(), 0f, 100f, chan?.toInt()?.toString(), "%",
                        listOf(GaugeZone(0f, 25f, Pal.ok), GaugeZone(25f, 50f, Pal.warn), GaugeZone(50f, 100f, Pal.bad)), Modifier.width(w))
                    InstrumentGauge("Battery", batt?.toFloat(), 0f, 100f, batt?.toString(), "%",
                        listOf(GaugeZone(0f, 20f, Pal.bad), GaugeZone(20f, 40f, Pal.warn), GaugeZone(40f, 100f, Pal.ok)), Modifier.width(w))
                }
            }
        }
        return
    }
    GearPanel("D0", "INSTRUMENTS · ${all.size} RADIO" + if (all.size == 1) "" else "S") {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Phone redesign: a phone shows one compact row of small dials (short labels) so Favourites and Radios fit on the
            // first screen; wider screens keep a row of four or five (a little slack so rounding never wraps a dial)
            val small = maxWidth < 560.dp
            val perRow = if (maxWidth >= 900.dp) 5 else 4
            val gap = if (small) 6.dp else 12.dp
            val w = (maxWidth - gap * (perRow - 1) - 2.dp) / perRow
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                InstrumentGauge(if (small) "Pkt/min" else "Packets / min", perMin?.toFloat(), 0f, 30f, perMin?.toString(), "PKT", modifier = Modifier.width(w), majors = 6)
                InstrumentGauge(if (small) "SNR" else "Best SNR", bestSnr?.toFloat(), -20f, 12f, bestSnr?.let { (if (it > 0) "+" else "") + ((it * 10).roundToInt() / 10.0) }, "dB",
                    listOf(GaugeZone(-20f, -10f, Pal.bad), GaugeZone(-10f, -2f, Pal.warn), GaugeZone(-2f, 12f, Pal.ok)), Modifier.width(w), majors = 8)
                InstrumentGauge(if (small) "Channel" else "Channel use", chan?.toFloat(), 0f, 100f, chan?.toInt()?.toString(), "%",
                    listOf(GaugeZone(0f, 25f, Pal.ok), GaugeZone(25f, 50f, Pal.warn), GaugeZone(50f, 100f, Pal.bad)), Modifier.width(w))
                InstrumentGauge(if (small) "Battery" else "Lowest battery", batt?.toFloat(), 0f, 100f, batt?.toString(), "%",
                    listOf(GaugeZone(0f, 20f, Pal.bad), GaugeZone(20f, 40f, Pal.warn), GaugeZone(40f, 100f, Pal.ok)), Modifier.width(w))
                if (noise != null || all.any { it.radioStatus.collectAsState().value.info.protocol == MeshProtocol.MESHCORE })
                    InstrumentGauge(if (small) "Noise" else "Noise floor", noise?.toFloat(), -130f, -80f, noise?.toString(), "dBm",
                        listOf(GaugeZone(-130f, -110f, Pal.ok), GaugeZone(-110f, -95f, Pal.warn), GaugeZone(-95f, -80f, Pal.bad)), Modifier.width(w))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("PACKETS PER 10 s · LATEST 5 MIN HEARD", fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted, modifier = Modifier.weight(1f), maxLines = 1)
            Text(buckets.lastOrNull()?.let { "NOW $it" } ?: "", fontFamily = MonoFamily, fontSize = 10.sp, color = StageInk.rx, maxLines = 1)
        }
        ActivityBars(buckets, StageInk.rx, Modifier.fillMaxWidth().height(44.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Favourites(model: UiModel, phone: Boolean = false) {
    model.favouritesVersion // redraw when favourites change
    val (favs, own) = ToolCatalog.favourites(ToolCatalog.parseIds(model.station.store.getMeta("tools_pinned")))
    if (phone) {
        // Phone redesign: two big tiles to a row, icon and name; a tool that sends keeps its Sends badge
        PhoneSection("Favourites", "Edit") { model.openTools = true }
        favs.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { t -> PhoneFavouriteTile(t, Modifier.weight(1f)) { openTool(model, t) } }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
        if (!own) Text("Suggestions. Star your own in Tools.", fontSize = 12.sp, color = Pal.muted)
        return
    }
    GearPanel("D1", "FAVOURITES", right = { TextButton(onClick = { model.openTools = true }) { Text("All tools") } }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            favs.forEach { t -> FavouriteTile(t) { openTool(model, t) } }
        }
        if (!own) Text("Suggestions. Mark your own with Favourite in Tools; they show here and in the side bar.", fontSize = 12.sp, color = Pal.muted)
    }
}

@Composable
private fun FavouriteTile(t: ToolCatalog.Tool, onClick: () -> Unit) {
    Column(Modifier.width(150.dp).heightIn(min = 64.dp).clip(RoundedCornerShape(4.dp)).background(StageInk.rx.copy(alpha = 0.08f))
        .border(1.dp, StageInk.rx.copy(alpha = 0.5f), RoundedCornerShape(4.dp)).clickable(onClickLabel = "Open ${t.name}", onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FieldIcon(t.id, size = 20.dp, tint = StageInk.rx)
            Text(t.name.uppercase(), style = Condensed, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        AirBadge(t.air, 11.sp)
    }
}

/**
 * A radio as a device card: its picture (the one picked on Compare, else from its model) on a small lit stage, a status
 * light, model and protocol, preset, live readouts, and [extra] at the foot (used by Radios for its buttons).
 */
/** A radio's picture: the one picked on Compare (or the user's own photo), else the one for its model. */
@Composable
internal fun radioPicture(model: UiModel, info: meshsurvey.core.radio.RadioInfo): Pair<androidx.compose.ui.graphics.ImageBitmap?, DeviceArt> {
    val node = info.myNodeNum
    val choice = node?.let { model.station.store.getMeta("compareArt:" + it.toString(16)) }
    val photo = node?.let { model.station.store.getMeta("comparePhoto:" + it.toString(16)) }
    val art = DeviceArt.resolve(choice, info.hwModel)
    return (rememberPhoto(if (choice == ArtPick.PHOTO) photo else null) ?: rememberDeviceArt(art)) to art
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FieldRadioCard(model: UiModel, e: SurveyEngine, selected: Boolean = false, modifier: Modifier = Modifier, extra: @Composable () -> Unit = {}) {
    val st by e.radioStatus.collectAsState()
    val m by e.radioMetrics.collectAsState()
    val stats by e.stats.collectAsState()
    val noise by e.noise.flow.collectAsState()
    val chat by e.chat.state.collectAsState()
    val info = st.info
    val (lamp, tone) = when (st.state) {
        RadioState.READY -> "READY" to Pal.ok
        RadioState.DISCONNECTED -> "OFF" to Pal.muted
        else -> st.state.name.replace('_', ' ') to Pal.warn
    }
    val (pic, art) = radioPicture(model, info)
    val shell = if (Field.on) Modifier.fieldPanel(tone) else Modifier.background(Pal.overlay.copy(alpha = 0.5f), RoundedCornerShape(4.dp)).border(1.dp, Pal.divider, RoundedCornerShape(4.dp))
    Row(modifier.widthIn(min = 280.dp, max = 400.dp).then(shell).then(if (selected) Modifier.border(2.dp, StageInk.rx) else Modifier).clickable { model.engine = e }.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    // the radio itself: its picture (the one picked on Compare, else from its model) on a small lit stage
    Box(Modifier.width(78.dp).height(118.dp).fieldWell(), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(tone.copy(alpha = 0.22f), Color.Transparent), center, size.minDimension * 0.7f), size.minDimension * 0.7f)
            cornerTicks(tone.copy(alpha = 0.5f), len = 6.dp.toPx())
        }
        if (pic != null) androidx.compose.foundation.Image(pic, contentDescription = art.label, contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            modifier = Modifier.padding(6.dp).matchParentSize())
        else Text(art.label.uppercase(), style = Condensed, fontSize = 11.sp, color = Pal.muted)
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Led(tone, 10.dp, if (st.state == RadioState.READY) 1f else 0.5f)
            Text((info.myNodeNum?.let { radioName(info.protocol, it, null) } ?: "Radio (connecting)").uppercase(), style = Condensed, fontSize = 17.sp, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(lamp, style = Condensed, fontSize = 12.sp, color = tone)
        }
        Text((DualSetup.modelName(info) ?: art.label) + " · " + info.protocol.tag.uppercase(), fontFamily = MonoFamily, fontSize = 11.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        info.preset?.let { Text(it, fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val batt = m?.batteryLevel?.let { if (it > 100) "USB" else "$it %" } ?: m?.voltage?.takeIf { it > 0 }?.let { "${kotlin.math.round(it * 100) / 100} V" }
            GearReadout("Battery", batt ?: "--", width = 72.dp)
            GearReadout("Channel", m?.channelUtilPct?.let { "${it.toInt()} %" } ?: "--", width = 72.dp)
            GearReadout("Logged", "${stats.logged}", width = 72.dp)
            if (info.protocol == MeshProtocol.MESHCORE) {
                val n = noise.samples.lastOrNull { it.valid }?.noiseDbm
                GearReadout("Noise", n?.let { "$it" } ?: "--", width = 72.dp)
            }
        }
        val unread = chat.unread.values.sum()
        if (unread > 0) TextButton(onClick = { model.engine = e; model.tabRequest = Tab.CHAT }) { Text("$unread new message" + if (unread == 1) "" else "s") }
        (noise.baseline as? NoiseFloor.BaselineState.Ready)?.let { b ->
            val last = noise.samples.lastOrNull { it.valid }
            val above = last?.let { NoiseFloor.aboveBaseline(it, b.b) }
            if (above != null && above >= 10) Text("Much noisier than usual right now.", fontSize = 12.sp, color = Pal.bad)
        }
        extra()
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Activity(model: UiModel) {
    val fix by model.engine.fix.collectAsState()
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val g = gpsState(fix, model.engine)
    GearPanel("D3", "STATUS") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearReadout("GPS", when (g) {
                meshsurvey.core.status.StatusText.Gps.FRESH, meshsurvey.core.status.StatusText.Gps.FIXED -> "OK"
                meshsurvey.core.status.StatusText.Gps.STALE -> "OLD"; else -> "NONE" },
                if (g == meshsurvey.core.status.StatusText.Gps.MISSING) Pal.bad else if (g == meshsurvey.core.status.StatusText.Gps.STALE) Pal.warn else Pal.ok)
            GearReadout("Sending", if (rxOnly) "RX ONLY" else "ALLOWED", if (rxOnly) Pal.ok else MaterialTheme.colorScheme.onSurface)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { model.tabRequest = Tab.MAP; model.openReadiness = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Ready to survey?") }
            OutlinedButton(onClick = { model.tabRequest = Tab.MONITOR }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Live packets") }
            // Past surveys left the bottom bar (phone redesign); it opens from here and from Tools
            OutlinedButton(onClick = { model.tabRequest = Tab.HISTORY }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Past surveys") }
        }
    }
}

@Composable
private fun PhoneFavouriteTile(t: ToolCatalog.Tool, modifier: Modifier, onClick: () -> Unit) {
    Row(modifier.heightIn(min = 60.dp).fieldPanel(ticks = false).clickable(onClickLabel = "Open ${t.name}", onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FieldIcon(t.id, size = 22.dp, tint = StageInk.rx)
        Column(Modifier.weight(1f)) {
            Text(t.name.uppercase(), style = Condensed, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (t.air == ToolCatalog.Air.SENDS) AirBadge(t.air, 11.sp)
        }
    }
}

/** Phone Home: the connected radios as rows (model, protocol and link, state); a tap makes it the radio in use and opens Radios. */
@Composable
private fun PhoneRadiosReady(model: UiModel, all: List<SurveyEngine>) {
    PhoneSection("Radios ready", "Manage") { model.tabRequest = Tab.SETUP }
    PhoneListCard {
        if (all.isEmpty()) PhoneRow("Connect a radio", "Bluetooth, USB or network; up to 4 at once", onClick = { model.connectRequest = true; model.tabRequest = Tab.SETUP },
            lead = { PhoneGlyph("+") })
        all.forEachIndexed { i, e ->
            androidx.compose.runtime.key(e) {
                if (i > 0) PhoneRowDivider()
                val st by e.radioStatus.collectAsState()
                val info = st.info
                val state = when (st.state) {
                    RadioState.READY -> if (meshsurvey.ui.review.receiverStatus(model, e).kind == meshsurvey.core.review.ReceiverStatus.Kind.RECEIVING) "Receiving" else "Standby"
                    RadioState.DISCONNECTED -> "Off"
                    else -> st.state.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
                }
                val name = DualSetup.modelName(info) ?: info.myNodeNum?.let { radioName(info.protocol, it, null) } ?: "Radio"
                PhoneRow(name, listOfNotNull(if (info.protocol == MeshProtocol.MESHCORE) "MeshCore" else "Meshtastic", info.linkKind?.label, state).joinToString(" · "),
                    onClick = { model.engine = e; model.tabRequest = Tab.SETUP }, clickLabel = "Open $name in Radios",
                    lead = { Led(if (st.state == RadioState.READY) Pal.ok else if (st.state == RadioState.DISCONNECTED) Pal.muted else Pal.warn, 10.dp) })
            }
        }
    }
}

/** Phone Home: the latest survey (when it started, preset, how long) with Past surveys beside the heading. */
@Composable
private fun PhoneLastSurvey(model: UiModel) {
    val store = model.station.store
    val last = androidx.compose.runtime.remember(model.engine) { runCatching { store.sessions().firstOrNull() }.getOrNull() }
    PhoneSection("Last survey", "Past surveys") { model.tabRequest = Tab.HISTORY }
    PhoneListCard {
        if (last == null) PhoneRow("No surveys yet", "Start one above; each survey is kept here", lead = { PhoneGlyph("◎") })
        else {
            val mins = ((last.endedMs ?: model.engine.clock.wallMs()) - last.startedMs).coerceAtLeast(0) / 60_000
            val length = if (mins >= 60) "${mins / 60} h ${mins % 60} min" else "$mins min"
            PhoneRow(model.platform.formatDateTime(last.startedMs), listOfNotNull(last.preset, if (last.endedMs == null) "still logging" else length).joinToString(" · "),
                onClick = { model.tabRequest = Tab.HISTORY }, clickLabel = "Open past surveys", lead = { PhoneGlyph("◎") })
        }
    }
}
