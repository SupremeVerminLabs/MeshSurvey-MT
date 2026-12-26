package meshsurvey.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.pow

/** Spacing and size tokens for the phone layout (Android): page gutters, touch targets, gaps. */
object Dimens {
    val gutter = 16.dp
    val touch = 48.dp
    val gap = 8.dp
    val section = 16.dp
    val corner = 12.dp
}

/** Ordinary row text 14–16 sp, titles 16–20 sp, small metadata 12 sp: one scale for every screen. */
val AppTypography = androidx.compose.material3.Typography(
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
)

/**
 * Classic themes (Dark, Light, System) are the stable app's. The Field Edition themes (Ranger, Night, Coyote) exist only
 * in the pre-alpha toolkit build, where Ranger is the default; Classic stays one tap away in Settings > Appearance.
 * System follows the OS where the platform reports it (otherwise dark). Every Field Edition theme is dark.
 */
enum class ThemeMode(val label: String, val fieldEdition: Boolean = false) {
    DARK("Dark"), LIGHT("Light"), SYSTEM("System"),
    RANGER("Ranger", true), NIGHT("Night", true), COYOTE("Coyote", true),
    /** Astra's MeshSurvey-MT field survey interface (Dec 26 pack): olive panels with pale lime actions. */
    STANDARD("Standard", true),
    /** The same interface for direct sunlight: ivory ground, white panels, dark text, heavier type, stronger edges. */
    SUN("Bright sun", true);

    fun isDark(systemDark: Boolean): Boolean = when (this) { LIGHT, SUN -> false; SYSTEM -> systemDark; else -> true }

    companion object {
        val classic: List<ThemeMode> get() = entries.filter { !it.fieldEdition }
        val field: List<ThemeMode> get() = entries.filter { it.fieldEdition }
        fun default(toolkit: Boolean): ThemeMode = if (toolkit) STANDARD else DARK
        /** A stored name; Field Edition names fall back to the default outside the toolkit build. */
        fun restore(stored: String?, toolkit: Boolean): ThemeMode =
            entries.firstOrNull { it.name == stored }?.takeIf { toolkit || !it.fieldEdition } ?: default(toolkit)
    }
}

/**
 * The four colours the Field Edition spec fixes for a theme, plus the derived ones. Map meaning colours (mint added reach,
 * blue origin only, gold overlap, signal scales) are not here: they are the same in every theme.
 */
data class FieldColors(
    val name: String, val background: Color, val panel: Color, val text: Color, val selection: Color,
    val onSelection: Color, val muted: Color, val warn: Color, val ok: Color, val bad: Color,
    val banner: Color, val onBanner: Color, val outline: Color,
    /** False for the one light Field theme (Bright sun). */
    val dark: Boolean = true,
)

val RangerColors = FieldColors("Ranger", Color(0xFF141812), Color(0xFF20251E), Color(0xFFF1F1DF), Color(0xFFFFC26A),
    onSelection = Color(0xFF1E1606), muted = Color(0xFFB8BCA6), warn = Color(0xFFF4D35E), ok = Color(0xFF9AE07A),
    bad = Color(0xFFFF9E8C), banner = Color(0xFF4A3510), onBanner = Color(0xFFFFE2B0), outline = Color(0xFF8E927C))
val NightColors = FieldColors("Night", Color(0xFF08100F), Color(0xFF111C1A), Color(0xFFE1F6E7), Color(0xFF9AF0BB),
    onSelection = Color(0xFF062012), muted = Color(0xFFA6BFB1), warn = Color(0xFFF4D35E), ok = Color(0xFFC2EE7E),
    bad = Color(0xFFFF9E9E), banner = Color(0xFF3A2F0E), onBanner = Color(0xFFFBE7B5), outline = Color(0xFF7D948A))
val CoyoteColors = FieldColors("Coyote", Color(0xFF211E19), Color(0xFF322C24), Color(0xFFFFF1D5), Color(0xFFEFBA74),
    onSelection = Color(0xFF2A1A06), muted = Color(0xFFD2C4AA), warn = Color(0xFFF7D766), ok = Color(0xFFAEE58A),
    bad = Color(0xFFFFA593), banner = Color(0xFF4E3812), onBanner = Color(0xFFFFE6BC), outline = Color(0xFF9C8F7A))

val StandardColors = FieldColors("Standard", AxStandard.canvas, AxStandard.panel, AxStandard.text, AxStandard.primaryFill,
    onSelection = AxStandard.primaryText, muted = AxStandard.secondary, warn = AxStandard.warning, ok = Color(0xFF9CEA79),
    bad = AxStandard.alertText, banner = AxStandard.warningSurface, onBanner = AxStandard.warning, outline = AxStandard.stroke)
val SunColors = FieldColors("Bright sun", AxSun.canvas, AxSun.panel, AxSun.text, AxSun.primaryFill,
    onSelection = AxSun.primaryText, muted = AxSun.secondary, warn = AxSun.warning, ok = AxSun.accent,
    bad = AxSun.alertText, banner = AxSun.warningSurface, onBanner = AxSun.warning, outline = AxSun.stroke, dark = false)

fun fieldColors(mode: ThemeMode): FieldColors? = when (mode) {
    ThemeMode.RANGER -> RangerColors; ThemeMode.NIGHT -> NightColors; ThemeMode.COYOTE -> CoyoteColors
    ThemeMode.STANDARD -> StandardColors; ThemeMode.SUN -> SunColors; else -> null
}

fun fieldPalette(c: FieldColors): Palette {
    val ax = axTokens(c)
    return Palette(
        dark = c.dark, muted = c.muted, warn = c.warn, ok = c.ok, bad = c.bad,
        overlay = c.panel.copy(alpha = 0.94f), onOverlay = c.text, highlight = ax?.selectedSurface ?: c.selection.copy(alpha = 0.22f),
        divider = ax?.divider ?: c.text.copy(alpha = 0.14f), banner = c.banner, onBanner = c.onBanner, bar = ax?.strip ?: c.panel, onBar = c.text,
    )
}

/** WCAG contrast ratio between two opaque colours (1..21). */
fun contrastRatio(a: Color, b: Color): Float {
    fun ch(c: Float) = if (c <= 0.03928f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    fun lum(c: Color) = 0.2126f * ch(c.red) + 0.7152f * ch(c.green) + 0.0722f * ch(c.blue)
    val x = lum(a); val y = lum(b)
    return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
}

/** Field Edition controls: squared, small radii, so pressed and selected states read as hard edges. */
val FieldShapes = androidx.compose.material3.Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(2.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(3.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
)

/** Same sizes as [AppTypography]; digits are tabular so signal, bearings and coordinates line up. */
val FieldTypography = AppTypography.let { t ->
    fun TextStyle.tab() = copy(fontFeatureSettings = "tnum")
    t.copy(titleLarge = t.titleLarge.tab().copy(fontWeight = FontWeight.Bold), titleMedium = t.titleMedium.tab().copy(fontWeight = FontWeight.Bold),
        titleSmall = t.titleSmall.tab(), bodyLarge = t.bodyLarge.tab(), bodyMedium = t.bodyMedium.tab(), bodySmall = t.bodySmall.tab(),
        labelLarge = t.labelLarge.tab(), labelMedium = t.labelMedium.tab(), labelSmall = t.labelSmall.tab())
}

/** [FieldTypography] with the bundled condensed face on titles and button labels, and the mono face on small labels. */
val fieldTypographyWithFonts by lazy {
    val h = HeadingFamily ?: return@lazy FieldTypography
    val t = FieldTypography
    fun TextStyle.head(size: Float, ls: Float = 0.5f) = copy(fontFamily = h, fontWeight = FontWeight.SemiBold, fontSize = size.sp, letterSpacing = ls.sp)
    t.copy(titleLarge = t.titleLarge.head(24f), titleMedium = t.titleMedium.head(19f), titleSmall = t.titleSmall.head(16f),
        labelLarge = t.labelLarge.head(16f, 0.8f))
}

/**
 * Semantic colours for text and panels that Material's scheme does not cover. Every text colour here keeps at least
 * 4.5:1 contrast (WCAG AA) against the surface it is used on in its theme.
 */
data class Palette(
    val dark: Boolean,
    /** Secondary text (notes, captions). */
    val muted: Color,
    /** Warnings and "limited" findings. */
    val warn: Color,
    val ok: Color,
    val bad: Color,
    /** Floating panels over the map (legend, summary). */
    val overlay: Color,
    val onOverlay: Color,
    /** Highlighted row (selected item). */
    val highlight: Color,
    val divider: Color,
    /** Background of the temporary-preset banner and its text. */
    val banner: Color,
    val onBanner: Color,
    /** Top bar. */
    val bar: Color,
    val onBar: Color,
)

val DarkPalette = Palette(
    dark = true, muted = Color(0xFFBDB6A8), warn = Color(0xFFFFCC66), ok = Color(0xFF8FE36A), bad = Color(0xFFFF9A9A),
    overlay = Color(0xEE1C1D19), onOverlay = Color(0xFFEDE8DE), highlight = Color(0x33D4B483), divider = Color(0x22FFFFFF),
    banner = Color(0xFF4A3410), onBanner = Color(0xFFFFE3B3), bar = Color(0xFF2B2519), onBar = Color(0xFFF5EBDC),
)

val LightPalette = Palette(
    dark = false, muted = Color(0xFF4A5560), warn = Color(0xFF7A5300), ok = Color(0xFF1E6B22), bad = Color(0xFFB3261E),
    overlay = Color(0xF2FFFFFF), onOverlay = Color(0xFF1B1F23), highlight = Color(0x1A6E5532), divider = Color(0x1A000000),
    banner = Color(0xFFFFF3E0), onBanner = Color(0xFF3E2A00), bar = Color(0xFF5C4A30), onBar = Color(0xFFFFFFFF),
)

val LocalPalette = staticCompositionLocalOf { DarkPalette }

/** Shorthand for the current palette inside composables. */
object Pal {
    val muted: Color @Composable get() = LocalPalette.current.muted
    val warn: Color @Composable get() = LocalPalette.current.warn
    val ok: Color @Composable get() = LocalPalette.current.ok
    val bad: Color @Composable get() = LocalPalette.current.bad
    val overlay: Color @Composable get() = LocalPalette.current.overlay
    val onOverlay: Color @Composable get() = LocalPalette.current.onOverlay
    val highlight: Color @Composable get() = LocalPalette.current.highlight
    val divider: Color @Composable get() = LocalPalette.current.divider
    val dark: Boolean @Composable get() = LocalPalette.current.dark
}

/** Chip/badge backgrounds (white text on them keeps ≥ 4.5:1 in both themes). */
object ChipColors {
    val good = Color(0xFF2E7D32)
    val busy = Color(0xFFA14A00)
    val bad = Color(0xFFC62828)
    val idle = Color(0xFF5F6368)
    /** A typed-in, fixed position (stationary receiver): blue, so it is not mistaken for a live GPS fix. */
    val fixed = Color(0xFF1565C0)
    val alarm = Color(0xFFB71C1C)
}

/** Text colour that stays readable on [bg] (black on light fills such as amber, white on dark ones). */
fun readableOn(bg: Color): Color {
    fun ch(c: Float) = if (c <= 0.03928f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    val l = 0.2126f * ch(bg.red) + 0.7152f * ch(bg.green) + 0.0722f * ch(bg.blue)
    return if (l > 0.2f) Color(0xFF111111) else Color.White
}

@Composable
fun MeshSurveyTheme(mode: ThemeMode, systemDark: Boolean, content: @Composable () -> Unit) {
    fieldColors(mode)?.let { c ->
        val ax = axTokens(c)
        val container = ax?.selectedSurface ?: c.selection.copy(alpha = 0.28f).compositeOver(c.panel)
        val raised = ax?.raised ?: c.panel
        val scheme = if (c.dark) darkColorScheme(
            primary = c.selection, onPrimary = c.onSelection, secondary = c.ok, onSecondary = c.background,
            background = c.background, surface = c.background, onSurface = c.text, onBackground = c.text,
            surfaceVariant = c.panel, onSurfaceVariant = c.muted, outline = c.outline, outlineVariant = ax?.divider ?: c.outline,
            surfaceContainerLowest = c.background, surfaceContainerLow = c.background, surfaceContainer = c.panel,
            surfaceContainerHigh = raised, surfaceContainerHighest = raised,
            primaryContainer = container, onPrimaryContainer = c.text,
            secondaryContainer = container, onSecondaryContainer = c.text,
            error = ax?.alertText ?: c.bad, errorContainer = ax?.stopFill ?: c.bad, onErrorContainer = ax?.stopText ?: c.background,
        ) else lightColorScheme(
            primary = c.selection, onPrimary = c.onSelection, secondary = c.ok, onSecondary = c.background,
            background = c.background, surface = c.background, onSurface = c.text, onBackground = c.text,
            surfaceVariant = raised, onSurfaceVariant = c.muted, outline = c.outline, outlineVariant = ax?.divider ?: c.outline,
            surfaceContainerLowest = c.panel, surfaceContainerLow = c.background, surfaceContainer = c.panel,
            surfaceContainerHigh = raised, surfaceContainerHighest = raised,
            primaryContainer = container, onPrimaryContainer = c.text,
            secondaryContainer = container, onSecondaryContainer = c.text,
            error = ax?.alertText ?: c.bad, errorContainer = ax?.stopFill ?: c.bad, onErrorContainer = ax?.stopText ?: c.background,
        )
        CompositionLocalProvider(LocalPalette provides fieldPalette(c), LocalFieldColors provides c, LocalAx provides ax) {
            MaterialTheme(colorScheme = scheme, typography = if (ax != null) axTypography(ax) else fieldTypographyWithFonts,
                shapes = if (ax != null) AxShapes else FieldShapes, content = content)
        }
        return
    }
    val dark = mode.isDark(systemDark)
    val scheme = if (dark) darkColorScheme(
        // Flat Dark Earth tan on near-black, with signal green for "good" (matches the app icon)
        primary = Color(0xFFD4B483), onPrimary = Color(0xFF2A1F0F), secondary = Color(0xFF8FE36A), onSecondary = Color(0xFF10210A),
        background = Color(0xFF0F1211), surface = Color(0xFF0F1211), onSurface = Color(0xFFE8E4DC), onBackground = Color(0xFFE8E4DC),
        surfaceVariant = Color(0xFF2B2A25), onSurfaceVariant = Color(0xFFCFC8BA), outline = Color(0xFF8C8577),
        surfaceContainer = Color(0xFF181A17), surfaceContainerHigh = Color(0xFF20221E), surfaceContainerHighest = Color(0xFF292A25),
        surfaceContainerLow = Color(0xFF141614), secondaryContainer = Color(0xFF3D3424), onSecondaryContainer = Color(0xFFF3E6CF),
        primaryContainer = Color(0xFF4A3D27), onPrimaryContainer = Color(0xFFF3E6CF),
    ) else lightColorScheme(primary = Color(0xFF6E5532), onPrimary = Color.White, secondary = Color(0xFF2E7D32),
        secondaryContainer = Color(0xFFEFE3CC), onSecondaryContainer = Color(0xFF2A1F0F), primaryContainer = Color(0xFFEFE3CC))
    CompositionLocalProvider(LocalPalette provides if (dark) DarkPalette else LightPalette) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, content = content)
    }
}
