package meshsurvey.core

import meshsurvey.core.MeshCoreTest.Companion.contact
import meshsurvey.core.MeshCoreTest.Companion.deviceInfo
import meshsurvey.core.MeshCoreTest.Companion.key
import meshsurvey.core.MeshCoreTest.Companion.rx
import meshsurvey.core.MeshCoreTest.Companion.selfInfo
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.model.Fix
import meshsurvey.core.model.FixSource
import meshsurvey.core.probe.ActiveProfile
import meshsurvey.core.probe.ProbeController
import meshsurvey.core.probe.ProbeKind
import meshsurvey.core.probe.ProbeOutcome
import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.ProtoWriter
import meshsurvey.core.proto.Wire
import meshsurvey.core.radio.MeshCore
import meshsurvey.core.radio.MeshCoreTx
import meshsurvey.core.radio.MeshProtocol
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
import kotlin.test.assertFalse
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

    /** Toolkit M1: a 2-byte key would go out as a 2-hop path of 1-byte hashes; it is refused, never shortened. */
    @Test fun meshCoreTraceRefusesAWiderKeyAndSendsNothing() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        val before = m.link.mc.count { frameCode(it) == MeshCoreTx.CMD_SEND_TRACE_PATH }
        m.eng.probes.trace("a3f1").let { assertTrue(it.contains("not sent"), it) }
        assertEquals(before, m.link.mc.count { frameCode(it) == MeshCoreTx.CMD_SEND_TRACE_PATH })
        m.eng.probes.trace("a3").let { assertTrue(it.contains("Trace sent"), it) }
        val sent = m.link.mc.last { frameCode(it) == MeshCoreTx.CMD_SEND_TRACE_PATH }
        assertEquals(1, sent.size - 10)                       // cmd + tag + auth + flags, then exactly one hash byte
        assertEquals(0xa3, sent.last().toInt() and 0xff)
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

    @Test fun aProbeStoppedBeforeItReachedTheRadioLeavesNoFalseHole() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.link.hold = true                                   // the discovery waits in the link's queue
        m.eng.probes.discover()
        m.eng.shared.setRxOnly(true); m.eng.radio.revokeTransmissions()   // withdrawn before it went out (as Station does)
        m.clock.advance(8_000); m.eng.tick()
        assertTrue(m.link.held.isEmpty())
        assertTrue(m.store.probes().isEmpty(), "a probe that was never sent must not be saved as 'nothing heard'")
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
        (2..7).forEach { h.rx(FromRadioEncoder.channel(it, "", 0)) }        // the radio lists every slot, disabled ones too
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

    @Test fun meshtasticChannelIsNeverAddedWhenASlotEntryIsMissing() {
        // Audit 2026-12-20 #1: slot 2's entry was lost on the way. It may hold a channel in use, so nothing is offered or written.
        val h = Harness(myNode = 0x0a0a0a0aL)
        h.engine.shared.setExperimentalTx(true)
        h.rx(FromRadioEncoder.channel(0, "", 1))
        h.rx(FromRadioEncoder.channel(1, "friends", 2))
        (3..7).forEach { h.rx(FromRadioEncoder.channel(it, "", 0)) }
        assertFalse(h.engine.radio.channelListComplete)
        assertNull(h.engine.radio.freeChannelSlot())
        h.engine.probes.checkChannel()
        assertNull(h.engine.probes.state.value.freeSlot)
        assertTrue(h.engine.probes.state.value.channelNote!!.contains("7 of 8"))
        val before = h.link.sent.size
        assertTrue(h.engine.probes.addChannel().contains("No free slot"))
        assertNull(h.engine.radio.addMeshSurveyChannel(ByteArray(32)))
        assertEquals(before, h.link.sent.size)                              // nothing reached the radio
        h.rx(FromRadioEncoder.channel(2, "", 0))                            // once slot 2 is known to be empty, it is offered
        assertEquals(2, h.engine.radio.freeChannelSlot())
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

    // ---------------------------------------------------------------- Active mode (MeshMapper's Hybrid: ping and discovery alternating)

    private fun discCount(m: Mc) = m.link.mc.count { frameCode(it) == MeshCoreTx.CMD_SEND_CONTROL_DATA }

    @Test fun activeLiberalAlternatesPingAndDiscoveryEveryIntervalEvenWhenStationary() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        assertEquals(ActiveProfile.LIBERAL, m.eng.probes.state.value.profile)   // default: 15 s, no distance, no square skipping
        m.eng.probes.startActive(); m.eng.tick()
        assertEquals(1, pingCount(m)); assertEquals(0, discCount(m))
        m.clock.advance(10_000); m.fix(); m.eng.tick()
        assertEquals(0, discCount(m))                                        // not yet: 15 s interval
        assertTrue(m.eng.probes.state.value.activeNote!!.startsWith("Next disc"), m.eng.probes.state.value.activeNote)
        m.clock.advance(5_100); m.fix(); m.eng.tick()
        assertEquals(1, discCount(m))
        m.clock.advance(15_100); m.fix(); m.eng.tick()                       // same spot: Liberal still pings
        assertEquals(2, pingCount(m))
        m.eng.shared.setRxOnly(true); m.clock.advance(1_000); m.eng.tick()
        assertTrue(!m.eng.probes.state.value.active)
    }

    @Test fun activeConservativeDefersHeardSquaresAndSkipsWhileStationary() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        heardPingHere(m)
        m.eng.probes.setActiveProfile(ActiveProfile.CONSERVATIVE)
        assertEquals(30, m.eng.probes.state.value.intervalS)
        assertEquals(25, m.eng.probes.state.value.minDistanceM)
        assertTrue(m.eng.probes.state.value.smartPinging)
        m.clock.advance(31_000); m.fix()
        m.eng.probes.startActive(); m.eng.tick()
        assertEquals(1, pingCount(m))                                        // heard square: the ping is held
        assertTrue(m.eng.probes.state.value.activeNote!!.startsWith("Deferred"), m.eng.probes.state.value.activeNote)
        m.eng.probes.ping()                                                  // manual pings are never held
        assertEquals(2, pingCount(m))
        m.clock.advance(5_100); m.eng.tick()
        m.clock.advance(1_000); m.fix(45.41, -75.70); m.eng.tick()           // a square with no heard result: the held ping goes
        assertEquals(3, pingCount(m))
        m.clock.advance(30_100); m.fix(45.41, -75.70); m.eng.tick()          // next interval: discovery (first of its kind)
        assertEquals(1, discCount(m))
        m.clock.advance(30_100); m.fix(45.41, -75.70); m.eng.tick()          // not moved 25 m since the last ping: skipped
        assertEquals(3, pingCount(m))
        assertTrue(m.eng.probes.state.value.activeNote!!.startsWith("Skipped"), m.eng.probes.state.value.activeNote)
        m.clock.advance(1_000); m.fix(45.4105, -75.70); m.eng.tick()         // about 55 m on: pinged
        assertEquals(4, pingCount(m))
    }

    @Test fun oldHeardResultsDoNotHoldPings() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        heardPingHere(m)
        m.eng.probes.setActiveProfile(ActiveProfile.CONSERVATIVE)
        m.clock.advance(meshsurvey.core.probe.ProbeController.SMART_RECENT_MS + 60_000); m.fix()
        m.eng.probes.startActive(); m.eng.tick()
        assertEquals(2, pingCount(m))
    }

    @Test fun activeStopsAfter30MinutesWithoutMovingAndOnStop() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        m.eng.probes.startActive()
        // wandering about 110 m back and forth inside the 150 m circle counts as not moving
        repeat(119) { i -> m.clock.advance(15_000); m.fix(if (i % 2 == 0) 45.4010 else 45.40, -75.70); m.eng.tick() }
        assertTrue(m.eng.probes.state.value.active)
        repeat(3) { i -> m.clock.advance(15_000); m.fix(if (i % 2 == 0) 45.4010 else 45.40, -75.70); m.eng.tick() }
        assertTrue(!m.eng.probes.state.value.active)
        assertTrue(m.eng.probes.state.value.message!!.contains("30 min"))
        m.eng.probes.startActive()
        m.eng.probes.stopActive("stopped by user")
        assertTrue(!m.eng.probes.state.value.active)
    }

    @Test fun meshtasticActiveIsNeverFasterThan30s() {
        assertEquals(30, ProbeController.effectiveIntervalS(MeshProtocol.MESHTASTIC, 15))
        assertEquals(15, ProbeController.effectiveIntervalS(MeshProtocol.MESHCORE, 15))
        assertEquals(60, ProbeController.effectiveIntervalS(MeshProtocol.MESHTASTIC, 60))
    }

    // ---------------------------------------------------------------- #wardriving added on connect (MeshMapper's channel set-up)

    private fun answerChannels(m: Mc, names: Map<Int, String> = mapOf(0 to "Public")) {
        for (i in 0 until 8) m.channelInfo(i, names[i] ?: "", when {
            names[i] == MeshCoreTx.WARDRIVING_NAME -> MeshCoreTx.WARDRIVING_SECRET
            names[i] != null -> ByteArray(16) { 5 }
            else -> ByteArray(16)
        })
    }

    @Test fun wardrivingChannelIsAddedOnConnectIntoTheFirstEmptySlot() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.eng.probes.setAutoChannel(true)                                    // the user turned it on
        m.eng.tick()                                                         // ready + allowed: reads the channel list
        assertEquals(8, m.link.mc.count { frameCode(it) == MeshCoreTx.CMD_GET_CHANNEL })
        answerChannels(m)
        val set = m.link.mc.single { frameCode(it) == MeshCoreTx.CMD_SET_CHANNEL }
        assertEquals(1, set[1].toInt())
        m.eng.tick()
        assertEquals(8, m.link.mc.count { frameCode(it) == MeshCoreTx.CMD_GET_CHANNEL }) // once per connection, not every tick
    }

    /** Review S1: turning auto-add on for one radio must not write #wardriving into a different radio that connects later. */
    @Test fun autoAddIsRememberedPerRadio() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.eng.probes.setAutoChannel(true)                                    // on for radio a1 only
        val b = MeshCoreTest.ProbeLink()
        m.eng.connect(b)
        b.l!!.onMeshCoreFrame(deviceInfo()); b.l!!.onMeshCoreFrame(selfInfo(key(0xb2)))
        b.l!!.onMeshCoreFrame(byteArrayOf(2, 0, 0, 0, 0)); b.l!!.onMeshCoreFrame(byteArrayOf(4, 0, 0, 0, 0))
        assertEquals(RadioState.READY, m.eng.radio.state)
        assertTrue(!m.eng.probes.state.value.autoChannel, "the switch shows radio b2's own setting")
        m.eng.tick()
        for (i in 0 until 8) b.l!!.onMeshCoreFrame(byteArrayOf(MeshCoreTx.RESP_CHANNEL_INFO.toByte(), i.toByte()) + (if (i == 0) "Public" else "").encodeToByteArray().copyOf(32) + ByteArray(16) { (if (i == 0) 5 else 0).toByte() })
        assertTrue(b.mc.none { frameCode(it) == MeshCoreTx.CMD_SET_CHANNEL }, "nothing written to the other radio")
        assertEquals(1, m.eng.probes.state.value.freeSlot)
    }

    @Test fun existingWardrivingChannelIsReusedAndNothingIsAddedWhenBlockedOrOff() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.eng.tick()
        answerChannels(m, mapOf(0 to "Public", 3 to MeshCoreTx.WARDRIVING_NAME))
        assertTrue(m.link.mc.none { frameCode(it) == MeshCoreTx.CMD_SET_CHANNEL })
        assertEquals(3, m.eng.probes.state.value.channelSlot)

        val r = Mc()                                                         // RX-only: not even read
        r.eng.shared.setExperimentalTx(true); r.eng.shared.setRxOnly(true)
        r.eng.tick()
        assertTrue(r.link.mc.none { frameCode(it) == MeshCoreTx.CMD_GET_CHANNEL })

        val o = Mc()                                                         // off unless asked for: read but not added
        o.eng.shared.setExperimentalTx(true)
        o.eng.tick()
        answerChannels(o)
        assertTrue(o.link.mc.none { frameCode(it) == MeshCoreTx.CMD_SET_CHANNEL })
        assertEquals(1, o.eng.probes.state.value.freeSlot)
    }
    /** Audit 2026-12-21: after a swap, chat and pings went to the old radio's slot numbers on the new radio. */
    @Test fun channelsOfTheLastRadioAreForgottenOnConnect() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.eng.chat.opened(1)
        m.eng.tick()
        answerChannels(m, mapOf(0 to "Public", 1 to "Family", 2 to MeshCoreTx.WARDRIVING_NAME))
        assertEquals(2, m.eng.probes.state.value.channelSlot)
        assertNull(m.eng.chat.send(1, "hi"))
        val b = MeshCoreTest.ProbeLink()
        m.eng.connect(b)
        b.l!!.onMeshCoreFrame(deviceInfo()); b.l!!.onMeshCoreFrame(selfInfo(key(0xb2)))
        b.l!!.onMeshCoreFrame(byteArrayOf(2, 0, 0, 0, 0)); b.l!!.onMeshCoreFrame(byteArrayOf(4, 0, 0, 0, 0))
        assertEquals(RadioState.READY, m.eng.radio.state)
        assertTrue(m.eng.chat.channels().isEmpty()); assertNull(m.eng.probes.state.value.channelSlot)
        assertTrue(m.eng.chat.state.value.messages.isEmpty(), "the old radio's messages don't sit under the new one's channels")
        assertTrue(m.eng.chat.send(1, "dinner at 6")!!.contains("not set up"))
        m.eng.probes.ping()
        assertTrue(b.mc.none { frameCode(it) == 3 }, "nothing was sent on a guessed slot")
        m.eng.tick()
        for (i in 0 until 8) b.l!!.onMeshCoreFrame(byteArrayOf(MeshCoreTx.RESP_CHANNEL_INFO.toByte(), i.toByte()) + (if (i == 0) "Public" else "").encodeToByteArray().copyOf(32) + ByteArray(16) { (if (i == 0) 5 else 0).toByte() })
        assertEquals(listOf("Public"), m.eng.chat.channels().map { it.name })
    }

    @Test fun textBiggerThanAnAndroidRowWindowIsReadWhole() {
        val st = SqlStore(testDriver())
        val big = "aé\uD83D\uDE00".repeat(300_000)
        st.setMeta("big", big); st.setMeta("small", "x"); st.setMeta("empty", "")
        assertEquals(big, st.getMeta("big")); assertEquals("x", st.getMeta("small")); assertEquals("", st.getMeta("empty")); assertNull(st.getMeta("none"))
        st.saveCommunityCache("a", big, null, 5L)
        assertEquals(Triple(big, null as String?, 5L), st.communityCache("a"))
    }

    // ---- Field Edition: Active decisions log, recency window, and the preview matching the live rule

    /** Drives Active once a second: [secondsStill] in place, then east at about 15 m/s. Returns (lat, lon, ms) per tick. */
    private fun drive(m: Mc, secondsStill: Int, secondsMoving: Int): List<meshsurvey.core.probe.ActivePreview.Point> {
        val out = ArrayList<meshsurvey.core.probe.ActivePreview.Point>()
        var lon = -75.70
        for (i in 0 until secondsStill + secondsMoving) {
            if (i >= secondsStill) lon += 15.0 / (111_320.0 * kotlin.math.cos(45.40 * kotlin.math.PI / 180))
            m.fix(45.40, lon)
            out += meshsurvey.core.probe.ActivePreview.Point(m.clock.wallMs(), 45.40, lon)
            m.eng.tick()
            m.clock.advance(1_000)
        }
        return out
    }

    @Test fun deferralsAreLoggedAsTheirOwnEventsNeverAsFailedPings() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        heardPingHere(m)
        m.eng.probes.setActiveProfile(ActiveProfile.CONSERVATIVE)
        m.eng.probes.startActive()
        drive(m, 90, 0)
        val log = m.eng.probes.state.value.activeLog
        val held = log.filter { it.type == meshsurvey.core.probe.ActivePreview.Type.DEFERRED }
        assertEquals(1, held.size, log.toString())                       // one event for the whole hold, not one per second
        assertTrue(held[0].lastMs - held[0].firstMs >= 80_000)
        assertEquals(1, pingCount(m))                                     // only the manual ping went
        assertTrue(m.store.probes().none { it.outcome == ProbeOutcome.FAILED })
        m.eng.probes.stopActive()
        assertEquals(meshsurvey.core.probe.ActivePreview.Type.STOPPED, m.eng.probes.state.value.activeLog.last().type)
    }

    @Test fun aDeferredFloodAlsoHoldsTheDiscoveryThatWouldFollow() {
        // Verified behaviour, kept on purpose (no extra airtime): discovery takes its turn only after a flood ping goes out,
        // so while the square stays covered neither is sent.
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        heardPingHere(m)
        m.eng.probes.setActiveProfile(ActiveProfile.CONSERVATIVE)
        m.eng.probes.startActive()
        drive(m, 200, 0)
        assertEquals(1, pingCount(m))
        assertEquals(0, discCount(m))
    }

    @Test fun shorterRecencyWindowLetsAnOldHeardSquareBePingedAgain() {
        val m = Mc()
        m.eng.shared.setExperimentalTx(true)
        m.setUpChannel()
        m.fix()
        heardPingHere(m)
        m.eng.probes.setActiveProfile(ActiveProfile.CONSERVATIVE)
        m.eng.probes.setSmartRecentH(6)
        assertEquals(6, m.eng.probes.state.value.smartRecentH)
        m.clock.advance(7 * 3600_000L); m.fix()
        m.eng.probes.startActive(); m.eng.tick()
        assertEquals(2, pingCount(m))
        m.eng.probes.setSmartRecentH(5)                                   // not an offered value: ignored
        assertEquals(6, m.eng.probes.state.value.smartRecentH)
    }

    @Test fun previewSendsWhatTheLiveRuleSendsOnTheSameDrive() {
        for (conservative in listOf(true, false)) {
            val m = Mc()
            m.eng.shared.setExperimentalTx(true)
            m.setUpChannel()
            m.fix()
            heardPingHere(m)
            val coveredSq = meshsurvey.core.probe.ActivePreview.square(45.40, -75.70)
            m.eng.probes.setActiveProfile(if (conservative) ActiveProfile.CONSERVATIVE else ActiveProfile.LIBERAL)
            val pingsBefore = pingCount(m)
            m.eng.probes.startActive()
            val track = drive(m, 120, 300)
            val st = m.eng.probes.state.value
            val p = meshsurvey.core.probe.ActivePreview.run(
                meshsurvey.core.probe.ActivePreview.Settings(MeshProtocol.MESHCORE, st.intervalS, st.minDistanceM, st.smartPinging,
                    st.smartRecentH, assumeHeard = false),
                track, setOf(coveredSq))
            assertEquals(pingCount(m) - pingsBefore, p.sent[ProbeKind.MC_PING] ?: 0, "pings, conservative=$conservative")
            assertEquals(discCount(m), p.sent[ProbeKind.MC_DISCOVER] ?: 0, "discoveries, conservative=$conservative")
            val liveHeld = st.activeLog.count { it.type == meshsurvey.core.probe.ActivePreview.Type.DEFERRED }
            val simHeld = p.events.count { it.type == meshsurvey.core.probe.ActivePreview.Type.DEFERRED }
            assertEquals(liveHeld, simHeld, "deferral events, conservative=$conservative")
        }
    }

}
