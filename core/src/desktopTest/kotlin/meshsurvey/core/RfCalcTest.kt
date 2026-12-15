package meshsurvey.core

import meshsurvey.core.plan.RfCalc
import meshsurvey.core.radio.LoraParams
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RfCalcTest {
    private fun near(e: Double, a: Double, tol: Double = 0.05) = assertTrue(abs(e - a) <= tol, "expected $e, got $a")

    @Test fun freeSpaceLossAndItsInverse() {
        near(91.67, RfCalc.fspl(1.0, 915.0), 0.02)        // textbook: 91.7 dB at 1 km, 915 MHz
        near(111.67, RfCalc.fspl(10.0, 915.0), 0.02)
        near(10.0, RfCalc.fsplDistanceKm(RfCalc.fspl(10.0, 915.0), 915.0), 1e-9)
    }

    @Test fun loraSensitivityMatchesDatasheetShape() {
        near(-124.5, RfCalc.sensitivityDbm(125.0, 7), 0.1)  // SX1262 datasheet: -124 dBm at SF7/125 kHz
        near(-137.0, RfCalc.sensitivityDbm(125.0, 12), 0.1)  // datasheet: -137 dBm
        assertTrue(RfCalc.sensitivityDbm(250.0, 11) > RfCalc.sensitivityDbm(125.0, 11))
    }

    @Test fun budgetAddsUpAndRangeHitsZeroMargin() {
        val p = LoraParams(250.0, 11, 5)
        val b = RfCalc.budget(22.0, 3.0, 1.0, 3.0, 1.0, 5.0, 915.0, p)
        near(24.0, b.eirpDbm, 1e-9)
        near(b.eirpDbm - b.pathLossDb + 3 - 1, b.rxDbm, 1e-9)
        near(b.rxDbm - b.sensitivityDbm, b.marginDb, 1e-9)
        val edge = RfCalc.budget(22.0, 3.0, 1.0, 3.0, 1.0, b.freeSpaceRangeKm, 915.0, p)
        near(0.0, edge.marginDb, 1e-6)
    }

    @Test fun fresnelHorizonCoaxPowerAndVswr() {
        near(12.25, RfCalc.fresnelM(1.0, 1.0, 1000.0), 0.01)     // 2 km link, midpoint, 1 GHz: 17.32 * sqrt(0.5)
        near(4.12 * (sqrt(10.0) + sqrt(2.0)), RfCalc.horizonKm(10.0, 2.0), 1e-9)
        near(12.8, RfCalc.Coax.LMR400.lossDb(100.0, 900.0), 1e-9)
        assertTrue(RfCalc.Coax.LMR400.lossDb(10.0, 433.0) < RfCalc.Coax.LMR400.lossDb(10.0, 915.0))
        near(30.0, RfCalc.dbm(1000.0), 1e-9); near(100.0, RfCalc.mw(20.0), 1e-9)
        val v = RfCalc.vswr(1.5)
        near(13.98, v.returnLossDb, 0.01); near(4.0, v.reflectedPct, 0.01); near(0.177, v.mismatchLossDb, 0.001)
        assertEquals(Double.POSITIVE_INFINITY, RfCalc.vswr(1.0).returnLossDb)
    }

    @Test fun dutyCycleBudget() {
        val p = LoraParams(250.0, 11, 5)
        val a = RfCalc.airBudget(40, p, 10)
        assertTrue(a.airtimeMs > 100 && a.airtimeMs < 1000, "LongFast 40-byte packet is a few hundred ms: ${a.airtimeMs}")
        assertEquals(kotlin.math.floor(360_000 / a.airtimeMs).toInt(), a.perHour)
        assertNull(RfCalc.airBudget(40, p, 100).perHour)
        near(a.airtimeMs * 60 / 36_000, a.channelPctAt(60), 1e-9)
    }

    private fun sqrt(v: Double) = kotlin.math.sqrt(v)
}
