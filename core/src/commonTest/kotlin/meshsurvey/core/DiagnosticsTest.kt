package meshsurvey.core

import meshsurvey.core.log.LoggerStats
import meshsurvey.core.toolkit.Diagnostics
import meshsurvey.core.toolkit.Diagnostics.Level
import meshsurvey.core.toolkit.RadioSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiagnosticsTest {
    @Test fun disconnectedRadioIsTheFirstProblemAndRadioChecksAreSkipped() {
        val c = Diagnostics.checks(Diagnostics.Input("app", "Windows", "now", connected = false, radioState = "FAILED", radioDetail = "COM3 busy"))
        assertEquals(Level.BAD, c.first().level)
        assertTrue("COM3 busy" in c.first().detail)
        assertTrue(c.none { it.title.startsWith("Region") || it.title.startsWith("Nodes") })
    }

    @Test fun demoFlagsTheHighHopLimitLowPositionShareAndNoise() {
        val c = Diagnostics.checks(Diagnostics.demo("t")).associateBy { it.title }
        assertEquals(Level.WARN, c.getValue("Hop limit 6").level)
        assertEquals(Level.WARN, c.getValue("Many receptions without a position").level)
        assertEquals(Level.WARN, c.getValue("Noisy here: -91 dBm").level)
        assertEquals(Level.INFO, c.getValue("Many packets the radio couldn't read").level)
        assertEquals(Level.WARN, c.getValue("Repeaters to look at").level)
    }

    @Test fun unsetRegionAndTransmitOffAreCalledOut() {
        val i = Diagnostics.Input("app", "Android", "now", connected = true, radioState = "READY",
            settings = listOf(RadioSnapshot.Field("region", "Region", "UNSET"), RadioSnapshot.Field("tx", "Transmit allowed", "no")))
        val c = Diagnostics.checks(i).associateBy { it.title }
        assertEquals(Level.BAD, c.getValue("Region not set").level)
        assertEquals(Level.WARN, c.getValue("Transmit is off").level)
        assertEquals(Level.WARN, c.getValue("Firmware not reported").level)
    }

    @Test fun reportLeavesOutPositionsAlwaysAndIdsUnlessAsked() {
        val i = Diagnostics.demo("t").copy(events = listOf("Fix 38.912345, -120.811234 from !0d000002"))
        val hidden = Diagnostics.report(i, includeIds = false)
        assertFalse("38.912345" in hidden); assertFalse("-120.811234" in hidden)
        assertFalse("!0d000002" in hidden); assertFalse("Demo Rover" in hidden)
        assertTrue("(position)" in hidden && "!(id)" in hidden)
        val shown = Diagnostics.report(i, includeIds = true)
        assertTrue("!0d000002" in shown && "Demo Rover" in shown)
        assertFalse("38.912345" in shown)
    }

    @Test fun cleanSetupSaysNothingWrong() {
        val i = Diagnostics.Input("app", "Android", "now", connected = true, radioState = "READY", hardware = "RAK4631",
            settings = listOf(RadioSnapshot.Field("firmware", "Firmware", "2.6"), RadioSnapshot.Field("region", "Region", "US")),
            stats = LoggerStats(logged = 10, withPosition = 10), gpsHasFix = true, noiseFloorDbm = -110, nodesKnown = 5, nodesHeardLastHour = 3)
        assertTrue(Diagnostics.checks(i).none { it.level == Level.BAD || it.level == Level.WARN })
        assertTrue("Nothing wrong found" in Diagnostics.report(i, false))
    }
}
