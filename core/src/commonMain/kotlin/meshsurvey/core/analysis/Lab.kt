package meshsurvey.core.analysis

import meshsurvey.core.map.Grid
import meshsurvey.core.model.Observation
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.radio.Presets
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The "Lab": analyses that answer what-changed / how-much-headroom / how-sure questions from data already logged.
 * Every function is passive (reads logs only) and returns a [ResultCard] that states its denominators and limits.
 */
object Lab {
    private fun f1(v: Double) = ((v * 10).roundToInt() / 10.0).let { if (it > 0) "+$it" else "$it" }
    private const val SQUARE_M = 36.7

    fun distM(a: Double, b: Double, c: Double, d: Double): Double {
        val y = (c - a) * 111_320.0
        val x = (d - b) * 111_320.0 * cos((a + c) / 2 * PI / 180)
        return sqrt(x * x + y * y)
    }

    // ---------------------------------------------------------------- 1. before / after
    /**
     * Same route (or area) before and after a change. The signal difference is the *matched* one (same place and same
     * sender, from [EquipmentCompare], with a 95 % interval); squares heard only before or only after are counted separately.
     */
    fun beforeAfter(before: MeasurementGroup, after: MeasurementGroup): ResultCard {
        val c = EquipmentCompare.compare(after, before)
        val g = Grid(SQUARE_M)
        fun squares(m: MeasurementGroup) = m.observations.filter { EquipmentCompare.usable(it) }.map { g.key(it.lat!!, it.lon!!) }.toSet()
        val sb = squares(before); val sa = squares(after)
        val d = c.matchedSnrDiffDb; val ci = c.matchedSnrCi95
        val verdict = when {
            !c.sufficient || d == null || ci == null -> Verdict.INCONCLUSIVE
            ci.first > 0 -> Verdict.GOOD
            ci.second < 0 -> Verdict.POOR
            abs(d) < Results.SAME_DB -> Verdict.SAME
            else -> Verdict.INCONCLUSIVE
        }
        val headline = when {
            !c.sufficient || d == null -> "Not enough overlap to compare (${c.strata.size} of ${EquipmentCompare.MIN_STRATA} place-and-sender matches)"
            verdict == Verdict.GOOD -> "After is ${f1(d)} dB better at the same places, from the same senders"
            verdict == Verdict.POOR -> "After is ${f1(-d)} dB worse at the same places, from the same senders"
            verdict == Verdict.SAME -> "No meaningful change (${f1(d)} dB)"
            else -> "Possible change of ${f1(d)} dB, not established"
        }
        val facts = listOfNotNull(
            d?.let { "Matched SNR change" to "${f1(it)} dB" + (ci?.let { (lo, hi) -> " (95 % interval ${f1(lo)} to ${f1(hi)})" } ?: "") },
            "Place/sender matches" to "${c.strata.size}",
            "Squares with signal" to "before ${sb.size} · after ${sa.size} · both ${(sb intersect sa).size}",
            "Only after (new coverage?)" to "${(sa - sb).size} squares",
            "Only before (lost?)" to "${(sb - sa).size} squares",
            "Receptions used" to "before ${c.b.usable} · after ${c.a.usable}",
        )
        val caveats = c.limitations + "Squares heard on one run only may simply not have been visited on the other run."
        return ResultCard("Before / after: ${before.label} → ${after.label}", headline, verdict, facts, caveats)
    }

    // ---------------------------------------------------------------- 2. link margin and preset advisor
    /** Lowest SNR at which LoRa still demodulates, per spreading factor (Semtech SX126x datasheet). */
    fun demodLimitDb(sf: Int): Double = when (sf) { 5 -> -2.5; 6 -> -5.0; 7 -> -7.5; 8 -> -10.0; 9 -> -12.5; 10 -> -15.0; 11 -> -17.5; else -> -20.0 }
    /** Margin kept for fading before a preset is suggested. */
    const val FADE_MARGIN_DB = 6.0

    data class Advice(val node: Long, val n: Int, val medianSnr: Double, val marginDb: Double, val fastestOk: String?, val margins: List<Pair<String, Double>>)

    /** Preset numbers in order from fastest (least airtime) to slowest. */
    private val FAST_TO_SLOW = listOf(8, 6, 5, 4, 3, 9, 0, 7)

    /**
     * For each node heard directly (0 hops) at least [minN] times on [currentPreset]: its median SNR, the margin above the
     * decode limit, and the estimated margin on other presets (SNR shifts by the noise-bandwidth ratio; the decode limit by
     * spreading factor). The fastest preset that keeps [FADE_MARGIN_DB] is suggested — an estimate to test, not a guarantee.
     */
    fun advisor(obs: List<Observation>, currentPreset: String, minN: Int = 5): List<Advice> {
        val cur = MeshEnums.presetNumber(currentPreset)?.let { Presets.params(it) } ?: return emptyList()
        return obs.filter { it.preset == currentPreset && it.snr != null && it.hopsAway == 0 }
            .groupBy { it.fromNode }.filter { it.value.size >= minN }
            .map { (node, l) ->
                val med = Stats.median(l.map { it.snr!! })!!
                val margins = FAST_TO_SLOW.mapNotNull { p -> Presets.params(p)?.let { q ->
                    MeshEnums.preset(p) to (med + 10 * log10(cur.bandwidthKHz / q.bandwidthKHz) - demodLimitDb(q.spreadingFactor)) } }
                Advice(node, l.size, med, med - demodLimitDb(cur.spreadingFactor), margins.firstOrNull { it.second >= FADE_MARGIN_DB }?.first, margins)
            }.sortedBy { it.medianSnr }
    }

    fun advisorCard(advice: List<Advice>, currentPreset: String, names: (Long) -> String): ResultCard {
        if (advice.isEmpty()) return ResultCard("Link margin", "No node heard directly often enough on $currentPreset yet", Verdict.INCONCLUSIVE,
            emptyList(), listOf("Needs at least 5 direct (0-hop) receptions from a node on the current preset."))
        val weakest = advice.first()
        val fastestForAll = FAST_TO_SLOW.map { MeshEnums.preset(it) }.firstOrNull { p -> advice.all { a -> (a.margins.firstOrNull { it.first == p }?.second ?: -99.0) >= FADE_MARGIN_DB } }
        val headline = if (fastestForAll != null && fastestForAll != currentPreset)
            "All ${advice.size} direct links keep ≥ ${FADE_MARGIN_DB.toInt()} dB margin even on $fastestForAll (estimate)"
            else "Weakest direct link: ${names(weakest.node)} with ${f1(weakest.marginDb)} dB margin on $currentPreset"
        val verdict = when { weakest.marginDb >= 10 -> Verdict.GOOD; weakest.marginDb >= FADE_MARGIN_DB -> Verdict.MIXED; else -> Verdict.POOR }
        val facts = advice.take(12).map { a -> names(a.node) to "SNR ${f1(a.medianSnr)} dB (n=${a.n}) · margin ${f1(a.marginDb)} dB · fastest with margin: ${a.fastestOk ?: "none"}" }
        return ResultCard("Link margin · $currentPreset", headline, verdict, facts,
            listOf("Other presets are estimated from SNR and decode limits; real links also change with interference and collisions. Test before switching a mesh."))
    }

    // ---------------------------------------------------------------- 3. experiment (A / B / A …) with confidence
    data class Segment(val label: String, val fromMs: Long, val toMs: Long)

    /**
     * Alternating runs with one receiver (e.g. antenna A, then B, then A again). Compares B with A on the same senders at the
     * same place ([EquipmentCompare], 95 % bootstrap interval). Alternating guards against slow drift being read as a difference.
     */
    fun experiment(obs: List<Observation>, sessions: List<SurveySession>, segments: List<Segment>): ResultCard {
        fun pick(l: String) = obs.filter { o -> segments.any { it.label == l && o.rxMs in it.fromMs until it.toMs } }
        val a = MeasurementGroup("A", pick("A"), sessions); val b = MeasurementGroup("B", pick("B"), sessions)
        val c = EquipmentCompare.compare(b, a)
        val d = c.matchedSnrDiffDb; val ci = c.matchedSnrCi95
        val runs = segments.joinToString(" → ") { it.label }
        val verdict = when {
            !c.sufficient || d == null || ci == null -> Verdict.INCONCLUSIVE
            ci.first > 0 || ci.second < 0 -> Verdict.GOOD
            abs(d) < Results.SAME_DB -> Verdict.SAME
            else -> Verdict.INCONCLUSIVE
        }
        val headline = when {
            d == null || ci == null || !c.sufficient -> "Not enough matched data yet (${c.strata.size} of ${EquipmentCompare.MIN_STRATA} sender matches)"
            ci.first > 0 -> "B is better than A by ${f1(ci.first)} to ${f1(ci.second)} dB (95 % interval)"
            ci.second < 0 -> "A is better than B by ${f1(-ci.second)} to ${f1(-ci.first)} dB (95 % interval)"
            abs(d) < Results.SAME_DB -> "No difference found between A and B (${f1(d)} dB)"
            else -> "Difference of ${f1(d)} dB is within the noise (${f1(ci.first)} to ${f1(ci.second)} dB)"
        }
        val alternated = segments.map { it.label }.zipWithNext().count { (x, y) -> x != y }
        val caveats = c.limitations + buildList {
            if (alternated < 2) add("Run at least A → B → A so a slow change (weather, traffic, a sender moving) isn't mistaken for the difference.")
        }
        return ResultCard("Experiment · $runs", headline, verdict, listOfNotNull(
            "Receptions" to "A ${c.b.usable} · B ${c.a.usable}", "Matched senders/places" to "${c.strata.size}",
            d?.let { "B − A (matched)" to "${f1(it)} dB" }, c.naiveSnrDiffDb?.let { "Unmatched difference (reference only)" to "${f1(it)} dB" }), caveats)
    }

    // ---------------------------------------------------------------- 4. antenna pattern
    data class Sector(val fromDeg: Int, val n: Int, val medianSnr: Double?, val normalizedDb: Double?)

    /**
     * How one fixed node is heard around it: receptions of [node]'s packets are grouped by the bearing from the node to the
     * receiver (12 × 30°). [Sector.normalizedDb] removes free-space distance loss (relative to 1 km) so near and far points compare.
     */
    fun antennaPattern(obs: List<Observation>, node: Long, nodeLat: Double, nodeLon: Double): List<Sector> {
        val pts = obs.filter { it.fromNode == node && it.snr != null && it.lat != null && it.lon != null && it.hopsAway == 0 }
            .mapNotNull { o ->
                val d = distM(nodeLat, nodeLon, o.lat!!, o.lon!!)
                if (d < 30) return@mapNotNull null
                val brg = (atan2((o.lon!! - nodeLon) * cos(nodeLat * PI / 180), o.lat!! - nodeLat) * 180 / PI + 360) % 360
                Triple(brg, o.snr!!, o.snr!! + 20 * log10(d / 1000.0))
            }
        return (0 until 12).map { i ->
            val inS = pts.filter { it.first >= i * 30 && it.first < (i + 1) * 30 }
            Sector(i * 30, inS.size, Stats.median(inS.map { it.second }), Stats.median(inS.map { it.third }))
        }
    }

    // ---------------------------------------------------------------- 5. site scout
    data class Stop(val lat: Double, val lon: Double, val fromMs: Long, val toMs: Long, val receptions: Int, val nodes: Int, val medianSnr: Double?)

    /** Places where the receiver stayed ≥ [minStayMs] within [radiusM] (from the track), with what was heard there. */
    fun scoutStops(track: List<TrackPoint>, obs: List<Observation>, minStayMs: Long = 3 * 60_000L, radiusM: Double = 50.0): List<Stop> {
        val t = track.sortedBy { it.ms }
        val out = ArrayList<Stop>()
        var i = 0
        while (i < t.size) {
            var j = i
            while (j + 1 < t.size && distM(t[i].lat, t[i].lon, t[j + 1].lat, t[j + 1].lon) <= radiusM) j++
            if (t[j].ms - t[i].ms >= minStayMs) {
                val here = obs.filter { it.rxMs in t[i].ms..t[j].ms && (it.snr != null || it.rssi != null) }
                out += Stop(t[i].lat, t[i].lon, t[i].ms, t[j].ms, here.size, here.map { it.fromNode }.toSet().size, Stats.median(here.mapNotNull { it.snr }))
                i = j + 1
            } else i++
        }
        return out
    }

    fun scoutCard(stops: List<Stop>, label: (Stop) -> String): ResultCard {
        if (stops.isEmpty()) return ResultCard("Site scout", "No stops of 3 minutes or more found", Verdict.INCONCLUSIVE, emptyList(),
            listOf("Stand still for a few minutes at each candidate site while logging."))
        val ranked = stops.sortedWith(compareByDescending<Stop> { it.nodes }.thenByDescending { it.medianSnr ?: -99.0 })
        val best = ranked.first()
        return ResultCard("Site scout · ${stops.size} sites", "Best site: ${label(best)} — ${best.nodes} nodes heard, median SNR ${best.medianSnr?.let(::f1) ?: "?"} dB",
            if (stops.size >= 2) Verdict.GOOD else Verdict.INCONCLUSIVE,
            ranked.take(10).map { s -> label(s) to "${s.nodes} nodes · ${s.receptions} receptions · median SNR ${s.medianSnr?.let(::f1) ?: "?"} dB · ${(s.toMs - s.fromMs) / 60_000} min" },
            listOf("Ranked by nodes heard, then signal. Longer stays hear more nodes: compare sites with similar stay times.",
                "Hearing a node is not the same as being heard by it (transmit power and antennas differ)."))
    }

    // ---------------------------------------------------------------- 6. mesh doctor
    /** Passive checks on what this receiver heard in [hours]: chatty nodes, large hop limits, frequent position broadcasts. */
    fun doctor(obs: List<Observation>, hours: Double, names: (Long) -> String): ResultCard {
        if (obs.size < 30 || hours <= 0) return ResultCard("Mesh doctor", "Listen longer for a diagnosis (${obs.size} packets so far)", Verdict.INCONCLUSIVE, emptyList())
        val facts = ArrayList<Pair<String, String>>()
        obs.groupBy { it.fromNode }.forEach { (n, l) ->
            val rate = l.size / hours
            if (rate > 60) facts += names(n) to "${rate.roundToInt()} packets/hour heard — unusually chatty (telemetry/position intervals?)"
            val pos = l.count { it.type.name == "POSITION" } / hours
            if (pos > 12) facts += names(n) to "position ${pos.roundToInt()}×/hour — more often than most meshes need"
            val hs = l.mapNotNull { it.hopStart }.maxOrNull()
            if (hs != null && hs >= 5) facts += names(n) to "sends with hop limit $hs — floods further than the default 3"
        }
        // Only packets with a known hop count can say whether they were relayed (MeshCore direct routes and old firmware report none).
        val known = obs.filter { it.hopsAway != null }
        val relayed = known.count { it.hopsAway!! > 0 }
        facts += "Relayed share" to if (known.isEmpty()) "unknown: none of the ${obs.size} packets reported a hop count"
            else "${(relayed * 100.0 / known.size).roundToInt()} % of ${known.size} packets with a known hop count arrived through relays" +
                (if (known.size < obs.size) " (${obs.size - known.size} more had none)" else "")
        val problems = facts.size - 1
        return ResultCard("Mesh doctor · last ${hours.roundToInt()} h", if (problems == 0) "Nothing unusual heard" else "$problems possible issue${if (problems == 1) "" else "s"} found",
            if (problems == 0) Verdict.GOOD else Verdict.MIXED, facts,
            listOf("Only what this receiver heard: nodes out of its range are not checked.", "Rates count packets heard, including relayed copies the firmware didn't drop."))
    }

    // ---------------------------------------------------------------- 7. firmware / protocol / preset groups
    enum class GroupBy(val label: String) { FIRMWARE("Firmware"), PROTOCOL("Protocol"), PRESET("Preset"), RECEIVER("Receiver") }

    fun groupKey(s: SurveySession, by: GroupBy): String? = when (by) {
        GroupBy.FIRMWARE -> s.firmware; GroupBy.PROTOCOL -> s.protocol; GroupBy.PRESET -> s.preset; GroupBy.RECEIVER -> s.receiverNode?.let(MeshEnums::nodeId)
    }

    fun groups(sessions: List<SurveySession>, obs: List<Observation>, by: GroupBy): Map<String, MeasurementGroup> =
        sessions.groupBy { groupKey(it, by) }.filterKeys { it != null }.mapKeys { it.key!! }.mapValues { (k, ss) ->
            val ids = ss.map { it.id }.toSet()
            MeasurementGroup(k, obs.filter { it.sessionId in ids }, ss)
        }

    // ---------------------------------------------------------------- 8. shareable report
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** A self-contained HTML page (no scripts, no external files) with the given results and how they were measured. */
    fun reportHtml(title: String, generated: String, appVersion: String, cards: List<ResultCard>): String = buildString {
        append("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        append("<title>${esc(title)}</title><style>body{font-family:system-ui,sans-serif;background:#0f1211;color:#e8e4dc;max-width:820px;margin:auto;padding:16px}")
        append("h1{color:#d4b483}.card{background:#1d1f1b;border-radius:10px;padding:12px 16px;margin:12px 0}.v{float:right;padding:2px 8px;border-radius:4px;font-size:12px;font-weight:bold}")
        append(".GOOD{background:#2e7d32}.MIXED{background:#a14a00}.POOR{background:#c62828}.SAME,.INCONCLUSIVE{background:#5f6368}td{padding:2px 10px 2px 0;vertical-align:top}")
        append("td:first-child{color:#bdb6a8;white-space:nowrap}.c{color:#bdb6a8;font-size:13px}small{color:#8c8577}</style></head><body>")
        append("<h1>${esc(title)}</h1><small>Generated ${esc(generated)} with ${esc(meshsurvey.core.toolkit.BuildVariant.productName())} ${esc(appVersion)}. Passive measurements unless a card says otherwise; ")
        append("each figure states how many measurements it rests on.</small>")
        cards.forEach { c ->
            append("<div class=\"card\"><span class=\"v ${c.verdict.name}\">${esc(c.verdict.label)}</span><div class=\"c\">${esc(c.title)}</div>")
            append("<h3>${esc(c.headline)}</h3><table>")
            c.facts.forEach { (k, v) -> append("<tr><td>${esc(k)}</td><td>${esc(v)}</td></tr>") }
            append("</table>")
            c.caveats.forEach { append("<p class=\"c\">• ${esc(it)}</p>") }
            append("</div>")
        }
        append("</body></html>")
    }
}
