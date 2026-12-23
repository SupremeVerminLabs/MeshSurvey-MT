@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package meshsurvey.ui

import androidx.compose.ui.platform.testTag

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import meshsurvey.core.toolkit.AntennaAim
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateMapOf


/**
 * Field Edition "Aim an antenna": pick a node you hear directly, then turn a directional antenna and watch the signal. RX only.
 * Optional: note readings while pointing each way, and the screen names the best direction once each has enough packets.
 * It can only update as often as that node transmits, which the screen says.
 */
@Composable
fun AntennaAimDialog(model: UiModel, onClose: () -> Unit) {
    val store = model.station.store
    val all by model.station.receivers.collectAsState()
    val live = all.filter { !model.station.isSimulated(it) && it.radio.info.myNodeNum != null }
    var receiver by remember { mutableStateOf(live.firstOrNull()?.radio?.info?.myNodeNum) }
    var now by remember { mutableStateOf(model.engine.clock.wallMs()) }
    LaunchedEffect(Unit) { while (true) { now = model.engine.clock.wallMs(); kotlinx.coroutines.delay(1000) } }
    var target by remember { mutableStateOf<String?>(null) }
    var start by remember { mutableStateOf(0L) }
    // direction label -> list of (from, to) windows; an open window has to = 0
    val marks = remember { mutableStateMapOf<String, List<Pair<Long, Long>>>() }
    var label by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<String?>(null) }
    /** A kept first bearing sweep, drawn as an outline under the second. */
    var firstPass by remember { mutableStateOf<List<meshsurvey.core.toolkit.BearingSweep.Bin>?>(null) }
    var openFrom by remember { mutableStateOf(0L) }

    // Recent direct transmitters to choose from (last 15 minutes), refreshed every 5 s; readings every 2 s while aiming.
    var choices by remember { mutableStateOf<List<Pair<String, Int>>>(emptyList()) }
    // the database reads run off the main thread (Dispatchers.Default), so the screen doesn't stutter as a sweep grows
    LaunchedEffect(receiver, now / 5000) {
        val r = receiver; val t0 = now
        choices = if (r == null) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { AntennaAim.aimable(store.observations(ObsFilter(fromMs = t0 - 15 * 60_000L, toMs = t0, receiverNode = r))) }.getOrDefault(emptyList())
        }
    }
    var readings by remember { mutableStateOf<List<AntennaAim.Reading>>(emptyList()) }
    LaunchedEffect(receiver, target, start, now / 2000) {
        val r = receiver; val t = target; val s0 = start; val t0 = now
        readings = if (r != null && t != null && s0 > 0) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { AntennaAim.readings(store.observations(ObsFilter(fromMs = s0, toMs = t0, receiverNode = r)), t) }.getOrDefault(emptyList())
        } else emptyList()
    }
    val readout = AntennaAim.now(readings, now)
    val verdict = AntennaAim.compare(marks.mapValues { (_, ws) -> readings.filter { rd -> ws.any { (a, b) -> rd.ms >= a && (b == 0L || rd.ms <= b) } } } +
        (open?.let { o -> mapOf(o to readings.filter { it.ms >= openFrom }) } ?: emptyMap()))

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = Dimens.gutter, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Aim an antenna", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Done") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Pick a node you hear directly, then turn your antenna slowly and watch the signal. RX only, sends nothing. " +
                        "The numbers change only when that node transmits.", fontSize = 13.sp, color = Pal.muted)
                    if (live.isEmpty()) { Text(radiosWhere("Connect a radio in Radios first."), color = Pal.warn); return@Column }
                    if (live.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        live.forEach { e ->
                            val n = e.radio.info.myNodeNum!!
                            FilterChip(selected = n == receiver, onClick = { receiver = n; target = null },
                                label = { Text(radioName(e.radio.info.protocol, n, e.radio.info.preset)) }, modifier = Modifier.heightIn(min = Dimens.touch))
                        }
                    }
                    if (target == null) {
                        Text("Heard directly in the last 15 minutes", fontWeight = FontWeight.Bold)
                        if (choices.isEmpty()) Text("Nothing heard directly yet. Keep the radio listening; nodes show here as they transmit.", fontSize = 13.sp)
                        val known = remember { model.engine.store.knownNodes() }
                        choices.take(12).forEach { (id, n) ->
                            OutlinedButton(onClick = { target = id; start = now; marks.clear(); open = null },
                                modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) {
                                Text("${transmitterLabel(model, id, known)} · $n packets", modifier = Modifier.weight(1f))
                            }
                        }
                        return@Column
                    }
                    Text("Aiming at ${target!!.substringAfter(':')}", fontWeight = FontWeight.Bold)
                    // The big readout: newest SNR, then median, peak hold and age.
                    Text(readout.last?.snr?.let { "${fmt(it, 1)} dB" } ?: "waiting…", fontSize = 56.sp, fontWeight = FontWeight.Bold)
                    Text("SNR of the newest packet" + (readout.last?.rssi?.let { " · RSSI $it dBm" } ?: ""), fontSize = 13.sp, color = Pal.muted)
                    Text("Median of last ${AntennaAim.RECENT}: ${readout.medianSnr?.let { fmt(it, 1) + " dB" } ?: "–"} · " +
                        "peak ${readout.peakSnr?.let { fmt(it, 1) + " dB" } ?: "–"} · ${readout.count} packets" +
                        (readout.ageS?.let { " · last ${it} s ago" } ?: ""), fontSize = 15.sp)
                    if (!readout.sure) Text("Fewer than ${AntennaAim.MIN_SURE} packets so far: the median can still move a lot.", fontSize = 12.sp, color = Pal.warn)
                    if ((readout.ageS ?: 0) > 120) Text("Nothing from this node for over 2 minutes. It may send rarely, or you have turned away from it.", fontSize = 12.sp, color = Pal.warn)

                    HorizontalDivider()
                    Text("Compare directions (optional)", fontWeight = FontWeight.Bold)
                    Text("Point one way, tap Start, wait for at least ${AntennaAim.MIN_SURE} packets, tap Stop. Repeat for each direction.", fontSize = 13.sp, color = Pal.muted)
                    // Bearing sweep (Astra 08 concept 05): note readings by true heading in 15° bins; tap a spoke to pick the heading.
                    val sweep = meshsurvey.core.toolkit.BearingSweep.bins(verdict.directions)
                    Text("Bearing sweep: tap the heading your antenna points at (true north), then note readings there.", fontSize = 13.sp, color = Pal.muted)
                    BearingSweepRose(sweep, firstPass, meshsurvey.core.toolkit.BearingSweep.indexOf(label), { i -> if (open == null) label = meshsurvey.core.toolkit.BearingSweep.label(i) })
                    meshsurvey.core.toolkit.BearingSweep.peak(sweep)?.let { pk ->
                        Text("Best sampled bin: ${meshsurvey.core.toolkit.BearingSweep.label(pk.index)} · ${pk.count} packets · ${fmt(pk.medianSnr!!, 1)} dB median. " +
                            "It describes this setup here, not where a transmitter is.", fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("aim.peak"))
                    }
                    val sampled = sweep.count { it.count > 0 }
                    if (sampled > 0) {
                        Text("$sampled of ${meshsurvey.core.toolkit.BearingSweep.BINS} bins sampled; empty bins stay empty, and a bin needs ${meshsurvey.core.toolkit.AntennaAim.MIN_SURE} packets to count.",
                            fontSize = 12.sp, color = Pal.muted)
                        OutlinedButton(onClick = { firstPass = if (firstPass == null) sweep else null; if (firstPass != null) marks.keys.filter { meshsurvey.core.toolkit.BearingSweep.indexOf(it) != null }.forEach { marks.remove(it) } },
                            modifier = Modifier.heightIn(min = Dimens.touch)) { Text(if (firstPass == null) "Keep as first pass and sweep again" else "Clear the first pass") }
                    }
                    PolarSection(model, sweep, target!!)
                    if (open == null) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW").forEach { d ->
                                FilterChip(selected = label == d, onClick = { label = d }, label = { Text(d) }, modifier = Modifier.heightIn(min = Dimens.touch))
                            }
                        }
                        OutlinedTextField(label, { label = it.take(24) }, label = { Text("Or name it (e.g. towards the hill)") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth())
                        Button(enabled = label.isNotBlank(), onClick = { open = label.trim(); openFrom = now },
                            modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Start noting \"${label.trim()}\"") }
                    } else {
                        val inOpen = readings.count { it.ms >= openFrom }
                        Text("Noting \"$open\": $inOpen packets so far", fontSize = 15.sp)
                        Button(onClick = { marks[open!!] = (marks[open!!] ?: emptyList()) + (openFrom to now); open = null; label = "" },
                            modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Stop noting") }
                    }
                    verdict.directions.forEach { d ->
                        Text("${d.label}: ${d.medianSnr?.let { fmt(it, 1) + " dB" } ?: "–"} median SNR, ${d.count} packets" +
                            if (!d.sure) " (not enough yet)" else "", fontSize = 13.sp,
                            color = if (d == verdict.best) Pal.ok else androidx.compose.ui.graphics.Color.Unspecified)
                    }
                    if (verdict.directions.isNotEmpty()) Text(verdict.line, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = { target = null; marks.clear(); open = null }, modifier = Modifier.heightIn(min = Dimens.touch)) {
                        Text("Pick another node") }
                }
            }
        }
    }
}
