package meshsurvey.core

import meshsurvey.core.admin.InfoPart
import meshsurvey.core.admin.RemoteConfig
import meshsurvey.core.admin.RemoteEdit
import meshsurvey.core.admin.RemoteField
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.ProtoWriter
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.sim.FromRadioEncoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Remote settings changes (simulated node): only the changed numbers move, everything else the node had is kept. */
class RemoteConfigTest {
    private val me = 0x0a0a0a0aL
    private val node = 0x0c0c0c0cL
    private val key = byteArrayOf(9, 8, 7, 6, 5, 4, 3, 2)
    private fun sent(h: Harness) = h.link.sent.mapNotNull { Wire.parse(it).f(1)?.bytes }
    private fun admin(raw: ByteArray) = Wire.parse(Wire.parse(Wire.parse(raw).f(4)!!.bytes!!).f(2)!!.bytes!!)
    private fun reply(h: Harness, reqId: Long, adminMsg: ByteArray) =
        h.rx(FromRadioEncoder.packet(node, me, 900 + reqId % 97, Port.ADMIN, adminMsg, snr = 2f, rssi = -100, requestId = reqId, rxTime = h.liveTime()))

    // LoRa: use_preset, LONG_FAST, region US, hop 5, tx enabled, plus a field this app does not model (15 = rx boosted gain)
    private fun lora(hop: Int = 5, power: Int = 0, usePreset: Boolean = true) =
        ProtoWriter().bool(1, usePreset).varint(2, 0).varint(7, 1).varint(8, hop.toLong()).bool(9, true).varint(10, power.toLong()).bool(15, true).toByteArray()
    // Device: ROUTER, rebroadcast all, plus a field this app does not model (10 = tzdef string)
    private fun device(role: Int = 2) = ProtoWriter().varint(1, role.toLong()).string(10, "PST8PDT").toByteArray()
    private fun cfg(section: Int, b: ByteArray) = ProtoWriter().message(6, ProtoWriter().messageAlways(section, b)).bytes(101, key).toByteArray()

    @Test fun changesOnlyTheChosenNumbersAndChecksThemOnTheNextRead() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        val ra = h.engine.remoteAdmin
        ra.setTarget(node)
        assertNotNull(ra.change(node, listOf(RemoteEdit(RemoteField.HOP_LIMIT, 5, 3))))   // nothing read yet
        assertNull(ra.read(setOf(InfoPart.RADIO, InfoPart.DEVICE)))
        val ids = sent(h).map { Wire.parse(it).f(6)!!.u32 }
        reply(h, ids[0], cfg(MeshProto.CONFIG_LORA, lora()))
        reply(h, ids[1], cfg(MeshProto.CONFIG_DEVICE, device()))
        val st = h.engine.remoteAdminState.value
        assertTrue(st.canChange); assertEquals(setOf(MeshProto.CONFIG_LORA, MeshProto.CONFIG_DEVICE), st.sections.keys)

        val edits = listOf(RemoteEdit(RemoteField.HOP_LIMIT, 5, 3), RemoteEdit(RemoteField.TX_POWER, 0, 20), RemoteEdit(RemoteField.ROLE, 2, 0))
        assertNotNull(ra.change(0x999, edits))                                  // must be the confirmed target
        val before = sent(h).size
        assertNull(ra.change(node, edits))
        val out = sent(h).drop(before)
        assertEquals(2, out.size, "one message per section: device, then LoRa")
        val dev = admin(out[0]); val lo = admin(out[1])
        assertTrue(dev.f(101)!!.bytes!!.contentEquals(key)); assertTrue(lo.f(101)!!.bytes!!.contentEquals(key))
        val devCfg = Wire.parse(Wire.parse(dev.f(34)!!.bytes!!).f(MeshProto.CONFIG_DEVICE)!!.bytes!!)
        assertNull(devCfg.f(1), "role CLIENT is 0: proto3 leaves it out")
        assertEquals("PST8PDT", devCfg.f(10)!!.str, "settings this app does not show are kept")
        val loCfg = Wire.parse(Wire.parse(lo.f(34)!!.bytes!!).f(MeshProto.CONFIG_LORA)!!.bytes!!)
        assertEquals(3, loCfg.f(8)!!.int); assertEquals(20, loCfg.f(10)!!.int)
        assertEquals(1, loCfg.f(7)!!.int); assertEquals(true, loCfg.f(9)!!.bool); assertEquals(true, loCfg.f(15)!!.bool)
        assertEquals(3, h.engine.remoteAdminState.value.unconfirmed.size)

        assertNotNull(ra.change(node, listOf(RemoteEdit(RemoteField.HOP_LIMIT, 5, 4))), "the session key is used up")
        h.clock.advance(61_000)
        assertNull(ra.read(setOf(InfoPart.RADIO, InfoPart.DEVICE)))
        val ids2 = sent(h).takeLast(2).map { Wire.parse(it).f(6)!!.u32 }
        reply(h, ids2[0], cfg(MeshProto.CONFIG_LORA, lora(hop = 3, power = 20)))
        reply(h, ids2[1], cfg(MeshProto.CONFIG_DEVICE, device(role = 2)))       // the role did not take
        val after = h.engine.remoteAdminState.value
        assertTrue(after.message!!.contains("role is still ROUTER, not CLIENT"), after.message)
        assertTrue(after.unconfirmed.isEmpty())
        assertEquals(3, after.status!!.hopLimit)
    }

    @Test fun refusesStaleUnknownAndCustomChanges() {
        val raw = mapOf(MeshProto.CONFIG_LORA to lora(), MeshProto.CONFIG_DEVICE to device())
        assertNotNull(RemoteConfig.check(emptyList(), raw))
        assertNotNull(RemoteConfig.check(listOf(RemoteEdit(RemoteField.HOP_LIMIT, 4, 3)), raw))          // node said 5
        assertNotNull(RemoteConfig.check(listOf(RemoteEdit(RemoteField.HOP_LIMIT, 5, 9)), raw))          // not offered
        assertNotNull(RemoteConfig.check(listOf(RemoteEdit(RemoteField.HOP_LIMIT, 5, 5)), raw))          // no change
        assertNotNull(RemoteConfig.check(listOf(RemoteEdit(RemoteField.POSITION_S, 0, 300)), raw))       // position not read
        assertNotNull(RemoteConfig.check(listOf(RemoteEdit(RemoteField.HOP_LIMIT, 5, 3), RemoteEdit(RemoteField.HOP_LIMIT, 5, 4)), raw))
        assertNotNull(RemoteConfig.check(listOf(RemoteEdit(RemoteField.PRESET, 0, 6)), mapOf(MeshProto.CONFIG_LORA to lora(usePreset = false))))
        assertNull(RemoteConfig.check(listOf(RemoteEdit(RemoteField.PRESET, 0, 6)), raw))
        // review S6: the preset must fit the node's region, and an unset region refuses
        fun loraIn(region: Long) = mapOf(MeshProto.CONFIG_LORA to ProtoWriter().bool(1, true).varint(7, region).toByteArray())
        assertTrue(RemoteConfig.check(listOf(RemoteEdit(RemoteField.PRESET, 0, 8)), loraIn(3))!!.contains("does not fit"))   // SHORT_TURBO in EU_868
        assertNotNull(RemoteConfig.check(listOf(RemoteEdit(RemoteField.PRESET, 0, 6)), loraIn(0)))                         // region unset
        assertNull(RemoteConfig.check(listOf(RemoteEdit(RemoteField.PRESET, 0, 8)), loraIn(1)))                            // fits US
        assertTrue(RemoteConfig.risky(RemoteEdit(RemoteField.PRESET, 0, 6)))
        assertNotNull(RemoteConfig.warning(RemoteEdit(RemoteField.PRESET, 0, 6)))
        for (f in RemoteField.entries) assertTrue(RemoteConfig.choices(f).isNotEmpty() && RemoteConfig.choices(f).all { RemoteConfig.show(f, it).isNotBlank() })
    }

    @Test fun radioGateTakesOnlyKeyedSingleSectionChanges() {
        val h = Harness(myNode = me).also { it.engine.shared.setExperimentalTx(true) }
        val r = h.engine.radio
        val lo = lora()
        assertFailsWith<IllegalArgumentException> { r.sendAdminRemote(node, MeshProto.adminSetConfig(MeshProto.CONFIG_LORA, lo)) }   // no key
        assertFailsWith<IllegalArgumentException> { r.sendAdminRemote(node, MeshProto.adminSetConfigRemote(7, lo, key)) }            // not an allowed section
        assertFailsWith<IllegalArgumentException> { r.sendAdminRemote(node, MeshProto.adminBeginEdit()) }
        assertFailsWith<IllegalArgumentException> { r.sendAdminRemote(node,
            ProtoWriter().messageAlways(34, ProtoWriter().messageAlways(6, lo).toByteArray()).varintAlways(97, 5).bytes(101, key).toByteArray()) }
        assertFalse(MeshProto.remoteAdminAllowed(ByteArray(0)))
        assertTrue(MeshProto.remoteAdminAllowed(MeshProto.adminSetConfigRemote(MeshProto.CONFIG_POSITION, byteArrayOf(8, 60), key)))
        assertTrue(MeshProto.remoteAdminAllowed(MeshProto.adminGetConfig(0)))
    }
}
