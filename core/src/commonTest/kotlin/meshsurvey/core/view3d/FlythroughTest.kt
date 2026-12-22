package meshsurvey.core.view3d

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlythroughTest {
    private fun p(s: Long, x: Double, y: Double) = Flythrough.Point(s * 1000, x, y)
    private fun near(a: Double, b: Double, tol: Double = 0.5) = assertTrue(abs(a - b) <= tol, "$a vs $b")

    @Test fun longStopsAreShortened() {
        val t = listOf(p(0, 0.0, 0.0), p(30, 100.0, 0.0), p(3630, 100.0, 0.0), p(3660, 200.0, 0.0))
        val play = Flythrough.playTimes(t)
        assertEquals(listOf(0L, 30_000L, 32_000L, 62_000L), play.toList())   // the parked hour plays as 2 s
    }

    @Test fun poseMovesAlongTheRouteAndFacesTravel() {
        val t = listOf(p(0, 0.0, 0.0), p(60, 0.0, 600.0), p(120, 600.0, 600.0))   // north, then east
        val play = Flythrough.playTimes(t)
        val a = assertNotNull(Flythrough.at(t, play, 0.25))
        near(a.y, 300.0); near(a.x, 0.0); near(a.headingDeg, 0.0)
        val b = assertNotNull(Flythrough.at(t, play, 0.75))
        near(b.x, 300.0); near(b.y, 600.0); near(b.headingDeg, 90.0)
        assertEquals(90_000L, b.ms)
        val end = assertNotNull(Flythrough.at(t, play, 1.0))
        near(end.x, 600.0); near(end.headingDeg, 90.0)   // at the end it keeps the last direction
        assertNull(Flythrough.at(t.take(1), Flythrough.playTimes(t.take(1)), 0.5))
    }

    @Test fun receptionsAppearWhenRecorded() {
        val ev = listOf(Flythrough.Event(10_000, 0.0, 100.0, 4.0), Flythrough.Event(70_000, 100.0, 600.0, -8.0))
        assertEquals(1, Flythrough.shown(ev, 60_000).size)
        assertEquals(2, Flythrough.shown(ev, 70_000).size)
        assertEquals(0, Flythrough.shown(ev, 5_000).size)
    }

    @Test fun cameraFollowsAndEasesTheShortWay() {
        val o = Flythrough.camera(Flythrough.Pose(0, 50.0, 60.0, 270.0), Orbit(exaggeration = 4.0))
        assertEquals(50.0, o.lookX); assertEquals(60.0, o.lookY); assertEquals(270.0, o.yawDeg); assertEquals(4.0, o.exaggeration)
        near(Flythrough.ease(350.0, 10.0, 0.5), 0.0)
        near(Flythrough.ease(10.0, 350.0, 0.5), 0.0)
        near(Flythrough.bearing(0.0, 0.0, -1.0, 0.0), 270.0)
    }

    @Test fun lookPointShiftsTheProjection() {
        val centre = Orbit(yawDeg = 0.0, pitchDeg = 85.0).project(100.0, 0.0, 0.0, 1000.0, 0.0, 400f, 400f)!!
        val moved = Orbit(yawDeg = 0.0, pitchDeg = 85.0, lookX = 100.0).project(100.0, 0.0, 0.0, 1000.0, 0.0, 400f, 400f)!!
        assertTrue(centre.x > 200f + 1f); near(moved.x.toDouble(), 200.0, 1.0)   // the looked-at point lands mid-screen
    }
}
