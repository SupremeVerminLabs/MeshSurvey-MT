package meshsurvey.ui.sky

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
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
import meshsurvey.core.sky.RidgeFinder
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue
import meshsurvey.ui.ThemeCheck.renderInThemes
import meshsurvey.ui.ThemeCheck.sameInEveryTheme

/** Ridge Finder on desktop (no camera): the bearing fan and list, from stored positions only. */
@OptIn(ExperimentalTestApi::class)
class RidgeFinderRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun androidx.compose.ui.semantics.SemanticsNode.allText(): String =
        (config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + children.map { it.allText() }).joinToString(" ")
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString(" | ") { it.allText() }

    private val now = 400_000_000L
    private val placed = RidgeFinder.place(38.9, -120.8, 700.0, listOf(
        RidgeFinder.Target("a", "Heron Heights", 38.92, -120.715, 1100.0, now - 360_000, kind = "saved site"),
        RidgeFinder.Target("b", "Pine Ridge", 38.96, -120.83, null, now - 3_600_000, kind = "REPEATER"),
        RidgeFinder.Target("c", "Valley Base", 38.86, -120.86, null, now - 259_200_000, kind = "CLIENT"),
    ), null, now)

    @Test fun listAndFanWorkWithoutACamera() = runDesktopComposeUiTest(width = 520, height = 1100) {
        setContent { RidgeFinderContent(placed, fromMapCentre = true, onClose = {}, modifier = Modifier.fillMaxSize()) }
        waitForIdle()
        val row0 = text("rf.row.0"); val readout = text("rf.readout")
        println("RIDGE: row0=$row0 readout=$readout nofix=${text("rf.nofix")}")
        assertTrue("Valley Base" in row0, row0)                       // nearest first (6.8 km, then Pine Ridge, then Heron Heights)
        assertTrue("days" in row0, row0)                              // its stored position is old, and says so
        assertTrue("° T" in readout && "km" in readout && "days ago" in readout, readout)
        assertTrue("map centre" in text("rf.nofix"))
        onNodeWithTag("rf.row.2").performClick(); waitForIdle()
        assertTrue("Heron Heights" in text("rf.readout"), text("rf.readout"))
        ImageIO.write(onNodeWithTag("rf").captureToImage().toAwtImage(), "png", File(out, "ridge-fan.png"))
    }

    @Test fun nothingToPointAtSaysWhy() = runDesktopComposeUiTest(width = 520, height = 900) {
        setContent { RidgeFinderContent(emptyList(), fromMapCentre = false, onClose = {}, modifier = Modifier.fillMaxSize()) }
        waitForIdle()
        assertTrue("No saved sites" in text("rf.empty"))
    }

    private val signals = mapOf("b" to meshsurvey.core.sky.NodeSignal.Summary(37, now - 360_000, 4.5, 9.0, -96.0, true))
    private val marks = meshsurvey.core.sky.NetworkHorizon.marks(38.9, -120.8, 700.0, listOf(
        RidgeFinder.Target("a", "Heron Heights", 38.92, -120.715, 1100.0, now - 360_000, kind = "saved site"),
        RidgeFinder.Target("b", "Pine Ridge", 38.96, -120.83, null, now - 3_600_000, kind = "REPEATER"),
        RidgeFinder.Target("c", "Valley Base", 38.86, -120.86, null, now - 259_200_000, kind = "CLIENT"),
    ), { _, _ -> 900.0 }, signals, null, now) { t -> if (t.kind == "saved site") meshsurvey.core.sky.Basis.PREDICTED else meshsurvey.core.sky.Basis.REPORTED }
    private val ar = ArData(marks.associateBy { it.placed.target.id }, null, meshsurvey.core.sky.Basis.MEASURED, null, now)

    /** The AR network horizon over a stand-in camera frame (heading 340°, level): heights, signal history and the layer switches. */
    @Test fun horizonLayerAddsHeightsAndSignal() = runDesktopComposeUiTest(width = 520, height = 1500) {
        var settings by androidx.compose.runtime.mutableStateOf(meshsurvey.core.sky.ArSettings())
        val frame = ArFrame(340.0, 327.0, 0.0, 0.0, 62.0, 48.0, null)
        setContent {
            RidgeFinderContent(marks.map { it.placed }, fromMapCentre = false, onClose = {}, modifier = Modifier.fillMaxSize(), ar = ar, settings = settings,
                onSettings = { settings = it }) { overlay ->
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(380.dp).background(androidx.compose.ui.graphics.Color(0xFF3A4A3F))) { overlay(frame) }
            }
        }
        waitForIdle()
        onNodeWithTag("rf.row.1").performClick(); waitForIdle()             // Pine Ridge (second nearest)
        val readout = text("rf.readout")
        println("AR HORIZON: readout=$readout legend=${text("ar.legend")}")
        assertTrue("Pine Ridge" in readout, readout)
        assertTrue("median SNR 4.5 dB over 37 packets" in readout, readout)
        assertTrue("terrain tiles (predicted)" in readout, readout)
        assertTrue("heard 6 min" in text("rf.row.1"), text("rf.row.1"))
        assertTrue("measured" in text("ar.legend"))
        ImageIO.write(onNodeWithTag("rf").captureToImage().toAwtImage(), "png", File(out, "ar-horizon.png"))
        onNodeWithTag("ar.layer.horizon").performClick(); waitForIdle()
        assertTrue(!settings.has(meshsurvey.core.sky.ArLayer.HORIZON))
        onNodeWithTag("ar.quality").performClick(); waitForIdle()
        assertTrue(settings.quality == meshsurvey.core.sky.ArQuality.HIGH)
    }

    /** Terrain see-through and breadcrumbs over a stand-in frame looking north at two ridges, the far one hidden behind the near one. */
    @Test fun terrainAndCrumbLayersDrawAndExplain() = runDesktopComposeUiTest(width = 520, height = 1500) {
        val lat0 = 38.9; val lon0 = -120.8
        val ground: (Double, Double) -> Double? = { la, lo ->
            val n = meshsurvey.core.sky.LookAngle.of(lat0, lon0, null, la, lon0, null).distanceM * (if (la >= lat0) 1 else -1)
            val e = kotlin.math.abs(meshsurvey.core.sky.LookAngle.of(lat0, lon0, null, lat0, lo, null).distanceM)
            when { e > 4_000 -> 100.0; n in 2_900.0..3_100.0 -> 300.0; n in 7_800.0..8_200.0 -> 600.0; else -> 100.0 }
        }
        val scan = meshsurvey.core.sky.TerrainScan.scan(ground, lat0, lon0, 101.5, 1.0, 15_000.0)
        val cells = (0 until 30).map { i ->
            val (la, lo) = meshsurvey.core.sky.TerrainScan.destination(lat0, lon0, -20.0 + i * 1.5, 60.0 + i * 25.0)
            meshsurvey.core.sky.Breadcrumbs.Crumb(la, lo, 3 + i, -10.0 + i * 0.6, -100.0, now - i * 60_000L, 60.0 + i * 25.0)
        }
        val data = ArData(emptyMap(), scan, meshsurvey.core.sky.Basis.MEASURED, null, now, ground, 101.5, lat0, lon0,
            meshsurvey.core.sky.RidgeLines.of(scan), placeCrumbs(cells, lat0, lon0, 101.5, ground), 1_000.0)
        val settings = meshsurvey.core.sky.ArSettings(setOf(meshsurvey.core.sky.ArLayer.TERRAIN, meshsurvey.core.sky.ArLayer.CRUMBS))
        val frame = ArFrame(0.0, 347.0, -2.0, 0.0, 62.0, 48.0, null)
        setContent {
            RidgeFinderContent(emptyList(), fromMapCentre = false, onClose = {}, modifier = Modifier.fillMaxSize(), ar = data, settings = settings) { overlay ->
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(380.dp).background(androidx.compose.ui.graphics.Color(0xFF3A4A3F))) { overlay(frame) }
            }
        }
        waitForIdle()
        val terrain = text("ar.terrain"); val crumbs = text("ar.crumbs")
        println("AR TERRAIN: $terrain\nAR CRUMBS: $crumbs")
        assertTrue("behind nearer ground" in terrain && "Predicted from terrain" in terrain, terrain)
        assertTrue("30 spots" in crumbs && "measured" in crumbs, crumbs)
        ImageIO.write(onNodeWithTag("rf").captureToImage().toAwtImage(), "png", File(out, "ar-terrain-crumbs.png"))
    }

    /** Antenna alignment and a placed repeater over a stand-in frame: the sweep band and rose, the aim line, the mast and its readout. */
    @Test fun alignmentAndPlacementDrawAndExplain() = runDesktopComposeUiTest(width = 520, height = 2200) {
        val lat0 = 38.9; val lon0 = -120.8
        val ground: (Double, Double) -> Double? = { la, lo ->
            val n = meshsurvey.core.sky.LookAngle.of(lat0, lon0, null, la, lon0, null).distanceM * (if (la >= lat0) 1 else -1)
            val e = kotlin.math.abs(meshsurvey.core.sky.LookAngle.of(lat0, lon0, null, lat0, lo, null).distanceM)
            if (n in 4_800.0..5_200.0 && e < 3_000) 500.0 else 100.0
        }
        val bins = (0 until meshsurvey.core.toolkit.BearingSweep.BINS).map { i ->
            if (i in 21..23 || i in 0..3) meshsurvey.core.toolkit.BearingSweep.Bin(i, -6.0 + (if (i == 1) 9.0 else i % 5 * 1.5), 4 + i % 4) else meshsurvey.core.toolkit.BearingSweep.Bin(i, null, 0)
        }
        val aim = ArAim(listOf("mt:!a4c62e61" to 14), { "Pine Ridge" }, "mt:!a4c62e61", true, bins, bins.map { if (it.count > 0) it.copy(medianSnr = it.medianSnr!! - 2) else it },
            (0 until 8).map { meshsurvey.core.toolkit.AntennaAim.Reading(it.toLong(), -4.0 + it, -100) }, null)
        val spot = meshsurvey.core.sky.RepeaterPlacement.hit(ground, lat0, lon0, 101.5, 10.0, 3.0, 15_000.0)!!
        val report = meshsurvey.core.sky.RepeaterPlacement.report(ground, lat0, lon0, 1.5, spot, 6.0, listOf(Triple("Valley Base", 38.86, -120.86)), 2026)
        val place = ArPlace(report, false, 6.0, null)
        val frame = ArFrame(5.0, 352.0, 1.0, 0.0, 62.0, 48.0, null)
        val data = ArData(marks.associateBy { it.placed.target.id }, null, meshsurvey.core.sky.Basis.MEASURED, null, now, ground, 101.5, lat0, lon0)
        setContent {
            RidgeFinderContent(marks.map { it.placed }, fromMapCentre = false, onClose = {}, modifier = Modifier.fillMaxSize(), ar = data,
                settings = meshsurvey.core.sky.ArSettings(setOf(meshsurvey.core.sky.ArLayer.ANTENNA, meshsurvey.core.sky.ArLayer.PLACE)), aim = aim, place = place) { overlay ->
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(380.dp).background(androidx.compose.ui.graphics.Color(0xFF3A4A3F))) { overlay(frame) }
            }
        }
        waitForIdle()
        val verdict = text("ar.aim.verdict"); val pl = text("ar.place")
        println("AR AIM: $verdict\nAR PLACE: $pl")
        assertTrue("015°" in verdict && "measured" in verdict, verdict)
        assertTrue("predicted from terrain tiles" in pl && "known nodes" in pl && "shortest day" in pl, pl)
        ImageIO.write(onNodeWithTag("rf").captureToImage().toAwtImage(), "png", File(out, "ar-aim-place.png"))
    }

    @Test fun looksTheSameInEveryTheme() = runDesktopComposeUiTest(width = 520, height = 1100) {
        val shots = renderInThemes("ridge-finder", "rf") { RidgeFinderContent(placed, fromMapCentre = true, onClose = {}, modifier = Modifier.fillMaxSize()) }
        sameInEveryTheme("Ridge Finder", shots)
    }
}
