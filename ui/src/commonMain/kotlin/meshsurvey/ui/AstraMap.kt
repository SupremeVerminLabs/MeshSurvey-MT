package meshsurvey.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.analysis.DualSetup
import meshsurvey.core.map.CellClass
import meshsurvey.core.map.CellStats
import meshsurvey.core.map.Grid
import meshsurvey.core.map.MapFilter
import meshsurvey.core.map.Metric
import meshsurvey.core.map.PredictionCheck
import meshsurvey.core.map.PredictionCompare
import meshsurvey.core.map.PredictionMap
import meshsurvey.core.map.Scales
import meshsurvey.core.map.TimeRange
import meshsurvey.core.model.Observation
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.radio.RadioState

/*
 * Astra frames 11–17 on the phone map in the Standard and Bright sun themes: the tapped cell (11, and 14 for a cell with no
 * reception), the Layers and Filters sheets (12, 13), and the prediction picker and check (15–17). The data is the map's own
 * (same cells, filters and comparison as the colours on screen); nothing here sends anything to a radio.
 */

// ------------------------------------------------------------------ shared rows

/** Astra's switch: lime track with a check when on, dark track with a dash when off. */
@Composable
internal fun AxSwitch(on: Boolean, enabled: Boolean = true) {
    val t = Ax.tk
    Switch(checked = on, onCheckedChange = null, enabled = enabled,
        thumbContent = { AxIcon(if (on) "check" else "minus", size = 14.dp, tint = if (on) t.primaryFill else t.raised) },
        colors = SwitchDefaults.colors(
            checkedThumbColor = t.primaryText, checkedTrackColor = t.primaryFill, checkedBorderColor = t.primaryFill, checkedIconColor = t.primaryFill,
            uncheckedThumbColor = t.text, uncheckedTrackColor = t.raised, uncheckedBorderColor = t.stroke, uncheckedIconColor = t.raised))
}

/** A switch row inside an [AxPanel]: the whole row toggles (48 dp and up), with an optional second line. */
@Composable
internal fun AxSwitchRow(label: String, on: Boolean, sub: String? = null, divider: Boolean = true, enabled: Boolean = true, onToggle: () -> Unit) {
    val t = Ax.tk
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = { onToggle() })
            .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (enabled) t.text else t.secondary)
                if (sub != null) Text(sub, fontSize = 13.sp, color = t.secondary)
            }
            AxSwitch(on, enabled)
        }
        if (divider) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(t.divider))
    }
}

/** A filter row (frame 13): a caps label over the chosen value in a panel, with a chevron; tapping lists the choices. */
@Composable
internal fun AxDropRow(label: String, value: String, items: List<Pair<String, () -> Unit>>) {
    val t = Ax.tk
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        AxPanel(Modifier.clickable(onClickLabel = "Change $label") { open = true }) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label.uppercase(), style = axLabel(12.sp), color = t.secondary, maxLines = 1)
                    Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                AxIcon("down", size = 20.dp, tint = t.accent)
            }
        }
        DropdownMenu(open, { open = false }) {
            items.forEach { (l, a) -> DropdownMenuItem(text = { Text(l) }, onClick = { open = false; a() }) }
        }
    }
}

/** Choice pills (background map, cell size, colour by): the chosen one outlined in the accent. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AxPills(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val t = Ax.tk
    val shape = RoundedCornerShape(8.dp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            Box(Modifier.heightIn(min = 44.dp).clip(shape).background(if (on) t.selectedSurface else t.panel)
                .border(t.outlineWidth.dp, if (on) t.accent.copy(alpha = 0.8f) else t.stroke.copy(alpha = if (t.dark) 0.75f else 1f), shape)
                .semantics { role = Role.RadioButton; this.selected = on }
                .clickable(onClickLabel = o) { onSelect(i) }.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                Text(o, fontSize = 15.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) t.accent else t.text, maxLines = 1)
            }
        }
    }
}

/** A panel with an information icon, a title and one line (blue, for guidance rather than a warning). */
@Composable
internal fun AxInfo(title: String, body: String? = null, onClick: (() -> Unit)? = null) {
    val t = Ax.tk
    val shape = RoundedCornerShape(10.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(t.panel).border(t.outlineWidth.dp, t.information.copy(alpha = if (t.dark) 0.7f else 1f), shape)
        .then(if (onClick != null) Modifier.clickable(onClickLabel = title, onClick = onClick) else Modifier)
        .padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AxIcon("info", size = 22.dp, tint = t.information)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.information)
            if (body != null) Text(body, fontSize = 14.sp, color = t.text)
        }
    }
}

/** The map's sheet container in the Astra themes: canvas ground, rounded top, title, an optional accent action and Close. */
@Composable
internal fun AxMapSheetFrame(title: String, onClose: () -> Unit, modifier: Modifier, action: Pair<String, () -> Unit>?,
                             content: @Composable ColumnScope.() -> Unit) {
    val t = Ax.tk
    val shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    Surface(modifier.fillMaxWidth(), shape = shape, color = t.canvas, contentColor = t.text, shadowElevation = 8.dp,
        border = BorderStroke(t.outlineWidth.dp, t.stroke)) {
        Column {
            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(t.stroke))
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = Condensed.copy(fontSize = 26.sp, letterSpacing = 0.2.sp), color = t.text, maxLines = 1, modifier = Modifier.weight(1f))
                action?.let { (l, a) ->
                    Box(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = l, onClick = a).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                        Text(l, style = Condensed.copy(fontSize = 17.sp), color = t.accent, maxLines = 1)
                    }
                }
                AxIconButton("close", "Close $title", onClick = onClose)
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    }
}

/** The connected radio with this node number, as its slot letter and model (A · T-Echo); else the node id. */
internal fun axReceiverLabel(model: UiModel, node: Long?): String {
    if (node == null) return "—"
    val active = model.station.receivers.value.filter { it.connectionWanted.value || it.radioStatus.value.state != RadioState.DISCONNECTED }
    val i = active.indexOfFirst { it.radioStatus.value.info.myNodeNum == node }
    if (i < 0) return MeshEnums.nodeId(node)
    val info = active[i].radioStatus.value.info
    return "${'A' + i} · " + (DualSetup.modelName(info) ?: radioName(info.protocol, node, null))
}

/** A signed number with a typographic minus (−8, +2.5). */
internal fun axSigned(v: Double, decimals: Int = 0): String {
    val s = fmt(kotlin.math.abs(v), decimals)
    return when { v < 0 && s.trim('0', '.') .isNotEmpty() -> "−$s"; v > 0 && s.trim('0', '.').isNotEmpty() -> "+$s"; else -> s }
}

// ------------------------------------------------------------------ frame 12: layers

@Composable
internal fun AxLayersContent(model: UiModel, onPrediction: (() -> Unit)?, onPickNodes: () -> Unit) {
    val t = Ax.tk
    val f = model.mapFilter
    val fe = meshsurvey.core.toolkit.BuildVariant.fieldEdition
    fun set(n: MapFilter) { model.mapFilter = n }
    AxSection("My survey")
    AxPanel {
        AxSwitchRow("Signal cells", f.showGrid) { set(model.mapFilter.copy(showGrid = !model.mapFilter.showGrid)) }
        AxSwitchRow("Receiver track", f.showTrack) { set(model.mapFilter.copy(showTrack = !model.mapFilter.showTrack)) }
        AxSwitchRow("Known nodes", f.showKnown, sub = "Positions nodes advertise") { set(model.mapFilter.copy(showKnown = !model.mapFilter.showKnown)) }
        AxSwitchRow("Individual points", f.showPoints) { set(model.mapFilter.copy(showPoints = !model.mapFilter.showPoints)) }
        AxSwitchRow("Heard from", f.showHeard, sub = "One colour per node heard directly") { set(model.mapFilter.copy(showHeard = !model.mapFilter.showHeard)) }
        AxSwitchRow("GPS accuracy", f.showAccuracy, divider = false) { set(model.mapFilter.copy(showAccuracy = !model.mapFilter.showAccuracy)) }
    }
    AxSection("Tests and sends")
    AxPanel {
        AxSwitchRow("Tests", f.showTests) { set(model.mapFilter.copy(showTests = !model.mapFilter.showTests)) }
        AxSwitchRow("Pings heard", f.showPingSenders, sub = "Squares the pings were sent from") { set(model.mapFilter.copy(showPingSenders = !model.mapFilter.showPingSenders)) }
        AxSwitchRow("Probes", f.showProbes, sub = "TX pings, discovery and traces", divider = false) { set(model.mapFilter.copy(showProbes = !model.mapFilter.showProbes)) }
    }
    AxSection("Other layers")
    AxPanel {
        AxSwitchRow("Prediction overlay", f.showBands, sub = if (f.predictionId == null) "No prediction loaded" else null) {
            set(model.mapFilter.copy(showBands = !model.mapFilter.showBands)) }
        AxSwitchRow("Shared coverage", f.showCommunity, sub = "Community squares") { model.setCommunityLayer(!model.mapFilter.showCommunity) }
        AxSwitchRow("Imported positions", f.showImported, sub = "From other networks' files") { set(model.mapFilter.copy(showImported = !model.mapFilter.showImported)) }
        AxSwitchRow("Terrain shading", model.showRelief, divider = fe) { model.updateRelief(!model.showRelief) }
        if (fe) AxSwitchRow("Moving packet paths", model.showPacketPaths, divider = false) { model.showPacketPaths = !model.showPacketPaths }
    }
    if (onPrediction != null) AxSecondaryButton(if (f.predictionId == null) "Add a prediction" else "Change the prediction", Modifier.fillMaxWidth(),
        icon = "terrain", onClick = onPrediction)
    AxSection("Background map")
    AxPills(BaseMap.entries.map { it.label }, BaseMap.entries.indexOfFirst { it == model.tiles.baseMap }) { model.useBaseMap(BaseMap.entries[it]) }
    if (model.tiles.baseMap != BaseMap.STREETS) Text(BASE_MAP_NOTE, fontSize = 13.sp, color = t.secondary)
    if (fe) {
        AxSection("Colour cells by")
        val choices = styleChoices(f)
        AxPills(choices.map { it.first }, choices.indexOfFirst { it.first == styleLabel(f) }) { set(choices[it].second) }
        Text(styleQuestion(f), fontSize = 13.sp, color = t.secondary)
    }
    if (!fe || styleUsesMetric(f)) AxSegmented(listOf("SNR", "RSSI"), if (f.metric == Metric.SNR) 0 else 1) {
        set(model.mapFilter.copy(metric = if (it == 0) Metric.SNR else Metric.RSSI)) }
    AxSection("Cell size")
    val sizes = listOf(37, 100, 250, 500, 1000, 2000)
    AxPills(sizes.map { if (it >= 1000) "${it / 1000} km" else "$it m" }, sizes.indexOf(f.cellM)) { set(model.mapFilter.copy(cellM = sizes[it])) }
    AxSection("Nodes")
    AxPanel { AxValueRow("Nodes shown", f.heardGroups?.let { "${it.size} chosen" } ?: "All", valueColor = t.accent, divider = false, onClick = onPickNodes) }
    Text("Online layers can contact their providers.", fontSize = 14.sp, color = t.secondary)
}

// ------------------------------------------------------------------ frame 13: filters

@Composable
internal fun AxFilterContent(model: UiModel, presets: List<String>, matching: Int?, onDone: (() -> Unit)?) {
    val t = Ax.tk
    val g = model.mapFilter
    fun set(n: MapFilter) { model.mapFilter = n }
    AxDropRow("Protocol", when (g.protocol) { "meshtastic" -> "Meshtastic"; "meshcore" -> "MeshCore"; else -> "Meshtastic and MeshCore" },
        listOf("Both" to { set(model.mapFilter.copy(protocol = null, heardGroups = null, preset = null)) },
            "Meshtastic" to { set(model.mapFilter.copy(protocol = "meshtastic", heardGroups = null, preset = null)) },
            "MeshCore" to { set(model.mapFilter.copy(protocol = "meshcore", heardGroups = null, preset = null)) }))
    AxDropRow("Preset", g.preset ?: "All presets", listOf("All presets" to { set(model.mapFilter.copy(preset = null)) }) +
        presets.map { p -> p to { set(model.mapFilter.copy(preset = p)) } })
    val receivers = remember { model.engine.store.sessions().mapNotNull { it.receiverNode }.distinct() }
    if (receivers.size > 1) AxDropRow("Receiver", g.receiverNode?.let { axReceiverLabel(model, it) } ?: "All receivers",
        listOf("All receivers" to { set(model.mapFilter.copy(receiverNode = null)) }) +
            receivers.map { n -> axReceiverLabel(model, n) to { set(model.mapFilter.copy(receiverNode = n)) } })
    val w = g.window
    fun rangeName(r: TimeRange) = if (r == TimeRange.ALL) "All time" else "Last ${r.label}"
    if (w != null) AxPanel {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("TIME", style = axLabel(12.sp), color = t.secondary)
            Text("${model.platform.formatTime(w.first).take(5)} to ${model.platform.formatTime(w.last).take(5)}", fontSize = 16.sp,
                fontWeight = FontWeight.Bold, color = t.text)
            Text("Replay window; the time range is not used while replaying.", fontSize = 13.sp, color = t.secondary)
        }
    } else AxDropRow("Time", rangeName(g.range), TimeRange.entries.map { r -> rangeName(r) to { set(model.mapFilter.copy(range = r)) } })
    AxDropRow("Signal", g.minSnr?.let { "SNR ≥ ${axSigned(it)} dB" } ?: "All measured values",
        listOf("All measured values" to { set(model.mapFilter.copy(minSnr = null)) }) +
            listOf(-10.0, -5.0, 0.0, 5.0).map { v -> "SNR ≥ ${axSigned(v)} dB" to { set(model.mapFilter.copy(minSnr = v)) } })
    AxDropRow("Position quality", g.maxAccuracyM?.let { "Within ±${it.toInt()} m" } ?: "Any",
        listOf("Any" to { set(model.mapFilter.copy(maxAccuracyM = null)) }) +
            listOf(10.0, 25.0, 50.0).map { v -> "Within ±${v.toInt()} m" to { set(model.mapFilter.copy(maxAccuracyM = v)) } })
    AxPanel {
        AxSwitchRow("Only remembered test targets", g.onlyMyDevices, divider = false) {
            set(model.mapFilter.copy(onlyMyDevices = !model.mapFilter.onlyMyDevices)) }
    }
    Text((matching?.let { "$it cells match. " } ?: "") +
        "Filters that hide receptions also hide quiet (nothing heard) cells, which would otherwise mislead.", fontSize = 14.sp, color = t.secondary)
    if (onDone != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AxSecondaryButton("Reset", Modifier.weight(0.8f)) { set(model.mapFilter.withFiltersCleared()) }
        AxPrimaryButton(matching?.let { "Show $it cells" } ?: "Show the map", Modifier.weight(1.25f), icon = "map", onClick = onDone)
    }
}

// ------------------------------------------------------------------ frames 11 and 14: the tapped cell

/** What each empty-looking part of the map means (frame 14), shown with a cell that has no reception. */
@Composable
private fun AxCoverageKey() {
    val t = Ax.tk
    AxPanel {
        AxValueRow("Receiver offline", "Unknown", valueColor = t.warning)
        AxValueRow("Connected and quiet", "No RX")
        AxValueRow("Never visited", "Unmeasured", divider = false)
    }
    Text("A crossed cell means a receiver was listening and heard nothing. Gaps in the receiver record are on the timeline.",
        fontSize = 13.sp, color = t.secondary)
}

/**
 * Frame 11: the tapped cell's strongest reading, how often it was heard, by which receiver, when, and how good the position was.
 * When the best SNR and the best RSSI came from different receptions, each gets its own line into the receptions list. With a
 * prediction compared, frame 17's measured-minus-predicted panel follows. [obs] are the map's own receptions in this cell.
 */
@Composable
internal fun AxCellPanel(model: UiModel, grid: Grid, key: Long, cellM: Int, cell: CellStats?, obs: List<Observation>,
                         cmp: PredictionCompare.Cell?, tolDb: Double, onPackets: () -> Unit, onClose: () -> Unit) {
    val t = Ax.tk
    val b = grid.bounds(key)
    val names = remember { model.engine.store.nodeNames() }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth().padding(end = 12.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(40.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(t.stroke))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Cell", style = Condensed.copy(fontSize = 30.sp), color = t.text)
                Text("${fmt(b.centerLat, 5)}, ${fmt(b.centerLon, 5)}", fontFamily = MonoFamily, fontSize = 13.sp, color = t.secondary, maxLines = 1)
            }
            AxTag("$cellM m grid")
            AxIconButton("close", "Close the cell", onClick = onClose)
        }
        Column(Modifier.padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (cell == null) {
                Text("Nothing heard here in this view.", fontSize = 15.sp, color = t.secondary)
                AxCoverageKey()
                return@Column
            }
            if (cell.observations == 0) {
                val (title, line) = when (cell.cls) {
                    CellClass.SURVEYED_NOTHING_HEARD -> "Connected and quiet" to "A receiver was listening here and logged no reception."
                    else -> "No reception logged" to "Only tests or sends from this cell are recorded."
                }
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = t.text)
                Text(line, fontSize = 14.sp, color = t.secondary)
                AxPanel {
                    AxValueRow("Track points while listening", "${cell.trackReady}", divider = cell.testsSent > 0 || cell.txTotal > 0)
                    if (cell.testsSent > 0) AxValueRow("Tests sent from here", "${cell.testsSent} · ${cell.testsReachedB} reached B", divider = cell.txTotal > 0)
                    if (cell.txTotal > 0) AxValueRow("Sends from here", "${cell.txTotal}", divider = false)
                }
                AxCoverageKey()
                return@Column
            }
            val bestSnrObs = obs.filter { it.snr != null }.maxByOrNull { it.snr!! }
            val bestRssiObs = obs.filter { it.rssi != null }.maxByOrNull { it.rssi!! }
            val bestSnr = cell.bestSnr; val bestRssi = cell.bestRssi
            AxStats(listOf(
                "Best SNR" to (bestSnr?.let { axSigned(it, if (it % 1.0 == 0.0) 0 else 1) + " dB" } ?: "—"),
                "Best RSSI" to (bestRssi?.let { axSigned(it.toDouble()) + " dBm" } ?: "—"),
                "Heard" to (if (cell.observations == 1) "once" else "${cell.observations} times"),
            ))
            val lead = bestSnrObs ?: bestRssiObs ?: obs.maxByOrNull { it.rxMs }
            AxPanel {
                AxValueRow("Receiver", axReceiverLabel(model, lead?.receiverNode))
                if (lead != null) AxValueRow("Strongest reading", model.platform.formatTime(lead.rxMs), mono = true)
                cell.newestMs?.let { AxValueRow("Last heard", model.platform.formatTime(it), mono = true) }
                AxValueRow("Samples", "${cell.observations} · ${cell.direct} direct")
                val acc = lead?.accuracyM
                AxValueRow("Position quality", acc?.let { "±${fmt(it, 0)} m" }
                    ?: cell.bestAccuracyM?.let { lo -> "±${fmt(lo, 0)}–${fmt(cell.worstAccuracyM ?: lo, 0)} m" } ?: "—",
                    valueColor = if ((acc ?: cell.bestAccuracyM ?: 99.0) <= 10.0) t.accent else t.text, divider = false)
            }
            // separate packet links when the best SNR and the best RSSI are different receptions
            if (bestSnrObs != null && bestRssiObs != null && bestSnrObs !== bestRssiObs) {
                AxSection("Strongest receptions")
                AxPanel {
                    fun from(o: Observation) = names[o.fromNode]?.label ?: MeshEnums.nodeId(o.fromNode)
                    AxValueRow("Best SNR  ${axSigned(bestSnrObs.snr!!, 1)} dB", "${model.platform.formatTime(bestSnrObs.rxMs)} · ${from(bestSnrObs)}",
                        valueColor = t.accent, onClick = onPackets)
                    AxValueRow("Best RSSI  ${axSigned(bestRssiObs.rssi!!.toDouble())} dBm", "${model.platform.formatTime(bestRssiObs.rxMs)} · ${from(bestRssiObs)}",
                        valueColor = t.accent, divider = false, onClick = onPackets)
                }
            }
            if (cmp != null) AxResidualPanel(cmp, tolDb)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AxSecondaryButton("Timeline", Modifier.weight(0.8f), icon = "history") {
                    val first = obs.minOfOrNull { it.rxMs }; val last = obs.maxOfOrNull { it.rxMs }
                    if (first != null && last != null) model.review.enter(first - 15 * 60_000L, last + 15 * 60_000L, first)
                    model.review.expanded = true
                }
                AxPrimaryButton(if (cell.observations == 1) "Show the reception" else "Show ${cell.observations} receptions", Modifier.weight(1.25f),
                    icon = "list", onClick = onPackets)
            }
        }
    }
}

/** Frame 17: measured minus predicted for one cell, from the map's own comparison. */
@Composable
private fun AxResidualPanel(cmp: PredictionCompare.Cell, tolDb: Double) {
    val t = Ax.tk
    val r = cmp.residualDb
    val head = when {
        r == null -> cmp.missingRssiDetail().replaceFirstChar { it.uppercase() }
        kotlin.math.abs(r) < 0.05 -> "Within the predicted range"
        r < 0 -> "${fmt(-r, 1).removeSuffix(".0")} dB weaker"
        else -> "${fmt(r, 1).removeSuffix(".0")} dB stronger"
    }
    AxPanel(highlight = cmp.cls == PredictionCompare.CellClass.AGREES, warn = cmp.cls == PredictionCompare.CellClass.WEAKER) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("MEASURED MINUS PREDICTED", style = axLabel(12.sp), color = if (cmp.cls == PredictionCompare.CellClass.WEAKER) t.warning else t.accent)
            Text(head, style = Condensed.copy(fontSize = 28.sp), color = t.text)
            Text(cmp.cls.label + if (cmp.receptions > 0) " · ${cmp.receptions} direct reception" + (if (cmp.receptions == 1) "" else "s") else "",
                fontSize = 14.sp, color = t.secondary)
        }
    }
    AxPanel {
        AxValueRow("Measured RSSI (median)", cmp.medianRssi?.let { axSigned(it) + " dBm" } ?: "—", mono = true)
        AxValueRow("Predicted RSSI", cmp.predLo?.let { lo -> axSigned(lo) + (cmp.predHi?.let { " to ${axSigned(it)}" } ?: " or more") + " dBm" }
            ?: "Nothing predicted", mono = true)
        AxValueRow("Difference", r?.let { axSigned(it, 1).removeSuffix(".0") + " dB" } ?: "—", mono = true,
            valueColor = when { r == null -> t.text; r < -tolDb -> t.warning; r > tolDb -> t.information; else -> t.accent }, divider = false)
    }
    if (cmp.nearNoise) Text("Median SNR is below −5 dB: RSSI there reads higher than the signal.", fontSize = 13.sp, color = t.warning)
    if (cmp.receptions == 1) Text("One sample gives limited evidence.", fontSize = 13.sp, color = t.secondary)
}

// ------------------------------------------------------------------ frame 16: prediction check

/** Frame 16 in the map's Prediction sheet: how the measured cells sit against the loaded prediction, with its switches. */
@Composable
internal fun AxPredictionSummary(model: UiModel, predName: String, transmitter: String?, cmp: PredictionCompare.Summary?,
                                 check: PredictionCheck.Report?, onChange: () -> Unit) {
    val t = Ax.tk
    val f = model.mapFilter
    AxPanel(Modifier.clickable(onClickLabel = "Change the prediction", onClick = onChange)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AxIcon("terrain", size = 24.dp, tint = t.accent)
            Column(Modifier.weight(1f)) {
                Text(predName, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(transmitter?.let { "Transmitter $it" } ?: "No transmitter chosen", fontSize = 14.sp, color = t.secondary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            AxIcon("right", size = 20.dp, tint = t.secondary)
        }
    }
    if (transmitter == null || cmp == null) {
        AxInfo("Choose matching data", "Pick which node this prediction is for. Only receptions heard straight from it (0 hops) are compared.", onClick = onChange)
        return
    }
    val comparable = cmp.agrees + cmp.stronger + cmp.weaker
    val agreeC = argb(PredictionCompare.color(PredictionCompare.CellClass.AGREES))
    val strongC = argb(PredictionCompare.color(PredictionCompare.CellClass.STRONGER))
    val weakC = argb(PredictionCompare.color(PredictionCompare.CellClass.WEAKER))
    AxPanel {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$comparable comparable cells", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = t.text, modifier = Modifier.weight(1f))
                Text("of ${cmp.heardCells} heard", fontSize = 14.sp, color = t.secondary)
            }
            if (comparable > 0) Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(3.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf(cmp.agrees to agreeC, cmp.stronger to strongC, cmp.weaker to weakC).filter { it.first > 0 }.forEach { (n, c) ->
                    Box(Modifier.weight(n.toFloat()).fillMaxHeight().background(c))
                }
            }
            listOf(Triple("check", "Within ±${cmp.toleranceDb.toInt()} dB", cmp.agrees to agreeC), Triple("up", "Stronger than predicted", cmp.stronger to strongC),
                Triple("down", "Weaker than predicted", cmp.weaker to weakC)).forEach { (icon, label, nc) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AxIcon(icon, size = 18.dp, tint = nc.second)
                    Text(label, fontSize = 15.sp, color = t.text, modifier = Modifier.weight(1f))
                    Text("${nc.first}", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = nc.second)
                }
            }
        }
    }
    AxPanel {
        AxValueRow("Heard outside prediction", "${cmp.heardNotPredictedCells} cells", valueColor = t.information)
        if (cmp.heardNoRssiCells > 0) AxValueRow("Heard, no RSSI to compare", "${cmp.heardNoRssiCells} cells")
        AxValueRow("Passed without reception", "${cmp.predictedNotHeard} cells", divider = cmp.medianResidualDb != null)
        cmp.medianResidualDb?.let { r -> AxValueRow("Typical difference", axSigned(r, 1).removeSuffix(".0") + " dB", mono = true, divider = false) }
    }
    if (comparable > 0) Text("${cmp.agrees} of $comparable within range  ·  ${(cmp.agrees * 100 + comparable / 2) / comparable}% agreement",
        fontSize = 14.sp, color = t.accent)
    AxPanel {
        AxSwitchRow("Colour cells by comparison", f.compare) { model.mapFilter = model.mapFilter.copy(compare = !model.mapFilter.compare) }
        AxSwitchRow("Prediction bands", f.showBands, divider = check != null) { model.mapFilter = model.mapFilter.copy(showBands = !model.mapFilter.showBands) }
        if (check != null) AxSwitchRow("Side by side", model.predSwipe, divider = false) { model.predSwipe = !model.predSwipe }
    }
    if (check != null) {
        var open by remember { mutableStateOf(false) }
        LaunchedEffect(model.openPredCheck) { if (model.openPredCheck) { open = true; model.openPredCheck = false } }
        AxSecondaryButton("How far off is it?", Modifier.fillMaxWidth(), icon = "chart") { open = true }
        if (open) PredictionCheckDialog(check, predName) { open = false }
    }
    Text("Based on ${cmp.receptionsUsed} receptions heard directly from the transmitter" +
        (if (cmp.outsideReceptions > 0) "; ${cmp.outsideReceptions} outside the predicted area were left out." else ".") +
        " Passing through without hearing it is weak evidence: it may not have transmitted then.", fontSize = 13.sp, color = t.secondary)
}

// ------------------------------------------------------------------ frame 15: import a prediction

/** Frame 15: import, choose and set up coverage predictions, full screen in the Astra look (same actions as the older dialog). */
@Composable
internal fun AxPredictionDialog(model: UiModel, onClose: () -> Unit) {
    val t = Ax.tk
    val store = model.engine.store
    var list by remember { mutableStateOf(store.predictions()) }
    var msg by remember { mutableStateOf<String?>(null) }
    val transmitters = remember { store.directTransmitters() }
    val known = remember { store.knownNodes() }
    var onDevice by remember { mutableStateOf(model.openDevicePrediction) }
    LaunchedEffect(Unit) { model.openDevicePrediction = false }
    if (onDevice) { DevicePredictionDialog(model, onDone = { m -> msg = m; list = store.predictions(); onDevice = false }) { onDevice = false }; return }
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = t.canvas, contentColor = t.text) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                AxPageHeader("Import a prediction", onBack = onClose)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (list.isNotEmpty()) AxSection("On this phone")
                    list.forEach { sp ->
                        val active = model.mapFilter.predictionId == sp.id
                        AxPanel(highlight = active) {
                            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(t.raised), contentAlignment = Alignment.Center) {
                                    AxIcon("file", size = 22.dp, tint = t.accent)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(sp.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text((sp.fileName ?: "GeoJSON") + " · " + model.platform.formatDateTime(sp.importedMs).take(16), fontSize = 13.sp,
                                        color = t.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (active) AxTag("On map")
                            }
                            val suggestions = transmitters.keys.sortedByDescending { k -> transmitterLabel(model, k, known).contains(sp.name, ignoreCase = true) }
                            Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                AxDropRow("Reference node", sp.target?.let { transmitterLabel(model, it, known) } ?: "Choose…",
                                    suggestions.map { k -> "${transmitterLabel(model, k, known)} · ${transmitters[k]} direct receptions" to {
                                        store.setPredictionTarget(sp.id, k); list = store.predictions()
                                        model.mapFilter = model.mapFilter.copy(predictionId = sp.id)
                                    } })
                            }
                            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                AxSecondaryButton("Delete", Modifier.weight(0.8f), icon = "delete") {
                                    store.deletePrediction(sp.id); model.forgetPrediction(sp.id); list = store.predictions()
                                    if (active) model.mapFilter = model.mapFilter.copy(predictionId = null)
                                }
                                AxPrimaryButton(if (active) "Hide" else "Show on map", Modifier.weight(1.25f), icon = "layers") {
                                    model.mapFilter = model.mapFilter.copy(predictionId = if (active) null else sp.id)
                                }
                            }
                        }
                    }
                    if (list.isNotEmpty()) {
                        if (transmitters.isEmpty()) AxInfo("No transmitter heard directly yet",
                            "Comparisons use only receptions heard straight from the predicted node (0 hops); relayed copies say nothing about its own signal.")
                        else AxInfo("Choose matching data", "Confirm the reference node, preset and units first. Measured RSSI is compared with the predicted received signal.")
                        AxPanel {
                            Box(Modifier.padding(12.dp)) {
                                AxDropRow("Tolerance", "±${model.mapFilter.toleranceDb.toInt()} dB",
                                    listOf(3.0, 6.0, 10.0).map { v -> "±${v.toInt()} dB" to { model.mapFilter = model.mapFilter.copy(toleranceDb = v) } })
                            }
                            AxValueRow("Cell size", "${model.mapFilter.cellM} m", divider = false)
                        }
                        Text("A reading inside the predicted range ± tolerance counts as agreeing. Use a small cell size (100–250 m).",
                            fontSize = 13.sp, color = t.secondary)
                    }
                    AxSection("Add a prediction")
                    Text("From the Meshtastic Site Planner (site.meshtastic.org): run your site, then Export → GeoJSON. PNG and KML exports hold " +
                        "colours only and cannot be compared.", fontSize = 14.sp, color = t.secondary)
                    AxPrimaryButton("Import GeoJSON file", Modifier.fillMaxWidth(), icon = "import") {
                        model.platform.openText { text ->
                            if (text == null) return@openText
                            val (p, err) = PredictionMap.parse(text, "prediction")
                            if (p == null) { msg = err; return@openText }
                            val id = store.insertPrediction(p.name, null, text, model.engine.clock.wallMs())
                            list = store.predictions()
                            model.mapFilter = model.mapFilter.copy(predictionId = id)
                            msg = "Imported \"${p.name}\" (${p.bands.size} bands). Now choose its reference node above."
                        }
                    }
                    AxSecondaryButton("Open Site Planner", Modifier.fillMaxWidth(), icon = "export") {
                        try { uri.openUri("https://site.meshtastic.org/") } catch (e: Exception) { msg = "Could not open the browser: ${e.message}" }
                    }
                    if (model.platform.terrain != null) {
                        AxSecondaryButton("Predict on this device", Modifier.fillMaxWidth(), icon = "terrain") { onDevice = true }
                        Text("Computes a prediction here from terrain tiles (download them once, or import USGS files).", fontSize = 13.sp, color = t.secondary)
                    }
                    msg?.let { Text(it, fontSize = 14.sp, color = t.warning) }
                    Spacer(Modifier.height(8.dp))
                }
                AxPrimaryButton("Back to map", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), icon = "map", onClick = onClose)
            }
        }
    }
}

/** Fill colour for a cell value on Astra's signal key (best SNR). */
internal fun axSnrColor(v: Double): Color = argb(Scales.snr(v))
