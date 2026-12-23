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
        // nothing stored: start from the app's drawing quality; a stored choice wins over it
        assertEquals(ArQuality.LOW, ArSettings.load(null, ArQuality.LOW).quality)
        assertEquals(ArQuality.LOW, ArSettings.load(s.text(), ArQuality.HIGH).quality)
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
        // terrain under you wins over GPS height (ellipsoid, not sea level); GPS only where no tile covers you
        assertEquals(691.5 to Basis.PREDICTED, NetworkHorizon.eye(660.0, 690.0))
        assertEquals(691.5 to Basis.PREDICTED, NetworkHorizon.eye(null, 690.0))
        assertEquals(700.0 to Basis.MEASURED, NetworkHorizon.eye(700.0, null))
        assertEquals(null to Basis.UNKNOWN, NetworkHorizon.eye(null, null))
    }

    /** Two ridges north: 300 m at 3 km, then a taller 600 m one at 8 km that still sits lower in the view, so it is hidden. */
    private val twoRidges: (Double, Double) -> Double? = { la, lo ->
        val n = LookAngle.of(lat0, lon0, null, la, lon0, null).distanceM * (if (la >= lat0) 1 else -1)
        val e = abs(LookAngle.of(lat0, lon0, null, lat0, lo, null).distanceM)
        when { e > 4_000 -> 100.0; n in 2_900.0..3_100.0 -> 300.0; n in 7_800.0..8_200.0 -> 600.0; else -> 100.0 }
    }

    @Test fun ridgelinesShowTheHiddenRidgeBehindTheNearOne() {
        val scan = TerrainScan.scan(twoRidges, lat0, lon0, 101.5, 1.0, 15_000.0)
        val lines = RidgeLines.of(scan)
        val near = lines.filter { it.band == RidgeLines.bandOf(3_000.0) && it.points.any { p -> abs(RidgeFinder.turn(p.azimuthDeg, 0.0)) < 5 } }
        val far = lines.filter { it.band == RidgeLines.bandOf(8_000.0) && it.points.any { p -> abs(RidgeFinder.turn(p.azimuthDeg, 0.0)) < 5 } }
        assertTrue(near.isNotEmpty() && near.all { !it.hidden }, "$near")
        assertTrue(far.isNotEmpty() && far.all { it.hidden }, "$far")
        assertEquals("4 to 10 km", RidgeLines.bandLabel(RidgeLines.bandOf(8_000.0)))
    }

    private fun at(la: Double, lo: Double, snr: Double, ms: Long, acc: Double? = 5.0, source: Source = Source.LOCAL_RF) =
        obs("mt:!a4c62e61", snr, ms, source).copy(lat = la, lon = lo, accuracyM = acc)

    @Test fun breadcrumbsGroupNearbyReceptionsAndDropBadFixes() {
        val o = listOf(at(38.90003, -120.8, 4.0, 1), at(38.90004, -120.80001, 6.0, 5), at(38.905, -120.8, -9.0, 3),
            at(38.9001, -120.8, 1.0, 9, acc = 200.0), at(38.9001, -120.8, 30.0, 9, source = Source.SIMULATED), at(38.99, -120.8, 1.0, 1))
        val c = Breadcrumbs.cells(o, lat0, lon0, 1_000.0, 10)
        assertEquals(2, c.size, "$c")                                  // the 10 km one is out of range
        assertEquals(2, c[0].count); assertEquals(5.0, c[0].medianSnr); assertEquals(5L, c[0].newestMs)
        assertEquals(3, Breadcrumbs.step(c[1].medianSnr))
        assertEquals(1, Breadcrumbs.cells(o, lat0, lon0, 1_000.0, 1).size)
    }

    @Test fun aimTrackFilesPacketsUnderTheHeadingAtTheTime() {
        val hs = listOf(AimTrack.Heading(1_000, 2.0), AimTrack.Heading(2_000, 44.0), AimTrack.Heading(3_000, 91.0))
        val rd = listOf(meshsurvey.core.toolkit.AntennaAim.Reading(1_100, 3.0, -90), meshsurvey.core.toolkit.AntennaAim.Reading(1_900, 7.0, -88),
            meshsurvey.core.toolkit.AntennaAim.Reading(2_100, 9.0, -86), meshsurvey.core.toolkit.AntennaAim.Reading(9_000, 20.0, -60))
        val d = AimTrack.directions(rd, hs).associateBy { it.label }
        assertEquals(1, d["000°"]!!.count); assertEquals(2, d["045°"]!!.count); assertEquals(8.0, d["045°"]!!.medianSnr)
        assertNull(d["090°"])                                         // the 9 s packet is too far from any heading sample
        val bins = meshsurvey.core.toolkit.BearingSweep.bins(d.values.toList())
        assertEquals(bins, AimTrack.decode(AimTrack.encode(bins)))
        assertNull(AimTrack.decode("")); assertNull(AimTrack.decode("junk"))
    }

    @Test fun placementFindsTheRidgeAndChecksWhatItSees() {
        // looking north and 3° up from 101.5 m: the ray meets the 500 m ridge at about 5 km
        val spot = RepeaterPlacement.hit(ridge, lat0, lon0, 101.5, 0.0, 3.0, 15_000.0)
        assertNotNull(spot); assertTrue(spot.distanceM in 4_750.0..5_250.0, "$spot"); assertEquals(500.0, spot.groundM); assertEquals(Basis.PREDICTED, spot.basis)
        assertNull(RepeaterPlacement.hit(ridge, lat0, lon0, 101.5, 180.0, 1.0, 15_000.0))   // flat to the south: the ray goes over
        val beyond = TerrainScan.destination(lat0, lon0, 0.0, 9_000.0)
        val south = TerrainScan.destination(lat0, lon0, 180.0, 4_000.0)
        val r = RepeaterPlacement.report(ridge, lat0, lon0, 1.5, spot, 6.0, listOf(Triple("Beyond", beyond.first, beyond.second), Triple("South", south.first, south.second)), 2026)
        assertEquals(meshsurvey.core.plan.Clearance.Status.CLEAR, r.fromHere)
        assertEquals(2, r.checked)
        assertEquals(listOf("South"), r.seen)                        // the spot is the ridge's near edge: its own 400 m flat top hides Beyond
        val w = r.winter!!; val s = r.summer!!
        assertTrue(w.aboveHorizonMin in 500..640 && s.aboveHorizonMin in 840..940, "$w $s")   // ~9.5 h and ~14.8 h of daylight at 39° N
        assertTrue(w.clearMin <= w.aboveHorizonMin)
        assertEquals(20_443L, RepeaterPlacement.epochDay(2025, 12, 21))
        val none = RepeaterPlacement.report(null, lat0, lon0, 1.5, RepeaterPlacement.along(lat0, lon0, 0.0, 500.0), 6.0, emptyList(), 2026)
        assertNull(none.fromHere); assertNull(none.winter)
    }
}
