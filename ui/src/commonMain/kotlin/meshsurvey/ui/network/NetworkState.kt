package meshsurvey.ui.network


/** Which part of the phone sheet is open; the desktop shows both all the time. */
enum class Sheet { DETAILS, SETTINGS }

/**
 * Everything the Repeater web screen shows besides the graph itself: display settings, camera, playback, search, the phone
 * sheet and the short notice. Plain data, changed only by the functions below, so the behaviour can be tested without a
 * screen and the screen can't drift from the tests. The graph ([Network]) is passed in because live data can change under it.
 */
data class NetUi(
    val settings: Settings = Settings(),
    val camera: Camera = Camera(),
    /** Galaxy rotation. */
    val orbit: Boolean = false,
    /** Illustrative moving lights on links with measured packets. */
    val flow: Boolean = true,
    val query: String = "",
    val notice: String? = null,
    /** Bumped for every notice, so the same text shown twice still restarts its timer. */
    val noticeSerial: Int = 0,
    val sheet: Sheet? = null,
    val hover: String? = null,
) {
    val galaxy get() = settings.view == View.GALAXY

    companion object {
        /** How the live Network view opens: Galaxy, orbiting unless the device asks for reduced motion. */
        fun opening(reducedMotion: Boolean) =
            NetUi(settings = Settings(view = View.GALAXY, fill = true), orbit = !reducedMotion, flow = !reducedMotion)
    }

    /** Label of the play/pause button. */
    val spinLabel get() = if (galaxy) when { orbit -> "Pause orbit"; flow -> "Pause flow"; else -> "Orbit" }
        else if (flow) "Pause flow" else "Show flow"
    val spinPlaying get() = if (galaxy) orbit || flow else flow

    fun say(text: String) = copy(notice = text, noticeSerial = noticeSerial + 1)

    /** Mode strip. Colour follows the mode unless the user picked one; the camera is fitted again. */
    fun view(v: View, net: Network, anchor: String?, reducedMotion: Boolean): NetUi {
        var next = copy(settings = settings.copy(view = v), camera = Camera(), orbit = v == View.GALAXY && !reducedMotion, sheet = null)
        val sel = settings.selected?.let(net.byId::get)
        if (v == View.TERRAIN && sel != null && sel.map == null) {
            val to = anchor?.let(net.byId::get)?.takeIf { it.map != null } ?: net.nodes.firstOrNull { it.map != null }
            next = next.copy(settings = next.settings.copy(selected = to?.id, focus = false, picked = null))
                .say("${sel.name} has no fix. " + (to?.let { "Switched selection to ${it.name}." } ?: "No node has a shared position."))
        }
        return next
    }

    /**
     * Selects a node. In Terrain a node without a shared position opens Web with an explanation. [center] moves the camera so
     * the node sits in the middle of a [width] by [height] viewport and stops rotation (and flow in Galaxy).
     */
    fun choose(id: String, net: Network, center: Boolean = false, width: Float = 0f, height: Float = 0f, phone: Boolean = false,
               reducedMotion: Boolean = false): NetUi {
        val r = net.byId[id] ?: return copy(query = "")
        var next = this
        if (settings.view == View.TERRAIN && r.map == null) next = next.view(View.WEB, net, null, reducedMotion).say("No shared position. Showing Web.")
        next = next.copy(settings = next.settings.choose(r), query = "")
        if (center && width > 0 && height > 0) {
            val p = net.visible(next.settings).project(next.settings, next.camera, width, height, phone).points.firstOrNull { it.n.id == id }
            if (p != null) next = next.copy(camera = next.camera.copy(dx = next.camera.dx + width / 2 - p.x, dy = next.camera.dy + height / 2 - p.y))
            next = next.copy(orbit = false, flow = if (next.galaxy) false else next.flow)
        }
        return next
    }

    /** A tap on the graph: a node selects it, a link shows its evidence, empty space clears the link. */
    fun tap(id: String?, edge: PairId?, net: Network, reducedMotion: Boolean = false, phone: Boolean = false): NetUi = when {
        id != null -> choose(id, net, reducedMotion = reducedMotion)
        edge != null -> copy(settings = settings.copy(
            selected = settings.selected?.takeIf { it == edge.from || it == edge.to } ?: edge.to, picked = edge),
            sheet = if (phone) Sheet.DETAILS else sheet)
        else -> copy(settings = settings.copy(picked = null))
    }

    /** Drag: Galaxy rotates unless Shift is held; everything else pans. Rotating by hand stops the orbit and the flow. */
    fun drag(x: Float, y: Float, shift: Boolean): NetUi {
        val rotate = galaxy && !shift
        return copy(camera = camera.drag(x, y, rotate), orbit = if (rotate) false else orbit, flow = if (rotate) false else flow)
    }

    /** Zoom by [factor] about a point given relative to the viewport's top left. */
    fun zoom(factor: Float, x: Float, y: Float, width: Float, height: Float) =
        copy(camera = camera.scale(factor, x - width / 2, y - height / 2, settings.view == View.TERRAIN))
    fun zoomIn() = copy(camera = camera.scale(1.28f, terrain = settings.view == View.TERRAIN))
    fun zoomOut() = copy(camera = camera.scale(.78f, terrain = settings.view == View.TERRAIN))
    fun fit() = copy(camera = Camera())

    fun spin() = if (galaxy) { if (flow || orbit) copy(orbit = false, flow = false) else copy(orbit = true, flow = true) } else copy(flow = !flow)

    /** The lime button: Back to node, Isolate peers or Show full mesh. */
    fun isolate() = if (settings.picked != null) copy(settings = settings.copy(picked = null), sheet = null)
        else copy(settings = settings.copy(focus = !settings.focus), camera = Camera(), sheet = null)

    fun reset(anchor: String?) = copy(settings = Settings(view = settings.view, selected = anchor, fill = settings.fill,
        singles = settings.singles, connect = settings.connect, seed = settings.seed), camera = Camera())

    /** Fill the map on or off; the camera is fitted again because the web grows or shrinks. */
    fun fill(on: Boolean) = copy(settings = settings.copy(fill = on, picked = null), camera = Camera())
        .say(if (on) "Filled from hop counts. Dashed grey links are guesses."
            else if (settings.singles) "Showing observed paths and single hops." else "Showing only observed paths.")

    /** Single hops on or off (shown while Show only observed paths is ticked). */
    fun singles(on: Boolean) = copy(settings = settings.copy(singles = on, picked = null), camera = Camera())
        .say(if (on) "Added single hops. Dashed grey links to a direct neighbour are guesses." else "Showing only observed paths.")

    /** How guesses pick the node one hop closer. */
    fun connect(rule: GuessBy) = copy(settings = settings.copy(connect = rule, picked = null))
        .say("Guesses now connect " + NetText.ruleHow(rule) + ".")

    /** A new random pick for every guess (Connect by Random). */
    fun shuffle() = copy(settings = settings.copy(seed = settings.seed + 1, picked = null)).say("Shuffled the random guesses.")

    fun escape() = copy(sheet = null, query = "", settings = settings.copy(focus = false, picked = null))

    fun color(h: Hue) = copy(settings = settings.copy(color = h))
    fun size(a: Area) = copy(settings = settings.copy(size = a))
    fun ink(k: Ink) = copy(settings = settings.copy(ink = k))
    fun filter(f: Evidence) = copy(settings = settings.copy(filter = f, picked = settings.picked))
    fun window(s: Long) = copy(settings = settings.copy(seconds = s))

    /** Keeps the selection valid after the graph changes (live refresh): a gone node falls back to [anchor]. */
    fun reconcile(net: Network, anchor: String?): NetUi {
        val sel = settings.selected?.takeIf { it in net.byId } ?: anchor?.takeIf { it in net.byId } ?: net.nodes.firstOrNull()?.id
        val picked = settings.picked?.takeIf { p -> net.links.any { it.id == p } }
        return if (sel == settings.selected && picked == settings.picked) this
            else copy(settings = settings.copy(selected = sel, picked = picked, focus = settings.focus && sel != null))
    }
}

object NetText {
    val windows = listOf(86400L to "24 hours", 3600L to "1 hour", 900L to "15 minutes", 300L to "5 minutes")
    val windowShort = mapOf(86400L to "24 H", 3600L to "1 H", 900L to "15 MIN", 300L to "5 MIN")
    val hues = listOf(Hue.ROLE to "Role", Hue.BATTERY to "Battery", Hue.RECENCY to "Last heard", Hue.COMMUNITY to "Community")
    val areas = listOf(Area.PEERS to "Peer count", Area.PACKETS to "Packets heard", Area.BATTERY to "Battery", Area.UNIFORM to "Uniform")
    val inks = listOf(Ink.EVIDENCE to "Evidence", Ink.SNR to "SNR", Ink.RSSI to "RSSI", Ink.AGE to "Age")
    val filters = listOf(Evidence.ALL to "All evidence", Evidence.NEIGHBORS to "Neighbors", Evidence.TRACES to "Traceroutes", Evidence.BOTH to "Both sources")
    val roles = listOf("Router", "Repeater", "Base", "Client", "Mute", "Unknown")

    fun age(t: Long?) = when { t == null || t < 0 -> "—"; t < 60 -> "${t}s"; t < 3600 -> "${t / 60}m"; else -> "${t / 3600}h" }
    fun snr(v: Double?) = v?.let { (if (it > 0) "+" else "") + trim(it) } ?: "—"
    fun trim(v: Double): String = if (v == kotlin.math.floor(v) && kotlin.math.abs(v) < 1e9) v.toLong().toString()
        else ((kotlin.math.round(v * 10) / 10.0)).toString()

    fun counts(v: Visible) = "${v.nodes.size} nodes  /  ${v.links.size} links"
    fun sub(v: Visible, s: Settings, omitted: Int = 0) =
        (if (s.focus) "FOCUS" else if (s.view == View.TERRAIN) "${v.missingFixes} NO FIX" else "FULL MESH") + "  ·  " +
            (windowShort[s.seconds] ?: "${s.seconds / 60} MIN") + (if (omitted > 0) "  ·  $omitted NOT DRAWN" else "")

    /** Node key: label and colour for the current colour setting. */
    fun nodeKey(h: Hue): List<Pair<String, Int>> = when (h) {
        Hue.ROLE -> roles.mapIndexed { i, s -> s to Swatches.role[i] }
        Hue.BATTERY -> listOf("≥65%", "30–64%", "<30%", "Unknown").mapIndexed { i, s -> s to Swatches.level[i] }
        Hue.RECENCY -> listOf("≤15m", "15–60m", ">1h").mapIndexed { i, s -> s to Swatches.level[i] }
        Hue.COMMUNITY -> (1..8).map { "C$it" to Swatches.groups[it - 1] }
    }
    fun linkKey(k: Ink): List<Pair<String, Int>> = when (k) {
        Ink.EVIDENCE -> listOf("Neighbor", "Traceroute", "Both").mapIndexed { i, s -> s to Swatches.sources[i] }
        Ink.SNR -> listOf("≥0 dB", "−10 to 0", "<−10", "Unknown").mapIndexed { i, s -> s to Swatches.level[i] }
        Ink.RSSI -> listOf("≥−100 dBm", "−120 to −100", "<−120", "Unknown").mapIndexed { i, s -> s to Swatches.level[i] }
        Ink.AGE -> listOf("≤15m", "15–60m", ">1h").mapIndexed { i, s -> s to Swatches.level[i] }
    }

    val rules = listOf(GuessBy.BEST to "Best guess", GuessBy.DISTANCE to "Distance", GuessBy.SIGNAL to "Signal",
        GuessBy.ROLE to "Repeater role", GuessBy.RANDOM to "Random")
    fun ruleHow(r: GuessBy) = when (r) {
        GuessBy.BEST -> "by best guess"; GuessBy.DISTANCE -> "by distance"; GuessBy.SIGNAL -> "by signal"
        GuessBy.ROLE -> "by repeater role"; GuessBy.RANDOM -> "at random"
    }

    fun evidence(e: Link) = when { e.guessed -> "Guessed"; e.both -> "Both"; e.trace -> "Traceroute"; e.neighbor -> "Neighbor"; e.reported -> "Reported"; else -> "Observed" }

    /** The paragraph under a link's numbers. */
    fun linkDesc(e: Link, receiver: String, rule: GuessBy = GuessBy.BEST) = if (e.guessed) "A guess from hop counts: $receiver's node list gives the hop count, " +
            "and this node one hop closer was picked" + (if (rule == GuessBy.BEST) "" else " " + ruleHow(rule)) +
            " to draw it through. Not measured, and the real route may differ."
        else if (e.trace && !e.neighbor) "Reported route segment. No signal measurement for this hop."
        else if (e.reported && e.source.contains("neighbour report")) "$receiver says it hears this node directly (its neighbour report)" +
            (if (e.snr != null) ", with the SNR it measured" else "") + ". Not measured by your radio."
        else if (e.reported) "Part of the route your MeshCore radio learned to one of its contacts. Not measured by your radio."
        else if (e.source == "node list") "From your radio's node list: last heard directly, signal measured at $receiver. Not a packet count."
        else "Signal measured at $receiver. " + if (e.both) "Also reported in a traceroute." else ""

    /** Search over every node the graph knows, drawn or not; at most six, as on the reference. */
    fun search(q: String, all: List<Findable>): List<Findable> {
        val t = q.trim().lowercase()
        if (t.isEmpty()) return emptyList()
        return all.filter { it.name.lowercase().contains(t) || it.shortId.lowercase().contains(t) || it.id.lowercase().contains(t) }.take(6)
    }

    fun demoId(id: String) = "MS-" + ((id.toIntOrNull() ?: 0) + 1).toString().padStart(3, '0')
}
