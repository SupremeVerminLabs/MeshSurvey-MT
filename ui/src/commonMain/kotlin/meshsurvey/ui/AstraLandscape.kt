package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Astra landscape (frame L01, 780 x 360 dp): a phone on its side gives the map and the live packets the whole height. One
 * header row holds the page title, the status strip's facts and the transmit key; the six destinations, Tools and Settings
 * move into the ⋯ menu, since a bottom bar would take a fifth of the height.
 */

/** The landscape header: back (child pages), title, the status strip, and the ⋯ menu with every destination. */
@Composable
internal fun AxLandHeader(model: UiModel, tab: Tab, onBack: (() -> Unit)?, onOpen: (Tab) -> Unit) {
    val t = Ax.tk
    var menu by remember { mutableStateOf(false) }
    var tools by remember { mutableStateOf(false) }
    if (tools) ToolsSheet(model) { tools = false }
    Row(Modifier.fillMaxWidth().background(t.strip).drawBehind {
            drawLine(t.divider, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1.dp.toPx())
        }.heightIn(min = 48.dp).padding(start = if (onBack != null) 0.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) AxIconButton("left", "Back", onClick = onBack)
        Text(if (tab == Tab.MAP) "Map + live packets" else axTitle(tab), style = Condensed.copy(fontSize = 22.sp), color = t.text, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.9f))
        // the same facts and keys as the portrait strip, in the rest of the row
        Box(Modifier.weight(1.4f)) { AxStatusStrip(model, embedded = true) }
        Box {
            AxIconButton("more", "Pages and settings") { menu = true }
            DropdownMenu(menu, { menu = false }) {
                listOf(Tab.HOME to "Home", Tab.MAP to "Map + live packets", Tab.CHAT to "Comms", Tab.SETUP to "Radios", Tab.HISTORY to "History")
                    .forEach { (dest, label) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; onOpen(dest) },
                            leadingIcon = { AxIcon(when (dest) { Tab.HOME -> "home"; Tab.MAP -> "map"; Tab.CHAT -> "chat"; Tab.SETUP -> "antenna"; else -> "history" },
                                size = 20.dp, tint = if (dest == tab) t.accent else t.text) })
                    }
                DropdownMenuItem(text = { Text("Tools") }, onClick = { menu = false; tools = true }, leadingIcon = { AxIcon("grid", size = 20.dp) })
                DropdownMenuItem(text = { Text("Settings") }, onClick = { menu = false; model.settingsOpen = true }, leadingIcon = { AxIcon("settings", size = 20.dp) })
            }
        }
    }
}

/** L01: the map on the left, the live packet list on the right; both keep working as they do in portrait. */
@Composable
internal fun AxLandMapLive(model: UiModel) {
    val t = Ax.tk
    Row(Modifier.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1.25f).fillMaxHeight().clip(RoundedCornerShape(10.dp))) { MapScreen(model) }
        Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(t.panel)) {
            AxLivePackets(model, compact = true) { LiveWaterfall(model) }
        }
    }
}

/** A phone held sideways with too little height for the portrait bars (Astra's landscape canvas is 360 dp tall). */
internal fun axLandscape(w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp): Boolean = w > h && h < 500.dp
