package meshsurvey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A status indicator in the Field Edition top bar: an LED in the status colour and a stencilled label in a hairline
 * frame, in place of the Classic theme's coloured pill.
 */
@Composable
fun FieldChip(text: String, color: Color, battery: meshsurvey.core.radio.RadioMetrics? = null, modifier: Modifier = Modifier) {
    val lamp = lampOf(color)
    val compact = LocalCompact.current
    Row(modifier.background(color.copy(alpha = 0.16f)).border(1.dp, lamp.copy(alpha = 0.55f))
        .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Led(lamp, 7.dp)
        Text(text.uppercase(), color = MaterialTheme.colorScheme.onSurface, fontFamily = MonoFamily, fontWeight = FontWeight.Medium,
            fontSize = if (compact) 11.sp else 12.sp, letterSpacing = 0.6.sp, maxLines = 1)
        BatteryBadge(battery, MaterialTheme.colorScheme.onSurface, if (compact) 11.sp else 12.sp)
    }
}

/**
 * The Field Edition phone bar: six keys on a dark rail; the open one is lit with an accent bar along its top edge (as on the
 * reference tabs) instead of Material's rounded pill.
 */
@Composable
internal fun FieldNavBar(tab: Tab, onPick: (PhoneTab) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val acc = StageInk.rx
    val bar = LocalPalette.current.bar
    Row(Modifier.fillMaxWidth().drawBehind {
            drawRect(Brush.verticalGradient(listOf(bar, Color.Black.copy(alpha = 0.6f).let { androidx.compose.ui.graphics.lerp(bar, it, 0.35f) })))
            drawLine(cs.outline.copy(alpha = 0.4f), Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
        }.navigationBarsPadding()) {
        PhoneTab.shown().forEach { p ->
            val on = tab.phoneParent() == p
            val fg = if (on) acc else cs.onSurface.copy(alpha = 0.78f)
            Column(Modifier.weight(1f).heightIn(min = 64.dp)
                .drawBehind {
                    if (on) {
                        drawRect(Brush.verticalGradient(listOf(acc.copy(alpha = 0.16f), Color.Transparent)))
                        drawRect(acc, size = Size(size.width, 3.dp.toPx()))
                    }
                }
                .semantics { role = Role.Tab; selected = on }
                .clickable { onPick(p) }.padding(top = 10.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CompositionLocalProvider(LocalContentColor provides fg) {
                    Box(Modifier.heightIn(min = 24.dp), contentAlignment = Alignment.Center) {
                        when (p) {
                            PhoneTab.MAP -> TabIcon(Tab.MAP); PhoneTab.LIVE -> TabIcon(Tab.MONITOR); PhoneTab.HISTORY -> TabIcon(Tab.HISTORY)
                            PhoneTab.RADIOS -> TabIcon(Tab.SETUP); PhoneTab.TOOLS -> ToolsIcon()
                            PhoneTab.HOME -> TabIcon(Tab.HOME); PhoneTab.COMMS -> TabIcon(Tab.CHAT)
                        }
                    }
                    Text(p.label.uppercase(), style = Condensed, fontSize = 13.sp, letterSpacing = 1.sp, color = fg, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
