package meshsurvey.core.plan

import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Clearance Lab against Astra 08's fixture: 8 km, 915 MHz, a 13.36 m gap at the midpoint, 60 % target, near end raised 8 m. */
class ClearanceLabTest {
    private fun r1(v: Double) = round(v * 10) / 10
    private val k = 10.0
    private val bulgeMid = Clearance.earthBulge(4000.0, 4000.0, k)
    // Antennas 20 m up on flat 100 m ground at both ends; the ridge at the midpoint sits 13.36 m below the straight line.
    private val ridge = 100.0 + 20.0 - 13.36 - bulgeMid
    private val profile = listOf(100.0, ridge, 100.0)

    @Test fun midpointMarginMatchesTheFixture() {
        val e = assertNotNull(ClearanceLab.envelope(profile, 8000.0, 915.0, ClearanceLab.Setup(20.0, 20.0), k))
        assertEquals(25.6, r1(e.radiusM[1]))
        assertEquals(13.36, round(e.clearAt(1)!! * 100) / 100)
        assertEquals(-2.0, r1(e.minMarginM))
        assertEquals(4000.0, e.minMarginAtM)
        assertEquals(ClearanceLab.Verdict.ZONE_ENTERED, ClearanceLab.verdict(e))
        assertEquals("−2.0 m", ClearanceLab.signed(e.minMarginM))
    }

    @Test fun raisingOnlyTheNearEndBy8mAdds4mAtHalfway() {
        val base = ClearanceLab.envelope(profile, 8000.0, 915.0, ClearanceLab.Setup(20.0, 20.0), k)!!
        val up = ClearanceLab.envelope(profile, 8000.0, 915.0, ClearanceLab.Setup(28.0, 20.0), k)!!
        assertEquals(2.0, r1(up.minMarginM))
        assertEquals("+2.0 m", ClearanceLab.signed(up.minMarginM))
        assertEquals(ClearanceLab.Verdict.CLEAR, ClearanceLab.verdict(up))
        assertTrue(ClearanceLab.compare(base, up)!!.startsWith("The tightest point gains 4.0 m"))
    }

    @Test fun aMissingTileSuppressesTheWholePathVerdict() {
        val e = ClearanceLab.envelope(listOf(100.0, null, 100.0), 8000.0, 915.0, ClearanceLab.Setup(20.0, 20.0), k)
        assertNull(e)
        assertEquals(ClearanceLab.Verdict.UNKNOWN, ClearanceLab.verdict(e))
        assertTrue("no whole-path answer" in ClearanceLab.summary(e, "A", 1, 3))
    }

    @Test fun vegetationIsASeparateAssumption() {
        val bare = ClearanceLab.envelope(profile, 8000.0, 915.0, ClearanceLab.Setup(28.0, 20.0), k)!!
        val trees = ClearanceLab.envelope(profile, 8000.0, 915.0, ClearanceLab.Setup(28.0, 20.0, vegetationM = 5.0), k)!!
        assertEquals(r1(bare.minMarginM - 5.0), r1(trees.minMarginM))
        assertEquals(bare.groundM[1], trees.groundM[1])     // the terrain itself is unchanged
        assertEquals(trees.groundM[1] + 5.0, trees.clutterM[1])
    }

    @Test fun theTightestPointSurvivesThinning() {
        val long = List(2001) { if (it == 1234) 150.0 else 100.0 }
        val e = ClearanceLab.envelope(long, 30_000.0, 915.0, ClearanceLab.Setup(30.0, 30.0), Clearance.STANDARD_K, maxPoints = 50)!!
        assertTrue(e.distM.size <= 52)
        assertEquals(30_000.0 * 1234 / 2000, e.minMarginAtM)
        assertEquals(e.minMarginAtM, e.distM[e.worst])
    }

    @Test fun neededNearEndHeight() {
        val h = ClearanceLab.neededNear(profile, 8000.0, 915.0, ClearanceLab.Setup(20.0, 20.0), k = k)!!
        assertEquals(24.0, r1(h))   // 2 m short at halfway, so 4 m more at the near end
        assertNull(ClearanceLab.neededNear(listOf(100.0, 2000.0, 100.0), 8000.0, 915.0, ClearanceLab.Setup(20.0, 20.0), k = k))
    }

    @Test fun treesStandOnLandOnlyNotOverWater() {
        // Review case: 6 km across open water (0 m), shore at 5 m, radio 2 m, repeater 6 m, 915 MHz, 10 m clutter.
        val water = listOf(5.0) + List(199) { 0.0 } + listOf(5.0)
        val setup = ClearanceLab.Setup(2.0, 6.0, vegetationM = 10.0)
        val e = assertNotNull(ClearanceLab.envelope(water, 6000.0, 915.0, setup, Clearance.STANDARD_K))
        val bare = Clearance.analyze(water, 6000.0, 915.0, 2.0, 6.0)
        assertEquals(7.0, r1(e.minClearM))                                  // not blocked (−3 m) by trees on the water
        assertEquals(r1(bare.minClearanceM), r1(e.minClearM))               // the envelope agrees with the clearance verdict
        assertEquals(-5.0, r1(e.minMarginM))
        assertEquals(ClearanceLab.Verdict.ZONE_ENTERED, ClearanceLab.verdict(e))
        assertEquals(12.4, r1(ClearanceLab.neededNear(water, 6000.0, 915.0, setup)!!))   // was 183 m with trees over the water
        // On land the trees still count.
        val land = listOf(5.0) + List(199) { 1.0 } + listOf(5.0)
        assertTrue(ClearanceLab.envelope(land, 6000.0, 915.0, setup)!!.minClearM < 0)
    }
}
