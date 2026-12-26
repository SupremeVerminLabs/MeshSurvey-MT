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
import androidx.compose.material3.Switch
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import meshsurvey.core.chat.ChatInbox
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
 * Chat, laid out like the Meshtastic and MeshCore apps: a list of conversations (the radio's channels, then direct
 * messages), and a full-screen conversation when one is opened, so several messages fit on a phone. The radio you talk on
 * is a small menu in the header. On wide windows the list and the conversation sit side by side. Messages live in memory
 * only, as long as the app is open.
 */
@Composable
fun ChatScreen(model: UiModel) {
    val all by model.station.receivers.collectAsState()
    val ready = all.filter { it.radioStatus.collectAsState().value.state == RadioState.READY }
    // -1: every radio in one timeline (offered when more than one radio is connected)
    var pick by remember { mutableStateOf(0) }
    val engine = ready.getOrNull(pick) ?: ready.firstOrNull()
    if (model.chatDemo) { DemoChat(model); return }
    if (engine == null) {
        if (Ax.on && LocalUiVariant.current == UiVariant.ANDROID) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AxPanel {
                    Text("Connect a radio in Radios to read and send on its channels.", fontSize = 15.sp, color = Ax.tk.text,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
                }
                AxPrimaryButton("Open Radios", Modifier.fillMaxWidth(), icon = "antenna") { model.tabRequest = Tab.SETUP }
                AxSecondaryButton("Show a demo conversation", Modifier.fillMaxWidth(), icon = "chat") { model.chatDemo = true }
            }
            return
        }
        Column(Modifier.fillMaxSize().padding(Dimens.gutter), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ChatHeader("Chat", null, onBack = null) {}
            Text("Connect a radio in Radios to chat on its channels.", fontSize = 15.sp)
            OutlinedButton(onClick = { model.chatDemo = true }, modifier = Modifier.heightIn(min = Dimens.touch)) { Text("Show a demo conversation") }
        }
        return
    }
    val menu: @Composable () -> Unit = {
        RadioMenu(ready.map { e -> e.radioStatus.collectAsState().value.info.let { radioName(it.protocol, it.myNodeNum ?: 0, null) } },
            ready.map { it.chat.state.collectAsState().value.unread.values.sum() }, if (pick == -1 && ready.size > 1) -1 else ready.indexOf(engine)) {
            pick = it; model.chatRoom = null
        }
    }
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    if (pick == -1 && ready.size > 1) {
        val states = ready.map { it.chat.state.collectAsState().value }
        AllRadiosChat(model, states, ready.map { r -> { ch: Int, t: String -> r.chat.send(ch, t) } }, menu, banner = {})
        return
    }
    val e = engine
    val st by e.chat.state.collectAsState()
    val info = e.radioStatus.collectAsState().value.info
    val nodes by e.nodes.collectAsState()
    val mc = info.protocol == MeshProtocol.MESHCORE
    val mcPeers = if (mc) remember(st) { e.chat.directPeers() } else emptyList()
    val names = { n: Long -> nodes[n]?.let { it.longName ?: it.shortName } ?: mcPeers.firstOrNull { it.first == n }?.second ?: MeshEnums.nodeId(n) }
    val peers = if (mc) mcPeers.map { it.first } else nodes.keys.filter { it != info.myNodeNum }.toList()
    ChatPane(model, st, names, peers.sortedBy { names(it).lowercase() },
        subtitle = (if (mc) "MeshCore" else "Meshtastic") + " · " + radioName(info.protocol, info.myNodeNum ?: 0, info.preset),
        max = { en -> if (mc && en.direct) ChatController.MESHCORE_DM_MAX_BYTES else if (mc) ChatController.MESHCORE_MAX_BYTES else ChatController.MESHTASTIC_MAX_BYTES },
        notice = if (rxOnly) "Receive only is on in Settings, so sending is paused." else null,
        onOpen = { en -> e.chat.opened(if (en == null || en.direct) null else en.channel) },
        menu = menu, banner = { if (mc) McInboxSwitch(e) },
        send = { en, t -> e.chat.send(en.channel, t, en.peer) })
}

/**
 * The user's switch for reading a MeshCore radio's message inbox (review M2). Off by default and off again on disconnect:
 * reading takes each message off the radio, so the user's own MeshCore app no longer gets it.
 */
@Composable
internal fun McInboxSwitch(e: SurveyEngine) {
    val on by e.radio.mcSyncFlow.collectAsState()
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Switch(on, { e.radio.mcSetSyncMessages(it) })
        Column {
            Text("Read direct messages and replies from this radio", fontSize = 14.sp)
            Text("Messages are taken off the radio and kept here only until MeshSurvey closes, so your MeshCore app won't get them. " +
                "Goes off when the radio disconnects.", fontSize = 12.sp, color = Pal.muted)
        }
    }
}

/**
 * One radio's chat: the conversation list, or the open conversation (phones), or both side by side (wide windows).
 * [onOpen] tells the radio which channel is on screen, so its unread count clears.
 */
@Composable
private fun ChatPane(model: UiModel, st: ChatState, names: (Long) -> String, peers: List<Long>, subtitle: String, max: (ChatInbox.Entry) -> Int,
                     notice: String?, onOpen: (ChatInbox.Entry?) -> Unit, menu: @Composable () -> Unit, banner: @Composable () -> Unit,
                     send: (ChatInbox.Entry, String) -> String?) {
    val open = ChatInbox.find(st, model.chatRoom)
    LaunchedEffect(open?.key) { onOpen(open) }
    fun title(en: ChatInbox.Entry) = en.label ?: en.peer?.let(names) ?: "Direct"
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 720.dp
        // Astra frames 22–23 on a phone: the app shell draws the page title, so the list carries none
        if (!wide && Ax.on && LocalUiVariant.current == UiVariant.ANDROID) {
            AxChatPane(model, st, names, peers, subtitle, max, open, menu, banner, send)
            return@BoxWithConstraints
        }
        val list: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                ChatHeader("Chat", subtitle, onBack = null, menu)
                banner()
                Inbox(model, st, names, peers, selected = open?.key) { model.chatRoom = it }
            }
        }
        val convo: @Composable (Modifier, ChatInbox.Entry) -> Unit = { m, en ->
            Column(m) {
                ChatHeader(title(en), if (en.direct) "Direct message" else "Channel ${en.channel} · everyone on it",
                    onBack = if (wide) null else ({ model.chatRoom = null }), if (wide) ({}) else menu)
                banner()
                Messages(model, ChatInbox.messages(st, en), names, direct = en.direct, modifier = Modifier.weight(1f))
                notice?.let { Text(it, fontSize = 12.sp, color = Pal.warn, modifier = Modifier.padding(horizontal = 12.dp)) }
                Composer(max(en), if (en.direct) "Message ${title(en)}" else "Message ${title(en)}") { t -> send(en, t) }
            }
        }
        when {
            wide -> Row(Modifier.fillMaxSize()) {
                list(Modifier.width(320.dp).fillMaxHeight())
                Box(Modifier.width(1.dp).fillMaxHeight().background(Pal.divider))
                if (open != null) convo(Modifier.weight(1f).fillMaxHeight(), open)
                else Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { Text("Pick a conversation", color = Pal.muted) }
            }
            open != null -> convo(Modifier.fillMaxSize(), open)
            else -> list(Modifier.fillMaxSize())
        }
    }
}

/** A slim header: back arrow (phones, in a conversation), title and subtitle, and the radio menu on the right. */
@Composable
private fun ChatHeader(title: String, subtitle: String?, onBack: (() -> Unit)?, menu: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = if (onBack == null) Dimens.gutter else 2.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (onBack != null) TextButton(onClick = onBack, modifier = Modifier.heightIn(min = Dimens.touch)) {
            Text("‹", fontSize = 26.sp, color = StageInk.rx)
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, fontSize = 12.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        menu()
    }
    HorizontalDivider(color = Pal.divider)
}

/** Which radio you talk on: a small "A ▾" button with the radio's name in its menu, and "All radios" when there are two or more. */
@Composable
private fun RadioMenu(names: List<String>, unread: List<Int>, selected: Int, onPick: (Int) -> Unit) {
    if (names.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        val label = if (selected == -1) "All" else "${'A' + selected}"
        val others = unread.filterIndexed { i, _ -> i != selected }.sum()
        Row(Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(18.dp)).border(1.dp, Pal.divider, RoundedCornerShape(18.dp))
            .clickable(enabled = names.size > 1) { open = true }.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Radio $label", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (names.size > 1) Text("▾", fontSize = 12.sp, color = Pal.muted)
            if (others > 0) Box(Modifier.background(StageInk.tx, CircleShape).padding(horizontal = 6.dp)) {
                Text("$others", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.Black)
            }
        }
        DropdownMenu(open, { open = false }) {
            if (names.size > 1) DropdownMenuItem(text = { Text("All radios · one timeline") }, onClick = { onPick(-1); open = false })
            names.forEachIndexed { i, n ->
                DropdownMenuItem(text = { Text("${'A' + i} · $n" + if (unread[i] > 0) "  (${unread[i]} new)" else "") }, onClick = { onPick(i); open = false })
            }
        }
    }
}

/** The conversation list: channels, then direct messages, then "New direct message". */
@Composable
private fun Inbox(model: UiModel, st: ChatState, names: (Long) -> String, peers: List<Long>, selected: String?, onOpen: (String) -> Unit) {
    val entries = ChatInbox.entries(st)
    LazyColumn(Modifier.fillMaxSize()) {
        if (st.channels.isEmpty()) item {
            Text(if (st.protocol == MeshProtocol.MESHCORE) "Reading this radio's channels…" else "This radio has no channels set up.",
                color = Pal.muted, modifier = Modifier.padding(Dimens.gutter))
        }
        items(entries, key = { it.key }) { en ->
            val title = en.label ?: en.peer?.let(names) ?: "Direct"
            InboxRow(if (en.direct) initials(title) else "#${en.channel}", title,
                en.last?.let { (if (it.mine) "You: " else if (!en.direct) (it.fromName ?: it.fromNode?.let(names) ?: "?") + ": " else "") + it.text }
                    ?: if (en.direct) "" else "No messages yet",
                en.last?.let { model.platform.formatTime(it.ms) }, en.unread, en.direct, en.key == selected) { onOpen(en.key) }
        }
        if (peers.isNotEmpty()) item {
            var pickPeer by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick = { pickPeer = true }, modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = Dimens.touch)) {
                    Text("+ New direct message", color = StageInk.rx)
                }
                DropdownMenu(pickPeer, { pickPeer = false }) {
                    peers.take(80).forEach { p -> DropdownMenuItem(text = { Text(names(p)) }, onClick = { pickPeer = false; onOpen(ChatInbox.directKey(p)) }) }
                }
            }
        }
    }
}

private fun initials(name: String): String =
    name.split(' ', '-', '_').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }

@Composable
private fun InboxRow(badge: String, title: String, preview: String, time: String?, unread: Int, direct: Boolean, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(if (selected) StageInk.rx.copy(alpha = 0.10f) else Color.Transparent).clickable(onClick = onClick)
        .heightIn(min = 64.dp).padding(horizontal = Dimens.gutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(42.dp).background((if (direct) StageInk.tx else StageInk.rx).copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
            Text(badge, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (direct) StageInk.tx else StageInk.rx, maxLines = 1)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 16.sp, fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                time?.let { Text(it, fontSize = 12.sp, color = Pal.muted) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(preview, fontSize = 14.sp, color = Pal.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (unread > 0) Box(Modifier.background(StageInk.tx, CircleShape).padding(horizontal = 7.dp, vertical = 1.dp)) {
                    Text("$unread", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                }
            }
        }
    }
    HorizontalDivider(color = Pal.divider.copy(alpha = 0.5f), modifier = Modifier.padding(start = 70.dp))
}

@Composable
private fun Messages(model: UiModel, list: List<ChatMessage>, names: (Long) -> String, direct: Boolean, modifier: Modifier) {
    val state = rememberLazyListState()
    LaunchedEffect(list.size) { if (list.isNotEmpty()) state.animateScrollToItem(list.size - 1) }
    Box(modifier.fillMaxWidth()) {
        if (list.isEmpty()) Text("No messages here yet. New ones appear as your radio hears them.",
            color = Pal.muted, fontSize = 13.sp, modifier = Modifier.align(Alignment.Center).padding(24.dp))
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.id }) { Bubble(model, it, names, showSender = !direct) }
        }
    }
}

/** A message bubble: yours on the right in the send colour, others on the left with the sender's name (in channels). */
@Composable
private fun Bubble(model: UiModel, m: ChatMessage, names: (Long) -> String, showSender: Boolean) {
    val accent = if (m.mine) StageInk.tx else StageInk.rx
    val shape = if (m.mine) RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp) else RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.mine) Arrangement.End else Arrangement.Start) {
        Column(Modifier.widthIn(max = 320.dp).background(if (m.mine) accent.copy(alpha = 0.22f) else Pal.overlay.copy(alpha = 0.55f), shape)
            .padding(horizontal = 12.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!m.mine && showSender) Text(m.fromName ?: m.fromNode?.let(names) ?: "Unknown", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(m.text, fontSize = 15.sp)
            val metaColor = when (m.status) { ChatStatus.FAILED -> Pal.bad; ChatStatus.DELIVERED, ChatStatus.HEARD -> Pal.ok; else -> Pal.muted }
            Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(meta(model, m), fontSize = 10.sp, color = metaColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (m.mine && m.status != null) DeliveryMark(m.status!!)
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

/** The message box: a rounded field and a round send button; the byte count shows once the message is getting long. */
@Composable
private fun Composer(max: Int, placeholder: String, leading: (@Composable () -> Unit)? = null, send: (String) -> String?) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val bytes = text.trim().encodeToByteArray().size
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
        if (bytes > max * 7 / 10) Text("$bytes / $max bytes", fontSize = 11.sp, color = if (bytes > max) Pal.bad else Pal.muted,
            modifier = Modifier.align(Alignment.End).padding(end = 60.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            leading?.invoke()
            TextField(text, { text = it; error = null }, modifier = Modifier.weight(1f), placeholder = { Text(placeholder, maxLines = 1) },
                maxLines = 4, shape = RoundedCornerShape(22.dp),
                colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent))
            val canSend = bytes in 1..max
            Box(Modifier.size(Dimens.touch).clip(CircleShape).background(if (canSend) StageInk.tx else Pal.divider)
                .clickable(enabled = canSend, onClickLabel = "Send") { error = send(text); if (error == null) text = "" },
                contentAlignment = Alignment.Center) {
                val c = if (canSend) Color.Black else Pal.muted
                androidx.compose.foundation.Canvas(Modifier.size(20.dp)) {   // an up arrow
                    val w = 2.4.dp.toPx(); val cx = size.width / 2
                    drawLine(c, androidx.compose.ui.geometry.Offset(cx, size.height * 0.88f), androidx.compose.ui.geometry.Offset(cx, size.height * 0.14f), w,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(c, androidx.compose.ui.geometry.Offset(cx, size.height * 0.12f), androidx.compose.ui.geometry.Offset(size.width * 0.2f, size.height * 0.45f), w,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(c, androidx.compose.ui.geometry.Offset(cx, size.height * 0.12f), androidx.compose.ui.geometry.Offset(size.width * 0.8f, size.height * 0.45f), w,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
        error?.let { Text(it, color = Pal.bad, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp, top = 2.dp)) }
    }
}

/** The demo conversation: everything works on screen, nothing reaches a radio. */
@Composable
private fun DemoChat(model: UiModel) {
    var extra by remember { mutableStateOf(listOf<ChatMessage>()) }
    var extraB by remember { mutableStateOf(listOf<ChatMessage>()) }
    val now = remember { model.engine.clock.wallMs() }
    val st = remember(extra) { ChatDemo.state(now, extra) }
    val stB = remember(extraB) { ChatDemo.stateB(now).let { b -> ChatState(b.protocol, b.channels, (b.messages + extraB).sortedBy { it.ms }, b.unread) } }
    var pick by remember { mutableStateOf(0) }
    val banner: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().background(StageInk.tx.copy(alpha = 0.12f)).padding(start = Dimens.gutter),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Demo · made-up conversation, nothing is sent", fontSize = 12.sp, color = StageInk.tx, modifier = Modifier.weight(1f))
            TextButton(onClick = { model.chatDemo = false; model.chatRoom = null }) { Text("Leave", fontSize = 13.sp) }
        }
    }
    val menu: @Composable () -> Unit = { RadioMenu(listOf("Demo radio (Meshtastic)", "Hill radio (MeshCore)"), listOf(0, 0), pick) { pick = it; model.chatRoom = null } }
    fun msg(id: Long, ch: Int, peer: Long?, t: String) = ChatMessage(id, model.engine.clock.wallMs(), ch, peer, null, null, t.trim(), true,
        ChatStatus.SENT, null, null, null, null, "demo, not sent")
    when (pick) {
        -1 -> AllRadiosChat(model, listOf(st, stB), listOf({ ch, t -> extra = extra + msg(10_000L + extra.size + extraB.size, ch, null, t); null },
            { ch, t -> extraB = extraB + msg(20_000L + extra.size + extraB.size, ch, null, t); null }), menu, banner)
        1 -> {
            val namesB = { n: Long -> stB.messages.firstOrNull { it.fromNode == n }?.fromName ?: MeshEnums.nodeId(n) }
            ChatPane(model, stB, namesB, emptyList(), "MeshCore · demo radio B", { ChatController.MESHCORE_MAX_BYTES }, null, {}, menu, banner) { en, t ->
                extraB = extraB + msg(20_000L + extraB.size, en.channel, null, t); null
            }
        }
        else -> {
            val names = { n: Long -> st.messages.firstOrNull { it.fromNode == n }?.fromName ?: MeshEnums.nodeId(n) }
            ChatPane(model, st, names, st.messages.mapNotNull { it.peer }.distinct(), "Meshtastic · demo radio A", { ChatController.MESHTASTIC_MAX_BYTES },
                null, {}, menu, banner) { en, t -> extra = extra + msg(10_000L + extra.size, en.channel, en.peer, t); null }
        }
    }
}

/**
 * Every connected radio's messages in one timeline, one conversation per channel name. A message two radios heard shows
 * once, with each radio's signal (the best marked), and you pick which radio sends your reply.
 */
@Composable
private fun AllRadiosChat(model: UiModel, states: List<ChatState>, senders: List<(Int, String) -> String?>, menu: @Composable () -> Unit,
                          banner: @Composable () -> Unit) {
    val merged = remember(states) { meshsurvey.core.chat.ChatMerge.merge(states) }
    val labels = remember(states) { states.flatMap { st -> st.channels.map { it.label } }.distinct() }
    val open = model.chatRoom?.removePrefix("all:")?.takeIf { model.chatRoom?.startsWith("all:") == true && it in labels }
    var from by remember { mutableStateOf(0) }
    if (open == null) Column(Modifier.fillMaxSize()) {
        ChatHeader("Chat", "All radios · ${states.size} connected", onBack = null, menu)
        banner()
        LazyColumn(Modifier.fillMaxSize()) {
            items(labels) { l ->
                val last = merged.lastOrNull { it.channelLabel == l }?.first
                InboxRow("#", l, last?.let { (if (it.mine) "You: " else (it.fromName ?: "?") + ": ") + it.text } ?: "No messages yet",
                    last?.let { model.platform.formatTime(it.ms) }, 0, direct = false, selected = false) { model.chatRoom = "all:$l" }
            }
        }
    } else Column(Modifier.fillMaxSize()) {
        ChatHeader(open, "All radios · one timeline", onBack = { model.chatRoom = null }, menu)
        banner()
        val list = merged.filter { it.channelLabel == open }
        val state = rememberLazyListState()
        LaunchedEffect(list.size) { if (list.isNotEmpty()) state.animateScrollToItem(list.size - 1) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (list.isEmpty()) Text("No messages on this channel yet on any radio.", color = Pal.muted, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.Center).padding(24.dp))
            LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(list.size) { i ->
                    val g = list[i]
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Bubble(model, g.first, { n -> MeshEnums.nodeId(n) }, showSender = true)
                        HeardBy(g, mine = g.first.mine)
                    }
                }
            }
        }
        // reply: from a radio that has this channel
        val able = states.indices.filter { r -> states[r].channels.any { it.label == open } }
        if (from !in able) able.firstOrNull()?.let { from = it }
        val st = states.getOrNull(from)
        val ch = st?.channels?.firstOrNull { it.label == open }?.index ?: 0
        Composer(if (st?.protocol == MeshProtocol.MESHCORE) ChatController.MESHCORE_MAX_BYTES else ChatController.MESHTASTIC_MAX_BYTES, "Message $open",
            leading = {
                var pickFrom by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { pickFrom = true }, enabled = able.size > 1, modifier = Modifier.heightIn(min = Dimens.touch)) {
                        Text("${'A' + from}" + if (able.size > 1) " ▾" else "", fontWeight = FontWeight.Bold)
                    }
                    DropdownMenu(pickFrom, { pickFrom = false }) {
                        able.forEach { r -> DropdownMenuItem(text = { Text("Send from radio ${'A' + r}") }, onClick = { from = r; pickFrom = false }) }
                    }
                }
            }) { t -> senders.getOrNull(from)?.invoke(ch, t) ?: "That radio is no longer connected." }
    }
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
