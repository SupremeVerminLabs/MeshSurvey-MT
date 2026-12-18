package meshsurvey.core

import meshsurvey.core.fleet.FeedLine
import meshsurvey.core.fleet.FeedLines
import meshsurvey.core.plan.RfCalc
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedLinesTest {
    @Test
    fun theKitCheckValueHolds() {
        // RG-58, 8 m, 915 MHz, two connectors, 1 W: 3.53 dB lost and 444 mW at the antenna.
        val f = FeedLine(RfCalc.Coax.RG58, 8.0, 2, 915.0, 1000.0)
        assertTrue(abs(f.lossDb!! - 3.53) < 0.005, "loss ${f.lossDb}")
        assertTrue(abs(f.outputMw!! - 444.0) < 0.5, "output ${f.outputMw}")
        println("FEEDLINE: RG-58 8 m 915 MHz 2 connectors 1 W gives ${kotlin.math.round(f.lossDb!! * 100) / 100} dB and ${kotlin.math.round(f.outputMw!!).toInt()} mW")
    }

    @Test
    fun anIncompleteLineGivesNoFigures() {
        val partial = listOf(FeedLine(), FeedLine(RfCalc.Coax.LMR400, 5.0), FeedLine(null, 5.0, 2, 915.0, 100.0),
            FeedLine(RfCalc.Coax.LMR400, 5.0, 2, 50.0, 100.0))
        partial.forEach { assertNull(it.lossDb, "$it"); assertNull(it.outputMw, "$it") }
    }

    @Test
    fun linesSurviveARestartAndOldRecordsHaveNone() {
        val lines = mapOf(1L to FeedLine(RfCalc.Coax.LMR240, 12.5, 3, 906.875, 158.5), 4L to FeedLine(RfCalc.Coax.RG174, null, 1))
        val back = FeedLines.decode(FeedLines.encode(lines))
        assertEquals(lines, back)
        assertNull(back[2L], "a record saved before feed lines existed has no line")
        assertEquals(emptyMap(), FeedLines.decode(null))
        assertEquals(emptyMap(), FeedLines.decode("not json"))
        assertEquals(emptyMap(), FeedLines.decode("""{"v":2,"items":{"1":{"metres":3}}}"""), "a newer version is not guessed at")
        val bad = FeedLines.decode("""{"v":1,"items":{"1":{"coax":"NOPE","metres":-4,"connectors":2.5,"mhz":20},"x":{},"3":{"metres":7}}}""")
        assertEquals(FeedLine(), bad[1L], "out-of-range values come back unknown, not clamped")
        assertEquals(FeedLine(metres = 7.0), bad[3L])
        assertEquals(2, bad.size)
        println("FEEDLINE: saved lines round-trip; older records, damaged and newer records open with nothing filled in")
    }
}
