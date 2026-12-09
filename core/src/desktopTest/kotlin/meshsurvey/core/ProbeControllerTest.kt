package meshsurvey.core

import meshsurvey.core.MeshCoreTest.Companion.contact
import meshsurvey.core.MeshCoreTest.Companion.deviceInfo
import meshsurvey.core.MeshCoreTest.Companion.key
import meshsurvey.core.MeshCoreTest.Companion.rx
import meshsurvey.core.MeshCoreTest.Companion.selfInfo
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.ProtoWriter
import meshsurvey.core.proto.Wire
import meshsurvey.core.radio.MeshCore
import meshsurvey.core.radio.MeshCoreTx
import meshsurvey.core.radio.RadioState
import meshsurvey.core.sim.FromRadioEncoder
import meshsurvey.core.store.SqlStore
import meshsurvey.core.testsupport.testDriver
import meshsurvey.core.util.ManualClock
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Active probes end to end through a real RadioClient and engine (frames follow the protocols; not captured from radios). */
class ProbeControllerTest {
    private fun frameCode(f: ByteArray) = f[0].toInt() and 0xff

    private class Mc {
        val clock = ManualClock()
        val store = SqlStore(testDriver())
        val eng = SurveyEngine(store, clock)
        val link = MeshCoreTest.ProbeLink()
        init {
            eng.connect(link)
            val l = link.l!!
            l.onMeshCoreFrame(deviceInfo())
            l.onMeshCoreFrame(selfInfo(key(0xa1)))
            l.onMeshCoreFrame(byteArrayOf(2, 1, 0, 0, 0))
            l.onMeshCoreFrame(contact(key(0xa3), 2, "Hilltop RPT", 45.42, -75.69))
            l.onMeshCoreFrame(byteArrayOf(4, 0, 0, 0, 0))
            check(eng.radio.state == RadioState.READY)
        }
        fun frame(f: ByteArray) = link.l!!.onMeshCoreFrame(f)
        fun fix(lat: Double = 45.40, lon: Double = -75.70) =
            eng.onFix(Fix(lat, lon, 5.0, null, clock.wallMs(), clock.monotonicMs(), FixSource.GPS))
        fun channelInfo(i: Int, name: String = "", secret: ByteArray = ByteArray(16)) =
            frame(byteArrayOf(MeshCoreTx.RESP_CHANNEL_INFO.toByte(), i.toByte()) + name.encodeToByteArray().copyOf(32) + secret)
        /** Puts #wardriving in slot [slot] the way the user flow does. */
        fun setUpChannel(slot: Int = 1) {
            eng.probes.checkChannel()
            for (i in 0 until 8) channelInfo(i, if (i == 0) "Public" else "", if (i == 0) ByteArray(16) { 5 } else ByteArray(16))
            check(eng.probes.state.value.freeSlot == slot)
            eng.probes.addChannel()
            frame(byteArrayOf(0))                      // RESP_OK -> re-read
            for (i in 0 until 8) channelInfo(i, if (i == slot) MeshCoreTx.WARDRIVING_NAME else if (i == 0) "Public" else "",
                if (i == slot) MeshCoreTx.WARDRIVING_SECRET else if (i == 0) ByteArray(16) { 5 } else ByteArray(16))
        }
    }

    /** A #wardriving GRP_TXT payload as MeshCore firmware builds it. */
    private fun wardrivingPayload(text: String): ByteArray {
        val plain = byteArrayOf(1, 2, 3, 4, 0) + "Vermin: $text".toByteArray()
        val padded = plain.copyOf((plain.size + 15) / 16 * 16)
        val key = MeshCoreTx.WARDRIVING_SECRET
        val ct = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }.doFinal(padded)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.copyOf(32), "HmacSHA256")) }.doFinal(ct).copyOf(2)
        return byteArrayOf(MeshCoreTx.WARDRIVING_HASH.toByte()) + mac + ct
    }

    @Test fun nothingIsSentWithoutTheExperimentalSwitch() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(false)
        m.setUpChannel()
        val before = m.link.mc.size
        m.eng.probes.ping().let { assertTrue(it.contains("Experimental"), it) }
        m.eng.probes.discover().let { assertTrue(it.contains("Experimental"), it) }
        assertEquals(before, m.link.mc.size)
    }

    @Test fun wardrivingChannelIsAddedOnlyToAnEmptySlotAfterConfirmation() {
        val m = Mc()
        m.eng.probes.checkChannel()
        assertEquals(8, m.link.mc.count { frameCode(it) == MeshCoreTx.CMD_GET_CHANNEL })
        for (i in 0 until 8) m.channelInfo(i, "used$i", ByteArray(16) { (i + 1).toByte() })
        assertNull(m.eng.probes.state.value.freeSlot)                       // every slot used: nothing offered
        assertTrue(m.eng.probes.addChannel().contains("No free slot"))
        assertTrue(m.link.mc.none { frameCode(it) == MeshCoreTx.CMD_SET_CHANNEL })

        m.setUpChannel(1)
        val set = m.link.mc.single { frameCode(it) == MeshCoreTx.CMD_SET_CHANNEL }
        assertEquals(1, set[1].toInt())
        assertTrue(set.copyOfRange(34, 50).contentEquals(MeshCoreTx.WARDRIVING_SECRET))
        assertEquals(1, m.eng.probes.state.value.channelSlot)
    }

    @Test fun txPingIsCreditedToTheRepeatersThatEchoedIt() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        m.eng.probes.ping()
        val sent = m.link.mc.last()
        assertEquals(MeshCoreTx.CMD_SEND_CHANNEL_TXT_MSG, frameCode(sent)); assertEquals(1, sent[2].toInt())
        val text = sent.copyOfRange(7, sent.size).decodeToString()
        assertTrue(Regex("MS:[0-9a-f]{8}").matches(text))                 // anonymous by default: no coordinates
        val tag = text.removePrefix("MS:")

        m.frame(rx(5, listOf(0xa3), wardrivingPayload("MS:$tag"), snr = 6.0, rssi = -90))        // 1-hop echo
        m.frame(rx(5, listOf(0xa3), wardrivingPayload("MS:$tag"), snr = 2.0, rssi = -99))        // weaker copy: best kept
        m.frame(rx(5, listOf(0xa3, 0x5c), wardrivingPayload("MS:$tag"), snr = -3.0, rssi = -110)) // multi-hop: last repeater
        m.frame(rx(5, listOf(0x77), wardrivingPayload("MS:deadbeef"), snr = 9.0, rssi = -80))    // someone else's ping
        m.frame(rx(5, emptyList(), wardrivingPayload("MS:$tag")))                                // zero hops: not an echo
        m.clock.advance(5_100); m.eng.tick()

        val p = m.store.probes().single()
        assertEquals(ProbeKind.MC_PING, p.kind); assertEquals(ProbeOutcome.HEARD, p.outcome)
        assertEquals(45.40, p.lat)
        assertEquals(setOf("mc:a3", "mc:5c"), p.heard.map { it.id }.toSet())
        assertEquals(6.0, p.heard.first { it.id == "mc:a3" }.snr)
        assertEquals(2, p.heard.first { it.id == "mc:5c" }.hops)
    }

    @Test fun coordinatesOnlyWhenTheUserTurnsThemOn() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix(45.123456, -75.5)
        m.eng.probes.setShareCoordinates(true)
        m.eng.probes.ping()
        val text = m.link.mc.last().let { it.copyOfRange(7, it.size).decodeToString() }
        assertTrue(text.endsWith(":45.12346,-75.50000"), text)
    }

    @Test fun rxOnlyAndMinimumGapBlockProbes() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.eng.probes.ping()
        val n = m.link.mc.size
        assertTrue(m.eng.probes.discover().startsWith("Wait"))              // 5 s between probes
        m.clock.advance(6_000)
        m.eng.shared.setRxOnly(true)
        assertTrue(m.eng.probes.discover().contains("RX-only"))
        assertEquals(n, m.link.mc.size)
    }

    @Test fun discoveryAnswersCarrySnrBothWays() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.eng.probes.discover()
        val req = m.link.mc.last()
        assertEquals(MeshCoreTx.CMD_SEND_CONTROL_DATA, frameCode(req))
        val tag = req.copyOfRange(3, 7)
        m.frame(byteArrayOf(0x8E.toByte(), 24, (-95).toByte(), 0, 0x92.toByte(), (-6).toByte()) + tag + key(0xb7))
        m.frame(byteArrayOf(0x8E.toByte(), 24, (-95).toByte(), 0, 0x92.toByte(), (-6).toByte()) + byteArrayOf(9, 9, 9, 9) + key(0xc1)) // other tag
        m.clock.advance(7_100); m.eng.tick()
        val p = m.store.probes().single()
        assertEquals(ProbeKind.MC_DISCOVER, p.kind); assertEquals(1, p.heard.size)
        assertEquals("mc:b7", p.heard[0].id); assertEquals(6.0, p.heard[0].snr); assertEquals(-1.5, p.heard[0].remoteSnr)
    }

    @Test fun hybridPingsEachNewSquareThenDiscovers() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        m.eng.probes.startHybrid()
        m.eng.tick()
        assertEquals(1, m.link.mc.count { frameCode(it) == MeshCoreTx.CMD_SEND_CHANNEL_TXT_MSG })
        m.clock.advance(13_000); m.fix(); m.eng.tick()                      // same square: discovery after the ping
        assertEquals(1, m.link.mc.count { frameCode(it) == MeshCoreTx.CMD_SEND_CONTROL_DATA })
        m.clock.advance(10_000); m.fix(); m.eng.tick()                      // still the same square: nothing more
        assertEquals(1, m.link.mc.count { frameCode(it) == MeshCoreTx.CMD_SEND_CHANNEL_TXT_MSG })
        m.clock.advance(10_000); m.fix(45.41, -75.70); m.eng.tick()          // new square, 33 s after the last ping
        assertEquals(2, m.link.mc.count { frameCode(it) == MeshCoreTx.CMD_SEND_CHANNEL_TXT_MSG })
        m.eng.shared.setRxOnly(true); m.clock.advance(1_000); m.eng.tick()
        assertTrue(!m.eng.probes.state.value.hybrid)
    }

    // ---------------------------------------------------------------- MeshMapper parity: smart pinging, CARpeater, RSSI filter

    private fun pingCount(m: Mc) = m.link.mc.count { frameCode(it) == MeshCoreTx.CMD_SEND_CHANNEL_TXT_MSG }
    private fun lastTag(m: Mc) = m.link.mc.last { frameCode(it) == MeshCoreTx.CMD_SEND_CHANNEL_TXT_MSG }
        .let { it.copyOfRange(7, it.size).decodeToString().removePrefix("MS:") }
    private fun hex(b: ByteArray) = b.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /** A manual ping at the current fix that a repeater echoes, finished and stored as HEARD. */
    private fun heardPingHere(m: Mc) {
        m.eng.probes.ping()
        m.frame(rx(5, listOf(0xa3), wardrivingPayload("MS:${lastTag(m)}"), snr = 6.0, rssi = -90))
        m.clock.advance(5_100); m.eng.tick()
        check(m.store.probes().first().outcome == ProbeOutcome.HEARD)
    }

    @Test fun hybridSkipsASquareThatAlreadyHasAHeardPingButManualPingsStillGo() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        heardPingHere(m)
        m.clock.advance(31_000); m.fix()
        m.eng.probes.startHybrid(); m.eng.tick()
        assertEquals(1, pingCount(m))                                        // covered square: no flood ping
        m.clock.advance(13_000); m.fix(); m.eng.tick()
        assertEquals(0, m.link.mc.count { frameCode(it) == MeshCoreTx.CMD_SEND_CONTROL_DATA }) // and no discovery
        assertTrue(m.eng.probes.state.value.hybridNote!!.contains("already heard"), m.eng.probes.state.value.hybridNote)
        m.eng.probes.ping()                                                  // manual pings are never deferred
        assertEquals(2, pingCount(m))
        m.clock.advance(31_000); m.fix(45.41, -75.70); m.eng.tick()          // a square with no recent result: pinged
        assertEquals(3, pingCount(m))
    }

    @Test fun smartPingingOffPingsCoveredSquaresAndOldResultsDoNotCount() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        heardPingHere(m)
        m.eng.probes.setSmartPinging(false)
        m.clock.advance(31_000); m.fix()
        m.eng.probes.startHybrid(); m.eng.tick()
        assertEquals(2, pingCount(m))
        m.eng.probes.stopHybrid()

        val o = Mc()                                                         // a heard ping older than the window does not defer
        o.eng.shared.setExperimentalTx(true)
        o.setUpChannel()
        o.fix()
        heardPingHere(o)
        o.clock.advance(meshsurvey.core.probe.ProbeController.SMART_RECENT_MS + 60_000); o.fix()
        o.eng.probes.startHybrid(); o.eng.tick()
        assertEquals(2, pingCount(o))
    }

    @Test fun rssiFilterDropsVeryStrongEchoesAndDiscoveryAnswers() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        m.eng.probes.ping()
        m.frame(rx(5, listOf(0x5c), wardrivingPayload("MS:${lastTag(m)}"), snr = 12.0, rssi = -25))  // -25 dBm: a car-mounted repeater
        m.frame(rx(5, listOf(0xa3), wardrivingPayload("MS:${lastTag(m)}"), snr = 6.0, rssi = -90))
        m.clock.advance(5_100); m.eng.tick()
        assertEquals(listOf("mc:a3"), m.store.probes().first().heard.map { it.id })

        m.clock.advance(1_000)
        m.eng.probes.discover()
        val tag = m.link.mc.last().copyOfRange(3, 7)
        m.frame(byteArrayOf(0x8E.toByte(), 24, (-20).toByte(), 0, 0x92.toByte(), (-6).toByte()) + tag + key(0xb7))
        m.frame(byteArrayOf(0x8E.toByte(), 24, (-95).toByte(), 0, 0x92.toByte(), (-6).toByte()) + tag + key(0xc1))
        m.clock.advance(7_100); m.eng.tick()
        assertEquals(listOf("mc:c1"), m.store.probes().first().heard.map { it.id })

        m.eng.probes.setRssiFilter(false)                                    // turned off: the strong echo counts
        m.clock.advance(1_000)
        m.eng.probes.ping()
        m.frame(rx(5, listOf(0x5c), wardrivingPayload("MS:${lastTag(m)}"), snr = 12.0, rssi = -25))
        m.clock.advance(5_100); m.eng.tick()
        assertEquals(listOf("mc:5c"), m.store.probes().first().heard.map { it.id })
    }

    @Test fun myCarpeaterIsDroppedAsASingleHopAndStrippedFromLongerPaths() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        m.eng.probes.setCarpeater(hex(key(0xa3)))
        m.eng.probes.ping()
        val tag = lastTag(m)
        m.frame(rx(5, listOf(0xa3), wardrivingPayload("MS:$tag"), snr = 11.0, rssi = -40))         // only through my CARpeater: dropped
        m.frame(rx(5, listOf(0x5c, 0xa3), wardrivingPayload("MS:$tag"), snr = 11.0, rssi = -22))   // via 5c then my CARpeater
        m.clock.advance(5_100); m.eng.tick()
        val h = m.store.probes().first().heard.single()
        assertEquals("mc:5c", h.id)                                          // the hop before the CARpeater is credited
        assertNull(h.snr); assertNull(h.rssi)                                // its signal was not measured by us
        assertEquals(1, h.hops)

        m.clock.advance(1_000)
        m.eng.probes.discover()
        val dtag = m.link.mc.last().copyOfRange(3, 7)
        m.frame(byteArrayOf(0x8E.toByte(), 24, (-60).toByte(), 0, 0x92.toByte(), (-6).toByte()) + dtag + key(0xa3)) // my CARpeater answers
        m.clock.advance(7_100); m.eng.tick()
        assertEquals(ProbeOutcome.NONE, m.store.probes().first().outcome)
        assertEquals(hex(key(0xa3)), m.eng.probes.state.value.carpeater)
    }

    // ---------------------------------------------------------------- Meshtastic

    @Test fun meshtasticChannelPingUsesOnlyItsOwnPrivateChannelAndReportsTheImplicitAck() {
        val me = 0x0a0a0a0aL
        val h = Harness(myNode = me)
        h.engine.shared.setExperimentalTx(true)
        val probes = h.engine.probes
        h.rx(FromRadioEncoder.channel(0, "", 1))
        h.rx(FromRadioEncoder.channel(1, "friends", 2))
        probes.checkChannel()
        assertTrue(probes.ping().contains("private"))                       // no meshsurvey channel yet: refused
        assertEquals(2, probes.state.value.freeSlot)
        val before = h.link.sent.size
        probes.addChannel()
        val admin = Wire.parse(Wire.parse(Wire.parse(h.link.sent[before]).first { it.num == 1 }.bytes!!).first { it.num == 4 }.bytes!!)
        assertEquals(Port.ADMIN.toLong(), admin.first { it.num == 1 }.raw)
        // the radio re-sends its config with the new channel
        val nonce = Wire.parse(h.link.sent.last()).first { it.num == 3 }.raw
        h.rx(FromRadioEncoder.channel(0, "", 1)); h.rx(FromRadioEncoder.channel(1, "friends", 2)); h.rx(FromRadioEncoder.channel(2, "meshsurvey", 2))
        h.rx(FromRadioEncoder.configComplete(nonce))
        assertEquals(2, h.engine.radio.meshSurveyChannelIndex())

        probes.ping()
        val pkt = Wire.parse(Wire.parse(h.link.sent.last()).first { it.num == 1 }.bytes!!)
        assertEquals(BROADCAST, pkt.first { it.num == 2 }.raw)
        assertEquals(2L, pkt.first { it.num == 3 }.raw)                     // channel 2 = meshsurvey, never 0/1
        assertEquals(1L, pkt.first { it.num == 10 }.raw)                    // want_ack -> implicit ACK
        val id = pkt.first { it.num == 6 }.raw
        h.rx(FromRadioEncoder.packet(me, me, 900, Port.ROUTING, FromRadioEncoder.routing(0), requestId = id))
        val p = h.store.probes().single()
        assertEquals(ProbeKind.MT_CHANNEL, p.kind); assertEquals(ProbeOutcome.HEARD, p.outcome); assertTrue(p.heard.single().repeated)
    }

    @Test fun meshtasticTracerouteRecordsHopsAndSnr() {
        val me = 0x0a0a0a0aL
        val h = Harness(myNode = me)
        h.engine.shared.setExperimentalTx(true)
        val probes = h.engine.probes
        probes.trace("!11223344")
        val pkt = Wire.parse(Wire.parse(h.link.sent.last()).first { it.num == 1 }.bytes!!)
        assertEquals(0x11223344L, pkt.first { it.num == 2 }.raw)
        val id = pkt.first { it.num == 6 }.raw
        val route = ProtoWriter().fixed32(1, 0x55667788L).bytes(2, byteArrayOf(24, 12)).fixed32(3, 0x55667788L).bytes(4, byteArrayOf(20, 8)).toByteArray()
        h.rx(FromRadioEncoder.packet(0x11223344L, me, 901, Port.TRACEROUTE, route, requestId = id))
        val p = h.store.probes().single()
        assertEquals(ProbeOutcome.HEARD, p.outcome)
        assertEquals(listOf("mt:!55667788", "mt:!11223344"), p.heard.map { it.id })
        assertEquals(6.0, p.heard[0].snr); assertEquals(3.0, p.heard[1].snr); assertEquals(2.0, p.heard[1].remoteSnr)
        assertTrue(p.detail!!.contains("1 hop via !55667788"), p.detail)
        assertTrue(probes.trace("!11223344").contains("30 s apart"))         // firmware-friendly gap
        assertEquals(MeshProto.decodeRouteDiscovery(route).route, listOf(0x55667788L))
    }

    @Test fun stopEndsHybrid() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        m.eng.probes.startHybrid()
        assertTrue(m.eng.probes.state.value.hybrid)
        m.eng.probes.stopHybrid("stopped by user")
        assertTrue(!m.eng.probes.state.value.hybrid)
        assertEquals(MeshCore.CMD_APP_START, MeshCore.CMD_APP_START)
    }
}
