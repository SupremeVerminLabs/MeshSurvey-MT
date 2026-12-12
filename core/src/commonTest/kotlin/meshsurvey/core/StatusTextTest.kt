package meshsurvey.core

import meshsurvey.core.model.FixSource
import meshsurvey.core.status.StatusText
import meshsurvey.core.status.StatusText.Activity
import meshsurvey.core.status.StatusText.RadioView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** One wording for radio activity and GPS state, shared by the map pill and the status bar. */
class StatusTextTest {
    private val ready = RadioView(RadioView.Kind.READY)
    private val lost = RadioView(RadioView.Kind.LOST)
    private val connecting = RadioView(RadioView.Kind.CONNECTING)

    @Test fun listeningSendingAndConnectionLossAreDistinct() {
        assertEquals(Activity.NO_RADIO to "No radio", StatusText.activity(emptyList(), sending = false))
        assertEquals(Activity.LISTENING to "Listening", StatusText.activity(listOf(ready), sending = false))
        assertEquals(Activity.LISTENING to "Listening · 2 radios", StatusText.activity(listOf(ready, ready), sending = false))
        assertEquals(Activity.SENDING to "Sending · listening", StatusText.activity(listOf(ready), sending = true))
        assertEquals(Activity.CONNECTION_LOST to "Connection lost", StatusText.activity(listOf(lost), sending = false))
        assertEquals(Activity.CONNECTION_LOST to "Connection lost (1 of 2)", StatusText.activity(listOf(ready, lost), sending = false))
        assertEquals(Activity.CONNECTING to "Connecting…", StatusText.activity(listOf(connecting), sending = false))
    }

    @Test fun sendingIsNamedEvenWhenAConnectionIsLost() {
        assertEquals(Activity.CONNECTION_LOST to "Connection lost (1 of 2) · sending", StatusText.activity(listOf(ready, lost), sending = true))
    }

    @Test fun gpsWithoutAFixSaysWhy() {
        assertEquals("GPS off", StatusText.gpsWithoutFix(sourceChosen = false, platformStatus = "GPS off"))
        assertEquals("GPS: no permission", StatusText.gpsWithoutFix(true, "Location permission missing"))
        assertEquals("Location off", StatusText.gpsWithoutFix(true, "Location is turned off"))
        assertEquals("Waiting for GPS", StatusText.gpsWithoutFix(true, "Waiting for GPS fix…"))
        assertEquals("Waiting for GPS", StatusText.gpsWithoutFix(true, "Windows location: waiting for a position…"))
    }

    @Test fun activePingsCountAsSendingLikeEveryOtherTransmission() {
        assertFalse(StatusText.appSending(autoTests = false, restartPending = false, answeringDms = false, activePings = false))
        assertTrue(StatusText.appSending(autoTests = false, restartPending = false, answeringDms = false, activePings = true))
        assertTrue(StatusText.appSending(autoTests = true, restartPending = false, answeringDms = false, activePings = false))
        assertTrue(StatusText.appSending(autoTests = false, restartPending = true, answeringDms = false, activePings = false))
        assertTrue(StatusText.appSending(autoTests = false, restartPending = false, answeringDms = true, activePings = false))
    }

    @Test fun gpsStatesAreFreshFixedStaleOrMissing() {
        val max = 10_000L
        assertEquals(StatusText.Gps.MISSING, StatusText.gps(null, null, max))
        assertEquals(StatusText.Gps.FRESH, StatusText.gps(FixSource.GPS, 2_000, max))
        assertEquals(StatusText.Gps.FRESH, StatusText.gps(FixSource.RADIO, 1_000, max))
        assertEquals(StatusText.Gps.FIXED, StatusText.gps(FixSource.MANUAL, 500, max))
        assertEquals(StatusText.Gps.FRESH, StatusText.gps(FixSource.GPS, max, max))           // exactly at the limit still logs a position
        assertEquals(StatusText.Gps.STALE, StatusText.gps(FixSource.GPS, max + 1, max))
        // a fixed position that stopped being re-sent is stale like any other: receptions no longer get it
        assertEquals(StatusText.Gps.STALE, StatusText.gps(FixSource.MANUAL, 60_000, max))
    }

    @Test fun staleAgesReadNaturally() {
        assertEquals("23 s", StatusText.age(23_000))
        assertEquals("4 min", StatusText.age(4 * 60_000L + 5_000))
        assertEquals("3 h", StatusText.age(3 * 3_600_000L))
    }
}
