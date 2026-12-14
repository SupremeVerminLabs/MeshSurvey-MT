package meshsurvey.core

import meshsurvey.core.admin.InfoPart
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
    @Test fun firstPullAsksOnlyForTheChosenPartsAndBatteryCostsNothing() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        val ra = h.engine.remoteAdmin
        ra.setTarget(node)
        // the node broadcasts its own battery: shown without asking
        h.rx(FromRadioEncoder.packet(node, 0xffffffffL, 55, Port.TELEMETRY, FromRadioEncoder.deviceTelemetry(h.liveTime(), 87, 4.05f, 12f, 1.5f),
            snr = 2f, rssi = -100, rxTime = h.liveTime()))
        val st0 = h.engine.remoteAdminState.value.status!!
        assertEquals(87, st0.batteryLevel)
        assertTrue(st0.batteryLine(h.clock.wallMs())!!.startsWith("Battery 87 %"))
        assertEquals(0, sent(h).size)                                   // nothing sent for battery
        assertNotNull(ra.read(setOf(InfoPart.BATTERY)))                  // battery alone: nothing to ask
        assertEquals(0, sent(h).size)
        // default first pull: battery + radio settings = one LoRa config request
        assertEquals(1, InfoPart.requestsFor(InfoPart.DEFAULT_FIRST))
        assertNull(ra.read(InfoPart.DEFAULT_FIRST))
        val first = sent(h)
        assertEquals(1, first.size)
        val adm = Wire.parse(Wire.parse(Wire.parse(first[0]).f(4)!!.bytes!!).f(2)!!.bytes!!)
        assertEquals(5, adm.f(5)!!.int)                                  // get_config LORA_CONFIG only
        // the rest one by one: firmware now is fine, radio again within 60 s is not
        assertNull(ra.read(setOf(InfoPart.FIRMWARE)))
        assertEquals(2, sent(h).size)
        assertNotNull(ra.read(setOf(InfoPart.RADIO)))
        assertTrue(ra.waitSeconds(InfoPart.RADIO) in 1..60)
        assertEquals(0, ra.waitSeconds(InfoPart.POSITION))
        // "everything" sends only what was not asked in the last minute (device + position)
        assertNull(ra.read())
        assertEquals(4, sent(h).size)
        h.clock.advance(61_000)
        assertNull(ra.read(setOf(InfoPart.RADIO)))
        assertEquals(5, sent(h).size)
        // battery from a new broadcast survives and the target's status keeps it
        assertEquals(87, h.engine.remoteAdminState.value.status!!.batteryLevel)
    }

    @Test fun nodeListBatteryNeverReplacesOneHeardThisSession() {
        val h = Harness(myNode = me)
        val ra = h.engine.remoteAdmin
        ra.onMetrics(node, meshsurvey.core.proto.DeviceMetricsInfo(50, null, null, null), fromNodeList = false)
        ra.onMetrics(node, meshsurvey.core.proto.DeviceMetricsInfo(20, null, null, null), fromNodeList = true)
        ra.setTarget(node)
        assertEquals(50, h.engine.remoteAdminState.value.status!!.batteryLevel)
        ra.onMetrics(0x0d0d0d0dL, meshsurvey.core.proto.DeviceMetricsInfo(101, 4.9f, null, null), fromNodeList = true)
        ra.setTarget(0x0d0d0d0dL)
        val line = h.engine.remoteAdminState.value.status!!.batteryLine(h.clock.wallMs())!!
        assertTrue(line.startsWith("On external power")); assertTrue(line.contains("node list"))
    }

    @Test fun firstPullChoiceIsStoredByName() {
        assertEquals(InfoPart.DEFAULT_FIRST, InfoPart.parse(null))
        assertEquals(InfoPart.DEFAULT_FIRST, InfoPart.parse("nonsense"))
        val pick = setOf(InfoPart.BATTERY, InfoPart.FIRMWARE, InfoPart.POSITION)
        assertEquals(pick, InfoPart.parse(InfoPart.store(pick)))
        assertEquals(2, InfoPart.requestsFor(pick))
        // every part that is asked for is one read the radio gate allows (get_config 5 or metadata 12), never a write
        for (p in InfoPart.entries) p.request()?.let { r -> assertTrue(Wire.parse(r).all { it.num in MeshProto.REMOTE_ADMIN_FIELDS && (it.num == 5 || it.num == 12) }) }
    }
}
