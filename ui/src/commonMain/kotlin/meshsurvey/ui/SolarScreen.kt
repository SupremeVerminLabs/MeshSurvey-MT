package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.plan.SolarPlan
import meshsurvey.core.radio.LoraParams
import meshsurvey.core.radio.Presets
import kotlin.math.roundToInt

/**
 * Field Edition solar and battery planner: will this node keep going on its own through winter, and if not, what panel and
 * battery would. Offline; every figure is a model and the rough board currents can be replaced with a measured one.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SolarScreen(model: UiModel) {
    var board by remember { mutableStateOf(SolarPlan.boards.first()) }
    var listen by remember { mutableStateOf("20") }
    var txExtra by remember { mutableStateOf("110") }
    var gpsOn by remember { mutableStateOf(false) }
    var role by remember { mutableStateOf(SolarPlan.roles[1]) }
    var sends by remember { mutableStateOf("30") }
    var preset by remember { mutableStateOf(0) }
    var mah by remember { mutableStateOf("3000") }
    var cold by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf("1") }
    var worst by remember { mutableStateOf("2.5") }
    var best by remember { mutableStateOf("7") }
    var mppt by remember { mutableStateOf(false) }
    var southern by remember { mutableStateOf(false) }
    var cloudy by remember { mutableStateOf(3) }

    val custom = board.id == "custom"
    val p = Presets.params(preset) ?: LoraParams(250.0, 11, 5)
    val inputs = SolarPlan.Inputs(
        listenMa = if (custom) listen.d() else board.listenMa,
        txExtraMa = if (custom) txExtra.d() else board.txExtraMa,
        gpsMa = board.gpsMa, gpsOn = gpsOn && board.gpsMa > 0,
        sendsPerHour = sends.toIntOrNull()?.coerceIn(0, 5000) ?: role.sendsPerHour,
        params = p, batteryMah = mah.d(), cold = cold, panelW = panel.d(), worstSunH = worst.d(), bestSunH = maxOf(best.d(), worst.d()),
        efficiency = if (mppt) 0.75 else 0.6, southern = southern, cloudyDays = cloudy, autonomyDays = 3)
    val r = SolarPlan.run(inputs)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            if (!LocalCompact.current) Text("12 / OFFLINE · NO RADIO NEEDED", fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted)
            Text("SOLAR AND BATTERY", style = Condensed, fontSize = 28.sp, maxLines = 2, color = MaterialTheme.colorScheme.onSurface)
        }
        Text("Will a node left on a hill keep going through winter on its own? Pick the board, how busy it is, the battery and the panel.",
            fontSize = 14.sp)

        GearPanel("S1", "THE NODE", foldedSummary = "${board.name} · ${role.name} · $sends messages an hour · ${Presets.displayName(preset, true)}") {
            Text("BOARD", style = Condensed, fontSize = 11.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SolarPlan.boards.forEach { b -> GearPill(b.name, board == b) { board = b } }
            }
            if (custom) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SNum("Listening", listen, "mA") { listen = it }; SNum("Extra while sending", txExtra, "mA") { txExtra = it }
                }
            } else {
                Text("About ${board.listenMa.r0()} mA listening, ${board.txExtraMa.r0()} mA more while sending at full power" +
                    (if (board.gpsMa > 0) ", ${board.gpsMa.r0()} mA for GPS" else "") + ". Rough typical figures; a USB power meter gives yours.",
                    fontSize = 12.sp, color = Pal.muted)
                if (board.gpsMa > 0) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GearPill("GPS off", !gpsOn) { gpsOn = false }; GearPill("GPS on", gpsOn) { gpsOn = true }
                }
            }
            Text("HOW BUSY", style = Condensed, fontSize = 11.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SolarPlan.roles.forEach { ro -> GearPill(ro.name, role == ro) { role = ro; sends = ro.sendsPerHour.toString() } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SNum("Messages sent", sends, "/ hour") { sends = it }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Presets.selectable.forEach { n -> GearPill(Presets.displayName(n, true), preset == n) { preset = n } }
            }
        }

        GearPanel("S2", "BATTERY AND PANEL", foldedSummary = "$mah mAh battery · $panel W panel · $worst–$best sun hours a day · ${if (mppt) "MPPT" else "board"} charger") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SNum("Battery", mah, "mAh") { mah = it }; SNum("Panel", panel, "W") { panel = it }
                SNum("Sun, darkest month", worst, "h") { worst = it }; SNum("Sun, brightest month", best, "h") { best = it }
            }
            Text("Sun hours here means peak sun hours: the hours of full rated output the panel gets in a day, less than daylight. " +
                "Shade from trees or a hill cuts it further.", fontSize = 12.sp, color = Pal.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GearPill("Board charger", !mppt) { mppt = false }; GearPill("MPPT charger", mppt) { mppt = true }
                GearPill("Mild winters", !cold) { cold = false }; GearPill("Freezing nights", cold) { cold = true }
                GearPill("North of the equator", !southern) { southern = false }; GearPill("South", southern) { southern = true }
            }
        }

        GearPanel("S3", "WHAT YOU GET", right = { GearLamp(verdictLamp(r.verdict), verdictColor(r.verdict)) }) {
            Text(verdictLine(r), style = Condensed, fontSize = 18.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GearReadout("Average draw", "${r.averageMa.r1()} mA")
                GearReadout("Use a day", "${r.loadWhPerDay.r2()} Wh")
                GearReadout("Panel, darkest month", "${r.worstHarvestWh.r2()} Wh", width = 150.dp)
                GearReadout("Each day", "${if (r.worstBalanceWh >= 0) "+" else ""}${r.worstBalanceWh.r2()} Wh", verdictColor(r.verdict))
                GearReadout("No sun at all", "${r.noSunDays.days()}")
                GearReadout("Time sending", "${(r.txShare * 100).r1()} %", width = 150.dp)
            }
            r.worstMonthDaysToEmpty?.let {
                Text("In the darkest month a full battery runs out in about ${it.days()}, then the node stops until the sun comes back.", fontSize = 13.sp)
            }
            Text(if (inputs.cold) "Lithium cells must not charge below freezing; most boards don't stop that themselves. A low-temperature " +
                "cutoff, or a LiFePO4 pack with one, is safer up high." else "Counting 80 % of the battery as usable, which spares the cell.",
                fontSize = 12.sp, color = Pal.muted)
        }

        GearPanel("S4", "THROUGH THE YEAR", foldedSummary = "Panel energy each month against what the node uses. Months below the line drain the battery.") {
            YearChart(r)
            Text("Bars are the panel's daily energy each month; the line is what the node uses. Months below the line drain the battery.",
                fontSize = 12.sp, color = Pal.muted)
        }

        GearPanel("S4B", "THE SHORTEST DAY, HOUR BY HOUR", foldedSummary = "The darkest month's sun spread over the shortest day, hour by hour.") {
            // the darkest month's sun spread over the winter-solstice daylight, worked from the same inputs as above
            val fix by model.engine.fix.collectAsState()
            val lat = fix?.lat
            val day = remember(inputs, r, lat) {
                meshsurvey.ui.studies.WinterDay.run(inputs.panelW, inputs.efficiency, inputs.worstSunH, r.loadWhPerDay, r.usableBatteryWh, lat, inputs.southern)
            }
            meshsurvey.ui.studies.WinterSunStudy(day, model.reducedMotion, Modifier.fillMaxWidth())
        }

        meshsurvey.ui.sky.SunArcSection(model)

        GearPanel("S5", "A RUN OF CLOUDY DAYS", foldedSummary = (r.lowestAfterCloud * 100).roundToInt().let { left -> if (left <= 0) "Runs flat during $cloudy days of heavy cloud in the darkest month." else "After $cloudy days of heavy cloud in the darkest month, about $left % is left." }) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 3, 5, 7).forEach { d -> GearPill("$d days", cloudy == d) { cloudy = d } }
            }
            val left = (r.lowestAfterCloud * 100).roundToInt()
            Text(if (left <= 0) "It runs flat during $cloudy days of heavy cloud in the darkest month." else
                "After $cloudy days of heavy cloud in the darkest month, starting full, about $left % is left.", fontSize = 14.sp)
            Text("Heavy cloud is counted as a fifth of a normal day's sun.", fontSize = 12.sp, color = Pal.muted)
        }

        GearPanel("S6", "WHAT WOULD BE ENOUGH") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GearReadout("Panel, at least", "${r.panelNeededW.ceil1()} W", width = 150.dp)
                GearReadout("Battery, at least", "${r.batteryNeededMah.roundToInt()} mAh", width = 170.dp)
            }
            Text("The panel covers the darkest month with half again to spare; the battery carries the node three days with no sun.",
                fontSize = 13.sp)
        }
        Text("A model, not a measurement: real draw depends on firmware, settings and how much the mesh talks. Measure your node's " +
            "current before trusting a small panel.", fontSize = 12.sp, color = Pal.muted)
    }
}

@Composable
private fun YearChart(r: SolarPlan.Result) {
    val tm = rememberTextMeasurer()
    val good = Pal.ok; val bad = Pal.bad; val lineInk = MaterialTheme.colorScheme.onSurface; val muted = Pal.muted
    val names = listOf("J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D")
    Canvas(Modifier.fillMaxWidth().height(170.dp)) {
        val top = maxOf(r.months.maxOf { it.harvestWh }, r.loadWhPerDay * 1.2, 0.1)
        val labelH = 18.dp.toPx(); val chartH = size.height - labelH
        val slot = size.width / 12f; val bw = slot * 0.62f
        r.months.forEach { m ->
            val bh = (m.harvestWh / top * chartH).toFloat()
            val x = slot * m.index + (slot - bw) / 2
            drawRect(if (m.balanceWh >= 0) good else bad, Offset(x, chartH - bh), Size(bw, bh))
            val lay = tm.measure(names[m.index], TextStyle(fontSize = 11.sp, color = muted))
            drawText(lay, topLeft = Offset(slot * m.index + (slot - lay.size.width) / 2, chartH + 2))
        }
        val y = (chartH - r.loadWhPerDay / top * chartH).toFloat()
        drawLine(lineInk, Offset(0f, y), Offset(size.width, y), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)))
    }
}

@Composable
private fun verdictColor(v: SolarPlan.Verdict) = when (v) {
    SolarPlan.Verdict.RUNS_ALL_YEAR -> Pal.ok
    SolarPlan.Verdict.TIGHT -> Pal.warn
    else -> Pal.bad
}

private fun verdictLamp(v: SolarPlan.Verdict) = when (v) {
    SolarPlan.Verdict.RUNS_ALL_YEAR -> "ALL YEAR"
    SolarPlan.Verdict.TIGHT -> "TIGHT"
    SolarPlan.Verdict.SHORT_IN_WINTER -> "SHORT IN WINTER"
    SolarPlan.Verdict.SHORT_ALL_YEAR -> "TOO SMALL"
}

private fun verdictLine(r: SolarPlan.Result) = when (r.verdict) {
    SolarPlan.Verdict.RUNS_ALL_YEAR -> "Keeps going all year, with room to spare."
    SolarPlan.Verdict.TIGHT -> "Keeps up in winter, but only just: a cloudy week or a dirty panel could stop it."
    SolarPlan.Verdict.SHORT_IN_WINTER -> "Fine in summer, short in winter: it will go flat in the darkest months."
    SolarPlan.Verdict.SHORT_ALL_YEAR -> "The panel can't keep up in any month."
}

@Composable
private fun SNum(label: String, v: String, unit: String, set: (String) -> Unit) {
    OutlinedTextField(v, { s -> set(s.filter { it.isDigit() || it == '.' }.take(7)) }, label = { Text(label) }, singleLine = true,
        suffix = { Text(unit, fontSize = 12.sp, color = Pal.muted) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.width(170.dp))
}

private fun String.d() = toDoubleOrNull() ?: 0.0
private fun Double.r0() = roundToInt().toString()
private fun Double.r1() = ((this * 10).roundToInt() / 10.0).toString()
private fun Double.r2() = ((this * 100).roundToInt() / 100.0).toString()
private fun Double.ceil1() = if (isInfinite()) "∞" else (kotlin.math.ceil(this * 10) / 10.0).toString()
private fun Double.days(): String = when {
    isInfinite() -> "forever"
    this >= 2 -> "${roundToInt()} days"
    else -> "${(this * 24).roundToInt()} hours"
}
