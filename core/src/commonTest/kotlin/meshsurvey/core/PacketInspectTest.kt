package meshsurvey.core

import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.proto.NodeRecord
import meshsurvey.core.toolkit.PacketInspect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PacketInspectTest {
    private fun obs(id: Long = 7, from: Long = 0xabcd, rx: Long = 1_000, to: Long = 0xffffffffL, start: Int? = 3, limit: Int? = 1,
                    relay: Int? = 0x22, len: Int? = 20, preset: String? = "LONG_FAST", lat: Double? = 45.0, lon: Double? = -75.0, receiver: Long = 1) =
        Observation(sessionId = "s", receiverNode = receiver, rxMs = rx, nodeRxTime = null, lat = lat, lon = lon, accuracyM = 5.0, fixAgeMs = 0,
            rssi = -100, snr = 2.0, packetId = id, fromNode = from, toNode = to, channel = 0, portnum = 3, type = PacketType.POSITION,
            status = RxStatus.DECODED, hopStart = start, hopLimit = limit, hopsAway = null, relayByte = relay, payloadLen = len, preset = preset,
            region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF)

    private fun node(num: Long, heard: Long?, lat: Double? = null, lon: Double? = null, name: String = "N$num") =
        NodeRecord(num, null, name, null, null, null, lat, lon, heard, null, null, false)

    @Test fun relayByteMatchesKnownNodesEndingInItNewestFirstAndNeverTheSender() {
        val nodes = listOf(node(0x1122, 100), node(0x3322, 300), node(0x4455, 400), node(0xab22, 500))
        assertEquals(listOf(0x3322L, 0x1122L), PacketInspect.relayCandidates(0x22, nodes, excluding = 0xab22).map { it.num })
        assertEquals(emptyList(), PacketInspect.relayCandidates(null, nodes))
    }

    @Test fun copiesOfTheSamePacketAreTimedFromTheFirst() {
        val first = obs(rx = 1_000); val again = obs(rx = 1_850, receiver = 2); val other = obs(id = 8, rx = 1_200)
        val c = PacketInspect.copies(again, listOf(other, again, first))
        assertEquals(listOf(0L, 850L), c.map { it.afterMs })
        assertEquals(1, PacketInspect.copies(obs(id = 9), emptyList()).size)
    }

    @Test fun hopsUsedAirtimeAndDestination() {
        assertEquals(2, PacketInspect.hopsUsed(obs(start = 3, limit = 1)))
        val ms = PacketInspect.airtimeMs(obs(len = 20))!!
        assertTrue(ms in 250.0..600.0, "$ms")
        assertEquals(ms, PacketInspect.airtimeMs(obs(len = 20, preset = "LongFast"))!!, 1e-9)
        assertNull(PacketInspect.airtimeMs(obs(preset = "Custom")))
        assertEquals("Everyone on the channel (broadcast)", PacketInspect.destination(obs(), emptyMap()) { "!$it" })
        assertEquals("Base · !5", PacketInspect.destination(obs(to = 5), mapOf(5L to node(5, 1, name = "Base"))) { "!$it" })
    }

    @Test fun distanceNeedsBothPositions() {
        val d = PacketInspect.distanceKm(obs(lat = 45.0, lon = -75.0), node(0xabcd, 1, 45.1, -75.0))!!
        assertEquals(11.1, d, 0.1)
        assertNull(PacketInspect.distanceKm(obs(lat = null), node(0xabcd, 1, 45.1, -75.0)))
        assertNull(PacketInspect.distanceKm(obs(), node(0xabcd, 1)))
    }
}
