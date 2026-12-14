package meshsurvey.core.plan

import meshsurvey.core.radio.LoraParams
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SolarPlanTest {
    private val longFast = LoraParams(250.0, 11, 5)
    private fun base(listen: Double = 11.0, sends: Int = 4, mah: Double = 3000.0, w: Double = 1.0, worst: Double = 2.5, best: Double = 7.0) =
        SolarPlan.Inputs(listenMa = listen, txExtraMa = 110.0, sendsPerHour = sends, params = longFast, batteryMah = mah, panelW = w,
            worstSunH = worst, bestSunH = best)

    @Test fun dailyUseIsAverageCurrentTimesVoltageTimesDay() {
        val r = SolarPlan.run(base(sends = 0))
        assertEquals(11.0, r.averageMa, 1e-9)
        assertEquals(11.0 * 3.7 * 24 / 1000, r.loadWhPerDay, 1e-9)
        assertEquals(0.0, r.txShare, 1e-12)
    }

    @Test fun repeatingMoreMessagesRaisesUseThroughAirtime() {
        val quiet = SolarPlan.run(base(sends = 4)); val busy = SolarPlan.run(base(sends = 200))
        assertTrue(busy.txShare > quiet.txShare * 40)
        assertTrue(busy.averageMa > quiet.averageMa)
        // LongFast, ~56 B on air is about 0.68 s; 200 an hour is under 4 % of the time sending.
        assertTrue(busy.txShare in 0.03..0.045, "tx share ${busy.txShare}")
    }

    @Test fun lowPowerBoardOnOneWattRunsAllYearAndAHeltecDoesNot() {
        val rak = SolarPlan.run(base(listen = 11.0, w = 1.0))
        assertEquals(SolarPlan.Verdict.RUNS_ALL_YEAR, rak.verdict)
        assertNull(rak.worstMonthDaysToEmpty)
        val heltec = SolarPlan.run(base(listen = 48.0, w = 1.0))
        // About 4.3 Wh a day against at most 4.2 Wh from one watt in midsummer: short even then.
        assertEquals(SolarPlan.Verdict.SHORT_ALL_YEAR, heltec.verdict)
        assertTrue(heltec.panelNeededW > 1.0)
    }

    @Test fun sunCurveBottomsInDecemberOrJuneAndPeaksHalfAYearLater() {
        assertEquals(2.0, SolarPlan.sunHours(11, 2.0, 8.0, false), 1e-9)
        assertEquals(8.0, SolarPlan.sunHours(5, 2.0, 8.0, false), 1e-9)
        assertEquals(2.0, SolarPlan.sunHours(5, 2.0, 8.0, true), 1e-9)
        assertTrue(abs(SolarPlan.sunHours(2, 2.0, 8.0, false) - 5.0) < 1e-9)
    }

    @Test fun neededPanelCoversTheDarkestMonthWithHalfAgainAndBatteryCoversTheNoSunDays() {
        val i = base(listen = 48.0, w = 0.5)
        val r = SolarPlan.run(i)
        val fixed = SolarPlan.run(i.copy(panelW = r.panelNeededW, batteryMah = r.batteryNeededMah))
        assertEquals(SolarPlan.Verdict.RUNS_ALL_YEAR, fixed.verdict)
        assertTrue(fixed.noSunDays >= 3.0)
    }

    @Test fun coldCountsLessOfTheBatteryAndCloudyDaysDrainIt() {
        val warm = SolarPlan.run(base()); val cold = SolarPlan.run(base().copy(cold = true))
        assertEquals(warm.usableBatteryWh * 0.6 / 0.8, cold.usableBatteryWh, 1e-9)
        val longCloud = SolarPlan.run(base(listen = 48.0, w = 2.0).copy(cloudyDays = 6))
        val shortCloud = SolarPlan.run(base(listen = 48.0, w = 2.0).copy(cloudyDays = 1))
        assertTrue(longCloud.lowestAfterCloud < shortCloud.lowestAfterCloud)
    }

    @Test fun noPanelIsShortAllYear() {
        val r = SolarPlan.run(base(w = 0.0))
        assertEquals(SolarPlan.Verdict.SHORT_ALL_YEAR, r.verdict)
        assertEquals(r.noSunDays, r.worstMonthDaysToEmpty!!, 1e-9)
    }
}
