package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import meshsurvey.core.toolkit.ObserverWatch
import meshsurvey.core.toolkit.ObserverWatch.Health

/**
 * Field Edition: this computer as an always-on observer. Shows how long it has been listening, whether a radio is connected,
 * packets per hour over the last day and how long it has been quiet; on a desktop, closing the window can keep it running in
 * the tray, and on Windows it can start with the computer.
 */
internal const val OBSERVER_LAST_LINK = "observer_last_link"

/** Started as the always-on observer: reconnect the USB radio used last, once, if it is plugged in. */
@Composable
internal fun ObserverAutoConnect(model: UiModel) {
    val ao = model.platform.alwaysOn ?: return
    if (!ao.launchedAsObserver) return
    LaunchedEffect(Unit) {
        val id = runCatching { model.station.store.getMeta(OBSERVER_LAST_LINK) }.getOrNull() ?: return@LaunchedEffect
        repeat(6) {   // the USB port can take a moment to appear after sign-in
            val o = runCatching { model.platform.discoverConnections() }.getOrDefault(emptyList())
                .firstOrNull { it.id == id && it.kind == meshsurvey.core.radio.LinkKind.SERIAL && it.available }
            val e = model.station.primary
            if (o != null && !e.connectionWanted.value) {
                runCatching { e.connect { model.platform.openLink(o, null) }; model.connectedOption[e] = o.id }
                return@LaunchedEffect
            }
            delay(10_000)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlwaysOnPanel(model: UiModel, demo: Boolean) {
    val watch = remember(demo) { if (demo) ObserverWatch.demo(model.station.clock.wallMs()) else model.observerWatch }
    var now by remember { mutableStateOf(model.station.clock.wallMs()) }
    LaunchedEffect(demo) { if (!demo) while (true) { delay(5_000); now = model.station.clock.wallMs() } }
    val s = watch.summary(now)
    val tone = when (s.health) { Health.OK -> Pal.ok; Health.QUIET -> Pal.warn; Health.NO_RADIO -> Pal.bad; Health.STARTING -> Pal.muted }
    val ao = model.platform.alwaysOn
    GearPanel("A0", "ALWAYS-ON OBSERVER · THIS ${if (ao != null) "COMPUTER" else "DEVICE"}", right = { GearLamp(s.health.label.uppercase(), tone) }) {
        Text("Leave this ${if (ao != null) "computer" else "device"} somewhere high with a radio connected and it logs everything it hears, " +
            "around the clock. Its recording is the observer above. It only listens.", fontSize = 13.sp, color = Pal.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearReadout("Running", ObserverWatch.duration(s.runningMs), width = 120.dp)
            GearReadout("Radio up", "${s.radioUpPct}%", if (s.radioUpPct >= 95) Pal.ok else Pal.warn, width = 96.dp)
            GearReadout("Packets", "${s.packetsTotal}", width = 96.dp)
            GearReadout("Last hour", "${s.packetsLastHour}", width = 96.dp)
            GearReadout("Quiet for", s.quietMs?.let { ObserverWatch.duration(it) } ?: "–", if (s.health == Health.QUIET) Pal.warn else MaterialTheme.colorScheme.onSurface, width = 110.dp)
            GearReadout("Drops", "${s.drops}", if (s.drops > 0) Pal.warn else MaterialTheme.colorScheme.onSurface, width = 80.dp)
        }
        Text("PACKETS PER HOUR · LAST 24 HOURS", style = Condensed, fontSize = 13.sp, letterSpacing = 1.2.sp, color = Pal.muted)
        HourBars(s.perHour, StageInk.rx, Modifier.fillMaxWidth().height(90.dp).fieldWell().padding(horizontal = 8.dp, vertical = 6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("24 H AGO", fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted)
            Text("NOW", fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted)
        }
        when (s.health) {
            Health.NO_RADIO -> Text("No radio is connected. Plug one in and connect it in Radios; it reconnects by itself after a drop.", fontSize = 13.sp, color = Pal.bad)
            Health.QUIET -> Text("Nothing heard for a while. That can be normal at night; if it lasts, check the antenna and the radio.", fontSize = 13.sp, color = Pal.warn)
            else -> {}
        }
        if (ao != null) {
            var tray by remember { mutableStateOf(ao.keepInTray) }
            var boot by remember { mutableStateOf(ao.startsWithComputer()) }
            var err by remember { mutableStateOf<String?>(null) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GearPill("Keep running when closed", tray) { ao.keepInTray = !tray; tray = ao.keepInTray }
                if (ao.canStartWithComputer) GearPill("Start with Windows", boot) {
                    err = ao.setStartWithComputer(!boot); boot = ao.startsWithComputer()
                }
            }
            if (tray) Text("Closing the window now leaves it listening in the tray (bottom right, by the clock). Right-click the icon to open it or quit.",
                fontSize = 12.sp, color = Pal.muted)
            if (boot) Text("It starts in the tray when you sign in to Windows and reconnects the USB radio you last connected.", fontSize = 12.sp, color = Pal.muted)
            err?.let { Text(it, fontSize = 12.sp, color = Pal.bad) }
        } else if (!demo) Text("On a phone, keep the app open on a charger; Android keeps logging in the background while a radio is connected.",
            fontSize = 12.sp, color = Pal.muted)
    }
}

@Composable
private fun HourBars(values: List<Int>, color: Color, modifier: Modifier) {
    val grid = Pal.divider
    Canvas(modifier) {
        val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
        val n = values.size.coerceAtLeast(1)
        val gap = 2.dp.toPx(); val w = (size.width - gap * (n - 1)) / n
        for (k in 1..3) drawLine(grid, Offset(0f, size.height * k / 4), Offset(size.width, size.height * k / 4), 1f)
        values.forEachIndexed { i, v ->
            val h = size.height * v / max
            val x = i * (w + gap)
            if (v == 0) drawRect(color.copy(alpha = 0.2f), Offset(x, size.height - 2.dp.toPx()), Size(w, 2.dp.toPx()))
            else {
                // a segmented bar, like a level meter
                val seg = 4.dp.toPx(); var y = size.height
                while (y > size.height - h) {
                    val top = maxOf(size.height - h, y - seg + 1.dp.toPx())
                    drawRect(if (i == n - 1) color else color.copy(alpha = 0.75f), Offset(x, top), Size(w, y - top))
                    y -= seg
                }
            }
        }
    }
}
