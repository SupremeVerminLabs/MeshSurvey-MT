package meshsurvey.core.toolkit

import meshsurvey.core.map.NodeIdentity
import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import kotlin.test.Test
import kotlin.test.assertEquals

class SiteInspectorTest {
    private fun node(hex: String) = KnownNode("meshcore", hex + "0".repeat(64 - hex.length), "N$hex", "repeater", 37.0, -122.0, 1_000, "contacts")
    private val a = node("aa11"); private val c = node("aa99")
    private fun o(heard: String, t: Long, s: String, hops: Int = 0, snr: Double = 2.0) = Observation(
        sessionId = s, receiverNode = 7, rxMs = t, nodeRxTime = null, lat = 37.0, lon = -122.0, accuracyM = 5.0, fixAgeMs = null,
        rssi = -100, snr = snr, packetId = t, fromNode = 1, toNode = 0xffffffffL, channel = 0, portnum = 3, type = PacketType.POSITION,
        status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = hops, relayByte = 0, payloadLen = 10, preset = "LF",
        region = "US", frequencyMhz = null, summary = null, source = Source.LOCAL_RF, heardId = heard)

    @Test fun countsOnlyReceptionsThatFitThisNodeAlone() {
        val obs = listOf(o("mc:aa11", 10, "s1", snr = 1.0), o("mc:aa11", 20, "s2", snr = 3.0), o("mc:aa11", 30, "s2", hops = 2),
            o("mc:aa", 40, "s3"), o("mc:bb", 50, "s3"))
        val s = SiteInspector.summarize(a, obs, listOf(a, c), nowMs = 61_000)
        assertEquals(NodeIdentity.State.CANDIDATE, s.identity)   // a 2-byte prefix seen, one known node fits
        assertEquals(2, s.direct); assertEquals(1, s.relayed); assertEquals(1, s.shared); assertEquals(2, s.visits)
        assertEquals(10L, s.firstMs); assertEquals(30L, s.lastMs); assertEquals(2.0, s.medianSnr)
        assertEquals(listOf(7L), s.receivers); assertEquals(60_000L, s.positionAgeMs)
    }
}
