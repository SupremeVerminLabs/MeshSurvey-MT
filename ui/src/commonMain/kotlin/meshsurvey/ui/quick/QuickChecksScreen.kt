package meshsurvey.ui.quick

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.isActive
import meshsurvey.ui.FirstOrbit
import meshsurvey.ui.Pal
import meshsurvey.ui.network.Link
import meshsurvey.ui.network.NetData
import meshsurvey.ui.network.NetUi
import meshsurvey.ui.network.Network
import meshsurvey.ui.network.NetworkDemo
import meshsurvey.ui.network.NetworkView
import meshsurvey.ui.studies.OutageStudy
import meshsurvey.ui.studies.RidgeStudy
import meshsurvey.ui.studies.SkylineStudy
import meshsurvey.ui.studies.SplitStudy
import meshsurvey.ui.studies.StudySamples
import meshsurvey.ui.studies.TrailStrip
import meshsurvey.ui.studies.WaterfallStudy
import meshsurvey.ui.studies.WinterSunStudy
import kotlin.math.roundToInt

/** Made-up network for the Galaxy checks: the demo's measured links, plus its other links drawn as hop-count guesses. */
object QuickSamples {
    /** [guessHops] as [meshsurvey.ui.network.Settings.guessHops]: 0 none, 1 only guesses touching a direct neighbour, more for all. */
    fun galaxy(guessHops: Int): NetData {
        val demo = NetworkDemo.network
        val anchor = NetworkDemo.PINE_RIDGE
        val measured = demo.links.filter { it.trace }
        val direct = measured.filter { it.touches(anchor) }.flatMap { listOf(it.id.from, it.id.to) }.toSet() - anchor
        val guesses = demo.links.filter { !it.trace }.map { it.copy(guessed = true, packets = null, snr = null, rssi = null) }
            .filter { guessHops > 1 || (guessHops == 1 && (it.id.from in direct || it.id.to in direct)) }
        return NetData.demo().copy(network = Network(demo.nodes, measured + guesses), canFill = true,
            note = "Sample network for a quick check. Dashed grey links stand for guesses from hop counts.")
    }
}

/**
 * Settings > Quick checks, the whole page. Each check shows a frame drawn from sample data, one line of what to look for, and
 * two big buttons. Looks right moves on at once; Something's off asks for an optional note first. The device lines are filled
 * in from what the app knows. Nothing here reaches a radio, the network or a file.
 */
@Composable
fun QuickChecksPage(
    build: String,
    platform: String,
    reducedMotion: Boolean,
    phone: Boolean,
    saved: List<QuickChecks.Result>,
    onSave: (QuickChecks.Result) -> Unit,
    now: () -> Long,
    onCopy: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var index by remember { mutableIntStateOf(QuickChecks.all.indexOfFirst { QuickChecks.latest(saved, it.id, build) == null }.takeIf { it >= 0 } ?: 0) }
    var summary by remember { mutableStateOf(QuickChecks.done(saved, build) == QuickChecks.all.size) }
    var noting by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    var fps by remember { mutableStateOf<Int?>(null) }
    // The frame rate this screen reaches while a check is up: frames counted over each second, the last full second kept.
    LaunchedEffect(index, summary) {
        fps = null
        if (summary) return@LaunchedEffect
        var n = 0
        var t0 = withFrameNanos { it }
        while (isActive) {
            val t = withFrameNanos { it }
            n++
            if (t - t0 >= 1_000_000_000L) { fps = (n * 1e9 / (t - t0)).roundToInt(); n = 0; t0 = t }
        }
    }
    fun vote(v: QuickChecks.Verdict) {
        val c = QuickChecks.all[index]
        onSave(QuickChecks.Result(c.id, v, if (v == QuickChecks.Verdict.OFF) note.trim() else "", build, now(), fps))
        noting = false; note = ""
        if (index + 1 < QuickChecks.all.size) index++ else summary = true
    }

    Surface(modifier.fillMaxSize().testTag("quickChecks"), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val device = QuickChecks.Device(build, platform, maxWidth.value.roundToInt(), maxHeight.value.roundToInt(), reducedMotion)
            Column(Modifier.fillMaxSize().padding(horizontal = if (phone) 12.dp else 20.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Quick checks", style = MaterialTheme.typography.titleLarge)
                        Text("Sample data only. Nothing here touches a radio.", fontSize = 12.sp, color = Ink.muted)
                    }
                    if (!summary) TextButton({ summary = true; noting = false }, Modifier.heightIn(min = 48.dp).testTag("qc.results")) { Text("Results") }
                    TextButton(onClose, Modifier.heightIn(min = 48.dp).testTag("qc.close")) { Text("Close") }
                }
                if (summary) Summary(device, saved, copied, Modifier.weight(1f),
                    onCopy = { onCopy(QuickChecks.report(device, saved)); copied = true },
                    onOpen = { index = it; summary = false; copied = false })
                else {
                    val c = QuickChecks.all[index]
                    val prior = QuickChecks.latest(saved, c.id, build)
                    Row(Modifier.padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${index + 1} of ${QuickChecks.all.size}", fontSize = 13.sp, color = Ink.muted, modifier = Modifier.testTag("qc.count"))
                        Text("  ${c.title}", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().border(1.dp, Pal.divider).testTag("qc.frame"), contentAlignment = Alignment.TopCenter) {
                        key(c.id) { CheckFrame(c.id, reducedMotion, phone) }
                    }
                    Text(c.look, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp).testTag("qc.look"))
                    prior?.let { Text("Already checked on this build: ${it.verdict.label.lowercase()}. A new vote replaces it.", fontSize = 12.sp, color = Ink.muted) }
                    if (noting) Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(note, { note = it }, label = { Text("What looks off? (optional)") }, singleLine = !phone,
                            modifier = Modifier.weight(1f).testTag("qc.note"))
                        Button({ vote(QuickChecks.Verdict.OFF) }, Modifier.heightIn(min = 48.dp).testTag("qc.saveOff")) { Text("Save") }
                    }
                    else Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button({ vote(QuickChecks.Verdict.RIGHT) }, Modifier.weight(1f).heightIn(min = 56.dp).testTag("qc.right"),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32), contentColor = Color.White)) { Text("Looks right", fontSize = 16.sp) }
                        Button({ noting = true }, Modifier.weight(1f).heightIn(min = 56.dp).testTag("qc.off"),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFA14A00), contentColor = Color.White)) { Text("Something's off", fontSize = 16.sp) }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ if (index > 0) { index--; noting = false } }, Modifier.heightIn(min = 48.dp).testTag("qc.back"), enabled = index > 0) { Text("Back") }
                        Spacer(Modifier.weight(1f))
                        fps?.let { Text("$it fps", fontSize = 12.sp, color = Ink.muted, modifier = Modifier.testTag("qc.fps")) }
                        Spacer(Modifier.weight(1f))
                        TextButton({ noting = false; if (index + 1 < QuickChecks.all.size) index++ else summary = true },
                            Modifier.heightIn(min = 48.dp).testTag("qc.skip")) { Text("Skip") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Summary(device: QuickChecks.Device, saved: List<QuickChecks.Result>, copied: Boolean, modifier: Modifier,
                    onCopy: () -> Unit, onOpen: (Int) -> Unit) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp).testTag("qc.summary"),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${QuickChecks.done(saved, device.build)} of ${QuickChecks.all.size} checked on build ${device.build}", fontWeight = FontWeight.Bold)
        Text("${device.platform}, screen ${device.widthDp} x ${device.heightDp} dp, reduced motion ${if (device.reducedMotion) "on" else "off"}. " +
            "Filled in by the app.", fontSize = 12.sp, color = Ink.muted)
        QuickChecks.all.forEachIndexed { i, c ->
            val r = QuickChecks.latest(saved, c.id, device.build)
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.title)
                    val state = when {
                        r == null -> "not checked"
                        r.verdict == QuickChecks.Verdict.RIGHT -> "looks right"
                        r.note.isBlank() -> "something's off"
                        else -> "something's off: ${r.note}"
                    }
                    Text(state, fontSize = 12.sp, color = when (r?.verdict) { QuickChecks.Verdict.OFF -> Ink.bad; QuickChecks.Verdict.RIGHT -> Ink.ok; null -> Ink.muted })
                }
                TextButton({ onOpen(i) }, Modifier.heightIn(min = 44.dp)) { Text(if (r == null) "Check" else "Again") }
            }
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onCopy, Modifier.heightIn(min = 48.dp).testTag("qc.copy")) { Text("Copy results") }
            if (copied) Text("Copied. Paste it wherever you keep test notes.", fontSize = 12.sp, color = Ink.muted)
        }
        Text("Results stay on this device until you copy them.", fontSize = 12.sp, color = Ink.muted)
    }
}

/** The live frame for one check, drawn from the same sample data the build's tests use. */
@Composable
private fun CheckFrame(id: String, reduced: Boolean, phone: Boolean) {
    val scroll = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp)
    when (id) {
        "galaxy.filled", "galaxy.clip" -> {
            var ui by remember { mutableStateOf(NetUi.opening(reduced)) }
            var made by remember { mutableStateOf<String?>(null) }
            val data = remember(ui.settings.guessHops) { QuickSamples.galaxy(ui.settings.guessHops) }
            Column(Modifier.fillMaxSize()) {
                // The clip is made in memory and thrown away: a quick check saves nothing.
                NetworkView(data, ui, { ui = it }, phone, Modifier.fillMaxWidth().weight(1f), reduced,
                    saveClip = if (id == "galaxy.clip") { bytes, name, done ->
                        made = "Clip made: $name, ${(bytes.size + 1023) / 1024} KB. Not saved, as this is only a check."
                        done(null)
                    } else null)
                made?.let { Text(it, fontSize = 13.sp, color = Pal.ok, modifier = Modifier.padding(6.dp).testTag("qc.clipMade")) }
            }
        }
        "intro" -> {
            var playing by remember { mutableStateOf(false) }
            var plays by remember { mutableIntStateOf(0) }
            Box(Modifier.fillMaxSize().background(Color(0xFF070E14)), contentAlignment = Alignment.Center) {
                if (playing) key(plays) { FirstOrbit(reduced) { playing = false } }
                else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton({ plays++; playing = true }, Modifier.heightIn(min = 48.dp).testTag("qc.play")) { Text("Play", color = Color.White) }
                    if (plays > 0) Text("Played ${if (plays == 1) "once" else "$plays times"}.", color = Color.White.copy(alpha = .7f), fontSize = 12.sp)
                }
            }
        }
        "study.waterfall" -> Column(scroll) { WaterfallStudy(remember { StudySamples.waterfall() }, reduced) }
        "study.outage" -> Column(scroll) { val o = remember { StudySamples.outage() }; OutageStudy(o.nodes, o.links, o.result, reduced) }
        "study.split" -> Column(scroll) { SplitStudy(remember { StudySamples.split() }, "RAK", "Heltec", reduced, downtime = StudySamples.SPLIT_DOWNTIME) }
        "study.ridge" -> Column(scroll) { val r = remember { StudySamples.ridge() }; RidgeStudy(r.base, r.frames, r.needed, reduced) }
        "study.trail" -> Column(scroll.widthIn(max = 900.dp)) {
            val r = remember { StudySamples.trail() }
            var at by remember { mutableLongStateOf(r.fromMs + (r.toMs - r.fromMs) / 4) }
            TrailStrip(r, at, { at = it })
            val s = (at - r.fromMs) / 1000
            Text("Replay at ${s / 60} min ${s % 60} s of the sample hour", fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp).testTag("qc.trailAt"))
        }
        "study.winter" -> Column(scroll) { WinterSunStudy(remember { StudySamples.winterSun() }, reduced) }
        "study.skyline" -> Column(scroll) { SkylineStudy(remember { StudySamples.skyline() }, heading = null, fixAgeS = 12, still = reduced) }
        else -> Text("Unknown check", Modifier.padding(12.dp))
    }
}

/** Text colours for the light or dark page itself; the frames keep their own dark palette. */
private object Ink {
    private val light: Boolean @Composable get() = MaterialTheme.colorScheme.background.luminance() > .5f
    val muted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val ok: Color @Composable get() = if (light) Color(0xFF2E7D32) else Pal.ok
    val bad: Color @Composable get() = if (light) Color(0xFFB3261E) else Pal.bad
}
