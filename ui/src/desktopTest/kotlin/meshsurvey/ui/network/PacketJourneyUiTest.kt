package meshsurvey.ui.network

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import meshsurvey.core.topology.TraceReplay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Packet journey in the details pane: pick a route, step and play through it, open a hop. Demo data, no radio. */
@OptIn(ExperimentalTestApi::class)
class PacketJourneyUiTest {
    private fun SemanticsNode.allText(): String =
        (config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } + children.map { it.allText() }).joinToString(" ")
    private fun ComposeUiTest.text(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().joinToString(" | ") { it.allText() }

    @Test fun pickStepPlayAndOpenAHop() = runDesktopComposeUiTest(1280, 900) {
        val demo = NetData.demo()
        val l = demo.network.links.first()
        val legs = listOf(TraceReplay.Leg(demo.anchor, l.id.from, 4.5), TraceReplay.Leg(l.id.from, l.id.to, -2.0), TraceReplay.Leg(l.id.to, null, null))
        val replay = TraceReplay.Replay("probe-1", 1_000_000L, l.id.to, legs, true)
        val data = demo.copy(replays = listOf(replay), nowMs = 1_000_000L + 240_000L)
        // Flow off: its moving lights would keep the test clock busy. The clock runs on its own except around PLAY, so that
        // scrolling (which animates) can finish.
        var ui by mutableStateOf(NetUi(settings = Settings(selected = NetworkDemo.PINE_RIDGE), flow = false))
        setContent { NetworkView(data, ui, { ui = it }, phone = false) }
        waitForIdle()
        onNodeWithTag("net.replay.probe-1").performScrollTo().performClick(); waitForIdle()
        assertEquals(3, ui.settings.replay.size)
        assertTrue("4m ago" in text("net.replay.when"), text("net.replay.when"))
        onNodeWithTag("net.replay.next").performScrollTo().performClick(); waitForIdle()
        assertEquals(1, ui.settings.replayStep)
        onNodeWithTag("net.replay.leg.2").performScrollTo(); onNodeWithTag("net.replay.play").performScrollTo(); waitForIdle()
        mainClock.autoAdvance = false                                // PLAY loops until paused: step the clock by hand
        onNodeWithTag("net.replay.play").performClick()
        repeat(19) { mainClock.advanceTimeBy(100) }                  // 1.9 s in frame-sized steps
        assertEquals(2, ui.settings.replayStep)                      // PLAY moved on one hop by itself
        repeat(16) { mainClock.advanceTimeBy(100) }
        assertEquals(0, ui.settings.replayStep)                      // and goes round
        onNodeWithTag("net.replay.leg.0").performClick(); mainClock.advanceTimeBy(100)
        mainClock.advanceTimeBy(2_000)
        assertEquals(0, ui.settings.replayStep)                      // opening a hop stops PLAY
        mainClock.autoAdvance = true; waitForIdle()
        val d = text("net.replay.detail")
        println("JOURNEY: detail=$d")
        assertTrue("+4.5 dB" in d, d)
        onNodeWithTag("net.replay.leg.2").performScrollTo().performClick(); waitForIdle()
        assertTrue("isn't named" in text("net.replay.detail"))
    }
}
