package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.toolkit.AntennaPattern
import meshsurvey.core.toolkit.BearingSweep
import meshsurvey.ui.instruments.Instrument
import meshsurvey.ui.instruments.PatternPicker
import meshsurvey.ui.instruments.PolarKey
import meshsurvey.ui.instruments.PolarStudy
import meshsurvey.ui.instruments.PolarTrace
import meshsurvey.ui.instruments.polarColors

private const val PATTERNS_KEY = "antenna.patterns"

/**
 * The antenna polar study under Aim an antenna's bearing sweep: keep the sweep under the antenna's name and how it was mounted,
 * then lay up to four kept sweeps over the live one. Kept on this device only; nothing is sent anywhere.
 */
@Composable
internal fun PolarSection(model: UiModel, sweep: List<BearingSweep.Bin>, target: String) {
    if (!model.instruments.shown(Instrument.POLAR, model.visual.level)) return
    val store = model.station.store
    var kept by remember { mutableStateOf(AntennaPattern.decodeAll(store.getMeta(PATTERNS_KEY))) }
    fun keep(list: List<AntennaPattern.Pattern>) { kept = list; store.setMeta(PATTERNS_KEY, AntennaPattern.encodeAll(list)) }
    var shown by remember { mutableStateOf(kept.take(1).map { it.id }.toSet()) }
    var antenna by remember { mutableStateOf("") }
    var mount by remember { mutableStateOf("") }
    var relative by remember { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    val sampled = sweep.count { it.medianSnr != null && it.count > 0 }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("polar.section")) {
        Text("Antenna polar study", fontWeight = FontWeight.Bold)
        Text("Keep this sweep under the antenna's name, then lay other antennas or mountings over it. Sweep each one towards the same " +
            "transmitter from the same spot, or the comparison means little.", fontSize = 12.sp, color = Pal.muted)
        OutlinedTextField(antenna, { antenna = it.take(40) }, label = { Text("Antenna (e.g. Yagi 9 element)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("polar.antenna"))
        OutlinedTextField(mount, { mount = it.take(40) }, label = { Text("Mounting (e.g. vertical, 3 m mast)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("polar.mount"))
        OutlinedButton(onClick = {
            val now = model.engine.clock.wallMs()
            val p = AntennaPattern.Pattern("p$now", antenna.trim(), mount.trim(), target, now, sweep)
            keep(AntennaPattern.add(kept, p))
            shown = (setOf(p.id) + shown).take(AntennaPattern.MAX_SHOWN).toSet()
        }, enabled = sampled >= 3, modifier = Modifier.heightIn(min = Dimens.touch).testTag("polar.keep")) {
            Text(if (sampled >= 3) "Keep this sweep" else "Sample at least 3 headings to keep it")
        }
        val traces = buildList {
            if (sampled > 0) add(PolarTrace("Live sweep", sweep, StageInk.rx, live = true))
            kept.filter { it.id in shown }.forEachIndexed { i, p -> add(PolarTrace(p.title, p.bins, polarColors[i % polarColors.size])) }
        }
        if (kept.isNotEmpty()) {
            Text("Overlay (up to ${AntennaPattern.MAX_SHOWN})", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            PatternPicker(kept, shown) { id -> shown = if (id in shown) shown - id else shown + id }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(relative, { relative = true }, { Text("Relative to peak") }, Modifier.heightIn(min = Dimens.touch).testTag("polar.relative"))
            FilterChip(!relative, { relative = false }, { Text("Measured SNR") }, Modifier.heightIn(min = Dimens.touch).testTag("polar.absolute"))
        }
        if (traces.isEmpty()) Text("Nothing to draw yet: note readings on the rose above, or keep a sweep.", fontSize = 13.sp, color = Pal.muted)
        else {
            PolarStudy(traces, relative)
            PolarKey(traces)
        }
        kept.filter { it.id in shown }.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${p.title} · towards ${p.target.substringAfter(':')} · ${p.sampled} headings", fontSize = 12.sp, color = Pal.muted, modifier = Modifier.weight(1f))
                if (confirmDelete == p.id) {
                    TextButton(onClick = { keep(kept.filter { it.id != p.id }); shown = shown - p.id; confirmDelete = null },
                        modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Delete it") }
                    TextButton(onClick = { confirmDelete = null }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Keep") }
                } else TextButton(onClick = { confirmDelete = p.id }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Remove") }
            }
        }
    }
}
