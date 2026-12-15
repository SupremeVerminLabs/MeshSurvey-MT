package meshsurvey.core.map

import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PredictionCheckTest {
    // One big band [-110, -100) with a [-100, top) core, around (45, -75)
    private fun sq(lat: Double, lon: Double, h: Double) = "[[${lon - h},${lat - h}],[${lon + h},${lat - h}],[${lon + h},${lat + h}],[${lon - h},${lat + h}],[${lon - h},${lat - h}]]"
    private val pred = PredictionMap.parse("""{"type":"FeatureCollection","features":[
        {"type":"Feature","properties":{"dbm":-110},"geometry":{"type":"Polygon","coordinates":[${sq(45.0, -75.0, 0.2)}]}},
        {"type":"Feature","properties":{"dbm":-100},"geometry":{"type":"Polygon","coordinates":[${sq(45.0, -75.0, 0.01)}]}}]}""", "t").first!!
    private val grid = Grid(100.0)

    private fun o(i: Int, rssi: Int?, day: Long, snr: Double = 3.0, hops: Int? = 0, lat: Double? = 45.05 + i * 0.002) = Observation(
        sessionId = "s$day", receiverNode = 1, rxMs = day * 86_400_000 + i, nodeRxTime = null, lat = lat, lon = -75.05, accuracyM = 5.0,
        fixAgeMs = 0, rssi = rssi, snr = snr, packetId = i.toLong(), fromNode = 0xabcd, toNode = 0xffffffffL, channel = 0, portnum = 3,
        type = PacketType.POSITION, status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = hops, relayByte = 0xcd,
        payloadLen = 10, preset = "LONG_FAST", region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF, heardId = "mt:!0000abcd")
    private val visit: (Observation) -> String = { "day ${it.rxMs / 86_400_000}" }

    @Test fun intervalResidualsAndExclusions() {
        // band [-110, -100): -105 is inside (0), -116 is 6 below, -95 is 5 above
        val obs = listOf(o(0, -105, 1), o(1, -116, 1), o(2, -95, 1),
            o(3, -90, 1, hops = 2), o(4, null, 1), o(5, -100, 1, snr = -9.0), o(6, -100, 1, lat = null), o(7, -100, 1, lat = 46.0))
        val r = PredictionCheck.run(pred, grid, obs, visit)
        assertEquals(listOf(0.0, -6.0, 5.0), r.cells.map { it.residual() })
        assertEquals(PredictionCheck.Excluded(noPosition = 1, noRssi = 1, relayed = 1, nearNoise = 1, outside = 1), r.excluded)
        assertEquals(1, r.bins.first { it.label == "inside the band" }.count)
        assertEquals(1, r.bins.first { it.label == "0–6 weaker" }.count) // -6 is the tolerance edge, counted with 0–6
        assertEquals(1, r.bins.first { it.label == "0–6 stronger" }.count)
        assertEquals(listOf("24+ weaker", "18–24 weaker", "12–18 weaker", "6–12 weaker", "0–6 weaker"), r.bins.take(5).map { it.label })
        assertNull(r.holdout)
        assertTrue(r.holdoutWhyNot!!.contains("second visit"))
        assertEquals(3, r.bins.sumOf { it.count })
    }

    @Test fun consistentOffsetHoldsUpOnAWithheldDay() {
        // Every visit measures about 14 dB below the band's bottom edge: a consistent loss
        val obs = (0 until 12).map { o(it, -124, 1) } + (0 until 6).map { o(it, -123, 2) }
        val h = assertNotNull(PredictionCheck.run(pred, grid, obs, visit).holdout)
        assertEquals("day 2", h.visit)
        assertEquals(-14.0, h.offsetDb)
        assertEquals(0.0, h.fitBefore)
        assertEquals(1.0, h.fitAfter)
        assertTrue(PredictionCheck.run(pred, grid, obs, visit).lines().any { it.contains("holds up") && it.contains("not a calibration") })
    }

    @Test fun inconsistentOffsetIsCalledOut() {
        val obs = (0 until 12).map { o(it, -124, 1) } + (0 until 6).map { o(it, -105, 2) }
        val r = PredictionCheck.run(pred, grid, obs, visit)
        val h = assertNotNull(r.holdout)
        assertTrue(h.fitAfter < h.fitBefore)
        assertTrue(r.lines().any { it.contains("not consistent") })
    }
}
