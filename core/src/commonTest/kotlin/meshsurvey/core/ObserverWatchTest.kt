package meshsurvey.core

import meshsurvey.core.toolkit.ObserverWatch
import meshsurvey.core.toolkit.ObserverWatch.Health
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ObserverWatchTest {
    private val h = ObserverWatch.HOUR

    @Test fun countsPacketsUptimeAndQuiet() {
        val w = ObserverWatch(0)
        w.sample(0, true, 100)        // first sample only sets the base
        w.sample(60_000, true, 110)
        w.sample(120_000, false, 0)   // radio dropped
        w.sample(180_000, true, 5)    // counter restarted after reconnect
        val s = w.summary(240_000)
        assertEquals(15, s.packetsTotal)
        assertEquals(1, s.drops)
        assertEquals(Health.OK, s.health)
        assertEquals(50, s.radioUpPct)   // up for 0-120 s of the 240 s
        assertEquals(15, s.perHour.last())
        assertEquals(Health.QUIET, w.summary(180_000 + 31 * 60_000).health)
    }

    @Test fun noRadio() {
        val w = ObserverWatch(0)
        w.sample(0, false, 0)
        assertEquals(Health.STARTING, w.summary(30_000).health)
        assertEquals(Health.NO_RADIO, w.summary(5 * 60_000).health)
    }

    @Test fun demoDayLooksLikeADay() {
        val s = ObserverWatch.demo(100 * h).summary(100 * h)
        assertEquals(24, s.perHour.size)
        assertTrue(s.packetsTotal > 200)
        assertEquals(1, s.drops)
        assertTrue(s.radioUpPct in 90..99)
        assertEquals("1 d 2 h", ObserverWatch.duration(26 * h + 17 * 60_000))
        assertEquals("2 h 05 m", ObserverWatch.duration(2 * h + 5 * 60_000))
    }
}
