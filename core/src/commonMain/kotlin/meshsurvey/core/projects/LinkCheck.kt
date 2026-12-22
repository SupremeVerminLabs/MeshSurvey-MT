package meshsurvey.core.projects

import meshsurvey.core.abtest.CompareResult
import meshsurvey.core.abtest.Outcome
import meshsurvey.core.model.DeliveryMode
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import meshsurvey.core.model.TestSession
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TxStatus
import meshsurvey.core.projects.DirectionReview.Direction

/**
 * Two-way link check for a project: the direct pair (home ↔ destination) and the four relay legs, each judged on its own.
 * A direction passes only when at least two qualifying runs (complete window, enough known sends) all reach the goal. Even
 * all four relay legs passing does not show which way a packet went, nor that it got from end to end.
 *
 * Runs are grouped by protocol, setup and placement exactly as typed: identical labels make one controlled experiment, and a
 * changed setup is a separate group. Runs from a recorded link test carry their test id as the run id, so the same test
 * can't be counted twice.
 */
object LinkCheck {
    const val KIND = "known sends"
    const val DEFAULT_MINIMUM = 10
    const val DEFAULT_GOAL = 80

    data class Group(val protocol: String, val setup: String, val placement: String) {
        val label get() = listOf(protocol, setup, placement).filter { it.isNotBlank() }.joinToString(" · ")
    }

    fun groups(runs: List<LinkRun>): List<Group> = runs.map { Group(it.protocol, it.setup, it.placement) }.distinct()

    fun label(d: Direction, r: LinkRoute): String = when (d) {
        Direction.HOME_DESTINATION -> "${r.home} → ${r.destination}"
        Direction.DESTINATION_HOME -> "${r.destination} → ${r.home}"
        Direction.HOME_RELAY -> "${r.home} → ${r.relay}"
        Direction.RELAY_HOME -> "${r.relay} → ${r.home}"
        Direction.RELAY_DESTINATION -> "${r.relay} → ${r.destination}"
        Direction.DESTINATION_RELAY -> "${r.destination} → ${r.relay}"
    }

    /** Null when the three places aren't three different, non-blank names. */
    fun route(r: LinkRoute?): DirectionReview.Route? = r?.let { runCatching { DirectionReview.Route(it.home.trim(), it.relay.trim(), it.destination.trim()) }.getOrNull() }

    fun review(projectId: String, route: LinkRoute, group: Group, runs: List<LinkRun>, minimum: Int = DEFAULT_MINIMUM, goal: Int = DEFAULT_GOAL): DirectionReview.Report? {
        val rt = route(route) ?: return null
        val ends = rt.endpoints()
        val setup = ProjectEvidence.Setup(projectId, group.protocol.ifBlank { "unknown" }, group.setup.ifBlank { "-" }, rt.home, rt.destination,
            group.placement.ifBlank { "-" }, KIND)
        val data = runs.filter { Group(it.protocol, it.setup, it.placement) == group }.map { r ->
            val (from, to) = ends[r.direction.ordinal]
            ProjectEvidence.Run(r.id, setup.copy(source = from, destination = to), r.knownSends, r.received, r.completeWindow)
        }
        return DirectionReview.review(rt, setup, data, minimum, goal)
    }

    /** The direction to fill next: the first one missing, then one waiting for a repeat or more runs. */
    fun nextToFill(report: DirectionReview.Report): Direction? =
        report.rows.firstOrNull { it.state == DirectionReview.State.MISSING }?.direction
            ?: report.rows.firstOrNull { it.state == DirectionReview.State.REPEAT || it.state == DirectionReview.State.INSUFFICIENT }?.direction

    fun stateText(s: DirectionReview.State): String = when (s) {
        DirectionReview.State.MISSING -> "No run yet"
        DirectionReview.State.INSUFFICIENT -> "Runs too short or incomplete"
        DirectionReview.State.REPEAT -> "Good start: needs a repeat"
        DirectionReview.State.MET -> "Met the goal every time"
        DirectionReview.State.MIXED -> "Met it sometimes"
        DirectionReview.State.BELOW_GOAL -> "Below the goal"
    }

    fun verdictText(v: DirectionReview.Verdict, legs: Boolean): String = when (v) {
        DirectionReview.Verdict.NEED_MORE -> "Needs at least two runs in each direction"
        DirectionReview.Verdict.MET -> if (legs) "All four relay legs met the goal (this does not show the route a packet took)" else "Both directions met the goal"
        DirectionReview.Verdict.MISSED -> "At least one direction missed the goal"
    }

    /**
     * A run from a recorded link test this app sent: known sends are the messages actually put on the air, receipts the ones
     * the far end confirmed. A direct-only test asks for no confirmation, so it is counted from the other end's log ([cmp],
     * [meshsurvey.core.abtest.SessionCompare.forTests]) and only over the sends that log covers, as on the results page.
     * Null when the counts aren't known here: a test this app only received, or a direct-only test without that log.
     */
    fun fromTest(t: TestSession, txs: List<TestTx>, direction: Direction, group: Group, cmp: CompareResult? = null): LinkRun? {
        val mine = txs.filter { it.testSessionId == t.id }
        if (t.deliveryMode == DeliveryMode.DIRECT_ONLY) {
            val ids = mine.filter { it.status != TxStatus.NOT_TRANSMITTED && it.status != TxStatus.REJECTED }.map { it.id }.toSet()
            val rows = cmp?.rows?.filter { it.tx.id in ids }.orEmpty()
            val heard = rows.count { it.outcome == Outcome.RECEIVED_AT_B || it.outcome == Outcome.ACK_BUT_NOT_LOGGED || it.outcome == Outcome.RECEIVED_PATH_UNKNOWN }
            val covered = heard + rows.count { it.outcome == Outcome.NOT_RECEIVED }
            if (covered == 0) return null
            return LinkRun("test:" + t.id, t.startedMs, direction, group.protocol, group.setup, group.placement, covered, heard,
                completeWindow = t.endedMs != null && covered == ids.size, testSessionId = t.id)
        }
        val sent = mine.count { it.status != TxStatus.NOT_TRANSMITTED && it.status != TxStatus.REJECTED }
        if (sent == 0) return null
        val got = mine.count { it.status == TxStatus.DELIVERED }
        return LinkRun("test:" + t.id, t.startedMs, direction, group.protocol, group.setup, group.placement, sent, got,
            completeWindow = t.endedMs != null, testSessionId = t.id)
    }

    /** The synthetic six-direction example shown until the first real run. Never stored, never in a report. */
    fun example(nowMs: Long): Pair<LinkRoute, List<LinkRun>> {
        val route = LinkRoute("Home", "Hill relay", "Friend")
        val g = Group("Meshtastic", "LongFast, stock antennas", "upstairs window")
        val counts = listOf(Direction.HOME_DESTINATION to listOf(18, 19), Direction.DESTINATION_HOME to listOf(17, 12),
            Direction.HOME_RELAY to listOf(20, 19), Direction.RELAY_HOME to listOf(19, 20),
            Direction.RELAY_DESTINATION to listOf(19), Direction.DESTINATION_RELAY to emptyList())
        val runs = counts.flatMap { (d, got) -> got.mapIndexed { i, n ->
            LinkRun("example-${d.name}-$i", nowMs - (6 - i) * 3_600_000L, d, g.protocol, g.setup, g.placement, 20, n, simulated = true)
        } }
        return route to runs
    }

    /**
     * The shareable report: a fresh object built from the fixed directions, counts, thresholds, states and the source kind.
     * No free text (place names, setup, placement, protocol) is copied into it.
     */
    fun reportJson(report: DirectionReview.Report, source: String): String = buildJsonObject {
        put("format", "meshsurvey-link-check"); put("v", 1); put("source", source)
        put("minimum_sends", report.minimum); put("goal_percent", report.goal)
        put("end_to_end", report.endToEnd.name); put("relay_legs", report.viaLegs.name)
        put("directions", buildJsonArray {
            report.rows.forEach { r ->
                add(buildJsonObject {
                    put("direction", r.direction.name); put("state", r.state.name); put("qualifying_runs", r.eligible)
                    put("runs_meeting_goal", r.met); put("runs_left_out", r.excluded); put("sent", r.sent); put("received", r.received)
                })
            }
        })
        put("note", "Each direction judged separately. Relay legs passing does not show the route a packet took or end-to-end delivery.")
    }.toString()
}
