package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import meshsurvey.core.map.NodeIdentity
import meshsurvey.core.model.KnownNode
import meshsurvey.core.toolkit.LastPing

/** Saves (or clears, when [alias] is blank) a local name for a node; nothing leaves the device. */
fun UiModel.setAlias(key: String, alias: String?) {
    val c = alias?.let { LastPing.clean(it) }.orEmpty()
    aliases = if (c.isEmpty()) aliases - key else aliases + (key to c)
    station.store.setMeta(LastPing.META_ALIASES, LastPing.encode(aliases))
}

/**
 * Toolkit 4: the three strongest answers to your newest finished ping or discovery, on the map. Shows how old they are,
 * your own names for nodes (tap a row), and never puts one name on a short ID that several nodes share.
 */
@Composable
fun LastPingCard(model: UiModel, modifier: Modifier = Modifier) {
    val engine = model.engine
    val st by engine.probes.state.collectAsState()
    val dataVersion by engine.dataVersion.collectAsState()
    val nodes by engine.nodes.collectAsState()
    val demoNow = model.lastPingDemoNow
    var now by remember { mutableStateOf(demoNow ?: engine.clock.wallMs()) }
    LaunchedEffect(engine, demoNow) { if (demoNow == null) while (true) { now = engine.clock.wallMs(); delay(1000) } }
    val known = remember(engine, dataVersion, nodes) {
        val stored = engine.store.knownNodes()
        val ids = stored.map { it.nodeId.lowercase() }.toSet()
        stored + nodes.values.filter { it.num in 1..0xfffffffeL }.map { n ->
            KnownNode("meshtastic", "!" + n.num.toString(16).padStart(8, '0'), n.longName ?: n.shortName, null, null, null, 0, "nodedb")
        }.filter { it.nodeId.lowercase() !in ids }
    }
    val card = LastPing.card(model.lastPingDemo ?: st.recent, now, known, model.aliases) ?: return
    var editing by remember { mutableStateOf<LastPing.Row?>(null) }
    val faded = card.stale
    Column(modifier.width(236.dp).background(Pal.overlay, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp)
        .semantics { contentDescription = "Last ping: " + card.headline }) {
        Text("Last ping", fontSize = 11.sp, color = Pal.muted)
        Text(card.headline, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (faded) Pal.muted else Pal.onOverlay)
        if (faded) Text("Older than ${LastPing.STALE_MS / 60_000} min, so it may not match where you are now.", fontSize = 11.sp, color = Pal.muted)
        card.rows.forEachIndexed { i, r ->
            Column(Modifier.padding(top = 4.dp).then(if (r.aliasKey != null) Modifier.clickable { editing = r } else Modifier)) {
                // Name on its own line so it is not cut short; signal and ID underneath.
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${i + 1}.", fontSize = 13.sp, color = Pal.muted)
                    Text(r.label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (faded) Pal.muted else Pal.onOverlay, fontWeight = if (i == 0) FontWeight.SemiBold else FontWeight.Normal)
                }
                val signal = listOfNotNull(r.snr?.let { "${fmtDb(it)} dB" }, r.rssi?.let { "$it dBm" }).joinToString(" · ")
                val id = if (r.label == r.idText) null else r.idText
                val why = when (r.state) {
                    NodeIdentity.State.AMBIGUOUS -> "could be any of them"
                    NodeIdentity.State.UNKNOWN -> if (r.idText.contains("byte")) "not in your node list; another node may share this ID" else "not in your node list"
                    NodeIdentity.State.CANDIDATE -> "the only match in your node list"
                    NodeIdentity.State.CONFIRMED -> null
                }
                if (signal.isNotEmpty()) Text(signal, fontSize = 12.sp, color = if (faded) Pal.muted else Pal.onOverlay, modifier = Modifier.padding(start = 18.dp))
                listOfNotNull(id, why).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                    Text(it, fontSize = 11.sp, color = Pal.muted, maxLines = 3, modifier = Modifier.padding(start = 18.dp)) }
            }
        }
        if (card.newerWaiting) Text("A newer ping is waiting for answers.", fontSize = 11.sp, color = Pal.muted, modifier = Modifier.padding(top = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            TextButton(onClick = { model.moveLastPing() }) { Text("Move", fontSize = 12.sp) }
            TextButton(onClick = { model.updateShowLastPing(false) }) { Text("Hide", fontSize = 12.sp) }
        }
        if (card.rows.any { it.aliasKey != null }) Text("Tap a name to give it your own.", fontSize = 11.sp, color = Pal.muted)
    }
    editing?.let { r -> val key = r.aliasKey ?: return@let
        AliasDialog(r, model.aliases[key], { editing = null }) { model.setAlias(key, it); editing = null } }
}

private fun fmtDb(v: Double): String = ((v * 10).let { kotlin.math.round(it) } / 10).toString().removeSuffix(".0")

@Composable
private fun AliasDialog(r: LastPing.Row, current: String?, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    var text by remember(r.heardId) { mutableStateOf(current.orEmpty()) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("Your name for ${r.idText}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(text, { text = it.take(LastPing.MAX_ALIAS) }, singleLine = true, label = { Text("Name (on this device only)") })
                if (r.state == NodeIdentity.State.UNKNOWN && r.idText.contains("byte"))
                    Text("This is only part of a key. If another node with the same start turns up, the name will be wrong for one of them.",
                        fontSize = 12.sp, color = Pal.muted)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("Save") } },
        dismissButton = { Row {
            if (current != null) TextButton(onClick = { onSave(null) }) { Text("Remove name") }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        } })
}
