package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/** Marks the first-run welcome as seen (kept on this device). */
fun UiModel.finishWelcome() { showWelcome = false; station.store.setMeta("toolkit.welcome", "seen") }

/**
 * Field Edition first run: four short pages on where things are, so a new user is not lost and nothing is hidden.
 * Shown once; Settings > About can show it again.
 */
@Composable
fun WelcomeDialog(model: UiModel) {
    val phone = LocalUiVariant.current == UiVariant.ANDROID
    val radios = if (phone) "Radios at the bottom of the screen" else "Setup on the left"
    val tools = if (phone) "Tools at the bottom of the screen" else "Tools on the left"
    val pages = listOf(
        (if (meshsurvey.core.toolkit.BuildVariant.toolkitPrealpha) "Welcome to the Field Edition" else "Welcome to MeshSurvey") to listOf(
            if (meshsurvey.core.toolkit.BuildVariant.toolkitPrealpha)
                "This is a test build. It keeps its own data, apart from the stable MeshSurvey app, and shares nothing to the community map."
            else "MeshSurvey maps where your mesh radios can hear each other, so you can see coverage and find dead spots.",
            "Nothing is sent over the air until you press a button that says it sends. Listening is the default."),
        "Connect a radio" to listOf(
            "Open $radios. You can connect up to 4 radios at once, MeshCore and Meshtastic together.",
            "One radio is enough to start. A second one lets you compare antennas or settings side by side."),
        "Read the map" to listOf(
            "Each square shows what your radios heard there. Tap a square to see its packets.",
            "The line at the top says what is happening right now: radios, GPS, saving and sending.",
            "After a ping, a small card shows the three strongest answers. Move or hide it from the card."),
        "Find a tool" to listOf(
            "Open $tools. Tools are grouped into Survey, Talk, Compare, Plan and Diagnose, and each one says whether it works offline, only listens, or sends.",
            "Before a drive, open Ready to survey? at the top of Survey. It checks the radio, GPS, saving and the map in one place."),
    )
    var page by remember { mutableStateOf(0) }
    val (title, lines) = pages[page]
    Dialog(onDismissRequest = { model.finishWelcome() }) {
        Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 6.dp, modifier = Modifier.widthIn(max = 480.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${page + 1} of ${pages.size}", fontSize = 12.sp, color = Pal.muted)
                Text(title, style = MaterialTheme.typography.titleLarge)
                lines.forEach { Text(it, fontSize = 15.sp) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (page < pages.size - 1) TextButton(onClick = { model.finishWelcome() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Skip") }
                    Spacer(Modifier.weight(1f))
                    if (page > 0) TextButton(onClick = { page-- }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Back") }
                    Spacer(Modifier.width(4.dp))
                    Button(onClick = { if (page < pages.size - 1) page++ else model.finishWelcome() }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(if (page < pages.size - 1) "Next" else "Get started")
                    }
                }
            }
        }
    }
}
