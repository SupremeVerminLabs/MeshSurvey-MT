package meshsurvey.core.review

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Astra's PairSmoke fixture, as a test: 16 minutes, 20 known sends a minute, minutes 06-10 a gap on receiver A. */
class PairReviewTest {
    private val sample = (0..15).map { i ->
        PairReview.Window("fixture", i.toLong(), 20, if (i in 6..10) null else listOf(20, 19, 18, 20)[i % 4], listOf(19, 19, 20)[i % 3])
    }

    @Test fun gapMinutesAreExcludedAndTheRestAverage() {
        val r = PairReview.compare(sample, 20)
        assertEquals(11, r.used)
        assertEquals(5, r.excluded)
        assertEquals(0.0, r.meanPoints!!, 1e-9)                 // the gap case of the study: 11 pairs, 0.0 pp
    }

    @Test fun tooFewSendsMeansNoEstimate() = assertNull(PairReview.compare(sample, 21).meanPoints)

    @Test fun aRealZeroIsAResult() = assertEquals(-100.0, PairReview.compare(listOf(sample.first().copy(a = 0, b = 20)), 1).meanPoints)

    @Test fun refusesMixedSeriesRepeatedMinutesAndImpossibleCounts() {
        val first = sample.first()
        assertFailsWith<IllegalArgumentException> { PairReview.compare(sample + first, 1) }
        assertFailsWith<IllegalArgumentException> { PairReview.compare(sample + first.copy(minute = 17, series = "other"), 1) }
        assertFailsWith<IllegalArgumentException> { first.copy(a = 21) }
    }
}
