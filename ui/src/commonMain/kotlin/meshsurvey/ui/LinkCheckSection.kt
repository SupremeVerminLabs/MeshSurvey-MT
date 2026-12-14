package meshsurvey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.plan.LinkCheck
import meshsurvey.core.plan.SiteFinder
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.predict.TerrainTile
import meshsurvey.core.radio.Presets

/**
 * Site finder, radio refinement (toolkit 2A): after the terrain scan, check whether the radios can actually talk to each
 * candidate site, both ways, with a reserve. Passing sites are re-ranked, failing ones listed with why, and passing sites
 * further down the scan's shortlist fill their places. Local, sends nothing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LinkCheckSection(model: UiModel, r: SiteFinder.Result, scanBusy: Boolean) {
    val scope = rememberCoroutineScope()
    var myPower by remember { mutableStateOf("22") }
    var myGain by remember { mutableStateOf("2.15") }
    var sitePower by remember { mutableStateOf("22") }
    var siteGain by remember { mutableStateOf("5") }
    var cable by remember { mutableStateOf("1") }
    var reserve by remember { mutableStateOf("10") }
    var preset by remember { mutableStateOf(0) }
    var edited by remember { mutableStateOf(false) }
    var ranking by remember(r.grid) { mutableStateOf<LinkCheck.Ranking?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var fillNote by remember { mutableStateOf<String?>(null) }
    val radio by model.engine.radioStatus.collectAsState()
    val profiles by model.engine.profiles.collectAsState()
    val activeId by model.engine.activeProfileId.collectAsState()

    val nums = listOf(myPower, myGain, sitePower, siteGain, cable, reserve).map { parseNumber(it) }
    val lp = Presets.params(preset)
    val req = if (nums.any { it == null } || lp == null) null else {
        val sens = LinkCheck.estimatedSensitivityDbm(lp.bandwidthKHz, lp.spreadingFactor)
        LinkCheck.Request(
            origin = LinkCheck.Radio(nums[0]!!, nums[1]!!, 0.0, sens, declared = edited),
            site = LinkCheck.Radio(nums[2]!!, nums[3]!!, nums[4]!!, sens, declared = edited),
            freqMHz = r.request.freqMHz, reserveDb = nums[5]!!)
    }

    fun check(q: LinkCheck.Request) {
        msg = null
        job = scope.launch {
            try {
                val tiles = ArrayList<TerrainTile>()
                for (t in Terrain.tilesFor(r.request.originLat, r.request.originLon, r.request.studyRadiusM))
                    model.platform.terrain?.load(t.first, t.second)?.let { tiles += it }
                val set = TerrainSet(tiles)
                val ctx = coroutineContext
                val res = withContext(Dispatchers.Default) { LinkCheck.rank(r, { la, lo -> set.known(la, lo) }, q) { !ctx.isActive } }
                if (res == null) msg = "Check cancelled." else ranking = res
            } catch (e: kotlinx.coroutines.CancellationException) { msg = "Check cancelled."; throw e
            } catch (e: Throwable) { msg = "Check failed: ${e.message ?: e}"
            } finally { job = null }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Check radio link", fontWeight = FontWeight.Bold)
        Text("Line of sight is not enough. This works out whether your radio and a repeater on each site can hear each other, " +
            "both ways, over the real terrain, with some signal to spare.", fontSize = 13.sp)
        @Composable fun field(label: String, v: String, set: (String) -> Unit) = OutlinedTextField(v, { set(it); edited = true },
            label = { Text(label, fontSize = 12.sp) }, singleLine = true, modifier = Modifier.width(150.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        Text("Your radio", fontSize = 13.sp, color = Pal.muted)
        TextButton(onClick = {
            val gain = profiles.firstOrNull { it.id == activeId && it.originDevice == null }?.antennaGainDbi
            val f = LinkCheck.fillFrom(radio.info.txPowerDbm, radio.info.modemPreset, radio.info.usePreset, gain)
            f.powerDbm?.let { myPower = fmt(it, 0) }; f.gainDbi?.let { myGain = fmt(it, 2).trimEnd('0').trimEnd('.') }; f.preset?.let { preset = it }
            if (f.powerDbm != null || f.gainDbi != null || f.preset != null) edited = true
            fillNote = f.notes.joinToString("; ").replaceFirstChar { it.uppercase() } + "."
        }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Fill from my radio and equipment profile") }
        fillNote?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { field("Power, dBm", myPower) { myPower = it }; field("Antenna gain, dBi", myGain) { myGain = it } }
        Text("Repeater on the site", fontSize = 13.sp, color = Pal.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            field("Power, dBm", sitePower) { sitePower = it }; field("Antenna gain, dBi", siteGain) { siteGain = it }
            field("Cable loss, dB", cable) { cable = it }
        }
        Text("Preset (sets how weak a signal each radio can still decode)", fontSize = 13.sp, color = Pal.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LinkCheck.CHECK_PRESETS.forEach { p ->
                FilterChip(preset == p, { preset = p; edited = true }, { Text(Presets.displayName(p, true)) }, Modifier.heightIn(min = Dimens.touch))
            }
        }
        field("Signal to spare, dB", reserve) { reserve = it }
        if (!edited) Text("These are typical values, not your equipment. Change them to match what you have.", fontSize = 12.sp, color = Pal.warn)
        req?.let { Text("Each radio can decode down to about ${fmt(it.site.sensitivityDbm, 0)} dBm on this preset (estimated).", fontSize = 12.sp, color = Pal.muted) }

        if (job != null) {
            Text("Checking ${r.shortlist.size.coerceAtLeast(r.sites.size)} sites…", fontSize = 13.sp)
            OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Cancel") }
        } else Button(enabled = req != null && !scanBusy && r.sites.isNotEmpty(), onClick = { req?.let { check(it) } },
            modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.touch)) { Text("Check radio link") }
        msg?.let { Text(it, fontSize = 13.sp) }

        ranking?.let { k ->
            if (k.passing.isEmpty()) Text("None of the sites passes with ${fmt(k.request.reserveDb, 0)} dB to spare. Try less to spare, more power or " +
                "antenna gain, a slower preset, or a taller mast.", fontSize = 13.sp, color = Pal.warn)
            else Text("${k.passing.size} site${if (k.passing.size == 1) "" else "s"} pass" + (if (k.passing.size == 1) "es" else "") +
                (if (k.backfilled > 0) ", ${k.backfilled} of them from further down the scan's list" else "") + ". Best first:", fontSize = 13.sp)
            k.passing.forEachIndexed { i, c -> CheckedRow("${i + 1}.", c, k.request) }
            if (k.passing.isNotEmpty()) TextButton(onClick = { model.siteFinder = r.copy(sites = k.passing.map { it.site }); model.siteFinderPick = 0 },
                modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Use this order on the map") }
            if (k.notPassing.isNotEmpty()) {
                Text("Dropped from the scan's list", fontSize = 13.sp, color = Pal.muted, modifier = Modifier.padding(top = 4.dp))
                k.notPassing.forEach { c -> CheckedRow("•", c, k.request) }
            }
            if (k.passing.isNotEmpty()) ModelledReachBlock(model, r, k)
            Text("Terrain model (Irregular Terrain Model, same settings as Coverage prediction), both directions, the weaker one decides. " +
                "Sites are ranked by the new area a mast there can see until you model handheld reach below. " +
                "Trees and buildings are not included.", fontSize = 12.sp, color = Pal.muted)
        }
    }
}

@Composable
private fun CheckedRow(lead: String, c: LinkCheck.Checked, q: LinkCheck.Request) {
    val s = c.site; val l = c.link
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text("$lead ${fmt(s.distanceM / 1000, 1)} km ${compass(s.bearingDeg)} · adds ${km2(s.reach.addedM2)}" + (if (!c.wasShown) " · new in the list" else ""),
            fontWeight = FontWeight.Bold, fontSize = 14.sp)
        val col = when (l.verdict) { LinkCheck.Verdict.PASS -> Pal.ok; else -> Pal.warn }
        Text(l.verdict.label + (l.weakerMarginDb?.let { " · ${fmt(it, 0)} dB to spare in the weaker direction" } ?: "") +
            (l.note?.let { " · $it" } ?: ""), fontSize = 13.sp, color = col)
        if (l.toSite != null && l.toOrigin != null)
            Text("You to site ${fmt(l.toSite!!.rxDbm, 0)} dBm, site to you ${fmt(l.toOrigin!!.rxDbm, 0)} dBm", fontSize = 12.sp, color = Pal.muted)
    }
}

/**
 * Modelled two-way reach to a handheld from you and from each passing site (toolkit 2A). Re-ranks by added modelled reach;
 * one-way reach is shown apart and never counted. Local, sends nothing.
 */
@Composable
private fun ModelledReachBlock(model: UiModel, r: SiteFinder.Result, k: LinkCheck.Ranking) {
    val scope = rememberCoroutineScope()
    var res by remember(k) { mutableStateOf<meshsurvey.core.plan.ModelledReach.Result?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var msg by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 6.dp)) {
        Text("Handheld reach, both ways", fontWeight = FontWeight.Bold)
        Text("Models a handheld (your radio settings, ${fmt(r.request.handheldM, 1)} m up) in the study area talking with you and with each " +
            "passing site, both directions. Counts only squares where both directions keep ${fmt(k.request.reserveDb, 0)} dB to spare.", fontSize = 13.sp)
        if (job != null) {
            androidx.compose.material3.LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Cancel") }
        } else if (res == null) OutlinedButton(onClick = {
            msg = null; progress = 0f
            job = scope.launch {
                try {
                    val tiles = ArrayList<TerrainTile>()
                    for (t in Terrain.tilesFor(r.request.originLat, r.request.originLon, r.request.studyRadiusM))
                        model.platform.terrain?.load(t.first, t.second)?.let { tiles += it }
                    val set = TerrainSet(tiles)
                    val ctx = coroutineContext
                    val m = withContext(Dispatchers.Default) {
                        meshsurvey.core.plan.ModelledReach.run(r, { la, lo -> set.known(la, lo) }, k, { !ctx.isActive }) { progress = it }
                    }
                    if (m == null) msg = "Cancelled." else res = m
                } catch (e: kotlinx.coroutines.CancellationException) { msg = "Cancelled."; throw e
                } catch (e: Throwable) { msg = "Failed: ${e.message ?: e}"
                } finally { job = null }
            }
        }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Model handheld reach") }
        msg?.let { Text(it, fontSize = 13.sp) }
        res?.let { m ->
            Text("You reach about ${km2(m.baselineM2)} of the modelled area both ways on your own.", fontSize = 13.sp)
            m.sites.forEachIndexed { i, s ->
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("${i + 1}. ${fmt(s.site.distanceM / 1000, 1)} km ${compass(s.site.bearingDeg)} · adds ${km2(s.addedM2)} both ways",
                        fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Shares ${km2(s.sharedM2)} with you" + (if (s.oneWayM2 > 0) " · ${km2(s.oneWayM2)} more one way only (not counted)" else ""),
                        fontSize = 13.sp, color = Pal.muted)
                }
            }
            if (m.sites.isNotEmpty()) TextButton(onClick = { model.siteFinder = r.copy(sites = m.sites.map { it.site }); model.siteFinderPick = 0 },
                modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Use this order on the map") }
            Text((if (m.stride == 1) "Every square was modelled. " else "Sampled one square in every ${m.stride * m.stride} (every ${m.stride} squares each way) to keep it quick. ") +
                (if (m.excludedM2 > 0) "${km2(m.excludedM2)} the model could not run for every source was left out of all figures. " else "") +
                "A model, not a promise: trees, buildings and local noise are not included.", fontSize = 12.sp, color = Pal.muted)
        }
    }
}
