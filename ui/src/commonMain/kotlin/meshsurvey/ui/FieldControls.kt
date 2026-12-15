package meshsurvey.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription

/*
 * The app's buttons. They are Material 3's own, with one change: in the Field Edition themes they are squared off (a
 * chamfered corner on filled buttons, hard 2 dp corners on the rest) instead of Material's round-ended pills. Files in
 * this package call these rather than importing Material's.
 */

private val FilledField: Shape = CutCornerShape(topStart = 0.dp, topEnd = 7.dp, bottomEnd = 0.dp, bottomStart = 7.dp)
private val PlainField: Shape = RoundedCornerShape(2.dp)

@Composable private fun filled(d: Shape) = if (Field.on) FilledField else d
@Composable private fun plain(d: Shape) = if (Field.on) PlainField else d

@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = filled(ButtonDefaults.shape),
           colors: ButtonColors = ButtonDefaults.buttonColors(), elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
           border: BorderStroke? = null, contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
           interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.Button(onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, interactionSource, content)

@Composable
fun FilledTonalButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = filled(ButtonDefaults.filledTonalShape),
                      colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(), elevation: ButtonElevation? = ButtonDefaults.filledTonalButtonElevation(),
                      border: BorderStroke? = null, contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
                      interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.FilledTonalButton(onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, interactionSource, content)

@Composable
fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = plain(ButtonDefaults.outlinedShape),
                   colors: ButtonColors = ButtonDefaults.outlinedButtonColors(), elevation: ButtonElevation? = null,
                   border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled), contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
                   interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.OutlinedButton(onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, interactionSource, content)

@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = plain(ButtonDefaults.textShape),
               colors: ButtonColors = ButtonDefaults.textButtonColors(), elevation: ButtonElevation? = null,
               border: BorderStroke? = null, contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
               interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.TextButton(onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, interactionSource, content)

/**
 * The capability badge shared by Tools and the Dashboard favourites: Offline, RX only or Sends. The words and tints are the
 * tool's own; the glyph is the Field Edition offline / rx / tx icon. It is a label, never animated (animation is for packets).
 */
@Composable
internal fun AirBadge(air: meshsurvey.core.toolkit.ToolCatalog.Air, fontSize: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier,
                      iconOnly: Boolean = false) {
    val (mark, id, color) = when (air) {
        meshsurvey.core.toolkit.ToolCatalog.Air.OFFLINE -> Triple("○", "offline", Pal.muted)
        meshsurvey.core.toolkit.ToolCatalog.Air.RX_ONLY -> Triple("◐", "rx", Pal.ok)
        meshsurvey.core.toolkit.ToolCatalog.Air.SENDS -> Triple("▲", "tx", Pal.warn)
    }
    if (iconOnly) {   // compact lists: the glyph alone, its words spoken by the screen reader and shown in the legend
        val d = Modifier.semantics { contentDescription = air.label }
        if (Field.on) FieldIcon(id, modifier.then(d), size = (fontSize.value + 6f).dp, tint = color)
        else androidx.compose.material3.Text(mark, modifier.then(d), fontSize = fontSize, color = color)
        return
    }
    androidx.compose.foundation.layout.Row(modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(3.dp)) {
        if (Field.on) FieldIcon(id, size = (fontSize.value + 3f).dp, tint = color)
        androidx.compose.material3.Text(if (Field.on) air.label else "$mark ${air.label}", fontSize = fontSize, color = color, softWrap = false)
    }
}
