package meshsurvey.core.radio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NoiseFloorTest {
    // code 24, type 1, noise -112 (0xFF90 LE), rssi -97 (0x9F), snr -26/4 = -6.5 (0xE6), tx 3600 s, rx 70000 s
    private val fixture = byteArrayOf(24, 1, 0x90.toByte(), 0xFF.toByte(), 0x9F.toByte(), 0xE6.toByte(),
        0x10, 0x0E, 0, 0, 0x70, 0x11, 0x01, 0)

    @Test fun parsesTheSpecLayoutLittleEndianAndSigned() {
        val r = assertIs<NoiseFloor.Reply.Radio>(NoiseFloor.parse(fixture))
        assertEquals(-112, r.noiseFloorDbm); assertEquals(-97, r.lastRssiDbm); assertEquals(-6.5, r.lastSnrDb)
        assertEquals(3600L, r.txAirtimeS); assertEquals(70000L, r.rxAirtimeS)
    }

    @Test fun refusesShortErrorAndOtherReplies() {
        assertIs<NoiseFloor.Reply.Truncated>(NoiseFloor.parse(fixture.copyOf(9)))
        assertIs<NoiseFloor.Reply.Unsupported>(NoiseFloor.parse(byteArrayOf(MeshCore.RESP_ERR.toByte(), 2)))
        assertIs<NoiseFloor.Reply.Unsupported>(NoiseFloor.parse(byteArrayOf(24, 2) + ByteArray(12)))
        assertIs<NoiseFloor.Reply.Truncated>(NoiseFloor.parse(ByteArray(0)))
    }

    @Test fun commandGateIsNotLoosened() {
        assertFalse(NoiseFloor.CMD_GET_STATS in MeshCore.ALLOWED_COMMANDS)
    }

    @Test fun zeroAndImplausibleAreNotReadings() {
        val zero = fixture.copyOf().also { it[2] = 0; it[3] = 0 }
        assertFalse(NoiseFloor.sample(1, "A", NoiseFloor.parse(zero)).valid)
        val hot = fixture.copyOf().also { it[2] = 0xF6.toByte(); it[3] = 0xFF.toByte() } // -10 dBm
        assertFalse(NoiseFloor.sample(1, "A", NoiseFloor.parse(hot)).valid)
        assertTrue(NoiseFloor.sample(1, "A", NoiseFloor.parse(fixture)).valid)
    }

    @Test fun baselineNeedsThirtyAndStaysPerRadio() {
        val a = (0 until 29).map { NoiseFloor.Sample(it.toLong(), "A", -120 + it % 10, true) }
        assertEquals(NoiseFloor.BaselineState.Building(29, 30), NoiseFloor.baseline(a, "A"))
        val more = a + NoiseFloor.Sample(99, "A", -120, true) + (0 until 40).map { NoiseFloor.Sample(it.toLong(), "B", -90, true) }
        val b = assertIs<NoiseFloor.BaselineState.Ready>(NoiseFloor.baseline(more, "A")).b
        assertEquals(-120.0, b.dbm)
        assertEquals(10.0, NoiseFloor.aboveBaseline(NoiseFloor.Sample(1, "A", -110, true), b))
        assertNull(NoiseFloor.aboveBaseline(NoiseFloor.Sample(1, "B", -90, true), b))
    }

    @Test fun counterResetGivesNoAirtime() {
        val p = NoiseFloor.Reply.Radio(-110, -90, 1.0, 100, 1000)
        assertEquals(5L to 50L, NoiseFloor.airtimeDelta(p, p.copy(txAirtimeS = 105, rxAirtimeS = 1050)))
        assertNull(NoiseFloor.airtimeDelta(p, p.copy(txAirtimeS = 2, rxAirtimeS = 3)))
    }
}
