package meshsurvey.core

import meshsurvey.core.map.MapViewMath
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Map view helpers: "fit to data" framing and a round-number scale bar. */
class MapViewMathTest {
    @Test fun noPointsGivesNoFit() = assertNull(MapViewMath.fit(emptyList(), 800f, 600f))

    @Test fun onePointCentresWithAStreetZoom() {
        val f = assertNotNull(MapViewMath.fit(listOf(38.7 to -120.8), 800f, 600f))
        assertEquals(38.7, f.lat, 1e-6); assertEquals(-120.8, f.lon, 1e-6); assertEquals(16.0, f.zoom, 1e-9)
    }

    @Test fun fitCentresOnTheMiddleAndAllPointsLandInsideTheView() {
        val pts = listOf(38.70 to -120.90, 38.80 to -120.70)
        val f = assertNotNull(MapViewMath.fit(pts, 800f, 600f))
        assertEquals(38.75, f.lat, 0.01); assertEquals(-120.80, f.lon, 1e-6)
        val world = 256.0 * 2.0.pow(f.zoom)
        val dx = abs(MapViewMath.mx(-120.70) - MapViewMath.mx(-120.90)) * world
        val dy = abs(MapViewMath.my(38.80) - MapViewMath.my(38.70)) * world
        assertTrue(dx <= 800 && dy <= 600, "span ${dx}x$dy must fit 800x600")
        assertTrue(dx > 400 || dy > 300, "should not zoom out far past the data")
    }

    @Test fun fitNeverZoomsPastStreetLevelOrOutPastTheWorld() {
        assertEquals(16.0, assertNotNull(MapViewMath.fit(listOf(38.0 to -120.0, 38.00001 to -120.00001), 800f, 600f)).zoom, 1e-9)
        assertEquals(2.0, assertNotNull(MapViewMath.fit(listOf(-60.0 to -170.0, 60.0 to 170.0), 800f, 600f)).zoom, 1e-9)
    }

    @Test fun scaleBarPicksARoundDistanceThatFitsTheWidth() {
        val s = MapViewMath.scaleBar(metersPerPx = 2.0, maxPx = 120f)
        assertEquals(200.0, s.meters, 0.0); assertEquals(100.0, s.px.toDouble(), 0.01)
        val big = MapViewMath.scaleBar(metersPerPx = 40.0, maxPx = 120f)
        assertEquals(2000.0, big.meters, 0.0)
        assertTrue(big.px <= 120f && big.px > 30f)
    }

    @Test fun scaleLabelsAreMetricAndImperial() {
        assertEquals("200 m", MapViewMath.label(200.0, false)); assertEquals("2 km", MapViewMath.label(2000.0, false))
        assertEquals("1 mi", MapViewMath.imperial(1609.0))
    }

    @Test fun imperialLabelIsTheRealLengthOfTheBarNotAnotherRoundNumber() {
        assertEquals("490 ft", MapViewMath.imperial(150.0))     // 492 ft
        assertEquals("660 ft", MapViewMath.imperial(200.0))     // 656 ft, was "500 ft"
        assertEquals("3300 ft", MapViewMath.imperial(1000.0))   // 3281 ft, was "2000 ft"
        assertEquals("33 ft", MapViewMath.imperial(10.0))       // 32.8 ft
        assertEquals("3 ft", MapViewMath.imperial(1.0))
        assertEquals("3.1 mi", MapViewMath.imperial(5000.0))
    }
}
