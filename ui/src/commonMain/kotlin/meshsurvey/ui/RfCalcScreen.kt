package meshsurvey.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.plan.RfCalc
import meshsurvey.core.radio.LoraParams
import meshsurvey.core.radio.Presets
import kotlin.math.roundToInt

/**
 * Field Edition RF calculators: link budget, airtime and duty cycle, Fresnel zone and horizon, cable loss, power and VSWR.
 * Offline, no radio needed. Every result is a model.
 */
@Composable
fun RfCalcScreen(model: UiModel) {
    var page by remember { mutableStateOf(0) }
    var mhz by remember { mutableStateOf("915") }
    var preset by remember { mutableStateOf(0) }
    val p = Presets.params(preset) ?: LoraParams(250.0, 11, 5)
    val f = mhz.toDoubleOrNull()?.takeIf { it in 100.0..6000.0 }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text("06 / OFFLINE · NO RADIO NEEDED", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Pal.muted)
            Text("RF CALCULATORS", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
        }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Link budget", "Airtime", "Fresnel + horizon", "Cable", "Power + VSWR").forEachIndexed { i, l -> GearPill(l, page == i) { page = i } }
        }
        GearPanel("C0", "SHARED SETTINGS") {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Num("Frequency", mhz, "MHz") { mhz = it }
            }
            Text("PRESET", style = Condensed, fontSize = 11.sp, color = Pal.muted)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Presets.selectable.forEach { n -> GearPill(Presets.displayName(n, true), preset == n) { preset = n } }
            }
            Text(p.label, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Pal.muted)
        }
        if (f == null) { Text("Type a frequency between 100 and 6000 MHz.", color = Pal.bad); return@Column }
        when (page) {
            0 -> LinkBudget(f, p)
            1 -> AirtimePage(p)
            2 -> FresnelPage(f)
            3 -> CablePage(f)
            else -> PowerPage()
        }
        Text("These are textbook models: free space, typical cable tables and the LoRa receiver formula. Real links lose more to " +
            "ground, trees, buildings and bodies; use Plan a link for terrain.", fontSize = 12.sp, color = Pal.muted)
    }
}

/** A small number field with a unit. */
@Composable
private fun Num(label: String, v: String, unit: String, set: (String) -> Unit) {
    OutlinedTextField(v, { s -> set(s.filter { it.isDigit() || it == '.' || it == '-' }.take(9)) }, label = { Text(label) }, singleLine = true,
        suffix = { Text(unit, fontSize = 12.sp, color = Pal.muted) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.width(150.dp))
}

private fun String.d(default: Double = 0.0) = toDoubleOrNull() ?: default
private fun Double.r1() = (this * 10).roundToInt() / 10.0
private fun Double.r2() = (this * 100).roundToInt() / 100.0

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkBudget(f: Double, p: LoraParams) {
    var tx by remember { mutableStateOf("22") }; var tg by remember { mutableStateOf("3") }; var tc by remember { mutableStateOf("0.5") }
    var rg by remember { mutableStateOf("3") }; var rc by remember { mutableStateOf("0.5") }; var km by remember { mutableStateOf("5") }
    var extra by remember { mutableStateOf("0") }
    GearPanel("C1", "LINK BUDGET · ONE WAY") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("TX power", tx, "dBm") { tx = it }; Num("TX antenna", tg, "dBi") { tg = it }; Num("TX cable", tc, "dB") { tc = it }
            Num("RX antenna", rg, "dBi") { rg = it }; Num("RX cable", rc, "dB") { rc = it }; Num("Distance", km, "km") { km = it }
            Num("Extra loss", extra, "dB") { extra = it }
        }
        val d = km.d(1.0).coerceAtLeast(0.01)
        val b = RfCalc.budget(tx.d(), tg.d(), tc.d(), rg.d(), rc.d(), d, f, p, extra.d())
        val tone = when { b.marginDb >= 20 -> Pal.ok; b.marginDb >= 10 -> Pal.warn; else -> Pal.bad }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearReadout("EIRP", "${b.eirpDbm.r1()} dBm")
            GearReadout("Path loss", "${b.pathLossDb.r1()} dB")
            GearReadout("Arrives at", "${b.rxDbm.r1()} dBm")
            GearReadout("Needs", "${b.sensitivityDbm.r1()} dBm")
            GearReadout("Margin", "${b.marginDb.r1()} dB", tone)
            GearReadout("Free-space range", "${b.freeSpaceRangeKm.let { if (it >= 100) it.roundToInt().toString() else it.r1().toString() }} km", width = 150.dp)
        }
        Text(when {
            b.marginDb < 0 -> "Below what the radio can decode, even in free space."
            b.marginDb < 10 -> "Works only with a clear view; little room for trees, rain or a body in the way."
            b.marginDb < 20 -> "Fair: a clear or nearly clear path should work."
            else -> "Plenty of room on paper. Terrain and buildings decide the rest."
        }, fontSize = 13.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AirtimePage(p: LoraParams) {
    var bytes by remember { mutableStateOf("40") }; var duty by remember { mutableStateOf("10") }; var rate by remember { mutableStateOf("60") }
    GearPanel("C2", "AIRTIME + DUTY CYCLE") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("Message size", bytes, "bytes") { bytes = it }; Num("Duty limit", duty, "%") { duty = it }; Num("Messages", rate, "/ hour") { rate = it }
        }
        val n = bytes.d(40.0).toInt().coerceIn(1, 255)
        val a = RfCalc.airBudget(n, p, duty.d(100.0).toInt().coerceIn(1, 100))
        val pct = a.channelPctAt(rate.d().toInt().coerceAtLeast(0))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearReadout("On air", "${a.airtimeMs.roundToInt()} ms")
            GearReadout("Max / hour", a.perHour?.toString() ?: "no limit")
            GearReadout("Channel use", "${pct.r2()} %", if (pct > 10) Pal.bad else if (pct > 5) Pal.warn else Pal.ok)
        }
        Text("Each repeater that passes the message on adds the same airtime again. Busy meshes start dropping packets " +
            "well before 100% channel use.", fontSize = 12.sp, color = Pal.muted)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FresnelPage(f: Double) {
    var km by remember { mutableStateOf("10") }; var h1 by remember { mutableStateOf("10") }; var h2 by remember { mutableStateOf("2") }
    GearPanel("C3", "FRESNEL ZONE + RADIO HORIZON") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("Link length", km, "km") { km = it }; Num("Height A", h1, "m") { h1 = it }; Num("Height B", h2, "m") { h2 = it }
        }
        val d = km.d(1.0).coerceAtLeast(0.01)
        val r = RfCalc.fresnelM(d / 2, d / 2, f)
        val hz = RfCalc.horizonKm(h1.d().coerceAtLeast(0.0), h2.d().coerceAtLeast(0.0))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearReadout("Zone at middle", "${r.r1()} m")
            GearReadout("Keep clear (60%)", "${(r * 0.6).r1()} m", width = 150.dp)
            GearReadout("Horizon", "${hz.r1()} km", if (hz < d) Pal.bad else Pal.ok)
        }
        Text(if (hz < d) "The earth's curve alone blocks this link at these heights: raise one end." else
            "Keep trees, roofs and hills at least ${(r * 0.6).r1()} m below the straight line near the middle.", fontSize = 13.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CablePage(f: Double) {
    var m by remember { mutableStateOf("5") }; var conns by remember { mutableStateOf("2") }
    GearPanel("C4", "CABLE LOSS") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("Length", m, "m") { m = it }; Num("Connectors", conns, "") { conns = it }
        }
        val len = m.d().coerceAtLeast(0.0); val c = conns.d().coerceAtLeast(0.0) * RfCalc.CONNECTOR_DB
        RfCalc.Coax.entries.forEach { k ->
            val loss = k.lossDb(len, f) + c
            val kept = 100 * RfCalc.mw(-loss)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(k.label, style = Condensed, fontSize = 15.sp, modifier = Modifier.width(130.dp))
                Text("${loss.r1()} dB", fontFamily = FontFamily.Monospace, fontSize = 15.sp, modifier = Modifier.width(90.dp),
                    color = if (loss > 3) Pal.bad else if (loss > 1.5) Pal.warn else Pal.ok)
                Text("keeps ${kept.roundToInt()}% of the power", fontSize = 12.sp, color = Pal.muted)
            }
        }
        Text("Typical maker figures; real cable and connectors vary. 3 dB lost is half the power, both ways.", fontSize = 12.sp, color = Pal.muted)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PowerPage() {
    var dbm by remember { mutableStateOf("22") }; var v by remember { mutableStateOf("1.5") }
    GearPanel("C5", "POWER + VSWR") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("Power", dbm, "dBm") { dbm = it }; Num("VSWR", v, ": 1") { v = it }
        }
        val mw = RfCalc.mw(dbm.d())
        val s = RfCalc.vswr(v.d(1.0).coerceAtLeast(1.0))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GearReadout("Power", if (mw >= 1000) "${(mw / 1000).r2()} W" else "${mw.r1()} mW")
            GearReadout("Reflected", "${s.reflectedPct.r1()} %", if (s.reflectedPct > 11) Pal.bad else if (s.reflectedPct > 4) Pal.warn else Pal.ok)
            GearReadout("Return loss", if (s.returnLossDb.isInfinite()) "perfect" else "${s.returnLossDb.r1()} dB")
            GearReadout("Lost to mismatch", "${s.mismatchLossDb.r2()} dB", width = 150.dp)
        }
        Text("Under 1.5 : 1 is good, under 2 : 1 is fine for LoRa. Above 3 : 1 check the antenna, its band and the connectors.", fontSize = 12.sp, color = Pal.muted)
    }
}
