package meshsurvey.core.sky

import meshsurvey.core.plan.LinkPlan
import kotlin.math.abs
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkylineCheckTest {
    private fun r1(v: Double) = round(v * 10) / 10

    @Test fun astraFixtureGaps() {
        // Target +1.2°, terrain horizon +0.5°, traced canopy +1.6°.
        val terrain = SkylineCheck.gap(1.2, 0.5, 0.3)
        assertEquals(0.7, r1(terrain.deg!!)); assertEquals(SkylineCheck.Status.ABOVE, terrain.status)
        assertEquals("+0.7°", SkylineCheck.degText(terrain.deg!!, 0.3))
        val canopy = SkylineCheck.gap(1.2, 1.6, 0.3)
        assertEquals(-0.4, r1(canopy.deg!!)); assertEquals(SkylineCheck.Status.BELOW, canopy.status)
        assertEquals("−0.4°", SkylineCheck.degText(canopy.deg!!, 0.3))
    }

    @Test fun poseUncertaintyBiggerThanTheGapIsUnresolved() {
        assertEquals(SkylineCheck.Status.UNRESOLVED, SkylineCheck.gap(1.2, 1.6, 0.5).status)
        assertEquals(SkylineCheck.Status.UNKNOWN, SkylineCheck.gap(1.2, null, 0.3).status)
        assertEquals("0°", SkylineCheck.degText(-0.4, 1.0))   // no decimals without a usable alignment
        assertEquals("+1°", SkylineCheck.degText(1.2, 2.0))
    }

    @Test fun horizonFromAProfile() {
        // Flat 100 m ground with one 150 m bump 1 km out on a 10 km path; eye 2 m up; huge k so the curve is negligible.
        val prof = List(101) { if (it == 10) 150.0 else 100.0 }
        val h = assertNotNull(SkylineCheck.horizon(prof, 10_000.0, 2.0, k = 1e9))
        assertEquals(1000.0, h.atM)
        assertEquals(r1(kotlin.math.atan(48.0 / 1000) * 180 / kotlin.math.PI), r1(h.angleDeg))
        assertNull(SkylineCheck.horizon(prof.mapIndexed { i, v -> if (i == 50) null else v }, 10_000.0, 2.0))
        val t = SkylineCheck.targetAngle(prof, 10_000.0, 2.0, 20.0, k = 1e9)!!
        assertEquals(r1(kotlin.math.atan(18.0 / 10_000) * 180 / kotlin.math.PI), r1(t))
    }

    @Test fun curvatureLowersFarPoints() {
        val flat = SkylineCheck.angleDeg(0.0, 20_000.0, 0.0, k = 1e9)
        val curved = SkylineCheck.angleDeg(0.0, 20_000.0, 0.0)
        assertTrue(abs(flat) < 1e-6); assertTrue(curved < -0.05)
    }

    @Test fun destinationRoundTrips() {
        val (la, lo) = SkylineCheck.destination(38.9, -120.8, 74.0, 8000.0)
        assertEquals(8000.0, round(LinkPlan.distanceM(38.9, -120.8, la, lo)))
        assertEquals(74.0, round(LinkPlan.bearingDeg(38.9, -120.8, la, lo)))
    }

    @Test fun horizonAlongReadsTheTerrain() {
        val h = SkylineCheck.horizonAlong({ la, lo -> if (LinkPlan.distanceM(38.9, -120.8, la, lo) in 900.0..1100.0) 150.0 else 100.0 },
            38.9, -120.8, 2.0, 90.0, 5000.0, stepM = 50.0, k = 1e9)!!
        assertTrue(h.atM in 850.0..1150.0, "${h.atM}")
        assertTrue(h.angleDeg > 2.0)
        assertNull(SkylineCheck.horizonAlong({ _, _ -> null }, 38.9, -120.8, 2.0, 90.0, 5000.0))
        assertEquals(31, SkylineCheck.fan(74.0).size); assertEquals(44.0, SkylineCheck.fan(74.0).first())
    }

    @Test fun canopyIsJudgedFromThePhoneNotTheMastTop() {
        // Review example: a 20 m mast, 15 m trees 100 m away toward B, B (20 m) 8 km off on level ground.
        val level = List(81) { 0.0 }
        val fromMast = SkylineCheck.targetAngle(level, 8_000.0, 20.0, 20.0)!!
        assertEquals(-0.03, round(fromMast * 100) / 100)
        assertEquals(-2.9, r1(SkylineCheck.angleDeg(20.0, 100.0, 15.0)))            // the trees seen from the mast top
        val canopy = SkylineCheck.angleDeg(SkylineCheck.PHONE_EYE_M, 100.0, 15.0)   // the same trees traced with the phone
        assertEquals(7.7, r1(canopy))
        val fromPhone = SkylineCheck.targetAngle(level, 8_000.0, SkylineCheck.PHONE_EYE_M, 20.0)!!
        assertEquals(0.1, r1(fromPhone))
        // From where the trace was made the trees do block; the gap is measured between angles from the same eye.
        assertEquals(-7.6, r1(SkylineCheck.gap(fromPhone, canopy, 0.3).deg!!))
        // A short link shows why mixing eyes is wrong: B (6 m) 500 m away, a low tree line traced at +0.2°.
        val short = List(11) { 0.0 }
        val mixed = SkylineCheck.gap(SkylineCheck.targetAngle(short, 500.0, 20.0, 6.0), 0.2, 0.1)
        val same = SkylineCheck.gap(SkylineCheck.targetAngle(short, 500.0, SkylineCheck.PHONE_EYE_M, 6.0), 0.2, 0.1)
        assertEquals(SkylineCheck.Status.BELOW, mixed.status)    // what the screen said before
        assertEquals(SkylineCheck.Status.ABOVE, same.status)     // the phone really sees the target above that line
    }
}
