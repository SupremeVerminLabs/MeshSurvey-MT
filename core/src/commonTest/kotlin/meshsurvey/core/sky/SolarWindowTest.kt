package meshsurvey.core.sky

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Astra 08 Solar Window fixture: winter 10:10–13:30 is 200 minutes, summer 08:00–16:10 is 490. */
class SolarWindowTest {
    // A synthetic day: the Sun is 20° up from 06:00 to 18:00 and its azimuth moves 0.2° a minute, so one 2° skyline bin is 10 minutes.
    private fun day(): List<SunArc.Sample> = (0..288).map { i ->
        val min = i * 5
        SunArc.Sample(min * 60_000L, min * 0.2, if (min in 360 until 1080) 20.0 else -5.0)
    }
    private fun mask(clearBins: IntRange): Skyline = (36..107).fold(Skyline(0.0, 0.0, 0)) { s, b ->
        s.with(Skyline.binCentre(b), if (b in clearBins) 5.0 else 30.0)
    }
    private fun hhmm(ms: Long) = (ms / 60_000L).toInt().let { "${(it / 60).toString().padStart(2, '0')}:${(it % 60).toString().padStart(2, '0')}" }

    @Test fun winterInterval() {
        val iv = SolarWindow.intervals(day(), mask(61..80))
        val clear = iv.filter { it.state == SunArc.Sky.CLEAR }
        assertEquals(1, clear.size)
        assertEquals("10:10", hhmm(clear[0].startMs)); assertEquals("13:30", hhmm(clear[0].endMs))
        assertEquals(200, SolarWindow.minutes(iv, SunArc.Sky.CLEAR))
        assertEquals("3 h 20 m", SolarWindow.hm(200))
        assertEquals(720 - 200, SolarWindow.minutes(iv, SunArc.Sky.BLOCKED))
    }

    @Test fun summerInterval() {
        val iv = SolarWindow.intervals(day(), mask(48..96))
        assertEquals(490, SolarWindow.minutes(iv, SunArc.Sky.CLEAR))
        assertEquals("8 h 10 m", SolarWindow.hm(490))
        assertEquals("08:00", hhmm(SolarWindow.longestClear(iv)!!.startMs))
    }

    @Test fun anUnscannedSectorStaysUnknown() {
        val partial = mask(61..80).without(Skyline.binCentre(70))
        val iv = SolarWindow.intervals(day(), partial)
        assertEquals(190, SolarWindow.minutes(iv, SunArc.Sky.CLEAR))
        assertEquals(10, SolarWindow.minutes(iv, SunArc.Sky.UNSURVEYED))
        assertEquals(2, iv.count { it.state == SunArc.Sky.CLEAR })
    }

    @Test fun shiftingTheClockKeepsTheInstants() {
        // The same day labelled in another zone: intervals are instants, only formatting changes.
        val shifted = day().map { it.copy(ms = it.ms + 3 * 3_600_000L) }
        val a = SolarWindow.intervals(day(), mask(61..80)).first { it.state == SunArc.Sky.CLEAR }
        val b = SolarWindow.intervals(shifted, mask(61..80)).first { it.state == SunArc.Sky.CLEAR }
        assertEquals(a.minutes, b.minutes); assertEquals(a.startMs + 3 * 3_600_000L, b.startMs)
    }

    @Test fun yearViewAndHemispheres() {
        val dayMs = 86_400_000L
        val jan1 = 1_798_761_600_000L   // 2027-01-01T00:00Z
        val days = (0 until 52).map { w -> (jan1 + w * 7 * dayMs) to (jan1 + (w * 7 + 1) * dayMs) }
        val y = SolarWindow.year(days, 38.9, 0.0, null)
        val (best, worst) = SolarWindow.range(y)!!
        assertTrue(best.clearMin > worst.clearMin + 200, "${best.clearMin} vs ${worst.clearMin}")
        assertTrue(y.all { it.unsurveyedMin == 0 })   // no skyline: flat horizon assumed, nothing unscanned
        assertEquals("12-21", SolarWindow.winterDate(38.9)); assertEquals("06-21", SolarWindow.winterDate(-33.9))
    }
}
