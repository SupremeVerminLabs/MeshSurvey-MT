package meshsurvey.core.map

import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MapStyleTest {
    private val grid = Grid(250.0)
    private val now = 1_800_000_000_000L
    private fun obs(ago: Long, id: String?) = Observation(
        sessionId = "s", receiverNode = 1, rxMs = now - ago, nodeRxTime = null, lat = 37.0, lon = -122.0, accuracyM = null, fixAgeMs = null,
        rssi = -100, snr = 1.0, packetId = ago, fromNode = 0xabcd, toNode = 0xffffffffL, channel = 0, portnum = 3, type = PacketType.POSITION,
        status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = 0, relayByte = 0xcd, payloadLen = 10, preset = "LONG_FAST",
        region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF, heardId = id)

    private fun cell(vararg o: Observation) = Coverage.aggregate(grid, o.toList(), emptyList(), emptyList()).values.single()

    @Test fun ageEvidenceAndOverlapFollowTheReceptions() {
        val c = cell(obs(30 * 60_000L, "mc:aa"), obs(3 * 86_400_000L, "mc:bb"), obs(4 * 86_400_000L, "mc:aa"), obs(5 * 86_400_000L, null))
        assertEquals(now - 30 * 60_000L, c.newestMs)
        assertEquals(2, c.heardFrom.size)
        assertEquals(0xFF00BFA5L, MapStyles.color(c, MapStyle.AGE, now))      // newest under an hour ago
        assertEquals(0xFF7986CBL, MapStyles.color(c, MapStyle.EVIDENCE, now)) // 4 receptions
        assertEquals(0xFFCE93D8L, MapStyles.color(c, MapStyle.OVERLAP, now))  // 2 transmitters
        assertNull(MapStyles.color(c, MapStyle.SIGNAL, now))
    }

    @Test fun oldAndUnknownSendersStillGetABand() {
        val c = cell(obs(90 * 86_400_000L, null))
        assertEquals(0xFF9E9E9EL, MapStyles.color(c, MapStyle.AGE, now))
        assertEquals(0xFFF3E5F5L, MapStyles.color(c, MapStyle.OVERLAP, now))
        assertEquals(0xFFC5CAE9L, MapStyles.color(c, MapStyle.EVIDENCE, now))
    }

    @Test fun squaresWithoutReceptionsKeepTheirClassColour() {
        val c = CellStats(1L).apply { trackReady = 3 }
        MapStyle.entries.forEach { assertNull(MapStyles.color(c, it, now)) }
    }
}
