package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.chat.ChatInbox
import meshsurvey.core.chat.ChatMessage
import meshsurvey.core.chat.ChatState
import meshsurvey.core.radio.MeshProtocol

/*
 * Astra frames 22 (Channel conversation with sending locked) and 23 (Channels and receive-only controls) on phones in the
 * Standard and Bright sun themes. The conversation list and messages are the radio's own (kept in memory only, never in the
 * survey log). While receive only is on, the message box is replaced by a locked bar with the reason beside it; the radio's chat
 * controller refuses sending on its own as well, so this only adds to the lock. Turning receive only off asks first, exactly as
 * the status strip does.
 */

/** One radio's chat on a phone in the Astra themes: the channel and direct lists, or the open conversation. */
@Composable
internal fun AxChatPane(model: UiModel, st: ChatState, names: (Long) -> String, peers: List<Long>, subtitle: String, max: (ChatInbox.Entry) -> Int,
                        open: ChatInbox.Entry?, menu: @Composable () -> Unit, banner: @Composable () -> Unit,
                        send: (ChatInbox.Entry, String) -> String?) {
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    var confirmTx by remember { mutableStateOf(false) }
    fun title(en: ChatInbox.Entry) = en.label ?: en.peer?.let(names) ?: "Direct"
    if (open == null) AxChatList(model, st, names, peers, subtitle, rxOnly, menu, banner, onRx = { on ->
        if (on) model.station.setRxOnly(true) else confirmTx = true
    })
    else AxConversation(model, st, open, title(open), names, rxOnly, max(open), menu, banner, send)
    if (confirmTx) AlertDialog(onDismissRequest = { confirmTx = false },
        title = { Text("Allow transmissions?") },
        text = { Text("The app may then send tests you start (and, if switched on in the Lab tab, experimental pings and answers) and " +
            "chat messages you send. Passive logging never transmits. This setting describes what this app does; it cannot silence the " +
            "radio's own firmware.") },
        confirmButton = { TextButton(onClick = { model.station.setRxOnly(false); confirmTx = false }) { Text("Allow") } },
        dismissButton = { TextButton(onClick = { confirmTx = false }) { Text("Keep RX only") } })
}

@Composable
private fun AxChatList(model: UiModel, st: ChatState, names: (Long) -> String, peers: List<Long>, subtitle: String, rxOnly: Boolean,
                       menu: @Composable () -> Unit, banner: @Composable () -> Unit, onRx: (Boolean) -> Unit) {
    val t = Ax.tk
    var direct by remember { mutableStateOf(model.chatRoom?.startsWith("dm:") == true) }
    Column(Modifier.fillMaxSize()) {
        banner()
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AxSegmented(listOf("Channels", "Direct"), if (direct) 1 else 0) { direct = it == 1 }
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(subtitle.uppercase().replace(" · ", " / "), style = axLabel(14.sp), color = t.secondary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                menu()
            }
            val entries = ChatInbox.entries(st).filter { it.direct == direct }
            if (!direct && st.channels.isEmpty()) Text(if (st.protocol == MeshProtocol.MESHCORE) "Reading this radio's channels…"
                else "This radio has no channels set up.", fontSize = 14.sp, color = t.secondary)
            if (direct && entries.isEmpty()) Text("No direct messages yet.", fontSize = 14.sp, color = t.secondary)
            if (entries.isNotEmpty()) AxPanel {
                entries.forEachIndexed { i, en ->
                    val title = en.label ?: en.peer?.let(names) ?: "Direct"
                    val sub = en.last?.let { m -> (if (m.mine) "You" else m.fromName ?: m.fromNode?.let(names) ?: "Unknown") +
                        " · " + model.platform.formatTime(m.ms).take(5) } ?: if (en.direct) "No messages yet" else "No recent conversation"
                    AxChatRow(if (en.direct) "chat" else "chat", title, sub, en.unread, divider = i < entries.lastIndex) { model.chatRoom = en.key }
                }
            }
            if (direct && peers.isNotEmpty()) {
                var pickPeer by remember { mutableStateOf(false) }
                Box {
                    AxSecondaryButton("New direct message", Modifier.fillMaxWidth(), icon = "plus") { pickPeer = true }
                    DropdownMenu(pickPeer, { pickPeer = false }) {
                        peers.take(80).forEach { p -> DropdownMenuItem(text = { Text(names(p)) }, onClick = { pickPeer = false; model.chatRoom = ChatInbox.directKey(p) }) }
                    }
                }
            }
            AxSection("Message controls", modifier = Modifier.padding(top = 6.dp))
            AxPanel {
                AxSwitchRow("Receive only", rxOnly, if (rxOnly) "Sending is locked in this app" else "Messages you send go out on the air", onRx)
                AxValueRow("Survey log", "Message text not stored", valueColor = t.secondary, divider = false)
            }
            Text("Select a channel to read its conversation. Messages stay in memory only while the app is open.", fontSize = 14.sp, color = t.secondary)
            AxSecondaryButton("Radio settings", Modifier.fillMaxWidth(), icon = "settings") { model.tabRequest = Tab.SETUP }
        }
    }
}

/** A conversation row: an icon tile, the name, one line (who spoke last and when), unread count and a chevron. */
@Composable
private fun AxChatRow(icon: String, title: String, sub: String, unread: Int, divider: Boolean, onClick: () -> Unit) {
    val t = Ax.tk
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 66.dp).clickable(onClickLabel = "Open $title", onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(t.selectedSurface), contentAlignment = Alignment.Center) {
                AxIcon(icon, size = 22.dp, tint = t.accent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, fontSize = 14.sp, color = t.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (unread > 0) Box(Modifier.clip(RoundedCornerShape(5.dp)).background(t.primaryFill).padding(horizontal = 7.dp, vertical = 2.dp)) {
                Text("$unread", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = t.primaryText)
            }
            AxIcon("right", size = 20.dp, tint = t.secondary)
        }
        if (divider) Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(t.divider))
    }
}

/** A switch row: the label (and one line under it) at the left, the switch at the right; the whole row toggles. */
@Composable
private fun AxSwitchRow(label: String, on: Boolean, sub: String?, onChange: (Boolean) -> Unit) {
    val t = Ax.tk
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClickLabel = label) { onChange(!on) }.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, fontSize = 15.sp, color = t.text, fontWeight = FontWeight.Medium)
                if (sub != null) Text(sub, fontSize = 13.sp, color = t.secondary)
            }
            Switch(on, onCheckedChange = { onChange(it) }, colors = SwitchDefaults.colors(checkedThumbColor = t.primaryText,
                checkedTrackColor = t.primaryFill, checkedBorderColor = t.primaryFill, uncheckedThumbColor = t.secondary,
                uncheckedTrackColor = t.raised, uncheckedBorderColor = t.stroke))
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(t.divider))
    }
}

@Composable
private fun AxConversation(model: UiModel, st: ChatState, en: ChatInbox.Entry, title: String, names: (Long) -> String, rxOnly: Boolean, max: Int,
                           menu: @Composable () -> Unit, banner: @Composable () -> Unit, send: (ChatInbox.Entry, String) -> String?) {
    val t = Ax.tk
    PlatformBackHandler(enabled = true) { model.chatRoom = null }
    Column(Modifier.fillMaxSize()) {
        banner()
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clickable(onClickLabel = "Back to the channel list") { model.chatRoom = null }, contentAlignment = Alignment.Center) {
                AxIcon("left", size = 24.dp, tint = t.text, contentDescription = "Back")
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = Condensed.copy(fontSize = 22.sp), color = t.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (en.direct) "Direct message" else "Channel ${en.channel} · everyone on it", fontSize = 13.sp, color = t.secondary, maxLines = 1)
            }
            menu()
        }
        val list = ChatInbox.messages(st, en)
        val state = rememberLazyListState()
        LaunchedEffect(list.size) { if (list.isNotEmpty()) state.animateScrollToItem(list.size - 1) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (list.isEmpty()) Text("No messages here yet. New ones appear as your radio hears them.", fontSize = 14.sp, color = t.secondary,
                modifier = Modifier.align(Alignment.Center).padding(24.dp))
            LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { AxSection("Earlier conversation") }
                items(list, key = { it.id }) { AxBubble(model, it, names, showSender = !en.direct) }
            }
        }
        if (rxOnly) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AxPanel(highlight = true) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AxIcon("lock", size = 22.dp, tint = t.accent)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("RX only is on", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.accent)
                            Text("Sending is unavailable. Receiving and logging go on.", fontSize = 14.sp, color = t.text)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(8.dp)).background(t.disabled)
                    .semantics { contentDescription = "Message sending locked: receive only is on" },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    AxIcon("lock", size = 18.dp, tint = t.secondary); Spacer(Modifier.width(8.dp))
                    Text("Message sending locked", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.secondary)
                }
            }
        } else AxComposer(max, "Message $title") { text -> send(en, text) }
    }
}

/** A message: others on the left in a panel with the sender in the information colour; yours on the right in the selected surface. */
@Composable
private fun AxBubble(model: UiModel, m: ChatMessage, names: (Long) -> String, showSender: Boolean) {
    val t = Ax.tk
    val shape = RoundedCornerShape(10.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.mine) Arrangement.End else Arrangement.Start) {
        Column(Modifier.widthIn(max = 292.dp).clip(shape).background(if (m.mine) t.selectedSurface else t.panel)
            .border(t.outlineWidth.dp, if (m.mine) t.accent.copy(alpha = if (t.dark) 0.7f else 1f) else t.stroke.copy(alpha = if (t.dark) 0.75f else 1f), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val who = if (m.mine) "You" else if (showSender) m.fromName ?: m.fromNode?.let(names) ?: "Unknown" else ""
                Text(who, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (m.mine) t.accent else t.information, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(16.dp))
                Text(model.platform.formatTime(m.ms).take(5), fontSize = 13.sp, fontFamily = MonoFamily, fontWeight = FontWeight.SemiBold, color = t.secondary)
            }
            Text(m.text, fontSize = 15.sp, color = t.text)
            val meta = buildList {
                if (m.mine) m.status?.let { add(it.label) } else {
                    m.snr?.let { add("SNR ${if (it > 0) "+" else ""}${kotlin.math.round(it * 10) / 10} dB".replace('-', '−')) }
                    m.rssi?.let { add("$it dBm".replace('-', '−')) }
                    m.hops?.let { add(if (it == 0) "direct" else if (it == 1) "1 hop" else "$it hops") }
                }
                m.note?.let { add(it) }
            }.filter { it.isNotBlank() }
            if (meta.isNotEmpty() || (m.mine && m.status != null)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(meta.joinToString(" · "), fontSize = 12.sp, color = t.secondary, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
                if (m.mine) m.status?.let { DeliveryMark(it) }
            }
        }
    }
}

/** The message box: a field and a send key; the byte count shows once the message is getting long. */
@Composable
private fun AxComposer(max: Int, placeholder: String, send: (String) -> String?) {
    val t = Ax.tk
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val bytes = text.trim().encodeToByteArray().size
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (bytes > max * 7 / 10) Text("$bytes / $max bytes", fontSize = 12.sp, color = if (bytes > max) t.alertText else t.secondary,
            modifier = Modifier.align(Alignment.End))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val shape = RoundedCornerShape(8.dp)
            TextField(text, { text = it; error = null }, modifier = Modifier.weight(1f).border(t.outlineWidth.dp, t.stroke, shape),
                placeholder = { Text(placeholder, maxLines = 1, color = t.secondary) }, maxLines = 4, shape = shape,
                colors = TextFieldDefaults.colors(focusedContainerColor = t.panel, unfocusedContainerColor = t.panel,
                    focusedTextColor = t.text, unfocusedTextColor = t.text, cursorColor = t.accent,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent))
            val canSend = bytes in 1..max
            Box(Modifier.size(52.dp).clip(shape).background(if (canSend) t.primaryFill else t.disabled)
                .clickable(enabled = canSend, onClickLabel = "Send") { error = send(text); if (error == null) text = "" },
                contentAlignment = Alignment.Center) {
                AxIcon("send", size = 22.dp, tint = if (canSend) t.primaryText else t.secondary, contentDescription = "Send")
            }
        }
        error?.let { Text(it, color = t.alertText, fontSize = 13.sp) }
    }
}
