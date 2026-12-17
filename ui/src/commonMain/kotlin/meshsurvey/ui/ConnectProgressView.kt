package meshsurvey.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.radio.ConnectProgress

/**
 * A radio that is still connecting: a bar across the steps, the step with its count, and whether the radio is still answering
 * (green), slow (amber) or looks stuck (red), with what to try. Shows nothing once the radio is ready.
 */
@Composable
fun ConnectProgressView(p: ConnectProgress?, modifier: Modifier = Modifier, compact: Boolean = false) {
    if (p == null) return
    val color = when (p.health) {
        ConnectProgress.Health.WORKING -> Pal.ok
        ConnectProgress.Health.SLOW -> Pal.warn
        ConnectProgress.Health.STUCK -> Pal.bad
    }
    Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "${p.title}. ${p.status}. ${p.hint ?: ""}" },
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(p.title, fontSize = if (compact) 12.sp else 13.sp, maxLines = 1)
        LinearProgressIndicator(progress = { p.fraction }, color = color, modifier = Modifier.fillMaxWidth().height(if (compact) 4.dp else 6.dp))
        Text(p.status, fontSize = 12.sp, color = if (p.health == ConnectProgress.Health.WORKING) Pal.muted else color, maxLines = 1)
        if (!compact || p.health != ConnectProgress.Health.WORKING) p.hint?.let { Text(it, fontSize = 11.sp, color = Pal.muted, maxLines = 3) }
    }
}
