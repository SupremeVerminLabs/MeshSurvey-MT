package meshsurvey.core.sky

import meshsurvey.core.model.KnownNode
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArViewsTest {
    private val lat0 = 38.9; private val lon0 = -120.8

    /** Flat ground at 100 m with a 500 m ridge 4.8 to 5.2 km north of the start (only in the northern quarter). */
    private val ridge: (Double, Double) -> Double? = { la, lo ->
        val n = LookAngle.of(lat0, lon0, null, la, lon0, null).distanceM * (if (la >= lat0) 1 else -1)
        val e = abs(LookAngle.of(lat0, lon0, null, lat0, lo, null).distanceM)
        if (n in 4_800.0..5_200.0 && e < 3_000) 500.0 else 100.0
    }

    @Test fun settingsRoundTripAndDefaults() {
        assertEquals(ArSettings(), ArSettings.load(null))
        assertEquals(ArSettings(), ArSettings.load("garbage"))
        val s = ArSettings(setOf(ArLayer.TERRAIN, ArLayer.CRUMBS), ArQuality.LOW)
        assertEquals(s, ArSettings.load(s.text()))
        assertFalse(ArSettings.load(s.text()).has(ArLayer.HORIZON))
        assertTrue(ArSettings().toggle(ArLayer.PLACE).has(ArLayer.PLACE))
    }

    @Test fun destinationMatchesLookAngle() {
        val (la, lo) = TerrainScan.destination(lat0, lon0, 74.0, 8_000.0)
        val back = LookAngle.of(lat0, lon0, null, la, lo, null)
        assertTrue(abs(back.distanceM - 8_000) < 1, "${back.distanceM}")
        assertTrue(abs(back.bearingDeg - 74) < 0.01, "${back.bearingDeg}")
    }

    @Test fun ridgeHidesWhatIsBehindItAndNotWhatIsBeside() {
        val scan = TerrainScan.scan(ridge, lat0, lon0, 101.5, 1.0, 15_000.0)
        val north = scan.skyline(0.0)!!; val south = scan.skyline(180.0)!!
        assertTrue(north > 3.0, "north skyline $north")            // the ridge: atan(398/5000) ≈ 4.6°
        assertTrue(south < 0.0, "south skyline $south")             // flat ground falls away with the curve
        val behind = LookAngle.of(lat0, lon0, 101.5, TerrainScan.destination(lat0, lon0, 0.0, 10_000.0).first, lon0, 100.0)
        assertEquals(true, scan.hidden(0.0, behind.distanceM, behind.elevationDeg!!))
        val southTarget = LookAngle.of(lat0, lon0, 101.5, TerrainScan.destination(lat0, lon0, 180.0, 10_000.0).first, lon0, 110.0)
        assertEquals(false, scan.hidden(180.0, southTarget.distanceM, southTarget.elevationDeg!!))
        assertNull(scan.hidden(0.0, 40_000.0, 1.0))                // beyond the scanned range: can't tell
        val crest = scan.crests[scan.rayOf(0.0)].maxByOrNull { it.elevationDeg }
        assertNotNull(crest); assertTrue(crest.visible && crest.distanceM in 4_700.0..5_300.0, "$crest")
        assertTrue(scan.toSkyline(0).elevationAt(1.0)!! > 3.0)
    }

    @Test fun noTerrainMeansUnknownNotClear() {
        val scan = TerrainScan.scan({ _, _ -> null }, lat0, lon0, 100.0, 2.0, 5_000.0)
        assertNull(scan.skyline(0.0)); assertNull(scan.hidden(0.0, 2_000.0, -1.0))
    }

    private fun obs(heardId: String, snr: Double, ms: Long, source: Source = Source.LOCAL_RF) = Observation(
        sessionId = "s", receiverNode = 1, rxMs = ms, nodeRxTime = null, lat = null, lon = null, accuracyM = null, fixAgeMs = null,
        rssi = -100, snr = snr, packetId = ms, fromNode = 2, toNode = -1, channel = 0, portnum = 1, type = PacketType.entries.first(),
        status = RxStatus.DECODED, hopStart = 3, hopLimit = 3, hopsAway = 0, relayByte = null, payloadLen = 10, preset = null, region = null,
        frequencyMhz = null, summary = null, source = source, heardId = heardId)

    private fun node(proto: String, id: String, name: String) = KnownNode(proto, id, name, "repeater", 38.95, -120.8, 0, "nodedb")

    @Test fun signalHistoryNamesSharedPrefixes() {
        val hill = node("meshtastic", "!a4c62e61", "Hill"); val barn = node("meshcore", "a3ff00", "Barn"); val shed = node("meshcore", "a3cc11", "Shed")
        val o = listOf(obs("mt:!a4c62e61", 4.0, 1_000), obs("mt:!a4c62e61", 6.0, 3_000), obs("mt:!a4c62e61", 99.0, 9_000, Source.SIMULATED),
            obs("mc:a3", -2.0, 5_000))
        val s = NodeSignal.summarize(o, listOf(hill, barn, shed))
        val h = s[NodeSignal.key(hill)]!!
        assertEquals(2, h.count); assertEquals(5.0, h.medianSnr); assertEquals(3_000, h.lastHeardMs); assertTrue(h.sure)
        val b = s[NodeSignal.key(barn)]!!
        assertFalse(b.sure)                                          // Shed starts with a3 too
        assertTrue("shares" in NodeSignal.line(b, 65_000), NodeSignal.line(b, 65_000))
        assertTrue("1 packet," in NodeSignal.line(b, 65_000))
    }

    @Test fun horizonMarksFillHeightsFromTerrainAndSayWhereFrom() {
        val scan = TerrainScan.scan(ridge, lat0, lon0, 101.5, 1.0, 15_000.0)
        val behindN = TerrainScan.destination(lat0, lon0, 0.0, 10_000.0)
        val southS = TerrainScan.destination(lat0, lon0, 180.0, 3_000.0)
        val targets = listOf(RidgeFinder.Target("n", "Behind", behindN.first, behindN.second),
            RidgeFinder.Target("s", "Site", southS.first, southS.second, 130.0, kind = "saved site"))
        val m = NetworkHorizon.marks(lat0, lon0, 101.5, targets, ridge, emptyMap(), scan, 0) { Basis.PREDICTED }
        val n = m.first { it.placed.target.id == "n" }; val s = m.first { it.placed.target.id == "s" }
        assertEquals(Basis.PREDICTED, n.heightBasis); assertEquals(true, n.hidden)
        assertEquals(false, s.hidden)
        val none = NetworkHorizon.marks(lat0, lon0, null, targets.take(1), null, emptyMap(), null, 0) { Basis.REPORTED }
        assertEquals(Basis.UNKNOWN, none.single().heightBasis); assertNull(none.single().hidden)
        assertEquals(Basis.MEASURED, NetworkHorizon.eye(700.0, 690.0).second)
        assertEquals(691.5 to Basis.PREDICTED, NetworkHorizon.eye(null, 690.0))
    }
}
