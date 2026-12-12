package meshsurvey.core

import meshsurvey.core.status.LiveStats
import meshsurvey.core.status.TableLayout
import meshsurvey.core.status.TableLayout.Col
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiveLayoutTest {
    private val cols = listOf(Col("time", 70, priority = 0), Col("from", 100, 2f, priority = 1), Col("type", 90, 1f, priority = 2),
        Col("snr", 56, priority = 3), Col("relay", 44, priority = 9))

    @Test fun wideWindowsShowEveryColumnAndFillTheWidth() {
        val p = TableLayout.fit(cols, 1000)
        assertEquals(listOf("time", "from", "type", "snr", "relay"), p.map { it.key })
        assertEquals(1000, p.sumOf { it.widthDp } + 1)          // rounding down leaves at most a dp per weighted column
        assertEquals(70, p.first { it.key == "time" }.widthDp)   // fixed columns keep their width
        assertEquals(true, p.first { it.key == "from" }.widthDp > p.first { it.key == "type" }.widthDp)
    }

    @Test fun narrowWindowsDropTheLeastImportantColumnsFirst() {
        assertEquals(listOf("time", "from", "type", "snr"), TableLayout.fit(cols, 330).map { it.key })
        assertEquals(listOf("time", "from"), TableLayout.fit(cols, 200).map { it.key })
        assertEquals(listOf("time"), TableLayout.fit(cols, 20).map { it.key })   // never empty
    }

    @Test fun liveStatsSummarizeRecentReceptions() {
        val now = 10 * 60_000L
        val rx = listOf(LiveStats.Rx(now - 10_000, 0, -5.0), LiveStats.Rx(now - 20_000, 2, 3.0), LiveStats.Rx(now - 30_000, 0, 1.0),
            LiveStats.Rx(now - 9 * 60_000, null, null))
        val s = LiveStats.summarize(rx, now)
        assertEquals(67, s.directPct)
        assertEquals(1.0, s.medianSnr)
        assertEquals(0.6, s.perMinute, 1e-9)
        assertNull(LiveStats.summarize(emptyList(), now).directPct)
    }
}
