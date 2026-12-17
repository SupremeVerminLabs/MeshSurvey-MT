package meshsurvey.core.toolkit

import meshsurvey.core.proto.MeshEnums

/**
 * "Want AI to look it over?": one block of text the user can read, edit and paste into any AI assistant. It says what
 * hardware they have, what the app found, which readings look odd and why, and asks for a plain explanation. Nothing is
 * sent by the app. Positions, keys and message text are never in it; node IDs only when the user switches them on.
 */
object AiLookOver {
    data class Odd(val title: String, val detail: String)

    data class Input(
        /** One line per radio, e.g. "RAK4631, Meshtastic 2.6.11, LONG_FAST, US, Bluetooth". */
        val hardware: List<String>,
        /** The user's own words on what they were doing (blank when they wrote nothing). */
        val note: String = "",
        val points: List<LiveSignal.Point>,
        val windowLabel: String,
        /** The diagnostics report text, already scrubbed by [Diagnostics.report]. */
        val diagnostics: String? = null,
    )

    /** Readings worth a second look, each with a short reason in plain words. Most telling first. */
    fun oddReadings(points: List<LiveSignal.Point>): List<Odd> = buildList {
        val rssi = points.mapNotNull { it.rssi }
        val snr = points.mapNotNull { it.snr }
        if (rssi.size >= 10) {
            val (v, n) = rssi.groupingBy { it }.eachCount().maxBy { it.value }
            if (n * 10 >= rssi.size * 8) add(Odd("RSSI stuck at $v dBm",
                "$n of ${rssi.size} packets show exactly the same RSSI. Real signals move around, so the radio or its firmware may not be reporting RSSI properly."))
        }
        if (points.size >= 10 && snr.isEmpty()) add(Odd("No SNR reported", "None of ${points.size} packets carried an SNR value."))
        val noisy = points.count { (it.rssi ?: -999) >= -90 && (it.snr ?: 99.0) <= -5 }
        if (noisy >= 3 && noisy * 5 >= points.size) add(Odd("Strong signal but poor SNR on $noisy packets",
            "RSSI was -90 dBm or stronger while SNR was -5 dB or worse. That usually means noise near the radio (electronics, chargers, " +
                "a nearby transmitter) or a very close node overloading the receiver."))
        val clean = points.count { (it.rssi ?: 0) <= -125 && (it.snr ?: -99.0) >= 5 }
        if (clean >= 3) add(Odd("Very weak RSSI with good SNR on $clean packets",
            "RSSI was -125 dBm or weaker but SNR was +5 dB or better. A very quiet site can do this, or the RSSI reading may be offset."))
        val edge = snr.count { it < -15 }
        if (snr.size >= 10 && edge * 10 >= snr.size * 3) add(Odd("Many packets near the edge of decoding",
            "$edge of ${snr.size} packets had SNR below -15 dB, close to the weakest a long-range preset can still decode. A small loss " +
                "(antenna, cable, placement) would lose them."))
        if (points.size >= 20) {
            val direct = points.count { it.direct }
            if (direct * 5 < points.size) add(Odd("Most packets came through repeaters",
                "Only $direct of ${points.size} were heard directly; the rest were relayed. Nearby nodes may be out of direct reach."))
        }
        if (points.size >= 10) {
            val t = points.map { it.tMs }.sorted()
            val gap = t.zipWithNext { a, b -> b - a }.maxOrNull() ?: 0
            if (gap > 10 * 60_000L) add(Odd("A ${gap / 60_000} minute gap with nothing heard",
                "The radio heard nothing for ${gap / 60_000} minutes in a row. It may have dropped its connection, gone out of range, or the area went quiet."))
        }
    }

    /** The busiest senders: label, packets, median SNR. Labels are node IDs only when [includeIds]; otherwise Node 1, 2, ... */
    fun busiest(points: List<LiveSignal.Point>, includeIds: Boolean, limit: Int = 5): List<Triple<String, Int, Double?>> =
        points.groupBy { it.from }.entries.sortedByDescending { it.value.size }.take(limit).mapIndexed { i, (from, ps) ->
            val s = ps.mapNotNull { it.snr }.sorted()
            Triple(if (includeIds) MeshEnums.nodeId(from) else "Node ${i + 1}", ps.size, s.getOrNull(s.size / 2))
        }

    private fun f1(v: Double?) = v?.let { if (kotlin.math.abs(it) >= 20) "${kotlin.math.round(it).toInt()}" else "${kotlin.math.round(it * 10) / 10}" } ?: "?"

    /** The whole text to paste. [includeIds] off leaves node IDs out of every line, the diagnostics included. */
    fun prompt(i: Input, includeIds: Boolean): String = buildString {
        appendLine("I use MeshSurvey, an app that maps where my LoRa mesh radios (Meshtastic or MeshCore) can hear each other. " +
            "Please look over what it found and explain it to me in plain words. I am not an RF expert.")
        appendLine()
        appendLine("MY HARDWARE")
        if (i.hardware.isEmpty()) appendLine("- No radio connected right now.") else i.hardware.forEach { appendLine("- " + Diagnostics.scrub(it, includeIds)) }
        if (i.note.isNotBlank()) {
            appendLine()
            appendLine("WHAT I WAS DOING")
            appendLine(i.note.trim())
        }
        appendLine()
        appendLine("WHAT THE APP FOUND (${i.windowLabel})")
        val p = i.points
        if (p.isEmpty()) appendLine("- No packets heard.")
        else {
            val senders = p.map { it.from }.distinct().size
            appendLine("- ${p.size} packets from $senders node${if (senders == 1) "" else "s"}, ${p.count { it.direct } * 100 / p.size} % heard directly (not relayed)")
            val s = LiveSignal.summary(p, LiveSignal.Measure.SNR); val r = LiveSignal.summary(p, LiveSignal.Measure.RSSI)
            if (s.median != null) appendLine("- SNR: median ${f1(s.median)} dB, best ${f1(s.best)}, weakest ${f1(s.worst)}")
            if (r.median != null) appendLine("- RSSI: median ${f1(r.median)} dBm, best ${f1(r.best)}, weakest ${f1(r.worst)}")
            val radios = LiveSignal.radios(p)
            if (radios.size > 1) radios.forEach { name ->
                val q = p.filter { it.radio == name }
                appendLine("- $name heard ${q.size}, median SNR ${f1(LiveSignal.summary(q, LiveSignal.Measure.SNR).median)} dB")
            }
            appendLine("- Busiest senders: " + busiest(p, includeIds).joinToString("; ") { (l, n, m) -> "$l $n packets, median SNR ${f1(m)} dB" })
        }
        val odd = oddReadings(p)
        appendLine()
        appendLine("READINGS THAT LOOK ODD")
        if (odd.isEmpty()) appendLine("- None flagged by the app.") else odd.forEach { appendLine("- ${it.title}: ${it.detail}") }
        i.diagnostics?.takeIf { it.isNotBlank() }?.let {
            appendLine()
            appendLine("THE APP'S CHECK-UP")
            it.lines().drop(1).filter { l -> l.isNotBlank() }.forEach { l -> appendLine(Diagnostics.scrub(l, includeIds)) }
        }
        appendLine()
        appendLine("PLEASE")
        appendLine("1. Explain what these numbers mean for my coverage, in plain words.")
        appendLine("2. For each odd reading, give the likely causes, most likely first, and how I can check each one.")
        appendLine("3. Suggest the one or two changes most likely to help (antenna, placement or settings) and what I would see if they worked.")
        appendLine("4. Say if anything looks like a problem with the app's readings rather than with the radio.")
        appendLine()
        append("(Exact positions, keys and message text are left out on purpose" + if (includeIds) ".)" else ", and so are node IDs.)")
    }
}
