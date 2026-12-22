package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import meshsurvey.core.analysis.DualSetup
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioState
import meshsurvey.ui.instruments.Instrument
import meshsurvey.ui.instruments.LinkLamp
import meshsurvey.ui.instruments.RackUnit
import meshsurvey.ui.instruments.RackUnits
import meshsurvey.ui.instruments.RadioRack

/** Whether the Radios tab offers the rack (the Radio rack view is on and Visual detail is not Minimal). */
internal fun rackOffered(model: UiModel) = model.instruments.shown(Instrument.RACK, model.visual.level)

/** One connected radio as a rack unit. Reads the engine's state only. */
@Composable
internal fun rackUnitOf(e: SurveyEngine, id: String, nowMs: Long, more: Boolean): RackUnit {
    val st by e.radioStatus.collectAsState()
    val wanted by e.connectionWanted.collectAsState()
    val m by e.radioMetrics.collectAsState()
    val stats by e.stats.collectAsState()
    val recent by e.recent.collectAsState()
    val health by e.linkHealth.collectAsState()
    val sending = engineSending(e)
    val info = st.info
    val link = when {
        st.state == RadioState.READY -> LinkLamp.READY
        st.state == RadioState.CONNECTING || st.state == RadioState.DOWNLOADING_CONFIG -> LinkLamp.CONNECTING
        st.state == RadioState.FAILED || wanted -> LinkLamp.LOST
        else -> LinkLamp.OFF
    }
    val last = recent.firstOrNull()
    val name = info.myNodeNum?.let { radioName(info.protocol, it, null) } ?: e.radioLabel()
    return RackUnits.of(
        id = id, name = name, model = DualSetup.modelName(info),
        protocol = if (info.protocol == MeshProtocol.MESHCORE) "MESHCORE" else "MESHTASTIC",
        transport = info.linkKind?.label, link = link, sending = sending,
        rxCount = stats.logged, lastRxMs = last?.rxMs, lastRssi = last?.rssi, lastSnr = last?.snr,
        batteryLevel = m?.batteryLevel, voltage = m?.voltage, channelUtilPct = m?.channelUtilPct, airUtilTxPct = m?.airUtilTxPct,
        metricsAtMs = m?.wallMs, firmware = info.firmware, preset = info.preset,
        drops = health.drops, stalls = health.stalls, nowMs = nowMs, more = more,
        note = st.detail.takeIf { st.state == RadioState.FAILED },
    )
}

/**
 * The Radios tab's rack view: every connected radio as a rack unit. A tap chooses the radio the other screens use; the chosen unit
 * shows Details and Disconnect. Nothing here sends anything to a radio.
 */
@Composable
internal fun RackSection(model: UiModel, radios: List<SurveyEngine>, onConnect: () -> Unit) {
    val prefs = model.instruments
    val clockOf = model.engine.clock
    var now by remember { mutableStateOf(clockOf.wallMs()) }
    LaunchedEffect(clockOf) { while (true) { delay(1_000); now = clockOf.wallMs() } }
    val more = prefs.more(model.visual.level)
    val units = radios.mapIndexed { i, e -> key(e) { e to rackUnitOf(e, "${i + 1}", now, more) } }
    val selectedId = units.firstOrNull { it.first === model.engine }?.second?.id
    RadioRack(units.map { it.second }, selectedId, prefs, motion = !model.reducedMotion, nowMs = now,
        onSelect = { u -> units.firstOrNull { it.second.id == u.id }?.first?.let { model.engine = it } },
        onConnect = onConnect.takeIf { radios.size < 4 }) { u ->
        val e = units.firstOrNull { it.second.id == u.id }?.first ?: return@RadioRack
        var details by remember(e) { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { details = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Details") }
            OutlinedButton(onClick = { model.engine = e; model.disconnectSelected() }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Disconnect") }
        }
        if (details) meshsurvey.ui.review.ReceiverDetailDialog(model, e) { details = false }
    }
}

