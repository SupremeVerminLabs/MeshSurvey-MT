package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.core.animateFloat
import meshsurvey.core.analysis.DualSetup
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.chat.ChatController
import meshsurvey.core.chat.ChatDemo
import meshsurvey.core.chat.ChatMessage
import meshsurvey.core.chat.ChatState
import meshsurvey.core.chat.ChatStatus
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.radio.MeshProtocol
import meshsurvey.core.radio.RadioState

/**
 * Field Edition chat room: pick one of the connected radios, then read and send on the channels that radio has set up,
 * or (Meshtastic) send a direct message to one node. Messages live in memory only, as long as the app is open.
 */
@Composable
fun ChatScreen(model: UiModel) {
    val all by model.station.receivers.collectAsState()
    val ready = all.filter { it.radioStatus.collectAsState().value.state == RadioState.READY }
    // -1: every radio in one timeline (shown when more than one radio is connected)
    var pick by remember { mutableStateOf(0) }
    val engine = ready.getOrNull(pick) ?: ready.firstOrNull()
    val demo = model.chatDemo

    Column(Modifier.fillMaxSize().padding(horizontal = Dimens.gutter, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (engine == null && !model.chatDemo) {
            ChatTitle("NO RADIO", demo = false)
            Text("Connect a radio in Radios to chat on its channels. Every radio you connect gets its own chat, and you pick which one to talk on here.",
                fontSize = 14.sp)
            OutlinedButton(onClick = { model.chatDemo = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Show a demo conversation") }
            return@Column
        }
        if (demo) {
            DemoChat(model)
            return@Column
        }
        val e = engine!!
        val all = pick == -1 && ready.size > 1
        if (Field.on) RadioStrip(model, ready, if (all) -1 else ready.indexOf(e)) { pick = it }
        else if (ready.size > 1) RadioPicker(ready, if (all) -1 else ready.indexOf(e)) { pick = it }
        if (all) {
            val states = ready.map { it.chat.state.collectAsState().value }
            AllRadiosChat(model, states, ready.map { r -> { ch: Int, t: String -> r.chat.send(ch, t) } }, demo = false)
        } else {
            val st by e.chat.state.collectAsState()
            LiveChat(model, e, st)
        }
    }
}

@Composable
private fun ChatTitle(source: String, demo: Boolean) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text("04 / $source", fontFamily = MonoFamily, fontSize = 12.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("CHAT ROOM", style = Condensed, fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
        }
        if (demo) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.border(1.dp, StageInk.tx, RoundedCornerShape(3.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Box(Modifier.size(8.dp).background(StageInk.tx, CircleShape))
            Text("SIMULATED", style = Condensed, fontSize = 13.sp, color = StageInk.tx)
        }
    }
}

@Composable
private fun RadioPicker(ready: List<SurveyEngine>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (ready.size > 1) Chip("All radios", selected == -1) { onPick(-1) }
        ready.forEachIndexed { i, e ->
            val info = e.radioStatus.collectAsState().value.info
            val unread = e.chat.state.collectAsState().value.unread.values.sum()
            Chip(radioName(info.protocol, info.myNodeNum ?: 0, null) + if (unread > 0) "  ($unread)" else "", i == selected) { onPick(i) }
        }
    }
}

/** Field look: every connected radio as a small device tile, so it is always clear which radio you are talking on. */
@Composable
private fun RadioStrip(model: UiModel, ready: List<SurveyEngine>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ready.size > 1) AllTile(ready.size, ready.sumOf { it.chat.state.collectAsState().value.unread.values.sum() }, selected == -1) { onPick(-1) }
        ready.forEachIndexed { i, e ->
            val info = e.radioStatus.collectAsState().value.info
            val unread = e.chat.state.collectAsState().value.unread.values.sum()
            val (pic, art) = radioPicture(model, info)
            RadioTile(('A' + i).toString(), radioName(info.protocol, info.myNodeNum ?: 0, null),
                (DualSetup.modelName(info) ?: art.label) + " · " + info.protocol.tag.uppercase(), pic, art, unread, i == selected) { onPick(i) }
        }
    }
}

@Composable
private fun RadioTile(letter: String, name: String, sub: String, pic: androidx.compose.ui.graphics.ImageBitmap?, art: DeviceArt,
                      unread: Int, selected: Boolean, onClick: () -> Unit) {
    val tone = if (selected) StageInk.rx else Pal.muted
    Row(Modifier.widthIn(min = 210.dp, max = 300.dp).fieldPanel(if (selected) StageInk.rx else null)
        .then(if (selected) Modifier.border(1.dp, StageInk.rx) else Modifier)
        .clickable(onClick = onClick).padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(width = 40.dp, height = 58.dp).fieldWell(), contentAlignment = Alignment.Center) {
            if (pic != null) androidx.compose.foundation.Image(pic, contentDescription = art.label,
                contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.padding(3.dp).matchParentSize())
            else Text(letter, style = Condensed, fontSize = 18.sp, color = tone)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Led(if (selected) Pal.ok else Pal.ok.copy(alpha = 0.6f), 8.dp, if (selected) 1f else 0.5f)
                Text("RADIO $letter", fontFamily = MonoFamily, fontSize = 11.sp, color = tone)
                if (selected) Text("TALKING", style = Condensed, fontSize = 11.sp, color = StageInk.rx)
            }
            Text(name.uppercase(), style = Condensed, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (unread > 0) Box(Modifier.background(StageInk.tx).padding(horizontal = 6.dp, vertical = 2.dp)) {
            Text("$unread", fontFamily = MonoFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.Black)
        }
    }
}

/** A channel or radio selector pill, at least 40 dp tall. */
@Composable
private fun Chip(label: String, on: Boolean, badge: Int = 0, code: String? = null, onClick: () -> Unit) {
    val accent = StageInk.rx
    val shape = if (Field.on) CutCornerShape(topEnd = 9.dp) else RoundedCornerShape(4.dp)
    Row(Modifier.heightIn(min = 40.dp).clip(shape)
        .background(if (on) accent.copy(alpha = 0.16f) else if (Field.on) (Field.style?.inset ?: Color.Transparent).copy(alpha = 0.6f) else Color.Transparent)
        .border(1.dp, if (on) accent else Pal.divider, shape)
        .clickable(onClick = onClick).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (Field.on && code != null) Text(code, fontFamily = MonoFamily, fontSize = 11.sp, color = if (on) accent else Pal.muted)
        Text(label.uppercase(), style = Condensed, fontSize = 15.sp, color = if (on) accent else MaterialTheme.colorScheme.onSurface, maxLines = 1)
        if (badge > 0) Box(Modifier.background(StageInk.tx, CircleShape).padding(horizontal = 6.dp, vertical = 1.dp)) {
            Text("$badge", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.Black)
        }
    }
}

/** Which conversation is open: a channel, or the direct messages with one node. */
private data class Room(val channel: Int, val peer: Long? = null, val direct: Boolean = false)

@Composable
private fun ColumnScope.LiveChat(model: UiModel, e: SurveyEngine, st: ChatState) {
    val info = e.radioStatus.collectAsState().value.info
    val nodes by e.nodes.collectAsState()
    var room by remember(e) { mutableStateOf(Room(st.channels.firstOrNull()?.index ?: 0)) }
    LaunchedEffect(e, room) { e.chat.opened(if (room.direct) null else room.channel) }
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val proto = if (info.protocol == MeshProtocol.MESHCORE) "MESHCORE" else "MESHTASTIC"
    ChatTitle("$proto · ${radioName(info.protocol, info.myNodeNum ?: 0, info.preset)}", demo = false)
    if (st.channels.isEmpty()) {
        Text(if (info.protocol == MeshProtocol.MESHCORE) "Reading this radio's channels…" else "This radio has no channels set up.", color = Pal.muted)
    }
    val mc = info.protocol == MeshProtocol.MESHCORE
    val mcPeers = if (mc) remember(st) { e.chat.directPeers() } else emptyList()
    val names = { n: Long -> nodes[n]?.let { it.longName ?: it.shortName } ?: mcPeers.firstOrNull { it.first == n }?.second ?: MeshEnums.nodeId(n) }
    Rooms(st, room, dms = true) { room = it }
    Messages(model, st.messages.filter { inRoom(it, room) }, names, Modifier.weight(1f))
    if (rxOnly) Text("Receive only is on in Settings, so sending is paused.", fontSize = 12.sp, color = Pal.warn)
    Composer(
        room = room, names = names,
        peers = if (!room.direct) emptyList() else if (mc) mcPeers.map { it.first }.sortedBy { names(it).lowercase() }
            else nodes.keys.filter { it != info.myNodeNum }.sortedBy { names(it).lowercase() },
        max = if (mc && room.direct) ChatController.MESHCORE_DM_MAX_BYTES else if (mc) ChatController.MESHCORE_MAX_BYTES else ChatController.MESHTASTIC_MAX_BYTES,
        onPeer = { room = room.copy(peer = it) },
        send = { text -> e.chat.send(room.channel, text, room.peer.takeIf { room.direct }) },
    )
}

private fun inRoom(m: ChatMessage, r: Room) = if (r.direct) m.peer != null && (r.peer == null || m.peer == r.peer) else m.peer == null && m.channel == r.channel

@Composable
private fun Rooms(st: ChatState, room: Room, dms: Boolean, onRoom: (Room) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        st.channels.forEach { c -> Chip(c.label, !room.direct && room.channel == c.index, st.unread[c.index] ?: 0, code = "CH${c.index}") { onRoom(Room(c.index)) } }
        if (dms) {
            Chip("Direct", room.direct, 0, code = "DM") { onRoom(Room(0, room.peer, direct = true)) }
        }
    }
}

@Composable
private fun Messages(model: UiModel, list: List<ChatMessage>, names: (Long) -> String, modifier: Modifier) {
    val state = rememberLazyListState()
    LaunchedEffect(list.size) { if (list.isNotEmpty()) state.animateScrollToItem(list.size - 1) }
    Box(modifier.fillMaxWidth().then(if (Field.on) Modifier.fieldWell() else Modifier.background(Pal.overlay.copy(alpha = 0.35f), RoundedCornerShape(4.dp))
        .border(1.dp, Pal.divider, RoundedCornerShape(4.dp)))) {
        if (list.isEmpty()) Text("No messages here yet. New ones appear as your radio hears them.",
            color = Pal.muted, fontSize = 13.sp, modifier = Modifier.align(Alignment.Center).padding(24.dp))
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = androidx.compose.foundation.layout.PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.id }) { Bubble(model, it, names) }
        }
    }
}

@Composable
private fun Bubble(model: UiModel, m: ChatMessage, names: (Long) -> String) {
    val accent = if (m.mine) StageInk.tx else StageInk.rx
    val shape = if (!Field.on) RoundedCornerShape(4.dp) else if (m.mine) CutCornerShape(topStart = 10.dp) else CutCornerShape(topEnd = 10.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.mine) Arrangement.End else Arrangement.Start) {
        Column(Modifier.widthIn(max = 520.dp).background(accent.copy(alpha = if (m.mine) 0.14f else 0.08f), shape)
            .border(1.dp, accent.copy(alpha = 0.55f), shape)
            .then(if (Field.on) Modifier.drawBehind {
                // a lit edge on the speaker's side, like a panel light
                val x = if (m.mine) size.width - 3.dp.toPx() else 0f
                drawRect(accent, androidx.compose.ui.geometry.Offset(x, 6.dp.toPx()), androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height - 12.dp.toPx()))
            } else Modifier)
            .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val who = when {
                m.mine && m.peer != null -> "YOU → ${names(m.peer!!).uppercase()}"
                m.mine -> "YOU"
                else -> (m.fromName ?: m.fromNode?.let(names) ?: "UNKNOWN").uppercase()
            }
            Text(who, style = Condensed, fontSize = 13.sp, color = accent, maxLines = 1)
            Text(m.text, fontSize = 15.sp)
            val metaColor = when (m.status) { ChatStatus.FAILED -> Pal.bad; ChatStatus.DELIVERED, ChatStatus.HEARD -> Pal.ok; else -> Pal.muted }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (m.mine && m.status != null) DeliveryMark(m.status!!)
                Text(meta(model, m), fontFamily = MonoFamily, fontSize = 11.sp, color = metaColor)
            }
        }
    }
}

/**
 * How far a message got, drawn as ticks: an empty pulsing ring while it goes to your radio, one tick once your radio sent it,
 * two ticks once a neighbour repeated it, two filled ticks when the node it was for confirmed it, a cross if it failed.
 */
@Composable
internal fun DeliveryMark(status: ChatStatus) {
    val pulse = if (status == ChatStatus.SENDING) {
        val t = androidx.compose.animation.core.rememberInfiniteTransition()
        t.animateFloat(0.3f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(700),
            androidx.compose.animation.core.RepeatMode.Reverse)).value
    } else 1f
    val c = when (status) { ChatStatus.FAILED -> Pal.bad; ChatStatus.SENDING, ChatStatus.SENT -> Pal.muted; else -> Pal.ok }
    androidx.compose.foundation.Canvas(Modifier.size(width = 20.dp, height = 12.dp)) {
        val w = 1.6.dp.toPx(); val h = size.height
        fun tick(x: Float) {
            val p = androidx.compose.ui.graphics.Path().apply { moveTo(x, h * 0.55f); lineTo(x + h * 0.32f, h * 0.88f); lineTo(x + h * 0.9f, h * 0.12f) }
            drawPath(p, c, style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Square))
        }
        when (status) {
            ChatStatus.SENDING -> drawCircle(c.copy(alpha = pulse), h * 0.36f, androidx.compose.ui.geometry.Offset(h * 0.5f, h * 0.5f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(w))
            ChatStatus.SENT -> tick(0f)
            ChatStatus.HEARD -> { tick(0f); tick(h * 0.55f) }
            ChatStatus.DELIVERED -> {
                drawRect(c.copy(alpha = 0.22f), size = androidx.compose.ui.geometry.Size(size.width, h))
                tick(1.dp.toPx()); tick(h * 0.55f + 1.dp.toPx())
            }
            ChatStatus.FAILED -> {
                drawLine(c, androidx.compose.ui.geometry.Offset(h * 0.15f, h * 0.15f), androidx.compose.ui.geometry.Offset(h * 0.85f, h * 0.85f), w)
                drawLine(c, androidx.compose.ui.geometry.Offset(h * 0.85f, h * 0.15f), androidx.compose.ui.geometry.Offset(h * 0.15f, h * 0.85f), w)
            }
        }
    }
}

private fun meta(model: UiModel, m: ChatMessage): String = buildList {
    add(model.platform.formatTime(m.ms))
    if (m.mine) add(m.status?.label ?: "") else {
        m.snr?.let { add("SNR ${if (it > 0) "+" else ""}${(kotlin.math.round(it * 10) / 10)} dB") }
        m.rssi?.let { add("$it dBm") }
        m.hops?.let { add(if (it == 0) "direct" else if (it == 1) "1 hop" else "$it hops") }
    }
    m.note?.let { add(it) }
}.filter { it.isNotBlank() }.joinToString(" · ")

@Composable
private fun Composer(room: Room, names: (Long) -> String, peers: List<Long>, max: Int, onPeer: (Long) -> Unit, send: (String) -> String?) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val bytes = text.trim().encodeToByteArray().size
    if (room.direct) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        var open by remember { mutableStateOf(false) }
        Text("To", fontSize = 13.sp, color = Pal.muted)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.heightIn(min = 40.dp)) {
                Text(room.peer?.let(names) ?: "Choose a node", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DropdownMenu(open, { open = false }) {
                if (peers.isEmpty()) DropdownMenuItem(text = { Text("No nodes heard yet") }, onClick = { open = false }, enabled = false)
                peers.take(60).forEach { p -> DropdownMenuItem(text = { Text(names(p)) }, onClick = { onPeer(p); open = false }) }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { text = it; error = null }, modifier = Modifier.weight(1f),
            placeholder = { Text(if (room.direct) "Message to one node" else "Message to everyone on this channel") },
            supportingText = { Text("$bytes / $max bytes", color = if (bytes > max) Pal.bad else Pal.muted, fontSize = 11.sp) },
            maxLines = 4)
        val canSend = bytes in 1..max && (!room.direct || room.peer != null)
        Button(onClick = { error = send(text); if (error == null) text = "" }, enabled = canSend, modifier = Modifier.heightIn(min = Dimens.touch)) {
            Text("SEND", style = Condensed, fontSize = 16.sp)
        }
    }
    error?.let { Text(it, color = Pal.bad, fontSize = 13.sp) }
}

/** The demo conversation: everything works on screen, nothing reaches a radio. */
@Composable
private fun ColumnScope.DemoChat(model: UiModel) {
    var extra by remember { mutableStateOf(listOf<ChatMessage>()) }
    val now = remember { model.engine.clock.wallMs() }
    val st = remember(extra) { ChatDemo.state(now, extra) }
    var extraB by remember { mutableStateOf(listOf<ChatMessage>()) }
    val stB = remember(extraB) { ChatDemo.stateB(now).let { b -> ChatState(b.protocol, b.channels, (b.messages + extraB).sortedBy { it.ms }, b.unread) } }
    var room by remember { mutableStateOf(Room(0)) }
    var pick by remember { mutableStateOf(-1) }
    ChatTitle(if (pick == -1) "ALL RADIOS · DEMO" else if (pick == 0) "MESHTASTIC · DEMO RADIO A" else "MESHCORE · DEMO RADIO B", demo = true)
    if (Field.on) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AllTile(2, 0, pick == -1) { pick = -1 }
        val art = DeviceArt.FIELD_RADIO
        RadioTile("A", "Demo radio", art.label + " · MESHTASTIC", rememberDeviceArt(art), art, 0, selected = pick == 0) { pick = 0 }
        RadioTile("B", "Hill radio", art.label + " · MESHCORE", rememberDeviceArt(art), art, 0, selected = pick == 1) { pick = 1 }
    } else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("All radios", pick == -1) { pick = -1 }; Chip("Radio A", pick == 0) { pick = 0 }; Chip("Radio B", pick == 1) { pick = 1 }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Made-up conversation. Nothing you type here is sent.", fontSize = 12.sp, color = Pal.muted, modifier = Modifier.weight(1f))
        TextButton(onClick = { model.chatDemo = false }) { Text("Leave demo") }
    }
    fun demoSend(r: Int, ch: Int, t: String): String? {
        val m = ChatMessage(10_000L + extra.size + extraB.size, model.engine.clock.wallMs(), ch, null, null, null, t.trim(), true, ChatStatus.SENT,
            null, null, null, null, "demo, not sent")
        if (r == 0) extra = extra + m else extraB = extraB + m
        return null
    }
    if (pick == -1) { AllRadiosChat(model, listOf(st, stB), listOf({ ch, t -> demoSend(0, ch, t) }, { ch, t -> demoSend(1, ch, t) }), demo = true); return }
    if (pick == 1) {
        val namesB = { n: Long -> stB.messages.firstOrNull { it.fromNode == n }?.fromName ?: MeshEnums.nodeId(n) }
        Rooms(stB, room, dms = false) { room = it }
        Messages(model, stB.messages.filter { inRoom(it, room) }, namesB, Modifier.weight(1f))
        Composer(room, namesB, emptyList(), ChatController.MESHCORE_MAX_BYTES, {}, { t -> demoSend(1, room.channel, t) })
        return
    }
    val names = { n: Long -> st.messages.firstOrNull { it.fromNode == n }?.fromName ?: MeshEnums.nodeId(n) }
    Rooms(st, room, dms = true) { room = it }
    Messages(model, st.messages.filter { inRoom(it, room) }, names, Modifier.weight(1f))
    Composer(room, names, peers = st.messages.mapNotNull { it.peer }.distinct(), max = ChatController.MESHTASTIC_MAX_BYTES,
        onPeer = { room = room.copy(peer = it) },
        send = { t ->
            extra = extra + ChatMessage(10_000L + extra.size, model.engine.clock.wallMs(), room.channel, room.peer.takeIf { room.direct }, null, null,
                t.trim(), true, ChatStatus.SENT, null, null, null, null, "demo, not sent")
            null
        })
}


/** The tile that puts every connected radio's messages into one timeline. */
@Composable
private fun AllTile(radios: Int, unread: Int, selected: Boolean, onClick: () -> Unit) {
    val tone = if (selected) StageInk.rx else Pal.muted
    Row(Modifier.widthIn(min = 150.dp).fieldPanel(if (selected) StageInk.rx else null)
        .then(if (selected) Modifier.border(1.dp, StageInk.rx) else Modifier)
        .clickable(onClick = onClick).padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(width = 40.dp, height = 58.dp).fieldWell(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(radios.coerceAtMost(4)) { i -> Box(Modifier.size(width = 22.dp, height = 6.dp).background(tone.copy(alpha = 1f - i * 0.18f))) }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("$radios RADIOS", fontFamily = MonoFamily, fontSize = 11.sp, color = tone)
            Text("ALL RADIOS", style = Condensed, fontSize = 16.sp, maxLines = 1)
            Text("ONE TIMELINE", fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted, maxLines = 1)
        }
        if (unread > 0) Box(Modifier.background(StageInk.tx).padding(horizontal = 6.dp, vertical = 2.dp)) {
            Text("$unread", fontFamily = MonoFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.Black)
        }
    }
}

/**
 * Every connected radio's messages in one timeline. A message two radios heard shows once, with each radio's signal (the
 * best marked), and you pick which radio sends your reply. Channels are matched by name.
 */
@Composable
private fun ColumnScope.AllRadiosChat(model: UiModel, states: List<ChatState>, senders: List<(Int, String) -> String?>, demo: Boolean) {
    val merged = remember(states) { meshsurvey.core.chat.ChatMerge.merge(states) }
    val labels = remember(states) { states.flatMap { st -> st.channels.map { it.label } }.distinct() }
    var label by remember { mutableStateOf(labels.firstOrNull() ?: "Primary") }
    var from by remember { mutableStateOf(0) }
    if (!demo) ChatTitle("ALL RADIOS · ${states.size} CONNECTED", demo = false)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEach { l -> Chip(l, l == label, 0, code = "CH") { label = l } }
    }
    val list = merged.filter { it.channelLabel == label }
    val state = rememberLazyListState()
    LaunchedEffect(list.size) { if (list.isNotEmpty()) state.animateScrollToItem(list.size - 1) }
    Box(Modifier.weight(1f).fillMaxWidth().then(if (Field.on) Modifier.fieldWell() else Modifier.background(Pal.overlay.copy(alpha = 0.35f), RoundedCornerShape(4.dp)))) {
        if (list.isEmpty()) Text("No messages on this channel yet on any radio.", color = Pal.muted, fontSize = 13.sp,
            modifier = Modifier.align(Alignment.Center).padding(24.dp))
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = androidx.compose.foundation.layout.PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list.size) { i ->
                val g = list[i]
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Bubble(model, g.first) { n -> MeshEnums.nodeId(n) }
                    HeardBy(g, mine = g.first.mine)
                }
            }
        }
    }
    // reply: from a radio that has this channel
    val able = states.indices.filter { r -> states[r].channels.any { it.label == label } }
    if (from !in able) able.firstOrNull()?.let { from = it }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("SEND FROM", style = Condensed, fontSize = 13.sp, letterSpacing = 1.sp, color = Pal.muted)
        able.forEach { r -> Chip("Radio ${'A' + r}", from == r) { from = r } }
    }
    val st = states.getOrNull(from)
    val ch = st?.channels?.firstOrNull { it.label == label }?.index ?: 0
    Composer(Room(ch), { n -> MeshEnums.nodeId(n) }, emptyList(),
        if (st?.protocol == MeshProtocol.MESHCORE) ChatController.MESHCORE_MAX_BYTES else ChatController.MESHTASTIC_MAX_BYTES, {},
        { t -> senders.getOrNull(from)?.invoke(ch, t) ?: "That radio is no longer connected." })
}

/** Which radios heard a message and how well: "A +6.5 dB · B −4 dB", the best one lit. */
@Composable
private fun HeardBy(g: meshsurvey.core.chat.ChatMerge.Merged, mine: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (mine) "SENT ON" else "HEARD ON", fontFamily = MonoFamily, fontSize = 10.sp, color = Pal.muted)
            g.copies.forEach { c ->
                val best = g.best == c.radio
                val tone = if (best) Pal.ok else Pal.muted
                Row(Modifier.border(1.dp, tone.copy(alpha = if (best) 0.9f else 0.4f)).padding(horizontal = 5.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (best) Led(Pal.ok, 6.dp)
                    Text("${'A' + c.radio}" + (c.message.snr?.let { s -> " " + (if (s > 0) "+" else "") + (kotlin.math.round(s * 10) / 10) + " dB" } ?: ""),
                        fontFamily = MonoFamily, fontSize = 10.sp, color = tone)
                }
            }
        }
    }
}
