package meshsurvey.core

import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.ProtoWriter
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.sim.FromRadioEncoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteAdminTest {
    private val me = 0x0a0a0a0aL
    private val node = 0x0c0c0c0cL
    private fun sent(h: Harness) = h.link.sent.mapNotNull { Wire.parse(it).f(1)?.bytes }
    private val key = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)

    private fun reply(h: Harness, reqId: Long, admin: ByteArray) =
        h.rx(FromRadioEncoder.packet(node, me, 700 + reqId % 97, Port.ADMIN, admin, snr = 2f, rssi = -100, requestId = reqId, rxTime = h.liveTime()))

    @Test fun readsStatusThenRebootsWithTheSessionKeyOnly() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        val ra = h.engine.remoteAdmin
        assertNotNull(ra.read())                                         // no target
        ra.setTarget(node)
        assertNotNull(ra.reboot(node))                                   // no session key yet
        assertNull(ra.read())
        val reqs = sent(h)
        assertEquals(4, reqs.size)
        for (raw in reqs) {
            val pkt = Wire.parse(raw)
            assertEquals(node, pkt.f(2)!!.u32); assertEquals(true, pkt.f(17)!!.bool)    // to the node, PKI
            val data = Wire.parse(pkt.f(4)!!.bytes!!)
            assertEquals(Port.ADMIN, data.f(1)!!.int); assertEquals(true, data.f(3)!!.bool) // want_response
            assertTrue(Wire.parse(data.f(2)!!.bytes!!).all { it.num == 5 || it.num == 12 })
        }
        val ids = reqs.map { Wire.parse(it).f(6)!!.u32 }
        assertNotNull(ra.read())                                         // spaced ≥ 60 s
        // the node answers: metadata, LoRa (SHORT_FAST, hop limit 5), position config, each with its session key
        reply(h, ids[0], ProtoWriter().message(13, ProtoWriter().string(1, "2.6.11").varint(7, 2).varint(9, 9)).bytes(101, key).toByteArray())
        reply(h, ids[1], ProtoWriter().message(6, ProtoWriter().message(6, ProtoWriter().bool(1, true).varint(2, 6).varint(7, 1).varint(8, 5))).bytes(101, key).toByteArray())
        reply(h, ids[3], ProtoWriter().message(6, ProtoWriter().message(2, ProtoWriter().varint(1, 900).bool(3, true))).bytes(101, key).toByteArray())
        val st = h.engine.remoteAdminState.value
        assertEquals("2.6.11", st.status!!.firmware); assertEquals("SHORT_FAST", st.status!!.preset); assertEquals(5, st.status!!.hopLimit)
        assertEquals(900, st.status!!.positionBroadcastS); assertEquals(true, st.status!!.fixedPosition)
        assertTrue(st.status!!.lines().any { it.contains("ROUTER") })
        assertTrue(st.canReboot)
        assertNotNull(ra.reboot(0x999))                                  // must be the confirmed target
        assertNull(ra.reboot(node))
        val rb = Wire.parse(Wire.parse(Wire.parse(sent(h).last()).f(4)!!.bytes!!).f(2)!!.bytes!!)
        assertEquals(5, rb.f(97)!!.int); assertTrue(rb.f(101)!!.bytes!!.contentEquals(key))
        assertNotNull(ra.reboot(node))                                   // key used up / 10-minute spacing
    }

    @Test fun keyExpiresAndErrorsExplainThemselves() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        val ra = h.engine.remoteAdmin
        ra.setTarget(node); ra.read()
        val ids = sent(h).map { Wire.parse(it).f(6)!!.u32 }
        h.rx(FromRadioEncoder.packet(node, me, 1, Port.ROUTING, FromRadioEncoder.routing(37), requestId = ids[1], snr = 2f, rssi = -100))
        assertTrue(h.engine.remoteAdminState.value.message!!.contains("admin key"))
        reply(h, ids[0], ProtoWriter().message(13, ProtoWriter().string(1, "2.6.11")).bytes(101, key).toByteArray())
        assertTrue(h.engine.remoteAdminState.value.canReboot)
        h.clock.advance(241_000); h.engine.tick()
        assertEquals(false, h.engine.remoteAdminState.value.canReboot)
        assertNotNull(ra.reboot(node))
        h.clock.advance(100_000); h.engine.tick()                        // the other requests time out
        assertTrue(h.engine.remoteAdminState.value.message!!.startsWith("No answer"))
    }

    @Test fun radioRefusesAnythingButReadsAndReboot() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        assertFailsWith<IllegalArgumentException> { h.engine.radio.sendAdminRemote(node, MeshProto.adminSetLora(byteArrayOf(8, 1))) }
        assertFailsWith<IllegalArgumentException> { h.engine.radio.sendAdminRemote(0xffffffffL, MeshProto.adminGetMetadata()) }
        assertFailsWith<IllegalArgumentException> { h.engine.radio.sendAdminRemote(me, MeshProto.adminGetMetadata()) }
        // ConfigType DEVICE_CONFIG = 0 must still be on the wire (oneof presence)
        assertEquals(0, Wire.parse(MeshProto.adminGetConfig(0)).f(5)!!.int)
    }
}
