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
        for (p in Platform.entries) for (t in listOf(Technology.LORAWAN, Technology.APRS, Technology.RETICULUM))
            assertEquals(State.FILE_IMPORT, Capabilities.state(t, p, Transport.FILE))
        // a live row for a passive technology exists only where an adapter reads that transport and the platform has it built
        for (r in Capabilities.ALL.filter { it.technology !in setOf(Technology.MESHTASTIC, Technology.MESHCORE) && it.transport != Transport.FILE &&
            it.state != State.UNAVAILABLE }) {
            assertEquals(State.LIVE_RECEIVE, r.state, "$r")
            assertTrue(r.transport in Capabilities.PASSIVE_LIVE.getValue(r.platform), "$r")
            assertTrue(meshsurvey.core.sources.SourceRegistry.ADAPTERS.any { a -> a.technology == r.technology && a.transports.any { it.capability == r.transport } }, "$r")
        }
        // passive Bluetooth LE is built on Android only (Windows uses Bluetooth COM ports for these)
        assertTrue(Capabilities.ALL.none { it.technology !in setOf(Technology.MESHTASTIC, Technology.MESHCORE) && it.transport == Transport.BLE &&
            it.platform == Platform.WINDOWS && it.state != State.UNAVAILABLE })
        assertEquals(State.LIVE_RECEIVE, Capabilities.state(Technology.APRS, Platform.ANDROID, Transport.BLE))
        // Meshtastic and MeshCore never get a UDP row
        assertEquals(State.UNAVAILABLE, Capabilities.state(Technology.MESHTASTIC, Platform.WINDOWS, Transport.UDP))
        assertEquals(State.LIVE_RECEIVE, Capabilities.state(Technology.APRS, Platform.ANDROID, Transport.TCP))
        assertEquals(State.UNAVAILABLE, Capabilities.state(Technology.APRS, Platform.ANDROID, Transport.UDP))   // KISS is not a UDP protocol
    }

    @Test fun onlyRecordedRunsCountAsVerified() {
        val verified = Capabilities.ALL.filter { it.state == State.DEVICE_VERIFIED }
        assertEquals(setOf(Transport.SERIAL, Transport.BLE), verified.map { it.transport }.toSet())
        assertTrue(verified.all { it.technology == Technology.MESHTASTIC && it.platform == Platform.WINDOWS && it.note != null })
        assertEquals(State.LIVE_RECEIVE, Capabilities.state(Technology.MESHCORE, Platform.WINDOWS, Transport.BLE))
        assertEquals(State.DEVICE_VERIFIED, Capabilities.best(Technology.MESHTASTIC, Platform.WINDOWS))
    }
}
