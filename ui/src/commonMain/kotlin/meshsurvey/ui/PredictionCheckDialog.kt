package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import meshsurvey.core.map.PredictionCheck
import meshsurvey.core.map.PredictionCompare

/**
 * Toolkit section 5 part 2: how far measured signal sits from the loaded prediction (one bar per 6 dB, the predicted band in
 * the middle) and whether one offset learned on earlier visits holds on a visit it never saw. Reads only; changes nothing.
 */
@Composable
fun PredictionCheckDialog(r: PredictionCheck.Report, name: String, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("How far off is the prediction?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("$name, against what you measured directly from it. One number per square per visit; a reading inside the " +
                        "predicted band counts as 0 dB off, because a band is a range, not a point.", fontSize = 13.sp, color = Pal.muted)
                    val lines = r.lines()
                    lines.firstOrNull()?.let { Text(it, fontWeight = FontWeight.Bold) }
                    lines.drop(1).forEach { Text(it, fontSize = 14.sp) }
                    if (r.cells.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Measured minus predicted", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Histogram(r.bins, r.toleranceDb)
                    }
                    val ex = r.excluded.lines()
                    if (ex.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Left out (${r.excluded.total} receptions)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        ex.forEach { Text("· $it", fontSize = 13.sp) }
                    }
                    HorizontalDivider()
                    Text("The prediction's bands are not changed; the offset is only tried here. Trees, buildings, weather, your " +
                        "antenna height and the terrain's 90 m detail all limit what this can show. It is not a range calibration.",
                        fontSize = 12.sp, color = Pal.muted)
                }
            }
        }
    }
}

@Composable
private fun Histogram(bins: List<PredictionCheck.Bin>, tol: Double) {
    val max = (bins.maxOfOrNull { it.count } ?: 0).coerceAtLeast(1)
    val weaker = argb(PredictionCompare.color(PredictionCompare.CellClass.WEAKER))
    val stronger = argb(PredictionCompare.color(PredictionCompare.CellClass.STRONGER))
    val agrees = argb(PredictionCompare.color(PredictionCompare.CellClass.AGREES))
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        bins.forEach { b ->
            val within = b.hi <= tol && b.lo >= -tol
            val c = when { b.lo == 0.0 && b.hi == 0.0 -> agrees; b.hi <= 0.0 -> weaker; else -> stronger }
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "${b.label}: ${b.count}" },
                verticalAlignment = Alignment.CenterVertically) {
                Text(b.label, fontSize = 12.sp, modifier = Modifier.width(112.dp),
                    fontWeight = if (within) FontWeight.Bold else FontWeight.Normal)
                Box(Modifier.weight(1f).height(16.dp)) {
                    if (b.count > 0) Box(Modifier.fillMaxHeight().fillMaxWidth(b.count.toFloat() / max)
                        .background(c.copy(alpha = if (within) 1f else 0.7f), RoundedCornerShape(2.dp)))
                }
                Text("${b.count}", fontSize = 12.sp, modifier = Modifier.width(36.dp).padding(start = 6.dp))
            }
        }
        Text("Bold rows are within ±${tol.toInt()} dB, the map's \"within range\" allowance.", fontSize = 12.sp, color = Pal.muted)
    }
}
