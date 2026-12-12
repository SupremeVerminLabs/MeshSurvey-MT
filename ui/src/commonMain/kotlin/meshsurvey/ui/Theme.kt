package meshsurvey.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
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

/** Dark is the default; System follows the OS where the platform reports it (otherwise dark). */
enum class ThemeMode(val label: String) { DARK("Dark"), LIGHT("Light"), SYSTEM("System") }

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
    val dark = when (mode) { ThemeMode.DARK -> true; ThemeMode.LIGHT -> false; ThemeMode.SYSTEM -> systemDark }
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
