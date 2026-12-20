package meshsurvey.core.sky

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkyMathTest {
    // 2024-06-21 20:00 UTC and 2024-03-20 03:06 UTC
    private val june21 = 1_718_999_400_000L - 1_718_999_400_000L % 86_400_000L + 20 * 3_600_000L
    private val equinox = 1_710_904_000_000L - 1_710_904_000_000L % 86_400_000L + 3 * 3_600_000L + 6 * 60_000L

    @Test fun sunMatchesTheCameraAppsChecks() {
        val (az, el) = SunPosition.at(june21, 38.0, -120.0)
        assertEquals(180.0, az, 5.0); assertEquals(75.4, el, 1.0)
        assertEquals(0.0, deg(SunPosition.equatorial(SunPosition.julianDay(equinox)).second), 0.05)
    }

    @Test fun projectionIsTheInverseOfDirection() {
        for ((u, v) in listOf(0.0 to 0.0, 0.5 to -0.3, -0.9 to 0.8)) for (roll in listOf(0.0, 12.0, -30.0)) {
            val (b, e) = ViewGeometry.direction(355.0, 10.0, roll, 60.0, 80.0, u, v)
            val p = assertNotNull(ViewGeometry.project(355.0, 10.0, roll, 60.0, 80.0, b, e))
            assertEquals(u, p.first, 1e-9); assertEquals(v, p.second, 1e-9)
        }
        assertNull(ViewGeometry.project(0.0, 0.0, 0.0, 60.0, 80.0, 180.0, 0.0), "behind the camera")
        assertEquals(60.0 to 80.0, ViewGeometry.screenFov(80.0, 60.0, landscapeScreen = false))
    }

    @Test fun phoneUprightFacingNorthIsBearingZeroLevel() {
        val r = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, -1.0, 0.0, 1.0, 0.0)
        val p = CameraPose.compute(r, ScreenRotation.ROT_0)
        assertEquals(BearingStatus.MEASURED, p.bearingStatus)
        assertEquals(0.0, p.bearingDeg!!, 1e-9); assertEquals(0.0, p.elevationDeg, 1e-9); assertEquals(0.0, p.rollDeg!!, 1e-9)
        val flat = CameraPose.compute(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), ScreenRotation.ROT_0)
        assertEquals(-90.0, flat.elevationDeg, 1e-9); assertNull(flat.rollDeg, "roll is undefined straight down")
        assertEquals(12.0, Declination.trueBearing(355.0, 17.0)!!, 1e-9)
    }

    @Test fun filterNeverSwingsThroughSouthAtNorth() {
        val f = PoseFilter()
        f.update(0, 359.0, 0.0, 0.0)
        val p = f.update(20_000_000, 1.0, 0.0, 0.0)
        val b = p.bearingDeg!!
        assertTrue(b > 355 || b < 5, "bearing $b")
    }

    @Test fun skylineSplitsClearBlockedAndUnsurveyed() {
        val day = SunArc.day(june21 - 20 * 3_600_000L + 7 * 3_600_000L, june21 + 4 * 3_600_000L + 7 * 3_600_000L, 38.0, -120.0)
        val flat = SunArc.exposure(day, null)
        assertTrue(flat.flatAssumed && flat.aboveHorizonMin in 14 * 60..15 * 60 + 30, "${flat.aboveHorizonMin}")
        assertEquals(flat.aboveHorizonMin, flat.clearMin)
        var sky = Skyline(38.0, -120.0, june21)
        for (b in 0 until 180) sky = sky.with(Skyline.binCentre(b), 0.0)
        assertEquals(flat.clearMin, SunArc.exposure(day, sky).clearMin, "a traced flat horizon matches the assumption")
        val tall = (0 until 180).fold(sky) { s, b -> if (Skyline.binCentre(b) in 60.0..140.0) s.with(Skyline.binCentre(b), 30.0) else s }
        val shaded = SunArc.exposure(day, tall)
        assertTrue(shaded.blockedMin > 0 && shaded.clearMin < flat.clearMin)
        val partial = (0 until 180).fold(tall) { s, b -> if (Skyline.binCentre(b) > 200) s.without(Skyline.binCentre(b)) else s }
        val p = SunArc.exposure(day, partial)
        assertTrue(p.unsurveyedMin > 0, "a blank sector stays unknown")
        assertEquals(p.aboveHorizonMin, p.clearMin + p.blockedMin + p.unsurveyedMin)
        assertEquals(flat.aboveHorizonMin, p.aboveHorizonMin, "the trace never moves the calculated Sun")
    }

    @Test fun skylineSavesAndOnlyAppliesNearWhereItWasTraced() {
        val s = Skyline(38.0, -120.0, 1L, label = "roof").with(181.0, 12.5).with(359.9, 3.0)
        assertEquals(12.5, s.elevationAt(180.5)); assertEquals(3.0, s.elevationAt(358.1)); assertNull(s.elevationAt(90.0))
        assertEquals(listOf(s), Skyline.decode(Skyline.encode(listOf(s))))
        assertTrue(s.validAt(38.0001, -120.0)); assertTrue(!s.validAt(38.001, -120.0))
        assertEquals(s, Skyline.nearest(listOf(s), 38.0001, -120.0))
    }

    @Test fun yearFromATime() {
        assertEquals(2024, SunArc.yearOf(june21)); assertEquals(1970, SunArc.yearOf(0)); assertEquals(2026, SunArc.yearOf(1_798_675_200_000L - 1))
        assertEquals(2027, SunArc.yearOf(1_798_761_600_000L))
    }

    @Test fun lookAngleToAMastOnAHill() {
        val la = LookAngle.of(38.0, -120.0, 500.0, 38.009, -120.0, 600.0)
        assertEquals(1000.0, la.distanceM, 5.0); assertTrue(abs(la.bearingDeg) < 0.1 || abs(la.bearingDeg - 360) < 0.1)
        assertEquals(5.7, la.elevationDeg!!, 0.1)
        assertNull(LookAngle.of(38.0, -120.0, null, 38.009, -120.0, 600.0).elevationDeg, "no height: bearing only")
    }
}
