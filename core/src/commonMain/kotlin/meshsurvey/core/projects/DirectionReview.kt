package meshsurvey.core.projects

/** A pair of relay measurements never substitutes for an end-to-end measurement.
 * The caller supplies the controlled setup identity and one measurement kind per review.
 */
object DirectionReview {
    enum class Direction {
        HOME_DESTINATION, DESTINATION_HOME, HOME_RELAY, RELAY_HOME, RELAY_DESTINATION, DESTINATION_RELAY
    }
    enum class State { MISSING, INSUFFICIENT, REPEAT, MET, MIXED, BELOW_GOAL }
    enum class Verdict { NEED_MORE, MISSED, MET }
    data class Route(val home: String, val relay: String, val destination: String) {
        init {
            require(setOf(home,relay,destination).size == 3)
            require(listOf(home,relay,destination).none { it.isBlank() })
        }
        fun endpoints() = listOf(home to destination,destination to home,home to relay,
            relay to home,relay to destination,destination to relay)
    }
    // An allowlist for the exported result. Keep all identifying strings out of these types.
    data class Row(val direction: Direction, val eligible: Int, val met: Int, val excluded: Int,
                   val sent: Long, val received: Long, val state: State)
    data class Report(val minimum: Int, val goal: Int, val rows: List<Row>) {
        private fun assess(group: List<Row>) = when {
            group.any { it.eligible < 2 } -> Verdict.NEED_MORE
            group.all { it.state == State.MET } -> Verdict.MET
            else -> Verdict.MISSED
        }
        val endToEnd get() = assess(rows.take(2))
        val viaLegs get() = assess(rows.drop(2))
    }
    fun review(route: Route, selected: ProjectEvidence.Setup, data: List<ProjectEvidence.Run>,
               minimum: Int, goal: Int): Report {
        require(minimum > 0 && goal in 1..100)
        require(listOf(selected.projectId,selected.configId,selected.protocol,selected.measurementKind,
            selected.placement).none { it.isBlank() })
        val seen = mutableMapOf<String,ProjectEvidence.Run>()
        for (r in data) {
            val old = seen.put(r.runId,r)
            require(old == null || old == r) { "Conflicting run identity" }
        }
        val rows = route.endpoints().mapIndexed { i, (from, to) ->
            val setup = selected.copy(source=from,destination=to)
            val matching = seen.values.filter { it.setup == setup }
            val result = ProjectEvidence.review(matching,setup,minimum,goal)
            val use = matching.filter { it.completeWindow && (it.knownSends ?: 0) >= minimum }
            val state = when {
                matching.isEmpty() -> State.MISSING
                result.eligible == 0 -> State.INSUFFICIENT
                result.eligible == 1 -> State.REPEAT
                result.met == result.eligible -> State.MET
                result.met > 0 -> State.MIXED
                else -> State.BELOW_GOAL
            }
            Row(Direction.entries[i],result.eligible,result.met,result.excluded,
                use.sumOf { requireNotNull(it.knownSends).toLong() },
                use.sumOf { it.uniqueReceived.toLong() },state)
        }
        return Report(minimum,goal,rows)
    }
}
