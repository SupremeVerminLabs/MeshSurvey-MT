package meshsurvey.ui.studies

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Each moving study, drawn from fixed sample records: it moves when playing, stands still with reduced motion, and Play / Pause
 * works. A frame of each is saved so the build log shows what it looks like.
 */
@OptIn(ExperimentalTestApi::class)
class StudiesRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun ImageBitmap.px() = IntArray(width * height).also { readPixels(it) }
    private fun ComposeUiTest.step(ms: Long) { mainClock.advanceTimeBy(ms); waitForIdle() }

    /** Draws [content] playing: two moments must differ; Pause freezes it; with [stillToo] the reduced-motion copy never moves. */
    private fun check(name: String, tag: String, content: @Composable (still: Boolean) -> Unit) {
        runDesktopComposeUiTest(900, 760) {
            mainClock.autoAdvance = false
            setContent { Box(Modifier.fillMaxWidth().padding(8.dp)) { content(false) } }
            step(1_200)
            val a = onNodeWithTag("$tag.canvas").captureToImage()
            step(1_700)
            val frame = onNodeWithTag(tag).captureToImage()
            ImageIO.write(frame.toAwtImage(), "png", File(out, "study-$name.png"))
            val b = onNodeWithTag("$tag.canvas").captureToImage()
            assertFalse(a.px().contentEquals(b.px()), "$name moves while playing")
            onNodeWithTag("$tag.play").performClick()
            step(100)
            val p1 = onNodeWithTag("$tag.canvas").captureToImage().px()
            step(1_500)
            assertTrue(p1.contentEquals(onNodeWithTag("$tag.canvas").captureToImage().px()), "$name stops on Pause")
        }
        runDesktopComposeUiTest(900, 760) {
            mainClock.autoAdvance = false
            setContent { Box(Modifier.fillMaxWidth().padding(8.dp)) { content(true) } }
            step(300)
            val s1 = onNodeWithTag("$tag.canvas").captureToImage().px()
            step(2_000)
            assertTrue(s1.contentEquals(onNodeWithTag("$tag.canvas").captureToImage().px()), "$name stays still with reduced motion")
            onNodeWithTag("$tag.play").performClick()                 // Play still works for someone who wants it
            step(100)
            val m1 = onNodeWithTag("$tag.canvas").captureToImage().px()
            step(1_500)
            assertFalse(m1.contentEquals(onNodeWithTag("$tag.canvas").captureToImage().px()), "$name plays on request")
        }
        println("STUDY-RENDER $name: moves, pauses, still for reduced motion, plays on request")
    }

    // The same sample records that Settings > Quick checks shows (StudySamples), so a tester votes on what these tests checked.
    @Test fun waterfall() {
        val w = StudySamples.waterfall()
        check("waterfall", "studyWaterfall") { still -> WaterfallStudy(w, still) }
    }

    @Test fun outage() {
        val o = StudySamples.outage()
        check("outage", "studyOutage") { still -> OutageStudy(o.nodes, o.links, o.result, still) }
    }

    @Test fun split() {
        val cells = StudySamples.split()
        check("split", "studySplit") { still -> SplitStudy(cells, "RAK", "Heltec", still, downtime = StudySamples.SPLIT_DOWNTIME) }
    }

    @Test fun ridge() {
        val r = StudySamples.ridge()
        check("ridge", "studyRidge") { still -> RidgeStudy(r.base, r.frames, r.needed, still) }
    }

    @Test fun winterSun() {
        val d = StudySamples.winterSun()
        check("winter-sun", "studyWinterSun") { still -> WinterSunStudy(d, still) }
    }

    @Test fun skyline() {
        val t = StudySamples.skyline()
        check("skyline", "studySkyline") { still -> SkylineStudy(t, heading = null, fixAgeS = 12, still = still) }
    }

    @Test fun trailSeeksWhereItIsTappedAndShowsGpsGaps() = runDesktopComposeUiTest(900, 200) {
        val to = 3_600_000L
        val r = StudySamples.trail()
        var seek = -1L
        setContent { Box(Modifier.fillMaxWidth().padding(8.dp)) { TrailStrip(r, 1_000_000L, { seek = it }) } }
        waitForIdle()
        ImageIO.write(onNodeWithTag("studyTrail").captureToImage().toAwtImage(), "png", File(out, "study-trail.png"))
        onNodeWithTag("studyTrail").performClick()                    // the middle of the strip: half way through the day
        waitForIdle()
        assertTrue(abs(seek - to / 2) < to / 20, "tapping the middle seeks to the middle: $seek")
        assertTrue(r.gaps.any { it.fromMs <= 1_500_000L && it.toMs >= 1_500_000L })
        println("STUDY-RENDER trail: tap seeks the replay; GPS gap present")
    }
}
