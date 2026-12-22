package meshsurvey.ui.instruments

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InstrumentPrefsTest {
    @Test fun nothingStoredOrDamagedGivesEveryViewOnAtHighQuality() {
        for (t in listOf(null, "", "garbage\n=\nquality=TURBO\nrack=maybe")) {
            val p = InstrumentPrefs.load(t)
            assertTrue(Instrument.entries.all { p.chosen(it) }, "$t")
            assertEquals(Quality.HIGH, p.quality)
            assertFalse(p.radiosAsRack)
        }
    }

    @Test fun everySettingSurvivesARestart() {
        val p = InstrumentPrefs().choose(Instrument.WATERFALL, false).choose(Instrument.HUD, false)
            .copy(quality = Quality.LOW, radiosAsRack = true, hudItems = listOf("heading", "speed"))
        assertEquals(p, InstrumentPrefs.load(p.text()))
    }

    @Test fun minimalHidesEveryViewAndEachSwitchWorksOnItsOwn() {
        val p = InstrumentPrefs().choose(Instrument.ARENA, false)
        assertTrue(Instrument.entries.none { p.shown(it, Detail.MINIMAL) })
        assertFalse(p.shown(Instrument.ARENA, Detail.ENHANCED))
        assertTrue(p.shown(Instrument.RACK, Detail.STANDARD))
        assertTrue(p.more(Detail.ENHANCED)); assertFalse(p.more(Detail.STANDARD))
    }

    @Test fun lowQualityHasNoDepthShadingOrMotion() {
        val low = InstrumentPrefs(quality = Quality.LOW)
        assertFalse(low.depth); assertFalse(low.shading); assertFalse(low.animate(true))
        val mid = InstrumentPrefs(quality = Quality.MEDIUM)
        assertTrue(mid.depth); assertFalse(mid.shading); assertTrue(mid.animate(true)); assertFalse(mid.animate(false))
    }

    private fun unit(more: Boolean = false, batt: Int? = 87, volts: Double? = null, at: Long? = 9_000_000, rx: Long? = 9_990_000) =
        RackUnits.of("1", "Ridge", "RAK4631", "MESHTASTIC", "Bluetooth LE", LinkLamp.READY, false, 42, rx, -97, 6.26,
            batt, volts, 18.0, 1.5, at, "2.6.11", "LONG_FAST", 1, 0, nowMs = 10_000_000, more = more)

    @Test fun radioReportsAreMarkedReportedAndOwnMeasurementsMeasured() {
        val u = unit()
        assertEquals(Origin.REPORTED, u.reading("batt")!!.origin)
        assertEquals("87 %", u.reading("batt")!!.value)
        assertEquals(Origin.MEASURED, u.reading("rssi")!!.origin)
        assertEquals("-97 dBm", u.reading("rssi")!!.value)
        assertEquals("6.3 dB", u.reading("snr")!!.value)
        assertEquals("10 s ago", u.reading("heard")!!.value)
        assertNull(u.reading("fw"), "firmware only with Show more GUI")
        val more = unit(more = true)
        assertEquals(Origin.REPORTED, more.reading("fw")!!.origin)
        assertEquals(Origin.MEASURED, more.reading("drops")!!.origin)
    }

    @Test fun missingValuesAreUnknownNotZeroAndOldBatteryIsSaidOld() {
        val u = RackUnits.of("2", "radio", null, "MESHCORE", null, LinkLamp.CONNECTING, false, 0, null, null, null,
            null, null, null, null, null, null, null, 0, 0, nowMs = 1_000, more = true)
        for (k in listOf("batt", "rssi", "snr", "heard", "chutil", "airtx", "fw", "preset"))
            assertEquals(Origin.UNKNOWN, u.reading(k)!!.origin, k)
        assertEquals("--", u.reading("batt")!!.value)
        assertEquals("4.05 V (old)", unit(batt = null, volts = 4.051, at = 1_000).reading("batt")!!.value)
        assertEquals("External", unit(batt = 101).reading("batt")!!.value)
    }

    @Test fun meterAndAgeText() {
        assertEquals(0, RackUnits.bars(null)); assertEquals(0, RackUnits.bars(-140))
        assertEquals(10, RackUnits.bars(-40)); assertEquals(5, RackUnits.bars(-90))
        assertEquals("now", RackUnits.ago(500)); assertEquals("4 min ago", RackUnits.ago(245_000)); assertEquals("2 h ago", RackUnits.ago(7_300_000))
    }
}
