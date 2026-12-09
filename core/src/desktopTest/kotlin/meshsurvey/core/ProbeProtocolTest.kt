package meshsurvey.core

import meshsurvey.core.proto.MeshProto
import meshsurvey.core.proto.ProtoWriter
import meshsurvey.core.radio.Aes128
import meshsurvey.core.radio.MeshCore
import meshsurvey.core.radio.MeshCoreTx
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Wire formats for MeshCore pings (MeshMapper-style) and Meshtastic traceroute / private-channel setup. */
class ProbeProtocolTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Test fun aesMatchesFips197() {
        val key = hex("000102030405060708090a0b0c0d0e0f")
        val ct = hex("69c4e0d86a7b0430d8cdb78070b4c55a")
        assertEquals("00112233445566778899aabbccddeeff", Aes128(key).decryptBlock(ct).hex())
    }

    @Test fun aesMatchesJavaOnRandomBlocks() {
        val r = java.util.Random(7)
        repeat(20) {
            val key = ByteArray(16).also(r::nextBytes); val pt = ByteArray(48).also(r::nextBytes)
            val c = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
            assertContentEquals(pt, Aes128(key).decryptEcb(c.doFinal(pt)))
        }
    }

    @Test fun wardrivingChannelConstantsMatchSha256() {
        val secret = MessageDigest.getInstance("SHA-256").digest("#wardriving".toByteArray()).copyOf(16)
        assertContentEquals(secret, MeshCoreTx.WARDRIVING_SECRET)
        assertEquals(MessageDigest.getInstance("SHA-256").digest(secret)[0].toInt() and 0xff, MeshCoreTx.WARDRIVING_HASH)
    }

    /** Builds a GRP_TXT payload exactly as MeshCore firmware does: hash | HMAC-SHA256(secret‖0¹⁶, ct)[0..2] | AES-ECB(plaintext). */
    private fun groupPayload(secret: ByteArray, hash: Int, plaintext: ByteArray): ByteArray {
        val padded = plaintext.copyOf((plaintext.size + 15) / 16 * 16)
        val ct = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(secret, "AES")) }.doFinal(padded)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.copyOf(32), "HmacSHA256")) }.doFinal(ct).copyOf(2)
        return byteArrayOf(hash.toByte()) + mac + ct
    }

    private fun plain(text: String) = byteArrayOf(0x10, 0x20, 0x30, 0x40, 0) + "Vermin: $text".toByteArray()

    @Test fun decryptsOwnWardrivingPing() {
        val payload = groupPayload(MeshCoreTx.WARDRIVING_SECRET, MeshCoreTx.WARDRIVING_HASH, plain("MS:a1b2c3d4"))
        assertEquals("Vermin: MS:a1b2c3d4", MeshCoreTx.decryptGroupText(payload, MeshCoreTx.WARDRIVING_SECRET, MeshCoreTx.WARDRIVING_HASH))
        assertTrue(MeshCoreTx.isOwnPing(payload, "a1b2c3d4"))
        assertTrue(!MeshCoreTx.isOwnPing(payload, "ffffffff"))
    }

    @Test fun rejectsOtherChannelsAndBadMac() {
        val other = groupPayload(ByteArray(16) { 9 }, 0x33, plain("MS:a1b2c3d4"))
        assertNull(MeshCoreTx.decryptGroupText(other, MeshCoreTx.WARDRIVING_SECRET, MeshCoreTx.WARDRIVING_HASH))
        val tampered = groupPayload(MeshCoreTx.WARDRIVING_SECRET, MeshCoreTx.WARDRIVING_HASH, plain("MS:a1b2c3d4")).also { it[1] = (it[1] + 1).toByte() }
        assertNull(MeshCoreTx.decryptGroupText(tampered, MeshCoreTx.WARDRIVING_SECRET, MeshCoreTx.WARDRIVING_HASH))
    }

    @Test fun macUsesHmacSha256() {
        val payload = groupPayload(MeshCoreTx.WARDRIVING_SECRET, MeshCoreTx.WARDRIVING_HASH, plain("x"))
        assertContentEquals(payload.copyOfRange(1, 3), MeshCoreTx.mac2(MeshCoreTx.WARDRIVING_SECRET, payload.copyOfRange(3, payload.size)))
    }

    @Test fun channelTextFrame() {
        val f = MeshCoreTx.sendChannelText(3, 0x01020304L, "MS:ab")
        assertEquals("03000304030201" + "MS:ab".toByteArray().hex(), f.hex())
    }

    @Test fun setAndDecodeChannel() {
        val f = MeshCoreTx.setChannel(2, "#wardriving", MeshCoreTx.WARDRIVING_SECRET)
        assertEquals(50, f.size); assertEquals(32, f[0].toInt()); assertEquals(2, f[1].toInt())
        val info = byteArrayOf(MeshCoreTx.RESP_CHANNEL_INFO.toByte()) + f.copyOfRange(1, 50)
        val c = assertNotNull(MeshCoreTx.decodeChannelInfo(info))
        assertEquals(2, c.index); assertEquals("#wardriving", c.name); assertTrue(c.isWardriving); assertTrue(!c.isEmpty)
        val empty = assertNotNull(MeshCoreTx.decodeChannelInfo(byteArrayOf(18, 5) + ByteArray(48)))
        assertTrue(empty.isEmpty)
    }

    @Test fun discoveryRequestAndResponse() {
        assertEquals("37800c78563412", MeshCoreTx.discoveryRequest(0x12345678L).hex())
        val key = ByteArray(32) { (it + 1).toByte() }
        // PUSH_CONTROL_DATA: snr×4 = 28 (7 dB), rssi -90, path len 0, payload: 0x92 (resp | repeater), remote snr×4 = -10, tag, key.
        val frame = byteArrayOf(0x8E.toByte(), 28, (-90).toByte(), 0, 0x92.toByte(), (-10).toByte(), 0x78, 0x56, 0x34, 0x12) + key
        val d = assertNotNull(MeshCoreTx.decodeDiscovery(frame))
        assertEquals(0x12345678L, d.tag); assertEquals(2, d.nodeType); assertEquals(7.0, d.snr); assertEquals(-90, d.rssi)
        assertEquals(-2.5, d.remoteSnr); assertEquals(key.hex(), d.keyHex)
        assertNull(MeshCoreTx.decodeDiscovery(byteArrayOf(0x8E.toByte(), 0, 0, 0, 0x80.toByte(), 0, 1, 2, 3, 4)))
    }

    @Test fun traceRequestAndData() {
        assertEquals("2478563412000000000" + "0ab", MeshCoreTx.traceRequest(0x12345678L, byteArrayOf(0xab.toByte())).hex())
        // PUSH_TRACE_DATA: reserved, path_len 1, flags 0, tag, auth, path [ab], snr per hop [20 (5 dB)], final snr [-8 (-2 dB)].
        val f = byteArrayOf(0x89.toByte(), 0, 1, 0, 0x78, 0x56, 0x34, 0x12, 0, 0, 0, 0, 0xab.toByte(), 20, (-8).toByte())
        val t = assertNotNull(MeshCoreTx.decodeTrace(f))
        assertEquals(0x12345678L, t.tag); assertEquals(listOf("ab"), t.pathHex); assertEquals(listOf(5.0), t.hopSnr); assertEquals(-2.0, t.finalSnr)
    }

    @Test fun meshCoreTxCommandsAreSeparateFromListenAllowlist() {
        assertTrue(MeshCoreTx.CMD_SEND_CHANNEL_TXT_MSG !in MeshCore.ALLOWED_COMMANDS)
        assertEquals(setOf(3, 36, 55), MeshCoreTx.RADIATING_COMMANDS)
        assertEquals(setOf(31, 32), MeshCoreTx.CHANNEL_COMMANDS)
    }

    // ---- Meshtastic ----

    @Test fun tracerouteRequest() {
        val b = MeshProto.sendTraceroute(0x11223344L, 0x55L)
        val pkt = meshsurvey.core.proto.Wire.parse(meshsurvey.core.proto.Wire.parse(b).first { it.num == 1 }.bytes!!)
        assertEquals(0x11223344L, pkt.first { it.num == 2 }.raw)
        val data = meshsurvey.core.proto.Wire.parse(pkt.first { it.num == 4 }.bytes!!)
        assertEquals(70L, data.first { it.num == 1 }.raw)
        assertEquals(1L, data.first { it.num == 3 }.raw) // want_response
    }

    @Test fun routeDiscoveryDecodesPackedAndUnpacked() {
        val packed = ProtoWriter().bytes(1, byteArrayOf(0x44, 0x33, 0x22, 0x11, 0x88.toByte(), 0x77, 0x66, 0x55))
            .bytes(2, byteArrayOf(20, 0x7c)) // packed int32 varints 20 and 124 = SNR x4 -> 5.0, 31.0 dB
            .toByteArray()
        val r = MeshProto.decodeRouteDiscovery(packed)
        assertEquals(listOf(0x11223344L, 0x55667788L), r.route)
        assertEquals(listOf(5.0, 31.0), r.snrTowards)
        val unpacked = ProtoWriter().fixed32(3, 0x0abcdefL).varint(4, 12).toByteArray()
        val u = MeshProto.decodeRouteDiscovery(unpacked)
        assertEquals(listOf(0x0abcdefL), u.routeBack); assertEquals(listOf(3.0), u.snrBack)
    }

    @Test fun setChannelAdmin() {
        val psk = ByteArray(32) { it.toByte() }
        val a = meshsurvey.core.proto.Wire.parse(MeshProto.adminSetChannel(3, "meshsurvey", psk))
        val ch = meshsurvey.core.proto.Wire.parse(a.single { it.num == 33 }.bytes!!)
        assertEquals(3L, ch.first { it.num == 1 }.raw)
        assertEquals(2L, ch.first { it.num == 3 }.raw) // SECONDARY
        val settings = meshsurvey.core.proto.Wire.parse(ch.first { it.num == 2 }.bytes!!)
        assertContentEquals(psk, settings.first { it.num == 2 }.bytes)
        assertEquals("meshsurvey", settings.first { it.num == 3 }.bytes!!.decodeToString())
    }
}
