@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meshsurvey.core.plan.LinkCheck
import meshsurvey.core.planner.NetworkPlan
import meshsurvey.core.planner.RadioProfile
import meshsurvey.core.radio.Presets
import meshsurvey.ui.UiModel
import kotlin.math.roundToInt

/** Radio profile for the virtual radio (platform spec, section 2): built-in, the user's own, Node Builder's, or the connected radio. */
@Composable
internal fun ProfileSection(st: PlannerState, model: UiModel?) {
    Text("RADIO PROFILE", color = PInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        st.profiles.forEach { p -> Chip(p.name.substringBefore(" (").take(26), st.profileId == p.id, "planner.profile.${p.id}") { st.useProfile(p) } }
        if (model != null) Chip("FROM MY RADIO", false, "planner.profile.radio") {
            val info = runCatching { model.engine.radioStatus.value.info }.getOrNull()
            val f = LinkCheck.fillFrom(info?.txPowerDbm, info?.modemPreset, info?.usePreset, null)
            val lora = f.preset?.let { Presets.params(it) }
            val p = RadioProfile("radio", "My connected radio", null, txPowerDbm = f.powerDbm ?: 22.0, bandwidthKHz = lora?.bandwidthKHz ?: 250.0,
                spreadingFactor = lora?.spreadingFactor ?: 11, antennaM = st.radio.antennaM, source = "radio")
            st.profiles = st.profiles.filterNot { it.id == "radio" } + p
            st.useProfile(p)
            st.note = "From your radio: " + f.notes.joinToString("; ") + "."
        }
    }
    val p = st.profiles.firstOrNull { it.id == st.profileId }
    if (p != null) Text("${p.txPowerDbm.roundToInt()} dBm, ${fmt1(p.antennaGainDbi)} dBi, ${fmt1(p.cableLossDb)} dB feedline, ${p.freqMhz.roundToInt()} MHz, " +
        "receiver limit ${p.receiverLimitDbm.roundToInt()} dBm" + (p.protocol?.let { ", $it" } ?: "") + (p.costUsd?.let { ", about $${it.roundToInt()}" } ?: ""),
        color = PInk.dim, fontSize = 11.sp, modifier = Modifier.testTag("planner.profile.summary"))
}

/**
 * Network-wide planning (platform spec, section 8): existing and proposed nodes in one scenario, modelled together. Links are only
 * modelled between nodes of the same protocol and are never shown as verified interoperability.
 */
@Composable
internal fun NetworkSection(st: PlannerState, scope: CoroutineScope) {
    Text("NETWORK PLAN  /  PREDICTED", color = PInk.dim, fontSize = 11.sp, letterSpacing = 1.sp)
    val sc = st.scenario
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        st.scenarios.forEach { s -> Chip(s.name.take(18), sc?.id == s.id, "planner.net.open") { st.scenario = s; runNetwork(st, scope) } }
        Chip("NEW", false, "planner.net.new") {
            st.scenario = NetworkPlan.Scenario("sc" + (st.scenarios.size + 1) + "-" + (st.f * 1000).roundToInt(), "Plan ${st.scenarios.size + 1}", emptyList())
            st.network = null
        }
        if (sc != null) Chip("SAVE", false, "planner.net.save") {
            st.scenarios = st.scenarios.filterNot { it.id == sc.id } + sc; st.saveScenarios(); st.note = "Saved ${sc.name}."
        }
        if (sc != null) Chip("SHOW ON TERRAIN", st.showNetwork, "planner.net.show") { st.showNetwork = !st.showNetwork }
    }
    if (sc == null) { Text("Start a plan to add proposed repeaters at the radio's spot and existing ones from your locked nodes.", color = PInk.dim, fontSize = 12.sp); return }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("+ PROPOSED HERE", false, "planner.net.addHere") {
            val pos = st.position() ?: return@Chip
            val prof = st.profiles.firstOrNull { it.id == st.profileId } ?: RadioProfile.HANDHELD
            val node = NetworkPlan.Node("p${sc.nodes.size + 1}-${(pos.lat * 1e5).roundToInt()}", "Proposed ${sc.nodes.count { it.proposed } + 1}", pos.lat, pos.lon,
                prof.copy(antennaM = st.radio.antennaM), proposed = true)
            st.scenario = sc.copy(nodes = sc.nodes + node); runNetwork(st, scope)
        }
        if (st.locked.isNotEmpty()) Chip("+ LOCKED AS EXISTING", false, "planner.net.addLocked") {
            val have = sc.nodes.map { it.id }.toSet()
            val add = st.locked.filter { it.id !in have }.map { t ->
                val proto = t.id.substringBefore(':').takeIf { it == "meshtastic" || it == "meshcore" }
                NetworkPlan.Node(t.id, t.name, t.lat, t.lon, RadioProfile("existing", "Existing node", proto, antennaM = t.heightM, source = "user"), proposed = false)
            }
            st.scenario = sc.copy(nodes = sc.nodes + add); runNetwork(st, scope)
        }
    }
    val r = st.network
    sc.nodes.forEach { nd ->
        val stat = r?.nodes?.firstOrNull { it.node.id == nd.id }
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(if (nd.proposed) PInk.predicted else PInk.sel, RoundedCornerShape(5.dp)))
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text("${nd.name}${if (nd.proposed) " (proposed)" else " (existing)"}", color = if (nd.enabled) PInk.text else PInk.dim, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text((nd.profile.protocol ?: "protocol not set") + (stat?.let { " · ${fmt1(it.areaKm2)} km², ${fmt1(it.uniqueKm2)} km² only it covers" } ?: "") +
                    (nd.profile.costUsd?.let { " · $${it.roundToInt()}" } ?: ""), color = PInk.dim, fontSize = 11.sp)
            }
            Text(if (nd.enabled) "OFF" else "ON", color = PInk.sel, fontSize = 11.sp, modifier = Modifier.clickable {
                st.scenario = sc.copy(nodes = sc.nodes.map { if (it.id == nd.id) it.copy(enabled = !it.enabled) else it }); runNetwork(st, scope)
            }.padding(6.dp).testTag("planner.net.toggle"))
            Text("REMOVE", color = PInk.dim, fontSize = 11.sp, modifier = Modifier.clickable {
                st.scenario = sc.copy(nodes = sc.nodes.filterNot { it.id == nd.id }); runNetwork(st, scope)
            }.padding(6.dp))
        }
    }
    if (r != null) Column(Modifier.testTag("planner.net.summary"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("${fmt1(r.coveredKm2)} km² covered, ${fmt1(r.redundantKm2)} km² by two or more nodes (${(r.redundancyShare * 100).roundToInt()} %)", color = PInk.text, fontSize = 13.sp)
        Text("Proposed hardware about $${r.costUsd.roundToInt()}" + if (r.uncosted > 0) " plus ${r.uncosted} node${if (r.uncosted == 1) "" else "s"} with no cost set" else "",
            color = PInk.text, fontSize = 13.sp)
        r.groups.forEach { (proto, groups) ->
            Text("$proto: ${groups.sumOf { it.size }} node${if (groups.sumOf { it.size } == 1) "" else "s"} in ${groups.size} modelled group${if (groups.size == 1) "" else "s"}",
                color = PInk.text, fontSize = 13.sp)
        }
        if (r.groups.size > 1) Text("Different protocols don't talk to each other: they are planned side by side, not linked.", color = PInk.dim, fontSize = 11.sp)
        Text("Links are modelled from terrain, not verified on air.", color = PInk.dim, fontSize = 11.sp)
    }
}

internal fun runNetwork(st: PlannerState, scope: CoroutineScope) {
    val g = st.grid ?: return
    val sc = st.scenario ?: return
    val elev = st.elevation()
    scope.launch { st.network = withContext(Dispatchers.Default) { NetworkPlan.run(g, sc, elev, st.stride.coerceAtLeast(2)) } }
}
