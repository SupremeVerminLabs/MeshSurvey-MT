package meshsurvey.core

import meshsurvey.core.abtest.ActivityMeter
import meshsurvey.core.abtest.AdaptiveKind
import meshsurvey.core.abtest.AdaptivePings
import meshsurvey.core.abtest.AdaptiveScheduler
import meshsurvey.core.abtest.BeaconRestart
import meshsurvey.core.abtest.ObserverAck
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdaptivePingsTest {
    private val air = 400.0          // ms per ping (worst case)
    private val m = 1.0 / 111_320.0  // one metre of latitude in degrees

    /** Runs the scheduler second by second; returns the times (s) of the pings sent. */
    private fun run(s: AdaptiveScheduler, seconds: Int, activity: (Int) -> Double? = { 1.0 }, pos: (Int) -> Pair<Double, Double>): List<Int> {
        val out = ArrayList<Int>()
        for (t in 0..seconds) {
            val now = t * 1000L
            val (la, lo) = pos(t); s.onPosition(now, la, lo)
            val d = s.decide(now, activity(t), air)
            if (d.send) { s.recordSend(now, air, d); out += t }
        }
        return out
    }

    @Test fun parkedNodeBacksOffInRoundedStepsUpToTheFixedTwoHourCap() {
        val s = AdaptiveScheduler(AdaptiveKind.MOBILE, minS = 15, maxS = 60)
        // GPS jitter of a few metres must not count as moving
        val sends = run(s, 6 * 3600, pos = { t -> Pair(38.0 + (t % 7) * 3 * m, -122.0) })
        val gaps = sends.zipWithNext { a, b -> b - a }
        assertEquals(0, sends.first())                                   // first square: immediate
        assertEquals(listOf(30, 45, 60, 90, 150, 240, 360, 600, 900, 1200, 1800, 2700, 3600, 5400), gaps.take(14))
        assertTrue(gaps.drop(14).all { it == 7200 })
        assertFalse(s.moving)
    }

    @Test fun drivingPingsOnEveryNewSquareButNeverFasterThanTheMinimum() {
        val s = AdaptiveScheduler(AdaptiveKind.MOBILE, minS = 15, maxS = 60)
        // 10 m/s north: a new 37 m square every ~4 s; quiet channel, after the 5-minute learning period
        val sends = run(s, 1200, pos = { t -> Pair(38.0 + t * 10 * m, -122.0) })
        val late = sends.filter { it > 360 }.zipWithNext { a, b -> b - a }
        assertTrue(late.all { it == 15 }, "quiet channel → user minimum: $late")
        val early = sends.filter { it in 1..299 }.zipWithNext { a, b -> b - a }
        assertTrue(early.all { it >= 30 }, "first 5 minutes: at least 30 s: $early")
    }

    @Test fun stoppingAtALightDoesNotKeepPingingAndANewSquarePingsAtOnce() {
        val s = AdaptiveScheduler(AdaptiveKind.MOBILE, minS = 15, maxS = 60)
        // drive 400 s, park 600 s, drive on
        fun y(t: Int) = when { t < 400 -> t * 10.0; t < 1000 -> 4000.0; else -> 4000.0 + (t - 1000) * 10.0 }
        val sends = run(s, 1100, pos = { t -> Pair(38.0 + y(t) * m, -122.0) })
        val parked = sends.filter { it in 420..999 }
        assertTrue(parked.size <= 6, "parked: $parked")               // 30, 45, 60, 90, 150 … s apart
        val resumed = sends.first { it >= 1000 }
        assertTrue(resumed - 1000 <= 5, "pinged on entering a new square: $resumed")
    }

    @Test fun busyChannelPausesAndModerateActivitySlowsTowardsTheMaximum() {
        val busy = AdaptiveScheduler(AdaptiveKind.MOBILE)
        assertTrue(run(busy, 900, activity = { 30.0 }, pos = { t -> Pair(38.0 + t * 10 * m, -122.0) }).isEmpty())
        val s = AdaptiveScheduler(AdaptiveKind.MOBILE, minS = 15, maxS = 60)
        s.start(0)
        assertEquals(15, s.movingIntervalS(400_000, 5.0))
        assertEquals(37, s.movingIntervalS(400_000, 17.5))
        assertEquals(60, s.movingIntervalS(400_000, 25.0))
        assertEquals(30, s.movingIntervalS(400_000, null))             // unknown activity: no faster than 30 s
    }

    @Test fun rollingAirtimeAndHourlyCapsHold() {
        // a slow preset (2.5 s per ping worst case): 3 % of 10 min = 18 s → at most 7 pings in any 10 minutes
        val s = AdaptiveScheduler(AdaptiveKind.MOBILE, minS = 15, maxS = 15)
        val heavy = 2500.0
        val sends = ArrayList<Int>()
        for (t in 0..3600) {
            s.onPosition(t * 1000L, 38.0 + t * 10 * m, -122.0)
            val d = s.decide(t * 1000L, 1.0, heavy)
            if (d.send) { s.recordSend(t * 1000L, heavy, d); sends += t }
        }
        for (start in 0..3000) assertTrue(sends.count { it in start until start + 600 } <= 7)
        assertTrue(sends.size <= AdaptivePings.MAX_PER_HOUR)
    }

    @Test fun beaconIsSteadyAndNeverFasterThanOneMinute() {
        val s = AdaptiveScheduler(AdaptiveKind.BEACON, minS = 20)
        assertEquals(60, s.minS)
        val sends = run(s, 600, pos = { Pair(38.0, -122.0) })
        assertTrue(sends.zipWithNext { a, b -> b - a }.all { it == 60 })
    }

    @Test fun activityMeterNeedsAFullWindowFirst() {
        val a = ActivityMeter()
        a.start(0)
        a.onHeard(1000, 600.0)
        assertNull(a.pct(300_000))
        a.onHeard(599_000, 5400.0)
        assertEquals(1.0, a.pct(600_000)!!, 0.001)
    }

    @Test fun beaconRestartOnlyFromTheApprovedNodeWithPinOnceAndLimited() {
        val r = BeaconRestart(pin = 123456, peer = 0xAAL, manualStartWallMs = 0)
        assertNotNull(r.check(0xBBL, 1, "restart 123456", 1000))         // other node
        assertNotNull(r.check(0xAAL, 2, "restart 654321", 1000))         // wrong PIN
        assertNull(r.check(0xAAL, 3, "Restart 123456", 1000))
        assertNotNull(r.check(0xAAL, 3, "Restart 123456", 2000))         // replayed packet
        assertNotNull(r.check(0xAAL, 4, "restart 123456", 25 * 3600_000L))
        for (id in 5L..9L) assertNull(r.check(0xAAL, id, "restart 123456", 2000))
        assertNotNull(r.check(0xAAL, 10, "restart 123456", 2000))        // limit of 6
        assertEquals("not a restart command", r.check(0xAAL, 11, "hello", 2000))
    }

    @Test fun observerAckRepliesWithLastFiveCharactersAndNeverLoops() {
        val a = ObserverAck()
        assertEquals("st 42", a.reply(1, "ping test 42", 0)); a.recordSent(1, 0)
        assertNull(a.reply(2, "hello", 20_000))                           // ≤ 5 characters (an ack): never answered
        assertNull(a.reply(1, "ping test 43", 20_000))                    // same sender within 30 s
        assertNull(a.reply(2, "another one", 5_000))                      // 15 s overall spacing
        assertEquals("r one", a.reply(2, "another one", 20_000))
    }
}
