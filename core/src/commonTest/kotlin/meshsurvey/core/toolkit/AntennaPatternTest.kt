package meshsurvey.core.toolkit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AntennaPatternTest {
    /** A yagi-like sweep: peak at 90°, falling 2 dB per bin, back at 270° sampled; [gap] leaves one bin unsampled. */
    private fun yagi(gap: Int? = null, count: Int = 6) = (0 until BearingSweep.BINS).map { i ->
        val off = minOf((i - 6 + 24) % 24, (6 - i + 24) % 24)
        if (i == gap) BearingSweep.Bin(i, null, 0) else BearingSweep.Bin(i, 8.0 - 2.0 * off, count)
    }

    @Test fun shapeFromWellSampledBinsOnly() {
        val s = AntennaPattern.shape(yagi())
        assertEquals(6, s.peak!!.index)
        assertEquals(24.0, s.frontToBackDb!!, 1e-9)          // 8 - (8 - 2*12)
        assertEquals(3 * BearingSweep.BIN_DEG, s.halfPowerWidthDeg)   // peak and one bin each side within 3 dB
        val gappy = AntennaPattern.shape(yagi(gap = 7))
        assertNull(gappy.halfPowerWidthDeg, "an unsampled bin at the lobe edge leaves the width unknown")
        assertNull(AntennaPattern.shape(yagi(gap = 18)).frontToBackDb, "nothing behind: no front-to-back")
        assertNull(AntennaPattern.shape(yagi(count = 2)).peak, "too few packets in every bin")
    }

    @Test fun relativeIsZeroAtThePeakAndKeepsGaps() {
        val r = AntennaPattern.relative(yagi(gap = 0))
        assertEquals(0.0, r[6]); assertEquals(-2.0, r[5]); assertNull(r[0])
    }

    @Test fun storageRoundTripsAndSkipsDamagedLines() {
        val p = AntennaPattern.Pattern("p1", "Yagi | 9 el", "vertical\n3 m", "!a1b2c3d4", 1_700_000_000_000, yagi(gap = 3))
        val back = AntennaPattern.decode(AntennaPattern.encode(p))!!
        assertEquals("Yagi / 9 el", back.antenna); assertEquals("vertical 3 m", back.orientation)
        assertEquals(p.bins, back.bins)
        val all = AntennaPattern.decodeAll(AntennaPattern.encodeAll(listOf(p)) + "\nbroken|line\n")
        assertEquals(1, all.size)
        var list = emptyList<AntennaPattern.Pattern>()
        repeat(15) { list = AntennaPattern.add(list, p.copy(id = "p$it")) }
        assertEquals(AntennaPattern.MAX_KEPT, list.size); assertEquals("p14", list.first().id)
        assertEquals(AntennaPattern.MAX_KEPT, AntennaPattern.add(list, p.copy(id = "p14")).size)
    }
}
