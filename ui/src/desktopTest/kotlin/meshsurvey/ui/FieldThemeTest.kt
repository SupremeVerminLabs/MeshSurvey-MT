package meshsurvey.ui

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FieldThemeTest {
    @Test fun specColoursAreTheOnesTheHandoffFixes() {
        assertEquals(Color(0xFF141812), RangerColors.background); assertEquals(Color(0xFF20251E), RangerColors.panel)
        assertEquals(Color(0xFFF1F1DF), RangerColors.text); assertEquals(Color(0xFFFFC26A), RangerColors.selection)
        assertEquals(Color(0xFF08100F), NightColors.background); assertEquals(Color(0xFF111C1A), NightColors.panel)
        assertEquals(Color(0xFFE1F6E7), NightColors.text); assertEquals(Color(0xFF9AF0BB), NightColors.selection)
        assertEquals(Color(0xFF211E19), CoyoteColors.background); assertEquals(Color(0xFF322C24), CoyoteColors.panel)
        assertEquals(Color(0xFFFFF1D5), CoyoteColors.text); assertEquals(Color(0xFFEFBA74), CoyoteColors.selection)
    }

    @Test fun everyTextColourStaysReadableOnBothSurfaces() {
        for (c in listOf(RangerColors, NightColors, CoyoteColors, StandardColors, SunColors)) {
            for ((what, fg) in listOf("text" to c.text, "selection" to c.selection, "muted" to c.muted, "warn" to c.warn,
                    "ok" to c.ok, "bad" to c.bad)) {
                for ((on, bg) in listOf("background" to c.background, "panel" to c.panel)) {
                    val r = contrastRatio(fg, bg)
                    assertTrue(r >= 4.5f, "${c.name} $what on $on is ${"%.2f".format(r)}:1")
                }
            }
            assertTrue(contrastRatio(c.onSelection, c.selection) >= 4.5f, "${c.name} text on the selection colour")
            assertTrue(contrastRatio(c.onBanner, c.banner) >= 4.5f, "${c.name} banner text")
        }
    }

    @Test fun fieldThemesOnlyRestoreInTheToolkitBuild() {
        assertEquals(ThemeMode.STANDARD, ThemeMode.restore(null, toolkit = true))
        assertEquals(ThemeMode.DARK, ThemeMode.restore(null, toolkit = false))
        assertEquals(ThemeMode.COYOTE, ThemeMode.restore("COYOTE", toolkit = true))
        assertEquals(ThemeMode.DARK, ThemeMode.restore("COYOTE", toolkit = false))   // stable never shows a pre-alpha theme
        assertEquals(ThemeMode.LIGHT, ThemeMode.restore("LIGHT", toolkit = true))    // Classic stays available
        assertEquals(ThemeMode.STANDARD, ThemeMode.restore("nonsense", toolkit = true))
        assertTrue(ThemeMode.field.filter { it != ThemeMode.SUN }.all { it.isDark(systemDark = false) })
        assertTrue(!ThemeMode.SUN.isDark(systemDark = true))   // Bright sun is the one light Field theme
        assertEquals(listOf(ThemeMode.DARK, ThemeMode.LIGHT, ThemeMode.SYSTEM), ThemeMode.classic)
    }
}
