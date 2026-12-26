package meshsurvey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import meshsurvey.core.toolkit.BuildVariant
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

// ------------------------------------------------------------------ fonts

/** A font bundled with the app (Java resource under jvmShared/resources), or null when it can't be read. */
expect fun bundledFont(path: String, weight: FontWeight): Font?

/**
 * Field Edition type: Barlow Condensed for headings and equipment labels, IBM Plex Mono for readouts. Both are SIL Open
 * Font Licence fonts, shipped with their licence next to them. The stable app keeps the system fonts.
 */
object FieldFonts {
    val heading: FontFamily? by lazy { family("BarlowCondensed", listOf("Medium" to FontWeight.Medium, "SemiBold" to FontWeight.SemiBold, "Bold" to FontWeight.Bold)) }
    val mono: FontFamily? by lazy { family("IBMPlexMono", listOf("Regular" to FontWeight.Normal, "Medium" to FontWeight.Medium, "SemiBold" to FontWeight.SemiBold)) }
    private fun family(base: String, faces: List<Pair<String, FontWeight>>): FontFamily? =
        faces.mapNotNull { (n, w) -> runCatching { bundledFont("meshsurvey/fonts/$base-$n.ttf", w) }.getOrNull() }
            .takeIf { it.isNotEmpty() }?.let { FontFamily(it) }
}

/** Monospaced readouts: IBM Plex Mono, or the system monospace if the bundled font cannot be read. */
val MonoFamily: FontFamily get() = FieldFonts.mono ?: FontFamily.Monospace
/** Condensed industrial headings in the Field Edition; null in the stable app. */
val HeadingFamily: FontFamily? get() = if (BuildVariant.fieldEdition) FieldFonts.heading else null

// ------------------------------------------------------------------ theme personality

/** The Field Edition theme in use (null for the Classic themes): its colours, accents and surface texture. */
val LocalFieldColors = staticCompositionLocalOf<FieldColors?> { null }

/**
 * What makes each Field Edition theme its own, beyond the four colours the spec fixes: the receive and transmit accents,
 * a darker recessed fill for instrument panels, and a surface texture (Ranger: ribbed housing, Night: instrument grid,
 * Coyote: cast grain).
 */
enum class Texture { RIBS, GRID, GRAIN, FLAT }

data class FieldStyle(val rx: Color, val tx: Color, val inset: Color, val raised: Color, val texture: Texture, val glow: Color)

fun fieldStyle(c: FieldColors): FieldStyle = when (c.name) {
    // Astra's survey interface: flat rounded panels, no texture; receive accent is the theme's pale lime (dark green in sun)
    "Standard" -> FieldStyle(rx = AxStandard.accent, tx = AxStandard.warning, inset = AxStandard.canvas, raised = AxStandard.raised,
        texture = Texture.FLAT, glow = AxStandard.accent)
    "Bright sun" -> FieldStyle(rx = AxSun.accent, tx = AxSun.warning, inset = AxSun.raised, raised = AxSun.raised,
        texture = Texture.FLAT, glow = AxSun.accent)
    "Night" -> FieldStyle(rx = Color(0xFF8EF0B6), tx = Color(0xFFFFB86B), inset = Color(0xFF060C0B), raised = Color(0xFF16231F),
        texture = Texture.GRID, glow = Color(0xFF8EF0B6))
    "Coyote" -> FieldStyle(rx = Color(0xFF8FD8C6), tx = Color(0xFFFFAE5E), inset = Color(0xFF17140F), raised = Color(0xFF3A3229),
        texture = Texture.GRAIN, glow = Color(0xFFEFBA74))
    else -> FieldStyle(rx = Color(0xFFB6E36E), tx = Color(0xFFFFB347), inset = Color(0xFF0D100C), raised = Color(0xFF282E25),
        texture = Texture.RIBS, glow = Color(0xFFFFC26A))
}

/** Shorthand for the Field Edition's theme in composables (null in the Classic themes). */
object Field {
    val colors: FieldColors? @Composable get() = LocalFieldColors.current
    val style: FieldStyle? @Composable get() = LocalFieldColors.current?.let { remember(it) { fieldStyle(it) } }
    val on: Boolean @Composable get() = LocalFieldColors.current != null
}

private val tileCache = HashMap<String, ImageBitmap>()

/** A small, seamless texture tile, drawn once per theme and repeated across the surface. */
private fun textureTile(c: FieldColors, t: Texture): ImageBitmap = tileCache.getOrPut(c.name) {
    val n = 96
    val img = ImageBitmap(n, n)
    val cv = androidx.compose.ui.graphics.Canvas(img)
    val p = Paint()
    when (t) {
        Texture.RIBS -> {     // fine diagonal ribs, like a machined housing
            p.strokeWidth = 1f
            for (k in -n until n step 6) {
                p.color = c.text.copy(alpha = 0.028f); cv.drawLine(Offset(k.toFloat(), 0f), Offset((k + n).toFloat(), n.toFloat()), p)
                p.color = Color.Black.copy(alpha = 0.10f); cv.drawLine(Offset(k + 1f, 0f), Offset((k + n + 1).toFloat(), n.toFloat()), p)
            }
        }
        Texture.GRID -> {     // instrument grid: dots every 12 px, a faint line every 48
            for (x in 0 until n step 12) for (y in 0 until n step 12) {
                p.color = c.text.copy(alpha = if (x % 48 == 0 && y % 48 == 0) 0.10f else 0.045f)
                cv.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, p)
            }
        }
        Texture.FLAT -> {}
        Texture.GRAIN -> {    // cast-metal grain: scattered light and dark specks
            val r = Random(7)
            repeat(900) {
                val x = r.nextInt(n).toFloat(); val y = r.nextInt(n).toFloat()
                p.color = (if (r.nextBoolean()) c.text else Color.Black).copy(alpha = 0.02f + r.nextFloat() * 0.05f)
                cv.drawRect(x, y, x + 1f, y + 1f, p)
            }
        }
    }
    img
}

/**
 * The Field Edition backdrop: the theme's background, its texture and a soft vignette, as if lit from above. No effect
 * in the Classic themes.
 */
@Composable
fun Modifier.fieldBackdrop(): Modifier {
    val c = LocalFieldColors.current ?: return this
    val s = remember(c) { fieldStyle(c) }
    if (s.texture == Texture.FLAT) return this.drawBehind { drawRect(c.background) }
    val brush = remember(c) { ShaderBrush(ImageShader(textureTile(c, s.texture), TileMode.Repeated, TileMode.Repeated)) }
    return this.drawBehind {
        drawRect(c.background)
        drawRect(brush)
        drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.025f), Color.Transparent, Color.Black.copy(alpha = 0.22f))))
    }
}

/** Small L-shaped marks in a panel's corners, like the registration marks on a rack-mounted unit. */
fun DrawScope.cornerTicks(color: Color, len: Float = 7.dp.toPx(), w: Float = 1.2.dp.toPx(), inset: Float = 3.dp.toPx()) {
    val l = inset; val t = inset; val r = size.width - inset; val b = size.height - inset
    fun L(x: Float, y: Float, dx: Float, dy: Float) {
        drawLine(color, Offset(x, y), Offset(x + dx, y), w); drawLine(color, Offset(x, y), Offset(x, y + dy), w)
    }
    L(l, t, len, len); L(r, t, -len, len); L(l, b, len, -len); L(r, b, -len, -len)
}

/**
 * An instrument panel: recessed fill, a fine border, an accent line along the top and corner marks. Classic themes keep
 * their plain framed panel.
 */
@Composable
fun Modifier.fieldPanel(accent: Color? = null, ticks: Boolean = true): Modifier {
    val c = LocalFieldColors.current
    if (c == null) return this.drawBehind {
        drawRect(Color.Black.copy(alpha = 0.12f))
    }
    val s = remember(c) { fieldStyle(c) }
    if (s.texture == Texture.FLAT) {
        val ax = axTokens(c)
        val stroke = ax?.stroke?.copy(alpha = if (c.dark) 0.7f else 1f) ?: c.outline
        val w = (ax?.outlineWidth ?: 1f)
        return this.drawWithContent {
            val r = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx())
            drawRoundRect(c.panel, cornerRadius = r)
            drawContent()
            drawRoundRect(accent ?: stroke, cornerRadius = r, style = Stroke(w.dp.toPx()))
        }
    }
    val top = accent ?: s.rx
    return this.drawWithContent {
        drawRect(Brush.verticalGradient(listOf(lerp(c.panel, Color.White, 0.025f), c.panel.copy(alpha = 0.92f), lerp(c.panel, s.inset, 0.45f))))
        drawContent()
        drawRect(c.outline.copy(alpha = 0.42f), style = Stroke(1.dp.toPx()))
        drawRect(top, size = Size(size.width, 2.dp.toPx()))
        if (ticks) cornerTicks(c.outline.copy(alpha = 0.7f))
    }
}

/** A recessed well for readouts and graphs (darker than the panel around it, with an inner shadow along the top). */
@Composable
fun Modifier.fieldWell(): Modifier {
    val c = LocalFieldColors.current ?: return this.drawBehind { drawRect(Color.Black.copy(alpha = 0.18f)) }
    val s = remember(c) { fieldStyle(c) }
    if (s.texture == Texture.FLAT) return this.drawBehind {
        val r = androidx.compose.ui.geometry.CornerRadius(8.dp.toPx())
        drawRoundRect(s.raised, cornerRadius = r)
        drawRoundRect((axTokens(c)?.divider ?: c.outline), cornerRadius = r, style = Stroke(1.dp.toPx()))
    }
    return this.drawBehind {
        drawRect(s.inset)
        drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent), endY = 6.dp.toPx()))
        drawRect(c.outline.copy(alpha = 0.28f), style = Stroke(1.dp.toPx()))
    }
}

// ------------------------------------------------------------------ branding

/**
 * The Supreme Vermin Labs mark: a hexagon holding a ridge line under three short rays (a peak with a signal over it).
 */
@Composable
fun SvlMark(modifier: Modifier = Modifier.size(32.dp), color: Color = MaterialTheme.colorScheme.onSurface, accent: Color = Field.style?.rx ?: color) {
    Canvas(modifier) { drawSvlMark(color, accent) }
}

fun DrawScope.drawSvlMark(color: Color, accent: Color, progress: Float = 1f) {
    val w = size.minDimension; val cx = size.width / 2; val cy = size.height / 2
    val r = w * 0.47f; val sw = w * 0.055f
    val hex = Path().apply {
        for (i in 0..5) {
            val a = Math.toRadians(-90.0 + 60.0 * i)
            val p = Offset(cx + r * cos(a).toFloat(), cy + r * sin(a).toFloat())
            if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
        }
        close()
    }
    drawPath(hex, accent, alpha = progress.coerceIn(0f, 1f), style = Stroke(sw, join = StrokeJoin.Miter))
    val ridge = Path().apply {
        moveTo(cx - r * 0.62f, cy + r * 0.36f); lineTo(cx - r * 0.22f, cy - r * 0.10f); lineTo(cx - r * 0.02f, cy + r * 0.12f)
        lineTo(cx + r * 0.22f, cy - r * 0.22f); lineTo(cx + r * 0.62f, cy + r * 0.36f)
    }
    drawPath(ridge, color, alpha = ((progress - 0.25f) / 0.5f).coerceIn(0f, 1f), style = Stroke(sw, cap = StrokeCap.Square, join = StrokeJoin.Miter))
    val ra = ((progress - 0.55f) / 0.45f).coerceIn(0f, 1f)
    for (k in -1..1) {
        val a = Math.toRadians(-90.0 + 32.0 * k)
        val p0 = Offset(cx + r * 0.42f * cos(a).toFloat(), cy - r * 0.02f + r * 0.42f * sin(a).toFloat())
        val p1 = Offset(cx + r * 0.62f * cos(a).toFloat(), cy - r * 0.02f + r * 0.62f * sin(a).toFloat())
        drawLine(color, p0, p1, sw, StrokeCap.Square, alpha = ra)
    }
}

/** MESHSURVEY over SUPREME VERMIN LABS, beside the mark. */
@Composable
fun SvlWordmark(modifier: Modifier = Modifier, mark: Dp = 34.dp, small: Boolean = false) {
    val s = Field.style
    val fg = MaterialTheme.colorScheme.onSurface
    val acc = s?.rx ?: MaterialTheme.colorScheme.primary
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SvlMark(Modifier.size(mark), fg, acc)
        if (!small) Column {
            Text(buildAnnotatedString {
                append("MESH"); withStyle(SpanStyle(color = acc)) { append("SURVEY") }
            }, fontFamily = HeadingFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp, letterSpacing = 1.sp, color = fg, maxLines = 1,
                lineHeight = 22.sp)
            Text("SUPREME VERMIN LABS", fontFamily = MonoFamily, fontSize = 8.5.sp, letterSpacing = 2.2.sp, color = Pal.muted, maxLines = 1,
                lineHeight = 10.sp)
        }
    }
}

/** A status lamp colour lifted for a dark panel (chip colours are deep so white text reads on them). */
fun lampOf(c: Color): Color = lerp(c, Color.White, 0.32f)
