package meshsurvey.ui.fieldviews

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.model.Source
import meshsurvey.core.plan.LinkPlan
import meshsurvey.core.plan.SiteCompare
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.predict.TerrainTile
import meshsurvey.core.projects.CoverageReplay
import meshsurvey.core.sky.Skyline
import meshsurvey.core.sky.SolarWindow
import meshsurvey.core.sky.SunArc
import meshsurvey.core.store.ObsFilter
import meshsurvey.ui.Mercator
import meshsurvey.ui.UiModel
import meshsurvey.ui.savedSites
import kotlin.math.roundToInt

/** Extra pins for the comparison (spots that aren't saved Site finder results): one "lat,lon,mast,name" per line. */
const val COMPARE_PINS_KEY = "compare_pins"
private const val DAY = 86_400_000L

internal fun decodePins(text: String?): List<SiteCompare.Candidate> = text.orEmpty().lines().mapIndexedNotNull { i, l ->
    val p = l.split(",")
    if (p.size < 4) return@mapIndexedNotNull null
    val la = p[0].toDoubleOrNull() ?: return@mapIndexedNotNull null; val lo = p[1].toDoubleOrNull() ?: return@mapIndexedNotNull null
    SiteCompare.Candidate("pin:$i:$la:$lo", p.drop(3).joinToString(",").ifBlank { "Pin ${i + 1}" }, la, lo, p[2].toDoubleOrNull() ?: 10.0)
}

internal fun encodePins(list: List<SiteCompare.Candidate>): String = list.joinToString("\n") { "${it.lat},${it.lon},${it.mastM},${it.name.replace("\n", " ")}" }

/** Compare saved sites and pinned spots: terrain, repeaters in view, winter sun, access and your own survey evidence. */
@Composable
fun SiteCompareDialog(model: UiModel, onClose: () -> Unit) {
    val store = model.station.store
    val fix by model.engine.fix.collectAsState()
    var pins by remember { mutableStateOf(decodePins(store.getMeta(COMPARE_PINS_KEY))) }
    val sites = remember(model.savedSitesCache) {
        model.savedSites().mapIndexed { i, s -> SiteCompare.Candidate("site:${s.id}", "Site S${i + 1}", s.lat, s.lon, s.siteMastM, s.addedM2, s.partial) }
    }
    val all = sites + pins
    var selected by remember { mutableStateOf(all.take(3).map { it.id }.toSet()) }
    val chosen = all.filter { it.id in selected }.take(4)
    var rows by remember { mutableStateOf<List<SiteCompare.Row>?>(null) }
    var targetCount by remember { mutableStateOf(0) }
    val freq = model.linkPlan?.request?.freqMHz ?: 915.0
    LaunchedEffect(chosen.map { it.id }, fix?.lat?.let { (it * 1e4).roundToInt() }, fix?.lon?.let { (it * 1e4).roundToInt() }) {
        rows = null
        if (chosen.isEmpty()) return@LaunchedEffect
        val terrain = model.platform.terrain
        val midLat = chosen.map { it.lat }.average(); val midLon = chosen.map { it.lon }.average()
        val targets = runCatching { model.station.store.knownNodes() }.getOrDefault(emptyList())
            .filter { n -> n.lat != null && n.lon != null && n.kind?.lowercase()?.let { "repeater" in it || "router" in it } == true }
            .map { n -> SiteCompare.Target(n.name ?: n.nodeId, n.lat!!, n.lon!!) }
            .filter { LinkPlan.distanceM(midLat, midLon, it.lat, it.lon) in 50.0..80_000.0 }
            .sortedBy { LinkPlan.distanceM(midLat, midLon, it.lat, it.lon) }.take(6)
        targetCount = targets.size
        val tiles = ArrayList<TerrainTile>()
        if (terrain != null) {
            val need = LinkedHashSet<Pair<Int, Int>>()
            chosen.forEach { c ->
                need += meshsurvey.core.predict.Terrain.tilesFor(c.lat, c.lon, 500.0)
                targets.forEach { t -> need += LinkPlan.tilesFor(LinkPlan.Request(LinkPlan.End(c.name, c.lat, c.lon, ""), LinkPlan.End(t.name, t.lat, t.lon, ""), c.mastM, t.antennaM, freq)) }
            }
            fix?.let { need += meshsurvey.core.predict.Terrain.tilesFor(it.lat, it.lon, 500.0) }
            for (t in need) terrain.load(t.first, t.second)?.let { tiles += it }
        }
        val set = TerrainSet(tiles)
        val skylines = Skyline.decode(store.getMeta(Skyline.META_KEY))
        val year = SunArc.yearOf(model.station.clock.wallMs())
        val winterStart = CoverageReplay.dayIndex("$year-${SolarWindow.winterDate(midLat)}")?.let { model.platform.localDayStart(it * DAY + 12 * 3_600_000L, 0) }
        val winterNext = winterStart?.let { model.platform.localDayStart(it + 30 * 3_600_000L, 0) }
        val box = SiteCompare.bbox(chosen)
        val f = fix
        rows = withContext(Dispatchers.Default) {
            val pts = store.observations(ObsFilter(sources = setOf(Source.LOCAL_RF), maxAccuracyM = 30.0, withPositionOnly = true, bbox = box))
                .mapNotNull { o -> o.lat?.let { la -> o.lon?.let { lo -> Triple(la, lo, o.snr) } } }
            val hereGround = f?.let { set.known(it.lat, it.lon) }
            chosen.map { c ->
                val g = set.known(c.lat, c.lon)
                val sky = Skyline.nearest(skylines, c.lat, c.lon)
                val sun = if (winterStart != null && winterNext != null) SunArc.exposure(SunArc.day(winterStart, winterNext, c.lat, c.lon), sky).clearMin else null
                SiteCompare.Row(c, g, targets.map { t -> t to SiteCompare.link(c, t, { la, lo -> set.known(la, lo) }, freq, stepM = set.arcSec * 30.87 / 2) },
                    sun, sky == null, f?.let { LinkPlan.distanceM(it.lat, it.lon, c.lat, c.lon) }, if (g != null && hereGround != null) g - hereGround else null,
                    SiteCompare.evidence(pts, c.lat, c.lon))
            }
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = FvInk.bg) {
            SiteCompareContent(all, selected, rows, targetCount, freq, fix != null,
                onToggle = { id -> selected = if (id in selected) selected - id else if (selected.size < 4) selected + id else selected },
                onPin = {
                    val p = SiteCompare.Candidate("", "Pin ${pins.size + 1}", Mercator.lat(model.map.cy), Mercator.lon(model.map.cx), 10.0)
                    val next = decodePins(encodePins(pins + p))
                    pins = next; store.setMeta(COMPARE_PINS_KEY, encodePins(next))
                    next.lastOrNull()?.let { n -> if (selected.size < 4) selected = selected + n.id }
                },
                onUnpin = { id -> val next = decodePins(encodePins(pins.filterNot { it.id == id })); pins = next; store.setMeta(COMPARE_PINS_KEY, encodePins(next)); selected = selected - id },
                onClose = onClose, modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing))
        }
    }
}

/**
 * Spec item 24: the chosen spots side by side, one block per question, each block tagged with what kind of fact it is
 * (model, predicted, calculated, measured, rough) and its leader marked. No overall score.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SiteCompareContent(
    all: List<SiteCompare.Candidate>, selected: Set<String>, rows: List<SiteCompare.Row>?, targetCount: Int, freqMHz: Double, hasFix: Boolean,
    onToggle: (String) -> Unit, onPin: () -> Unit, onUnpin: (String) -> Unit, onClose: (() -> Unit)?, modifier: Modifier = Modifier,
) {
    Column(modifier.background(FvInk.bg).verticalScroll(rememberScrollState()).padding(12.dp).testTag("sc"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FvHeader("Sites · Compare", "Repeater site comparison", "sc", onClose)
        Text("Up to four spots side by side. Each block says what kind of fact it is; there's no single score, so weigh the blocks for your own site.",
            color = FvInk.dim, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            all.forEach { c -> FvPill(c.name.uppercase(), c.id in selected, "sc.pick.${c.name}") { onToggle(c.id) } }
            FvPill("+ PIN MAP CENTRE", false, "sc.pin", onPin)
        }
        all.filter { it.id.startsWith("pin:") && it.id in selected }.forEach { c ->
            Row { Text("${c.name}: ${(c.lat * 1e5).roundToInt() / 1e5}, ${(c.lon * 1e5).roundToInt() / 1e5}, ${c.mastM.roundToInt()} m mast assumed",
                color = FvInk.dim, fontSize = 12.sp, modifier = Modifier.weight(1f)); FvPill("UNPIN", false, "sc.unpin.${c.name}") { onUnpin(c.id) } }
        }
        if (all.isEmpty()) { Text("Nothing to compare yet. Save sites in Site finder, or pin the map centre.", color = FvInk.dim, fontSize = 14.sp, modifier = Modifier.testTag("sc.empty")); return@Column }
        if (selected.isEmpty()) { Text("Pick up to four spots above.", color = FvInk.dim, fontSize = 14.sp); return@Column }
        val r = rows
        if (r == null) { Text("Reading terrain, repeaters and your surveys…", color = FvInk.dim, fontSize = 14.sp); return@Column }

        fun km(m: Double) = if (m >= 1000) "${(m / 100).roundToInt() / 10.0} km" else "${m.roundToInt()} m"
        Block("Ground height", SiteCompare.Kind.MODEL, "sc.ground", r, SiteCompare.leaders(r, { it.groundM })) { row ->
            row.groundM?.let { "${it.roundToInt()} m + ${row.candidate.mastM.roundToInt()} m mast" } ?: "No terrain here on this device" }
        Block("Repeaters in view", SiteCompare.Kind.PREDICTED, "sc.links", r, SiteCompare.leaders(r, { it.usableLinks.toDouble().takeIf { targetCount > 0 } })) { row ->
            if (targetCount == 0) "No known repeaters with a position nearby" else
                "${row.clearLinks} clear, ${row.usableLinks - row.clearLinks} Fresnel zone partly blocked, ${row.links.size - row.usableLinks - row.unknownLinks} blocked" +
                    (if (row.unknownLinks > 0) ", ${row.unknownLinks} unknown terrain" else "") + " of ${row.links.size}" }
        Block("Handheld reach added", SiteCompare.Kind.PREDICTED, "sc.reach", r, SiteCompare.leaders(r, { it.candidate.reachAddedM2 })) { row ->
            row.candidate.reachAddedM2?.let { "${(it / 1e5).roundToInt() / 10.0} km² new" + if (row.candidate.partialScan) " (scan was partial)" else "" } ?: "Not scanned (a pin)" }
        Block("Winter sun", SiteCompare.Kind.CALCULATED, "sc.sun", r, SiteCompare.leaders(r, { it.winterSunMin?.toDouble() })) { row ->
            row.winterSunMin?.let { SolarWindow.hm(it) + if (row.sunFlatAssumed) " (flat horizon assumed)" else " over the recorded skyline" } ?: "Unknown" }
        Block("Access from you", SiteCompare.Kind.ROUGH, "sc.access", r, SiteCompare.leaders(r, { it.fromHereM }, higherIsBetter = false)) { row ->
            if (!hasFix) "No GPS fix" else (row.fromHereM?.let { km(it) + " straight line" } ?: "Unknown") +
                (row.climbM?.let { ", ${if (it >= 0) "${it.roundToInt()} m up" else "${(-it).roundToInt()} m down"}" } ?: "") }
        Block("Your survey evidence", SiteCompare.Kind.MEASURED, "sc.evidence", r, SiteCompare.leaders(r, { it.evidence.medianSnr })) { row ->
            if (row.evidence.count == 0) "No receptions within 500 m yet" else
                "${row.evidence.count} receptions within 500 m" + (row.evidence.medianSnr?.let { ", median ${(it * 10).roundToInt() / 10.0} dB SNR" } ?: "") }
        Text("Repeaters in view uses terrain only at ${freqMHz.roundToInt()} MHz with a 6 m antenna at each repeater; trees and buildings are not in it. " +
            "Access is a straight line, not a road or trail. Evidence is your own radio's receptions with a fix within 30 m. A green mark only shows which spot leads that block.",
            color = FvInk.dim, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Block(title: String, kind: SiteCompare.Kind, tag: String, rows: List<SiteCompare.Row>, leaders: Set<String>, value: (SiteCompare.Row) -> String) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FvInk.panel).padding(12.dp).testTag(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            Text(title.uppercase(), color = FvInk.text, fontSize = 12.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(kind.label, color = when (kind) { SiteCompare.Kind.MEASURED -> FvInk.sel; SiteCompare.Kind.PREDICTED -> FvInk.cmp; SiteCompare.Kind.ROUGH -> FvInk.review; else -> FvInk.alt },
                fontSize = 11.sp, letterSpacing = 1.sp)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { row ->
                val lead = row.candidate.id in leaders
                Column(Modifier.width(200.dp).clip(RoundedCornerShape(8.dp)).border(if (lead) 2.dp else 1.dp, if (lead) FvInk.sel else FvInk.line, RoundedCornerShape(8.dp))
                    .padding(10.dp)) {
                    Text(row.candidate.name + if (lead) "  ·  LEADS" else "", color = if (lead) FvInk.sel else FvInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
                    Text(value(row), color = FvInk.text, fontSize = 14.sp)
                }
            }
        }
    }
}
