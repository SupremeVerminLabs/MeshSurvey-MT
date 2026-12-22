package meshsurvey.core.topology

import meshsurvey.core.model.KnownNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Packet journey for MeshCore: the route your radio keeps for a contact, as legs, never bridged across an unnamed repeater. */
class PacketJourneyTest {
    private fun k(id: String) = KnownNode("meshcore", id, id.take(4), "repeater", null, null, 0, "contacts")
    private val known = listOf(k("aa11223344556677"), k("bb99887766554433"), k("cc00112233445566"), k("cd00000000000000"), k("ee12345678901234"))

    @Test fun namedRepeatersMakeAClearRoute() {
        val r = TraceReplay.ofContactPath(ContactPaths.Path("ee12345678901234abcdef", listOf("aa", "bb"), 5_000), "radio:meshcore", known)
        assertEquals(TraceReplay.Kind.CONTACT_PATH, r.kind)
        assertEquals(listOf("radio:meshcore" to "mc:aa1122334455", "mc:aa1122334455" to "mc:bb9988776655", "mc:bb9988776655" to "mc:ee1234567890"),
            r.legs.map { it.from to it.to })
        assertEquals(0, r.unknownLegs); assertTrue(r.legs.all { it.snr == null })   // stored, not measured
        assertEquals("mc:ee1234567890", r.target); assertEquals(5_000, r.sentMs)
    }

    @Test fun anAmbiguousPrefixBreaksTheRoute() {
        // "c" fits two known repeaters, so that hop isn't named and the route isn't drawn across it.
        val r = TraceReplay.ofContactPath(ContactPaths.Path("ee12345678901234", listOf("aa", "c", "bb"), 0), "radio:meshcore", known)
        assertEquals(4, r.legs.size)
        assertNull(r.legs[1].to); assertNull(r.legs[2].from)
        assertEquals(2, r.unknownLegs)
        assertEquals("mc:bb9988776655" to "mc:ee1234567890", r.legs[3].from to r.legs[3].to)
    }
}
