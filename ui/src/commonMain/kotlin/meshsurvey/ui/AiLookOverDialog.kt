package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.radio.RadioState
import meshsurvey.core.toolkit.AiLookOver
import meshsurvey.core.toolkit.LiveSignal

/** What opened "Want AI to look it over?": the diagnostics screen passes its report (with or without IDs). */
class AiAsk(val diagnostics: ((includeIds: Boolean) -> String)? = null)

/**
 * "Want AI to look it over?": builds one block of text (hardware, what the app heard, readings that look odd, and the
 * check-up when opened from Diagnostics) for the user to read, then copy or save and paste into any AI assistant.
 * The app sends nothing. Node IDs are left out unless the user switches them on; positions are never included.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiLookOverDialog(model: UiModel, ask: AiAsk, onClose: () -> Unit) {
    val all by model.station.receivers.collectAsState()
    var ids by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    val clip = LocalClipboardManager.current
    val now = model.engine.clock.wallMs()

    val rows = ArrayList<Pair<String, meshsurvey.core.model.Observation>>()
    val hardware = ArrayList<String>()
    all.forEach { e -> androidx.compose.runtime.key(e) {
        val st = e.radioStatus.collectAsState().value
        val recent = e.recent.collectAsState().value
        val label = e.radioLabel()
        recent.forEach { rows += label to it }
        val i = st.info
        if (st.state != RadioState.DISCONNECTED || recent.isNotEmpty()) hardware += listOfNotNull(
            i.hwModel?.let { MeshEnums.hwModelName(it).replace('_', ' ') } ?: "Unknown radio",
            i.protocol.tag.replaceFirstChar { it.uppercase() } + (i.firmware?.let { " $it" } ?: ""),
            i.preset, i.region,
            if (model.station.isSimulated(e)) "demo radio, made-up data" else i.linkKind?.name?.lowercase()?.replace('_', ' '),
            if (ids) "shown as $label" else null,
        ).joinToString(", ")
    } }
    val points = LiveSignal.points(rows, now, windowMs = 24 * 3_600_000L)
    val windowLabel = if (points.isEmpty()) "nothing heard yet" else
        "the last ${points.size} packets, over ${((now - points.first().tMs) / 60_000).coerceAtLeast(1)} minutes"
    val text = AiLookOver.prompt(AiLookOver.Input(hardware.ifEmpty { listOf("No radio connected") }, note.trim(), points,
        windowLabel, ask.diagnostics?.invoke(ids)), ids)
    val odd = AiLookOver.oddReadings(points)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Want AI to look it over?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Copy this into any AI assistant and it will explain your readings. The app sends nothing.", fontSize = 14.sp)
                    Text(if (odd.isEmpty()) "Nothing looks odd so far, so the AI will mostly explain what you heard."
                        else "${odd.size} reading${if (odd.size == 1) "" else "s"} look odd: " + odd.joinToString("; ") { it.title } + ".",
                        fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (odd.isEmpty()) Pal.ok else Pal.warn)
                    OutlinedTextField(note, { note = it.take(400) }, Modifier.fillMaxWidth(),
                        label = { Text("What were you doing? (optional)") },
                        placeholder = { Text("e.g. driving the ridge road with the radio on the dash") }, minLines = 2)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        GearPill("Leave out node IDs", !ids) { ids = false }; GearPill("Include node IDs", ids) { ids = true }
                    }
                    Text("Read it before you paste it. Positions are never included.", fontSize = 12.sp, color = Pal.muted)
                    SelectionContainer(Modifier.fillMaxWidth().fieldWell().padding(10.dp)) {
                        Text(text, fontFamily = MonoFamily, fontSize = 12.sp)
                    }
                }
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = Dimens.gutter, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { clip.setText(AnnotatedString(text)); msg = "Copied. Paste it into your AI assistant." },
                        modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Copy") }
                    OutlinedButton(onClick = {
                        model.platform.saveText("meshsurvey-ai-look-over.txt", "text/plain", text) { p -> msg = p?.let { "Saved $it" } ?: "Not saved" }
                    }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Save as text") }
                    msg?.let { Text(it, fontSize = 12.sp, color = Pal.muted, modifier = Modifier.align(Alignment.CenterVertically)) }
                }
            }
        }
    }
}
