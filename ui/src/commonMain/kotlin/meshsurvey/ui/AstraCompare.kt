package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import meshsurvey.core.analysis.CheckState
import meshsurvey.core.analysis.DualPoint
import meshsurvey.core.analysis.PairClass
import meshsurvey.core.analysis.Results
import meshsurvey.core.analysis.SetupCheck
import meshsurvey.core.analysis.Stats
import meshsurvey.core.analysis.Summary
import meshsurvey.core.analysis.Verdict
import meshsurvey.core.toolkit.CompareDemo
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/*
 * Astra frames 25 (Compare radios), 26 (What counted) and 27 (Check the setup) on phones in the Standard and Bright sun
 * themes. Every number comes from the app's own comparison (LiveCompare → PairCompare → DualScoring and Results.pair); the
 * equipment verdict follows Results.pair's rules (enough pairs heard directly by both, a consistent difference, and the radios
 * known to be side by side). The app's signal result is the MEDIAN of A − B over direct pairs, so it is never called an average.
 */

/** Which part of the comparison is open on a phone. */
internal enum class AxComparePart { MAIN, COUNTED, SETUP }

/** What frame 26 lists. Null where the comparison does not know it (shown as "—"). */
internal class AxCounted(
    val receptionsA: Int?, val receptionsB: Int?,
    /** Packet identities (sender + packet id) either radio logged, after leaving out the test radios' own packets. */
    val identities: Int?,
    /** Counted in the A only / both / B only score. */
    val scored: Int?,
    val differentSettings: Int?, val unknownSettings: Int?, val notLogging: Int?, val ambiguous: Int?, val relayedOnly: Int?,
    val both: Int?, val aOnly: Int?, val bOnly: Int?,
    /** Counted for one radio because the other heard only a repeated copy. */
    val oneHeardRepeat: Int?,
    /** Heard by both, straight from the sender. */
    val direct: Int?,
    /** Heard by both, path of one copy not reported. */
    val pathUnknown: Int?,
    val snr: Summary?,
    /** The packet-count result sentence (DualScoring's verdict). */
    val countVerdict: String?,
)

/** Frame 25's content for one comparison (a live run or the labelled demo). */
internal class AxCompareData(
    val nameA: String, val nameB: String,
    val artA: DeviceArt, val artB: DeviceArt, val photoA: String?, val photoB: String?,
    val aOnly: Int, val both: Int, val bOnly: Int,
    /** SNR of A and B on each pair both radios heard straight from the sender, in recording order. */
    val pairs: List<Pair<Double, Double>>,
    /** A − B over the direct pairs (dB). */
    val snr: Summary?,
    /** GOOD or SAME when the app names an equipment result; INCONCLUSIVE otherwise. */
    val verdict: Verdict,
    /** The user confirmed side-by-side placement for this run. */
    val together: Boolean,
    /** Separation from each radio's own positions: true within 100 m, false over 100 m, null not known. */
    val measured: Boolean?,
    val counted: AxCounted,
    val demo: Boolean,
)

/** Frame 27's content: the app's setup checks and where positions came from. */
internal class AxSetupData(val checks: List<SetupCheck>, val positionSource: String)

/** One decimal with a sign and a real minus. */
internal fun axDb(v: Double): String {
    val r = (v * 10).roundToInt() / 10.0
    return (if (r > 0) "+" else "") + r.toString().replace('-', '−')
}

/**
 * The equipment verdict for SNR differences, as Results.pair decides it (used for the demo; a live run takes the verdict of its
 * own Results.pair card).
 */
internal fun axSignalVerdict(d: Summary?, together: Boolean, apart: Boolean): Verdict {
    val enough = d != null && d.n >= Results.MIN_PAIRED
    val consistent = d != null && ((d.median > 0 && d.p25 > 0) || (d.median < 0 && d.p75 < 0))
    val tight = d != null && d.p25 >= -2 * Results.SAME_DB && d.p75 <= 2 * Results.SAME_DB
    return when {
        d == null || !enough || !together || apart -> Verdict.INCONCLUSIVE
        abs(d.median) < Results.SAME_DB -> if (tight) Verdict.SAME else Verdict.INCONCLUSIVE
        consistent -> Verdict.GOOD
        else -> Verdict.INCONCLUSIVE
    }
}

/** The comparison pages on a phone: the main view, the evidence list and the setup check. [more] holds the run's controls. */
@Composable
internal fun AxComparePages(d: AxCompareData, setup: AxSetupData, part: AxComparePart, onPart: (AxComparePart) -> Unit,
                            onTogether: (Boolean) -> Unit, more: @Composable ColumnScope.() -> Unit = {}) {
    PlatformBackHandler(enabled = part != AxComparePart.MAIN) { onPart(AxComparePart.MAIN) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (part) {
            AxComparePart.MAIN -> AxCompareMain(d, onPart, more)
            AxComparePart.COUNTED -> AxCompareCounted(d) { onPart(AxComparePart.MAIN) }
            AxComparePart.SETUP -> AxCompareSetup(d, setup, onTogether) { onPart(AxComparePart.MAIN) }
        }
    }
}

// ------------------------------------------------------------------ frame 25

@Composable
private fun ColumnScope.AxCompareMain(d: AxCompareData, onPart: (AxComparePart) -> Unit, more: @Composable ColumnScope.() -> Unit) {
    val t = Ax.tk
    AxRadioPair(d)
    AxColorStats(listOf(Triple("A only", "${d.aOnly}", t.accent), Triple("Both", "${d.both}", t.text), Triple("B only", "${d.bOnly}", t.information)))
    AxSnrChart(d.pairs)
    AxVerdictPanel(d) { onPart(AxComparePart.SETUP) }
    AxPrimaryButton("See what counted", Modifier.fillMaxWidth(), icon = "list") { onPart(AxComparePart.COUNTED) }
    more()
}

/** The two radio cards side by side (frames 25 and 27). */
@Composable
internal fun AxRadioPair(d: AxCompareData) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AxRadioCard("Radio A", Ax.tk.accent, d.nameA, d.artA, d.photoA, Modifier.weight(1f))
        AxRadioCard("Radio B", Ax.tk.information, d.nameB, d.artB, d.photoB, Modifier.weight(1f))
    }
}

/** One radio: its tag, the device picture over faint rings, and its name. */
@Composable
private fun AxRadioCard(tag: String, color: Color, name: String, art: DeviceArt, photo: String?, modifier: Modifier) {
    val t = Ax.tk
    val shape = RoundedCornerShape(10.dp)
    val own = rememberPhoto(photo)
    val bundled = rememberDeviceArt(art)
    Box(modifier.height(176.dp).clip(shape).background(t.panel).border(t.outlineWidth.dp, t.stroke.copy(alpha = if (t.dark) 0.75f else 1f), shape)) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height * 0.48f)
            var r = 26.dp.toPx()
            while (r < size.width) { drawCircle(t.stroke.copy(alpha = if (t.dark) 0.35f else 0.22f), r, c, style = Stroke(1.dp.toPx())); r += 13.dp.toPx() }
        }
        Box(Modifier.padding(8.dp)) { AxTag(tag, color) }
        val img = own ?: bundled
        Box(Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 34.dp).height(110.dp), contentAlignment = Alignment.Center) {
            if (img != null) Image(img, contentDescription = if (own != null) "Your photo of $tag" else art.label, contentScale = ContentScale.Fit,
                modifier = Modifier.size(104.dp))
            else AxIcon("antenna", size = 58.dp, tint = t.detail, contentDescription = tag)
        }
        Text(name, style = Condensed.copy(fontSize = 18.sp), color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 10.dp))
    }
}

/** Like AxStats, with a colour per value (A in the accent, B in the information colour). */
@Composable
internal fun AxColorStats(items: List<Triple<String, String, Color>>, modifier: Modifier = Modifier) {
    val t = Ax.tk
    AxPanel(modifier) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, (label, value, c) ->
                if (i > 0) Box(Modifier.width(1.dp).height(44.dp).background(t.divider))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label.uppercase(), style = axLabel(12.sp), color = t.secondary, maxLines = 1)
                    Text(value, style = Condensed.copy(fontSize = 26.sp), color = c, maxLines = 1)
                }
            }
        }
    }
}

/** Direct SNR of both radios on the latest direct pairs: A solid with circles, B dashed with squares. */
@Composable
private fun AxSnrChart(pairs: List<Pair<Double, Double>>) {
    val t = Ax.tk
    val shown = pairs.takeLast(24)
    val measurer = rememberTextMeasurer()
    AxPanel {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Direct SNR", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text)
                Spacer(Modifier.width(10.dp))
                Text("dB", fontSize = 14.sp, color = t.secondary, modifier = Modifier.weight(1f))
                AxLineKey(t.accent, dashed = false); Text(" A", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.accent)
                Spacer(Modifier.width(12.dp))
                AxLineKey(t.information, dashed = true); Text(" B", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = t.information)
            }
            if (shown.isEmpty()) {
                Text("No direct pairs yet. The chart fills as both radios hear the same sender straight from it.", fontSize = 14.sp,
                    color = t.secondary, modifier = Modifier.padding(vertical = 18.dp))
                return@Column
            }
            val maxAbs = shown.maxOf { maxOf(abs(it.first), abs(it.second)) }
            val span = maxOf(8.0, ceil(maxAbs / 4.0) * 4.0)
            val labelStyle = TextStyle(color = t.secondary, fontSize = 12.sp, fontFamily = MonoFamily, fontWeight = FontWeight.SemiBold)
            val desc = "Direct SNR of radio A and radio B on the latest ${shown.size} pairs"
            Canvas(Modifier.fillMaxWidth().height(132.dp).semantics { contentDescription = desc }) {
                val left = 30.dp.toPx(); val top = 8.dp.toPx(); val bottom = size.height - 8.dp.toPx()
                fun y(v: Double) = (top + (span - v) / (2 * span) * (bottom - top)).toFloat()
                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                for ((v, label) in listOf(span to "+${span.toInt()}", 0.0 to "0", -span to "−${span.toInt()}")) {
                    drawLine(t.divider, Offset(left, y(v)), Offset(size.width, y(v)), 1.dp.toPx(), pathEffect = dash)
                    val lay = measurer.measure(label, labelStyle)
                    drawText(lay, topLeft = Offset(0f, y(v) - lay.size.height / 2f))
                }
                val n = shown.size
                fun x(i: Int) = if (n == 1) (left + size.width) / 2 else left + 6.dp.toPx() + i * (size.width - left - 12.dp.toPx()) / (n - 1)
                val pa = Path(); val pb = Path()
                shown.forEachIndexed { i, (a, b) ->
                    if (i == 0) { pa.moveTo(x(i), y(a)); pb.moveTo(x(i), y(b)) } else { pa.lineTo(x(i), y(a)); pb.lineTo(x(i), y(b)) }
                }
                drawPath(pb, t.information, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
                drawPath(pa, t.accent, style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round))
                val step = maxOf(1, n / 6)
                for (i in 0 until n step step) {
                    val (a, b) = shown[i]
                    val s = 6.dp.toPx()
                    drawRect(t.information, Offset(x(i) - s / 2, y(b) - s / 2), Size(s, s))
                    drawCircle(t.accent, 4.dp.toPx(), Offset(x(i), y(a)))
                }
            }
            Text(if (pairs.size > shown.size) "Latest ${shown.size} of ${pairs.size} direct pairs shown" else "${shown.size} paired readings shown",
                fontSize = 13.sp, color = t.secondary)
        }
    }
}

/** A short line sample for a chart key: solid or dashed. */
@Composable
private fun AxLineKey(c: Color, dashed: Boolean) {
    Canvas(Modifier.size(width = 22.dp, height = 10.dp)) {
        drawLine(c, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.4.dp.toPx(),
            pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null)
    }
}

/** Why the equipment verdict is withheld, as a title and one line, and whether the setup check can fix it. */
private fun withheld(d: AxCompareData): Triple<String, String, Boolean> {
    val s = d.snr
    if (s == null || s.n < Results.MIN_PAIRED) return Triple("Not enough direct pairs yet",
        "${s?.n ?: 0} of ${Results.MIN_PAIRED} packets heard straight from the sender by both radios.", false)
    return when {
        d.measured == false -> Triple("No equipment verdict", "The radios were over 100 m apart, so the difference includes location.", false)
        !d.together && d.measured != true -> Triple("No equipment verdict yet",
            "Side-by-side placement isn't confirmed. The phone cannot verify separation.", true)
        else -> Triple("No clear difference", "Median ${axDb(s.median)} dB, but pairs vary from ${axDb(s.p25)} to ${axDb(s.p75)} dB.", false)
    }
}

@Composable
private fun AxVerdictPanel(d: AxCompareData, onSetup: () -> Unit) {
    val t = Ax.tk
    val s = d.snr
    val named = s != null && (d.verdict == Verdict.GOOD || d.verdict == Verdict.SAME)
    if (named && s != null) {
        AxPanel(highlight = true) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val title = when {
                    d.verdict == Verdict.SAME -> "A and B heard about the same"
                    s.median > 0 -> "A heard ${axDb(s.median).removePrefix("+")} dB higher"
                    else -> "B heard ${axDb(-s.median).removePrefix("+")} dB higher"
                }
                Text(title, style = Condensed.copy(fontSize = 23.sp), color = t.accent)
                Text("Median of ${s.n} direct pairs · Same preset and frequency", fontSize = 14.sp, color = t.text)
                Text(when {
                    d.demo -> "Demo: the made-up radios count as side by side."
                    d.measured == true -> "Each radio's own positions put them within 100 m."
                    else -> "Side by side confirmed for this run."
                }, fontSize = 13.sp, color = t.secondary)
            }
        }
    } else {
        val (title, body, fixable) = withheld(d)
        AxNotice(title, body, onClick = if (fixable) onSetup else null)
        if (fixable) AxSecondaryButton("Check the setup", Modifier.fillMaxWidth(), icon = "check", onClick = onSetup)
    }
}

// ------------------------------------------------------------------ frame 26

private fun n(v: Int?) = v?.toString() ?: "—"

@Composable
private fun ColumnScope.AxCompareCounted(d: AxCompareData, onBack: () -> Unit) {
    val t = Ax.tk
    val c = d.counted
    AxSection("What counted")
    val left = if (c.identities != null && c.scored != null) c.identities - c.scored else null
    AxColorStats(listOf(Triple("Scored", n(c.scored), t.text), Triple("Left out", n(left), if ((left ?: 0) > 0) t.warning else t.text),
        Triple("Total", n(c.identities), t.text)))
    Text("A packet identity is one sender and packet ID. Each radio logs only the first copy it hears; its firmware drops repeats. " +
        "The test radios' own packets and packets queued late are not counted.", fontSize = 13.sp, color = t.secondary)

    AxSection("Receptions")
    AxPanel {
        AxValueRow("Logged by A", n(c.receptionsA))
        AxValueRow("Logged by B", n(c.receptionsB), divider = false)
    }

    AxSection("Packet identities")
    AxPanel {
        AxValueRow("Heard by both", n(c.both))
        AxValueRow("Only A / only B", "${n(c.aOnly)} / ${n(c.bOnly)}")
        AxValueRow("Other heard only a repeat", n(c.oneHeardRepeat))
        AxValueRow("Different settings", n(c.differentSettings), valueColor = warnIf(c.differentSettings))
        AxValueRow("Settings unknown", n(c.unknownSettings), valueColor = warnIf(c.unknownSettings))
        AxValueRow("Other radio not logging", n(c.notLogging), valueColor = warnIf(c.notLogging))
        AxValueRow("Ambiguous packet ID", n(c.ambiguous), valueColor = warnIf(c.ambiguous))
        AxValueRow("Only through a repeater", n(c.relayedOnly), valueColor = warnIf(c.relayedOnly), divider = false)
    }

    AxSection("Signal comparison")
    AxPanel {
        AxValueRow("Both direct", n(c.direct), valueColor = t.accent)
        AxValueRow("Path not reported", n(c.pathUnknown))
        AxValueRow("Direct SNR difference", c.snr?.let { "${axDb(it.median)} dB median" } ?: "—", divider = false)
    }
    c.snr?.let { s ->
        Text("A − B on ${s.n} direct pairs with both readings: middle half ${axDb(s.p25)} to ${axDb(s.p75)} dB.", fontSize = 13.sp, color = t.secondary)
    }
    AxInfoNote("Only direct pairs set the dB result", c.both?.let { "All $it still count as shared receptions." })
    c.countVerdict?.let {
        AxSection("Packet count result")
        Text(it, fontSize = 14.sp, color = t.text)
    }
    AxSecondaryButton("Return to comparison", Modifier.fillMaxWidth(), icon = "left", onClick = onBack)
}

@Composable
private fun warnIf(v: Int?): Color = if ((v ?: 0) > 0) Ax.tk.warning else Ax.tk.text

/** A panel outlined in the information colour with an info mark: a title and one line. */
@Composable
internal fun AxInfoNote(title: String, body: String?, modifier: Modifier = Modifier, link: String? = null, onLink: (() -> Unit)? = null) {
    val t = Ax.tk
    val shape = RoundedCornerShape(10.dp)
    Row(modifier.fillMaxWidth().clip(shape).background(t.information.copy(alpha = if (t.dark) 0.10f else 0.08f))
        .border(t.outlineWidth.dp, t.information.copy(alpha = if (t.dark) 0.7f else 1f), shape).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AxIcon("info", size = 22.dp, tint = t.information)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.information)
            if (body != null) Text(body, fontSize = 14.sp, color = t.text)
        }
        if (link != null && onLink != null) Box(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = link, onClick = onLink), contentAlignment = Alignment.Center) {
            Text(link, style = Condensed.copy(fontSize = 15.sp), color = t.accent, maxLines = 1)
        }
    }
}

// ------------------------------------------------------------------ frame 27

@Composable
private fun ColumnScope.AxCompareSetup(d: AxCompareData, setup: AxSetupData, onTogether: (Boolean) -> Unit, onBack: () -> Unit) {
    val t = Ax.tk
    AxSection("Check the setup")
    AxRadioPair(d)
    fun find(title: String) = setup.checks.firstOrNull { it.title == title }
    val placement = when {
        d.measured == true -> "Within 100 m" to t.accent
        d.measured == false -> "Over 100 m apart" to t.warning
        d.together -> "Confirmed" to t.accent
        else -> "Unconfirmed" to t.warning
    }
    AxPanel {
        AxMatchRow("Preset", find("Same preset"))
        AxMatchRow("Frequency", find("Same frequency slot"))
        AxMatchRow("Region", find("Same region"))
        AxValueRow("Position source", setup.positionSource, valueColor = t.secondary)
        AxValueRow("Placement", placement.first, valueColor = placement.second, divider = false)
    }
    if (d.measured == null && !d.together) AxNotice("No equipment verdict yet", "The phone cannot verify separation.")
    Text("Were both radios together for the full run?", fontSize = 16.sp, color = t.text, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AxSecondaryButton("Unsure", Modifier.weight(0.8f)) { onTogether(false) }
        AxPrimaryButton(if (d.together) "Side by side" else "Yes, side by side", Modifier.weight(1.25f), icon = "check") { onTogether(true) }
    }
    Text(if (d.together) "Confirmed for this run. Unsure takes it back." else "Within about 10 m of each other. Counts and signal show either way.",
        fontSize = 13.sp, color = t.secondary)
    val others = setup.checks.filter { it.title !in setOf("Same preset", "Same frequency slot", "Same region") }
    if (others.isNotEmpty()) {
        AxSection("Other checks")
        AxPanel {
            others.forEachIndexed { i, c -> AxCheckRow(c, divider = i < others.lastIndex) }
        }
        Text("Missed packets can be this app's fault: a Bluetooth or USB link can drop or delay packets without any sign. " +
            "For the fairest result, swap the antennas (or the radios) and run again: a real difference follows the equipment.",
            fontSize = 13.sp, color = t.secondary)
    }
    AxSecondaryButton("Return to comparison", Modifier.fillMaxWidth(), icon = "left", onClick = onBack)
}

/** One setting both radios must share: Matches, Differs, Not reported (or "—" when the app has no check for it). */
@Composable
private fun AxMatchRow(label: String, c: SetupCheck?) {
    val t = Ax.tk
    AxValueRow(label, when (c?.state) { CheckState.OK -> "Matches"; CheckState.WARN -> "Differs"; CheckState.ASK -> "Not reported"; null -> "—" },
        valueColor = when (c?.state) { CheckState.OK -> t.accent; CheckState.WARN -> t.warning; else -> t.secondary })
}

/** A setup check: its title and detail, and its state at the right. */
@Composable
private fun AxCheckRow(c: SetupCheck, divider: Boolean) {
    val t = Ax.tk
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(c.title, fontSize = 15.sp, color = t.text, fontWeight = FontWeight.Medium)
                Text(c.detail, fontSize = 13.sp, color = t.secondary)
            }
            Text(when (c.state) { CheckState.OK -> "OK"; CheckState.WARN -> "Fix"; CheckState.ASK -> "Check" }, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold, color = when (c.state) { CheckState.OK -> t.accent; CheckState.WARN -> t.warning; CheckState.ASK -> t.secondary })
        }
        if (divider) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(t.divider))
    }
}

/** The Stop key of a page: filled red, 50 dp. */
@Composable
internal fun AxStopButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val t = Ax.tk
    Row(modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(8.dp)).background(t.stopFill)
        .clickable(onClickLabel = text, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        AxIcon("stop", size = 20.dp, tint = t.stopText); Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.stopText, maxLines = 1)
    }
}

// ------------------------------------------------------------------ demo

/**
 * The Compare demo in Astra's layout: two made-up radios from the same generator as the classic demo console, labelled DEMO.
 * Nothing is sent, received or saved. Values the demo does not make up (settings, positions) show as "—".
 */
@Composable
internal fun AxCompareDemo(model: UiModel) {
    val demo = remember { CompareDemo(seed = 7) }
    val mark = remember { TimeSource.Monotonic.markNow() }
    val points = remember { mutableStateListOf<DualPoint>() }
    LaunchedEffect(Unit) {
        var t = -48_000L
        while (t < 0) { points += demo.next(t); t += demo.gapMs() }
        while (true) {
            delay(250)
            val now = mark.elapsedNow().inWholeMilliseconds
            if (now >= t) {
                if (!demo.sendsProbe()) points += demo.next(now)          // the classic console shows probes; here they are skipped
                if (points.size > 5_000) points.removeAt(0)
                t = now + demo.gapMs()
            }
        }
    }
    var part by remember { mutableStateOf(AxComparePart.MAIN) }
    var together by remember { mutableStateOf(true) }
    val list = points.toList()
    val pairs = list.filter { it.cls == PairClass.BOTH && it.snrA != null && it.snrB != null }.map { it.snrA!! to it.snrB!! }
    val snr = Stats.summary(pairs.map { it.first - it.second })
    val aOnly = list.count { it.cls == PairClass.MOBILE_ONLY }; val bOnly = list.count { it.cls == PairClass.REFERENCE_ONLY }
    val both = list.count { it.cls == PairClass.BOTH }
    val data = AxCompareData("Demo radio A", "Demo radio B", DeviceArt.BARE_PCB, DeviceArt.COMPLETE_UNIT, null, null,
        aOnly, both, bOnly, pairs, snr, axSignalVerdict(snr, together, apart = false), together, null,
        AxCounted(list.count { it.heardA }, list.count { it.heardB }, list.size, list.size, 0, 0, 0, 0, 0, both, aOnly, bOnly, 0,
            pairs.size, both - pairs.size, snr, null), demo = true)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AxInfoNote("Demo comparison", "Two made-up radios, A on the better antenna. Nothing is sent, received or saved.",
            link = "Close", onLink = { model.compareDemo = false })
        AxComparePages(data, AxSetupData(emptyList(), "Demo"), part, { part = it }, { together = it })
    }
}
