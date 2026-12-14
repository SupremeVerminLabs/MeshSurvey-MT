package meshsurvey.core.toolkit

import meshsurvey.core.map.MapFilter
import meshsurvey.core.map.Metric
import meshsurvey.core.map.TimeRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FilterChipsTest {
    private val all = MapFilter(range = TimeRange.DAY, preset = "LONG_FAST", minSnr = -5.0, maxAccuracyM = 20.0, onlyMyDevices = true,
        receiverNode = 0x1a2b3c4dL, protocol = "meshcore", heardGroups = setOf("mc:ab", "mc:cd"), metric = Metric.RSSI, showHeard = true)

    @Test fun everyFilterIsAChipInWordsAndLayersAreNot() {
        val c = FilterChips.chips(all) { "Base" }
        assertEquals(listOf("Radio Base", "MeshCore only", "Last 24 h", "Preset LONG_FAST", "SNR ≥ -5 dB", "GPS within 20 m",
            "My devices only", "2 nodes"), c.map { it.label })
        assertTrue(FilterChips.chips(MapFilter(metric = Metric.RSSI, showHeard = true, showGrid = false)).isEmpty())
    }

    @Test fun removingAChipClearsOnlyThatFilterAndAllChipsMatchReset() {
        var f = all
        for (chip in FilterChips.chips(all)) {
            val before = FilterChips.chips(f).size
            f = FilterChips.remove(f, chip.key)
            assertEquals(before - 1, FilterChips.chips(f).size)
            assertEquals(Metric.RSSI, f.metric); assertEquals(true, f.showHeard)
        }
        assertEquals(all.withFiltersCleared(), f)
    }
}
