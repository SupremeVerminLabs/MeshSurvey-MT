package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.model.FixSource
import meshsurvey.core.model.Source
import meshsurvey.core.radio.RadioState

/*
 * Astra's MeshSurvey-MT field survey interface (pack of Dec 26, 2026): the tokens, the two themes (Standard and Bright sun)
 * and the parts every redesigned screen shares: the 40 dp status strip, the page header, segmented tabs, panels, notices,
 * the paired action buttons at the foot of a page and the six-tab phone bar. Values come from the pack's
 * tokens-meshsurvey.json. Positions stay the same in both themes; Bright sun swaps surface polarity and raises text weight.
 */

/** One theme's colour tokens, named as in the pack. */
data class AxTokens(
    val name: String, val dark: Boolean,
    val canvas: Color, val panel: Color, val raised: Color, val stroke: Color, val divider: Color,
    val text: Color, val secondary: Color, val accent: Color, val warning: Color, val information: Color, val alertText: Color,
    val selectedSurface: Color, val warningSurface: Color, val stopFill: Color, val stopText: Color,
    val primaryFill: Color, val primaryText: Color, val disabled: Color, val strip: Color, val detail: Color,
    val reviewFill: Color, val reviewText: Color, val bodyWeight: FontWeight, val outlineWidth: Float,
)

val AxStandard = AxTokens("Standard", true,
    canvas = Color(0xFF10140F), panel = Color(0xFF1C221A), raised = Color(0xFF252D21), stroke = Color(0xFF51604B), divider = Color(0xFF394334),
    text = Color(0xFFF6F7EA), secondary = Color(0xFFBDC7B5), accent = Color(0xFFCDF584), warning = Color(0xFFFFCA83),
    information = Color(0xFF89D8EF), alertText = Color(0xFFFFA396), selectedSurface = Color(0xFF2B3B20), warningSurface = Color(0xFF392C1B),
    stopFill = Color(0xFFA62F28), stopText = Color(0xFFFFFEF5), primaryFill = Color(0xFFCCF580), primaryText = Color(0xFF10160E),
    disabled = Color(0xFF30382C), strip = Color(0xFF151A13), detail = Color(0xFFD6E0CD),
    reviewFill = Color(0xFFFFD18A), reviewText = Color(0xFF10160E), bodyWeight = FontWeight.Normal, outlineWidth = 1f)

val AxSun = AxTokens("Bright sun", false,
    canvas = Color(0xFFF5F4E9), panel = Color(0xFFFFFFFF), raised = Color(0xFFF0F2E7), stroke = Color(0xFF374132), divider = Color(0xFF9CA28F),
    text = Color(0xFF0B1308), secondary = Color(0xFF303C2D), accent = Color(0xFF22540D), warning = Color(0xFF714000),
    information = Color(0xFF005174), alertText = Color(0xFF9A1815), selectedSurface = Color(0xFFDEEFC4), warningSurface = Color(0xFFFFEDCE),
    stopFill = Color(0xFFA11D18), stopText = Color(0xFFFFFEF5), primaryFill = Color(0xFF214B11), primaryText = Color(0xFFFFFEF5),
    disabled = Color(0xFFE4E7DB), strip = Color(0xFFFFFFFF), detail = Color(0xFF13220E),
    reviewFill = Color(0xFFFFD18A), reviewText = Color(0xFF10160E), bodyWeight = FontWeight.Bold, outlineWidth = 1.3f)

/** The Astra tokens of a Field theme, or null for Ranger, Night and Coyote. */
fun axTokens(c: FieldColors?): AxTokens? = when (c?.name) { "Standard" -> AxStandard; "Bright sun" -> AxSun; else -> null }

val LocalAx = staticCompositionLocalOf<AxTokens?> { null }

/** Shorthand: the Astra tokens in use (null outside the Standard and Bright sun themes). */
object Ax {
    val t: AxTokens? @Composable get() = LocalAx.current
    val on: Boolean @Composable get() = LocalAx.current != null
    /** Tokens for a part that only draws in the Astra themes (the Standard set when called elsewhere). */
    val tk: AxTokens @Composable get() = LocalAx.current ?: AxStandard
}

/** Radii from the pack: buttons 8, panels 10, badges 5. */
val AxShapes = androidx.compose.material3.Shapes(
    extraSmall = RoundedCornerShape(5.dp), small = RoundedCornerShape(5.dp), medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(10.dp), extraLarge = RoundedCornerShape(12.dp),
)

/** Body text in Roboto-like system type (heavier in Bright sun), titles and labels in the bundled condensed face. */
fun axTypography(t: AxTokens) = FieldTypography.let { f ->
    val h = HeadingFamily
    fun TextStyle.body() = copy(fontWeight = if (t.bodyWeight == FontWeight.Bold) FontWeight.SemiBold else fontWeight)
    fun TextStyle.head(size: Float) = if (h == null) this else copy(fontFamily = h, fontWeight = FontWeight.Bold, fontSize = size.sp, letterSpacing = 0.3.sp)
    f.copy(titleLarge = f.titleLarge.head(24f), titleMedium = f.titleMedium.head(19f), titleSmall = f.titleSmall.head(16f),
        labelLarge = f.labelLarge.head(16f), bodyLarge = f.bodyLarge.body(), bodyMedium = f.bodyMedium.body(), bodySmall = f.bodySmall.body())
}

/** Condensed caps label at [size] (status strip, section headings, tab labels). */
@Composable
fun axLabel(size: TextUnit = 13.sp, spacing: TextUnit = 0.8.sp): TextStyle = Condensed.copy(fontSize = size, letterSpacing = spacing)

// ------------------------------------------------------------------ icons

object AxIcons {
    private val cache = HashMap<String, ImageVector>()
    val ids: Set<String> get() = AstraIconData.paths.keys

    fun vector(id: String): ImageVector? = cache[id] ?: AstraIconData.paths[id]?.let { d ->
        ImageVector.Builder("ax-$id", 24.dp, 24.dp, 24f, 24f).apply {
            addPath(addPathNodes(d), fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        }.build().also { cache[id] = it }
    }
}

/** One of Astra's 72 line icons, tinted like text. Draws nothing for an unknown id. */
@Composable
fun AxIcon(id: String, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = LocalContentColor.current, contentDescription: String? = null) {
    val v = AxIcons.vector(id) ?: return
    androidx.compose.material3.Icon(v, contentDescription, modifier.size(size), tint = tint)
}

// ------------------------------------------------------------------ status strip

/**
 * The 40 dp strip at the top of every phone page (frames 01–50): who is logging, where we are and whether this app may
 * transmit. Reviewing a saved run swaps it to SAVED RUN · the selected minute · LOCAL. While this app sends, the right key turns
 * into a filled red STOP NOW with a 48 dp touch area that reaches the top edge.
 */
@Composable
fun AxStatusStrip(model: UiModel, embedded: Boolean = false) {
    val t = Ax.tk
    val engine = model.engine
    val fix by engine.fix.collectAsState()
    val rxOnly by model.station.shared.rxOnly.collectAsState()
    val receivers = activeReceivers(model)
    val states = receivers.map { e -> androidx.compose.runtime.key(e) { e.radioStatus.collectAsState().value.state } }
    val simulated = engine.source() == Source.SIMULATED || fix?.source == FixSource.SIMULATED
    val reviewing = model.review.reviewing
    val stoppable = stoppableRunning(model)
    var details by remember { mutableStateOf(false) }
    var confirmTx by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().then(if (embedded) Modifier else Modifier.background(t.strip).drawBehind {
            drawLine(t.divider, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1.dp.toPx())
        }).heightIn(min = 40.dp).padding(start = if (embedded) 0.dp else 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val ink = t.text
        // left: receivers
        Box {
            Row(Modifier.heightIn(min = 40.dp).clickable(onClickLabel = "Show radio status") { details = true },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                val ready = states.count { it == RadioState.READY }
                val gap = receivers.isNotEmpty() && ready in 1 until receivers.size
                val (icon, label, tint) = when {
                    reviewing -> Triple("history", "SAVED RUN", t.accent)
                    simulated -> Triple("play", "SIMULATED", t.information)
                    receivers.isEmpty() -> Triple("offline", "NO RADIO", t.secondary)
                    gap -> Triple("signal", states.mapIndexed { i, s -> "${'A' + i} " + if (s == RadioState.READY) "ON" else "GAP" }.joinToString(" · "), t.warning)
                    ready == 0 -> Triple("offline", if (states.any { it == RadioState.CONNECTING || it == RadioState.DOWNLOADING_CONFIG }) "CONNECTING" else "NOT LOGGING", t.warning)
                    else -> Triple("antenna", "$ready LOGGING", t.accent)
                }
                AxIcon(icon, size = 17.dp, tint = tint)
                Text(label, style = axLabel(14.sp), color = tint, maxLines = 1, softWrap = false)
            }
            DropdownMenu(details, { details = false }) {
                if (receivers.isEmpty()) DropdownMenuItem(text = { Text("No radio connected. Open Radios to connect one.") },
                    onClick = { details = false; model.tabRequest = Tab.SETUP })
                receivers.forEachIndexed { i, e ->
                    DropdownMenuItem(text = {
                        Column {
                            Text((if (e === engine) "▸ " else "") + "Radio ${'A' + i} · ${e.radioLabel()}", fontWeight = FontWeight.SemiBold)
                            Text(radioLabel(states[i]), fontSize = 12.sp, color = Pal.muted)
                        }
                    }, onClick = { model.engine = e; details = false })
                }
            }
        }
        Box(Modifier.width(1.dp).height(18.dp).background(t.divider))
        // middle: position quality, or the selected minute while reviewing
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.weight(1f)) {
            if (reviewing) {
                AxIcon("clock", size = 16.dp, tint = ink)
                val at = model.review.playheadMs
                Text(at?.let { model.platform.formatTime(it).take(5) } ?: "—", fontFamily = MonoFamily, fontSize = 13.sp, color = ink,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
            } else {
                AxIcon("aim", size = 16.dp, tint = ink)
                val acc = fix?.accuracyM
                Text(when { fix == null -> "NO GPS"; acc == null -> "GPS"; else -> "±${acc.toInt()} m" }, fontFamily = MonoFamily, fontSize = 13.sp,
                    color = if (fix == null) t.warning else ink, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            }
        }
        // right: transmit state as a key (Stop while this app sends)
        when {
            stoppable -> AxKey("STOP NOW", "stop", fill = t.stopFill, ink = t.stopText, border = t.stopFill,
                label = "Stop every test and transmission now") { stopDualAndTransmissions(model, model.dualRuns.values.toList()) }
            reviewing -> AxKey("LOCAL", "storage", fill = t.selectedSurface, ink = t.accent, border = t.accent.copy(alpha = 0.6f),
                label = "This run is saved on this device only") { }
            rxOnly -> AxKey("RX ONLY", "lock", fill = t.selectedSurface, ink = t.accent, border = t.accent.copy(alpha = 0.6f),
                label = "Receive only is on. Tap to allow tests you start to transmit") { confirmTx = true }
            else -> AxKey("TX REVIEW", "send", fill = t.reviewFill, ink = t.reviewText, border = t.reviewFill,
                label = "Tests you start may transmit. Tap to switch to receive only") { model.station.setRxOnly(true) }
        }
    }
    if (confirmTx) androidx.compose.material3.AlertDialog(onDismissRequest = { confirmTx = false },
        title = { Text("Allow transmissions?") },
        text = { Text("The app may then send tests you start (and, if switched on in the Lab tab, experimental pings and answers). " +
            "Passive logging never transmits. This setting describes what this app does; it cannot silence the radio's own firmware.") },
        confirmButton = { TextButton(onClick = { model.station.setRxOnly(false); confirmTx = false }) { Text("Allow") } },
        dismissButton = { TextButton(onClick = { confirmTx = false }) { Text("Keep RX only") } })
}

/** A small framed key in the status strip: icon and caps label in a 30 dp box, with a 48 dp touch area. */
@Composable
private fun AxKey(text: String, icon: String, fill: Color, ink: Color, border: Color, label: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) {
        Row(Modifier.clip(RoundedCornerShape(5.dp)).background(fill).border(1.dp, border, RoundedCornerShape(5.dp))
            .heightIn(min = 30.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AxIcon(icon, size = 15.dp, tint = ink)
            Text(text, style = axLabel(14.sp), color = ink, maxLines = 1, softWrap = false)
        }
    }
}

// ------------------------------------------------------------------ page parts

/**
 * Page title under the strip: back arrow on child pages, the title in the condensed face and one action at the right
 * (Settings on main pages, a ⋯ menu on child pages).
 */
@Composable
fun AxPageHeader(title: String, onBack: (() -> Unit)? = null, logo: Boolean = false, sub: String? = null,
                 action: (@Composable RowScope.() -> Unit)? = null) {
    val t = Ax.tk
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = if (onBack != null) 4.dp else 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) Box(Modifier.size(48.dp).clickable(onClickLabel = "Back", onClick = onBack), contentAlignment = Alignment.Center) {
            AxIcon("left", size = 24.dp, tint = t.text, contentDescription = "Back")
        }
        if (logo) {
            SvlMark(Modifier.size(30.dp), t.text, t.accent)
            Spacer(Modifier.width(10.dp))
            Text("MESH SURVEY", style = Condensed.copy(fontSize = 27.sp, letterSpacing = 0.6.sp), color = t.text, maxLines = 1,
                modifier = Modifier.weight(1f))
        } else Column(Modifier.weight(1f).padding(start = if (onBack != null) 2.dp else 0.dp)) {
            Text(title, style = Condensed.copy(fontSize = if (sub != null) 25.sp else 29.sp, letterSpacing = 0.2.sp), color = t.text, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, fontSize = 13.sp, color = t.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        action?.invoke(this)
    }
}

/**
 * A page opened inside a tab (Receive only under Radios, Review one minute under History …). On a phone the shell's header
 * shows its title and back arrow, so the page doesn't stack a second header under the tab's.
 */
class AxSubPage(val title: String, val sub: String?, val onBack: () -> Unit)

/** The sub-page now open, if any (set while it is on screen). */
internal var axShellSub by mutableStateOf<AxSubPage?>(null)

/** True where the shell draws sub-page titles (phone, portrait, Astra themes); elsewhere a sub-page draws its own back row. */
val LocalAxShellHeader = staticCompositionLocalOf { false }

/** Hands this sub-page's title and back action to the shell's header while it is shown. */
@Composable
internal fun AxRegisterSub(title: String, sub: String?, onBack: () -> Unit) {
    val back = androidx.compose.runtime.rememberUpdatedState(onBack)
    val page = remember(title, sub) { AxSubPage(title, sub) { back.value() } }
    androidx.compose.runtime.DisposableEffect(page) {
        axShellSub = page
        onDispose { if (axShellSub === page) axShellSub = null }
    }
}

/** A 48 dp icon button for the header or a map rail. */
@Composable
fun AxIconButton(icon: String, label: String, tint: Color = Ax.tk.text, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clickable(onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) { AxIcon(icon, size = 24.dp, tint = tint) }
}

/** A section heading: small condensed caps, with an optional accent link at the right. */
@Composable
fun AxSection(title: String, link: String? = null, modifier: Modifier = Modifier, onLink: (() -> Unit)? = null) {
    val t = Ax.tk
    Row(modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), style = axLabel(14.sp), color = t.secondary, modifier = Modifier.weight(1f), maxLines = 1)
        if (link != null && onLink != null) Box(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = link, onClick = onLink).padding(start = 8.dp),
            contentAlignment = Alignment.CenterEnd) {
            Text(link, style = Condensed.copy(fontSize = 15.sp), color = t.accent, maxLines = 1)
        }
    }
}

/** A rounded panel (10 dp) with the theme's stroke. [highlight] outlines it in the accent and fills it with the selected surface. */
@Composable
fun AxPanel(modifier: Modifier = Modifier, highlight: Boolean = false, warn: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val t = Ax.tk
    val shape = RoundedCornerShape(10.dp)
    val fill = when { warn -> t.warningSurface; highlight -> t.selectedSurface; else -> t.panel }
    val edge = when { warn -> t.warning.copy(alpha = if (t.dark) 0.65f else 1f); highlight -> t.accent.copy(alpha = if (t.dark) 0.7f else 1f)
        else -> t.stroke.copy(alpha = if (t.dark) 0.75f else 1f) }
    Column(modifier.fillMaxWidth().clip(shape).background(fill).border(t.outlineWidth.dp, edge, shape), content = content)
}

/** One row inside an [AxPanel]: a label at the left and a value at the right (in [valueColor]). */
@Composable
fun AxValueRow(label: String, value: String, valueColor: Color = Ax.tk.text, divider: Boolean = true, mono: Boolean = false,
               onClick: (() -> Unit)? = null) {
    val t = Ax.tk
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (onClick != null) Modifier.clickable(onClickLabel = label, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 15.sp, color = t.text, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Text(value, fontSize = 15.sp, color = valueColor, fontWeight = FontWeight.SemiBold, maxLines = 1,
                fontFamily = if (mono) MonoFamily else null, textAlign = androidx.compose.ui.text.style.TextAlign.End,
                modifier = Modifier.widthIn(max = 220.dp), overflow = TextOverflow.Ellipsis)
        }
        if (divider) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(t.divider))
    }
}

/** An amber notice panel with a warning triangle: what happened, in a title and one line. */
@Composable
fun AxNotice(title: String, body: String? = null, modifier: Modifier = Modifier, icon: String = "triangle", onClick: (() -> Unit)? = null) {
    val t = Ax.tk
    AxPanel(modifier.then(if (onClick != null) Modifier.clickable(onClickLabel = title, onClick = onClick) else Modifier), warn = true) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AxIcon(icon, size = 24.dp, tint = t.warning)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = t.warning)
                if (body != null) Text(body, fontSize = 14.sp, color = t.text)
            }
        }
    }
}

/** Segmented tabs (Best SNR / RSSI / Prediction, Map / Receivers / Network …): the selected one filled and outlined in the accent. */
@Composable
fun AxSegmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val t = Ax.tk
    val shape = RoundedCornerShape(10.dp)
    Row(modifier.fillMaxWidth().clip(shape).background(t.panel).border(t.outlineWidth.dp, t.stroke.copy(alpha = if (t.dark) 0.75f else 1f), shape).padding(4.dp)) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(7.dp))
                .then(if (on) Modifier.background(t.selectedSurface).border(1.dp, t.accent.copy(alpha = 0.75f), RoundedCornerShape(7.dp)) else Modifier)
                .semantics { role = Role.Tab; this.selected = on }
                .clickable(onClickLabel = o) { onSelect(i) }, contentAlignment = Alignment.Center) {
                Text(o, fontSize = 15.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) t.accent else t.secondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The filled action at the foot of a page (pale lime in Standard, dark green in Bright sun), 50 dp tall. */
@Composable
fun AxPrimaryButton(text: String, modifier: Modifier = Modifier, icon: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val t = Ax.tk
    Row(modifier.heightIn(min = 50.dp).clip(RoundedCornerShape(8.dp)).background(if (enabled) t.primaryFill else t.disabled)
        .clickable(enabled = enabled, onClickLabel = text, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        val ink = if (enabled) t.primaryText else t.secondary
        if (icon != null) { AxIcon(icon, size = 20.dp, tint = ink); Spacer(Modifier.width(8.dp)) }
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The outlined action beside [AxPrimaryButton]. */
@Composable
fun AxSecondaryButton(text: String, modifier: Modifier = Modifier, icon: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val t = Ax.tk
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.heightIn(min = 50.dp).clip(shape).background(t.panel).border(t.outlineWidth.dp, t.stroke, shape)
        .clickable(enabled = enabled, onClickLabel = text, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        val ink = if (enabled) t.text else t.secondary
        if (icon != null) { AxIcon(icon, size = 20.dp, tint = ink); Spacer(Modifier.width(8.dp)) }
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Secondary and primary actions side by side at the foot of a page, as in every frame. */
@Composable
fun AxActionRow(secondary: String?, primary: String, primaryIcon: String? = null, secondaryIcon: String? = null,
                onSecondary: () -> Unit = {}, onPrimary: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (secondary != null) AxSecondaryButton(secondary, Modifier.weight(0.8f), icon = secondaryIcon, onClick = onSecondary)
        AxPrimaryButton(primary, Modifier.weight(1.25f), icon = primaryIcon, onClick = onPrimary)
    }
}

/** A row of large numbers with caps captions (RECEPTIONS · VISITED · ELAPSED, A ONLY · BOTH · B ONLY), split by hairlines. */
@Composable
fun AxStats(items: List<Pair<String, String>>, modifier: Modifier = Modifier, accentValues: Boolean = false) {
    val t = Ax.tk
    AxPanel(modifier) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, (label, value) ->
                if (i > 0) Box(Modifier.width(1.dp).height(44.dp).background(t.divider))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label.uppercase(), style = axLabel(12.sp), color = t.secondary, maxLines = 1)
                    Text(value, style = Condensed.copy(fontSize = 26.sp), color = if (accentValues) t.accent else t.text, maxLines = 1)
                }
            }
        }
    }
}

/** A small rounded tag (LIVE, MEETS GOAL, 1 RUN NEEDED). */
@Composable
fun AxTag(text: String, color: Color = Ax.tk.accent, icon: String? = null) {
    val t = Ax.tk
    Row(Modifier.clip(RoundedCornerShape(5.dp)).background(if (color == t.accent) t.selectedSurface else color.copy(alpha = 0.16f))
        .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (icon != null) AxIcon(icon, size = 13.dp, tint = color)
        Text(text.uppercase(), style = axLabel(12.sp), color = color, maxLines = 1)
    }
}

// ------------------------------------------------------------------ signal key

/**
 * Signal key colours from the pack (worst to best). The band edges stay the app's own (SNR −12 / −7 / 0 / +5 dB, RSSI
 * −122 / −115 / −105 / −90 dBm), so maps of older sessions, exports and the community layer keep meaning the same thing.
 */
object AxBands {
    val colors = listOf(Color(0xFFEE7467), Color(0xFFFE985F), Color(0xFFFFD477), Color(0xFFC7ED75), Color(0xFF9CEA79))
    val quiet = Color(0xFFBAC3BD)
    val snrLabels = listOf("< −12", "−12", "−7", "0", "+5 dB")
    val rssiLabels = listOf("< −122", "−122", "−115", "−105", "−90")
}

/** The legend bar under the map: five swatches with their lower bounds, and the quiet-cell cross. */
@Composable
fun AxBandKey(title: String, count: String?, quietCount: Int?, modifier: Modifier = Modifier, note: String? = null, rssi: Boolean = false) {
    val t = Ax.tk
    AxPanel(modifier) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.text, modifier = Modifier.weight(1f))
                if (count != null) Text(count, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = t.accent)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        AxBands.colors.forEach { c -> Box(Modifier.weight(1f).height(9.dp).clip(RoundedCornerShape(2.dp)).background(c)) }
                    }
                    Row { (if (rssi) AxBands.rssiLabels else AxBands.snrLabels).forEach { s ->
                        Text(s, fontFamily = MonoFamily, fontSize = 11.sp, color = t.secondary, modifier = Modifier.weight(1f), maxLines = 1) } }
                }
                if (quietCount != null) Column(horizontalAlignment = Alignment.Start) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        androidx.compose.foundation.Canvas(Modifier.size(12.dp)) {
                            drawRect(AxBands.quiet, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                            drawLine(AxBands.quiet, Offset(2f, 2f), Offset(size.width - 2f, size.height - 2f), 1.5.dp.toPx())
                            drawLine(AxBands.quiet, Offset(size.width - 2f, 2f), Offset(2f, size.height - 2f), 1.5.dp.toPx())
                        }
                        Text("No RX", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = t.text)
                    }
                    Text("$quietCount cells", fontSize = 12.sp, color = t.secondary)
                }
            }
            if (note != null) Text(note, fontSize = 13.sp, color = t.secondary)
        }
    }
}

// ------------------------------------------------------------------ recording gap

/**
 * Frame 07 on every tab: a named receiver stopped logging while another (or none) carries on. The time it went quiet stays
 * on screen (never filled with a value); a tap opens Radios to reconnect.
 */
@Composable
fun AxGapBanner(model: UiModel) {
    val receivers = activeReceivers(model)
    if (receivers.isEmpty()) return
    val states = receivers.map { e -> androidx.compose.runtime.key(e) { e.radioStatus.collectAsState().value.state } }
    val now = model.station.clock.wallMs()
    receivers.forEachIndexed { i, e -> androidx.compose.runtime.key(e) {
        val ready = states[i] == RadioState.READY
        androidx.compose.runtime.LaunchedEffect(ready) {
            if (ready) model.axGapSince.remove(e) else if (model.axHadReady.contains(e) && model.axGapSince[e] == null) model.axGapSince[e] = model.station.clock.wallMs()
            if (ready) model.axHadReady.add(e)
        }
    } }
    val gaps = receivers.indices.filter { states[it] != RadioState.READY && model.axGapSince[receivers[it]] != null }
    if (gaps.isEmpty()) return
    val names = gaps.joinToString(" and ") { "${'A' + it}" }
    val still = receivers.indices.filter { states[it] == RadioState.READY }.joinToString(" and ") { "${'A' + it}" }
    val since = gaps.mapNotNull { model.axGapSince[receivers[it]] }.minOrNull() ?: now
    AxNotice(title = "Receiver $names stopped logging",
        body = (if (still.isNotEmpty()) "$still still recording · " else "Recording paused · ") + "last valid ${model.platform.formatTime(since)}",
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), onClick = { model.tabRequest = Tab.SETUP })
}

// ------------------------------------------------------------------ phone bar

/** Bottom bar (65 dp): Home, Map, Comms, Radios, Tools, History in a fixed order; the open one sits in a selected pill with a top tick. */
@Composable
internal fun AxNavBar(tab: Tab, onPick: (PhoneTab) -> Unit) {
    val t = Ax.tk
    Row(Modifier.fillMaxWidth().background(t.strip).drawBehind {
            drawLine(t.divider, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
        }.navigationBarsPadding()) {
        PhoneTab.shown().forEach { p ->
            val on = tab.phoneParent() == p
            val fg = if (on) t.accent else t.secondary
            Column(Modifier.weight(1f).heightIn(min = 65.dp)
                .semantics { role = Role.Tab; selected = on }
                .clickable(onClickLabel = p.label) { onPick(p) }.drawBehind {
                    if (on) drawRect(t.accent, topLeft = Offset(size.width * 0.3f, 0f), size = Size(size.width * 0.4f, 3.dp.toPx()))
                }.padding(top = 8.dp, bottom = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.width(46.dp).height(30.dp).clip(RoundedCornerShape(15.dp)).background(if (on) t.selectedSurface else Color.Transparent),
                    contentAlignment = Alignment.Center) {
                    AxIcon(p.axIcon, size = 22.dp, tint = fg)
                }
                Text(p.label.uppercase(), style = axLabel(12.sp, 0.6.sp), color = fg, maxLines = 1, softWrap = false)
            }
        }
    }
}

/** Astra's icon for a phone tab. */
internal val PhoneTab.axIcon: String get() = when (this) {
    PhoneTab.HOME -> "home"; PhoneTab.MAP -> "map"; PhoneTab.COMMS -> "chat"; PhoneTab.RADIOS -> "antenna"
    PhoneTab.TOOLS -> "grid"; PhoneTab.HISTORY -> "history"; PhoneTab.LIVE -> "pulse"
}
