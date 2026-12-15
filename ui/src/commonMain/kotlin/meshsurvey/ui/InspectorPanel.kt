package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Width limits of the Windows inspector (dp). The map keeps at least the rest. */
internal const val INSPECTOR_MIN_DP = 280f
internal const val INSPECTOR_MAX_DP = 640f
private const val INSPECTOR_META = "inspector_w"

/** The saved inspector width in dp, within the limits (toolkit M2). */
internal fun inspectorWidth(model: UiModel): Float =
    (model.station.store.getMeta(INSPECTOR_META)?.toFloatOrNull() ?: 360f).coerceIn(INSPECTOR_MIN_DP, INSPECTOR_MAX_DP)

/**
 * The right-hand inspector on Windows (toolkit M2): a title, a close button and the content, with a handle on its left edge
 * that resizes it. The width is kept between sessions. Arrow-key hints go in [hint].
 */
@Composable
internal fun InspectorPanel(model: UiModel, title: String, hint: String?, onClose: () -> Unit, content: @Composable () -> Unit) {
    var w by remember { mutableStateOf(inspectorWidth(model)) }
    val density = LocalDensity.current.density
    val handleW = if (Field.on) 16.dp else 8.dp
    Row(Modifier.fillMaxHeight().width(w.dp + handleW)) {
        // Resize handle: drag left to widen, right to narrow.
        Box(Modifier.fillMaxHeight().width(handleW).background(Pal.muted.copy(alpha = 0.25f))
            .semantics { contentDescription = "Resize the panel; drag sideways" }
            .draggable(rememberDraggableState { delta -> w = (w - delta / density).coerceIn(INSPECTOR_MIN_DP, INSPECTOR_MAX_DP) },
                Orientation.Horizontal, onDragStopped = { model.station.store.setMeta(INSPECTOR_META, w.toInt().toString()) }),
            contentAlignment = Alignment.Center) {
            if (Field.on) FieldIcon("divider", size = 16.dp, tint = Pal.muted) else Text("⋮", color = Pal.muted, fontSize = 14.sp)
        }
        Column(Modifier.fillMaxHeight().fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) {
                    if (Field.on) { Text("Close"); FieldIcon("close", Modifier.padding(start = 6.dp), size = 16.dp) } else Text("Close ✕") }
            }
            hint?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                // the dialog's text size, so the figures read the same in both places
                androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.bodyMedium) { content() }
            }
        }
    }
}

