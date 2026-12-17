package meshsurvey.core.toolkit

import meshsurvey.core.toolkit.LiveSignal.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AiLookOverTest {
    private fun pt(t: Long, snr: Double?, rssi: Int?, from: Long = 0xa1b2c3d4, direct: Boolean = true, radio: String = "A") =
        Point(t, snr, rssi, radio, from, direct)
    private fun titles(p: List<Point>) = AiLookOver.oddReadings(p).map { it.title }

    @Test fun aStuckRssiIsFlagged() {
        val p = List(12) { pt(it * 1000L, it - 6.0, if (it < 11) -135 else -100) }
        assertTrue(titles(p).any { it == "RSSI stuck at -135 dBm" }, titles(p).toString())
        assertFalse(titles(List(12) { pt(it * 1000L, 1.0, -100 - it) }).any { it.startsWith("RSSI stuck") })
    }

    @Test fun strongButNoisyAndRelayedAndGapsAreFlagged() {
        val noisy = List(5) { pt(it * 1000L, -8.0, -80) }
        assertTrue(titles(noisy).any { it.startsWith("Strong signal but poor SNR") })
        val relayed = List(25) { pt(it * 1000L, 2.0, -110, direct = it < 3) }
        assertTrue(titles(relayed).contains("Most packets came through repeaters"))
        val gap = List(10) { pt(if (it < 5) it * 1000L else 30 * 60_000L + it * 1000L, 2.0, -110 - it) }
        assertTrue(titles(gap).any { it.startsWith("A 30 minute gap") }, titles(gap).toString())
    }

    @Test fun healthyReadingsFlagNothing() {
        val p = List(30) { pt(it * 20_000L, 3.0 + (it % 5), -100 - (it % 9), from = (it % 4).toLong() + 0x10000000) }
        assertEquals(emptyList(), titles(p))
    }

    @Test fun thePromptLeavesIdsOutUnlessAskedAndAsksForPlainWords() {
        val p = List(12) { pt(it * 1000L, 2.0, -100 - it) }
        val input = AiLookOver.Input(listOf("RAK4631, Meshtastic 2.6.11, LONG_FAST, US, node !a1b2c3d4"), "Drove the ridge road", p, "last 15 minutes",
            diagnostics = "MeshSurvey diagnostics report\n[OK] Logging: 12 receptions at 39.12345, -120.98765")
        val off = AiLookOver.prompt(input, includeIds = false)
        assertFalse("a1b2c3d4" in off, off)
        assertFalse("39.12345" in off)
        assertTrue("Node 1 12 packets" in off, off)
        assertTrue("WHAT I WAS DOING\nDrove the ridge road" in off)
        assertTrue("plain words" in off)
        val on = AiLookOver.prompt(input, includeIds = true)
        assertTrue("!a1b2c3d4" in on)
        assertFalse("39.12345" in on)                 // positions never, even with IDs on
    }
}
