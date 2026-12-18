package meshsurvey.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class FirstOrbitTest {
    private val out = File(System.getProperty("user.dir"), "build/network-captures").apply { mkdirs() }

    private fun ImageBitmap.px() = IntArray(width * height).also { readPixels(it) }

    /** The first screen with the galaxy over it; [taps] counts presses that reach the screen underneath. */
    private class Host { var done = 0; var taps = 0; var show by mutableStateOf(true) }

    private fun ComposeUiTest.start(still: Boolean): Host {
        mainClock.autoAdvance = false
        val h = Host()
        setContent {
            Box(Modifier.fillMaxSize().testTag("under").clickable { h.taps++ }) { Text("Setup") }
            if (h.show) FirstOrbit(still) { h.done++; h.show = false }
        }
        return h
    }

    private fun ComposeUiTest.step(ms: Long) { mainClock.advanceTimeBy(ms); waitForIdle() }

    @Test fun turnsForAMomentThenClosesByItself() = runDesktopComposeUiTest(412, 892) {
        val h = start(still = false)
        step(100)
        onNodeWithTag("firstOrbit").assertExists()
        val early = onRoot().captureToImage().px()
        step(800)
        val midImg = onRoot().captureToImage()
        ImageIO.write(midImg.toAwtImage(), "png", File(out, "first-orbit-phone.png"))
        assertFalse(early.contentEquals(midImg.px()), "the galaxy turns")
        assertEquals(0, h.done)
        step(FirstOrbitTiming.TURN_MS)
        assertEquals(1, h.done)
        onNodeWithTag("firstOrbit").assertDoesNotExist()
        assertEquals(0, h.taps)
        println("FIRST-ORBIT turns and closes after ${FirstOrbitTiming.TURN_MS} ms")
    }

    @Test fun skipOrATapEndsItAtOnceWithoutPressingWhatsUnderneath() = runDesktopComposeUiTest(1280, 800) {
        val skip = start(still = false)
        step(200)
        onNodeWithTag("firstOrbitSkip").performClick()
        step(50)
        assertEquals(1, skip.done)
        assertEquals(0, skip.taps)
        onNodeWithTag("firstOrbit").assertDoesNotExist()
        onNodeWithTag("under").performClick()                      // the screen underneath works once it's gone
        step(50)
        assertEquals(1, skip.taps)
        println("FIRST-ORBIT Skip closes it; the screen underneath was not pressed")
    }

    @Test fun aTapAnywhereSkipsToo() = runDesktopComposeUiTest(1280, 800) {
        val h = start(still = false)
        step(200)
        onNodeWithTag("firstOrbit").performClick()
        step(50)
        assertEquals(1, h.done)
        assertEquals(0, h.taps)
        step(FirstOrbitTiming.TURN_MS)
        assertEquals(1, h.done)                                     // closed once, not again when the time runs out
        println("FIRST-ORBIT a tap skips it once")
    }

    @Test fun reducedMotionShowsOneStillFrameThenCloses() = runDesktopComposeUiTest(412, 892) {
        val h = start(still = true)
        step(100)
        val a = onRoot().captureToImage()
        step(700)
        val b = onRoot().captureToImage()
        ImageIO.write(b.toAwtImage(), "png", File(out, "first-orbit-still-phone.png"))
        assertTrue(a.px().contentEquals(b.px()), "nothing moves")
        assertEquals(0, h.done)
        step(FirstOrbitTiming.STILL_MS)
        assertEquals(1, h.done)
        onNodeWithTag("firstOrbit").assertDoesNotExist()
        println("FIRST-ORBIT still frame for reduced motion, closes after ${FirstOrbitTiming.STILL_MS} ms")
    }
}
