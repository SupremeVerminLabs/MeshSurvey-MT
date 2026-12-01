package meshsurvey.core

import meshsurvey.core.map.MapTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** GUI-06: one rule for the Map's effective time interval; an absolute (replay) window overrides the relative Time control. */
class MapTimeTest {
    @Test fun relativeRangeCountsBackFromNow() = assertEquals(900L to null, MapTime.interval(null, 100L, 1_000L))
    @Test fun allTimeHasNoBounds() = assertEquals(null to null, MapTime.interval(null, null, 1_000L))
    @Test fun replayWindowOverridesTheRelativeRange() {
        // The 1 h control is set, but replay shows an old day: the window wins, and the end is exclusive.
        assertEquals(200L to 301L, MapTime.interval(200L..300L, 3_600_000L, 9_999_999L))
    }
    @Test fun windowIsReportedAsOverridingTheRange() {
        assertEquals(true, MapTime.windowOverrides(200L..300L, 3_600_000L))
        assertEquals(false, MapTime.windowOverrides(200L..300L, null))   // "All" next to a window hides nothing
        assertEquals(false, MapTime.windowOverrides(null, 3_600_000L))
    }
}
