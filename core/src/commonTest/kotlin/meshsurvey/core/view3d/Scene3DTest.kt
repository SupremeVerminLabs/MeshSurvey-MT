package meshsurvey.core.view3d

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Scene3DTest {
    private val frame = LocalFrame(38.9, -120.8)

    @Test fun localFrameRoundTrips() {
        assertEquals(0.0, frame.x(-120.8)); assertTrue(abs(frame.y(38.91) - 1113.2) < 0.5)
        assertTrue(abs(frame.lat(frame.y(38.95)) - 38.95) < 1e-9); assertTrue(abs(frame.lon(frame.x(-120.7)) + 120.7) < 1e-9)
    }

    @Test fun missingTerrainSitsAtTheMeanNotSeaLevel() {
        val g = HeightGrid.sample(frame, 3, 1000.0) { la, _ -> if (la > 38.9) 800.0 else if (la < 38.9) null else 600.0 }
        assertEquals(6, g.known)
        assertEquals(700.0, g[0, 0])          // unknown south row → mean of the six known
        assertEquals(800.0, g[2, 2])
        assertEquals(700.0, g.at(0.0, 500.0)) // halfway between the middle row (600) and the north row (800)
    }

    @Test fun aSteepSlopeFacingTheSunIsBrighterThanOneFacingAway() {
        assertTrue(Shade.light(-1.0, 1.0, 1.0) > Shade.light(1.0, -1.0, 1.0))
        assertEquals(0.35, Shade.light(1.0, -1.0, 0.0), 1e-9)
        assertEquals(0x3E7B47, Shade.height(0.0)); assertEquals(0xE8E2D6, Shade.height(1.0))
    }

    @Test fun theCameraSeesTheCentreAndHidesWhatIsBehindIt() {
        val o = Orbit()
        val c = assertNotNull(o.project(0.0, 0.0, 100.0, 1000.0, 100.0, 800f, 600f))
        assertTrue(abs(c.x - 400f) < 0.01f && abs(c.y - 300f) < 0.01f)
        // Something far behind the camera (to the south, below) is not drawn.
        assertNull(Orbit(yawDeg = 0.0, pitchDeg = 10.0, distance = 1.2).project(0.0, -5000.0, 100.0, 1000.0, 100.0, 800f, 600f))
        // Higher ground draws higher on screen.
        val up = assertNotNull(o.project(0.0, 0.0, 400.0, 1000.0, 100.0, 800f, 600f))
        assertTrue(up.y < c.y)
        assertEquals(85.0, o.turned(0f, 1000f).pitchDeg); assertEquals(6.0, o.zoomed(0.01f).distance)
    }

    @Test fun groundMeshIsSortedBackToFrontWithWalls() {
        val g = HeightGrid.sample(frame, 6, 1000.0) { la, lo -> 500 + (la - 38.9) * 20_000 + (lo + 120.8) * 5_000 }
        val m = Ground.mesh(g, Orbit(), 800f, 600f)
        assertEquals(25 + 4 * 5, m.size); assertEquals(m.size * 8, m.positions.size)
        assertTrue(m.colors.all { it in 0..0xFFFFFF })
        assertEquals(20.0, Ground.contourStep(150.0)); assertEquals(1.0, Ground.contourStep(0.0))
        assertEquals(0x71F3CD, snrBand(0.0)); assertEquals(0x72BDFF, snrBand(-6.0)); assertEquals(0xFFBC70, snrBand(-8.5)); assertEquals(0x8190A3, snrBand(null))
    }

    @Test fun astraReliefFixtureMedianIsMinusEightPointFive() {
        assertEquals(-8.5, meshsurvey.core.analysis.Stats.median(listOf(-12.0, -10.0, -9.5, -9.0, -8.0, -8.0, -7.5, -6.5)))
    }
}
