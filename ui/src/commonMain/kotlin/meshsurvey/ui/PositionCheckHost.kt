package meshsurvey.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import meshsurvey.core.analysis.PositionScatter
import meshsurvey.core.analysis.PositionScatter.Point
import meshsurvey.core.analysis.PositionScatter.Sample
import meshsurvey.core.model.Fix
import meshsurvey.ui.instruments.PositionCheck
import meshsurvey.ui.instruments.PositionSeries

private fun pointOrNull(lat: Double?, lon: Double?): Point? =
    if (lat == null || lon == null) null else runCatching { Point(lat, lon) }.getOrNull()

/** A fix as a scatter sample, timed by when the position was determined (a re-asserted old position keeps its old time). */
internal fun Fix.asSample(): Sample? = pointOrNull(lat, lon)?.let { Sample(it, positionTimeMs ?: wallMs, accuracyM?.takeIf { a -> a.isFinite() && a >= 0 }) }

/**
 * Settings > Position source: the position check, fed from fixes the app already receives while this fold is open. It keeps a
 * short bounded history in memory only, uses the app's one wall clock, and never starts, stops or restarts a source.
 */
@Composable
internal fun PositionCheckHost(model: UiModel, manualLat: String, manualLon: String) {
    val engine = model.engine
    val clock = model.station.clock
    val fix by engine.fix.collectAsState()
    val nodes by engine.nodes.collectAsState()
    var active by remember { mutableStateOf(emptyList<Sample>()) }
    var radio by remember { mutableStateOf(emptyList<Sample>()) }
    var first by remember { mutableStateOf<Point?>(null) }
    var now by remember { mutableStateOf(clock.wallMs()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); now = clock.wallMs() } }
    LaunchedEffect(fix) { fix?.asSample()?.let { s -> active = PositionScatter.bounded(active, s); if (first == null) first = s.point } }
    val me = engine.radio.info.myNodeNum?.let { nodes[it] }
    LaunchedEffect(me?.lat, me?.lon, me?.lastHeard) {
        val p = pointOrNull(me?.lat, me?.lon); val heard = me?.lastHeard
        if (p != null && heard != null) radio = PositionScatter.bounded(radio, Sample(p, heard * 1000))
    }
    val manual = pointOrNull(manualLat.toDoubleOrNull(), manualLon.toDoubleOrNull())
    val (reference, label) = when {
        manual != null -> manual to "the fixed position typed above"
        first != null -> first to "the first fix since you opened this"
        else -> null to ""
    }
    val activeLabel = model.gpsOption?.label ?: "Position source"
    PositionCheck(reference, label, listOf(
        PositionSeries(activeLabel, active, model.gpsOption != null, if (model.gpsOption == null) "no source in use; pick one above" else null),
        PositionSeries("Radio's reported position", radio, me != null,
            when { me == null -> "no radio connected, or it hasn't reported itself"; me.lat == null -> "your radio hasn't reported a position"; else -> "updates only when the radio reports" }),
    ), now)
}
