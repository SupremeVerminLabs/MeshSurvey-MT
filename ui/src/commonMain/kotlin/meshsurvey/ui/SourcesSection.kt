package meshsurvey.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.radio.Capabilities

/** Which [Capabilities.Platform] this app runs on, from the platform's own name. */
fun capabilityPlatform(platformName: String): Capabilities.Platform =
    if (platformName.contains("Android", ignoreCase = true)) Capabilities.Platform.ANDROID else Capabilities.Platform.WINDOWS

/** One-line summary for the Settings row: the technologies this platform can use at all. */
fun sourcesSummary(platform: Capabilities.Platform): String =
    Capabilities.Technology.entries.filter { Capabilities.best(it, platform) != Capabilities.State.UNAVAILABLE }
        .joinToString(", ") { it.label }.ifEmpty { "None" }

/** Settings > Radios and sources: what each technology can do on this platform, transport by transport. Read-only. */
@Composable
fun SourcesSection(platform: Capabilities.Platform) {
    Text("What MeshSurvey can do with each kind of radio or file on ${platform.label}. \"Verified on a device\" means a run on " +
        "real hardware was recorded; everything else is built and tested in code only. Nothing here connects to anything.", fontSize = 12.sp)
    for (t in Capabilities.Technology.entries) {
        val rows = Capabilities.ALL.filter { it.technology == t && it.platform == platform && it.state != Capabilities.State.UNAVAILABLE }
        Column(Modifier.padding(top = 6.dp)) {
            Text(t.label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            if (rows.isEmpty()) Text("Not available yet", fontSize = 12.sp, color = Pal.muted)
            rows.forEach { r ->
                Row { Text("${r.transport.label}: ${r.state.label}" + (r.note?.let { " · $it" } ?: ""), fontSize = 12.sp) }
            }
        }
    }
}
