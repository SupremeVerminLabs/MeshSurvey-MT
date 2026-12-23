@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui.instruments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.model.Fix
import meshsurvey.ui.Condensed
import meshsurvey.ui.Dimens
import meshsurvey.ui.MonoFamily
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Spec item 20, the survey heads-up display: a few very large readouts for use in the field, with a high-contrast sunlight look.
 * It reads the position, the radios and the recording state, and never changes any of them.
 */

/** The readouts the HUD can show. Keys are stored, so they never change. */
enum class HudItem(val key: String, val label: String) {
    HEADING("heading", "Heading"), SPEED("speed", "Speed"), ELEVATION("elevation", "Elevation"), GPS("gps", "GPS accuracy"),
    RADIOS("radios", "Radios"), PACKETS("packets", "Packets / min"), SIGNAL("signal", "Last signal"), RECORDING("recording", "Recording"),
}

/** Whether packets are being written to the log. */
enum class Recording(val word: String) { ON("REC"), PAUSED("PAUSED"), OFF("NOT RECORDING") }

/** Everything the HUD shows, as plain values (built by the screen from the engine; checked in tests without one). */
data class HudInput(
    val compassDeg: Double? = null,
    /** True while the compass has no declination yet (no GPS fix), so [compassDeg] is from magnetic north, not true north. */
    val compassMagnetic: Boolean = false,
    val courseDeg: Double? = null,
    val speedMps: Double? = null,
    val altitudeM: Double? = null,
    val accuracyM: Double? = null,
    val fixAgeMs: Long? = null,
    val radiosReady: Int = 0,
    val radiosTotal: Int = 0,
    val packetsLastMin: Int = 0,
    val lastRssi: Int? = null,
    val lastSnr: Double? = null,
    val recording: Recording = Recording.OFF,
    /** Metric (m, km/h) or imperial (ft, mph). */
    val imperial: Boolean = false,
)

object Hud {
    /** The standard readouts when none are chosen. */
    val standard = listOf(HudItem.HEADING, HudItem.SPEED, HudItem.GPS, HudItem.RADIOS, HudItem.SIGNAL, HudItem.RECORDING)

    /** A position this old no longer gives speed, heading or accuracy. */
    const val FIX_STALE_MS = 15_000L
    /** Two fixes must be at least this far apart (and no more than [MAX_GAP_MS] apart in time) to give a speed and a course. */
    const val MIN_MOVE_M = 3.0
    const val MAX_GAP_MS = 60_000L
    /** Slower than this is "stopped": the course is not shown, because GPS wander makes it meaningless. */
    const val STOPPED_MPS = 0.7

    fun items(prefs: InstrumentPrefs): List<HudItem> =
        prefs.hudItems.mapNotNull { k -> HudItem.entries.firstOrNull { it.key == k } }.ifEmpty { standard }

    /** Metres between two positions (haversine). */
    fun distanceM(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val r = 6_371_000.0
        val p1 = aLat * PI / 180; val p2 = bLat * PI / 180
        val dp = (bLat - aLat) * PI / 180; val dl = (bLon - aLon) * PI / 180
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Initial bearing from a to b, degrees from true north (0 to 360). */
    fun bearing(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val p1 = aLat * PI / 180; val p2 = bLat * PI / 180; val dl = (bLon - aLon) * PI / 180
        val y = sin(dl) * cos(p2); val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (atan2(y, x) * 180 / PI + 360) % 360
    }

    /**
     * Speed (m/s) and course (degrees) from two fixes, or nulls when they are too close, too far apart in time, or out of order.
     * The course is null when stopped.
     */
    fun motion(prev: Fix?, cur: Fix?): Pair<Double?, Double?> {
        if (prev == null || cur == null) return null to null
        val dt = cur.wallMs - prev.wallMs
        if (dt <= 0 || dt > MAX_GAP_MS) return null to null
        val d = distanceM(prev.lat, prev.lon, cur.lat, cur.lon)
        if (d < MIN_MOVE_M) return 0.0 to null
        val v = d / (dt / 1000.0)
        return v to (if (v < STOPPED_MPS) null else bearing(prev.lat, prev.lon, cur.lat, cur.lon))
    }

    fun compassPoint(deg: Double): String =
        listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(((deg % 360 + 360) % 360 + 22.5) / 45).toInt() % 8]

    /** One reading per chosen item, each marked with where it comes from. */
    fun readings(i: HudInput, items: List<HudItem>): List<Reading> {
        val fresh = i.fixAgeMs != null && i.fixAgeMs <= FIX_STALE_MS
        return items.map { item ->
            when (item) {
                HudItem.HEADING -> when {
                    i.compassDeg != null -> Reading("heading", if (i.compassMagnetic) "Heading (magnetic, no GPS fix)" else "Heading (compass)", "${i.compassDeg.roundToInt() % 360}° ${compassPoint(i.compassDeg)}", Origin.MEASURED)
                    fresh && i.courseDeg != null -> Reading("heading", "Heading (GPS track)", "${i.courseDeg.roundToInt() % 360}° ${compassPoint(i.courseDeg)}", Origin.MEASURED)
                    else -> Reading.unknown("heading", "Heading")
                }
                HudItem.SPEED -> if (fresh && i.speedMps != null)
                    Reading("speed", "Speed", if (i.imperial) "${(i.speedMps * 2.23694).roundToInt()} mph" else "${(i.speedMps * 3.6).roundToInt()} km/h", Origin.MEASURED)
                    else Reading.unknown("speed", "Speed")
                HudItem.ELEVATION -> i.altitudeM?.let {
                    Reading("elevation", "Elevation (GPS)", if (i.imperial) "${(it * 3.28084).roundToInt()} ft" else "${it.roundToInt()} m", Origin.MEASURED)
                } ?: Reading.unknown("elevation", "Elevation")
                HudItem.GPS -> when {
                    i.fixAgeMs == null -> Reading("gps", "GPS", "No fix", Origin.UNKNOWN)
                    !fresh -> Reading("gps", "GPS", "Stale ${(i.fixAgeMs ?: 0L) / 1000} s", Origin.MEASURED)
                    i.accuracyM != null -> Reading("gps", "GPS accuracy", if (i.imperial) "±${(i.accuracyM * 3.28084).roundToInt()} ft" else "±${i.accuracyM.roundToInt()} m", Origin.MEASURED)
                    else -> Reading("gps", "GPS accuracy", "fix, accuracy not given", Origin.UNKNOWN)
                }
                HudItem.RADIOS -> Reading("radios", "Radios", if (i.radiosTotal == 0) "None" else "${i.radiosReady} of ${i.radiosTotal} ready", Origin.MEASURED)
                HudItem.PACKETS -> Reading("packets", "Packets / min", "${i.packetsLastMin}", Origin.MEASURED)
                HudItem.SIGNAL -> if (i.lastRssi == null && i.lastSnr == null) Reading.unknown("signal", "Last signal")
                    else Reading("signal", "Last signal", listOfNotNull(i.lastRssi?.let { "$it dBm" }, i.lastSnr?.let { "${(it * 10).roundToInt() / 10.0} dB" }).joinToString(" · "), Origin.MEASURED)
                HudItem.RECORDING -> Reading("recording", "Recording", i.recording.word, Origin.MEASURED)
            }
        }
    }
}

/** HUD colours: the theme's own, or a high-contrast sunlight set (black on white, heavy type). */
private data class HudInk(val bg: Color, val tile: Color, val text: Color, val muted: Color, val accent: Color, val rec: Color, val line: Color)

private fun hudInk(sunlight: Boolean, themeBg: Color, themeText: Color, themeMuted: Color, rx: Color, bad: Color) =
    if (sunlight) HudInk(Color.White, Color(0xFFF2F2F2), Color.Black, Color(0xFF333333), Color(0xFF004D3A), Color(0xFFB00000), Color.Black)
    else HudInk(themeBg, themeBg.copy(alpha = 1f), themeText, themeMuted, rx, bad, themeMuted.copy(alpha = 0.6f))

/** A compass tape across the top: 90 degrees either side of the heading, the heading under a fixed pointer. */
@Composable
private fun HeadingTape(deg: Double?, ink: HudInk) {
    Canvas(Modifier.fillMaxWidth().height(46.dp).semantics { contentDescription = deg?.let { "Heading ${it.roundToInt()} degrees" } ?: "Heading unknown" }) {
        drawRect(ink.tile)
        val w = size.width; val h = size.height; val cx = w / 2
        val pxPerDeg = w / 180f
        if (deg != null) {
            val start = (deg - 90).toInt() - 1
            for (d in start..(deg + 90).toInt() + 1) {
                if (d % 5 != 0) continue
                val x = cx + ((d - deg) * pxPerDeg).toFloat()
                val major = d % 45 == 0
                drawLine(ink.text.copy(alpha = if (major) 1f else 0.55f), Offset(x, h), Offset(x, h - if (major) h * 0.55f else if (d % 15 == 0) h * 0.32f else h * 0.18f),
                    if (major) 3.dp.toPx() else 1.5.dp.toPx())
            }
        }
        val p = Path().apply { moveTo(cx - 9.dp.toPx(), 0f); lineTo(cx + 9.dp.toPx(), 0f); lineTo(cx, 12.dp.toPx()); close() }
        drawPath(p, ink.accent)
        drawRect(ink.line, style = Stroke(1.5.dp.toPx()))
    }
}

/**
 * The HUD body: a heading tape (when Heading is chosen) and one large tile per readout, two or three to a row. [sunlight] switches
 * to the high-contrast look.
 */
@Composable
fun HudView(
    input: HudInput, prefs: InstrumentPrefs, sunlight: Boolean, themeBg: Color, themeText: Color, themeMuted: Color, rx: Color, bad: Color,
    modifier: Modifier = Modifier,
) {
    val ink = hudInk(sunlight, themeBg, themeText, themeMuted, rx, bad)
    val items = Hud.items(prefs)
    val readings = Hud.readings(input, items)
    Column(modifier.fillMaxWidth().background(ink.bg).padding(8.dp).testTag("hud"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (HudItem.HEADING in items) HeadingTape(input.compassDeg ?: input.courseDeg?.takeIf { input.fixAgeMs != null && input.fixAgeMs <= Hud.FIX_STALE_MS }, ink)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cols = if (maxWidth > 900.dp) 3 else 2
            val tileW = (maxWidth - 8.dp * (cols - 1)) / cols
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                readings.forEach { r ->
                    val rec = r.key == "recording"
                    val tone = when {
                        rec && input.recording == Recording.ON -> ink.rec
                        r.origin == Origin.UNKNOWN -> ink.muted
                        else -> ink.text
                    }
                    Column(Modifier.width(tileW).heightIn(min = 104.dp).background(ink.tile)
                        .drawBehind {
                            drawRect(ink.line, style = Stroke(if (sunlight) 2.dp.toPx() else 1.dp.toPx()))
                            drawRect(if (rec && input.recording == Recording.ON) ink.rec else ink.accent, size = Size(size.width, 4.dp.toPx()))
                        }
                        .semantics { contentDescription = "${r.label}: ${r.value}, ${r.origin.word}" }
                        .padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(r.label.uppercase(), style = Condensed, fontSize = 15.sp, letterSpacing = 1.2.sp, color = ink.muted, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(r.origin.mark, fontSize = 16.sp, color = ink.muted)
                            Text(r.value, fontFamily = MonoFamily, fontWeight = if (sunlight) FontWeight.Bold else FontWeight.SemiBold,
                                fontSize = if (r.value.length > 12) 24.sp else 38.sp, color = tone, maxLines = 2,
                                modifier = Modifier.testTag("hud.${r.key}"))
                        }
                    }
                }
            }
        }
        Text("● measured by this app or the phone   ? unknown", fontSize = 12.sp, color = ink.muted)
    }
}

/** The chips that choose which readouts show, in the order shown. Writes only the instrument settings. */
@Composable
fun HudChooser(prefs: InstrumentPrefs, save: (InstrumentPrefs) -> Unit) {
    val chosen = Hud.items(prefs)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HudItem.entries.forEach { item ->
            val on = item in chosen
            FilterChip(on, {
                val next = if (on) chosen - item else chosen + item
                save(prefs.copy(hudItems = next.ifEmpty { Hud.standard }.map { it.key }))
            }, { Text(item.label) }, Modifier.heightIn(min = Dimens.touch).testTag("hud.choose.${item.key}"))
        }
    }
}
