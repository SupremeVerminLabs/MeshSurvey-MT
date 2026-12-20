package meshsurvey.core.projects

/**
 * The beginner start and the one suggested next step. Nothing here is required: every step can be skipped, no feature waits
 * for a lesson, and the suggestion is computed from what the project is missing, never from a place name or ZIP code.
 */
object ProjectGuide {
    /** Where a step opens in the app. */
    enum class Target { RADIOS, SURVEY, LINK_CHECK, LINK_TEST, PASSPORT, REPLAY, PREDICTION, TOOLS, NONE }

    data class Interest(val id: String, val label: String, val lesson: String, val target: Target)

    /** Ten interests; a beginner picks up to three to order the short lessons. */
    val INTERESTS = listOf(
        Interest("reach", "Reach someone I care about", "Name the two places, then test both directions with what you own before buying anything.", Target.LINK_CHECK),
        Interest("coverage", "Map where my radio works", "Drive or walk with the radio listening; each square on the map is what was actually heard there.", Target.SURVEY),
        Interest("basics", "Understand LoRa and mesh", "LoRa is the radio; Meshtastic and MeshCore are the mesh software on top. Range comes mostly from height and a clear path.", Target.NONE),
        Interest("hills", "Hills and terrain in the way", "A ridge between two places blocks the signal. Try the same radio higher up before adding gear.", Target.PREDICTION),
        Interest("antennas", "Compare antennas or radios", "Put two radios side by side and let them hear the same packets; swap antennas and repeat.", Target.TOOLS),
        Interest("repeater", "Put up a repeater", "Test a permitted high spot that can hear both ends, then record what you installed so you can service it.", Target.PASSPORT),
        Interest("power", "Solar and batteries", "Size the panel and battery for the shortest winter day, then check the node's battery from your records.", Target.TOOLS),
        Interest("chat", "Message off-grid", "Messages hop between radios. A repeat you hear back is not proof the other person got it.", Target.TOOLS),
        Interest("fleet", "Look after several nodes", "Keep a passport for each install: what went up, when it was last heard and what to bring next visit.", Target.PASSPORT),
        Interest("change", "See if a change helped", "Run the same controlled test before and after, then compare only the squares tested both times.", Target.REPLAY),
    )

    fun lessons(picked: List<String>): List<Interest> {
        val first = picked.mapNotNull { id -> INTERESTS.firstOrNull { it.id == id } }
        return first + INTERESTS.filter { it !in first }
    }

    /** What the app can see right now, for [next]. */
    data class Facts(
        val radioConnected: Boolean,
        val sessions: Int,
        val installsWithPlannedChange: List<String> = emptyList(),
        val installsNeedingLook: List<String> = emptyList(),
        val linkReport: DirectionReview.Report? = null,
        val linkLabel: (DirectionReview.Direction) -> String = { it.name },
        val hasRoute: Boolean = false,
    )

    data class Step(val text: String, val target: Target)

    /** Exactly one suggestion, from the evidence the project is missing. */
    fun next(p: Project, f: Facts): Step {
        val wantsReach = p.interests.isEmpty() || "reach" in p.interests || p.route != null
        if (f.installsNeedingLook.isNotEmpty()) return Step("Check ${f.installsNeedingLook.first()}: it needs a look.", Target.PASSPORT)
        if (f.installsWithPlannedChange.isNotEmpty()) return Step("Confirm what's installed at ${f.installsWithPlannedChange.first()}: the plan changed since the last install.", Target.PASSPORT)
        if (!f.radioConnected && p.experience != Experience.RUN_MESH && f.sessions == 0) return Step("Connect your radio. Nothing is sent or changed when it connects.", Target.RADIOS)
        if (wantsReach && !f.hasRoute) return Step("Name the place you're at, the place you want to reach and a possible relay.", Target.LINK_CHECK)
        f.linkReport?.let { r ->
            LinkCheck.nextToFill(r)?.let { d ->
                val row = r.rows.first { it.direction == d }
                return Step(if (row.state == DirectionReview.State.REPEAT) "Repeat ${f.linkLabel(d)} at another time: one good run isn't enough."
                    else "Run a link test ${f.linkLabel(d)}, then add it here.", Target.LINK_TEST)
            }
        }
        if (f.sessions == 0) return Step("Record a short survey from where you are, so the project has real readings.", Target.SURVEY)
        if (p.grid.isEmpty() && "change" in p.interests) return Step("Try the coverage replay with the example, then your own before-and-after test.", Target.REPLAY)
        return Step("Your project is up to date. Save a copy of the project file somewhere safe.", Target.NONE)
    }
}
