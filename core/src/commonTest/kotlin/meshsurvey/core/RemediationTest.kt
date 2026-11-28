package meshsurvey.core

import meshsurvey.core.analysis.Health
import meshsurvey.core.analysis.MeasurementGroup
import meshsurvey.core.analysis.PairCompare
import meshsurvey.core.analysis.ReceiverData
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import kotlin.test.Test
import kotlin.test.assertTrue

/** Regression tests for findings of the independent code review (docs/REVIEW_REMEDIATION.md). */
class RemediationTest {
    private val t0 = 1_764_000_000_000L
    private fun s(node: Long) = SurveySession("s$node", t0, t0 + 3_600_000, SessionStatus.ENDED, node, "SERIAL", "2.7", "LONG_FAST", "US", Source.LOCAL_RF)
    private fun o(node: Long, id: Long, snr: Double?, rssi: Int?, from: Long = 0x77) =
        PredictionTest.obs(45.0, -75.0, -100, 0.0).copy(receiverNode = node, packetId = id, fromNode = from, rxMs = t0 + id * 10_000, sessionId = "s$node",
            snr = snr, rssi = rssi, fixSource = "GPS")

    /** Finding 2: one receiver with no comparable packets must give "insufficient", not an exception. */
    @Test fun pairedHealthWithOneSidedDataIsInsufficientNotACrash() {
        val win = { n: Long -> listOf(LoggingWindow(t0, t0 + 3_600_000, null, n)) }
        val mobile = ReceiverData("Car", 0xA, listOf(s(0xA)), (1L..60L).map { o(0xA, it, -5.0, -100) }, emptyList(), win(0xA))
        val reference = ReceiverData("Home", 0xB, listOf(s(0xB)), emptyList(), emptyList(), win(0xB))
        val r = PairCompare.compare(mobile, reference)
        val f = Health.paired(r)
        assertTrue(f.any { it.insufficient }, f.toString())
    }

    /** Finding 5: no measurable difference must never be reported as a measured 0 dB ("unchanged"). */
    @Test fun missingDifferenceIsNotReadAsZero() {
        // 8 senders at one place, ≥ 3 receptions each in both surveys: enough strata, but no metric present in both
        val snrOnly = (1L..40L).map { o(1, it, -5.0, null, from = 0x70L + it % 8) }
        val rssiOnly = (1L..40L).map { o(1, it + 100, null, -100, from = 0x70L + it % 8) }
        val f = Health.historical(MeasurementGroup("now", snrOnly, listOf(s(1))), MeasurementGroup("before", rssiOnly, listOf(s(1))))
        assertTrue(f.none { it.ruleId == "HIST-STABLE" }, f.toString())
        assertTrue(f.all { it.insufficient }, f.toString())
    }
}
