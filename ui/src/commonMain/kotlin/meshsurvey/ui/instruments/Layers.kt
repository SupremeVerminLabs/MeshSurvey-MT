package meshsurvey.ui.instruments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.analysis.DualPoint
import meshsurvey.core.analysis.DualScore
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TxStatus
import meshsurvey.core.proto.MeshEnums
import meshsurvey.ui.Dimens
import meshsurvey.ui.DualColors
import meshsurvey.ui.MonoFamily
import meshsurvey.ui.Pal
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Show more GUI on Compare and Link test (Astra kit, implementation/commonMain/Controls.kt), wired to the app's own data.
 * Everything here only draws what the screen already counted: no layer can send, stop, reset, pair or export anything, and the
 * standard counts, warnings, Stop and exports stay outside these branches.
 */

private val plotInk = Color(0xFF0B1512)

/** Text colours that keep their contrast on the light and the dark pages (the palette's greens are made for dark). */
private object Ink {
    private val light: Boolean @Composable get() = MaterialTheme.colorScheme.background.luminance() > .5f
    val muted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val ok: Color @Composable get() = if (light) Color(0xFF2E7D32) else Pal.ok
    val warn: Color @Composable get() = if (light) Color(0xFF8A5A00) else Pal.warn
}
private val okGreen = Color(0xFF3CC47C)
private val relayGold = Color(0xFFFFB020)
private val pendingBlue = Color(0xFF64B9FF)
private val unknownFog = Color(0xFF8A9A92)

@Composable private fun Toggle(label: String, on: Boolean, tag: String, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = Dimens.touch), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = change, modifier = Modifier.testTag(tag).semantics { contentDescription = label })
    }
}

/** Settings > Appearance: how much extra drawing the app shows. Writes only the visual settings record. */
@Composable
fun VisualDetail(settings: VisualSettings, save: (VisualSettings) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Visual detail", fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Detail.entries.forEach { d ->
                FilterChip(settings.level == d, { save(settings.copy(level = d)) }, { Text(d.label) },
                    Modifier.heightIn(min = Dimens.touch).testTag("visual.${d.name.lowercase()}"))
            }
        }
        Text(when (settings.level) {
            Detail.MINIMAL -> "No extra charts or pictures, and no decorative motion."
            Detail.STANDARD -> "The usual screens. Compare and Link test show no extra layers."
            Detail.ENHANCED -> "Compare and Link test show every layer you have ticked."
            Detail.CUSTOM -> "Each screen follows its own Show more GUI switch."
        }, fontSize = 12.sp, color = Ink.muted)
        Toggle("Motion", settings.motion, "visual.motion") { save(settings.copy(motion = it)) }
        Toggle("First-launch galaxy", settings.intro, "visual.intro") { save(settings.copy(intro = it)) }
        Text("Rendering quality", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Quality.entries.forEach { q ->
                FilterChip(settings.quality == q, { save(settings.copy(quality = q)) }, { Text(q.label) },
                    Modifier.heightIn(min = Dimens.touch).testTag("quality.${q.name.lowercase()}"))
            }
        }
        Text(when (settings.quality) {
            Quality.FULL -> "The 3D view and the network graph draw at full detail, with glows and moving packets."
            Quality.BALANCED -> "A coarser 3D ground for smoother turning; the network graph is unchanged."
            Quality.SAVER -> "The coarsest 3D ground, and the network graph drops its glows and moving packets. Easier on older phones and the battery."
        }, fontSize = 12.sp, color = Ink.muted)
    }
}

/** The Show more GUI switch and the Layers list for one screen. Changing either switches Visual detail to Custom. */
@Composable
fun LayerPicker(settings: VisualSettings, panel: Panel, save: (VisualSettings) -> Unit) {
    val p = settings.effective(panel)
    var expanded by remember(panel) { mutableStateOf(false) }
    val active = panel == Panel.LINK_TEST
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Show more GUI", Modifier.weight(1f), fontWeight = FontWeight.Bold)
            TextButton(onClick = { expanded = !expanded }, Modifier.heightIn(min = Dimens.touch).testTag("layers.${panel.name}")) {
                Text(if (expanded) "Hide layers" else "Layers")
            }
            Switch(checked = p.showMoreGui, onCheckedChange = { save(settings.edit(panel, p.copy(showMoreGui = it))) },
                modifier = Modifier.testTag("more.${panel.name}").semantics { contentDescription = "Show more GUI" })
        }
        if (expanded) {
            if (!p.showMoreGui) Text("These appear when Show more GUI is on.", fontSize = 12.sp, color = Ink.muted)
            Extra.entries.forEach { item ->
                Toggle(layerLabel(item, active), p.chosen(item), "layer.${panel.name}.${item.key}") { save(settings.edit(panel, p.choose(item, it))) }
            }
        }
    }
}

fun layerLabel(item: Extra, linkTest: Boolean) = when (item) {
    Extra.DEVICES -> "Radio cards"
    Extra.EVENTS -> "Packet history"
    Extra.TREND -> if (linkTest) "ACK trend" else "Signal trend"
    Extra.DETAIL -> if (linkTest) "Delivery details" else "Pairing details"
}

@Composable
fun OptionalLayers(prefs: DisplayPrefs, devices: @Composable () -> Unit, history: @Composable () -> Unit,
                   trend: @Composable () -> Unit, detail: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (prefs.visible(Extra.DEVICES)) devices()
        if (prefs.visible(Extra.EVENTS)) history()
        if (prefs.visible(Extra.TREND)) trend()
        if (prefs.visible(Extra.DETAIL)) detail()
    }
}

// ---- Radio cards ------------------------------------------------------------------------------------------------------

/** What the app knows about one radio. Null stays "not reported", never a guess. */
data class RadioCard(val tag: String, val name: String, val model: String?, val firmware: String?, val preset: String?,
                     val frequency: String?, val txPowerDbm: Int?, val link: String?, val note: String? = null)

@Composable
fun RadioCards(cards: List<RadioCard>, colors: List<Color>) {
    Row(Modifier.fillMaxWidth().testTag("layer.devices"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        cards.forEachIndexed { i, c ->
            Card(Modifier.weight(1f)) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("${c.tag} · ${c.name}", fontWeight = FontWeight.Bold, color = colors.getOrElse(i) { Color.Unspecified }, fontSize = 13.sp, maxLines = 1)
                    Canvas(Modifier.fillMaxWidth().height(34.dp)) {
                        // a plain radio outline: box and mast, the same for every model (no pretend product photo)
                        val col = colors.getOrElse(i) { unknownFog }
                        val w = min(size.width * .5f, 70.dp.toPx()); val left = (size.width - w) / 2
                        drawRect(col.copy(alpha = .25f), Offset(left, size.height * .45f), Size(w, size.height * .5f))
                        drawRect(col, Offset(left + w * .78f, 0f), Size(3.dp.toPx(), size.height * .5f))
                    }
                    Fact("Model", c.model ?: "not reported (generic outline)")
                    Fact("Firmware", c.firmware)
                    Fact("Preset", c.preset)
                    Fact("Frequency", c.frequency)
                    Fact("TX power", c.txPowerDbm?.let { "$it dBm" })
                    Fact("Link", c.link)
                    c.note?.let { Text(it, fontSize = 11.sp, color = Ink.muted) }
                }
            }
        }
    }
}

@Composable private fun Fact(label: String, value: String?) =
    Text("$label: ${value ?: "not reported"}", fontSize = 11.sp, color = if (value == null) Ink.muted else Color.Unspecified, maxLines = 2)

// ---- Compare: packet history and signal trend --------------------------------------------------------------------------

/** One scored packet of a two-radio run. A null SNR is a gap in the trend, never zero. */
data class Heard(val a: Boolean, val b: Boolean, val aDb: Float?, val bDb: Float?)

fun heardOf(p: DualPoint) = Heard(p.heardA, p.heardB, p.snrA?.toFloat(), p.snrB?.toFloat())

@Composable
fun PairHistory(events: List<Heard>, trend: Boolean) {
    val tail = events.takeLast(20)
    val tag = if (trend) "layer.trend" else "layer.events"
    if (tail.isEmpty()) { Text("Waiting for packets heard by either radio in this run.", Modifier.testTag(tag), fontSize = 12.sp, color = Ink.muted); return }
    val description = if (trend) "Signal (SNR, dB)" else "Who heard each packet"
    val values = tail.flatMap { listOfNotNull(it.aDb, it.bDb) }.filter { it.isFinite() }
    val lo = min(-15f, values.minOrNull() ?: 0f)
    val hi = max(5f, values.maxOrNull() ?: 0f)
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("$description · last ${tail.size} scored packets", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(34.dp), verticalArrangement = Arrangement.SpaceBetween) {
                if (trend) { Text("${hi.roundToInt()}", fontSize = 10.sp, color = Ink.muted); Text("${lo.roundToInt()}", fontSize = 10.sp, color = Ink.muted) }
                else { Text("A", fontSize = 11.sp, color = DualColors.textA); Text("B", fontSize = 11.sp, color = DualColors.textB) }
            }
            Canvas(Modifier.weight(1f).height(92.dp).semantics {
                contentDescription = "$description. A heard ${tail.count { it.a }}, B heard ${tail.count { it.b }} of ${tail.size}."
            }) {
                drawRect(plotInk)
                val dx = size.width / tail.size
                for (a in listOf(true, false)) {
                    var last: Offset? = null
                    val c = if (a) DualColors.a else DualColors.b
                    for ((i, item) in tail.withIndex()) {
                        val heard = if (a) item.a else item.b
                        val db = if (a) item.aDb else item.bDb
                        if (!trend) {
                            drawRect(if (heard) c else unknownFog.copy(alpha = .2f), Offset((i + .1f) * dx, size.height * (if (a) .1f else .55f)), Size(dx * .8f, size.height * .35f))
                        } else if (!heard || db == null || !db.isFinite()) last = null
                        else {
                            val p = Offset((i + .5f) * dx, size.height * (.9f - .8f * (db - lo) / (hi - lo)))
                            last?.let { drawLine(c, it, p, 2 * density) }
                            drawCircle(c, 2.4f * density, p)
                            last = p
                        }
                    }
                }
            }
        }
        Text(if (trend) "A blue, B pink, oldest on the left. A break means that radio did not hear the packet or gave no SNR."
            else "Filled: heard. Faint: not heard. ${tail.count { it.a }} heard by A, ${tail.count { it.b }} by B.", fontSize = 11.sp, color = Ink.muted)
    }
}

/** Compare's pairing details: what the score counts, what it leaves out and why. */
@Composable
fun PairingDetails(s: DualScore) {
    Column(Modifier.fillMaxWidth().testTag("layer.detail"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Pairing details", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Text("Scored: ${s.both} heard by both · ${s.aOnly} only A · ${s.bOnly} only B", fontSize = 12.sp)
        Text("Left out: ${s.excludedLinkGaps} while a radio was not logging · ${s.excludedRelayed} relayed copies only · " +
            "${s.excludedOther} different settings or unclear id · ${s.excludedUnknownSettings} settings not known", fontSize = 12.sp)
        Text(s.pValue?.let { "Chance an even pair of radios splits at least this unevenly: ${pct(it)}" }
            ?: "No packet was heard by only one radio yet, so there is no split to test.", fontSize = 12.sp)
        s.dependsOnOneSender?.let { Text("The lead depends on packets from one sender, ${MeshEnums.nodeId(it)}.", fontSize = 12.sp, color = Ink.warn) }
        if (s.needsCoLocation) Text("No leader is named until you tick that the radios are side by side.", fontSize = 12.sp, color = Ink.muted)
    }
}

private fun pct(p: Double): String = when {
    p < 0.001 -> "under 0.1 %"
    p < 0.1 -> "${(p * 1000).roundToInt() / 10.0} %"
    else -> "${(p * 100).roundToInt()} %"
}

// ---- Link test: ACK history and delivery details ----------------------------------------------------------------------

enum class Delivery(val label: String) { DESTINATION_ACK("ACK from B"), RELAY_ONLY("relay only"), UNKNOWN("unknown"), PENDING("pending") }

/** Only a destination ACK counts as delivered. A relay, a refusal, a timeout or "no ACK" is never upgraded. */
fun deliveryOf(s: TxStatus) = when (s) {
    TxStatus.DELIVERED -> Delivery.DESTINATION_ACK
    TxStatus.RELAY_OBSERVED -> Delivery.RELAY_ONLY
    TxStatus.SENT -> Delivery.PENDING
    TxStatus.REJECTED, TxStatus.NO_ACK, TxStatus.NOT_TRANSMITTED, TxStatus.UNKNOWN -> Delivery.UNKNOWN
}

private fun colorOf(d: Delivery) = when (d) {
    Delivery.DESTINATION_ACK -> okGreen
    Delivery.RELAY_ONLY -> relayGold
    Delivery.PENDING -> pendingBlue
    Delivery.UNKNOWN -> unknownFog
}

/** The requests of this test session in send order. A late ACK has already updated its own request, so it moves that bar. */
@Composable
fun AckHistory(events: List<Delivery>, trend: Boolean) {
    val tag = if (trend) "layer.trend" else "layer.events"
    if (events.isEmpty()) { Text("Waiting for test requests in this session. Nothing is sent until you press Send or Start.", Modifier.testTag(tag), fontSize = 12.sp, color = Ink.muted); return }
    val rows = events.takeLast(20)
    val n = events.size
    val last = events.takeLast(10)
    val acked = last.count { it == Delivery.DESTINATION_ACK }
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(if (trend) "Destination ACKs · $acked of ${last.size} recent requests" else "Last ${rows.size} test requests", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Canvas(Modifier.fillMaxWidth().height(72.dp).semantics {
            contentDescription = Delivery.entries.joinToString(", ") { d -> "${rows.count { it == d }} ${d.label}" }
        }) {
            drawRect(plotInk)
            val dx = size.width / rows.size
            rows.forEachIndexed { i, d ->
                val end = n - rows.size + i + 1
                val range = events.subList(max(0, end - 10), end)
                val fraction = if (!trend) 1f else range.count { it == Delivery.DESTINATION_ACK }.toFloat() / range.size
                val c = if (trend) okGreen else colorOf(d)
                drawRect(c, Offset((i + .1f) * dx, size.height * (.9f - .8f * fraction)), Size(dx * .8f, size.height * .8f * fraction))
            }
        }
        Text(if (trend) "Share of the 10 requests up to each bar that B acknowledged. Pending requests count as not yet acknowledged."
            else Delivery.entries.joinToString(" · ") { d -> "${legendColour(d)} ${d.label} ${rows.count { it == d }}" }, fontSize = 11.sp, color = Ink.muted)
    }
}

private fun legendColour(d: Delivery) = when (d) {
    Delivery.DESTINATION_ACK -> "green"
    Delivery.RELAY_ONLY -> "amber"
    Delivery.PENDING -> "blue"
    Delivery.UNKNOWN -> "grey"
}

/** Link test's delivery details: the last requests by packet id, newest first, with what the radio reported. */
@Composable
fun DeliveryDetails(txs: List<TestTx>, time: (Long) -> String) {
    Column(Modifier.fillMaxWidth().testTag("layer.detail"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Delivery details", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        if (txs.isEmpty()) { Text("No requests yet in this session.", fontSize = 12.sp, color = Ink.muted); return@Column }
        txs.takeLast(10).reversed().forEach { t ->
            val d = deliveryOf(t.status)
            Text("#${t.seq} ${time(t.sentMs)} id ${t.packetId?.toString(16) ?: "?"} · ${d.label}" +
                (if (t.status.name != d.name && d == Delivery.UNKNOWN) " (${t.status.name.lowercase().replace('_', ' ')})" else "") +
                (t.routingError?.let { " · $it" } ?: "") + (t.hopLimit?.let { " · hop limit $it" } ?: ""),
                fontSize = 12.sp, fontFamily = MonoFamily, color = if (d == Delivery.DESTINATION_ACK) Ink.ok else Color.Unspecified)
        }
        Text("Only an ACK from B, or B's own log, shows that B received a request.", fontSize = 11.sp, color = Ink.muted)
    }
}
