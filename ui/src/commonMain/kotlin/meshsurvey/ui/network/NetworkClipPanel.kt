package meshsurvey.ui.network

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What the clip panel is set to; kept by NetworkView while the panel is closed so the next clip uses the same choices. */
data class ClipSetup(val length: ClipLength = ClipLength.FIVE, val motion: ClipMotion = ClipMotion.FLIGHT, val format: ClipFormat = ClipFormat.GIF)

internal val RecRed = Color(0xFFFF6B5E)

/**
 * The clip panel under the header: length (5, 10, 30 s or Free), how the camera moves, and the button that starts. Free records
 * what happens on screen, so its camera choice is hidden. [moving] says whether "As it moves now" would move at all.
 */
@Composable
internal fun ClipPanel(setup: ClipSetup, onSetup: (ClipSetup) -> Unit, view: View, moving: Boolean, phone: Boolean,
                       onStart: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.then(if (phone) Modifier.fillMaxWidth() else Modifier.width(340.dp)).clip(NetCut).background(NetPal.panel)
        .border(BorderStroke(1.dp, NetPal.line), NetCut).padding(14.dp).testTag("netClipPanel"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("SAVE A MOVING CLIP", color = NetPal.fg, fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                letterSpacing = .6.sp, modifier = Modifier.weight(1f))
            Box(Modifier.size(32.dp).clip(NetCut).clickable(onClick = onClose).semantics { contentDescription = "Close clip panel" },
                contentAlignment = Alignment.Center) { NetGlyph(NetIcon.CLOSE, NetPal.dim, 16.dp) }
        }
        Label("LENGTH")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ClipLength.entries.forEach { l ->
                Chip(l.label, setup.length == l, Modifier.weight(1f), "netClipLength${l.name}") { onSetup(setup.copy(length = l)) }
            }
        }
        if (setup.length == ClipLength.FREE) {
            Hint("Records what you do on screen, moving, tapping and changing settings, until you press Stop. Up to 1 minute.")
        } else {
            Label("CAMERA")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ClipMotion.entries.forEach { m ->
                    Chip(m.label, setup.motion == m, Modifier.weight(1f), "netClipMotion${m.name}") { onSetup(setup.copy(motion = m)) }
                }
            }
            Hint(when {
                setup.motion == ClipMotion.FLIGHT && view == View.GALAXY -> "One slow turn around the web, tilting up and zooming in and back. Loops without a jump."
                setup.motion == ClipMotion.FLIGHT -> "A slow zoom in and back with a gentle drift. Loops without a jump."
                moving -> "Keeps the current orbit and flow running from what's on screen now."
                else -> "Orbit and flow are paused, so this clip wouldn't move. Press play first, or pick Flight path."
            })
        }
        Label("SAVE AS")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ClipFormat.entries.forEach { f ->
                Chip(f.label, setup.format == f, Modifier.weight(1f), "netClipFormat${f.name}") { onSetup(setup.copy(format = f)) }
            }
        }
        val ready = setup.length == ClipLength.FREE || setup.motion == ClipMotion.FLIGHT || moving
        val label = if (setup.length == ClipLength.FREE) "START RECORDING" else "MAKE CLIP"
        Row(Modifier.fillMaxWidth().height(42.dp).clip(NetCut).background(if (ready) NetPal.hi else NetPal.square)
            .clickable(enabled = ready, onClick = onStart).testTag("netClipStart").semantics { contentDescription = label; role = Role.Button },
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            Dot(if (ready) NetPal.onInk else NetPal.dim)
            Text(label, color = if (ready) NetPal.onInk else NetPal.dim, fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = 15.sp, letterSpacing = .6.sp)
        }
        Hint((if (setup.format == ClipFormat.MP4) "Saves an MP4 video, smaller and ready for your gallery or social media."
            else "Saves a GIF that loops in any browser or chat.") + " The app draws every frame itself, so the clip is smooth even on a slow phone.")
    }
}

/** Shown over the graph while recording (Free) or making a clip, with Stop or Cancel. */
@Composable
internal fun ClipBar(text: String, progress: Float?, action: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.height(42.dp).clip(NetCut).background(NetPal.floating).border(BorderStroke(1.dp, NetPal.line), NetCut)
        .padding(start = 12.dp, end = 4.dp).testTag("netClipBar"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (progress == null) Dot(RecRed)
        Text(text, color = NetPal.floatingInk, fontFamily = NetMono, fontSize = 13.sp, maxLines = 1)
        if (progress != null) Box(Modifier.width(90.dp).height(6.dp).clip(CircleShape).background(NetPal.square)) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(6.dp).background(NetPal.hi))
        }
        Box(Modifier.height(34.dp).clip(NetCut).background(NetPal.square).clickable(onClick = onAction)
            .semantics { contentDescription = action; role = Role.Button }.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(action.uppercase(), color = NetPal.fg, fontFamily = NetHeading, fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = .6.sp)
        }
    }
}

@Composable private fun Label(t: String) = Text(t, color = NetPal.label, fontFamily = NetMono, fontSize = 11.sp, letterSpacing = 1.sp)
@Composable private fun Hint(t: String) = Text(t, color = NetPal.desc, fontFamily = NetSans, fontSize = 12.sp, lineHeight = 16.sp)
@Composable private fun Dot(c: Color) = Canvas(Modifier.size(10.dp)) { drawCircle(c) }

@Composable
private fun Chip(text: String, on: Boolean, modifier: Modifier, tag: String, onClick: () -> Unit) {
    Box(modifier.height(36.dp).clip(NetCut).background(if (on) NetPal.hi else NetPal.select)
        .border(BorderStroke(1.dp, if (on) NetPal.hi else NetPal.selectLine), NetCut)
        .clickable(onClick = onClick).testTag(tag).semantics { selected = on; role = Role.RadioButton }
        .padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (on) NetPal.onInk else NetPal.selectInk, fontFamily = NetSans, fontSize = 13.sp, maxLines = 1)
    }
}
