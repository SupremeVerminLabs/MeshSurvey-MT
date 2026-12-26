package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup

/** Line icons for the map's controls, drawn like the bottom tabs' icons (no icon library). */
enum class MapIcon { LAYERS, FILTER, CENTER, LOCK, FIT, INFO, GEAR, NORTH, CUBE, MORE }

@Composable
fun MapIconGlyph(icon: MapIcon, color: Color, modifier: Modifier = Modifier.size(22.dp)) {
    // Astra's interface: its line icons (the north needle keeps Vermin's drawing, which turns with the map)
    if (Ax.on && icon != MapIcon.NORTH) {
        val id = when (icon) {
            MapIcon.LAYERS -> "layers"; MapIcon.FILTER -> "filter"; MapIcon.CENTER -> "aim"; MapIcon.LOCK -> "lock"; MapIcon.FIT -> "expand"
            MapIcon.INFO -> "info"; MapIcon.GEAR -> "settings"; MapIcon.CUBE -> "cube"; MapIcon.MORE -> "more"; MapIcon.NORTH -> "up"
        }
        AxIcons.vector(id)?.let { androidx.compose.material3.Icon(it, null, modifier, tint = color); return }
    }
    // Field Edition: Vermin's vector for this control. The caller's modifier (size, bearing rotation) is used as given.
    if (Field.on) {
        val id = when (icon) {
            MapIcon.LAYERS -> "map-layers"; MapIcon.FILTER -> "map-filter"; MapIcon.CENTER -> "map-center"; MapIcon.LOCK -> "map-hold"
            MapIcon.FIT -> "map-fit"; MapIcon.INFO -> "map-legend"; MapIcon.GEAR -> "settings"; MapIcon.NORTH -> "map-north"
            MapIcon.CUBE -> "map-3d"; MapIcon.MORE -> "map-more"
        }
        FieldIcons.vector(id)?.let { androidx.compose.material3.Icon(it, null, modifier, tint = color); return }
    }
    Canvas(modifier) {
        val w = size.width; val h = size.height; val sw = w * 0.09f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round)
        fun line(x0: Float, y0: Float, x1: Float, y1: Float) =
            drawLine(color, Offset(x0 * w, y0 * h), Offset(x1 * w, y1 * h), strokeWidth = sw, cap = StrokeCap.Round)
        fun poly(vararg p: Float, closed: Boolean = true) = drawPath(Path().apply {
            moveTo(p[0] * w, p[1] * h); var i = 2; while (i < p.size) { lineTo(p[i] * w, p[i + 1] * h); i += 2 }; if (closed) close()
        }, color, style = stroke)
        when (icon) {
            MapIcon.LAYERS -> { // two stacked sheets
                poly(0.5f, 0.14f, 0.92f, 0.36f, 0.5f, 0.58f, 0.08f, 0.36f)
                poly(0.08f, 0.6f, 0.5f, 0.82f, 0.92f, 0.6f, closed = false)
            }
            MapIcon.FILTER -> poly(0.08f, 0.16f, 0.92f, 0.16f, 0.6f, 0.52f, 0.6f, 0.86f, 0.4f, 0.76f, 0.4f, 0.52f) // funnel
            MapIcon.CENTER -> { // crosshair with a dot
                drawCircle(color, w * 0.3f, center, style = stroke); drawCircle(color, w * 0.09f, center)
                line(0.5f, 0.04f, 0.5f, 0.2f); line(0.5f, 0.8f, 0.5f, 0.96f); line(0.04f, 0.5f, 0.2f, 0.5f); line(0.8f, 0.5f, 0.96f, 0.5f)
            }
            MapIcon.LOCK -> {
                drawRoundRect(color, Offset(0.18f * w, 0.46f * h), Size(0.64f * w, 0.44f * h),
                    androidx.compose.ui.geometry.CornerRadius(w * 0.06f), style = stroke)
                drawArc(color, 180f, 180f, false, Offset(0.3f * w, 0.14f * h), Size(0.4f * w, 0.5f * h), style = stroke)
                drawCircle(color, w * 0.06f, Offset(0.5f * w, 0.68f * h))
            }
            MapIcon.FIT -> { // four corners
                line(0.1f, 0.34f, 0.1f, 0.1f); line(0.1f, 0.1f, 0.34f, 0.1f); line(0.66f, 0.1f, 0.9f, 0.1f); line(0.9f, 0.1f, 0.9f, 0.34f)
                line(0.9f, 0.66f, 0.9f, 0.9f); line(0.9f, 0.9f, 0.66f, 0.9f); line(0.34f, 0.9f, 0.1f, 0.9f); line(0.1f, 0.9f, 0.1f, 0.66f)
            }
            MapIcon.INFO -> {
                drawCircle(color, w * 0.42f, center, style = stroke)
                drawCircle(color, w * 0.055f, Offset(0.5f * w, 0.3f * h)); line(0.5f, 0.46f, 0.5f, 0.74f)
            }
            MapIcon.NORTH -> { // compass needle: filled north half, outlined south half, N above
                val north = Path().apply { moveTo(0.5f * w, 0.16f * h); lineTo(0.66f * w, 0.56f * h); lineTo(0.34f * w, 0.56f * h); close() }
                drawPath(north, color)
                poly(0.34f, 0.56f, 0.66f, 0.56f, 0.5f, 0.94f)
                drawCircle(color, w * 0.045f, Offset(0.5f * w, 0.06f * h))
            }
            MapIcon.CUBE -> { // a block with a hill on top: the 3D view
                poly(0.5f, 0.12f, 0.9f, 0.32f, 0.5f, 0.52f, 0.1f, 0.32f)
                poly(0.1f, 0.32f, 0.1f, 0.7f, 0.5f, 0.9f, 0.9f, 0.7f, 0.9f, 0.32f, closed = false)
                line(0.5f, 0.52f, 0.5f, 0.9f)
            }
            MapIcon.MORE -> for (y in listOf(0.22f, 0.5f, 0.78f)) drawCircle(color, w * 0.08f, Offset(0.5f * w, y * h)) // three dots
            MapIcon.GEAR -> {
                drawCircle(color, w * 0.15f, center, style = stroke)
                drawCircle(color, w * 0.3f, center, style = stroke)
                for (i in 0 until 8) {
                    val a = i * kotlin.math.PI / 4; val c = kotlin.math.cos(a).toFloat(); val s = kotlin.math.sin(a).toFloat()
                    line(0.5f + 0.3f * c, 0.5f + 0.3f * s, 0.5f + 0.44f * c, 0.5f + 0.44f * s)
                }
            }
        }
    }
}

/**
 * A round 48 dp map button showing a line icon. [on] fills it with the accent colour. A long press shows its name (or runs
 * [onLongClick] when given), so an icon is never a mystery. [badge] adds a small count.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MapIconButton(icon: MapIcon, name: String, on: Boolean = false, badge: Int = 0, onLongClick: (() -> Unit)? = null,
                  /** Turns the icon (degrees clockwise), e.g. the north needle on a heading-up map. */
                  iconRotation: Float = 0f, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val field = Field.on
    val ax = Ax.t
    // Field look: a square, cut-corner key on a dark recessed face, lit edge when on (like a switch on rugged gear).
    // Astra: a rounded key on the panel colour with the theme's stroke; on = selected surface with an accent edge.
    val shape = if (ax != null) RoundedCornerShape(10.dp) else if (field) androidx.compose.foundation.shape.CutCornerShape(topStart = 8.dp) else CircleShape
    val bg = if (ax != null) (if (on) ax.selectedSurface else ax.panel.copy(alpha = 0.95f))
        else if (field) (if (on) cs.primary.copy(alpha = 0.9f) else Color.Black.copy(alpha = 0.62f))
        else if (on) cs.primary else cs.secondaryContainer.copy(alpha = 0.92f)
    val fg = if (ax != null) (if (on) ax.accent else ax.text)
        else if (field) (if (on) cs.onPrimary else cs.primary) else if (on) cs.onPrimary else cs.onSecondaryContainer
    var tip by remember { mutableStateOf(false) }
    val up = with(androidx.compose.ui.platform.LocalDensity.current) { (Dimens.touch + 6.dp).roundToPx() }
    LaunchedEffect(tip) { if (tip) { kotlinx.coroutines.delay(1500); tip = false } }
    Box(Modifier.size(Dimens.touch).background(bg, shape)
        .then(if (ax != null) Modifier.border(ax.outlineWidth.dp, if (on) ax.accent else ax.stroke, shape)
            else if (field) Modifier.border(1.dp, if (on) cs.primary else cs.primary.copy(alpha = 0.35f), shape) else Modifier)
        .combinedClickable(onClick = onClick, onLongClick = { onLongClick?.invoke() ?: run { tip = true } })
        .semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
        MapIconGlyph(icon, fg, Modifier.size(22.dp).rotate(iconRotation))
        if (badge > 0) Text("$badge", fontSize = 10.sp, color = cs.onPrimary,
            modifier = Modifier.align(Alignment.TopEnd).background(cs.primary, CircleShape).border(1.dp, bg, CircleShape).padding(horizontal = 4.dp))
        if (tip) Popup(alignment = Alignment.TopCenter, offset = IntOffset(0, -up)) {
            Text(name, fontSize = 12.sp, color = Pal.onOverlay,
                modifier = Modifier.background(Pal.overlay, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
        }
    }
}

/**
 * Field Edition map key: a dark recessed key with a fine primary border and a cut corner, a condensed label, and an LED that
 * lights while its mode is on. [wide] keys share one width so the column lines up.
 */
@Composable
fun FieldMapKey(label: String, name: String, on: Boolean = false, icon: MapIcon? = null, iconRotation: Float = 0f, wide: Boolean = false,
                fieldIcon: String? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = androidx.compose.foundation.shape.CutCornerShape(topStart = 8.dp)
    val fg = if (on) cs.primary else cs.onSurface
    Row(Modifier.then(if (wide) Modifier.width(132.dp) else Modifier.width(64.dp)).heightIn(min = 40.dp)
        .background(if (on) cs.primary.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.66f), shape)
        .border(1.dp, if (on) cs.primary else cs.primary.copy(alpha = 0.35f), shape)
        .clickable(onClick = onClick).semantics { contentDescription = name }.padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, if (wide) Alignment.Start else Alignment.CenterHorizontally)) {
        if (icon != null) MapIconGlyph(icon, fg, Modifier.size(18.dp).rotate(iconRotation))
        else if (fieldIcon != null) FieldIcon(fieldIcon, size = if (wide) 18.dp else 22.dp, tint = fg)
        if (!wide && fieldIcon != null && label.isBlank()) return@Row
        Text(label.uppercase(), style = Condensed, fontSize = if (wide) 14.sp else 22.sp, letterSpacing = 1.sp, color = fg, maxLines = 1,
            modifier = if (wide) Modifier.weight(1f) else Modifier)
        if (wide && on) Led(cs.primary, 8.dp)
    }
}

/**
 * Phone map key with a word beside its icon (Layers, Filters): the same face as [MapIconButton], 48 dp tall, so the top row
 * reads at a glance (phone redesign, Astra pack 14). [badge] adds a small count.
 */
@Composable
fun MapLabelKey(icon: MapIcon, label: String, name: String, on: Boolean = false, badge: Int = 0, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val field = Field.on
    val shape = if (field) androidx.compose.foundation.shape.CutCornerShape(topStart = 8.dp) else RoundedCornerShape(24.dp)
    val bg = if (field) (if (on) cs.primary.copy(alpha = 0.9f) else Color.Black.copy(alpha = 0.62f))
        else if (on) cs.primary else cs.secondaryContainer.copy(alpha = 0.92f)
    val fg = if (field) (if (on) cs.onPrimary else cs.primary) else if (on) cs.onPrimary else cs.onSecondaryContainer
    androidx.compose.foundation.layout.Row(modifier.heightIn(min = Dimens.touch).background(bg, shape)
        .then(if (field) Modifier.border(1.dp, if (on) cs.primary else cs.primary.copy(alpha = 0.35f), shape) else Modifier)
        .clickable(onClick = onClick).semantics { contentDescription = name }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MapIconGlyph(icon, fg, Modifier.size(20.dp))
        Text(if (field) label.uppercase() else label, style = if (field) Condensed else androidx.compose.ui.text.TextStyle.Default,
            fontSize = if (field) 16.sp else 14.sp, letterSpacing = if (field) 1.sp else 0.sp, color = fg, maxLines = 1)
        if (badge > 0) Text("$badge", fontSize = 10.sp, color = cs.onPrimary,
            modifier = Modifier.background(cs.primary, CircleShape).padding(horizontal = 5.dp))
    }
}
