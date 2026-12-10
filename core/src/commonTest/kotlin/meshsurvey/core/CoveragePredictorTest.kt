package meshsurvey.core

import kotlinx.coroutines.runBlocking
import meshsurvey.core.map.PredictionMap
import meshsurvey.core.predict.CoverageBands
import meshsurvey.core.predict.CoverageGrid
import meshsurvey.core.predict.CoveragePredictor
import meshsurvey.core.predict.Itm
import meshsurvey.core.predict.PredictParams
import meshsurvey.core.predict.TerrainSet
import meshsurvey.core.predict.TerrainTile
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** On-device coverage prediction: radial sweep on synthetic terrain, and grid → GeoJSON bands read back by the map's importer. */
class CoveragePredictorTest {
    private fun flat(latS: Int, lonW: Int, h: Short = 0) = TerrainTile(latS, lonW, 1201, ShortArray(1201 * 1201) { h })

    @Test fun flatTerrainMatchesADirectItmCall() = runBlocking {
        val p = PredictParams(lat = 37.5, lon = -121.5, radiusM = 5_000.0, txHeightM = 10.0, rxHeightM = 1.5)
        val pred = CoveragePredictor(p, TerrainSet(listOf(flat(37, -122, 100))))
        val g = pred.run(workers = 2)
        // a point 3 km due north: same loss as ITM on a flat 100 m profile of that length (sample spacing = the sweep's step)
        val n = (3_000.0 / pred.stepM).toInt()
        val d = n * pred.stepM
        val pfl = DoubleArray(n + 3).also { it[0] = n.toDouble(); it[1] = pred.stepM; for (i in 0..n) it[i + 2] = 100.0 }
        val r = Itm.p2pTls(10.0, 1.5, pfl, 5, 301.0, 915.0, Itm.POL_VERTICAL, 15.0, 0.005, 12, 90.0, 50.0, 50.0)
        val expected = p.dbm(r.lossDb)
        val got = g.at(37.5 + d / 6_371_000.0 * 180 / PI, -121.5).toDouble()
        assertEquals(expected, got, 0.6, "cell value vs direct ITM (the cell keeps its strongest sample)")
        assertTrue(pred.stats.missing == 0L && pred.stats.itmErrors == 0L)
        // further away is weaker
        assertTrue(g.at(37.5 + 0.01, -121.5) > g.at(37.5 + 0.04, -121.5))
        // outside the radius: nothing computed
        assertTrue(g.at(37.5 + 0.06, -121.5 + 0.06).isNaN())
    }

    @Test fun aRidgeShadowsWhatIsBehindIt() = runBlocking {
        // 300 m wall running north-south 2 km east of the transmitter
        val t = flat(37, -122, 0)
        val wallLon = -121.5 + 2_000.0 / (111_320.0 * cos(37.5 * PI / 180))
        val col = ((wallLon + 122) * 1200).toInt()
        for (r in 0 until 1201) for (c in col..col + 2) t.data[r * 1201 + c] = 300
        val g = CoveragePredictor(PredictParams(lat = 37.5, lon = -121.5, radiusM = 6_000.0), TerrainSet(listOf(t))).run(1)
        val dLon4km = 4_000.0 / (111_320.0 * cos(37.5 * PI / 180))
        val west = g.at(37.5, -121.5 - dLon4km); val east = g.at(37.5, -121.5 + dLon4km)
        assertTrue(west - east > 15, "behind the ridge ($east dBm) should be far weaker than open ground ($west dBm)")
    }

    @Test fun theResultDoesNotDependOnTheNumberOfWorkers() = runBlocking {
        // the same ridge map with one worker and with three: every cell must agree exactly (the merge keeps the strongest
        // sample per cell, whichever worker computed it)
        val t = flat(37, -122, 0)
        for (r in 0 until 1201) for (c in 700..703) t.data[r * 1201 + c] = 250
        val p = PredictParams(lat = 37.5, lon = -121.5, radiusM = 5_000.0)
        val one = CoveragePredictor(p, TerrainSet(listOf(t))).run(1)
        val three = CoveragePredictor(p, TerrainSet(listOf(t))).run(3)
        assertEquals(one.nx, three.nx); assertEquals(one.ny, three.ny)
        for (i in one.dbm.indices) assertTrue(one.dbm[i] == three.dbm[i] || (one.dbm[i].isNaN() && three.dbm[i].isNaN()), "cell $i")
    }

    @Test fun mergingWorkersKeepsTheSampleNearestEachCellCentreInAnyOrder() {
        val pred = CoveragePredictor(PredictParams(lat = 37.5, lon = -121.5, radiusM = 2_000.0), TerrainSet(listOf(flat(37, -122))))
        val near = pred.newBuffer().also { it.dbm[5] = -80f; it.dist[5] = 0.1f }
        val far = pred.newBuffer().also { it.dbm[5] = -95f; it.dist[5] = 0.4f; it.dbm[6] = -99f; it.dist[6] = 0.3f }
        for (order in listOf(listOf(near, far), listOf(far, near))) {
            val g = pred.merge(order)
            assertEquals(-80f, g.dbm[5]); assertEquals(-99f, g.dbm[6]); assertTrue(g.dbm[7].isNaN())
        }
    }

    @Test fun clutterLowersTheSignalOverLandOnly() = runBlocking {
        val land = TerrainSet(listOf(flat(37, -122, 50)))
        val water = TerrainSet(listOf(flat(37, -122, 0)))
        val base = PredictParams(lat = 37.5, lon = -121.5, radiusM = 4_000.0)
        val a = CoveragePredictor(base, land).run(1).at(37.53, -121.5)
        val b = CoveragePredictor(base.copy(clutterM = 10.0), land).run(1).at(37.53, -121.5)
        val c = CoveragePredictor(base, water).run(1).at(37.53, -121.5)
        val d = CoveragePredictor(base.copy(clutterM = 10.0), water).run(1).at(37.53, -121.5)
        assertTrue(a - b > 3, "10 m of trees on land: $a → $b")
        assertEquals(c, d, "no clutter over water (sea level)")
    }

    @Test fun missingTerrainIsCountedAndTheTransmitterNeedsATile() = runBlocking {
        // transmitter 1 km from the tile's north edge, radius 3 km: part of the sweep falls on the missing tile to the north
        val pred = CoveragePredictor(PredictParams(lat = 37.99, lon = -121.5, radiusM = 3_000.0), TerrainSet(listOf(flat(37, -122, 20))))
        pred.run(1)
        assertTrue(pred.stats.missing > 0 && pred.stats.missingShare < 0.5)
        assertFailsWith<IllegalArgumentException> { CoveragePredictor(PredictParams(lat = 36.5, lon = -121.5), TerrainSet(listOf(flat(37, -122)))) }
        assertTrue(PredictParams(lat = 37.0, lon = 0.0, txHeightM = 0.1).problems().isNotEmpty())
        // link budget: power + both antenna gains − cable loss − path loss
        assertEquals(22.0 + 5.0 + 3.0 - 1.5 - 120.0, PredictParams(lat = 37.0, lon = 0.0, txPowerDbm = 22.0, txGainDbi = 5.0, rxGainDbi = 3.0, cableLossDb = 1.5).dbm(120.0), 1e-9)
        assertTrue(PredictParams(lat = 37.0, lon = 0.0, radiusM = 500_000.0).problems().isNotEmpty())
        assertTrue(PredictParams(lat = 37.0, lon = 0.0).problems().isEmpty())
    }

    @Test fun nonNumbersAndAbsurdValuesAreRefusedNotRun() {
        val ok = PredictParams(lat = 37.0, lon = -122.0)
        assertTrue(ok.problems().isEmpty())
        // NaN and infinity fail every comparison, so each field must be refused explicitly
        for (bad in listOf(ok.copy(txHeightM = Double.NaN), ok.copy(rxHeightM = Double.NaN), ok.copy(freqMhz = Double.NaN),
            ok.copy(radiusM = Double.NaN), ok.copy(clutterM = Double.NaN), ok.copy(stepDb = Double.NaN), ok.copy(lon = Double.NaN),
            ok.copy(lat = Double.NaN), ok.copy(floorDbm = Double.NEGATIVE_INFINITY), ok.copy(floorDbm = Double.NaN),
            ok.copy(txPowerDbm = Double.NaN), ok.copy(txPowerDbm = 1e6), ok.copy(txGainDbi = 100.0), ok.copy(rxGainDbi = Double.NaN),
            ok.copy(cableLossDb = -5.0), ok.copy(floorDbm = -1e9), ok.copy(lon = 400.0), ok.copy(clutterM = Double.POSITIVE_INFINITY)))
            assertTrue(bad.problems().isNotEmpty(), "should be refused: $bad")
        assertFailsWith<IllegalArgumentException> { CoveragePredictor(ok.copy(floorDbm = Double.NEGATIVE_INFINITY), TerrainSet(listOf(flat(37, -122)))) }
    }

    @Test fun theGridCapAppliesEastWestToo() {
        // at 59.5° N a degree of longitude is half a degree of latitude, so east-west needs twice the cells
        val g = CoveragePredictor(PredictParams(lat = 59.5, lon = 10.5, radiusM = 70_000.0), TerrainSet(listOf(flat(59, 10)))).grid
        assertTrue(g.nx <= CoveragePredictor.MAX_CELLS + 3 && g.ny <= CoveragePredictor.MAX_CELLS + 3, "${g.nx}×${g.ny}")
    }

    @Test fun bandLevelsAreBoundedWhateverTheInputs() {
        val g = CoverageGrid(38.0, -122.0, 0.001, 0.001, 2, 2, floatArrayOf(-90f, -90f, -90f, -90f))
        assertTrue(CoverageBands.levels(g, -1e9, 1.0).size <= 256)
        assertTrue(CoverageBands.levels(g, Double.NEGATIVE_INFINITY, 5.0).size <= 256)   // used to loop forever
        assertTrue(CoverageBands.levels(g, Double.NaN, 5.0).isEmpty())
    }

    /** A synthetic grid: values by a function of (column, row). */
    private fun grid(nx: Int, ny: Int, f: (Int, Int) -> Float) =
        CoverageGrid(38.0, -122.0, 0.001, 0.001, nx, ny, FloatArray(nx * ny) { i -> f(i % nx, i / nx) })

    @Test fun ringWithAHoleReadsBackAsABandWithAHole() {
        // a 20×20 block at −90 dBm with a 6×6 hole at −140 (below the floor), the rest not computed
        val g = grid(30, 30) { c, r -> if (c in 5..24 && r in 5..24) (if (c in 12..17 && r in 12..17) -140f else -90f) else Float.NaN }
        val shapes = CoverageBands.shapes(g, -100.0)
        assertEquals(1, shapes.size); assertEquals(1, shapes[0].holes.size)
        val p = PredictParams(lat = 37.98, lon = -121.98, floorDbm = -130.0, stepDb = 10.0)
        val (pm, err) = PredictionMap.parse(CoverageBands.geoJson(g, p, "test site"), "x.geojson")
        assertEquals(null, err)
        pm!!
        assertEquals("test site", pm.name)
        assertEquals(listOf(-130.0, -120.0, -110.0, -100.0, -90.0), pm.levels)
        fun at(c: Double, r: Double) = pm.at(38.0 - r * 0.001, -122.0 + c * 0.001)
        assertEquals(PredictionMap.At.InBand(-90.0, null), at(7.5, 7.5))
        assertTrue(at(15.0, 15.0) is PredictionMap.At.Below, "inside the hole: below the floor")
    }

    @Test fun cellsTouchingOnlyAtCornersStayCorrect() {
        // two 3×3 blocks touching at one corner, a third far away; plus a 2-cell speck that is dropped
        fun block(c0: Int, r0: Int) = (c0..c0 + 2).flatMap { c -> (r0..r0 + 2).map { r -> c to r } }
        val blocks = block(2, 2) + block(5, 5) + block(12, 10)
        val inside = (blocks + listOf(17 to 2, 18 to 2)).toSet()
        val g = grid(22, 16) { c, r -> if ((c to r) in inside) -80f else -150f }
        val shapes = CoverageBands.shapes(g, -100.0)
        assertEquals(3, shapes.size, "blocks touching only at a corner become separate rings; the far block is its own; the speck is dropped")
        val (pm, _) = PredictionMap.parse(CoverageBands.geoJson(g, PredictParams(lat = 37.99, lon = -121.99, floorDbm = -100.0, stepDb = 10.0), "c"), "c")
        pm!!
        for ((c, r) in blocks) assertTrue(pm.at(38.0 - (r + 0.5) * 0.001, -122.0 + (c + 0.5) * 0.001) is PredictionMap.At.InBand, "cell $c,$r")
        for ((c, r) in listOf(5 to 2, 2 to 5, 9 to 9, 17 to 2)) assertTrue(pm.at(38.0 - (r + 0.5) * 0.001, -122.0 + (c + 0.5) * 0.001) !is PredictionMap.At.InBand, "cell $c,$r")
    }

    @Test fun checkerboardTerminatesAndBandsNest() {
        val g = grid(42, 42) { c, r -> if ((c / 3 + r / 3) % 2 == 0) -70f - (c % 3) else -120f }
        val shapes = CoverageBands.shapes(g, -100.0)
        assertTrue(shapes.isNotEmpty())
        // every ring closes into a real polygon
        for (s in shapes) assertTrue(abs(CoverageBands.area(s.outer)) >= CoverageBands.MIN_RING_CELLS - 3, "ring area after straightening")
        assertEquals(listOf(-125.0, -120.0, -115.0, -110.0, -105.0, -100.0, -95.0, -90.0, -85.0, -80.0, -75.0, -70.0), CoverageBands.levels(g, -125.0, 5.0))
    }
}
