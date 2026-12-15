package meshsurvey.core.analysis

import meshsurvey.core.util.Geo
import meshsurvey.core.map.Grid
import meshsurvey.core.model.DeliveryMode
import meshsurvey.core.model.Observation
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TestRx
import meshsurvey.core.model.TestSession
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.model.TxStatus
import meshsurvey.core.proto.MeshEnums
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class Verdict(val label: String) { GOOD("Good"), MIXED("Mixed"), POOR("Poor"), SAME("About the same"), INCONCLUSIVE("Not enough data") }

/**
 * A one-screen answer at the end of a test, survey or comparison: a headline, a verdict, the numbers behind it (each with
 * its denominator) and the caveats that limit it. Never stronger than the data: small samples are INCONCLUSIVE.
 */
data class ResultCard(
    val title: String,
    val headline: String,
    val verdict: Verdict,
    val facts: List<Pair<String, String>>,
    val caveats: List<String> = emptyList(),
) {
    /** Plain text for sharing (clipboard, chat). */
    fun text(): String = buildString {
        appendLine("$title — ${verdict.label}")
        appendLine(headline)
        facts.forEach { (k, v) -> appendLine("• $k: $v") }
        caveats.forEach { appendLine("Note: $it") }
    }.trimEnd()
}

object Results {
    const val MIN_SURVEY_RX = 20
    const val MIN_TESTS = 5
    const val MIN_PAIRED = 20
    const val SAME_DB = 1.0
    private const val CELL_M = 36.7

    private fun f1(v: Double) = ((v * 10).roundToInt() / 10.0).let { if (it > 0) "+$it" else "$it" }
    private fun pct(n: Int, d: Int) = if (d == 0) "–" else "${(n * 100.0 / d).roundToInt()} % ($n of $d)"
    private fun dur(ms: Long): String { val m = ms / 60_000; return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min" }

    fun distanceKm(track: List<TrackPoint>): Double {
        var d = 0.0
        for ((a, b) in track.sortedBy { it.ms }.zipWithNext()) {
            val y = (b.lat - a.lat) * 111.32
            val x = (b.lon - a.lon) * 111.32 * cos((a.lat + b.lat) / 2 * kotlin.math.PI / 180)
            val s = sqrt(x * x + y * y)
            if (s < 2.0) d += s          // ignore GPS jumps
        }
        return d
    }

    /** A logging session (listening / driving). */
    /** Farthest a node was heard directly (no relay): receiver position to the node's advertised position. */
    data class Farthest(val node: Long, val km: Double, val snr: Double?, val rxMs: Long)

    /** Direct receptions only (hop_start == hop_limit); distances over [MAX_FARTHEST_KM] are treated as bad positions. */
    fun farthest(obs: List<Observation>, positions: (Long) -> Pair<Double, Double>?): Farthest? =
        obs.asSequence().filter { it.lat != null && it.lon != null && it.hopStart != null && it.hopStart == it.hopLimit }
            .mapNotNull { o -> positions(o.fromNode)?.let { p -> Farthest(o.fromNode, Geo.distanceM(o.lat!!, o.lon!!, p.first, p.second) / 1000.0, o.snr, o.rxMs) } }
            .filter { it.km <= MAX_FARTHEST_KM }.maxByOrNull { it.km }

    const val MAX_FARTHEST_KM = 400.0

    fun survey(session: SurveySession, obs: List<Observation>, track: List<TrackPoint>, names: (Long) -> String = MeshEnums::nodeId,
               positions: (Long) -> Pair<Double, Double>? = { null }): ResultCard {
        val withPos = obs.filter { it.lat != null && it.lon != null }
        val grid = Grid(CELL_M)
        val squares = withPos.map { grid.key(it.lat!!, it.lon!!) }.toSet().size
        val snr = Stats.summary(obs.mapNotNull { it.snr })
        val nodes = obs.map { it.fromNode }.toSet()
        val best = obs.filter { it.snr != null }.groupBy { it.fromNode }.mapValues { (_, v) -> v.size }.maxByOrNull { it.value }
        val end = session.endedMs ?: obs.maxOfOrNull { it.rxMs } ?: session.startedMs
        val km = distanceKm(track)
        val far = farthest(obs, positions)
        val verdict = when {
            snr == null || snr.n < MIN_SURVEY_RX -> Verdict.INCONCLUSIVE       // SNR samples, not receptions: RSSI-only ones say nothing about SNR (review MET-07)
            snr.median >= 0 -> Verdict.GOOD
            snr.median >= -10 -> Verdict.MIXED
            else -> Verdict.POOR
        }
        val facts = listOfNotNull(
            "Duration" to dur(end - session.startedMs) + (if (km >= 0.1) " · ${(km * 10).roundToInt() / 10.0} km moved" else ""),
            "Receptions" to "${obs.size} from ${nodes.size} nodes",
            "Squares (≈37 m) with receptions" to "$squares" + if (obs.isNotEmpty()) " · ${pct(withPos.size, obs.size)} of receptions had a position" else "",
            snr?.let { "SNR" to "median ${f1(it.median)} dB · middle half ${f1(it.p25)} to ${f1(it.p75)} dB · best ${f1(it.max)} dB" },
            best?.let { "Most heard" to "${names(it.key)} (${it.value}×)" },
            far?.let { "Farthest heard directly" to "${names(it.node)} at ${f1(it.km)} km" + (it.snr?.let { s -> " (SNR ${f1(s)} dB)" } ?: "") },
            session.preset?.let { "Preset" to it },
        )
        val caveats = buildList {
            val snrN = snr?.n ?: 0
            if (obs.size < MIN_SURVEY_RX) add("Fewer than $MIN_SURVEY_RX receptions: listen longer for a verdict.")
            if (obs.isNotEmpty() && snrN < obs.size) add("Only $snrN of ${obs.size} receptions carried an SNR value" +
                if (snrN < MIN_SURVEY_RX && obs.size >= MIN_SURVEY_RX) "; fewer than $MIN_SURVEY_RX SNR samples, so no verdict is given." else ".")
            if (obs.isNotEmpty() && withPos.size * 2 < obs.size) add("Most receptions had no position; the map will be sparse.")
            if (far != null) add("Farthest uses the node's last advertised position; a node that moved or shares a rounded position makes it approximate.")
        }
        val heardText = "Heard ${nodes.size} node${if (nodes.size == 1) "" else "s"} in $squares squares"
        val headline = when {
            obs.isEmpty() -> "Nothing heard yet"
            snr == null -> "$heardText · no SNR values recorded"
            else -> "$heardText · median SNR ${f1(snr.median)} dB" + if (snr.n < MIN_SURVEY_RX) " (from ${snr.n} SNR samples)" else ""
        }
        return ResultCard("Survey ${session.preset ?: ""}".trim(), headline, verdict, facts, caveats)
    }

    /**
     * An A/B test session: Device A's sends, judged with Device B's evidence where there is some.
     * @param cmp the per-send evidence table ([meshsurvey.core.abtest.SessionCompare.forTests]). Direct-only tests (MET-01): only
     * trials B observed count — B logged it, or B's radio was logging with a reference session running — for both the rate and
     * the minimum sample; the others are shown as left out, never as lost. Without [cmp] there is no denominator: delivery unknown.
     * ACK mode: a destination ACK proves delivery; the rate stays a lower bound and missing ACKs stay unknown, not lost.
     */
    fun test(session: TestSession, tx: List<TestTx>, rx: List<TestRx>, peerName: String = MeshEnums.nodeId(session.peerNode),
             cmp: meshsurvey.core.abtest.CompareResult? = null): ResultCard {
        val sent = tx.filter { it.status != TxStatus.NOT_TRANSMITTED }
        val acked = session.deliveryMode != DeliveryMode.DIRECT_ONLY
        val sentIds = sent.map { it.id }.toSet()
        val rows = cmp?.rows?.filter { it.tx.id in sentIds }.orEmpty()
        fun n(o: meshsurvey.core.abtest.Outcome) = rows.count { it.outcome == o }
        // direct-only tests can't be relayed (hop limit 0), so a copy with no hop information is still a direct hit there
        val received = n(meshsurvey.core.abtest.Outcome.RECEIVED_AT_B) + n(meshsurvey.core.abtest.Outcome.ACK_BUT_NOT_LOGGED) +
            (if (acked) 0 else n(meshsurvey.core.abtest.Outcome.RECEIVED_PATH_UNKNOWN))
        val heardDirect = n(meshsurvey.core.abtest.Outcome.RECEIVED_AT_B)
        val heardRelayed = n(meshsurvey.core.abtest.Outcome.RELAYED_TO_B)
        val heardUnknownPath = n(meshsurvey.core.abtest.Outcome.RECEIVED_PATH_UNKNOWN)
        val eligible = received + n(meshsurvey.core.abtest.Outcome.NOT_RECEIVED)
        val delivered = if (acked) sent.count { it.status == TxStatus.DELIVERED } else received
        val denominator = if (acked) sent.size else eligible
        val leftOut = if (acked) 0 else sent.size - eligible
        val share = if (denominator > 0) delivered.toDouble() / denominator else null
        val unknown = if (acked) sent.count { it.status != TxStatus.DELIVERED && it.status != TxStatus.REJECTED } else 0
        val loggedAtB = rx.map { it.seq }.toSet().size
        val snrB = Stats.summary(rx.mapNotNull { it.snr })
        val verdict = when {
            denominator < MIN_TESTS || share == null -> Verdict.INCONCLUSIVE
            share >= 0.9 -> Verdict.GOOD
            share >= 0.5 -> Verdict.MIXED
            unknown * 2 > sent.size -> Verdict.INCONCLUSIVE
            else -> Verdict.POOR
        }
        val facts = listOfNotNull(
            "Sent" to "${sent.size} tests to $peerName (${if (acked) "ACK requested" else "direct only"})" + (session.preset?.let { " on $it" } ?: ""),
            "Delivered" to if (share != null) pct(delivered, denominator) + (if (acked) " confirmed by the destination's ACK" else " found in Device B's log, of the tests B was logging")
                else if (!acked && loggedAtB > 0) "unknown ($loggedAtB found in Device B's log, but B's logging coverage is not known)" else "unknown",
            leftOut.takeIf { it > 0 }?.let { "Not covered by B's log" to "$it (sent while Device B was not logging; left out of the rate)" },
            unknown.takeIf { it > 0 }?.let { "No ACK" to "$it (may still have arrived — not counted as lost)" },
            (heardDirect + heardRelayed).takeIf { acked && heardRelayed > 0 }?.let { "Heard directly at B" to
                "$heardDirect of $it that B logged with a known path; $heardRelayed reached B only through a repeater" },
            heardUnknownPath.takeIf { acked && it > 0 }?.let { "Path not reported" to "$it of B's copies (older firmware): a relay can't be ruled out" },
            snrB?.let { "At Device B" to "SNR median ${f1(it.median)} dB (${it.n} tests)" },
            tx.count { it.status == TxStatus.NOT_TRANSMITTED }.takeIf { it > 0 }?.let { "Not transmitted" to "$it (refused by the radio)" },
        )
        val caveats = buildList {
            if (denominator < MIN_TESTS) add(if (!acked && leftOut > 0) "Fewer than $MIN_TESTS tests that Device B was logging: run more for a verdict."
                else "Fewer than $MIN_TESTS tests: run more for a verdict.")
            if (leftOut > 0 && eligible > 0) add("$leftOut tests were sent while Device B was not logging: left out of the rate.")
            if (!acked && eligible == 0) add("Direct-only tests need Device B's log (with its reference session): export it on B and import it here.")
            if (acked) add("Delivered means the destination received it by some path (possibly relayed); the rate is a lower bound.")
        }
        val headline = share?.let { (if (acked) "At least " else "") + "${(it * 100).roundToInt()} % of tests reached $peerName" +
            (if (leftOut > 0) " (of ${denominator} that B was logging)" else "") } ?: "Delivery unknown so far"
        return ResultCard("Link test", headline, verdict, facts, caveats)
    }

    /**
     * Two receivers over the same period (side by side). The SNR/RSSI difference is over packets both heard straight from the
     * sender (MET-04). An equipment verdict needs the radios together (MET-09): shown by positions each receiver's own device
     * recorded, or [confirmedTogether] by the user for this run. One station position logged for both radios shows nothing,
     * and a measured separation over 100 m is never overridden. Counts and readings are shown either way.
     */
    fun pair(r: PairResult, nameA: String = r.mobile.label, nameB: String = r.reference.label, confirmedTogether: Boolean = false): ResultCard {
        val s = r.stats
        val d = s.snrDiff
        // A verdict also needs a difference that holds for most shared packets, not just the median (review MI-02): at
        // least three quarters of the packets favour the same radio, or all sit within ±2 dB for "same".
        val apart = s.coLocated == false
        val together = s.coLocated == true || (confirmedTogether && !apart)
        val enough = d != null && d.n >= MIN_PAIRED
        val consistent = d != null && ((d.median > 0 && d.p25 > 0) || (d.median < 0 && d.p75 < 0))
        val tight = d != null && d.p25 >= -2 * SAME_DB && d.p75 <= 2 * SAME_DB
        val verdict = when {
            d == null || !enough || !together -> Verdict.INCONCLUSIVE
            abs(d.median) < SAME_DB -> if (tight) Verdict.SAME else Verdict.INCONCLUSIVE
            consistent -> Verdict.GOOD
            else -> Verdict.INCONCLUSIVE
        }
        val headline = when {
            d == null || !enough -> "Not enough packets heard directly by both yet (${d?.n ?: 0} of $MIN_PAIRED)" +
                (if (s.signalExcludedNotDirect > 0) " · ${s.signalExcludedNotDirect} more were relayed or of unknown path" else "")
            apart -> "No verdict: the radios were more than 100 m apart (${f1(d.median)} dB includes location)"
            !together -> "No verdict: nothing shows the radios were side by side (${f1(d.median)} dB median of ${d.n} shared packets may include location)"
            verdict == Verdict.INCONCLUSIVE -> "No clear difference: ${f1(d.median)} dB median, but packets vary from ${f1(d.p25)} to ${f1(d.p75)} dB"
            abs(d.median) < SAME_DB -> "$nameA and $nameB hear about the same (${f1(d.median)} dB, ${d.n} shared packets)"
            d.median > 0 -> "$nameA hears ${f1(d.median)} dB better than $nameB (median of ${d.n} shared packets)"
            else -> "$nameB hears ${f1(-d.median)} dB better than $nameA (median of ${d.n} shared packets)"
        }
        val facts = listOfNotNull(
            "Heard by both" to "${s.both}",
            "Only $nameA" to "${s.mobileOnly}",
            "Only $nameB" to "${s.referenceOnly}",
            d?.let { "SNR $nameA − $nameB" to "median ${f1(it.median)} dB · middle half ${f1(it.p25)} to ${f1(it.p75)} dB (${it.n} packets both heard directly)" },
            s.rssiDiff?.let { "RSSI $nameA − $nameB" to "median ${f1(it.median)} dB" },
            s.mobileShareOfReference?.let { "$nameA also logged" to "${(it * 100).roundToInt()} % of what $nameB logged" },
            s.medianSeparationM?.let { "Distance between the radios" to "median ${it.roundToInt()} m (${s.separationSamples} packets, each radio's own position)" },
        )
        val caveats = buildList {
            if (apart) add("The radios were more than 100 m apart: differences include location, not just equipment.")
            if (s.coLocated == null && !confirmedTogether) add("It is not known that the radios were in the same place" +
                (if (s.sharedPositionSamples > 0) " (one position was logged for both radios, which does not show it)" else " (no positions recorded by each radio's own device)") +
                ": confirm that they are side by side for this run to get an equipment verdict.")
            if (s.coLocated == null && confirmedTogether) add("You confirmed the radios were side by side; the app did not measure it.")
            if (s.signalExcludedNotDirect > 0) add("${s.signalExcludedNotDirect} shared packets left out of the signal difference: the path of one copy " +
                "is not reported, so the readings may not be of the same transmitter.")
            if (s.otherHeardRelayed > 0) add("${s.otherHeardRelayed} packets counted for one radio only: the other radio heard just a repeated copy, " +
                "not the sender itself" + (if (s.echoedByOtherRadio > 0) " (${s.echoedByOtherRadio} of them likely the other test radio's own " +
                "rebroadcast, going by the repeater's ID byte)" else "") + ".")
            if (s.relayedNotCounted > 0) add("${s.relayedNotCounted} packets left out: neither radio heard the sender itself, only repeated copies" +
                listOfNotNull(s.differentRepeaters.takeIf { it > 0 }?.let { "$it the same packet from different repeaters" },
                    s.sameRepeater.takeIf { it > 0 }?.let { "$it through the same repeater" }).joinToString("; ").let { if (it.isEmpty()) "" else " ($it)" } +
                ". Meshtastic names a repeater by one ID byte only, so \"same\" and \"different\" are likely, not certain.")
            if (s.pathUnknown > 0) add("${s.pathUnknown} counted packets carry no hop information (older firmware), so a relay cannot be ruled out for them.")
            if (s.excludedIncompatible > 0) add("${s.excludedIncompatible} packets left out: the radios were on different settings.")
            if (s.excludedUnknownConfig > 0) add("${s.excludedUnknownConfig} packets left out: preset or frequency was not known for one radio, so it cannot be shown both could hear them.")
            add("Swap antennas or positions between radios and repeat to separate the radio from the antenna.")
        }
        return ResultCard("Side by side", headline, verdict, facts, caveats)
    }
}

/** Two radios connected to this app at once, compared over a recent period (the side-by-side view). */
object LiveCompare {
    /** [open] is the radio's logging window still open now (written to the database only every 30 s), so live views don't lag. */
    fun receiverData(store: meshsurvey.core.store.SqlStore, label: String, node: Long, fromMs: Long, toMs: Long,
                     open: meshsurvey.core.model.LoggingWindow? = null) = ReceiverData(
        label, node,
        store.sessions().filter { it.receiverNode == node && (it.endedMs ?: Long.MAX_VALUE) >= fromMs && it.startedMs <= toMs },
        store.observations(meshsurvey.core.store.ObsFilter(fromMs = fromMs, toMs = toMs, receiverNode = node)),
        store.track(fromMs, toMs),
        store.windows().filter { it.receiverNode == node && it.endMs >= fromMs && it.startMs <= toMs } + listOfNotNull(open),
    )

    fun compare(store: meshsurvey.core.store.SqlStore, a: Pair<String, Long>, b: Pair<String, Long>, fromMs: Long, toMs: Long,
                openA: meshsurvey.core.model.LoggingWindow? = null, openB: meshsurvey.core.model.LoggingWindow? = null): PairResult =
        PairCompare.compare(receiverData(store, a.first, a.second, fromMs, toMs, openA), receiverData(store, b.first, b.second, fromMs, toMs, openB))

    /** Median SNR difference (A − B) of packets both heard straight from the sender, per time bin: (bin start ms, dB, packets). */
    fun deltaSeries(r: PairResult, binMs: Long = 60_000): List<Triple<Long, Double, Int>> =
        r.packets.filter { it.cls == PairClass.BOTH && it.bothDirect && it.mobile?.snr != null && it.reference?.snr != null }
            .groupBy { it.mobile!!.rxMs / binMs }
            .map { (k, v) -> Triple(k * binMs, Stats.summary(v.map { it.mobile!!.snr!! - it.reference!!.snr!! })!!.median, v.size) }
            .sortedBy { it.first }
}
