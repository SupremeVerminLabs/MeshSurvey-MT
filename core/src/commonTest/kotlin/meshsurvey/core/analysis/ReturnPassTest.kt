package meshsurvey.core.analysis

import meshsurvey.core.map.Grid
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReturnPassTest {
    private val grid = Grid(100.0)
    private fun o(lat: Double, snr: Double, acc: Double? = 5.0, preset: String = "LONG_FAST", rx: Long = 1) = Observation(
        sessionId = "s", receiverNode = rx, rxMs = 0, nodeRxTime = null, lat = lat, lon = -120.8, accuracyM = acc, fixAgeMs = null,
        rssi = -90, snr = snr, packetId = 0, fromNode = 2, toNode = 0xffffffffL, channel = 0, portnum = 1, type = PacketType.TEXT,
        status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = 0, relayByte = null, payloadLen = 10, preset = preset,
        region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF, protocol = "meshtastic", heardId = "mt:!00000002")

    private val bend = 38.9005
    private val base = listOf(o(bend, 1.0), o(bend, 2.0), o(bend, 3.0), o(38.9105, 0.0), o(38.9205, 1.0, acc = 400.0), o(38.9305, -2.0))
    private val ret = listOf(o(bend, -5.0), o(bend, -4.0), o(bend, -3.0), o(38.9105, 0.0), o(38.9105, 1.0), o(38.9205, 0.0, acc = 300.0), o(38.9405, -7.0))

    @Test fun bendDropsSixDbAndOtherSquaresAreExcludedWithReasons() {
        val r = ReturnPass.compare(base, ret, grid)
        assertEquals(1, r.cells.size)
        assertEquals(-6.0, r.cells.single().change)                 // +2 → −4: return minus baseline
        val why = r.excluded.map { it.why }.toSet()
        assertEquals(setOf(ReturnPass.Why.TOO_FEW, ReturnPass.Why.COARSE_GPS, ReturnPass.Why.ONE_VISIT), why)
        assertTrue(r.warnings.isEmpty())
    }

    @Test fun swappingTheRunsFlipsTheSign() {
        assertEquals(6.0, ReturnPass.compare(ret, base, grid).cells.single().change)
    }

    @Test fun differentPresetsOrRadiosAreSaid() {
        val r = ReturnPass.compare(base, ret.map { it.copy(preset = "MEDIUM_FAST", receiverNode = 9) }, grid)
        assertEquals(2, r.warnings.size)
    }
}
