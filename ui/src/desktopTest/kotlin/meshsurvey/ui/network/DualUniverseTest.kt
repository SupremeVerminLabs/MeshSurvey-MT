package meshsurvey.ui.network

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import meshsurvey.ui.ThemeCheck.renderInThemes
import meshsurvey.ui.ThemeCheck.sameInEveryTheme

/** Dual-protocol universe (Vermin's spec item 15): both webs on one shared map area. */
@OptIn(ExperimentalTestApi::class)
class DualUniverseTest {
    private fun r(id: String) = Radio(id, id, Role.UNKNOWN, null, null, XY(0f, 0f), XYZ(0f, 0f, 0f), null)
    private fun l(a: String, b: String) = Link(PairId(a, b), true, false, 1, 2.0, null, 60)
    private val mt = DualUniverse.Side("meshtastic", "Meshtastic · Truck", Network(listOf(r("mt:!1"), r("mt:!2"), r("mt:!3")),
        listOf(l("mt:!2", "mt:!1"), l("mt:!3", "mt:!1"))), "mt:!1",
        mapOf("mt:!1" to (38.90 to -120.80), "mt:!2" to (38.95 to -120.80)))
    private val mc = DualUniverse.Side("meshcore", "MeshCore · Companion", Network(listOf(r("radio:meshcore"), r("mc:aa")),
        listOf(l("mc:aa", "radio:meshcore"))), "radio:meshcore", mapOf("mc:aa" to (38.90 to -120.70)))

    @Test fun oneSharedMapAreaForBothSides() {
        val (a, b) = DualUniverse.place(listOf(mt, mc))
        // The same latitude lands on the same height in both panes, and east is right.
        assertTrue(abs(a.getValue("mt:!1").y - b.getValue("mc:aa").y) < 1e-4)
        assertTrue(b.getValue("mc:aa").x > a.getValue("mt:!1").x)
        assertTrue(a.getValue("mt:!2").y < a.getValue("mt:!1").y)         // north is up
        assertTrue(a.getValue("mt:!3").noFix && b.getValue("radio:meshcore").noFix)
        assertTrue(listOf(a, b).flatMap { it.values }.filter { !it.noFix }.all { abs(it.x) <= .91f && abs(it.y) <= .91f })
    }

    @Test fun nobodyPositionedStillDraws() {
        val none = DualUniverse.place(listOf(DualUniverse.Side("meshtastic", "x", mt.network, null, emptyMap())))
        assertEquals(3, none[0].size); assertTrue(none[0].values.all { it.noFix })
    }

    @Test fun rendersBothPanesWithTheNote() = runDesktopComposeUiTest(width = 1100, height = 600) {
        setContent { DualUniverseView(listOf(mt, mc), phone = false, modifier = Modifier.fillMaxSize()) }
        waitForIdle()
        fun t(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
            .joinToString { n -> n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString { it.text } }
        assertTrue("MESHCORE" in t("dual.title.1")); assertTrue("1 without a position" in t("dual.count.0"), t("dual.count.0"))
        assertTrue("nothing here means the two can talk" in t("dual.note"))
        ImageIO.write(onNodeWithTag("dual").captureToImage().toAwtImage(), "png",
            File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }.resolve("dual-universe.png"))
    }

    @Test fun looksTheSameInEveryTheme() = runDesktopComposeUiTest(width = 1100, height = 600) {
        val shots = renderInThemes("dual-universe", "dual") { DualUniverseView(listOf(mt, mc), phone = false, modifier = Modifier.fillMaxSize()) }
        sameInEveryTheme("Both protocols", shots)
    }
}
