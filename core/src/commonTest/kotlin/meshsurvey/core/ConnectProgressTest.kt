package meshsurvey.core

import meshsurvey.core.MeshCoreTest.Companion.contact
import meshsurvey.core.MeshCoreTest.Companion.deviceInfo
import meshsurvey.core.MeshCoreTest.Companion.key
import meshsurvey.core.MeshCoreTest.Companion.selfInfo
import meshsurvey.core.radio.ConnectProgress.Health
import meshsurvey.core.radio.LinkKind
import meshsurvey.core.radio.RadioClient
import meshsurvey.core.util.ManualClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectProgressTest {

    @Test fun aMeshCoreRadioShowsEachStepItsNodeCountAndWhenItLooksStuck() {
        val clock = ManualClock(); val rc = RadioClient(clock); val link = MeshCoreTest.ProbeLink()
        assertNull(rc.progress())                                           // nothing to show before connecting
        rc.connect(link)
        val l = link.l!!
        rc.progress()!!.let { assertEquals(2, it.step); assertEquals("Identifying the radio", it.label) }
        l.onMeshCoreFrame(deviceInfo())
        rc.progress()!!.let { assertEquals(3, it.step); assertEquals(4, it.steps); assertEquals(Health.WORKING, it.health) }
        l.onMeshCoreFrame(selfInfo(key(0xa1)))
        repeat(3) { i -> clock.advance(1_000); l.onMeshCoreFrame(contact(key(0x10 + i), 1, "n$i", null, null)) }
        rc.progress()!!.let { p ->
            assertEquals(4, p.step); assertEquals("Reading known nodes", p.label); assertEquals(3, p.count)
            assertEquals(Health.WORKING, p.health); assertTrue(p.title.contains("3 so far"))
            assertTrue(p.fraction > 0.75f && p.fraction < 1f)
        }
        clock.advance(6_000)
        assertEquals(Health.SLOW, rc.progress()!!.health)                   // the radio went quiet mid-list
        clock.advance(7_000)
        rc.progress()!!.let { assertEquals(Health.STUCK, it.health); assertEquals(13, it.quietSeconds) }
        l.onMeshCoreFrame(byteArrayOf(4, 0, 0, 0, 0))                       // end of the list: ready, no bar
        assertNull(rc.progress())
    }

    @Test fun aSlowBluetoothConnectSuggestsThePinAndThenThatAnotherDeviceMayHoldTheRadio() {
        val clock = ManualClock(); val rc = RadioClient(clock)
        val link = object : meshsurvey.core.radio.RadioLink by MeshCoreTest.ProbeLink(kind = LinkKind.BLE) {
            override fun start(listener: meshsurvey.core.radio.RadioLink.Listener) {}   // the link never reports it connected
        }
        rc.connect(link)
        rc.progress()!!.let { assertEquals(1, it.step); assertEquals(Health.WORKING, it.health) }
        clock.advance(13_000)
        rc.progress()!!.let { assertEquals(Health.SLOW, it.health); assertEquals(meshsurvey.core.radio.ConnectProgress.PAIRING_HINT, it.hint) }
        clock.advance(40_000)
        rc.progress()!!.let { assertEquals(Health.STUCK, it.health); assertEquals(meshsurvey.core.radio.ConnectProgress.HELD_HINT, it.hint) }
    }

    @Test fun aMeshtasticRetryStartsTheWaitAgainAndShowsWhichTry() {
        val clock = ManualClock(); val rc = RadioClient(clock); val link = MeshCoreTest.ProbeLink()
        rc.connect(link)
        clock.advance(2_600); rc.tick()                                     // probe unanswered: Meshtastic config request
        rc.progress()!!.let { assertEquals(3, it.step); assertEquals(3, it.steps); assertEquals(1, it.attempt) }
        clock.advance(16_000)
        assertEquals(Health.STUCK, rc.progress()!!.health)
        clock.advance(5_000); rc.tick()                                     // asks again by itself
        rc.progress()!!.let { assertEquals(2, it.attempt); assertEquals(Health.WORKING, it.health); assertTrue(it.title.contains("try 2 of 3")) }
    }

    @Test fun readingProgressSendsNothingToTheRadio() {
        val clock = ManualClock(); val rc = RadioClient(clock); val link = MeshCoreTest.ProbeLink()
        rc.connect(link)
        val before = link.mc.size + link.sent.size
        repeat(20) { clock.advance(1_000); assertNotNull(rc.progress()) }
        assertEquals(before, link.mc.size + link.sent.size)
    }
}
