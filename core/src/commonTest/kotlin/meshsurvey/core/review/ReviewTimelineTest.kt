package meshsurvey.core.review

import meshsurvey.core.model.ClockEvent
import meshsurvey.core.model.ClockEventKind
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.review.ReviewTimeline.Coverage
import meshsurvey.core.review.ReviewTimeline.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReviewTimelineTest {
    private val t0 = 1_800_000_000_000L - 1_800_000_000_000L % 60_000L
    private val min = ReviewTimeline.BIN_MS
    private val a = ReviewTimeline.Observer(ReviewTimeline.observerKey(null, 1L, "meshtastic"), "Radio A", 1L, null, "meshtastic")
    private val b = ReviewTimeline.Observer(ReviewTimeline.observerKey(null, 2L, "meshtastic"), "Radio B", 2L, null, "meshtastic")

    private fun ob(rx: Long, from: Long, id: Long, t: Long, hopStart: Int? = 3, hopLimit: Int? = 3, protocol: String = "meshtastic") =
        Observation(sessionId = "s$rx", receiverNode = rx, rxMs = t, nodeRxTime = null, lat = 45.0, lon = -75.0, accuracyM = 5.0, fixAgeMs = 500,
            rssi = -100, snr = 5.0, packetId = id, fromNode = from, toNode = -1, channel = 0, portnum = 67, type = PacketType.TELEMETRY,
            status = RxStatus.DECODED, hopStart = hopStart, hopLimit = hopLimit, hopsAway = null, relayByte = null, payloadLen = 20,
            preset = "LONG_FAST", region = "US", frequencyMhz = 906.875, summary = null, source = Source.LOCAL_RF, protocol = protocol)

    /** [perMinuteA]/[perMinuteB]: packets heard in each of the minutes; both receivers hear the same senders. */
    private fun day(perMinuteA: List<Int>, perMinuteB: List<Int>): List<Observation> = buildList {
        perMinuteA.forEachIndexed { m, n -> repeat(n) { add(ob(1, 100L + it, m * 100L + it, t0 + m * min + it * 1000L)) } }
        perMinuteB.forEachIndexed { m, n -> repeat(n) { add(ob(2, 100L + it, m * 100L + it, t0 + m * min + it * 1000L + 300)) } }
    }

    private fun build(obs: List<Observation>, minutes: Int, windowsA: List<Pair<Long, Long>> = listOf(t0 to t0 + minutes * min),
                      windowsB: List<Pair<Long, Long>> = listOf(t0 to t0 + minutes * min), track: List<TrackPoint> = emptyList(),
                      changes: List<ReviewTimeline.Change> = emptyList(), clock: List<ClockEvent> = emptyList()) =
        ReviewTimeline.build(t0, t0 + minutes * min, listOf(a, b), ReviewTimeline.activity(obs), mapOf(a.key to windowsA, b.key to windowsB),
            track, changes, clock)

    @Test fun binsAreHalfOpenAndCopiesCountOnce() {
        val obs = listOf(
            ob(1, 7, 1, t0), ob(1, 7, 1, t0 + 5_000, hopStart = 3, hopLimit = 2),   // a relayed copy of the same packet: once
            ob(1, 8, 2, t0 + 59_999, hopStart = 3, hopLimit = 1),                    // last millisecond of minute 0, relayed
            ob(1, 9, 3, t0 + 60_000, hopStart = null, hopLimit = null),              // first millisecond of minute 1, path unknown
        )
        val ms = build(obs, 2)
        assertEquals(2, ms.size)
        val m0 = ms[0].observers.first { it.observer == a }
        assertEquals(2, m0.unique); assertEquals(1, m0.direct); assertEquals(1, m0.relayed); assertEquals(0, m0.pathUnknown)
        val m1 = ms[1].observers.first { it.observer == a }
        assertEquals(1, m1.unique); assertEquals(1, m1.pathUnknown)
        assertEquals(t0 + 60_000, m1.lastEventMs)
    }

    @Test fun aMinuteWithoutALoggingWindowIsAGapNotAZero() {
        val ms = build(day(List(10) { 12 }, List(10) { 10 }), 10, windowsA = listOf(t0 to t0 + 6 * min, t0 + 6 * min + 20_000 to t0 + 10 * min))
        val m6 = ms[6].observers.first { it.observer == a }
        assertEquals(Coverage.PARTIAL, m6.coverage)
        assertEquals(40_000L, m6.loggedMs)
        assertNull(m6.comparable)
        assertEquals(Coverage.FULL, ms[5].observers.first { it.observer == a }.coverage)
        val adv = ReviewTimeline.advise(ms[6], ms)
        assertEquals(Kind.RECEIVER_GAP, adv.kind)
        assertTrue(adv.headline.startsWith("Radio A was not logging"))
        assertTrue(adv.lines.any { "40 of 60 seconds" in it })
        assertEquals("Low", adv.confidence)
        assertEquals("Logged 40 of 60 s, so its count is not compared", ReviewTimeline.evidence(ms[6]).first().excluded)
    }

    @Test fun theThreeScenariosChangeTheAdviceAndTheEvidenceTogether() {
        val usualA = List(20) { 12 }; val usualB = List(20) { 10 }
        // both dipped in minute 15
        val both = build(day(usualA.mapIndexed { i, n -> if (i == 15) 3 else n }, usualB.mapIndexed { i, n -> if (i == 15) 2 else n }), 20)
        assertEquals(Kind.BOTH_DIPPED, ReviewTimeline.advise(both[15], both).kind)
        // only A dipped
        val one = build(day(usualA.mapIndexed { i, n -> if (i == 15) 3 else n }, usualB), 20)
        val oneAdvice = ReviewTimeline.advise(one[15], one)
        assertEquals(Kind.ONE_DIPPED, oneAdvice.kind)
        assertTrue(oneAdvice.checks.single().startsWith("Check Radio A"))
        assertTrue(oneAdvice.checks.single().contains("not proof of a fault"))
        // A lost its connection for minutes 15-16
        val gap = build(day(usualA.mapIndexed { i, n -> if (i in 15..16) 0 else n }, usualB), 20,
            windowsA = listOf(t0 to t0 + 15 * min, t0 + 17 * min to t0 + 20 * min))
        val gapAdvice = ReviewTimeline.advise(gap[15], gap)
        assertEquals(Kind.RECEIVER_GAP, gapAdvice.kind)
        assertEquals("Not logging this minute (a gap, not a zero)", ReviewTimeline.evidence(gap[15]).first().excluded)
        // an ordinary minute
        assertEquals(Kind.USUAL, ReviewTimeline.advise(both[3], both).kind)
        assertEquals("Medium", ReviewTimeline.advise(both[3], both).confidence)   // 19 usual minutes: medium
    }

    @Test fun silenceWhileConnectedIsNotCalledAFault() {
        val ms = build(day(List(10) { i -> if (i == 8) 0 else 12 }, List(10) { 10 }), 10)
        val adv = ReviewTimeline.advise(ms[8], ms)
        assertEquals(Kind.ONE_DIPPED, adv.kind)
        assertTrue(adv.lines.any { "heard nothing while connected" in it && "doesn't show" in it })
        assertTrue(adv.lines.none { "broken" in it || "failed" in it })
    }

    @Test fun tooLittleHistoryMeansNoCall() {
        val ms = build(day(List(3) { 12 }, List(3) { 10 }), 3)
        val adv = ReviewTimeline.advise(ms[2], ms)
        assertEquals(Kind.NOT_ENOUGH_HISTORY, adv.kind)
        assertEquals("None", adv.confidence)
    }

    @Test fun changesClockJumpsStaleGpsAndMixedProtocolsAreSaid() {
        val mc = ReviewTimeline.Observer(ReviewTimeline.observerKey(null, 3L, "meshcore"), "MeshCore", 3L, null, "meshcore")
        val track = listOf(TrackPoint(sessionId = "s", ms = t0 + 2 * min + 5_000, lat = 45.0, lon = -75.0, accuracyM = 4.0, radioReady = true, source = Source.LOCAL_RF))
        val ms = ReviewTimeline.build(t0, t0 + 4 * min, listOf(a, mc), emptyList(), mapOf(a.key to listOf(t0 to t0 + 4 * min), mc.key to listOf(t0 to t0 + 4 * min)),
            track, listOf(ReviewTimeline.Change(t0 + 3 * min + 1, "test preset SHORT_FAST applied")),
            listOf(ClockEvent(wallMs = t0 + 3 * min + 2, kind = ClockEventKind.CLOCK_JUMP, magnitudeMs = 90_000, sessionId = null)))
        assertNull(ms[0].gpsAgeMs)
        assertEquals(55_000L, ms[2].gpsAgeMs); assertEquals(1, ms[2].trackPoints); assertEquals(4.0, ms[2].bestAccuracyM)
        assertEquals(115_000L, ms[3].gpsAgeMs)
        val adv = ReviewTimeline.advise(ms[3], ms).lines
        assertTrue(adv.any { "test preset SHORT_FAST applied" in it })
        assertTrue(adv.any { "clock jumped" in it })
        assertTrue(adv.any { "115 s old" in it })
        assertTrue(adv.any { "different protocols" in it && "never compared as one" in it })
    }

    @Test fun overlappingWindowsCountOnce() {
        val ms = build(emptyList(), 1, windowsA = listOf(t0 to t0 + 40_000, t0 + 10_000 to t0 + 30_000, t0 + 39_000 to t0 + 60_000))
        assertEquals(Coverage.FULL, ms[0].observers.first { it.observer == a }.coverage)
        assertEquals(60_000L, ms[0].observers.first { it.observer == a }.loggedMs)
    }

    @Test fun knownSendsBecomeMatchedWindowsWithGaps() {
        // a sender's own log: 3 sends in minute 0, 2 in minute 1; receiver B was out for minute 1
        val sends = listOf(ReviewTimeline.Send(t0 + 1_000, 1), ReviewTimeline.Send(t0 + 2_000, 2), ReviewTimeline.Send(t0 + 3_000, 3),
            ReviewTimeline.Send(t0 + 61_000, 4), ReviewTimeline.Send(t0 + 62_000, 5), ReviewTimeline.Send(t0 + 62_000, 5))
        val w = ReviewTimeline.knownSendWindows("sender !0000abcd · meshtastic · LONG_FAST", sends, a, b, setOf(1, 2, 3, 4), setOf(2, 3),
            { true }, { it < t0 + min })
        assertEquals(2, w.size)
        assertEquals(3, w[0].sent); assertEquals(3, w[0].a); assertEquals(2, w[0].b)
        assertEquals(2, w[1].sent); assertEquals(1, w[1].a); assertNull(w[1].b)
        val r = PairReview.compare(w, 2)
        assertEquals(1, r.used); assertEquals(1, r.excluded)
        assertEquals(100.0 / 3, r.meanPoints!!, 1e-9)
    }

    @Test fun receiversOfDifferentProtocolsNeverShareADenominator() {
        val mc = ReviewTimeline.Observer(ReviewTimeline.observerKey("phone", 0x333, "meshcore"), "Base MC", 0x333, "phone", "meshcore")
        val sends = listOf(ReviewTimeline.Send(t0 + 1_000, 1), ReviewTimeline.Send(t0 + 2_000, 2))
        assertTrue(ReviewTimeline.knownSendWindows("mixed", sends, a, mc, setOf(1, 2), setOf(1), { true }, { true }).isEmpty())
        assertTrue(ReviewTimeline.sameProtocol(a, b))
    }

    @Test fun aLongRangeKeepsTheNewestDay() {
        val ms = ReviewTimeline.build(t0, t0 + 3 * 24 * 60 * min, listOf(a), emptyList(), emptyMap(), emptyList())
        assertEquals(ReviewTimeline.MAX_MINUTES, ms.size)
        assertEquals(t0 + (3 * 24 * 60 - 1) * min, ms.last().startMs)
    }

    @Test fun oneReceiverIsNeverComparedWithOthers() {
        val o = ReviewTimeline.Observer("k", "Radio A", 1, null, "meshtastic")
        val ms = (0..9).map { i -> ReviewTimeline.Minute(i * 60_000L, listOf(ReviewTimeline.ObserverMinute(o, if (i == 9) 1 else 10, 1, 0, 60_000,
            ReviewTimeline.Coverage.FULL, null, null)), 1, 0, null, emptyList(), emptyList()) }
        assertEquals("Radio A heard less than usual in this minute.", ReviewTimeline.advise(ms[9], ms).headline)
    }
}
