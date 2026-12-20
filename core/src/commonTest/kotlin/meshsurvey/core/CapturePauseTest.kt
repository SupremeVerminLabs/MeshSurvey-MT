package meshsurvey.core

import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.proto.Port
import meshsurvey.core.review.ReviewTimeline
import meshsurvey.core.sim.FromRadioEncoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Astra 07 field use: pausing capture records nothing, keeps the radio connected, and leaves a logging gap (never a zero). */
class CapturePauseTest {
    @Test fun pausedCaptureWritesNothingAndLeavesAGap() {
        val h = Harness()
        val me = 0x0a0a0a0aL
        h.fix()
        h.rx(FromRadioEncoder.packet(0x0b0b0b0bL, BROADCAST, 1, Port.TELEMETRY, byteArrayOf()))
        h.clock.advance(60_000); h.engine.tick()
        val start = h.store.windows().first().startMs
        h.engine.setCapturePaused(true)
        assertTrue(h.engine.capturePaused.value)
        val pausedAt = h.clock.wallMs()
        h.clock.advance(30_000); h.fix(45.01, -75.0)
        h.rx(FromRadioEncoder.packet(0x0b0b0b0bL, BROADCAST, 2, Port.TELEMETRY, byteArrayOf()))
        h.clock.advance(120_000); h.engine.tick()                           // paused for 150 s: at least one whole minute
        assertTrue(h.engine.radio.isReady)                                  // still connected
        assertEquals(1, h.store.observations().size)                        // the packet heard while paused was not written
        assertEquals(1, h.store.track().size)
        assertEquals(1, h.engine.stats.value.skippedPaused)
        h.engine.setCapturePaused(false)
        val resumedAt = h.clock.wallMs()
        h.rx(FromRadioEncoder.packet(0x0b0b0b0bL, BROADCAST, 3, Port.TELEMETRY, byteArrayOf()))
        h.clock.advance(60_000); h.engine.tick()
        assertEquals(2, h.store.observations().size)
        val windows = h.store.windows().filter { it.receiverNode == me }.map { it.startMs to it.endMs }
        assertEquals(listOf(start to pausedAt), windows.filter { it.first == start })
        assertTrue(windows.any { it.first == resumedAt })
        assertTrue(windows.none { it.first < resumedAt && it.second > pausedAt })   // nothing covers the paused time
        // the review timeline reads the paused minute as "not logging", not as zero heard
        val key = ReviewTimeline.observerKey(null, me, "meshtastic")
        val obs = ReviewTimeline.Observer(key, "me", me, null, "meshtastic")
        val pausedMinute = ReviewTimeline.binStart(pausedAt) + ReviewTimeline.BIN_MS
        val m = ReviewTimeline.build(pausedMinute, pausedMinute + ReviewTimeline.BIN_MS, listOf(obs), emptyList(), mapOf(key to windows), emptyList())
        assertEquals(ReviewTimeline.Coverage.NONE, m.single().observers.single().coverage)
    }
}
