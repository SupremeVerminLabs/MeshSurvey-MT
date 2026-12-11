package meshsurvey.core

import meshsurvey.core.map.HeadingUp
import meshsurvey.core.map.MapTurn
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.util.Geo
import kotlin.math.cos
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Heading-up map: which way the map faces while moving, stopped, and with or without a compass; and turning the map. */
class HeadingUpTest {
    private val lat0 = 38.90; private val lon0 = -120.84
    private val mPerDegLat = 111_195.0
    private fun mPerDegLon() = mPerDegLat * cos(lat0 * PI / 180)

    /** A fix [north] and [east] metres from the start, at [t] ms. */
    private fun fix(north: Double, east: Double, t: Long, acc: Double = 5.0) =
        Fix(lat0 + north / mPerDegLat, lon0 + east / mPerDegLon(), acc, null, 1_764_000_000_000L + t, t, FixSource.GPS)

    private fun near(expected: Double, actual: Double?, tol: Double = 2.0) {
        assertTrue(actual != null && HeadingUp.diff(expected, actual) <= tol, "expected about $expected°, got $actual")
    }

    @Test fun bearingHelperPointsTheRightWay() {
        near(0.0, Geo.bearingDeg(38.9, -120.8, 39.0, -120.8), 0.01)
        near(90.0, Geo.bearingDeg(38.9, -120.8, 38.9, -120.7), 0.1)
        near(180.0, Geo.bearingDeg(38.9, -120.8, 38.8, -120.8), 0.01)
        near(270.0, Geo.bearingDeg(38.9, -120.8, 38.9, -120.9), 0.1)
    }

    @Test fun drivingEastFacesEast() {
        val h = HeadingUp()
        for (i in 0..5) h.onFix(fix(0.0, i * 15.0, i * 1000L))   // 15 m/s
        near(90.0, h.current(5000)); assertEquals(HeadingUp.Source.COURSE, h.source)
    }

    @Test fun walkingNorthFacesNorth() {
        val h = HeadingUp()
        for (i in 0..12) h.onFix(fix(i * 1.6, 0.0, i * 1000L))  // about 3.6 mph
        near(0.0, h.current(12_000))
    }

    @Test fun gpsWanderWhileStandingStillGivesNoDirection() {
        val h = HeadingUp()
        val wobble = listOf(0.0 to 0.0, 2.0 to -1.5, -1.0 to 2.5, 3.0 to 1.0, -2.5 to -2.0, 1.5 to 3.0, 0.5 to -3.0)
        wobble.forEachIndexed { i, (n, e) -> h.onFix(fix(n, e, i * 1000L, acc = 4.0)) }
        assertNull(h.current(7000)); assertEquals(HeadingUp.Source.NONE, h.source)
    }

    @Test fun poorFixesAreIgnored() {
        val h = HeadingUp()
        for (i in 0..5) h.onFix(fix(0.0, i * 15.0, i * 1000L, acc = 60.0))
        assertNull(h.current(5000))
    }

    @Test fun stoppedUsesTheCompassAfterTheHold() {
        val h = HeadingUp()
        for (i in 0..5) h.onFix(fix(0.0, i * 15.0, i * 1000L))
        h.onCompass(200.0, 6000)
        near(90.0, h.current(6000))                // just stopped: keep the direction of travel
        h.onCompass(200.0, 16_000)
        near(200.0, h.current(16_000)); assertEquals(HeadingUp.Source.COMPASS, h.source)
    }

    @Test fun noCompassKeepsTheLastHeadingInsteadOfSnappingNorth() {
        val h = HeadingUp()
        for (i in 0..5) h.onFix(fix(0.0, i * 15.0, i * 1000L))
        near(90.0, h.current(5000))
        near(90.0, h.current(60_000)); assertEquals(HeadingUp.Source.LAST, h.source)
    }

    @Test fun staleCompassIsNotUsed() {
        val h = HeadingUp()
        h.onCompass(45.0, 1000)
        near(45.0, h.current(2000))
        near(45.0, h.current(10_000)); assertEquals(HeadingUp.Source.LAST, h.source)
    }

    @Test fun movingBeatsTheCompass() {
        val h = HeadingUp()
        for (i in 0..5) { h.onFix(fix(-i * 15.0, 0.0, i * 1000L)); h.onCompass(30.0, i * 1000L) }
        near(180.0, h.current(5000))
    }

    @Test fun blendTakesTheShortWayRound() {
        near(0.0, HeadingUp.blend(350.0, 10.0, 0.5), 0.001)
        near(355.0, HeadingUp.blend(10.0, 340.0, 0.5), 0.001)
        assertEquals(20.0, HeadingUp.diff(350.0, 10.0), 1e-9)
    }

    @Test fun northUpFrameIsTheScreen() {
        assertEquals(400f to 300f, MapTurn.frameSize(400f, 300f, 0.0))
        assertEquals(5.0 to -3.0, MapTurn.toFrame(5.0, -3.0, 0.0))
    }

    @Test fun turnedFrameCoversTheScreenCorners() {
        val (w, h) = MapTurn.frameSize(400f, 300f, 33.0)
        assertTrue(w >= 500f && h >= 500f)
    }

    @Test fun headingPointsUpOnTheScreen() {
        for (b in listOf(0.0, 37.0, 90.0, 200.0, 359.0)) {
            val (vx, vy) = MapTurn.headingVector(b)
            val (sx, sy) = MapTurn.toScreen(vx, vy, b)
            assertEquals(0.0, sx, 1e-9); assertEquals(-1.0, sy, 1e-9)
        }
    }

    @Test fun frameAndScreenAreInverses() {
        val (fx, fy) = MapTurn.toFrame(12.0, -7.0, 123.0)
        val (sx, sy) = MapTurn.toScreen(fx, fy, 123.0)
        assertEquals(12.0, sx, 1e-9); assertEquals(-7.0, sy, 1e-9)
    }
}
