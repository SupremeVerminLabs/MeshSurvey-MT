package meshsurvey.core.toolkit

import meshsurvey.core.map.NodeIdentity
import meshsurvey.core.map.NodeIdentity.State
import meshsurvey.core.map.TraceInput
import meshsurvey.core.model.KnownNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Toolkit M1, items 2 and 3: resolve only the bytes observed; refuse trace input the firmware would misread. */
class NodeIdentityTest {
    private fun mc(key: String, name: String, kind: String = "repeater") = KnownNode("meshcore", key, name, kind, null, null, 0, "advert")
    private fun mt(id: String, name: String) = KnownNode("meshtastic", id, name, "ROUTER", null, null, 0, "nodedb")
    private val hill = mc("a3f1" + "0".repeat(60), "Hill")
    private val barn = mc("a3f2" + "0".repeat(60), "Barn")
    private val ridge = mc("b7" + "1".repeat(62), "Ridge")
    private val known = listOf(hill, barn, ridge, mt("!1234abcd", "Router"))

    @Test fun keysA3F1AndA3F2ShareA3SoA3StaysAmbiguous() {
        val r = NodeIdentity.resolve("mc:a3", known)!!
        assertEquals(State.AMBIGUOUS, r.state); assertEquals(2, r.candidates.size); assertFalse(r.siteUsable)
        // the two-byte prefix actually observed tells them apart, but stays a candidate (the local list is partial)
        val two = NodeIdentity.resolve("mc:a3f1", known)!!
        assertEquals(State.CANDIDATE, two.state); assertEquals(listOf(hill), two.candidates); assertEquals(2, two.observed.bytes)
        assertEquals("mc:a3f1 (2 bytes)", two.observed.display)
        // a full key that is known is confirmed
        assertEquals(State.CONFIRMED, NodeIdentity.resolve("mc:" + hill.nodeId, known)!!.state)
        assertEquals(State.UNKNOWN, NodeIdentity.resolve("mc:ff", known)!!.state)
    }

    @Test fun meshtasticFullNumberVersusRelayByte() {
        assertEquals(State.CONFIRMED, NodeIdentity.resolve("mt:!1234abcd", known)!!.state)
        val relay = NodeIdentity.resolve("mt:~cd", known)!!
        assertEquals(State.CANDIDATE, relay.state); assertTrue(relay.observed.suffix)
        assertEquals(null, NodeIdentity.parse("mt:~abc"))
    }

    @Test fun searchFindsEveryNodeByNameIdOrAliasWithoutDedupingSharedBytes() {
        assertEquals(listOf("Barn", "Hill"), NodeIdentity.search("a3", known, "meshcore").map { it.name })
        assertEquals(listOf("Ridge"), NodeIdentity.search("rid", known).map { it.name })
        assertEquals(listOf("Router"), NodeIdentity.search("!1234", known).map { it.name })
        assertEquals(listOf("Hill"), NodeIdentity.search("north", known, aliases = mapOf(hill.nodeId to "North tower")).map { it.name })
        val many = (0 until 30).map { mc("a3" + it.toString(16).padStart(2, '0') + "0".repeat(60), "R$it") }
        assertEquals(30, NodeIdentity.search("", many).size)
    }

    @Test fun traceRefusesWiderInputAndNeverShortensIt() {
        val c = TraceInput.meshCore("A3F1", known)
        assertIs<TraceInput.Check.Refused>(c)
        assertTrue(c.reason.contains("2-hop path")); assertTrue(c.reason.contains("not sent"))
        assertIs<TraceInput.Check.Refused>(TraceInput.meshCore("a", known))
        assertIs<TraceInput.Check.Refused>(TraceInput.meshCore("zz", known))
        assertIs<TraceInput.Check.Refused>(TraceInput.meshCore("", known))
        val ok = TraceInput.meshCore("mc:a3", known)
        assertIs<TraceInput.Check.Ok>(ok); assertEquals("a3", ok.hashHex); assertEquals(2, ok.sharedBy.size)
        assertEquals(1, (TraceInput.meshCore("b7", known) as TraceInput.Check.Ok).sharedBy.size)
    }
}
