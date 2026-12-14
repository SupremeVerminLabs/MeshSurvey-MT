package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

/**
 * Field Edition home: favourite tools, then one card per radio (state, battery, channel use, noise, packets), then a short
 * row of what is going on (logging, GPS, chat, sending). Everything here is a summary with a way into the full screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(model: UiModel) {
    val receivers by model.station.receivers.collectAsState()
    // radios that are connected or being connected; an idle, never-connected slot is not a radio yet
    val all = receivers.filter { e -> e.radioStatus.collectAsState().value.state != RadioState.DISCONNECTED || e.connectionWanted.collectAsState().value }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("00 / FIELD EDITION · OVERVIEW", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Pal.muted, maxLines = 1)
                Text("DASHBOARD", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            if (all.any { model.station.isSimulated(it) }) GearLamp("SIMULATED", StageInk.tx)
        }
        Favourites(model)
        val ready = all.filter { it.radioStatus.collectAsState().value.state == RadioState.READY }
        GearPanel("D2", "RADIOS · ${ready.size} OF ${all.size} READY", right = {
            TextButton(onClick = { model.tabRequest = Tab.SETUP }) { Text("Radios") }
        }) {
            if (all.isEmpty()) {
                Text("No radio yet. Connect one in Radios; you can connect up to 4 at once and compare them.", fontSize = 14.sp)
                Button(onClick = { model.connectRequest = true; model.tabRequest = Tab.SETUP }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Connect a radio") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                all.forEach { e -> androidx.compose.runtime.key(e) { RadioCard(model, e) } }
            }
        }
        Activity(model)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Favourites(model: UiModel) {
    model.favouritesVersion // redraw when favourites change
    val (favs, own) = ToolCatalog.favourites(ToolCatalog.parseIds(model.station.store.getMeta("tools_pinned")))
    GearPanel("D1", "FAVOURITES", right = { TextButton(onClick = { model.openTools = true }) { Text("All tools") } }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            favs.forEach { t -> FavouriteTile(t) { openTool(model, t) } }
        }
        if (!own) Text("Suggestions. Mark your own with ☆ Favourite in Tools; they show here and in the side bar.", fontSize = 12.sp, color = Pal.muted)
    }
}

@Composable
private fun FavouriteTile(t: ToolCatalog.Tool, onClick: () -> Unit) {
    val (mark, color) = when (t.air) {
        ToolCatalog.Air.OFFLINE -> "○" to Pal.muted
        ToolCatalog.Air.RX_ONLY -> "◐" to Pal.ok
        ToolCatalog.Air.SENDS -> "▲" to Pal.warn
    }
    Column(Modifier.width(150.dp).heightIn(min = 64.dp).clip(RoundedCornerShape(4.dp)).background(StageInk.rx.copy(alpha = 0.08f))
        .border(1.dp, StageInk.rx.copy(alpha = 0.5f), RoundedCornerShape(4.dp)).clickable(onClickLabel = "Open ${t.name}", onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(t.name.uppercase(), style = Condensed, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("$mark ${t.air.label}", fontSize = 11.sp, color = color)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RadioCard(model: UiModel, e: SurveyEngine) {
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
    Column(Modifier.widthIn(min = 260.dp, max = 380.dp).background(Pal.overlay.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
        .border(1.dp, Pal.divider, RoundedCornerShape(4.dp)).clickable { model.engine = e }.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).background(tone, CircleShape))
            Text((info.myNodeNum?.let { radioName(info.protocol, it, null) } ?: "Radio (connecting)").uppercase(), style = Condensed, fontSize = 16.sp, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(lamp, style = Condensed, fontSize = 12.sp, color = tone)
        }
        info.preset?.let { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Pal.muted) }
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
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Activity(model: UiModel) {
    val fix by model.engine.fix.collectAsState()
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val expTx by model.station.shared.experimentalTx.collectAsState()
    val g = gpsState(fix, model.engine)
    GearPanel("D3", "STATUS") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearReadout("GPS", when (g) {
                meshsurvey.core.status.StatusText.Gps.FRESH, meshsurvey.core.status.StatusText.Gps.FIXED -> "OK"
                meshsurvey.core.status.StatusText.Gps.STALE -> "OLD"; else -> "NONE" },
                if (g == meshsurvey.core.status.StatusText.Gps.MISSING) Pal.bad else if (g == meshsurvey.core.status.StatusText.Gps.STALE) Pal.warn else Pal.ok)
            GearReadout("Sending", if (rxOnly) "RX ONLY" else if (expTx) "ALLOWED" else "BASIC", if (rxOnly) Pal.ok else if (expTx) Pal.warn else MaterialTheme.colorScheme.onSurface)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { model.tabRequest = Tab.MAP; model.openReadiness = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Ready to survey?") }
            OutlinedButton(onClick = { model.tabRequest = Tab.MONITOR }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Live packets") }
        }
    }
}
