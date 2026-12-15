package meshsurvey.core

import meshsurvey.core.chat.ChatController
import meshsurvey.core.chat.ChatStatus
import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.proto.Port
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.f
import meshsurvey.core.radio.MeshCoreTx
import meshsurvey.core.sim.FromRadioEncoder
import meshsurvey.core.store.SqlStore
import meshsurvey.core.engine.SurveyEngine
import meshsurvey.core.testsupport.testDriver
import meshsurvey.core.util.ManualClock
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Basic chat on a simulated radio: channels, sending, acknowledgements, incoming messages, MeshCore channel decryption. */
class ChatTest {
    private val me = 0x0a0a0a0aL
    private val friend = 0x0b0b0b0bL
    private fun sentPackets(h: Harness) = h.link.sent.mapNotNull { Wire.parse(it).f(1)?.bytes }

    private fun meshtastic(): Harness = Harness(myNode = me).also {
        it.rx(FromRadioEncoder.channel(0, "", 1))
        it.rx(FromRadioEncoder.channel(1, "Hikers", 2))
        it.rx(FromRadioEncoder.channel(2, "", 0))
        it.rx(FromRadioEncoder.nodeInfo(friend, "Ridge Base", "RDG", 0, null, null))
        it.engine.tick()
    }

    @Test fun listsOnlyTheChannelsTheRadioHasSetUp() {
        val chat = meshtastic().engine.chat
        chat.opened(0)
        assertEquals(listOf("Primary", "Hikers"), chat.state.value.channels.map { it.label })
    }

    @Test fun sendsABroadcastWithAckRequestedAndMarksItWhenANeighbourRepeatsIt() {
        val h = meshtastic(); val chat = h.engine.chat
        chat.opened(1)
        assertNull(chat.send(1, "  heading up the ridge  "))
        val pkt = Wire.parse(sentPackets(h).last())
        assertEquals(BROADCAST, pkt.f(2)!!.u32)
        assertEquals(1, pkt.f(3)!!.int)
        val data = Wire.parse(pkt.f(4)!!.bytes!!)
        assertEquals(Port.TEXT, data.f(1)!!.int)
        assertEquals("heading up the ridge", data.f(2)!!.str)
        assertTrue(pkt.f(10)!!.bool, "want_ack is set")
        val id = pkt.f(6)!!.u32
        assertEquals(ChatStatus.SENDING, chat.state.value.messages.last().status)
        h.rx(FromRadioEncoder.packet(me, me, 77, Port.ROUTING, FromRadioEncoder.routing(0), requestId = id))
        assertEquals(ChatStatus.HEARD, chat.state.value.messages.last().status)
    }

    @Test fun directMessageIsDeliveredOnlyWhenTheNodeItWasForAnswers() {
        val h = meshtastic(); val chat = h.engine.chat
        assertNull(chat.send(0, "you up?", to = friend))
        val id = Wire.parse(sentPackets(h).last()).f(6)!!.u32
        h.rx(FromRadioEncoder.packet(friend, me, 78, Port.ROUTING, FromRadioEncoder.routing(0), requestId = id))
        assertEquals(ChatStatus.DELIVERED, chat.state.value.messages.last().status)
        assertNull(chat.send(0, "again?", to = friend))
        val id2 = Wire.parse(sentPackets(h).last()).f(6)!!.u32
        h.rx(FromRadioEncoder.packet(me, me, 79, Port.ROUTING, FromRadioEncoder.routing(5), requestId = id2))   // MAX_RETRANSMIT
        val m = chat.state.value.messages.last()
        assertEquals(ChatStatus.FAILED, m.status); assertEquals("no neighbour repeated it", m.note)
    }

    @Test fun refusesWhatItCannotSend() {
        val h = meshtastic(); val chat = h.engine.chat
        assertNotNull(chat.send(0, "   "))
        assertNotNull(chat.send(0, "x".repeat(201)))
        assertNotNull(chat.send(2, "disabled slot"))
        val before = h.link.sent.size
        h.engine.shared.setRxOnly(true)
        assertNotNull(chat.send(0, "receive only is on"))
        assertEquals(before, h.link.sent.size, "nothing went to the radio")
    }

    @Test fun incomingMessagesShowWithNameSignalAndUnreadCount() {
        val h = meshtastic(); val chat = h.engine.chat
        chat.opened(0)
        h.rx(FromRadioEncoder.packet(friend, BROADCAST, 501, Port.TEXT, "copy that".encodeToByteArray(), snr = 4.5f, rssi = -97,
            hopLimit = 3, hopStart = 3, channel = 1, rxTime = h.liveTime()))
        val m = chat.state.value.messages.single()
        assertEquals("copy that", m.text); assertEquals("Ridge Base", m.fromName); assertEquals(1, m.channel)
        assertEquals(4.5, m.snr!!, 1e-6); assertEquals(0, m.hops); assertNull(m.peer)
        assertEquals(mapOf(1 to 1), chat.state.value.unread)
        chat.opened(1)
        assertTrue(chat.state.value.unread.isEmpty())
        h.rx(FromRadioEncoder.packet(friend, me, 502, Port.TEXT, "just you".encodeToByteArray(), rxTime = h.liveTime()))
        assertEquals(friend, chat.state.value.messages.last().peer)
    }

    @Test fun messageTextIsNeverWrittenToTheDatabase() {
        val h = meshtastic()
        h.rx(FromRadioEncoder.packet(friend, BROADCAST, 503, Port.TEXT, "secret rendezvous".encodeToByteArray(), rxTime = h.liveTime()))
        assertEquals(1, h.engine.chat.state.value.messages.size)
        val dump = h.store.observations(meshsurvey.core.store.ObsFilter()).joinToString { it.toString() }
        assertTrue("secret rendezvous" !in dump)
    }

    // ------------------------------------------------------------------ MeshCore

    private fun groupPayload(secret: ByteArray, hash: Int, plaintext: ByteArray): ByteArray {
        val padded = plaintext.copyOf((plaintext.size + 15) / 16 * 16)
        val ct = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(secret, "AES")) }.doFinal(padded)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.copyOf(32), "HmacSHA256")) }.doFinal(ct).copyOf(2)
        return byteArrayOf(hash.toByte()) + mac + ct
    }

    @Test fun meshCoreChannelHashIsTheFirstByteOfTheSecretsSha256() {
        assertEquals(MeshCoreTx.WARDRIVING_HASH, ChatController.channelHash(MeshCoreTx.WARDRIVING_SECRET))
        val s = MessageDigest.getInstance("SHA-256").digest("#hikers".toByteArray()).copyOf(16)
        assertEquals(MessageDigest.getInstance("SHA-256").digest(s)[0].toInt() and 0xff, ChatController.channelHash(s))
    }

    @Test fun meshCoreReadsChannelsDecryptsMessagesAndSends() {
        val eng = SurveyEngine(SqlStore(testDriver()), ManualClock())
        val link = MeshCoreTest.ProbeLink()
        eng.connect(link)
        val l = link.l!!
        with(MeshCoreTest) {
            l.onMeshCoreFrame(deviceInfo()); l.onMeshCoreFrame(selfInfo(key(0xa1)))
            l.onMeshCoreFrame(byteArrayOf(2, 0, 0, 0, 0)); l.onMeshCoreFrame(byteArrayOf(4, 0, 0, 0, 0))
        }
        val chat = eng.chat
        chat.opened(0)
        assertTrue(link.mc.any { it[0].toInt() == 31 }, "channels were read")
        val hikers = MessageDigest.getInstance("SHA-256").digest("#hikers".toByteArray()).copyOf(16)
        fun info(i: Int, name: String, secret: ByteArray) = byteArrayOf(18, i.toByte()) + name.encodeToByteArray().copyOf(32) + secret
        l.onMeshCoreFrame(info(0, "Public", ByteArray(16) { (it + 1).toByte() }))
        l.onMeshCoreFrame(info(1, "#hikers", hikers))
        l.onMeshCoreFrame(info(2, "", ByteArray(16)))
        assertEquals(listOf("Public", "#hikers"), chat.state.value.channels.map { it.label })

        val plain = byteArrayOf(0x10, 0x20, 0x30, 0x40, 0) + "Ridge: trail is clear".toByteArray()
        l.onMeshCoreFrame(MeshCoreTest.rx(5, listOf(0x31), groupPayload(hikers, ChatController.channelHash(hikers), plain), snr = 7.25))
        val m = chat.state.value.messages.single()
        assertEquals("trail is clear", m.text); assertEquals("Ridge", m.fromName); assertEquals(1, m.channel); assertEquals(1, m.hops)

        assertNull(chat.send(1, "on my way"))
        val f = link.mc.last()
        assertEquals(MeshCoreTx.CMD_SEND_CHANNEL_TXT_MSG, f[0].toInt() and 0xff)
        assertEquals(1, f[2].toInt())
        assertEquals("on my way", f.copyOfRange(7, f.size).decodeToString())
        l.onMeshCoreFrame(byteArrayOf(6, 0, 0, 0, 0, 0, 0, 0, 0, 0))   // RESP_SENT
        assertEquals(ChatStatus.SENT, chat.state.value.messages.last().status)
        assertNotNull(chat.send(1, "direct", to = 5L))

        // repeaters echo our own message back, and the same message from Ridge arrives again along another path
        fun hear(text: String, path: List<Int>) = l.onMeshCoreFrame(MeshCoreTest.rx(5, path,
            groupPayload(hikers, ChatController.channelHash(hikers), byteArrayOf(0x11, 0x20, 0x30, 0x40, 0) + text.toByteArray()), snr = 3.0))
        hear("SupremeVermin: on my way", listOf(0x31))
        hear("SupremeVermin: on my way", listOf(0x31, 0x44, 0x52))
        hear("Ridge: trail is clear", listOf(0x44, 0x31))
        val msgs = chat.state.value.messages
        assertEquals(listOf("trail is clear", "on my way"), msgs.map { it.text })      // no copies shown as new messages
        assertEquals(ChatStatus.HEARD, msgs.last().status)                            // the echo shows a neighbour repeated it
    }
}
