package meshsurvey.core.radio

import meshsurvey.core.radio.Capabilities.Platform
import meshsurvey.core.radio.Capabilities.State
import meshsurvey.core.radio.Capabilities.Technology
import meshsurvey.core.radio.Capabilities.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CapabilitiesTest {
    @Test fun everySourceHasExactlyOneRow() {
        for (t in Technology.entries) for (p in Platform.entries) for (tr in Transport.entries)
            assertTrue(Capabilities.ALL.count { it.technology == t && it.platform == p && it.transport == tr } <= 1, "$t $p $tr")
    }

    @Test fun aProtocolNameAloneEnablesNothing() {
        for (t in listOf(Technology.RETICULUM, Technology.APRS)) for (p in Platform.entries) for (tr in Transport.entries)
            assertFalse(Capabilities.enabled(t, p, tr), "$t $p $tr")
        for (p in Platform.entries) assertEquals(State.FILE_IMPORT, Capabilities.state(Technology.LORAWAN, p, Transport.FILE))
        // live links for the new technologies are not part of this work at all
        assertTrue(Capabilities.ALL.none { it.technology in setOf(Technology.RETICULUM, Technology.APRS, Technology.LORAWAN) &&
            it.transport != Transport.FILE && it.state != State.UNAVAILABLE })
    }

    @Test fun onlyRecordedRunsCountAsVerified() {
        val verified = Capabilities.ALL.filter { it.state == State.DEVICE_VERIFIED }
        assertEquals(setOf(Transport.SERIAL, Transport.BLE), verified.map { it.transport }.toSet())
        assertTrue(verified.all { it.technology == Technology.MESHTASTIC && it.platform == Platform.WINDOWS && it.note != null })
        assertEquals(State.LIVE_RECEIVE, Capabilities.state(Technology.MESHCORE, Platform.WINDOWS, Transport.BLE))
        assertEquals(State.DEVICE_VERIFIED, Capabilities.best(Technology.MESHTASTIC, Platform.WINDOWS))
    }
}
