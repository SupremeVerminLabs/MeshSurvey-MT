package meshsurvey.core

import meshsurvey.core.status.StatusText
import meshsurvey.core.status.StatusText.Activity
import meshsurvey.core.status.StatusText.RadioView
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
