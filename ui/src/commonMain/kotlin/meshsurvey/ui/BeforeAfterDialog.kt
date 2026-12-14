@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.toolkit.BeforeAfter

/**
 * Field Edition "Before and after": one radio listens, the user changes one thing (antenna, height, cable, spot), the radio
 * listens again, and the same transmitters are compared. RX only. The two windows are kept in the toolkit's settings, so the
 * test survives closing the screen or the app.
 */
@Composable
fun BeforeAfterDialog(model: UiModel, onClose: () -> Unit) {
    val store = model.station.store
    val all by model.station.receivers.collectAsState()
    val live = all.filter { !model.station.isSimulated(it) && it.radio.info.myNodeNum != null }
    // receiver, before start, before end, after start, after end (0 = not yet)
    var st by remember { mutableStateOf(parseState(store.getMeta("before_after"))) }
    fun save(s: List<Long>) { st = s; store.setMeta("before_after", s.joinToString(",")) }
    var now by remember { mutableStateOf(model.engine.clock.wallMs()) }
    var count by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { now = model.engine.clock.wallMs(); kotlinx.coroutines.delay(1000) } }
    val receiver = st[0].takeIf { it != 0L } ?: live.firstOrNull()?.radio?.info?.myNodeNum
    val (bS, bE, aS, aE) = listOf(st[1], st[2], st[3], st[4])
    val step = when { bS == 0L -> 0; bE == 0L -> 1; aS == 0L -> 2; aE == 0L -> 3; else -> 4 }
    val runStart = if (step == 1) bS else if (step == 3) aS else 0L
    LaunchedEffect(step, receiver, now / 5000) {
        count = if (runStart > 0 && receiver != null)
            store.countObservations(ObsFilter(fromMs = runStart, toMs = now, receiverNode = receiver)) else 0
    }
    val result = remember(st) {
        if (step == 4 && receiver != null) BeforeAfter.compare(BeforeAfter.Window(bS, bE), BeforeAfter.Window(aS, aE),
            store.observations(ObsFilter(fromMs = bS, toMs = bE, receiverNode = receiver)),
            store.observations(ObsFilter(fromMs = aS, toMs = aE, receiverNode = receiver))) else null
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Before and after", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Test one change with one radio: an antenna, a height, a cable or a spot. Listen, make the change, listen again. " +
                        "The same transmitters are compared by signal. RX only, sends nothing. Works with only your own radio.",
                        fontSize = 13.sp, color = Pal.muted)
                    if (live.isEmpty() && receiver == null) { Text(radiosWhere("Connect a radio in Radios first."), color = Pal.warn); return@Column }
                    if (step == 0 && live.size > 1) {
                        Text("Radio", fontWeight = FontWeight.Bold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            live.forEach { e ->
                                val n = e.radio.info.myNodeNum!!
                                FilterChip(selected = n == receiver, onClick = { save(listOf(n, 0, 0, 0, 0)) },
                                    label = { Text(radioName(e.radio.info.protocol, n, e.radio.info.preset)) }, modifier = Modifier.heightIn(min = Dimens.touch))
                            }
                        }
                    } else receiver?.let { r -> Text("Radio: " + radioName(live.firstOrNull { e -> e.radio.info.myNodeNum == r }?.radio?.info?.protocol, r, null), fontSize = 13.sp) }

                    @Composable fun stepLine(n: Int, text: String) = Text("${if (step > n) "✓" else "${n + 1}."} $text",
                        fontWeight = if (step == n || (n == 1 && step == 1) || (n == 3 && step == 3)) FontWeight.Bold else FontWeight.Normal,
                        color = if (step > n) Pal.muted else androidx.compose.ui.graphics.Color.Unspecified)
                    stepLine(0, "Listen as it is now, 10 to 15 minutes")
                    stepLine(2, "Change one thing and keep everything else the same")
                    stepLine(3, "Listen again, about as long")

                    when (step) {
                        0 -> Button(enabled = receiver != null, onClick = { save(listOf(receiver!!, now, 0, 0, 0)) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Start listening (before)") }
                        1, 3 -> {
                            Text("${if (step == 1) "Before" else "After"}: ${mins(now - runStart)} · $count packets heard", fontSize = 15.sp)
                            Button(onClick = { save(if (step == 1) listOf(receiver!!, bS, now, 0, 0) else listOf(receiver!!, bS, bE, aS, now)) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) {
                                Text(if (step == 1) "Stop: I'm ready to make the change" else "Stop and compare")
                            }
                        }
                        2 -> {
                            Text("Before: ${mins(bE - bS)} recorded. Make your change now: swap the antenna, raise the mast, change the " +
                                "cable or move. Leave the radio's settings alone.", fontSize = 13.sp)
                            Button(onClick = { save(listOf(receiver!!, bS, bE, now, 0)) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Start listening (after)") }
                        }
                    }
                    result?.let { r ->
                        HorizontalDivider()
                        Text(r.headline(), fontWeight = FontWeight.Bold,
                            color = when (r.verdict) { BeforeAfter.Verdict.BETTER -> Pal.ok; BeforeAfter.Verdict.WORSE -> Pal.bad; else -> androidx.compose.ui.graphics.Color.Unspecified })
                        r.medianDeltaRssi?.let { Text("RSSI on the median transmitter: ${signed(it)} dB", fontSize = 13.sp) }
                        Text("Heard ${r.beforePackets} packets in ${mins(r.before.endMs - r.before.startMs)} before, ${r.afterPackets} in " +
                            "${mins(r.after.endMs - r.after.startMs)} after.", fontSize = 13.sp)
                        r.cautions().forEach { Text(it, fontSize = 13.sp, color = Pal.warn) }
                        r.common.take(12).forEach { c ->
                            Text("${c.heardId.substringAfter(':')}: ${c.deltaSnr?.let { signed(it) + " dB SNR" } ?: "no SNR"}" +
                                " (${c.beforeN} → ${c.afterN} heard)", fontSize = 13.sp)
                        }
                        if (r.common.size > 12) Text("…and ${r.common.size - 12} more", fontSize = 12.sp, color = Pal.muted)
                        if (r.onlyAfter.isNotEmpty()) Text("Only after: ${r.onlyAfter.joinToString { it.substringAfter(':') }}", fontSize = 12.sp, color = Pal.muted)
                        if (r.onlyBefore.isNotEmpty()) Text("Only before: ${r.onlyBefore.joinToString { it.substringAfter(':') }}", fontSize = 12.sp, color = Pal.muted)
                        Text("Signal is compared per transmitter heard on the air (a relayed packet counts for the relay). Only " +
                            "transmitters heard ${BeforeAfter.MIN_PER_NODE} or more times in both windows count.", fontSize = 12.sp, color = Pal.muted)
                    }
                    if (step > 0) OutlinedButton(onClick = { save(listOf(receiver ?: 0, 0, 0, 0, 0)) },
                        modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Start over") }
                }
            }
        }
    }
}

private fun parseState(s: String?): List<Long> =
    s?.split(',')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == 5 } ?: listOf(0, 0, 0, 0, 0)

internal fun radioName(p: MeshProtocol?, num: Long, preset: String?) =
    (if (p == MeshProtocol.MESHCORE) "MeshCore " else if (p == MeshProtocol.MESHTASTIC) "Meshtastic " else "") +
        MeshEnums.nodeId(num) + (preset?.let { " · $it" } ?: "")

private fun mins(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "${s / 60} min ${s % 60} s" }

private fun signed(v: Double): String = ((v * 10).toLong() / 10.0).let { if (v > 0) "+$it" else "$it" }
