@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.map.OfflineAreas.Layer
import meshsurvey.core.plan.Route
import meshsurvey.core.plan.RouteAudit
import meshsurvey.core.plan.RouteAudit.Availability

/** The tile address of one layer, as the offline download saves it. */
internal fun Layer.tileUrl(t: RouteAudit.Tile) = url().replace("{z}", "${t.zoom}").replace("{x}", "${t.x}").replace("{y}", "${t.y}")

/** A made-up pattern for the demo routes, so the check has gaps to show without any saved areas. Never used for real routes. */
internal fun demoTileState(t: RouteAudit.Tile): Availability = when (((t.x * 31 + t.y * 17) % 11 + 11) % 11) {
    0, 1 -> Availability.MISSING
    2 -> Availability.UNKNOWN
    else -> Availability.LOCAL
}

/**
 * "Check along the route": which stretches of a route have map tiles saved on this device for one layer at one zoom, and where
 * the gaps are. Only reads what is on the device; [lookup] must not touch the network. Nothing is downloaded or changed.
 */
@Composable
internal fun RouteCheckCard(route: Route, demo: Boolean, lookup: (String) -> Boolean?, onShow: (lat: Double, lon: Double, zoom: Int) -> Unit) {
    val scope = rememberCoroutineScope()
    var layer by remember(route.id) { mutableStateOf(Layer.TOPO) }
    var zoom by remember(route.id) { mutableStateOf(14) }
    var running by remember(route.id) { mutableStateOf(false) }
    var result by remember(route.id) { mutableStateOf<Pair<String, RouteAudit.Outcome>?>(null) }
    val light = MaterialTheme.colorScheme.background.luminance() > .5f
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val okC = if (light) Color(0xFF2E7D32) else Pal.ok
    val warnC = if (light) Color(0xFF8A5A00) else Pal.warn
    val badC = Pal.bad
    val unknownC = MaterialTheme.colorScheme.outline
    fun key() = "${layer.name}@$zoom"

    Column(Modifier.fillMaxWidth().testTag("rc"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("CHECK ALONG THE ROUTE" + if (demo) " · DEMO, MADE-UP PATTERN" else "", fontSize = 12.sp, color = muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Layer.entries.forEach { l ->
                FilterChip(layer == l, { layer = l }, { Text(l.label) }, Modifier.heightIn(min = Dimens.touch).testTag("rc.layer.${l.name}"))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(12, 14, 16).forEach { z ->
                FilterChip(zoom == z, { zoom = z }, { Text("Zoom $z") }, Modifier.heightIn(min = Dimens.touch).testTag("rc.zoom.$z"))
            }
        }
        OutlinedButton(enabled = !running, modifier = Modifier.heightIn(min = Dimens.touch).testTag("rc.run"), onClick = {
            running = true
            val l = layer; val z = zoom; val k = key()
            scope.launch {
                val out = withContext(Dispatchers.Default) {
                    RouteAudit.check(route.points, z) { t ->
                        if (demo) demoTileState(t) else when (lookup(l.tileUrl(t))) { true -> Availability.LOCAL; false -> Availability.MISSING; null -> Availability.UNKNOWN }
                    }
                }
                result = k to out; running = false
            }
        }) { Text(if (running) "Checking…" else "Check along the route") }

        val r = result
        when {
            r == null -> {}
            r.first != key() -> Text("Layer or zoom changed. Check again to see this one.", fontSize = 12.sp, color = muted, modifier = Modifier.testTag("rc.note"))
            r.second is RouteAudit.Outcome.Refused -> Text((r.second as RouteAudit.Outcome.Refused).reason, fontSize = 13.sp, color = warnC, modifier = Modifier.testTag("rc.summary"))
            r.second is RouteAudit.Outcome.Empty -> Text("This route has no length to check.", fontSize = 13.sp, modifier = Modifier.testTag("rc.summary"))
            else -> {
                val a = (r.second as RouteAudit.Outcome.Done).audit
                val local = a.distance(Availability.LOCAL); val missing = a.distance(Availability.MISSING); val unknown = a.distance(Availability.UNKNOWN)
                val total = a.total
                Canvas(Modifier.fillMaxWidth().height(18.dp).testTag("rc.strip").semantics {
                    contentDescription = "Route from start to end: ${lengthText(local)} saved, ${lengthText(missing)} not saved, ${lengthText(unknown)} unknown"
                }) {
                    drawRect(unknownC.copy(alpha = .25f), size = size)
                    if (total > 0) a.spans.forEach { s ->
                        val x0 = (s.start.metres / total * size.width).toFloat(); val x1 = (s.end.metres / total * size.width).toFloat()
                        val c = when (s.state) { Availability.LOCAL -> okC; Availability.MISSING -> badC; Availability.UNKNOWN -> unknownC }
                        drawRect(c, Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(1f), size.height))
                    }
                }
                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("Start", fontSize = 11.sp, color = muted); Text("End · ${lengthText(total)}", fontSize = 11.sp, color = muted)
                }
                val summary = when {
                    unknown >= total - 0.5 -> "This device can't tell which ${layer.label} tiles are saved, so nothing is known for this route."
                    missing < 0.5 && unknown < 0.5 -> "All ${lengthText(total)} of the route has ${layer.label} saved at zoom $zoom."
                    else -> "${lengthText(local)} of ${lengthText(total)} has ${layer.label} saved at zoom $zoom" +
                        (if (missing >= 0.5) " · ${lengthText(missing)} not saved" else "") + (if (unknown >= 0.5) " · ${lengthText(unknown)} unknown" else "") + "."
                }
                Text(summary, fontSize = 13.sp, color = if (missing >= 0.5) warnC else if (unknown >= 0.5) muted else okC, modifier = Modifier.testTag("rc.summary"))
                val gaps = a.gaps
                gaps.take(8).forEachIndexed { i, g ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("${lengthText(g.start)} to ${lengthText(g.end)} · " + if (g.state == Availability.MISSING) "not saved" else "unknown",
                            fontSize = 13.sp, color = if (g.state == Availability.MISSING) warnC else muted, modifier = Modifier.weight(1f).testTag("rc.gap.$i"))
                        TextButton(onClick = { val (lat, lon) = RouteAudit.latLon(g.mid, a.zoom); onShow(lat, lon, a.zoom) },
                            modifier = Modifier.heightIn(min = Dimens.touch).testTag("rc.show.$i")) { Text("Show on map") }
                    }
                }
                if (gaps.size > 8) Text("and ${gaps.size - 8} more gaps", fontSize = 12.sp, color = muted, modifier = Modifier.testTag("rc.more"))
            }
        }
        Text("Looks only at map areas saved on this device (Offline maps), not the short-term cache. Downloads nothing. " +
            "Terrain for predictions is covered by \"Ready offline?\".", fontSize = 11.sp, color = muted)
    }
}
