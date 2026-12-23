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
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import meshsurvey.core.plan.RoutePoint
import meshsurvey.core.planner.AreaGrid
import meshsurvey.core.planner.NetworkPlan
import meshsurvey.core.planner.PlannerArea
import meshsurvey.core.planner.PlannerTarget
import meshsurvey.core.planner.Propagation
import meshsurvey.core.planner.RadioProfiles
import meshsurvey.core.planner.RepeaterLinks
import meshsurvey.core.planner.RouteForecast
import meshsurvey.core.planner.RouteLayers
import meshsurvey.core.view3d.LocalFrame
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The planner's screen and its views. The screen tests only wait for results that end; views that need a moving camera or
 * background layers (follow, route layers, network, cinema) are drawn off screen with the same painter, so nothing here can wait
 * on an animation.
 */
@OptIn(ExperimentalTestApi::class)
class PlannerRenderTest {
    /** A hang fails the test in minutes instead of holding the build for hours. */
    @get:org.junit.Rule val timeout: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(240)
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun SemanticsNode.allText(): String =
        (config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + children.map { it.allText() }).joinToString(" ")
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString(" | ") { it.allText() }

    private val lat = 38.9; private val lon = -120.8
    private val frame = LocalFrame(lat, lon)

    /** Made-up foothills: a ridge running north-south with a saddle, and a valley to the east. */
    private fun state(): PlannerState {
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

    private fun save(px: IntArray, w: Int, h: Int, name: String) {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        img.setRGB(0, 0, w, h, px, 0, w)
        ImageIO.write(img, "png", File(out, name))
    }

    @Test fun screenShowsPredictedCoverageAndReadouts() = runDesktopComposeUiTest(width = 1280, height = 820) {
        val st = state()
        setContent { PlannerBody(st, {}, Modifier.fillMaxSize()) }
        waitUntil(timeoutMillis = 30_000) { text("planner.area").contains("km²") && text("planner.link").contains("dB") }
        println("PLANNER: ${text("planner.area")} / ${text("planner.quality")} / ${text("planner.link")}")
        assertTrue("PREDICTED" in text("planner.inspector"))
        assertTrue("Valley repeater" in text("planner.link"), text("planner.link"))
        assertTrue("Earth bulge" in text("planner.cutaway.text"), text("planner.cutaway.text"))
        ImageIO.write(onNodeWithTag("planner").captureToImage().toAwtImage(), "png", File(out, "planner-surface.png"))
        println("PLANNER step: volume")
        onNodeWithTag("planner.view.volume").performClick()
        waitUntil(timeoutMillis = 30_000) { st.volume.isNotEmpty() }
        ImageIO.write(onNodeWithTag("planner").captureToImage().toAwtImage(), "png", File(out, "planner-volume.png"))
        println("PLANNER step: wireframe")
        onNodeWithTag("planner.view.wireframe").performClick()
        ImageIO.write(onNodeWithTag("planner").captureToImage().toAwtImage(), "png", File(out, "planner-wireframe.png"))
        println("PLANNER step: mast")
        onNodeWithTag("planner.mount.mast").performClick()
        waitUntil(timeoutMillis = 30_000) { text("planner.gain").isNotEmpty() }
        println("PLANNER mast: ${text("planner.gain")}")
        assertTrue(text("planner.gain").contains("+"), text("planner.gain"))
        waitUntil(timeoutMillis = 30_000) { text("planner.forecast").contains("route") }
        println("FORECAST: ${text("planner.forecast")}")
    }

    @Test fun phoneLayoutKeepsTheSliderAndReadouts() = runDesktopComposeUiTest(width = 420, height = 880) {
        val st = state()
        setContent { PlannerBody(st, {}, Modifier.fillMaxSize()) }
        waitUntil(timeoutMillis = 30_000) { text("planner.area").contains("km²") }
        assertTrue(text("planner.along").contains("km"), text("planner.along"))
        ImageIO.write(onNodeWithTag("planner").captureToImage().toAwtImage(), "png", File(out, "planner-phone.png"))
    }

    /** Follow camera, route layer, network plan and cinema, painted off screen with the screen's own painter. */
    @Test fun offScreenViewsAndClip() = runDesktopComposeUiTest(width = 400, height = 300) {
        var tm: TextMeasurer? = null
        setContent { tm = rememberTextMeasurer() }
        waitForIdle()
        val m = tm!!
        val st = state()
        val g = st.grid!!
        val pos = st.position()!!
        val x = g.frame.x(pos.lon); val y = g.frame.y(pos.lat)
        st.footprint = Propagation.fast(g, x, y, st.radio)
        st.links = st.locked.map { RepeaterLinks.evaluate(pos.lat, pos.lon, st.radio, it, st.elevation(), detailed = false) }
        st.forecast = RouteForecast.run(st.route!!, st.radio, st.locked, st.elevation(), 60)
        save(PlannerCinema.frame(st, m, 960, 540), 960, 540, "planner-forecast.png")
        st.follow = true; st.orbit = st.orbit.copy(distance = 1.4, pitchDeg = 30.0, yawDeg = pos.headingDeg)
        save(PlannerCinema.frame(st, m, 960, 540), 960, 540, "planner-follow.png")
        st.follow = false
        st.layerKind = RouteLayers.Kind.COMBINED; st.layers = RouteLayers.run(g, st.route!!, st.radio, 16)
        assertTrue(st.layers!!.stations > 10)
        save(PlannerCinema.frame(st, m, 960, 540), 960, 540, "planner-layer-combined.png")
        st.layerKind = null
        val hp = RadioProfiles.builtIn.first { it.id == "solar-repeater" }
        st.scenario = NetworkPlan.Scenario("t", "Test plan", listOf(
            NetworkPlan.Node("a", "Ridge A", lat, frame.lon(-500.0), hp.copy(protocol = "meshtastic", costUsd = 180.0)),
            NetworkPlan.Node("b", "Valley B", lat + 0.01, frame.lon(2_300.0), hp.copy(protocol = "meshtastic"), proposed = false)))
        st.network = NetworkPlan.run(g, st.scenario!!, st.elevation())
        st.showNetwork = true
        println("NETWORK: ${st.network!!.coveredKm2} km², links ${st.network!!.links.size}, cost ${st.network!!.costUsd}")
        save(PlannerCinema.frame(st, m, 960, 540), 960, 540, "planner-network.png")
        st.showNetwork = false
        val bytes = kotlinx.coroutines.runBlocking { PlannerCinema.export(st, m, PlannerCinema.Format.GIF, seconds = 1, width = 480, height = 270) }
        assertTrue(bytes.size > 1000 && String(bytes, 0, 6) == "GIF89a", "${bytes.size}")
        File(out, "planner-clip.gif").writeBytes(bytes)
        assertTrue(kotlin.math.abs(st.f - 0.3f) < 1e-6, "export put the radio back: ${st.f}")
    }
}
