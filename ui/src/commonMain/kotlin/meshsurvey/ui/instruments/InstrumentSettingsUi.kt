package meshsurvey.ui.instruments

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.ui.Dimens
import meshsurvey.ui.Pal

/** Settings > Appearance: which instrument views show, and how much drawing they do. Writes only the instrument settings record. */
@Composable
fun InstrumentViews(prefs: InstrumentPrefs, detail: Detail, save: (InstrumentPrefs) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Instrument views", fontWeight = FontWeight.Bold)
        if (detail == Detail.MINIMAL) Text("Hidden while Visual detail is Minimal.", fontSize = 12.sp, color = Pal.muted)
        else if (detail == Detail.ENHANCED) Text("Enhanced adds extra rows, such as airtime, firmware and link drops.", fontSize = 12.sp, color = Pal.muted)
        Instrument.entries.forEach { i ->
            Row(Modifier.fillMaxWidth().heightIn(min = Dimens.touch), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(i.label)
                    Text(i.about, fontSize = 11.sp, color = Pal.muted)
                }
                Switch(prefs.chosen(i), { save(prefs.choose(i, it)) },
                    Modifier.testTag("instr.${i.key}").semantics { contentDescription = i.label })
            }
        }
        Text("Drawing quality", fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Quality.entries.forEach { q ->
                FilterChip(prefs.quality == q, { save(prefs.copy(quality = q)) }, { Text(q.label) },
                    Modifier.heightIn(min = Dimens.touch).testTag("instr.quality.${q.name.lowercase()}"))
            }
        }
        Text(when (prefs.quality) {
            Quality.LOW -> "Flat panels and steady lights. Easiest on older phones and the battery."
            Quality.MEDIUM -> "Shaped panels, lights flash on packets, fewer shading effects."
            Quality.HIGH -> "Full shading and depth."
        } + " The 3D view and the network graph follow this too: Medium draws a coarser 3D ground, Low the coarsest, and Low drops " +
            "the network graph's glows and moving packets.", fontSize = 12.sp, color = Pal.muted)
    }
}
