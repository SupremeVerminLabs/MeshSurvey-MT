package meshsurvey.ui.fieldviews

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import meshsurvey.core.sky.Skyline
import meshsurvey.core.sky.SolarWindow
import meshsurvey.core.sky.SunArc
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.imageio.ImageIO
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/** Solar Window on desktop for a foothills spot (UTC−8): a traced skyline with a tree line to the south-west, winter then summer. */
@OptIn(ExperimentalTestApi::class)
class SolarWindowRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun androidx.compose.ui.semantics.SemanticsNode.allText(): String =
        (config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + children.map { it.allText() }).joinToString(" ")
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString(" | ") { it.allText() }

    private val zone = ZoneOffset.ofHours(-8)
    private val hm = DateTimeFormatter.ofPattern("HH:mm").withZone(zone)
    private val dmy = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(zone)
    private val place = SolarPlace("Site S1", 38.9, -120.8)
    private fun day(iso: String): SolarDay {
        val s = Instant.parse(iso).toEpochMilli(); val e = s + 86_400_000L
        return SolarDay(dmy.format(Instant.ofEpochMilli(s)), s, e, SunArc.day(s, e, place.lat, place.lon))
    }
    private val winter = day("2026-12-21T08:00:00Z")
    private val summer = day("2026-06-21T07:00:00Z")
    // Trees up to 25° from south-west round to west, a low ridge elsewhere; north of east and west left unscanned.
    private val trace = (45..158).fold(Skyline(place.lat, place.lon, 1)) { t, b ->
        val az = Skyline.binCentre(b)
        t.with(az, if (az in 195.0..290.0) 25.0 else 6.0 + 2 * sin(az / 9))
    }
    private val year = SolarWindow.year((0 until 52).map { w -> val s = Instant.parse("2026-01-01T08:00:00Z").toEpochMilli() + w * 7 * 86_400_000L; s to s + 86_400_000L },
        place.lat, place.lon, trace)

    @Test fun winterThenSummerThenYear() = runDesktopComposeUiTest(width = 1280, height = 1400) {
        setContent {
            SolarWindowContent(place, winter, summer, trace, year, { s -> SolarDay(dmy.format(Instant.ofEpochMilli(s)), s, s + 86_400_000L, SunArc.day(s, s + 86_400_000L, place.lat, place.lon)) },
                { hm.format(Instant.ofEpochMilli(it)) }, { dmy.format(Instant.ofEpochMilli(it)) }, reducedMotion = true,
                onMark = { _, _ -> }, onClear = {}, onUndo = null, onSave = null, message = null, onClose = {}, modifier = Modifier.fillMaxSize())
        }
        waitForIdle()
        val w = text("sw.readout")
        println("SOLAR winter: $w strip=${onAllNodesWithTag("sw.strip").fetchSemanticsNodes().map { it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } }}")
        assertTrue("Potential direct sun · winter" in w && " h " in w, w)
        assertTrue("Not a charge or uptime estimate" in w, w)
        ImageIO.write(onNodeWithTag("sw").captureToImage().toAwtImage(), "png", File(out, "solar-window-winter.png"))
        onNodeWithTag("sw.opt.summer").performClick(); waitForIdle()
        val s = text("sw.readout")
        println("SOLAR summer: $s year=${text("sw.yeartext")}")
        assertTrue("summer" in s, s)
        ImageIO.write(onNodeWithTag("sw").captureToImage().toAwtImage(), "png", File(out, "solar-window-summer.png"))
        assertTrue("Best week" in text("sw.yeartext"))
        onNodeWithTag("sw.opt.year").performClick(); waitForIdle()
        assertTrue("Through the year" in text("sw.opt.year"))
    }

    @Test fun phoneWithoutASkyline() = runDesktopComposeUiTest(width = 400, height = 1800) {
        setContent {
            SolarWindowContent(place, winter, summer, null, null, { winter }, { hm.format(Instant.ofEpochMilli(it)) }, { dmy.format(Instant.ofEpochMilli(it)) },
                reducedMotion = true, onMark = { _, _ -> }, onClear = {}, onUndo = null, onSave = null, message = null, onClose = {}, modifier = Modifier.fillMaxSize())
        }
        waitForIdle()
        assertTrue("flat horizon is assumed" in text("sw.readout"), text("sw.readout"))
        assertTrue("none recorded" in text("sw.skyline"))
        ImageIO.write(onNodeWithTag("sw").captureToImage().toAwtImage(), "png", File(out, "solar-window-phone-flat.png"))
    }
}
