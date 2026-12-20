package meshsurvey.core.external

import meshsurvey.core.store.SqlStore
import meshsurvey.core.util.Sha256

/**
 * Reads the user's own APRS station log: the CSV file Dire Wolf writes with -l / -L / LOGDIR (first line names the fields:
 * chan, utime, isotime, source, heard, level, error, dti, name, symbol, latitude, longitude, ...). Columns are found by their
 * header names, so older and newer Dire Wolf versions both read. Nothing is fetched and no APRS-IS connection is made.
 *
 * What counts as what:
 *  - A packet the station decoded over the air is a LOCAL_RADIO observation of the station it heard ("heard": the source,
 *    or the digipeater that repeated it). Hops are 0 when the source itself was heard, unknown (empty) when a digipeater was.
 *  - Third-party traffic (data type "}") reached the air through an internet gateway: it is kept as an INTERNET_REPORT, never
 *    a local RF hit of the original station.
 *  - Lines in APRS-IS form (a TNC2 path with TCPIP or a q-construct) are internet reports; they are counted and not imported.
 *  - The same packet heard again within [DUPE_MS] (directly and through a digipeater, or two digipeaters) is one event with
 *    one observation per copy. A position the same station already reported earlier is marked as a repeat with its first time,
 *    so a map can show how old the position really is.
 *  - Object and item reports place the named object, not the station that sent them.
 * Signal values: Dire Wolf logs an audio level, not RSSI or SNR, so those stay empty and the level goes in the detail.
 */
object AprsImport {
    const val TECHNOLOGY = "aprs"
    const val DUPE_MS = 30_000L

    data class Packet(
        val line: Int, val timeMs: Long?, val channel: String?, val source: String, val heard: String?, val level: String?,
        val dti: String?, val name: String?, val lat: Double?, val lon: Double?, val comment: String?,
    ) {
        val thirdParty: Boolean get() = dti == "}"
        val isObject: Boolean get() = dti == ";" || dti == ")"
        /** Who the reported position belongs to: the object or item, otherwise the sending station. */
        val subject: String get() = if (isObject && !name.isNullOrBlank()) name else source
    }

    data class Parsed(val packets: List<Packet>, val internetLines: Int, val unreadable: Int, val noHeader: Boolean)

    data class Result(val events: Int, val observations: Int, val alreadyHad: Int, val internetReports: Int, val internetLinesSkipped: Int,
                      val repeats: Int, val unreadable: Int, val noHeader: Boolean) {
        val message: String get() = buildString {
            if (noHeader) { append("Not a Dire Wolf log: the first line should name the columns (chan, utime, isotime, source, heard…)"); return@buildString }
            if (events == 0 && alreadyHad == 0) append("No APRS packets found")
            else append("Imported $events packets as $observations receptions")
            if (internetReports > 0) append(", $internetReports came through an internet gateway and are kept as internet reports")
            if (repeats > 0) append(", $repeats repeat an earlier position")
            if (alreadyHad > 0) append(", $alreadyHad receptions were already here")
            if (internetLinesSkipped > 0) append(", $internetLinesSkipped APRS-IS lines skipped (internet, not heard on air)")
            if (unreadable > 0) append(", $unreadable lines could not be read")
        }
    }

    private val tnc2Internet = Regex("""^[A-Z0-9-]{1,9}>[^:]*\b(TCPIP\*?|TCPXX\*?|qA[A-Za-z])\b[^:]*:""")

    fun parse(text: String): Parsed {
        val lines = text.lineSequence().toList()
        val headerAt = lines.indexOfFirst { it.isNotBlank() }
        if (headerAt < 0) return Parsed(emptyList(), 0, 0, noHeader = false)
        val header = splitCsv(lines[headerAt]).map { it.trim().lowercase() }
        val col = header.withIndex().associate { (i, n) -> n to i }
        val internet = lines.count { tnc2Internet.containsMatchIn(it) }
        if ("source" !in col || ("isotime" !in col && "utime" !in col)) return Parsed(emptyList(), internet, 0, noHeader = internet == 0)
        var bad = 0
        val out = ArrayList<Packet>()
        for (i in headerAt + 1 until lines.size) {
            val l = lines[i]; if (l.isBlank()) continue
            val f = splitCsv(l)
            fun v(name: String) = col[name]?.let { f.getOrNull(it) }?.trim()?.takeIf { it.isNotEmpty() }
            val source = v("source")?.uppercase()
            val time = v("utime")?.toLongOrNull()?.times(1000) ?: IsoTime.parseMs(v("isotime"))
            if (source == null || time == null) { bad++; continue }
            val lat = v("latitude")?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
            val lon = v("longitude")?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
            val hasPos = lat != null && lon != null
            out += Packet(i + 1, time, v("chan"), source, v("heard")?.uppercase(), v("level"), v("dti"), v("name"),
                if (hasPos) lat else null, if (hasPos) lon else null, v("comment"))
        }
        return Parsed(out, internet, bad, noHeader = false)
    }

    /** Rows for [packets], in file order, with duplicates folded into events and repeated positions marked. */
    fun observations(packets: List<Packet>, importSha: String, station: String = "your station"): List<ExternalObservation> {
        val sorted = packets.sortedBy { it.timeMs }
        val firstAt = HashMap<String, Long>()                // "subject|lat|lon" -> first time that position was reported
        val recent = HashMap<String, Pair<Long, String>>()  // packet signature -> (time, event id) for folding dupes
        return sorted.map { p ->
            val t = p.timeMs!!
            val sig = listOf(p.source, p.dti, p.name, p.lat, p.lon, p.comment).joinToString("|")
            val prev = recent[sig]
            val eventId = if (prev != null && t - prev.first <= DUPE_MS) prev.second
                else "aprs:${p.source}:$t:${Sha256.hex(sig.encodeToByteArray()).take(12)}"
            if (prev == null || t - prev.first > DUPE_MS) recent[sig] = t to eventId
            val posKey = if (p.lat != null) "${p.subject}|${p.lat}|${p.lon}" else null
            val first = posKey?.let { k -> firstAt.getOrPut(k) { t } }
            val repeat = first != null && t - first > DUPE_MS
            val heardDirect = p.heard == null || p.heard == p.source
            ExternalObservation(
                id = "$eventId:${p.heard ?: "?"}:${p.channel ?: "?"}:$t",
                technology = TECHNOLOGY, transport = "file",
                provenance = if (p.thirdParty) Provenance.INTERNET_REPORT else Provenance.LOCAL_RADIO,
                measurement = if (p.lat != null) (if (p.isObject) "aprs_object_position" else "aprs_position") else "aprs_packet",
                eventId = eventId, identityNamespace = "callsign", identity = p.subject,
                observer = "$station" + (p.channel?.let { " · channel $it" } ?: ""),
                sourceMs = t, receiveMs = t, timeUncertaintyMs = null,
                lat = p.lat, lon = p.lon, positionSource = if (p.lat != null) "reported in the packet" else null,
                observerLat = null, observerLon = null, rssi = null, snr = null,
                hops = if (p.thirdParty) null else if (heardDirect) 0 else null,
                detail = listOfNotNull(
                    if (!heardDirect) "heard through ${p.heard}" else null,
                    if (p.isObject) "sent by ${p.source}" else null,
                    if (p.thirdParty) "came through an internet gateway" else null,
                    if (repeat) "repeats a position first reported at ${first}" else null,
                    p.level?.let { "audio level $it" },
                    p.comment?.take(80),
                ).joinToString(" · ").ifEmpty { null },
                importSha = importSha,
            )
        }
    }

    fun import(text: String, store: SqlStore): Result {
        val p = parse(text)
        val sha = Sha256.hex(text.encodeToByteArray())
        val rows = observations(p.packets, sha)
        val added = store.insertExternal(rows)
        val addedRows = rows.filter { it.id in added }
        return Result(addedRows.map { it.eventId }.distinct().size, added.size, rows.size - added.size,
            addedRows.count { it.provenance == Provenance.INTERNET_REPORT }, p.internetLines,
            addedRows.count { it.detail?.contains("repeats a position") == true }, p.unreadable, p.noHeader)
    }

    /** First time stamp named in a repeat note, for showing a position's real age. */
    fun firstReportedMs(o: ExternalObservation): Long? =
        o.detail?.let { Regex("""repeats a position first reported at (\d+)""").find(it)?.groupValues?.get(1)?.toLongOrNull() }

    /** One CSV line: commas split, double quotes group, "" inside quotes is a quote. */
    fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>(); val cur = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                q && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                c == '"' -> q = !q
                c == ',' && !q -> { out += cur.toString(); cur.clear() }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString()
        return out
    }
}
