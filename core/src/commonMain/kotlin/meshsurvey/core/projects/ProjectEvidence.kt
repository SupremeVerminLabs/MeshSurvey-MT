package meshsurvey.core.projects

/** Pure classifications only. Caller supplies times in seconds on one trusted timeline.
 * No RF, IO, SDK, location lookup, notifications or automatic settings changes.
 */
object ProjectEvidence {
    enum class Health {
        MAINTENANCE, OPERATOR_DOWN, OBSERVER_GAP, UNKNOWN, NO_SCHEDULE, HEARD, OVERDUE, REVIEW
    }
    data class Watch(
        val lastContact: Long?,
        val expectedEvery: Long?,
        val listeningContinuouslySince: Long?,
        val receiverConnected: Boolean?,
        val maintenance: Boolean = false,
        val operatorDownAt: Long? = null,
        val grace: Long = 0
    )
    fun classify(now: Long, x: Watch): Health {
        require(now >= 0 && x.grace >= 0)
        if (x.maintenance) return Health.MAINTENANCE
        val last = x.lastContact
        if (listOfNotNull(last, x.operatorDownAt, x.listeningContinuouslySince).any { it !in 0..now })
            return Health.UNKNOWN
        x.operatorDownAt?.let { return if (last != null && last >= it) Health.REVIEW else Health.OPERATOR_DOWN }
        if (x.receiverConnected == false) return Health.OBSERVER_GAP
        if (x.receiverConnected == null || last == null) return Health.UNKNOWN
        val interval = x.expectedEvery ?: return Health.NO_SCHEDULE
        require(interval > 0)
        if (now - last - interval <= x.grace) return Health.HEARD
        val since = x.listeningContinuouslySince ?: return Health.UNKNOWN
        // Demand a complete observation window following reconnect before reporting a miss.
        return if (now - since - interval > x.grace) Health.OVERDUE else Health.OBSERVER_GAP
    }

    /** configId deliberately excludes the tested placement but includes all controlled variables.
     * Derive these fields from real session metadata. Never use a display name as an identity.
     */
    data class Setup(val projectId: String, val protocol: String, val configId: String,
                     val source: String, val destination: String, val placement: String,
                     val measurementKind: String)
    data class Run(val runId: String, val setup: Setup, val knownSends: Int?,
                   val uniqueReceived: Int, val completeWindow: Boolean) {
        init {
            require(runId.isNotBlank() && uniqueReceived >= 0)
            require(knownSends == null || (knownSends > 0 && uniqueReceived <= knownSends))
        }
    }
    data class Goal(val eligible: Int, val met: Int, val excluded: Int)
    fun review(runs: List<Run>, setup: Setup, minimum: Int, goalPercent: Int): Goal {
        require(minimum > 0 && goalPercent in 1..100)
        val seen = mutableMapOf<String, Run>()
        for (run in runs) {
            val old = seen.put(run.runId, run)
            require(old == null || old == run) { "Conflicting records for the same run" }
        }
        val eligible = seen.values.filter {
            it.setup == setup && it.completeWindow && (it.knownSends ?: 0) >= minimum
        }
        return Goal(eligible.size, eligible.count {
            it.uniqueReceived * 100L >= goalPercent.toLong() * requireNotNull(it.knownSends)
        }, seen.size - eligible.size)
    }
}
