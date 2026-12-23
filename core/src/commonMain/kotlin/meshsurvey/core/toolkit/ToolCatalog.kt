package meshsurvey.core.toolkit

/**
 * The Field Edition Tools list: every tool once, grouped Survey / Talk / Compare / Plan / Diagnose, with what it does on the air
 * and what it needs. A tool whose needs are not met still shows, with the one step that fixes it, so nothing is hidden
 * and nothing is offered that cannot run. Only tools that work are listed: planned ones are added when they exist.
 */
object ToolCatalog {
    enum class Group(val label: String) { SURVEY("Survey"), TALK("Talk"), COMPARE("Compare"), PLAN("Plan"), DIAGNOSE("Diagnose") }

    /** What a tool does on the air. */
    enum class Air(val label: String) { OFFLINE("Offline"), RX_ONLY("RX only"), SENDS("Sends") }

    enum class Need { RADIO, TWO_RADIOS_SAME_PROTOCOL, GPS, EXPERIMENTAL_TX }

    /** Where a tool opens. The app maps these to its screens. */
    enum class Target { MAP, LIVE, PINGS, LINK_TEST, COMPARE, LAB, PREDICTION, SITE_FINDER, HISTORY, REMOTE_ADMIN, BEFORE_AFTER, ANTENNA_AIM, SIGNAL_DISTANCE, OVERLAP, REVISIT, TRIP_REVIEW, LINK_PLAN, READINESS, CHAT, NODE_ADMIN, RF_CALC, FLEET, OBSERVER, ROUTES, TOPOLOGY, ACTIVE_PREVIEW, SOLAR, DEPLOYMENTS, DIAGNOSTICS, OFFLINE_MAPS, NETSIM, FIRMWARE, AI_LOOK_OVER, PROJECTS, LINK_CHECK_TWO_WAY, COVERAGE_REPLAY, RIDGE_FINDER, RETURN_PASS, TIME_MACHINE, PROPAGATION_PLANNER }

    data class Tool(
        val id: String, val name: String, val group: Group, val air: Air, val summary: String, val target: Target,
        val needs: Set<Need> = emptySet(), val keywords: List<String> = emptyList(),
    )

    /** In each group the tools new users reach for most come first; the order here is the order on screen. */
    val tools: List<Tool> = listOf(
        Tool("readiness", "Ready to survey?", Group.SURVEY, Air.OFFLINE,
            "One check before you go: radio, firmware, packets heard, GPS, saving, sending, map and terrain.", Target.READINESS,
            keywords = listOf("ready", "check", "checklist", "before", "start", "setup", "problem", "help", "new")),
        Tool("survey-map", "Drive or walk a survey", Group.SURVEY, Air.RX_ONLY,
            "Log what your radios hear, square by square, on the map.", Target.MAP, setOf(Need.RADIO, Need.GPS),
            listOf("wardrive", "coverage", "map", "listen")),
        Tool("live", "Live packets", Group.SURVEY, Air.RX_ONLY,
            "Every packet as it arrives, with signal and the radio that heard it.", Target.LIVE, setOf(Need.RADIO),
            listOf("monitor", "packets", "log", "noise")),
        Tool("history", "Past surveys", Group.SURVEY, Air.OFFLINE,
            "Sessions you recorded, to review, export or compare.", Target.HISTORY, keywords = listOf("sessions", "export", "replay")),
        Tool("trip-review", "Trip review", Group.SURVEY, Air.OFFLINE,
            "What one recorded trip covered: time, distance, good GPS, radio gaps, squares and new squares.",
            Target.TRIP_REVIEW, keywords = listOf("trip", "review", "session", "summary", "gaps", "new squares")),
        Tool("signal-distance", "Signal vs distance", Group.SURVEY, Air.OFFLINE,
            "How one fixed node's signal falls off with distance, from what you heard straight from it. Tap a band to see it on the map.",
            Target.SIGNAL_DISTANCE, keywords = listOf("distance", "range", "falloff", "repeater", "snr", "rssi", "solo")),
        Tool("pings", "Pings, discovery and traces", Group.SURVEY, Air.SENDS,
            "Send one probe and see which repeaters answer or echo it. Works with only your own radio.", Target.PINGS,
            setOf(Need.RADIO, Need.EXPERIMENTAL_TX), listOf("ping", "trace", "traceroute", "discover", "echo", "solo")),
        Tool("link-test", "Link test", Group.SURVEY, Air.SENDS,
            "Short tests to one radio you choose, with delivery and signal for each.", Target.LINK_TEST,
            setOf(Need.RADIO, Need.EXPERIMENTAL_TX), listOf("test", "delivery", "ack", "range")),
        Tool("chat", "Chat", Group.TALK, Air.SENDS,
            "Read and send text on the channels each of your radios has set up, or message one node.", Target.CHAT, setOf(Need.RADIO),
            listOf("chat", "message", "text", "talk", "dm", "direct", "channel", "inbox")),
        Tool("compare", "Compare radios", Group.COMPARE, Air.RX_ONLY,
            "Two radios of the same kind side by side: which hears more, and by how much.", Target.COMPARE,
            setOf(Need.TWO_RADIOS_SAME_PROTOCOL), listOf("a/b", "ab", "antenna", "dual", "side by side")),
        Tool("return-pass", "Return pass", Group.COMPARE, Air.OFFLINE,
            "Survey a route twice and compare the runs square by square, with the squares that can't be compared and why.",
            Target.RETURN_PASS, keywords = listOf("repeat", "again", "compare", "route", "change", "after", "revisit", "drive")),
        Tool("time-machine", "Coverage time machine", Group.COMPARE, Air.OFFLINE,
            "Step through your survey days and watch the measured squares grow, get stronger or get weaker.",
            Target.TIME_MACHINE, keywords = listOf("history", "time", "growth", "change", "over time", "replay", "days", "expand")),
        Tool("before-after", "Before and after (one radio)", Group.COMPARE, Air.RX_ONLY,
            "Listen, change one thing (antenna, height, cable, spot), listen again: same transmitters compared by signal.",
            Target.BEFORE_AFTER, setOf(Need.RADIO), listOf("antenna", "swap", "a/b", "height", "cable", "mast", "solo")),
        Tool("antenna-aim", "Aim an antenna", Group.COMPARE, Air.RX_ONLY,
            "Point a directional antenna at one node you hear: big live signal, peak hold, and the best of the directions you try.",
            Target.ANTENNA_AIM, setOf(Need.RADIO), listOf("antenna", "aim", "yagi", "directional", "point", "align", "peak", "solo")),
        Tool("observer-rover", "Observer and rover", Group.COMPARE, Air.OFFLINE,
            "Line up a fixed receiver's recording with a drive: what the rover also heard, where it missed packets, and what can't be judged.",
            Target.OBSERVER, keywords = listOf("observer", "rover", "reference", "base station", "missed", "drive", "compare recordings", "clock")),
        Tool("overlap", "Where is a repeater adding coverage?", Group.COMPARE, Air.OFFLINE,
            "Pick two sites: map squares where you heard one, the other, both, or neither. What was observed, not a what-if.",
            Target.OVERLAP, keywords = listOf("overlap", "repeater", "coverage", "redundant", "a/b", "two sites")),
        Tool("offline-maps", "Offline maps", Group.PLAN, Air.OFFLINE,
            "Save the area on the map (topo, satellite, terrain shading) so the map still works where there's no phone signal.",
            Target.OFFLINE_MAPS, keywords = listOf("offline", "download map", "no signal", "no service", "save map", "tiles", "topo",
                "satellite", "backcountry", "cache", "area")),
        Tool("prediction", "Coverage prediction", Group.PLAN, Air.OFFLINE,
            "Predicted coverage from terrain for a transmitter you place, checked against what was heard.", Target.PREDICTION,
            keywords = listOf("longley", "terrain", "predict", "plan", "site")),
        Tool("propagation-planner", "Propagation planner", Group.PLAN, Air.OFFLINE,
            "Drag a virtual radio along a route over 3D terrain and watch the predicted coverage, shadows and repeater links change.",
            Target.PROPAGATION_PLANNER, keywords = listOf("propagation", "simulate", "simulator", "slider", "3d", "terrain", "shadow",
                "fresnel", "coverage", "route", "gpx", "ridgeline", "drive", "repeater", "predict")),
        Tool("link-plan", "Plan a link", Group.PLAN, Air.OFFLINE,
            "Pick two points: the ground between them, the straight path between the antennas and the space the signal needs.",
            Target.LINK_PLAN, keywords = listOf("link", "profile", "fresnel", "line of sight", "point to point", "path", "height", "solo")),
        Tool("site-finder", "Find a repeater site", Group.PLAN, Air.OFFLINE,
            "High ground you can reach that would cover the most new area for handhelds, from terrain on this device.",
            Target.SITE_FINDER, keywords = listOf("repeater", "site", "hill", "mast", "viewshed", "line of sight", "plan")),
        Tool("ridge-finder", "Ridge Finder", Group.PLAN, Air.OFFLINE,
            "Point the camera to see saved sites and nodes by true bearing, with distance, height, last heard and signal. AR layers add hidden ridges, past readings, antenna alignment and a virtual repeater. A list and a bearing fan work without a camera.",
            Target.RIDGE_FINDER, keywords = listOf("ar", "camera", "bearing", "compass", "point", "find", "ridge", "repeater", "direction", "where",
                "horizon", "augmented", "breadcrumb", "align", "aim", "terrain", "place")),
        Tool("revisit", "Where should I go back?", Group.PLAN, Air.OFFLINE,
            "Squares near the map centre where another visit adds most: one visit only, nothing heard, or heard long ago.",
            Target.REVISIT, keywords = listOf("revisit", "go back", "thin", "old", "stale", "gaps", "route")),
        Tool("routes", "Routes and spots", Group.PLAN, Air.OFFLINE,
            "Import GPX or KML routes, keep map spots, check a route is ready for no signal, and plan repeater sites along a road or trail.",
            Target.ROUTES, keywords = listOf("route", "gpx", "kml", "bookmark", "spot", "waypoint", "trail", "road", "corridor",
                "offline", "pack", "plan", "network")),
        Tool("rf-calc", "RF calculators", Group.PLAN, Air.OFFLINE,
            "Link budget, airtime and duty cycle, Fresnel zone and horizon, cable loss, power and VSWR. No radio needed.",
            Target.RF_CALC, keywords = listOf("calculator", "link budget", "fspl", "airtime", "duty cycle", "fresnel", "horizon",
                "cable", "coax", "vswr", "dbm", "watts", "sensitivity", "solo")),
        Tool("solar", "Solar and battery", Group.PLAN, Air.OFFLINE,
            "Will a node left on a hill keep going through winter? Daily use, panel harvest by month, cloudy runs, and what would be enough.",
            Target.SOLAR, keywords = listOf("solar", "battery", "panel", "power", "winter", "mah", "watts", "charger", "mppt",
                "autonomy", "repeater power", "off grid")),
        Tool("netsim", "Network simulator", Group.PLAN, Air.OFFLINE,
            "Place made-up repeaters beside the nodes you've heard and see who reaches whom, and what breaks if one goes down.",
            Target.NETSIM, keywords = listOf("simulate", "simulation", "plan network", "repeater placement", "what if", "resilience",
                "single point of failure", "hops", "flood", "coverage")),
        Tool("active-preview", "Active preview", Group.PLAN, Air.OFFLINE,
            "What Active would send on a trip or route, and why it would hold a ping; try pacing and how long a square stays covered.",
            Target.ACTIVE_PREVIEW, keywords = listOf("active", "preview", "smart pinging", "deferred", "held", "skipped", "pacing",
                "conservative", "liberal", "airtime", "schedule", "countdown")),
        Tool("topology", "Repeater web", Group.DIAGNOSE, Air.OFFLINE,
            "Which radios hear which, with direction and times. Switch to Network for the whole web in 2D, 3D or over terrain.",
            Target.TOPOLOGY, keywords = listOf("topology", "network", "links", "neighbours", "neighbors", "traceroute", "hops", "graph",
                "who hears who", "relay", "repeater web", "network links", "web", "3d")),
        Tool("diagnostics", "Diagnostics report", Group.DIAGNOSE, Air.OFFLINE,
            "A check-up of radio settings, logging, GPS, noise and nearby nodes, written up as text to copy or save when asking for help.",
            Target.DIAGNOSTICS, keywords = listOf("diagnostics", "report", "help", "support", "check-up", "troubleshoot", "problem",
                "not working", "debug", "share")),
        Tool("ai-look-over", "Ask AI to explain", Group.DIAGNOSE, Air.OFFLINE,
            "Text you can paste into any AI assistant: your hardware, what you heard and the readings that look odd. Nothing is sent.",
            Target.AI_LOOK_OVER, keywords = listOf("ai", "explain", "chatgpt", "assistant", "odd", "weird", "readings", "interpret",
                "what does this mean", "look it over")),
        Tool("firmware", "Firmware updates", Group.DIAGNOSE, Air.OFFLINE,
            "See what firmware a radio runs, check for newer releases, and install a checked file over USB, each install confirmed first.",
            Target.FIRMWARE, keywords = listOf("firmware", "update", "upgrade", "flash", "version", "uf2", "bootloader", "release", "install")),
        Tool("fleet", "Fleet health and settings backups", Group.DIAGNOSE, Air.OFFLINE,
            "Every node your radio knows, problems first: silent, low battery, busy channel. Back up, compare and restore your own nodes' settings.",
            Target.FLEET, setOf(Need.RADIO), listOf("fleet", "health", "repeater", "router", "battery", "silent", "backup", "restore",
                "compare settings", "config", "dashboard")),
        Tool("noise-floor", "Noise floor", Group.DIAGNOSE, Air.RX_ONLY,
            "Your MeshCore radio's own noise level over time, against its usual quiet level. Nothing is sent over the air.",
            Target.NODE_ADMIN, setOf(Need.RADIO), listOf("noise", "interference", "rf", "quiet", "floor", "solo")),
        Tool("remote-admin", "Remote admin (your own nodes)", Group.DIAGNOSE, Air.SENDS,
            "Battery from what the node broadcasts, then its settings part by part or all at once, and reboot. Meshtastic only.",
            Target.REMOTE_ADMIN, setOf(Need.RADIO, Need.EXPERIMENTAL_TX),
            listOf("admin", "battery", "preset", "firmware", "reboot", "config", "settings")),
        Tool("meshcore-admin", "MeshCore node admin (your own nodes)", Group.DIAGNOSE, Air.SENDS,
            "Log in to your MeshCore repeater, room server or sensor: status, battery, sensors and commands. Changes ask first.",
            Target.NODE_ADMIN, setOf(Need.RADIO, Need.EXPERIMENTAL_TX),
            listOf("admin", "repeater", "room server", "battery", "cli", "neighbors", "reboot", "meshcore")),
        Tool("projects", "Projects", Group.PLAN, Air.OFFLINE,
            "One record for one goal: its surveys, installs, link checks and coverage replays, and the one next step it's missing.",
            Target.PROJECTS, keywords = listOf("project", "goal", "start", "new", "beginner", "resume", "reach", "plan", "file")),
        Tool("link-check-two-way", "Two-way link check", Group.COMPARE, Air.OFFLINE,
            "Both directions between two places, and each relay leg on its own, from completed link tests. Needs two good runs each way.",
            Target.LINK_CHECK_TWO_WAY, keywords = listOf("two way", "both directions", "relay", "reach", "repeat", "link", "return")),
        Tool("coverage-replay", "Coverage replay (before and after)", Group.COMPARE, Air.OFFLINE,
            "Compare a controlled coverage test on two dates, square by square, only where both dates were tested.",
            Target.COVERAGE_REPLAY, keywords = listOf("replay", "time machine", "before", "after", "change", "grid", "csv")),
        Tool("deployments", "Deployment records", Group.DIAGNOSE, Air.OFFLINE,
            "Where each node went up, on what mast, antenna and power, and every visit since; which installs are silent or due a visit.",
            Target.DEPLOYMENTS, keywords = listOf("deployment", "install", "site log", "maintenance", "visit", "records", "inventory",
                "mast", "where is", "logbook")),
        Tool("lab", "Lab", Group.DIAGNOSE, Air.OFFLINE,
            "Experimental analyses and switches, including experimental transmit.", Target.LAB,
            keywords = listOf("experiment", "analysis", "transmit", "segments")),
    )

    data class Context(val liveRadios: Int, val sameProtocolPair: Boolean, val gpsUsable: Boolean, val experimentalTx: Boolean, val rxOnly: Boolean)

    /** The first unmet need, as the step that fixes it; null when the tool can run now. */
    fun missing(t: Tool, c: Context): String? = when {
        Need.RADIO in t.needs && c.liveRadios == 0 -> "Connect a radio in Radios"
        Need.TWO_RADIOS_SAME_PROTOCOL in t.needs && !c.sameProtocolPair ->
            if (c.liveRadios < 2) "Connect a second radio of the same kind in Radios" else "Connect two radios of the same kind (two MeshCore or two Meshtastic)"
        Need.GPS in t.needs && !c.gpsUsable -> "Wait for a GPS fix, or set a fixed position in Settings"
        Need.EXPERIMENTAL_TX in t.needs && c.rxOnly -> "RX only is on: turn it off to allow sending"
        Need.EXPERIMENTAL_TX in t.needs && !c.experimentalTx -> "Turn on experimental transmit in Lab"
        else -> null
    }

    /** Name, summary, group and keywords, any word order, case ignored. Blank query: everything. */
    fun search(q: String): List<Tool> {
        val words = q.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return tools
        return tools.filter { t ->
            val hay = (listOf(t.name, t.summary, t.group.label, t.air.label) + t.keywords).joinToString(" ").lowercase()
            words.all { it in hay }
        }
    }

    /** Pinned first (in pin order), then recent (newest first), each tool once, at most [limit]. */
    fun quick(pinned: List<String>, recent: List<String>, limit: Int = 4): List<Tool> =
        (pinned + recent).distinct().mapNotNull { id -> tools.firstOrNull { it.id == id } }.take(limit)

    /**
     * Suggested until the user marks favourites of their own: what a new user reaches for first. The before-you-go check,
     * live packets, the repeater web (who hears whom, with the Network view), maps for places without signal, and the review after a drive. (Compare needs two radios and RF maths is
     * for planners, so both stay one tap away in Tools.)
     */
    val DEFAULT_FAVOURITES = listOf("readiness", "live", "topology", "offline-maps", "trip-review")

    /** The favourites bar: the user's own favourites in the order they chose them, else the suggestions; at most [limit]. */
    fun favourites(pinned: List<String>, limit: Int = 8): Pair<List<Tool>, Boolean> {
        val own = pinned.mapNotNull { id -> tools.firstOrNull { it.id == id } }.distinct().take(limit)
        return if (own.isNotEmpty()) own to true else DEFAULT_FAVOURITES.mapNotNull { id -> tools.firstOrNull { it.id == id } } to false
    }

    /** Stored list of ids (comma separated), unknown ids dropped. */
    fun parseIds(s: String?): List<String> = s.orEmpty().split(',').map { it.trim() }.filter { id -> tools.any { it.id == id } }

    fun touch(recent: List<String>, id: String, keep: Int = 6): List<String> = (listOf(id) + recent.filter { it != id }).take(keep)
}
