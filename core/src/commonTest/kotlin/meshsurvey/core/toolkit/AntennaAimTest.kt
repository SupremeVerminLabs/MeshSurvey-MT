package meshsurvey.core.toolkit

import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.toolkit.AntennaAim.Reading
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AntennaAimTest {
    private fun obs(heard: String?, snr: Double?, t: Long, hops: Int? = 0) = Observation(
        sessionId = "s", receiverNode = 1, rxMs = t, nodeRxTime = null, lat = null, lon = null, accuracyM = null, fixAgeMs = null,
        rssi = -100, snr = snr, packetId = t, fromNode = 0xabcd, toNode = 0xffffffffL, channel = 0, portnum = 3, type = PacketType.POSITION,
        status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = hops, relayByte = 0xcd, payloadLen = 10, preset = "LONG_FAST",
        region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF, heardId = heard)
    private fun r(vararg snr: Double) = snr.mapIndexed { i, s -> Reading(i * 1000L, s, -100) }

    @Test fun onlyDirectPacketsFromTheChosenTransmitterCount() {
        val o = listOf(obs("mc:aa", 3.0, 1), obs("mc:aa", 9.0, 2, hops = 2), obs("mc:bb", 5.0, 3), obs("mt:~cd", 1.0, 4), obs("mc:aa", 4.0, 5))
        assertEquals(listOf(3.0, 4.0), AntennaAim.readings(o, "mc:aa").map { it.snr })
        assertEquals(listOf("mc:aa" to 2, "mc:bb" to 1), AntennaAim.aimable(o))   // relayed "mt:~" never offered
    }

    @Test fun liveReadoutHasMedianPeakAndAge() {
        val n = AntennaAim.now(r(1.0, 7.0, 2.0, 3.0, 4.0), nowMs = 9_000)
        assertEquals(4.0, n.last?.snr); assertEquals(5L, n.ageS)
        assertEquals(3.0, n.medianSnr); assertEquals(7.0, n.peakSnr); assertTrue(n.sure)
        assertTrue(!AntennaAim.now(r(1.0, 2.0), 0).sure)
        assertNull(AntennaAim.now(emptyList(), 0).last)
    }

    @Test fun bestDirectionNeedsEnoughPacketsAndAClearGap() {
        val clear = AntennaAim.compare(mapOf("North" to r(5.0, 6.0, 5.5, 6.0, 5.0), "East" to r(2.0, 2.5, 3.0, 2.0, 2.0)))
        assertEquals("North", clear.best?.label)
        val close = AntennaAim.compare(mapOf("North" to r(5.0, 5.0, 5.0, 5.0, 5.0), "East" to r(4.5, 4.5, 4.5, 4.5, 4.5)))
        assertNull(close.best); assertTrue(close.line.startsWith("No clear best"))
        val few = AntennaAim.compare(mapOf("North" to r(9.0, 9.0), "East" to r(1.0, 1.0, 1.0, 1.0, 1.0)))
        assertNull(few.best); assertTrue(few.line.startsWith("Not enough"))
        assertNull(AntennaAim.compare(mapOf("North" to r(5.0))).best)
    }
}
