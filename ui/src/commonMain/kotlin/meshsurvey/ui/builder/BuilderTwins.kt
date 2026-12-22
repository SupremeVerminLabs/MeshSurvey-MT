@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package meshsurvey.ui.builder

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.fleet.ConfigBackups
import meshsurvey.core.fleet.Deployments
import meshsurvey.core.fleet.FeedLines
import meshsurvey.core.hardware.BuildScene
import meshsurvey.core.hardware.PartScene
import meshsurvey.core.hardware.Twins
import meshsurvey.core.hardware.VisualLevel
import meshsurvey.core.proto.NodeRecord
import meshsurvey.core.store.SqlStore
import meshsurvey.ui.Pal

/**
 * My radios: each install record (from Deployments) and each linked node, shown as a digital twin with its build in 3D and
 * its recorded history: firmware, place, installs, photos, visits, power and signal as last heard, and settings backups.
 * Linking a build only stores the link on this device. Nothing here sends anything to a radio.
 */
@Composable
fun TwinsTab(lib: BuilderLibrary, builds: BuildsState, store: SqlStore, version: Int, phone: Boolean, nowMs: () -> Long,
             nodes: () -> Map<Long, NodeRecord>, myNodeNum: () -> Long?, onOpenBuild: (String) -> Unit, modifier: Modifier) {
    var links by remember { mutableStateOf(Twins.decode(store.getMeta(Twins.META_KEY))) }
    fun saveLinks(l: Twins.Links) { links = l; store.setMeta(Twins.META_KEY, Twins.encode(l)) }
    val deployments = remember(version) { Deployments.decode(store.getMeta(Deployments.META_KEY)) }
    val feeds = remember(version) { FeedLines.decode(store.getMeta(FeedLines.META_KEY)) }
    val backups = remember(version) { ConfigBackups.decode(store.getMeta(ConfigBackups.META)) }
    val known = nodes()
    val twins = remember(deployments, links, builds.builds, known) { Twins.list(deployments, links, builds.builds, known) }
    var open by remember { mutableStateOf<String?>(null) }
    val me = myNodeNum()
    val t = twins.firstOrNull { it.key == open }
    if (t == null) {
        Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Your real radios beside their virtual builds. Install records come from Deployments; you can also link the radio " +
                "connected now. Links stay on this device and nothing is sent to a radio.", fontSize = 12.sp)
            if (me != null && twins.none { it.nodeNum == me }) {
                Text("Connected radio: !${me.toString(16)}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                if (builds.builds.isEmpty()) Text("Make a build first to link it.", fontSize = 12.sp, color = Pal.muted)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    builds.builds.forEach { b -> FilterChip(false, { saveLinks(links.linkNode(me, b.id)) }, { Text("Link to ${b.name}") }) }
                }
            }
            twins.forEach { tw ->
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().clickable { open = tw.key }.heightIn(min = 48.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tw.title + if (tw.deployment?.retired == true) " (retired)" else "", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(listOfNotNull(tw.build?.let { "Build: ${it.name}" } ?: "No build linked", tw.deployment?.site?.ifBlank { null },
                            tw.node?.lastHeard?.let { "heard" }).joinToString(" · "), fontSize = 12.sp, color = Pal.muted)
                    }
                }
            }
            if (twins.isEmpty()) Text("No install records yet. Add one in Deployments, or connect a radio to link it.", fontSize = 13.sp, color = Pal.muted)
        }
        return
    }
    var scene by remember(t.key) { mutableStateOf<PartScene?>(null) }
    var az by remember { mutableStateOf(35.0) }
    var el by remember { mutableStateOf(25.0) }
    var dragging by remember { mutableStateOf(false) }
    val b = t.build
    LaunchedEffect(t.key, b, version) {
        scene = if (b == null) null else withContext(Dispatchers.Default) {
            BuildScene.scene(b, lib.catalog, VisualLevel.DEPLOYED, BuildScene.Layout.ASSEMBLED)
        }
    }
    val facts = remember(t, version) {
        Twins.facts(t, lib.catalog, t.deployment?.let { feeds[it.id] }, backups.filter { it.node == t.nodeNum }, nowMs() / 1000)
    }
    Column(modifier) {
        TextButton(onClick = { open = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text("All radios") }
        Text(t.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val sc = scene
            if (sc != null && sc.triangleCount > 0) PartViewport(sc, az, el, dragging, gizmoMm = 20.0,
                onDrag = { dx, dy -> az -= dx * 0.4; el = (el + dy * 0.4).coerceIn(-89.0, 89.0) }, onDragging = { dragging = it },
                modifier = Modifier.fillMaxWidth().height(if (phone) 220.dp else 300.dp))
            Text("Linked build", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(b == null, {
                    saveLinks(t.deployment?.let { links.linkDeployment(it.id, null) } ?: links)
                    t.nodeNum?.let { n -> saveLinks(links.linkNode(n, null)) }
                }, { Text("None") })
                builds.builds.forEach { bb ->
                    FilterChip(b?.id == bb.id, {
                        val d = t.deployment
                        val n = t.nodeNum
                        if (d != null) saveLinks(links.linkDeployment(d.id, bb.id)) else if (n != null) saveLinks(links.linkNode(n, bb.id))
                    }, { Text(bb.name) })
                }
            }
            if (b != null) OutlinedButton(onClick = { onOpenBuild(b.id) }) { Text("Open the build") }
            Text("What's recorded", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            facts.forEach { (k, v) ->
                Row { Text("$k: ", fontSize = 12.sp, fontWeight = FontWeight.Bold); Text(v ?: "nothing recorded", fontSize = 12.sp, color = if (v == null) Pal.muted else androidx.compose.material3.MaterialTheme.colorScheme.onSurface) }
            }
            Text("Installs, photos and visits are edited in Deployments; survey history for this node is in History. Power and " +
                "signal are what this radio last heard, not a live reading.", fontSize = 11.sp, color = Pal.muted)
        }
    }
}
