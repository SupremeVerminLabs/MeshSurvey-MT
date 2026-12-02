package meshsurvey.core

import meshsurvey.core.analysis.DualPairing
import meshsurvey.core.analysis.DualSection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Dual page pairing: only radios of the same protocol are compared, one section (and one run) per protocol. */
class DualPairingTest {
    private data class R(val name: String, val protocol: String)
    private val mt1 = R("COM4", "meshtastic"); private val mt2 = R("COM8", "meshtastic")
    private val mc1 = R("SVA4", "meshcore"); private val mc2 = R("SVA2", "meshcore")
    private fun sections(live: List<R>, previous: Map<String, Pair<R, R>> = emptyMap()) = DualPairing.sections(live, { it.protocol }, previous)
    private fun pairs(s: List<DualSection<R>>) = s.associate { it.protocol to (it.a to it.b) }

    @Test fun twoRadiosOfOneProtocolMakeOnePairAsBefore() {
        val s = sections(listOf(mt1, mt2))
        assertEquals(1, s.size); assertTrue(s[0].complete)
        assertEquals(mt1, s[0].a); assertEquals(mt2, s[0].b)
        // the user's earlier choice (B first) is kept
        val swapped = sections(listOf(mt1, mt2), mapOf("meshtastic" to (mt2 to mt1)))
        assertEquals(mt2, swapped[0].a); assertEquals(mt1, swapped[0].b)
    }

    @Test fun twoRadiosOfDifferentProtocolsAreNeverPaired() {
        val s = sections(listOf(mt1, mc1))
        assertEquals(2, s.size)
        assertTrue(s.none { it.complete })
        assertEquals(listOf(listOf(mt1), listOf(mc1)), s.map { it.members })
    }

    @Test fun threeRadiosShowTheCompletePairAndTheRadioWithoutAPartner() {
        val s = sections(listOf(mt1, mc1, mt2))
        assertEquals(listOf("meshtastic", "meshcore"), s.map { it.protocol })      // order of first appearance
        assertEquals(mt1 to mt2, s[0].a to s[0].b)
        assertFalse(s[1].complete); assertEquals(listOf(mc1), s[1].members); assertNull(s[1].a)
    }

    @Test fun fourRadiosMakeTwoPairsOnePerProtocol() {
        val s = sections(listOf(mt1, mc1, mt2, mc2))
        assertEquals(mapOf("meshtastic" to (mt1 to mt2), "meshcore" to (mc1 to mc2)), pairs(s))
        assertTrue(s.all { it.complete })
    }

    @Test fun aRadioDroppingOutMidRunKeepsTheOtherPairUnchanged() {
        val previous = mapOf("meshtastic" to (mt2 to mt1), "meshcore" to (mc1 to mc2))
        val s = sections(listOf(mt1, mt2, mc1), previous)                          // SVA2 dropped out
        assertEquals(mt2 to mt1, s.single { it.protocol == "meshtastic" }.let { it.a to it.b })   // same pair: its run goes on
        val mc = s.single { it.protocol == "meshcore" }
        assertFalse(mc.complete); assertEquals(listOf(mc1), mc.members)
        // SVA2 comes back: the MeshCore pair is the same as before, the Meshtastic pair was never touched
        assertEquals(previous, pairs(sections(listOf(mt1, mt2, mc1, mc2), previous)).mapValues { (_, v) -> v.first!! to v.second!! })
    }

    @Test fun aThirdRadioOfOneProtocolDoesNotDisplaceTheChosenPair() {
        val mt3 = R("COM9", "meshtastic")
        val s = sections(listOf(mt3, mt1, mt2), mapOf("meshtastic" to (mt1 to mt2)))
        assertEquals(mt1 to mt2, s[0].a to s[0].b)
        assertEquals(3, s[0].members.size)                                         // all three can be picked
    }

    @Test fun noRadiosNoSections() = assertTrue(sections(emptyList()).isEmpty())
}
