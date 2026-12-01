package meshsurvey.core

import meshsurvey.core.map.MapFilter
import meshsurvey.core.map.Metric
import meshsurvey.core.map.TimeRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse

/** GUI-08: "Reset filters" clears the filter fields only; layers, display choices and the replay window stay as they are. */
class MapFilterResetTest {
    private val dirty = MapFilter(
        metric = Metric.RSSI, showGrid = false, showPoints = true, showTrack = false, showTests = false, showPingSenders = false,
        showAccuracy = true, cellM = 500, showKnown = false, showHeard = true, predictionId = 7, compare = false, showBands = false,
        toleranceDb = 3.0, showCommunity = true, window = 100L..200L,
        range = TimeRange.DAY, preset = "LONG_FAST", minSnr = 0.0, maxAccuracyM = 20.0, onlyMyDevices = true, receiverNode = 5L,
        protocol = "meshcore", heardGroups = setOf("mc:ab"))

    @Test fun clearsEveryFilterField() {
        val r = dirty.withFiltersCleared()
        assertEquals(TimeRange.ALL, r.range); assertNull(r.preset); assertNull(r.minSnr); assertNull(r.maxAccuracyM)
        assertFalse(r.onlyMyDevices); assertNull(r.receiverNode); assertNull(r.protocol); assertNull(r.heardGroups)
    }

    @Test fun keepsLayersDisplayChoicesAndTheReplayWindow() {
        val r = dirty.withFiltersCleared()
        assertEquals(dirty.copy(range = TimeRange.ALL, preset = null, minSnr = null, maxAccuracyM = null, onlyMyDevices = false,
            receiverNode = null, protocol = null, heardGroups = null), r)
        assertEquals(100L..200L, r.window); assertEquals(false, r.showPingSenders); assertEquals(true, r.showCommunity)
    }
}
