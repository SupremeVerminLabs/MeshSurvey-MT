@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package meshsurvey.ui.network

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role as A11yRole
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import meshsurvey.core.topology.TraceReplay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** The Repeater web palette from the design reference. Used only on this screen; the app's other themes are untouched. */
object NetPal {
    val base = Color(0xFF08101B)
    val panel = Color(0xFF121E2B)
    val header = Color(0xFF101A25)
    val line = Color(0xFF2B3A49)
    val fg = Color(0xFFF2EEDC)
    val dim = Color(0xFFA6B5BF)
    val hi = Color(0xFFC3E97E)
    val modes = Color(0xFF080F18)
    val square = Color(0xFF1A2A39)
    val floating = Color(0xE8172535)
    val floatingInk = Color(0xFFE1EBEC)
    val footer = Color(0xFF0D1723)
    val keyInk = Color(0xFFC7D0D9)
    val label = Color(0xFFBBC7D1)
    val desc = Color(0xFFB7C4CE)
    val lamp = Color(0xFFE9C588)
    val select = Color(0xFF0B1520)
    val selectLine = Color(0xFF304152)
    val selectInk = Color(0xFFEDECE0)
    val notice = Color(0xFF243340)
    val findBg = Color(0xEE101D2B)
    val findLine = Color(0xFF36485C)
    val results = Color(0xFF142131)
    val resultOn = Color(0xFF243649)
    val mobile = Color(0xFF15212F)
    val sheetBar = Color(0xFF14202F)
    val sheetLine = Color(0xFF344554)
    val sub = Color(0xFFB8C5D0)
    val btnInk = Color(0xFF10170A)
    val onInk = Color(0xFF15200F)
}

/** Clipped top-left and bottom-right corners, as on the reference's buttons and strips. */
val NetCut = CutCornerShape(topStart = 7.dp, topEnd = 0.dp, bottomEnd = 7.dp, bottomStart = 0.dp)
internal val NetHeading: FontFamily get() = meshsurvey.ui.FieldFonts.heading ?: FontFamily.SansSerif
internal val NetMono: FontFamily = FontFamily.Monospace
internal val NetSans: FontFamily = FontFamily.SansSerif

private fun rgb(v: Int) = Color(0xff000000.toInt() or v)

/**
 * What the screen draws: the made-up demo, or one receiver's live web. [all] is every node search can find (the canvas holds at
 * most 150; [omitted] counts the rest). [relief] renders the Terrain ground off the UI thread, or is null when no terrain is
 * cached for these radios, in which case Terrain draws its labelled flat grid.
 */
data class NetData(
    val network: Network,
    val anchor: String?,
    val all: List<Findable>,
    val demo: Boolean,
    val receiverName: String,
    val omitted: Int = 0,
    val batteryKnown: Boolean = true,
    val relief: ((w: Int, h: Int, phone: Boolean) -> IntArray?)? = null,
    val reliefKey: Any? = null,
    val displayId: (String) -> String = { it },
    val note: String? = null,
    /** Live Meshtastic data: Galaxy fills from hop counts and offers Show only observed paths. */
    val canFill: Boolean = false,
    /** Packet replay: traceroutes in the window that came back, newest first. */
    val replays: List<meshsurvey.core.topology.TraceReplay.Replay> = emptyList(),
    /** When this data was read, for "came back 4 min ago" in Packet journey. */
    val nowMs: Long = 0,
) {
    companion object {
        fun demo() = NetworkDemo.network.let { net ->
            NetData(net, NetworkDemo.PINE_RIDGE,
                net.nodes.map { Findable(it.id, it.name, NetText.demoId(it.id), true, it.map != null) },
                demo = true, receiverName = "", relief = { w, h, phone -> ReliefRaster.render(w, h, phone, DemoRelief::river, DemoRelief::elev) },
                reliefKey = "demo", displayId = NetText::demoId)
        }
    }
}

/** Reserved label space for floating controls, in dp of the graph viewport (the reference's own boxes). */
fun netReserved(w: Float, h: Float, phone: Boolean) = listOf(
    Rect(0f, 0f, 215f, 56f), Rect(w - (if (phone) 152f else 230f), 0f, w, 60f),
    Rect(w - 63f, h - 161f, w, h), Rect(0f, h - 59f, 148f, h))

/**
 * The Repeater web screen: header with view modes and PNG save, the graph with its floating controls, the legend, and the
 * details pane (a fixed right column on wide screens, a selection strip and bottom sheet on phones). State lives in [ui] and is
 * changed only through [NetUi]'s functions, which the tests exercise. [clock] freezes the render time (screen captures);
 * otherwise the animation loop advances it while flow is on.
 */
@Composable
fun NetworkView(
    data: NetData,
    ui: NetUi,
    onUi: (NetUi) -> Unit,
    phone: Boolean,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false,
    clock: Float? = null,
    /** Hands the finished PNG to the platform's save dialog; done gets the saved path, or null when cancelled or failed. */
    savePng: ((bytes: ByteArray, name: String, done: (String?) -> Unit) -> Unit)? = null,
    savedAt: () -> String = { "" },
    /** Hands a finished GIF clip to the platform's save dialog, like [savePng]. No clip button without it. */
    saveClip: ((bytes: ByteArray, name: String, done: (String?) -> Unit) -> Unit)? = null,
) {
    val net = data.network
    val state by rememberUpdatedState(ui)
    val set by rememberUpdatedState(onUi)
    val visible = remember(net, ui.settings) { net.visible(ui.settings) }
    var elapsed by remember { mutableFloatStateOf(0f) }
    var spin by remember { mutableFloatStateOf(0f) }
    val seconds = clock ?: elapsed
    // Animation: one frame loop while orbiting or flowing; stops when both are off, the clock is frozen or motion is reduced.
    val alive = ui.settings.living && ui.galaxy && !reducedMotion
    LaunchedEffect(ui.orbit, ui.flow, ui.settings.view, clock, reducedMotion, alive) {
        if (clock != null || (!ui.orbit && !ui.flow && !alive)) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (isActive) {
            val next = withFrameNanos { it }
            val dt = ((next - last) / 1_000_000_000f).coerceIn(0f, .06f)
            last = next
            val s = state
            if (s.flow || (s.settings.living && s.galaxy && !reducedMotion)) elapsed += dt
            if (s.orbit && s.galaxy) spin += dt
        }
    }
    // The orbit's turn is applied after recomposition, to the newest state: a frame runs before recomposition, so writing
    // the remembered state from the loop would undo a click (view, selection, sheet) made since the last frame.
    if (spin > 0f) SideEffect {
        val d = spin; spin = 0f
        if (ui.orbit && ui.galaxy) set(ui.copy(camera = ui.camera.copy(yaw = ui.camera.yaw + .21f * d)))
    }
    // The short notice under the header, gone after 2.9 s.
    LaunchedEffect(ui.noticeSerial) { if (ui.notice != null) { delay(2900); set(state.copy(notice = null)) } }

    val view = remember { ViewHolder() }
    var saving by remember { mutableStateOf(false) }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val onSave: (() -> Unit)? = savePng?.let { save -> {
        saving = true
        val s = state
        // Same painter, settings, camera and render time as on screen; checked by decoding before it's offered for saving.
        val png = runCatching {
            meshsurvey.ui.encodePng(NetworkExport.render(data, s, view.w.roundToInt(), view.h.roundToInt(), phone, measurer, savedAt(),
                seconds, view.relief.takeIf { s.settings.view == View.TERRAIN }))
        }.getOrNull()?.takeIf { meshsurvey.ui.decodeImage(it) != null }
        if (png == null) { saving = false; set(s.say("Couldn't make the picture. Nothing was saved.")) }
        else save(png, NetworkExport.fileName(s.settings.view)) { path ->
            saving = false
            set(state.say(if (path != null) "Saved ${NetworkExport.fileName(s.settings.view)}" else "Not saved."))
        }
    } }
    // Moving clips: the panel's choices, a Free recording in progress, and a clip being made.
    var clipOpen by remember { mutableStateOf(false) }
    var clipSetup by remember { mutableStateOf(ClipSetup()) }
    var recorder by remember { mutableStateOf<ClipRecorder?>(null) }
    var recordSeconds by remember { mutableIntStateOf(0) }
    var clipSize by remember { mutableStateOf(IntSize.Zero) }
    var making by remember { mutableStateOf<Float?>(null) }
    var makeJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val dataNow by rememberUpdatedState(data)
    val secondsNow by rememberUpdatedState(seconds)
    fun snapshot() = ClipFrame(dataNow, state.copy(hover = null, sheet = null, notice = null), secondsNow)
    fun makeClip(frames: List<ClipFrame>, fps: Int, w: Int, h: Int) {
        val save = saveClip ?: return
        val format = clipSetup.format
        val name = NetworkClip.fileName(frames.first().ui.settings.view, format)
        making = 0f
        makeJob = scope.launch {
            val clip = try {
                NetworkClip.make(frames, fps, w, h, phone, measurer, savedAt(), view.relief, progress = { making = it }, format = format)
            } catch (e: CancellationException) {
                making = null; set(state.say("Clip cancelled. Nothing was saved.")); throw e
            } catch (_: Throwable) { null }
            making = null
            if (clip == null) set(state.say("Couldn't make the clip. Nothing was saved."))
            else save(clip, name) { path -> set(state.say(if (path != null) "Saved $name" else "Not saved.")) }
        }
    }
    fun stopRecording() {
        val r = recorder ?: return
        recorder = null
        if (r.frames.isNotEmpty()) makeClip(r.frames, r.fps, clipSize.width, clipSize.height)
    }
    val onClipStart: () -> Unit = {
        clipOpen = false
        val w = view.w.roundToInt(); val h = view.h.roundToInt()
        if (w > 0 && h > 0) {
            if (clipSetup.length == ClipLength.FREE) { clipSize = IntSize(w, h); recordSeconds = 0; recorder = ClipRecorder() }
            else makeClip(NetworkClip.plan(data, state, seconds, clipSetup.length, clipSetup.motion), NetworkClip.fps(clipSetup.length), w, h)
        }
    }
    // Free recording samples the screen's state at a steady rate, whatever the screen's own frame rate is.
    LaunchedEffect(recorder) {
        val r = recorder ?: return@LaunchedEffect
        var last = withFrameNanos { it }
        r.tick(0f, ::snapshot)
        while (isActive && recorder === r) {
            val next = withFrameNanos { it }
            val full = r.tick((next - last) / 1_000_000_000f, ::snapshot)
            last = next
            recordSeconds = r.seconds
            if (full) { stopRecording(); break }
        }
    }
    val onClip: (() -> Unit)? = saveClip?.let { { if (recorder == null && making == null) clipOpen = !clipOpen } }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    BoxWithConstraints(modifier.fillMaxSize().background(NetPal.base)
        .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { clipOpen = false; set(state.escape()); true } else false }
        .focusRequester(focus).focusable()) {
        val compact = maxWidth <= 1080.dp
        val narrow = maxWidth <= 900.dp
        Column(Modifier.fillMaxSize()) {
            NetHeader(data, ui, set, phone, compact, narrow, onSave, saving, reducedMotion, onClip, clipOpen || recorder != null || making != null)
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Graph(data, ui, set, visible, phone, seconds, view, Modifier.weight(1f).fillMaxWidth())
                    Legend(visible, ui.settings, phone, compact, narrow)
                    if (phone) MobileBar(data, ui, set, visible)
                }
                if (!phone) Box(Modifier.width(if (compact) 276.dp else 306.dp).fillMaxHeight().background(NetPal.panel)
                    .drawBehind { drawLine(NetPal.line, Offset(0f, 0f), Offset(0f, size.height), 1.dp.toPx()) }) {
                    val scroll = rememberScrollState()
                    LaunchedEffect(ui.settings.selected, ui.settings.picked) { scroll.scrollTo(0) }
                    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 1.dp)) {
                        Details(data, ui, set, visible, phone = false, compact = compact)
                    }
                }
            }
        }
        if (phone && ui.sheet != null) Sheet(data, ui, set, visible, Modifier.padding(top = 111.dp))
        val top = if (phone) 111.dp else 70.dp
        if (clipOpen && recorder == null && making == null)
            ClipPanel(clipSetup, { clipSetup = it }, ui.settings.view, NetworkClip.moving(ui), phone, onClipStart, { clipOpen = false },
                Modifier.align(Alignment.TopEnd).padding(top = top + 8.dp, end = 10.dp, start = if (phone) 10.dp else 0.dp))
        if (recorder != null) {
            val t = "${recordSeconds / 60}:${(recordSeconds % 60).toString().padStart(2, '0')}"
            ClipBar("REC  $t / 1:00", null, "Stop", ::stopRecording, Modifier.align(Alignment.TopCenter).padding(top = top + 10.dp))
        }
        making?.let { p ->
            ClipBar("Making clip  ${(p * 100).roundToInt()}%", p, "Cancel", { makeJob?.cancel() },
                Modifier.align(Alignment.TopCenter).padding(top = top + 10.dp))
        }
    }
}

// ------------------------------------------------------------------------------------------------------------------ header

@Composable
private fun NetHeader(data: NetData, ui: NetUi, set: (NetUi) -> Unit, phone: Boolean, compact: Boolean, narrow: Boolean,
                      onSave: (() -> Unit)?, saving: Boolean, reduced: Boolean, onClip: (() -> Unit)? = null, clipOn: Boolean = false) {
    val net = data.network
    val modes: @Composable (Modifier, Boolean) -> Unit = { m, fill ->
        Row(m.clip(NetCut).background(NetPal.modes).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            listOf(View.GALAXY to "Galaxy", View.WEB to "Web", View.TERRAIN to "Terrain").forEach { (v, name) ->
                val on = ui.settings.view == v
                Row((if (fill) Modifier.weight(1f) else Modifier).height(if (phone) 40.dp else 38.dp).clip(NetCut)
                    .background(if (on) NetPal.hi else Color.Transparent)
                    .clickable { if (!on) set(ui.view(v, net, data.anchor, reduced)) }.testTag("netMode$name")
                    .padding(horizontal = if (phone) 5.dp else if (compact) 10.dp else 17.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (phone) 7.dp else 9.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    val ink = if (on) NetPal.onInk else NetPal.dim
                    NetGlyph(v.icon, ink)
                    Text(name.uppercase(), color = ink, fontFamily = NetHeading, fontWeight = FontWeight.Bold,
                        fontSize = if (phone) 16.sp else 17.sp, letterSpacing = .65.sp, maxLines = 1)
                }
            }
        }
    }
    val lamp: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val c = if (data.demo) NetPal.lamp else NetPal.hi
            Box(Modifier.size(if (phone) 7.dp else 10.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(if (phone) 5.dp else 7.dp)) {
                    rotateDiamond(c)
                }
            }
            Text(if (data.demo) "SIMULATED" else "LIVE", color = c, fontFamily = NetMono, letterSpacing = 1.sp,
                fontSize = if (phone || compact) 10.sp else 11.sp, maxLines = 1)
        }
    }
    val save: @Composable () -> Unit = {
        Box(Modifier.size(40.dp).clip(NetCut).background(NetPal.square)
            .clickable(enabled = onSave != null && !saving) { onSave?.invoke() }.semantics { contentDescription = "Save picture" }, contentAlignment = Alignment.Center) {
            NetGlyph(NetIcon.SAVE, if (saving) NetPal.dim else NetPal.fg)
        }
        if (onClip != null) Box(Modifier.size(40.dp).clip(NetCut).background(if (clipOn) NetPal.hi else NetPal.square)
            .clickable(onClick = onClip).testTag("netClip").semantics { contentDescription = "Save moving clip" }, contentAlignment = Alignment.Center) {
            NetGlyph(NetIcon.CLIP, if (clipOn) NetPal.onInk else NetPal.fg)
        }
    }
    val title: @Composable (TextUnit, Modifier) -> Unit = { size, m ->
        Text("REPEATER WEB", color = NetPal.fg, fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = size,
            letterSpacing = .65.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = m)
    }
    if (phone) {
        Column(Modifier.fillMaxWidth().height(111.dp).background(NetPal.header).bottomLine().padding(horizontal = 14.dp)) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NetGlyph(NetIcon.LOGO, NetPal.hi, 26.dp)
                // The title gives way first, so the mode lamp and the save button keep their size with larger text.
                title(23.sp, Modifier.weight(1f))
                lamp()
                save()
            }
            modes(Modifier.fillMaxWidth().height(48.dp), true)
        }
    } else {
        Row(Modifier.fillMaxWidth().height(70.dp).background(NetPal.header).bottomLine()
            .padding(horizontal = if (compact) 14.dp else 22.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                NetGlyph(NetIcon.LOGO, NetPal.hi, 31.dp)
                if (!narrow) Text("MESHSURVEY", color = NetPal.fg, fontFamily = NetHeading, fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 20.sp else 24.sp, letterSpacing = .65.sp, maxLines = 1)
            }
            Box(if (narrow) Modifier else Modifier.drawBehind {
                drawLine(Color(0xFF3E4A56), Offset(0f, 0f), Offset(0f, size.height), 1.dp.toPx())
            }.padding(start = if (compact) 12.dp else 20.dp, top = 4.dp, bottom = 4.dp)) { title(if (compact) 20.sp else 23.sp, Modifier) }
            Spacer(Modifier.weight(1f))
            modes(Modifier, false)
            Spacer(Modifier.weight(1f))
            lamp()
            save()
        }
    }
}

private val View.icon get() = when (this) { View.WEB -> NetIcon.WEB; View.GALAXY -> NetIcon.GALAXY; View.TERRAIN -> NetIcon.TERRAIN }

private fun androidx.compose.ui.graphics.drawscope.DrawScope.rotateDiamond(c: Color) {
    val w = size.minDimension
    val p = androidx.compose.ui.graphics.Path().apply {
        moveTo(w / 2, 0f); lineTo(w, w / 2); lineTo(w / 2, w); lineTo(0f, w / 2); close()
    }
    drawPath(p, c)
}

private fun Modifier.bottomLine() = drawBehind {
    drawLine(NetPal.line, Offset(0f, size.height - .5f), Offset(size.width, size.height - .5f), 1.dp.toPx())
}
private fun Modifier.topLine(c: Color = NetPal.line) = drawBehind {
    drawLine(c, Offset(0f, .5f), Offset(size.width, .5f), 1.dp.toPx())
}

// ------------------------------------------------------------------------------------------------------------------- graph

@Composable
private fun Graph(data: NetData, ui: NetUi, set: (NetUi) -> Unit, visible: Visible, phone: Boolean, seconds: Float, view: ViewHolder,
                  modifier: Modifier) {
    val net = data.network
    val state by rememberUpdatedState(ui)
    BoxWithConstraints(modifier.clip(RoundedCornerShape(0.dp))) {
        val w = maxWidth.value
        val h = maxHeight.value
        val terrain = ui.settings.view == View.TERRAIN
        val relief = rememberRelief(data, terrain, w, h, phone)
        view.w = w; view.h = h; view.relief = relief
        NetworkCanvas(
            data = visible, settings = ui.settings, camera = ui.camera, phone = phone,
            seconds = seconds, showFlow = ui.flow, modifier = Modifier.fillMaxSize().testTag("netGraph"),
            lite = meshsurvey.ui.LocalQuality.current == meshsurvey.ui.instruments.Quality.LOW,
            hover = ui.hover, reserved = netReserved(w, h, phone),
            onPick = { id, edge -> set(state.tap(id, edge, net, phone = phone)) },
            onDrag = { x, y -> set(state.drag(x, y, shift = false)) },
            onShiftDrag = { x, y -> set(state.drag(x, y, shift = true)) },
            onHover = { id -> if (state.hover != id) set(state.copy(hover = id)) },
            onZoom = { f, x, y -> set(state.zoom(f, x, y, w, h)) },
            relief = relief?.let { img -> { drawImage(img, dstSize = IntSize(w.roundToInt(), h.roundToInt())) } },
        )
        // Counts and the visible window, top left.
        // Stops short of the search box, so with larger text the counts wrap instead of running under it.
        Column(Modifier.fillMaxWidth().padding(start = if (phone) 14.dp else 22.dp, top = if (phone) 16.dp else 18.dp,
            end = findReach(phone, w) + 10.dp)) {
            val shadow = Shadow(Color.Black, Offset(0f, 1f), 6f)
            Text(NetText.counts(visible), color = NetPal.fg, fontFamily = NetMono, fontWeight = FontWeight.Bold,
                fontSize = if (phone) 12.sp else 14.sp, style = TextStyle(shadow = shadow))
            Text(NetText.sub(visible, ui.settings, data.omitted), color = NetPal.sub, fontFamily = NetMono,
                fontSize = if (phone) 10.sp else 11.sp, letterSpacing = .5.sp, modifier = Modifier.padding(top = 4.dp),
                style = TextStyle(shadow = shadow))
            if (terrain && data.relief == null) Text("NO TERRAIN CACHED  ·  FLAT GRID", color = NetPal.lamp, fontFamily = NetMono,
                fontSize = if (phone) 10.sp else 11.sp, letterSpacing = .5.sp, modifier = Modifier.padding(top = 4.dp),
                style = TextStyle(shadow = shadow))
        }
        // Playback, and in live Galaxy the Show only observed paths tickbox, lower left. With it ticked, Add single hops sits above.
        Column(Modifier.align(Alignment.BottomStart).padding(start = if (phone) 12.dp else 20.dp, bottom = if (phone) 12.dp else 17.dp),
            verticalArrangement = Arrangement.spacedBy(if (phone) 6.dp else 8.dp)) {
            val guesses = ui.galaxy && data.canFill
            // Living Galaxy: off unless ticked, so the plain Galaxy stays as it was.
            if (ui.galaxy) Tick("Living", ui.settings.living, phone, "netLiving") { set(state.copy(settings = state.settings.copy(living = it))) }
            if (guesses && !ui.settings.fill)
                Tick("Add single hops", ui.settings.singles, phone, "netSingleHops") { set(state.singles(it)) }
            Row(horizontalArrangement = Arrangement.spacedBy(if (phone) 6.dp else 8.dp)) {
                Row(Modifier.height(40.dp).clip(NetCut).background(NetPal.floating).clickable { set(state.spin()) }.padding(horizontal = 13.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NetGlyph(if (ui.spinPlaying) NetIcon.PAUSE else NetIcon.PLAY, NetPal.floatingInk, 16.dp)
                    Text(ui.spinLabel, color = NetPal.floatingInk, fontFamily = NetMono, fontSize = if (phone) 11.sp else 12.sp)
                }
                // Galaxy opens filled from hop counts; ticking this hides the guesses so only measured links show.
                if (guesses) Tick("Show only observed paths", !ui.settings.fill, phone, "netObservedOnly") { set(state.fill(!it)) }
            }
        }
        // Zoom in, out and fit, lower right.
        Column(Modifier.align(Alignment.BottomEnd).padding(end = if (phone) 12.dp else 16.dp, bottom = if (phone) 12.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (phone) 4.dp else 5.dp)) {
            listOf(Triple(NetIcon.PLUS, "Zoom in") { set(state.zoomIn()) }, Triple(NetIcon.MINUS, "Zoom out") { set(state.zoomOut()) },
                Triple(NetIcon.AIM, "Fit") { set(state.fit()) })
                .forEach { (icon, label, act) ->
                    Box(Modifier.size(40.dp).clip(NetCut).background(NetPal.floating).clickable(onClick = act).semantics { contentDescription = label },
                        contentAlignment = Alignment.Center) { NetGlyph(icon, NetPal.floatingInk) }
                }
        }
        Find(data, ui, set, phone, w, h, Modifier.align(Alignment.TopEnd))
        ui.notice?.let { text ->
            Text(text, color = NetPal.fg, fontFamily = NetSans, fontSize = 14.sp,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 72.dp).background(NetPal.notice)
                    .padding(horizontal = 16.dp, vertical = 10.dp))
        }
    }
}

/** A tickbox pill floating on the graph. */
@Composable
private fun Tick(label: String, on: Boolean, phone: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.height(40.dp).clip(NetCut).background(NetPal.floating)
        .toggleable(value = on, role = A11yRole.Checkbox, onValueChange = onChange).testTag(tag)
        .semantics { contentDescription = label }.padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.size(16.dp).border(BorderStroke(1.5.dp, NetPal.floatingInk), RoundedCornerShape(2.dp))
            .background(if (on) NetPal.hi else Color.Transparent, RoundedCornerShape(2.dp))) {
            if (on) {
                val w = size.width; val stroke = 2.dp.toPx()
                drawLine(NetPal.onInk, Offset(w * .22f, w * .52f), Offset(w * .42f, w * .72f), stroke, StrokeCap.Round)
                drawLine(NetPal.onInk, Offset(w * .42f, w * .72f), Offset(w * .78f, w * .3f), stroke, StrokeCap.Round)
            }
        }
        Text(label, color = NetPal.floatingInk, fontFamily = NetMono, fontSize = if (phone) 11.sp else 12.sp, maxLines = 1)
    }
}

/** The graph viewport's size and Terrain ground as last drawn, for the PNG save. */
private class ViewHolder { var w = 0f; var h = 0f; var relief: ImageBitmap? = null }

/** The Terrain ground, rendered once per size and data off the UI thread; null while it renders or when none is cached. */
@Composable
private fun rememberRelief(data: NetData, terrain: Boolean, w: Float, h: Float, phone: Boolean): ImageBitmap? {
    val render = data.relief ?: return null
    var image by remember(data.reliefKey) { mutableStateOf<Pair<Any, ImageBitmap>?>(null) }
    val key = listOf(data.reliefKey, w.roundToInt(), h.roundToInt(), phone)
    if (terrain) LaunchedEffect(key) {
        if (image?.first == key) return@LaunchedEffect
        val pw = (w * 1.3f).roundToInt().coerceAtLeast(1); val ph = (h * 1.3f).roundToInt().coerceAtLeast(1)
        val pixels = withContext(Dispatchers.Default) { runCatching { render(pw, ph, phone) }.getOrNull() } ?: return@LaunchedEffect
        image = key to imageFromArgb(pw, ph, pixels)
    }
    return image?.second
}

/** Width of the search box, and of the space it takes from the right edge of the graph. */
private fun findWidth(phone: Boolean, w: Float) = if (phone) 135.dp else if (w <= 900 - 306) 152.dp else 202.dp
private fun findReach(phone: Boolean, w: Float) = findWidth(phone, w) + if (phone) 13.dp else 18.dp

@Composable
private fun Find(data: NetData, ui: NetUi, set: (NetUi) -> Unit, phone: Boolean, w: Float, h: Float, modifier: Modifier) {
    val net = data.network
    val width = findWidth(phone, w)
    val results = remember(ui.query, data.all) { NetText.search(ui.query, data.all) }
    val pick: (Findable) -> Unit = { f ->
        val next = ui.copy(settings = ui.settings.copy(focus = false))
        set(next.choose(f.id, net, center = true, width = w, height = h, phone = phone).copy(query = ""))
    }
    Column(modifier.padding(end = if (phone) 13.dp else 18.dp, top = if (phone) 11.dp else 16.dp).width(width)) {
        Row(Modifier.fillMaxWidth().height(if (phone) 38.dp else 39.dp).clip(NetCut).background(NetPal.findBg)
            .border(BorderStroke(1.dp, NetPal.findLine), NetCut).padding(horizontal = if (phone) 9.dp else 13.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (phone) 5.dp else 9.dp)) {
            NetGlyph(NetIcon.SEARCH, NetPal.dim)
            Box(Modifier.weight(1f)) {
                val style = TextStyle(color = Color(0xFFEEECDF), fontFamily = NetSans, fontSize = if (phone) 13.sp else 14.sp)
                if (ui.query.isEmpty()) Text("Find node", style = style.copy(color = Color(0xFF9CABBC)), maxLines = 1)
                BasicTextField(ui.query, { set(ui.copy(query = it)) }, singleLine = true, textStyle = style,
                    cursorBrush = SolidColor(NetPal.hi),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { results.firstOrNull()?.let(pick) }),
                    modifier = Modifier.fillMaxWidth().testTag("netFind").onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && e.key == Key.Enter) { results.firstOrNull()?.let(pick); true } else false
                    })
            }
        }
        if (ui.query.isNotBlank()) Column(Modifier.padding(top = 3.dp).fillMaxWidth().background(NetPal.results)) {
            if (results.isEmpty()) Text("No matching node", color = NetPal.fg, fontSize = 14.sp, fontFamily = NetSans,
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 12.dp))
            results.forEachIndexed { i, f ->
                val node = net.byId[f.id]
                val color = node?.let { n -> Swatches.node(n, net.visible(ui.settings).stats[n.id] ?: Stats(0, 0, 0, 0, null), ui.settings.hue) }
                Row(Modifier.fillMaxWidth().background(if (i == 0) NetPal.resultOn else Color.Transparent).clickable { pick(f) }.testTag("netResult$i")
                    .bottomLine().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Dot(color ?: Swatches.UNKNOWN)
                    Column(Modifier.weight(1f)) {
                        Text(f.name, color = NetPal.fg, fontSize = 14.sp, fontFamily = NetSans, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!f.drawn || !f.hasFix) Text(listOfNotNull("not drawn".takeIf { !f.drawn }, "no fix".takeIf { !f.hasFix }).joinToString(" · "),
                            color = NetPal.dim, fontFamily = NetMono, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun Dot(c: Int, size: Dp = 9.dp) = Box(Modifier.size(size).clip(CircleShape).background(rgb(c)))

// ------------------------------------------------------------------------------------------------------------------ legend

@Composable
private fun Legend(v: Visible, s: Settings, phone: Boolean, compact: Boolean, narrow: Boolean) {
    val nodes = NetText.nodeKey(s.hue).let { key ->
        if (s.hue == Hue.ROLE && v.nodes.none { it.role == Role.UNKNOWN }) key.dropLast(1) else key
    }
    val lines = NetText.linkKey(s.ink).let { key ->
        if (s.ink == Ink.EVIDENCE && v.links.any { !it.neighbor && !it.trace && !it.guessed }) key + ("Observed" to Swatches.sources[3]) else key
    }.let { key -> if (s.ink == Ink.EVIDENCE && v.links.any { it.guessed }) key + ("Guessed (hop count)" to Swatches.UNKNOWN) else key }
    val font = if (phone || narrow) 11.sp else if (compact) 12.sp else 13.sp
    val gap = if (phone) 12.dp else if (narrow) 10.dp else if (compact) 12.dp else 20.dp
    val key: @Composable (String, Int, Boolean) -> Unit = { text, c, stroke ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (phone) 5.dp else 7.dp)) {
            if (stroke) Box(Modifier.size(18.dp, 2.dp).background(rgb(c))) else Dot(c, if (phone) 8.dp else 9.dp)
            Text(text, color = NetPal.keyInk, fontSize = font, fontFamily = NetSans, maxLines = 1)
        }
    }
    Box(Modifier.fillMaxWidth().heightIn(min = 66.dp).background(NetPal.footer).topLine()
        .padding(horizontal = if (phone) 14.dp else 22.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
        if (phone) Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                nodes.forEach { (t, c) -> key(t, c, false) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                lines.forEach { (t, c) -> key(t, c, true) }
            }
        } else FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                nodes.forEach { (t, c) -> key(t, c, false) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp + 0.dp)) { lines.forEach { (t, c) -> key(t, c, true) } }
        }
    }
}

// ----------------------------------------------------------------------------------------------------------------- details

/** Display metrics, the selected node or link, and its recent links: the desktop's right column and the phone's sheet. */
@Composable
private fun Details(data: NetData, ui: NetUi, set: (NetUi) -> Unit, v: Visible, phone: Boolean, compact: Boolean,
                    onInspectAt: (Float) -> Unit = {}) {
    val pad = if (phone) PaddingValues(horizontal = 20.dp, vertical = 16.dp) else if (compact) PaddingValues(15.dp) else PaddingValues(horizontal = 20.dp, vertical = 18.dp)
    Section(pad) { Metrics(data, ui, set, phone) }
    Box(Modifier.onGloballyPositioned { onInspectAt(it.positionInParent().y) }) { Section(pad) { Inspect(data, ui, set, v, phone) } }
    if (ui.settings.picked == null) Section(pad) { RecentLinks(data, ui, set, v) }
    data.anchor?.let { home -> if (data.network.byId.containsKey(home)) Section(pad) { DependencySim(data, ui, set, home) } }
    if (data.replays.isNotEmpty()) Section(pad) { PacketReplay(data, ui, set) }
    if (data.network.links.isNotEmpty()) Section(pad) { Evolution(ui, set) }
    if (ui.settings.view == View.TERRAIN && v.missingFixes > 0) Section(pad) { Unplaced(data, ui) }
    val notes = listOfNotNull(data.note, if (data.omitted > 0) "${data.omitted} quieter radios are left off the picture to keep it readable. Search still finds them." else null)
    if (notes.isNotEmpty()) Section(pad) { H3("Left out"); notes.forEach { Desc("$it.") } }
}

@Composable
private fun Section(pad: PaddingValues, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().bottomLine().padding(pad), content = content)

@Composable
private fun H3(text: String) = Text(text.uppercase(), color = NetPal.fg, fontFamily = NetHeading, fontWeight = FontWeight.Bold,
    fontSize = 18.sp, letterSpacing = .65.sp, maxLines = 1)

@Composable
private fun Small(text: String, color: Color = NetPal.dim) =
    Text(text, color = color, fontFamily = NetMono, fontSize = 11.sp, letterSpacing = .5.sp, maxLines = 1)

@Composable
private fun Metrics(data: NetData, ui: NetUi, set: (NetUi) -> Unit, phone: Boolean) {
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        H3("Display metrics")
        Spacer(Modifier.weight(1f))
        Text("Reset", color = NetPal.hi, fontSize = 12.sp, fontFamily = NetSans,
            modifier = Modifier.clickable { set(ui.reset(data.anchor)) }.padding(vertical = 4.dp))
    }
    val s = ui.settings
    Choice("Node color", NetText.hues, s.hue, phone) { set(ui.color(it)) }
    Choice("Node size", NetText.areas, s.size, phone) { set(ui.size(it)) }
    Choice("Link color", NetText.inks, s.ink, phone) { set(ui.ink(it)) }
    Choice("Show links", NetText.filters, s.filter, phone) { set(ui.filter(it)) }
    Choice("Heard within", NetText.windows, s.seconds, phone) { set(ui.window(it)) }
    if (ui.galaxy && data.canFill && s.guessHops > 0) {
        Choice("Connect guesses by", NetText.rules, s.connect, phone) { set(ui.connect(it)) }
        if (s.connect == GuessBy.RANDOM)
            Text("Shuffle", color = NetPal.hi, fontSize = 12.sp, fontFamily = NetSans,
                modifier = Modifier.clickable { set(ui.shuffle()) }.testTag("netShuffle").padding(vertical = 4.dp))
    }
}

@Composable
private fun <T> Choice(label: String, options: List<Pair<T, String>>, value: T, phone: Boolean, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = NetPal.label, fontSize = 13.sp, fontFamily = NetSans, modifier = Modifier.weight(1f))
        Box(if (phone) Modifier.fillMaxWidth(.56f / .9f).widthIn(max = 260.dp) else Modifier.width(150.dp)) {
            Row(Modifier.fillMaxWidth().height(if (phone) 40.dp else 34.dp).clip(RoundedCornerShape(3.dp)).background(NetPal.select)
                .border(1.dp, NetPal.selectLine, RoundedCornerShape(3.dp)).clickable { open = true }.semantics { contentDescription = label }.padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(options.firstOrNull { it.first == value }?.second ?: "", color = NetPal.selectInk, fontSize = 13.sp,
                    fontFamily = NetSans, maxLines = 1, modifier = Modifier.weight(1f))
                Canvas(Modifier.size(10.dp, 6.dp)) {
                    val p = androidx.compose.ui.graphics.Path().apply { moveTo(0f, 0f); lineTo(size.width / 2, size.height); lineTo(size.width, 0f) }
                    drawPath(p, NetPal.selectInk, style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx()))
                }
            }
            DropdownMenu(open, { open = false }, Modifier.background(NetPal.panel)) {
                options.forEach { (v, name) ->
                    DropdownMenuItem(text = {
                        Text(name, color = if (v == value) NetPal.hi else NetPal.selectInk, fontSize = 13.sp, fontFamily = NetSans)
                    }, onClick = { open = false; onPick(v) })
                }
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, unit: String = "", modifier: Modifier) {
    Column(modifier) {
        Small(label)
        Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.Bottom) {
            Text(value, color = NetPal.fg, fontFamily = NetMono, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            if (unit.isNotEmpty()) Text(" $unit", color = NetPal.dim, fontFamily = NetMono, fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 3.dp, start = 3.dp))
        }
    }
}

@Composable
private fun Desc(text: String) = Text(text, color = NetPal.desc, fontSize = 13.sp, lineHeight = 19.5.sp, fontFamily = NetSans,
    modifier = Modifier.padding(vertical = 13.dp))

/** Name, detail line and title colour for the selected node or link, shared by the inspector and the phone's strip. */
private class Subject(val name: String, val detail: String, val color: Int, val edge: Link?, val node: Radio?)

private fun subject(data: NetData, s: Settings, v: Visible): Subject? {
    val net = data.network
    val e = s.picked?.let { p -> net.links.firstOrNull { it.id == p } }
    if (e != null) return Subject("${net.byId[e.id.from]?.name ?: e.id.from} → ${net.byId[e.id.to]?.name ?: e.id.to}",
        "${NetText.evidence(e)} · ${NetText.age(e.seconds)} ago", Swatches.edge(e, s.ink), e, null)
    val n = s.selected?.let { net.byId[it] } ?: return null
    val st = v.stats[n.id] ?: Stats(0, 0, 0, 0, null)
    val role = NetText.roles[n.role.ordinal]
    return Subject(n.name, "$role · " + (st.age?.let { NetText.age(it) + " ago" } ?: "no visible links"), Swatches.node(n, st, s.hue), null, n)
}

@Composable
private fun Inspect(data: NetData, ui: NetUi, set: (NetUi) -> Unit, v: Visible, phone: Boolean) {
    val s = ui.settings
    val sub = subject(data, s, v)
    if (sub == null) {
        H3("Nothing selected")
        Desc("Choose a radio on the graph or find one by name.")
        return
    }
    val e = sub.edge
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Small(if (e != null) "LINK EVIDENCE" else "SELECTED NODE", NetPal.hi)
        Spacer(Modifier.weight(1f))
        val index = e?.let { data.network.links.indexOf(it) + 1 }
        Text(if (e != null) "#$index" else data.displayId(sub.node!!.id), color = NetPal.dim, fontFamily = NetMono, fontSize = 12.sp, maxLines = 1)
    }
    Title(sub, if (sub.name.length > 18) 20.sp else 25.sp)
    Text(sub.detail, color = NetPal.dim, fontFamily = NetMono, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
    val cells = if (e != null) listOf(
        Triple("SNR", NetText.snr(e.snr), "dB"), Triple("RSSI", e.rssi?.toString()?.replace("-", "−") ?: "—", "dBm"),
        Triple("PACKETS", e.packets?.toString() ?: "—", ""), Triple("AGE", NetText.age(e.seconds), ""))
    else {
        val n = sub.node!!
        val st = v.stats[n.id] ?: Stats(0, 0, 0, 0, null)
        listOf(Triple("PEERS", st.peers.toString(), ""), Triple("BATTERY", n.battery?.toString() ?: "—", if (n.battery != null) "%" else ""),
            Triple("INBOUND", st.incoming.toString(), ""), Triple("OUTBOUND", st.outgoing.toString(), ""))
    }
    Column(Modifier.padding(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        cells.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (l, value, unit) -> Stat(l, value, unit, Modifier.weight(1f)) }
            }
        }
    }
    if (e != null) Desc(NetText.linkDesc(e, data.network.byId[e.id.to]?.name ?: "the receiver", ui.settings.connect))
    else {
        val n = sub.node!!
        if (s.size == Area.PACKETS) Desc("${v.stats[n.id]?.packets ?: 0} measured packets heard by this node.")
        if (n.battery == null && !data.demo) Desc(if (data.batteryKnown) "This radio hasn't reported its battery in this window."
            else "Battery isn't part of what this radio heard, so it shows as —.")
    }
    val (icon, text) = when { e != null -> NetIcon.BACK to "Back to node"; s.focus -> NetIcon.WEB to "Show full mesh"; else -> NetIcon.AIM to "Isolate peers" }
    Row(Modifier.fillMaxWidth().height(43.dp).clip(NetCut).background(NetPal.hi).clickable { set(ui.isolate()) }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally)) {
        NetGlyph(icon, NetPal.btnInk)
        Text(text.uppercase(), color = NetPal.btnInk, fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = 17.sp, letterSpacing = .6.sp)
    }
    val node = sub.node
    val home = data.anchor
    if (e == null && node != null && home != null && node.id != home) RouteToYou(data, ui, set, node, home)
    if (e == null && node != null) BridgePreview(data, ui, set, node)
}

/**
 * Bridge View (Astra 08, concept 07): a reversible what-if that leaves the selected node out, keeps every other node where it
 * is, and colours the groups that are left. It changes nothing on any radio and declares nothing down.
 */
/**
 * Network evolution (Vermin's spec item 14): replay the time window so links appear in the order they were first heard and fade
 * once they go quiet. 30 seconds for the whole window; the slider takes it anywhere. Off: the graph as now.
 */
@Composable
private fun Evolution(ui: NetUi, set: (NetUi) -> Unit) {
    val s = ui.settings
    val latest by rememberUpdatedState(ui)
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(playing) {
        while (playing) {
            delay(50)
            val u = latest; val w = u.settings.seconds
            val next = ((u.settings.evolve ?: w) - (w * 50 / EVOLVE_PLAY_MS).coerceAtLeast(1)).coerceAtLeast(0)
            set(u.copy(settings = u.settings.copy(evolve = next)))
            if (next == 0L) playing = false
        }
    }
    H3("Network evolution")
    Desc("Replay this time window: links appear when first heard and fade once they go quiet. Reads what's recorded; nothing is sent.")
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.heightIn(min = 44.dp).clip(NetCut).border(1.dp, NetPal.hi, NetCut).background(if (playing) NetPal.hi.copy(alpha = .18f) else Color.Transparent)
            .clickable {
                if (!playing && (s.evolve == null || s.evolve == 0L)) set(ui.copy(settings = s.copy(evolve = s.seconds)))
                playing = !playing
            }.testTag("net.evolve.play").padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(if (playing) "PAUSE" else "PLAY", color = NetPal.hi, fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        if (s.evolve != null) Box(Modifier.heightIn(min = 44.dp).clip(NetCut).border(1.dp, NetPal.dim, NetCut)
            .clickable { playing = false; set(ui.copy(settings = s.copy(evolve = null))) }.testTag("net.evolve.off").padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text("AS NOW", color = NetPal.fg, fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
    }
    s.evolve?.let { c ->
        androidx.compose.material3.Slider((s.seconds - c).toFloat(), { playing = false; set(ui.copy(settings = s.copy(evolve = (s.seconds - it.toLong()).coerceIn(0, s.seconds)))) },
            valueRange = 0f..s.seconds.toFloat(), modifier = Modifier.fillMaxWidth().testTag("net.evolve.slider"),
            // the panel is the fixed Repeater web design: the slider keeps its colours in every app theme
            colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = NetPal.hi, activeTrackColor = NetPal.hi, inactiveTrackColor = NetPal.line))
        Text(if (c == 0L) "Now" else NetText.age(c) + " ago", color = NetPal.desc, fontFamily = NetMono, fontSize = 12.sp, modifier = Modifier.testTag("net.evolve.at"))
    }
}

/** A network evolution replay plays the whole time window in this long. */
const val EVOLVE_PLAY_MS = 30_000L

@Composable
private fun DependencySim(data: NetData, ui: NetUi, set: (NetUi) -> Unit, home: String) {
    val s = ui.settings
    val eligible = remember(data.network, s.seconds, s.filter) { data.network.links.filter { it.seconds <= s.seconds && it.matches(s.filter) } }
    val ends = remember(eligible) { eligible.flatMap { listOf(it.id.from, it.id.to) }.toSet() + home }
    // one search per node (O(N·(N+E))): off the main thread; null until the first answer, and the last answer stays while it updates
    val top by produceState<List<Pair<String, Int>>?>(null, eligible, ends, s.removed) {
        val removed = s.removed
        value = withContext(Dispatchers.Default) { critical(home, ends, eligible, removed) }
    }
    val lost = remember(eligible, s.out) { cutOff(home, ends, eligible, s.out) }
    val name = { id: String -> data.network.byId[id]?.name ?: data.displayId(id) }
    fun change(r: Set<String>) = set(ui.copy(settings = s.copy(removed = r, route = emptyList(), picked = null, focus = false)))
    H3("Dependency simulator")
    Desc("Take repeaters out of the shown graph to see who would lose their way to your radio. Only the links shown now count. Nothing is changed on any radio.")
    if (top?.isEmpty() == true && s.removed.isEmpty()) Text("No single node here cuts anyone off from your radio in these links.", color = NetPal.desc,
        fontFamily = NetMono, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp).testTag("net.deps.none"))
    top.orEmpty().forEachIndexed { i, (id, n) ->
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${name(id)} · $n depend${if (n == 1) "s" else ""} on it", color = NetPal.fg, fontFamily = NetMono, fontSize = 12.sp,
                modifier = Modifier.weight(1f), maxLines = 1)
            Box(Modifier.heightIn(min = 40.dp).clip(NetCut).border(1.dp, NetPal.hi, NetCut).clickable { change(s.removed + id) }
                .testTag("net.deps.out.$i").padding(horizontal = 12.dp, vertical = 9.dp)) {
                Text("TAKE OUT", color = NetPal.hi, fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
    if (s.removed.isNotEmpty()) {
        val groups = remember(eligible, s.out) { components(ends - s.out, eligible.filter { it.id.from !in s.out && it.id.to !in s.out }).size }
        Column(Modifier.padding(top = 10.dp).testTag("net.deps.result"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Small("WHAT-IF VIEW", NetPal.hi)
            Text("Without ${s.removed.joinToString { name(it) }}: ${lost.size} node${if (lost.size == 1) "" else "s"} no longer reach your radio, " +
                "$groups group${if (groups == 1) "" else "s"} left", color = NetPal.fg, fontFamily = NetMono, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            s.removed.forEach { id ->
                Row(Modifier.clip(NetCut).clickable { change(s.removed - id) }.testTag("net.deps.back.$id").padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("↺ Put back ${name(id)}", color = NetPal.hi, fontFamily = NetMono, fontSize = 12.sp)
                }
            }
            Row(Modifier.clip(NetCut).clickable { change(emptySet()) }.testTag("net.deps.restore").padding(vertical = 6.dp)) {
                Text("Restore all", color = NetPal.hi, fontFamily = NetMono, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun BridgePreview(data: NetData, ui: NetUi, set: (NetUi) -> Unit, node: Radio) {
    val s = ui.settings
    val on = s.hidden == node.id
    val eligible = data.network.links.filter { it.seconds <= s.seconds && it.matches(s.filter) }
    val ends = eligible.flatMap { listOf(it.id.from, it.id.to) }.toSet() + node.id
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).height(43.dp).clip(NetCut).border(1.dp, if (on) NetPal.hi else NetPal.dim, NetCut)
        .clickable { set(ui.copy(settings = s.copy(hidden = if (on) null else node.id, route = emptyList(), picked = null, focus = false))) }
        .testTag("net.bridge").padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Text((if (on) "Restore the graph" else "Preview without this node").uppercase(), color = if (on) NetPal.hi else NetPal.fg, fontFamily = NetHeading,
            fontWeight = FontWeight.Bold, fontSize = 16.sp, letterSpacing = .6.sp)
    }
    if (on) {
        val split = bridgeSplit(node.id, ends, eligible)
        Column(Modifier.padding(top = 10.dp).testTag("net.bridge.result"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Small("WHAT-IF VIEW", NetPal.hi)
            Text("${split.after} group${if (split.after == 1) "" else "s"} without ${node.name}" +
                if (split.after != split.before) " (${split.before} with it)" else ", the same as with it",
                color = NetPal.fg, fontFamily = NetMono, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            split.groups.take(6).forEachIndexed { i, g ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(Swatches.groups[i.mod(8)])
                    Text("  ${g.size} node${if (g.size == 1) "" else "s"}: " + g.take(3).joinToString { data.network.byId[it]?.name ?: data.displayId(it) } +
                        if (g.size > 3) "…" else "", color = NetPal.desc, fontSize = 12.sp, fontFamily = NetMono, maxLines = 1)
                }
            }
            Desc("Only the links shown now count, so paths nobody has heard may still join these groups. Nothing is changed on any radio.")
        }
    }
}

/**
 * "How does it reach me?": the likeliest route between your radio and the selected node over the links shown now, each hop with
 * what it rests on. Reads only what is already on the graph; nothing is sent.
 */
@Composable
private fun RouteToYou(data: NetData, ui: NetUi, set: (NetUi) -> Unit, node: Radio, home: String) {
    val s = ui.settings
    var asked by androidx.compose.runtime.remember(node.id) { androidx.compose.runtime.mutableStateOf(false) }
    val shown = s.route.isNotEmpty()
    val eligible = data.network.links.filter { it.seconds <= s.seconds && it.matches(s.filter) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).height(43.dp).clip(NetCut).border(1.dp, NetPal.hi, NetCut)
        .clickable {
            asked = !shown
            set(ui.copy(settings = s.copy(route = if (shown) emptyList() else routeBetween(home, node.id, eligible).map { it.id },
                picked = null, focus = false)))
        }.testTag("net.route").padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Text((if (shown) "Hide the route" else "How does it reach me?").uppercase(), color = NetPal.hi, fontFamily = NetHeading,
            fontWeight = FontWeight.Bold, fontSize = 16.sp, letterSpacing = .6.sp)
    }
    if (shown) {
        val byPair = data.network.links.associateBy { it.id }
        val hops = s.route.mapNotNull { byPair[it] }
        val name = { id: String -> if (id == home) "Your radio" else data.network.byId[id]?.name ?: data.displayId(id) }
        Column(Modifier.padding(top = 10.dp).testTag("net.route.hops"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Small("${hops.size} HOP${if (hops.size == 1) "" else "S"}, THE BEST-SUPPORTED ROUTE SHOWN", NetPal.hi)
            hops.forEach { l ->
                Text("${name(l.id.from)} → ${name(l.id.to)} · ${NetText.evidence(l)}" + (l.snr?.let { " · ${NetText.snr(it)} dB" } ?: ""),
                    color = NetPal.fg, fontFamily = NetMono, fontSize = 12.sp)
            }
            val weak = hops.count { it.guessed || it.reported }
            Desc(if (weak == 0) "Every hop was heard or traced by your radios." else
                "$weak of ${hops.size} hops rest on another radio's report or a guess, so the real route may differ.")
        }
    } else if (asked) Desc("No route joins ${node.name} to your radio with the links shown now. A longer time window or All evidence may find one.")
}

@Composable
private fun Title(sub: Subject, size: TextUnit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Dot(sub.color)
        Text(sub.name.uppercase(), color = NetPal.fg, fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = size,
            letterSpacing = .5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RecentLinks(data: NetData, ui: NetUi, set: (NetUi) -> Unit, v: Visible) {
    val sel = ui.settings.selected
    val net = data.network
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        H3("Recent links"); Spacer(Modifier.weight(1f)); Small("${v.incident.size} TOTAL")
    }
    v.incident.forEach { e ->
        val out = e.id.from == sel
        val other = net.byId[if (out) e.id.to else e.id.from]?.name ?: (if (out) e.id.to else e.id.from)
        Row(Modifier.fillMaxWidth().height(43.dp).clickable { set(ui.tap(null, e.id, net)) }.bottomLine(),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            NetGlyph(if (out) NetIcon.NEXT else NetIcon.BACK, rgb(Swatches.edge(e, ui.settings.ink)), 17.dp)
            Text(other, color = NetPal.fg, fontSize = 13.sp, fontFamily = NetSans, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            Text(when { e.snr != null -> NetText.snr(e.snr) + " dB"; e.trace && !e.neighbor -> "Trace"; else -> "—" },
                color = NetPal.dim, fontFamily = NetMono, fontSize = 12.sp)
            NetGlyph(NetIcon.CHEV, NetPal.fg, 14.dp)
        }
    }
    Desc("Arrows point toward the receiver. Line width follows packet count. Dim links are older than an hour. Moving lights illustrate activity.")
}

/** Terrain can't place radios that never shared a position: count them and name them here. */
@Composable
private fun Unplaced(data: NetData, ui: NetUi) {
    val net = data.network
    val s = ui.settings
    val names = remember(net, s.seconds, s.filter) {
        net.links.filter { it.seconds <= s.seconds && it.matches(s.filter) }.flatMap { listOf(it.id.from, it.id.to) }.toSet()
            .mapNotNull { net.byId[it] }.filter { it.map == null }.map { it.name }.sorted()
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        H3("No shared position"); Spacer(Modifier.weight(1f)); Small("${names.size} RADIOS")
    }
    Text(names.take(24).joinToString(", ") + if (names.size > 24) " and ${names.size - 24} more" else "",
        color = NetPal.fg, fontSize = 13.sp, lineHeight = 19.sp, fontFamily = NetSans)
    Desc("These radios haven't shared a position, so Terrain can't place them. They stay in Web and Galaxy.")
}

// ------------------------------------------------------------------------------------------------------------------ phone

@Composable
private fun MobileBar(data: NetData, ui: NetUi, set: (NetUi) -> Unit, v: Visible) {
    val sub = subject(data, ui.settings, v)
    Row(Modifier.fillMaxWidth().background(NetPal.mobile).topLine().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f).clickable { set(ui.copy(sheet = Sheet.DETAILS)) }.testTag("netMobileDetails"), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Column(Modifier.weight(1f)) {
                if (sub != null) {
                    Title(sub, 22.sp)
                    Text(sub.detail, color = NetPal.dim, fontFamily = NetMono, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(top = 5.dp))
                } else Text("Choose a radio", color = NetPal.dim, fontFamily = NetMono, fontSize = 12.sp)
            }
            if (sub?.node != null) Column(horizontalAlignment = Alignment.End) {
                Text((v.stats[sub.node.id]?.peers ?: 0).toString(), color = NetPal.hi, fontFamily = NetMono, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("peers", color = NetPal.fg, fontFamily = NetMono, fontSize = 12.sp)
            }
            NetGlyph(NetIcon.CHEV, NetPal.fg, 16.dp)
        }
        Box(Modifier.size(44.dp).clip(NetCut).background(NetPal.square).clickable { set(ui.copy(sheet = Sheet.SETTINGS)) }.semantics { contentDescription = "Display settings" },
            contentAlignment = Alignment.Center) { NetGlyph(NetIcon.RADIOS, NetPal.fg) }
    }
}

@Composable
private fun Sheet(data: NetData, ui: NetUi, set: (NetUi) -> Unit, v: Visible, modifier: Modifier) {
    meshsurvey.ui.PlatformBackHandler(enabled = true) { set(ui.copy(sheet = null)) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
        val scroll = rememberScrollState()
        var inspectAt by remember { mutableStateOf(0f) }
        LaunchedEffect(ui.sheet, inspectAt) {
            if (ui.sheet == Sheet.SETTINGS) scroll.scrollTo(0) else if (inspectAt > 0f) scroll.scrollTo(inspectAt.roundToInt())
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxHeight * .95f).clip(shape)
            .background(NetPal.panel).border(1.dp, NetPal.sheetLine, shape)) {
            Row(Modifier.fillMaxWidth().background(NetPal.sheetBar).bottomLine().padding(horizontal = 15.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                H3("Network details"); Spacer(Modifier.weight(1f))
                Box(Modifier.size(40.dp).clip(NetCut).background(NetPal.square).clickable { set(ui.copy(sheet = null)) }.semantics { contentDescription = "Close details" },
                    contentAlignment = Alignment.Center) { NetGlyph(NetIcon.CLOSE, NetPal.fg) }
            }
            Column(Modifier.verticalScroll(scroll)) {
                Details(data, ui, set, v, phone = true, compact = false) { y -> inspectAt = y }
            }
        }
    }
}

/**
 * Packet journey (Vermin's spec item 12, grown from Astra 08 concept 06): pick a traceroute that came back, or a route a MeshCore
 * radio keeps for a contact, and follow it hop by hop in the graph. PLAY steps through the hops on its own; tapping a hop opens
 * what is known about it. Only the reply's arrival time is known, so each leg gets the same time; an unnamed relay is a gap the
 * pulse doesn't cross. Reduced motion steps through rows.
 */
@Composable
private fun PacketReplay(data: NetData, ui: NetUi, set: (NetUi) -> Unit) {
    val s = ui.settings
    val latest by rememberUpdatedState(ui)
    val name = { id: String? -> if (id == null) "unknown relay" else if (id == data.anchor) "Your radio" else data.network.byId[id]?.name ?: data.displayId(id) }
    var chosen by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<Int?>(null) }
    var auto by remember { mutableStateOf(false) }
    val replay = data.replays.firstOrNull { it.probeId == chosen && it.legs.map { l -> l.from to l.to } == s.replay }
    // PLAY: one hop every 1.6 s, matching the pulse, round and round until paused or another route is picked.
    LaunchedEffect(auto, replay?.probeId) {
        // Counted in frame time, so it pauses with the screen and follows a test's clock.
        var last = -1L; var held = 0L
        while (auto && replay != null) {
            val now = withFrameMillis { it }
            if (last >= 0) held += now - last
            last = now
            if (held < 1600) continue
            held -= 1600
            val u = latest; val n = u.settings.replay.size
            if (n == 0) { auto = false; break }
            set(u.copy(settings = u.settings.copy(replayStep = (u.settings.replayStep + 1) % n)))
        }
    }
    H3("Packet journey")
    Desc("Routes that came back or that your radio keeps. Pick one to follow it hop by hop. Each leg gets equal time because only the reply's arrival is known.")
    data.replays.forEach { r ->
        val legs = r.legs.map { it.from to it.to }
        val on = s.replay == legs && chosen == r.probeId
        val what = when (r.kind) { TraceReplay.Kind.TRACEROUTE -> "Traceroute"; TraceReplay.Kind.CONTACT_PATH -> "Message route" }
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(NetCut).background(if (on) NetPal.hi.copy(alpha = .14f) else Color.Transparent)
            .clickable {
                chosen = if (on) null else r.probeId; open = null; auto = false
                set(ui.copy(settings = s.copy(replay = if (on) emptyList() else legs, replayStep = 0, route = emptyList(), picked = null)))
            }
            .testTag("net.replay.${r.probeId}").padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$what → ${name(r.target)} · ${r.legs.size} leg${if (r.legs.size == 1) "" else "s"}" + (if (r.unknownLegs > 0) " · ${r.unknownLegs} unknown" else ""),
                color = NetPal.fg, fontFamily = NetMono, fontSize = 12.sp)
        }
    }
    if (s.replay.isNotEmpty()) {
        val step = s.replayStep.coerceIn(0, s.replay.size - 1)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Triple("◀ Step", -1, "net.replay.prev"), Triple(if (auto) "Pause" else "Play", 0, "net.replay.play"), Triple("Step ▶", 1, "net.replay.next"))
                .forEach { (label, d, tag) ->
                    Box(Modifier.heightIn(min = 44.dp).clip(NetCut).border(1.dp, NetPal.hi, NetCut)
                        .background(if (d == 0 && auto) NetPal.hi.copy(alpha = .18f) else Color.Transparent).clickable {
                            if (d == 0) auto = !auto
                            else { auto = false; set(ui.copy(settings = s.copy(replayStep = (step + d).coerceIn(0, s.replay.size - 1)))) }
                        }.testTag(tag).padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(label.uppercase(), color = NetPal.hi, fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
        }
        replay?.let { r ->
            Text((if (r.kind == TraceReplay.Kind.TRACEROUTE) "Came back " else "Route kept as of ") + NetText.age(((data.nowMs - r.sentMs) / 1000).coerceAtLeast(0)) + " ago",
                color = NetPal.desc, fontFamily = NetMono, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp).testTag("net.replay.when"))
        }
        // The hop list follows the pulse; tap a hop for what is known about it.
        Column(Modifier.padding(top = 8.dp).testTag("net.replay.legs"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            s.replay.forEachIndexed { i, (a, b) ->
                Column(Modifier.fillMaxWidth().clip(NetCut).clickable { open = if (open == i) null else i; auto = false
                    set(ui.copy(settings = s.copy(replayStep = i))) }.testTag("net.replay.leg.$i").padding(vertical = 4.dp)) {
                    Text("${i + 1}. ${name(a)} → ${name(b)}" + if (a == null || b == null) "  (not in the record)" else "",
                        color = if (i == step) NetPal.hi else NetPal.desc, fontFamily = NetMono, fontSize = 12.sp,
                        fontWeight = if (i == step) FontWeight.Bold else FontWeight.Normal)
                    if (open == i) Text(hopDetail(data, r = replay, i = i, a = a, b = b), color = NetPal.fg, fontFamily = NetSans, fontSize = 12.sp,
                        modifier = Modifier.padding(start = 16.dp, top = 4.dp).testTag("net.replay.detail"))
                }
            }
        }
    }
}

/** What is known about one hop of a journey: the SNR the trace reported, and what the graph holds about that link. */
private fun hopDetail(data: NetData, r: TraceReplay.Replay?, i: Int, a: String?, b: String?): String {
    if (a == null || b == null) return "This relay isn't named in the record, so the route isn't drawn across it."
    val parts = ArrayList<String>()
    r?.legs?.getOrNull(i)?.snr?.let { parts += "SNR ${NetText.snr(it)} dB at the far end, reported back in the traceroute." }
    if (r?.kind == TraceReplay.Kind.CONTACT_PATH) parts += "Taken from the route your radio stores for this contact, not measured."
    val link = data.network.links.firstOrNull { (it.id.from == a && it.id.to == b) || (it.id.from == b && it.id.to == a) }
    if (link == null) parts += "The graph has no other link between these two in this time window."
    else {
        parts += NetText.evidence(link) + " link, last seen " + NetText.age(link.seconds) + " ago" +
            (link.packets?.takeIf { it > 0 }?.let { ", $it packet${if (it == 1) "" else "s"}" } ?: "") + "."
        link.snr?.let { parts += "Best SNR on that link ${NetText.snr(it)} dB." }
    }
    return parts.joinToString(" ")
}
