package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import meshsurvey.core.model.Fix
import meshsurvey.core.radio.RadioState
import meshsurvey.ui.instruments.Hud
import meshsurvey.ui.instruments.HudChooser
import meshsurvey.ui.instruments.HudInput
import meshsurvey.ui.instruments.HudView
import meshsurvey.ui.instruments.Instrument
import meshsurvey.ui.instruments.Recording

/** Whether the Live tab offers the HUD (its switch is on and Visual detail is not Minimal). */
internal fun hudOffered(model: UiModel) = model.instruments.shown(Instrument.HUD, model.visual.level)

/**
 * The survey heads-up display, full screen. Reads the position, the compass, the radios and whether packets are being logged; it
 * changes nothing but its own settings (readouts, sunlight look, units).
 */
@Composable
internal fun HudScreen(model: UiModel, onClose: () -> Unit) {
    val engine = model.engine
    val fix by engine.fix.collectAsState()
    val receivers by model.station.receivers.collectAsState()
    // the compass runs only while the app is started (Home or screen off stops it)
    val started by rememberAppStarted()
    val compass by produceState<Float?>(null, model.platform, started) { if (started) model.platform.compassHeadings()?.collect { value = it } }
    var now by remember { mutableStateOf(engine.clock.wallMs()) }
    LaunchedEffect(engine) { while (true) { delay(1_000); now = engine.clock.wallMs() } }

    // speed and course from the GPS track: measured between fixes at least a few metres apart
    var anchor by remember { mutableStateOf<Fix?>(null) }
    var motion by remember { mutableStateOf<Pair<Double?, Double?>>(null to null) }
    LaunchedEffect(fix) {
        val f = fix ?: return@LaunchedEffect
        val a = anchor
        if (a == null || f.wallMs <= a.wallMs || f.wallMs - a.wallMs > Hud.MAX_GAP_MS) { anchor = f; motion = null to null; return@LaunchedEffect }
        val m = Hud.motion(a, f)
        if ((m.first ?: 0.0) > 0.0) { motion = m; anchor = f }
        else if (f.wallMs - a.wallMs > 10_000) { motion = 0.0 to null; anchor = f }
    }

    var ready = 0; var total = 0; var anyPaused = false
    val seen = HashSet<Pair<Long, Long>>()
    var last: meshsurvey.core.model.Observation? = null
    receivers.forEach { e -> key(e) {
        val st by e.radioStatus.collectAsState()
        val wanted by e.connectionWanted.collectAsState()
        val paused by e.capturePaused.collectAsState()
        val recent by e.recent.collectAsState()
        if (st.state != RadioState.DISCONNECTED || wanted) total++
        if (st.state == RadioState.READY) { ready++; if (paused) anyPaused = true }
        recent.forEach { o -> if (now - o.rxMs in 0 until 60_000) seen += o.fromNode to o.packetId }
        recent.firstOrNull()?.let { o -> if (last == null || o.rxMs > last!!.rxMs) last = o }
    } }
    val prefs = model.instruments
    val input = HudInput(
        // the compass turns magnetic into true north only once it has a position for the declination
        compassDeg = compass?.toDouble(), compassMagnetic = fix == null, courseDeg = motion.second, speedMps = motion.first,
        altitudeM = fix?.altitudeM, accuracyM = fix?.accuracyM, fixAgeMs = fix?.let { now - it.wallMs },
        radiosReady = ready, radiosTotal = total, packetsLastMin = seen.size, lastRssi = last?.rssi, lastSnr = last?.snr,
        recording = when { ready == 0 -> Recording.OFF; anyPaused -> Recording.PAUSED; else -> Recording.ON },
        imperial = prefs.hudImperial,
    )
    var choosing by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val bg = if (prefs.hudSunlight) androidx.compose.ui.graphics.Color.White else MaterialTheme.colorScheme.background
        Column(Modifier.fillMaxSize().background(bg).verticalScroll(rememberScrollState()).padding(8.dp).testTag("hud.screen"),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("SURVEY HUD", style = Condensed, fontSize = 22.sp, letterSpacing = 1.4.sp,
                    color = if (prefs.hudSunlight) androidx.compose.ui.graphics.Color.Black else MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch).testTag("hud.close")) { Text("Close") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(prefs.hudSunlight, { model.saveInstruments(prefs.copy(hudSunlight = !prefs.hudSunlight)) }, { Text("Sunlight") },
                    Modifier.heightIn(min = Dimens.touch).testTag("hud.sunlight"))
                FilterChip(prefs.hudImperial, { model.saveInstruments(prefs.copy(hudImperial = !prefs.hudImperial)) }, { Text("Feet and mph") },
                    Modifier.heightIn(min = Dimens.touch).testTag("hud.imperial"))
                TextButton(onClick = { choosing = !choosing }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (choosing) "Done" else "Readouts") }
            }
            if (choosing) HudChooser(prefs) { model.saveInstruments(it) }
            HudView(input, prefs, prefs.hudSunlight, MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.onSurface, Pal.muted,
                StageInk.rx, Pal.bad)
        }
    }
}
