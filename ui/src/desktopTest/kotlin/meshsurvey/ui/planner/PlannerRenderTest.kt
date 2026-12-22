package meshsurvey.ui.planner

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import meshsurvey.core.plan.RoutePoint
import meshsurvey.core.planner.AreaGrid
import meshsurvey.core.planner.PlannerArea
import meshsurvey.core.planner.PlannerTarget
import meshsurvey.core.view3d.LocalFrame
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PlannerRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun SemanticsNode.allText(): String =
        (config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + children.map { it.allText() }).joinToString(" ")
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString(" | ") { it.allText() }

    /** Made-up foothills: a ridge running north-south with a saddle, and a valley to the east. */
    private fun state(): PlannerState {
        val lat = 38.9; val lon = -120.8
        val frame = LocalFrame(lat, lon)
        val st = PlannerState(null)
        val half = 4_000.0
        st.grid = AreaGrid.sample(frame, 56, half) { la, lo ->
            val x = frame.x(lo); val y = frame.y(la)
            600 + 260 * exp(-(x * x) / (2 * 500.0 * 500.0)) * (0.6 + 0.4 * cos(y / 1_300.0)) - 80 * exp(-((x - 2_300) * (x - 2_300)) / (2 * 700.0 * 700.0))
        }
        st.terrainNote = ""
        st.setRoute(listOf(RoutePoint(lat - 0.02, frame.lon(-2_800.0)), RoutePoint(lat, frame.lon(-600.0)), RoutePoint(lat + 0.02, frame.lon(2_600.0))), "Ridge road")
        st.area = PlannerArea.Spec(lat, lon, half, false)
        st.locked = listOf(PlannerTarget("r", "Valley repeater", lat + 0.005, frame.lon(2_400.0), 6.0))
        st.f = 0.3f
        return st
    }

    @Test fun surfaceVolumeAndWireframeShowPredictedCoverage() = runDesktopComposeUiTest(width = 1280, height = 820) {
        val st = state()
        setContent { PlannerBody(st, {}, Modifier.fillMaxSize()) }
        waitUntil(timeoutMillis = 30_000) { text("planner.area").contains("km²") && text("planner.link").contains("dB") }
        println("PLANNER: ${text("planner.area")} / ${text("planner.quality")} / ${text("planner.link")}")
        assertTrue("km²" in text("planner.area"), text("planner.area"))
        assertTrue("PREDICTED" in text("planner.inspector"))
        assertTrue("Valley repeater" in text("planner.link"), text("planner.link"))
        ImageIO.write(onNodeWithTag("planner").captureToImage().toAwtImage(), "png", File(out, "planner-surface.png"))
        // the cutaway between the radio and the locked repeater, and the Fresnel ellipsoid in the scene
        assertTrue("Earth bulge" in text("planner.cutaway.text"), text("planner.cutaway.text"))
        // route forecast and its synced profile
        waitUntil(timeoutMillis = 30_000) { text("planner.forecast").contains("route") }
        println("FORECAST: ${text("planner.forecast")}")
        assertTrue("with no predicted link" in text("planner.forecast"))
        onNodeWithTag("planner.layer.combined").performClick()
        waitUntil(timeoutMillis = 30_000) { st.layers != null }
        waitForIdle()
        ImageIO.write(onNodeWithTag("planner").captureToImage().toAwtImage(), "png", File(out, "planner-layer-combined.png"))
        onNodeWithTag("planner.layer.combined").performClick(); waitForIdle()
        onNodeWithTag("planner.follow").performClick(); waitForIdle()
        ImageIO.write(onNodeWithTag("planner").captureToImage().toAwtImage(), "png", File(out, "planner-follow.png"))
        onNodeWithTag("planner.follow").performClick(); waitForIdle()
        onNodeWithTag("planner.view.volume").performClick(); waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
        ImageIO.write(onNodeWithTag("planner").captureToImage().toAwtImage(), "png", File(out, "planner-volume.png"))
        onNodeWithTag("planner.view.wireframe").performClick(); waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
        ImageIO.write(onNodeWithTag("planner").captureToImage().toAwtImage(), "png", File(out, "planner-wireframe.png"))
        // a taller antenna covers more than a handheld from the same spot
        onNodeWithTag("planner.mount.mast").performClick()
        waitUntil(timeoutMillis = 30_000) { text("planner.gain").isNotEmpty() }
        println("PLANNER mast: ${text("planner.gain")}")
        assertTrue(text("planner.gain").contains("+"), text("planner.gain"))
    }

    @Test fun phoneLayoutKeepsTheSliderAndReadouts() = runDesktopComposeUiTest(width = 420, height = 880) {
        val st = state()
        setContent { PlannerBody(st, {}, Modifier.fillMaxSize()) }
        waitUntil(timeoutMillis = 30_000) { text("planner.area").contains("km²") }
        assertTrue(text("planner.along").contains("km"), text("planner.along"))
        ImageIO.write(onNodeWithTag("planner").captureToImage().toAwtImage(), "png", File(out, "planner-phone.png"))
    }

    @Test fun cinemaClipIsAGifWithThePredictedCaption() = runDesktopComposeUiTest(width = 960, height = 600) {
        val st = state()
        var tm: androidx.compose.ui.text.TextMeasurer? = null
        setContent { tm = androidx.compose.ui.text.rememberTextMeasurer(); PlannerBody(st, {}, Modifier.fillMaxSize()) }
        waitUntil(timeoutMillis = 30_000) { text("planner.area").contains("km²") }
        val bytes = kotlinx.coroutines.runBlocking { PlannerCinema.export(st, tm!!, PlannerCinema.Format.GIF, seconds = 1, width = 480, height = 270) }
        assertTrue(bytes.size > 1000 && String(bytes, 0, 6) == "GIF89a", "${bytes.size}")
        File(out, "planner-clip.gif").writeBytes(bytes)
        // the export puts the radio back where it was
        assertTrue(kotlin.math.abs(st.f - 0.3f) < 1e-6, "${st.f}")
        onNodeWithTag("planner.cinema").performClick()
        st.playing = false     // a picture of the mode, not 45 s of playback
        waitForIdle()
        assertTrue("PREDICTED" in text("planner.cinema.caption"))
        ImageIO.write(onNodeWithTag("planner").captureToImage().toAwtImage(), "png", File(out, "planner-cinema.png"))
    }

    @Test fun networkPlanAndProfiles() = runDesktopComposeUiTest(width = 1280, height = 900) {
        val st = state()
        setContent { PlannerBody(st, {}, Modifier.fillMaxSize()) }
        waitUntil(timeoutMillis = 30_000) { text("planner.area").contains("km²") }
        onNodeWithTag("planner.profile.high-power").performClick(); waitForIdle()
        assertTrue("30 dBm" in text("planner.profile.summary"), text("planner.profile.summary"))
        onNodeWithTag("planner.net.new").performClick(); waitForIdle()
        onNodeWithTag("planner.net.addHere").performClick(); waitForIdle()
        onNodeWithTag("planner.net.addLocked").performClick()
        waitUntil(timeoutMillis = 30_000) { text("planner.net.summary").contains("km²") }
        println("NETWORK: ${text("planner.net.summary")}")
        assertTrue("modelled group" in text("planner.net.summary"))
        onNodeWithTag("planner.net.show").performClick(); waitForIdle()
        ImageIO.write(onNodeWithTag("planner").captureToImage().toAwtImage(), "png", File(out, "planner-network.png"))
    }
}
