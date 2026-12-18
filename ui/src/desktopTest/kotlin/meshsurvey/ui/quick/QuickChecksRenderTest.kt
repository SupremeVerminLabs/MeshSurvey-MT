package meshsurvey.ui.quick

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Walks the whole Quick checks page with sample data, voting on every check, and saves a picture of each for the build log. */
@OptIn(ExperimentalTestApi::class)
class QuickChecksRenderTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }
    private fun ImageBitmap.px() = IntArray(width * height).also { readPixels(it) }
    private fun ComposeUiTest.step(ms: Long) { mainClock.advanceTimeBy(ms); waitForIdle() }
    private fun ComposeUiTest.shot(name: String) =
        ImageIO.write(onNodeWithTag("quickChecks").captureToImage().toAwtImage(), "png", File(out, "quick-$name.png"))
    private fun ComposeUiTest.count(n: Int) = onNodeWithTag("qc.count").assertTextContains("$n of ${QuickChecks.all.size}")
    private fun ComposeUiTest.exists(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test fun everyCheckCanBeVotedOnAndCopied() = runDesktopComposeUiTest(1100, 820) {
        mainClock.autoAdvance = false
        var saved by mutableStateOf(emptyList<QuickChecks.Result>())
        var copied: String? = null
        setContent {
            QuickChecksPage("531", "Windows", reducedMotion = true, phone = false, saved = saved,
                onSave = { saved = QuickChecks.record(saved, it) }, now = { 42L }, onCopy = { copied = it }, onClose = {})
        }
        step(1_500)
        // 1: the filled galaxy; ticking Show only observed paths takes the dashed guesses away
        count(1)
        shot("01-galaxy")
        assertFalse(exists("netClip"), "no clip button on the first check")
        val before = onNodeWithTag("qc.frame").captureToImage().px()
        onNodeWithTag("netObservedOnly").performClick(); step(500)
        assertFalse(before.contentEquals(onNodeWithTag("qc.frame").captureToImage().px()), "ticking the box changes the picture")
        onNodeWithTag("qc.right").performClick(); step(300)
        assertEquals(QuickChecks.Verdict.RIGHT, QuickChecks.latest(saved, "galaxy.filled", "531")?.verdict)
        assertNotNull(saved.single().fps, "the frame rate is filled in")
        // 2: the clip check has the film button and its panel; Something's off takes an optional note
        count(2)
        onNodeWithTag("netClip").performClick(); step(300)
        assertTrue(exists("netClipPanel"))
        shot("02-clip")
        onNodeWithTag("qc.off").performClick(); step(200)
        onNodeWithTag("qc.note").performTextInput("bar stuck")
        onNodeWithTag("qc.saveOff").performClick(); step(300)
        assertEquals("bar stuck", QuickChecks.latest(saved, "galaxy.clip", "531")?.note)
        // 3: the first-launch galaxy plays on request (still for reduced motion) and closes by itself
        count(3)
        onNodeWithTag("qc.play").performClick(); step(300)
        assertTrue(exists("firstOrbit"))
        shot("03-intro")
        step(2_000)
        assertFalse(exists("firstOrbit"), "the intro closes by itself")
        onNodeWithTag("qc.right").performClick(); step(300)
        // 4 to 10: the studies; the trail moves the replay time where it is tapped
        for (n in 4..QuickChecks.all.size) {
            count(n)
            val id = QuickChecks.all[n - 1].id
            step(800)
            if (id == "study.trail") {
                fun at() = onNodeWithTag("qc.trailAt").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
                assertTrue("15 min 0 s" in at(), at())
                onNodeWithTag("studyTrail").performClick(); step(200)
                val minute = Regex("at (\\d+) min").find(at())?.groupValues?.get(1)?.toInt() ?: -1
                assertTrue(minute in 27..33, "tapping the middle of the strip moves the replay to about half way: ${at()}")
            }
            shot("%02d-%s".format(n, id.substringAfter('.')))
            onNodeWithTag("qc.right").performClick(); step(300)
        }
        // the results list, and Copy results
        assertTrue(exists("qc.summary"))
        shot("11-results")
        onNodeWithTag("qc.copy").performClick(); step(200)
        val text = copied ?: error("nothing copied")
        assertTrue("${QuickChecks.all.size} of ${QuickChecks.all.size} checked" in text, text)
        assertTrue("- 5 second clip: something's off: bar stuck" in text, text)
        assertTrue("Build 531 on Windows, screen 1100 x 820 dp, reduced motion on" in text, text)
        println("QUICK-RENDER: ${QuickChecks.all.size} checks voted, note kept, results copied")
    }

    @Test fun itOpensAtTheFirstCheckNotYetVotedOnAndBackWorks() = runDesktopComposeUiTest(1100, 820) {
        mainClock.autoAdvance = false
        val saved = listOf(QuickChecks.Result("galaxy.filled", QuickChecks.Verdict.RIGHT, "", "531", 1, 60),
            QuickChecks.Result("galaxy.clip", QuickChecks.Verdict.RIGHT, "", "531", 1, 60))
        setContent { QuickChecksPage("531", "Windows", true, false, saved, {}, { 0L }, {}, {}) }
        step(500)
        count(3)
        onNodeWithTag("qc.back").performClick(); step(300)
        count(2)
        assertTrue(exists("netClip"))
        onNodeWithTag("qc.skip").performClick(); step(300)
        count(3)
        println("QUICK-RENDER: opens at the first unchecked check; Back and Skip move between checks")
    }
}
