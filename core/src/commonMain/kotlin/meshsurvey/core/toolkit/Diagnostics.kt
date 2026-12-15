package meshsurvey.core.toolkit

import meshsurvey.core.log.LoggerStats

/**
 * Field Edition radio diagnostics report: a plain check-up of the app, the radio's settings, logging, GPS, the noise floor and
 * the nodes around it, with a verdict on each, as text to save or paste when asking someone for help. Nothing is sent.
 * Positions, keys and raw settings bytes are never in it; node names and IDs only when the person chooses to include them.
 */
object Diagnostics {
    enum class Level(val tag: String) { BAD("PROBLEM"), WARN("CHECK"), OK("OK"), INFO("NOTE") }

    data class Check(val level: Level, val title: String, val detail: String)

    data class Input(
        val app: String,
        val platform: String,
        val time: String,
        val connected: Boolean,
        val radioState: String,
        val radioDetail: String = "",
        val hardware: String? = null,
        val link: String? = null,
        /** The radio's settings as [RadioSnapshot.fields] gives them. */
        val settings: List<RadioSnapshot.Field> = emptyList(),
        val stats: LoggerStats = LoggerStats(),
        val gpsLine: String? = null,
        val gpsHasFix: Boolean = false,
        val noiseSupported: Boolean? = null,
        val noiseFloorDbm: Int? = null,
        val nodesKnown: Int = 0,
        val nodesHeardLastHour: Int = 0,
        val fleetProblems: Int = 0,
        val fleetWatch: Int = 0,
        val events: List<String> = emptyList(),
    )

    private fun setting(i: Input, key: String) = i.settings.firstOrNull { it.key == key }?.value

    fun checks(i: Input): List<Check> = buildList {
        if (!i.connected) {
            add(Check(Level.BAD, "Radio not connected", "State: ${i.radioState.lowercase().replace('_', ' ')}" +
                (if (i.radioDetail.isNotBlank()) " (${i.radioDetail})" else "") + ". Most checks below need a connected radio."))
        } else add(Check(Level.OK, "Radio connected", listOfNotNull(i.hardware, i.link?.let { "over $it" }).joinToString(" ").ifEmpty { "Ready" }))
        if (i.connected) {
            val fw = setting(i, "firmware")
            add(if (fw == null) Check(Level.WARN, "Firmware not reported", "The radio didn't say which firmware it runs; some tools may not know what it supports.")
                else Check(Level.OK, "Firmware", fw))
            val region = setting(i, "region")
            add(when {
                region == null || region.equals("UNSET", true) -> Check(Level.BAD, "Region not set", "A Meshtastic radio with no region won't send. Set the region for your country.")
                else -> Check(Level.OK, "Region", region)
            })
            setting(i, "preset")?.let { add(Check(Level.INFO, "Preset", it + (setting(i, "slot")?.let { s -> ", frequency slot $s" } ?: ""))) }
            if (setting(i, "freq") != null || setting(i, "offset") != null)
                add(Check(Level.WARN, "Frequency changed by hand", "Override or offset set; radios on the default frequency won't hear this one."))
            if (setting(i, "tx") == "no") add(Check(Level.WARN, "Transmit is off", "The radio listens only: pings, tests and chat won't go out."))
            setting(i, "hops")?.toIntOrNull()?.let { h ->
                if (h > 4) add(Check(Level.WARN, "Hop limit $h", "More than 4 hops makes every message repeat further and fills the channel."))
            }
        }
        val s = i.stats
        if (s.logged == 0) add(Check(Level.INFO, "Nothing logged yet", "No receptions in this session so far."))
        else {
            val posShare = s.withPosition * 100 / s.logged
            add(if (posShare < 50) Check(Level.WARN, "Many receptions without a position",
                "$posShare % of ${s.logged} receptions have a position. Check that location is on and the GPS has a clear sky.")
                else Check(Level.OK, "Logging", "${s.logged} receptions, $posShare % with a position"))
            val encShare = s.encrypted * 100 / s.logged
            if (encShare >= 30) add(Check(Level.INFO, "Many packets the radio couldn't read",
                "$encShare % were on a channel this radio has no key for. They still count for coverage."))
            if (s.queuedLate > 0) add(Check(Level.INFO, "Packets that arrived late", "${s.queuedLate} came through the radio's queue after a delay and carry no position."))
        }
        if (s.rejectedFixes > 0) add(Check(Level.WARN, "GPS fixes refused", "${s.rejectedFixes} fixes had a time in the future or impossible values. Check the phone or PC clock."))
        add(if (i.gpsHasFix) Check(Level.OK, "Position", i.gpsLine ?: "Has a fix")
            else Check(Level.WARN, "No position right now", i.gpsLine ?: "No GPS fix: receptions won't go on the map."))
        when {
            i.noiseFloorDbm != null -> add(when {
                i.noiseFloorDbm > -95 -> Check(Level.WARN, "Noisy here: ${i.noiseFloorDbm} dBm", "The radio hears a lot of background. Weak nodes will be harder to hear; look for nearby electronics.")
                else -> Check(Level.OK, "Noise floor ${i.noiseFloorDbm} dBm", "Quiet enough for weak signals.")
            })
            i.noiseSupported == false -> add(Check(Level.INFO, "Noise floor not available", "This radio's firmware doesn't report it."))
        }
        if (i.connected) {
            add(if (i.nodesKnown == 0) Check(Level.WARN, "No other nodes known", "The radio hasn't heard anyone yet. Give it a few minutes, or check preset and region match your mesh.")
                else Check(Level.OK, "Nodes around", "${i.nodesKnown} known, ${i.nodesHeardLastHour} heard in the last hour"))
            if (i.fleetProblems > 0 || i.fleetWatch > 0)
                add(Check(if (i.fleetProblems > 0) Level.WARN else Level.INFO, "Repeaters to look at",
                    "${i.fleetProblems} need a look and ${i.fleetWatch} to keep an eye on, in Fleet health."))
        }
    }

    private val nodeId = Regex("![0-9a-fA-F]{6,8}")
    private val coord = Regex("-?\\d{1,3}\\.\\d{4,}")

    /** Removes anything that looks like a position, and node IDs unless [keepIds]. */
    fun scrub(line: String, keepIds: Boolean): String = coord.replace(if (keepIds) line else nodeId.replace(line, "!(id)"), "(position)")

    fun report(i: Input, includeIds: Boolean): String = buildString {
        val c = checks(i)
        appendLine("MeshSurvey diagnostics report")
        appendLine("${i.app} on ${i.platform} · ${i.time}")
        val bad = c.count { it.level == Level.BAD }; val warn = c.count { it.level == Level.WARN }
        appendLine(when { bad > 0 -> "$bad problem${if (bad == 1) "" else "s"}, $warn to check"; warn > 0 -> "$warn to check"; else -> "Nothing wrong found" })
        appendLine()
        appendLine("CHECKS")
        c.forEach { appendLine("[${it.level.tag}] ${it.title}: ${scrub(it.detail, includeIds)}") }
        if (i.settings.isNotEmpty()) {
            appendLine()
            appendLine("RADIO SETTINGS")
            i.settings.filter { includeIds || it.key != "name" }.forEach { appendLine("${it.label}: ${scrub(it.value, includeIds)}") }
        }
        appendLine()
        appendLine("LOGGING")
        val s = i.stats
        appendLine("Receptions ${s.logged}, with position ${s.withPosition}, unreadable ${s.encrypted}, late ${s.queuedLate}, " +
            "own skipped ${s.skippedOwn}, internet skipped ${s.skippedMqtt}, fixes refused ${s.rejectedFixes}")
        if (i.events.isNotEmpty()) {
            appendLine()
            appendLine("RECENT EVENTS (newest last)")
            i.events.takeLast(30).forEach { appendLine(scrub(it, includeIds)) }
        }
        appendLine()
        appendLine(if (includeIds) "Node names and IDs included. No positions or keys." else "No positions, keys, node names or IDs.")
    }

    /** A made-up check-up for the demo and screenshots. */
    fun demo(time: String) = Input(
        app = "MeshSurvey Toolkit pre-alpha", platform = "Android", time = time, connected = true, radioState = "READY",
        hardware = "Heltec V3", link = "Bluetooth",
        settings = listOf(RadioSnapshot.Field("protocol", "Firmware family", "Meshtastic"), RadioSnapshot.Field("firmware", "Firmware", "2.6.11"),
            RadioSnapshot.Field("region", "Region", "US"), RadioSnapshot.Field("preset", "Preset", "LONG_FAST"),
            RadioSnapshot.Field("slot", "Frequency slot", "20"), RadioSnapshot.Field("power", "Transmit power setting", "firmware default"),
            RadioSnapshot.Field("tx", "Transmit allowed", "yes"), RadioSnapshot.Field("hops", "Hop limit", "6"),
            RadioSnapshot.Field("name", "Advertised name", "Demo Rover")),
        stats = LoggerStats(logged = 412, withPosition = 160, encrypted = 140, queuedLate = 6, skippedOwn = 30, skippedMqtt = 12),
        gpsLine = "Phone GPS, ±6 m", gpsHasFix = true, noiseSupported = true, noiseFloorDbm = -91,
        nodesKnown = 23, nodesHeardLastHour = 9, fleetProblems = 1, fleetWatch = 2,
        events = listOf("Radio ready (LONG_FAST); logging session 3f9a21 started", "GPS fix lost for 40 s", "Node !0d000002 not heard for 9 h",
            "Noise floor -91 dBm (baseline -104)"),
    )
}
