package meshsurvey.core.export

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import meshsurvey.core.model.DeliveryMode
import meshsurvey.core.model.Participation
import meshsurvey.core.model.ImportRecord
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.TestMode
import meshsurvey.core.model.TestRole
import meshsurvey.core.model.TestRx
import meshsurvey.core.model.TestSession
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.model.TxStatus
import meshsurvey.core.proto.BROADCAST
import meshsurvey.core.probe.ProbeResult
import meshsurvey.core.proto.MeshEnums
import meshsurvey.core.store.SqlStore
import meshsurvey.core.util.Sha256

object Csv {
    private fun esc(v: Any?): String {
        val s = v?.toString() ?: ""
        return if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }
    private fun row(vararg v: Any?) = v.joinToString(",") { esc(it) } + "\n"
    private fun node(n: Long?) = n?.let { if (it == BROADCAST) "^all" else MeshEnums.nodeId(it) }

    fun observations(list: List<Observation>): String = buildString {
        append(row("rx_ms", "session_id", "receiver", "lat", "lon", "gps_accuracy_m", "fix_age_ms", "rssi", "snr", "packet_id",
            "from", "to", "channel", "portnum", "type", "status", "hop_start", "hop_limit", "hops_away", "relay_byte",
            "payload_len", "preset", "region", "frequency_mhz", "frequency_source", "node_rx_time", "summary", "source", "origin_device",
            "fix_source", "position_age_ms", "confidence", "confidence_reasons", "protocol", "heard_id"))
        for (o in list) {
            val c = meshsurvey.core.quality.ConfidenceRules.classify(o)
            append(row(o.rxMs, o.sessionId, node(o.receiverNode), o.lat, o.lon, o.accuracyM, o.fixAgeMs, o.rssi, o.snr,
                o.packetId, node(o.fromNode), node(o.toNode), o.channel, o.portnum, o.type, o.status, o.hopStart, o.hopLimit, o.hopsAway,
                o.relayByte?.let { it.toString(16).padStart(2, '0') }, o.payloadLen, o.preset, o.region, o.frequencyMhz, o.frequencySource, o.nodeRxTime,
                o.summary, o.source, o.originDevice, o.fixSource, o.positionAgeMs, c.cls.name, c.reasons.joinToString("; "), o.protocol, o.heardId))
        }
    }

    fun tests(tx: List<TestTx>): String = buildString {
        append(row("test_session_id", "seq", "sent_ms", "packet_id", "from", "to", "lat", "lon", "gps_accuracy_m", "fix_age_ms",
            "want_ack", "delivery_mode", "hop_limit", "preset", "frequency_mhz", "frequency_source", "airtime_ms_per_tx",
            "status", "status_ms", "routing_error", "source", "origin_device"))
        for (t in tx) append(row(t.testSessionId, t.seq, t.sentMs, t.packetId, node(t.fromNode), node(t.toNode), t.lat, t.lon,
            t.accuracyM, t.fixAgeMs, t.wantAck, t.deliveryMode, t.hopLimit, t.preset, t.frequencyMhz, t.frequencySource,
            t.airtimeMs?.let { kotlin.math.round(it * 10) / 10 }, t.status, t.statusMs, t.routingError, t.source, t.originDevice))
    }

    /** Active probes (TX pings, discovery, traces, traceroutes). Kept out of uploads; this is for your own analysis. */
    fun probes(list: List<ProbeResult>): String = buildString {
        append(row("sent_ms", "probe_id", "session_id", "radio_node", "kind", "target", "lat", "lon", "gps_accuracy_m",
            "outcome", "detail", "heard_count", "best_snr", "heard"))
        for (p in list) append(row(p.sentMs, p.id, p.sessionId, node(p.radioNode), p.kind.name, p.target, p.lat, p.lon, p.accuracyM,
            p.outcome.name, p.detail, p.heard.size, p.heard.mapNotNull { it.snr }.maxOrNull(),
            p.heard.joinToString("; ") { h -> listOfNotNull(h.id, h.snr?.let { "snr=$it" }, h.rssi?.let { "rssi=$it" }, h.hops?.let { "hops=$it" },
                h.remoteSnr?.let { "remote_snr=$it" }, if (h.repeated) "repeated" else null).joinToString(" ") }))
    }
}

/** RFC 7946 GeoJSON: reception points, test transmissions, active probes and track lines. */
object GeoJson {
    fun export(obs: List<Observation>, track: List<TrackPoint>, tests: List<TestTx>, probes: List<ProbeResult> = emptyList()): String {
        val fc = buildJsonObject {
            put("type", "FeatureCollection")
            put("features", buildJsonArray {
                for (o in obs) {
                    val lat = o.lat ?: continue; val lon = o.lon ?: continue
                    add(feature(point(lat, lon), buildJsonObject {
                        put("kind", "observation"); put("rx_ms", o.rxMs); put("rssi", o.rssi); put("snr", o.snr)
                        put("from", MeshEnums.nodeId(o.fromNode)); put("type", o.type.name); put("status", o.status.name)
                        put("hops_away", o.hopsAway); put("gps_accuracy_m", o.accuracyM); put("preset", o.preset)
                        put("frequency_mhz", o.frequencyMhz); put("frequency_source", o.frequencySource)
                        put("source", o.source.name); put("measured", o.source != Source.SIMULATED)
                    }))
                }
                for (t in tests) {
                    val lat = t.lat ?: continue; val lon = t.lon ?: continue
                    add(feature(point(lat, lon), buildJsonObject {
                        put("kind", "test_tx"); put("test_session_id", t.testSessionId); put("seq", t.seq)
                        put("sent_ms", t.sentMs); put("status", t.status.name); put("routing_error", t.routingError)
                        put("to", MeshEnums.nodeId(t.toNode)); put("gps_accuracy_m", t.accuracyM); put("source", t.source.name)
                        put("delivery_mode", t.deliveryMode?.name); put("preset", t.preset); put("frequency_mhz", t.frequencyMhz)
                    }))
                }
                for (p in probes) {
                    val lat = p.lat ?: continue; val lon = p.lon ?: continue
                    add(feature(point(lat, lon), buildJsonObject {
                        put("kind", "probe"); put("probe_id", p.id); put("probe_kind", p.kind.name); put("sent_ms", p.sentMs)
                        put("outcome", p.outcome.name); put("detail", p.detail); put("target", p.target)
                        put("heard_count", p.heard.size); put("best_snr", p.heard.mapNotNull { it.snr }.maxOrNull())
                        put("gps_accuracy_m", p.accuracyM); put("session_id", p.sessionId)
                    }))
                }
                track.groupBy { it.sessionId ?: "" }.forEach { (sid, pts) ->
                    if (pts.size < 2) return@forEach
                    add(feature(buildJsonObject {
                        put("type", "LineString")
                        put("coordinates", buildJsonArray { pts.forEach { add(buildJsonArray { add(JsonPrimitive(it.lon)); add(JsonPrimitive(it.lat)) }) } })
                    }, buildJsonObject { put("kind", "track"); put("session_id", sid); put("source", pts.first().source.name) }))
                }
            })
        }
        return fc.toString()
    }

    private fun point(lat: Double, lon: Double) = buildJsonObject {
        put("type", "Point"); put("coordinates", buildJsonArray { add(JsonPrimitive(lon)); add(JsonPrimitive(lat)) })
    }
    private fun feature(geom: JsonObject, props: JsonObject) = buildJsonObject {
        put("type", "Feature"); put("geometry", geom); put("properties", props)
    }
}

data class ImportResult(
    val duplicateFile: Boolean,
    val ownExport: Boolean,
    val originDevice: String?,
    val observations: Int = 0,
    val track: Int = 0,
    val testTx: Int = 0,
    val testRx: Int = 0,
    val windows: Int = 0,
    val skippedRows: Int = 0,
    val error: String? = null,
    /** A dry run: nothing was stored; the counts say what an import would add. */
    val preview: Boolean = false,
    /** Of [skippedRows], the rows already in this database (the rest could not be read). */
    val alreadyHere: Int = 0,
    /** Sessions or tests whose id is already here with different contents; the import keeps the copy already here. */
    val conflicts: List<String> = emptyList(),
) {
    /** One line for a dry-run preview. */
    val previewText: String get() = when {
        error != null -> error
        duplicateFile -> "This file was imported before; importing it again adds nothing."
        else -> "Would add $observations receptions, $track track points, $testTx tests and $testRx test receptions" +
            (if (alreadyHere > 0) "; $alreadyHere rows are already here and would be skipped" else "") +
            (if (skippedRows - alreadyHere > 0) "; ${skippedRows - alreadyHere} rows can't be read" else "") +
            (if (conflicts.isNotEmpty()) ". ${conflicts.size} conflict" + (if (conflicts.size == 1) "" else "s") + " (the copy already here is kept): " +
                conflicts.take(3).joinToString("; ") else "")
    }
}

/** What a redacted bundle leaves out: notes and summaries, equipment descriptions, and every position inside [zones]. */
data class Redaction(val zones: List<meshsurvey.core.community.PrivacyZone>) {
    fun hides(lat: Double?, lon: Double?): Boolean =
        lat != null && lon != null && zones.any { z -> meshsurvey.core.util.Geo.distanceM(lat, lon, z.lat, z.lon) <= z.radiusM }
}

/**
 * Full JSON bundle: the interchange format between devices (e.g. Device B -> Device A)
 * and the backup format. Sources are preserved as recorded; origin_device marks imported rows.
 *
 * Version 3 is written as JSON lines, so neither export nor import holds the whole log in memory: the first line is the
 * header object, then one row per line, `{"t": table, ...fields}`. Bundles of version 1 and 2 (one JSON document) still import.
 */
object Bundle {
    const val FORMAT = "meshsurvey.bundle"
    /** 3: JSON lines. 2: equipment profiles, radio-reported session snapshot, position_age_ms. v1 and v2 bundles still import. */
    const val VERSION = 3
    private const val PAGE = 2_000

    /** The whole bundle as one string (small logs and tests); [write] streams it. */
    fun export(store: SqlStore, originDevice: String, appVersion: String, nowMs: Long, redact: Redaction? = null): String =
        buildString { write(store, originDevice, appVersion, nowMs, redact) { append(it) } }

    /** Writes the bundle to [out] one line at a time (each string ends with a newline). Reads the database a page at a time. */
    fun write(store: SqlStore, originDevice: String, appVersion: String, nowMs: Long, redact: Redaction? = null, out: (String) -> Unit) {
        fun line(o: JsonObject) = out(o.toString() + "\n")
        fun row(table: String, fields: JsonObject) = line(JsonObject(mapOf("t" to JsonPrimitive(table)) + (redact?.let { r -> scrub(fields, r) } ?: fields)))
        line(buildJsonObject {
            put("format", FORMAT); put("version", VERSION); put("layout", "lines"); put("app", appVersion)
            put("exported_ms", nowMs); put("origin_device", originDevice)
            put("contains_simulated", store.containsSimulated())
            put("notes", "Stock Meshtastic firmware suppresses duplicate receptions; each observation is the first copy delivered to the client.")
            if (redact != null) {
                put("redacted", true)
                put("redaction", "No notes, packet summaries or equipment descriptions; positions inside the sender's privacy zones removed " +
                    "(track points inside them left out).")
            }
        })
        // the order older importers used: observations before sessions
        pages({ store.ownObservationsAfter(it, PAGE) }, { it.id }) { row("observations", observation(it)) }
        store.sessions().filter { it.originDevice == null }.forEach { row("sessions", session(it)) }
        // user-entered equipment descriptions referenced by sessions (own profiles only, deleted ones included so references resolve)
        if (redact == null) store.profiles(includeDeleted = true).filter { it.originDevice == null }.forEach { row("equipment_profiles", meshsurvey.core.model.EquipmentCodec.toJson(it)) }
        pages({ store.ownTrackAfter(it, PAGE) }, { it.id }) { if (redact == null || !redact.hides(it.lat, it.lon)) row("track", track(it)) }
        store.clockEvents().forEach { e -> row("clock_events", buildJsonObject {
        put("wall_ms", e.wallMs); put("kind", e.kind.name); put("magnitude_ms", e.magnitudeMs); put("session_id", e.sessionId)
        }) }
        store.windows(null).forEach { w -> row("logging_windows", buildJsonObject { put("start_ms", w.startMs); put("end_ms", w.endMs); put("receiver_node", w.receiverNode) }) }
        store.testSessions().filter { it.originDevice == null }.forEach { row("test_sessions", testSession(it)) }
        pages({ store.ownTestTxAfter(it, PAGE) }, { it.id }) { row("test_tx", testTx(it)) }
        pages({ store.ownTestRxAfter(it, PAGE) }, { it.id }) { row("test_rx", testRx(it)) }
    }

    /** Free text dropped, and any position pair inside a privacy zone removed with its accuracy. */
    private fun scrub(fields: JsonObject, r: Redaction): JsonObject {
        val m = fields.toMutableMap()
        for (k in listOf("notes", "summary")) if (k in m) m[k] = JsonNull
        for ((la, lo) in listOf("lat" to "lon", "sender_lat" to "sender_lon")) {
            val lat = (m[la] as? JsonPrimitive)?.doubleOrNull; val lon = (m[lo] as? JsonPrimitive)?.doubleOrNull
            if (r.hides(lat, lon)) { m[la] = JsonNull; m[lo] = JsonNull; if (la == "lat") { if ("accuracy_m" in m) m["accuracy_m"] = JsonNull } }
        }
        return JsonObject(m)
    }

    private inline fun <T> pages(next: (Long) -> List<T>, id: (T) -> Long, each: (T) -> Unit) {
        var after = 0L
        while (true) {
            val page = next(after)
            page.forEach(each)
            if (page.size < PAGE) return
            after = id(page.last())
        }
    }

    private fun session(s: SurveySession) = buildJsonObject {
        put("id", s.id); put("started_ms", s.startedMs); put("ended_ms", s.endedMs); put("status", s.status.name)
        put("receiver_node", s.receiverNode); put("link_kind", s.linkKind); put("firmware", s.firmware)
        put("preset", s.preset); put("region", s.region); put("source", s.source.name)
        put("duplicates_suppressed", s.duplicatesSuppressed); put("notes", s.notes)
        put("profile_id", s.profileId); put("hw_model", s.hwModel); put("tx_power_dbm", s.txPowerDbm)
        put("frequency_mhz", s.frequencyMhz); put("frequency_source", s.frequencySource); put("protocol", s.protocol)
    }
    private fun observation(o: Observation) = buildJsonObject {
        put("session_id", o.sessionId); put("receiver_node", o.receiverNode); put("rx_ms", o.rxMs); put("node_rx_time", o.nodeRxTime)
        put("lat", o.lat); put("lon", o.lon); put("accuracy_m", o.accuracyM); put("fix_age_ms", o.fixAgeMs)
        put("rssi", o.rssi); put("snr", o.snr); put("packet_id", o.packetId); put("from", o.fromNode); put("to", o.toNode)
        put("channel", o.channel); put("portnum", o.portnum); put("type", o.type.name); put("status", o.status.name)
        put("hop_start", o.hopStart); put("hop_limit", o.hopLimit); put("hops_away", o.hopsAway); put("relay_byte", o.relayByte)
        put("payload_len", o.payloadLen); put("preset", o.preset); put("region", o.region); put("frequency_mhz", o.frequencyMhz)
        put("summary", o.summary); put("source", o.source.name); put("frequency_source", o.frequencySource); put("fix_source", o.fixSource)
        put("position_age_ms", o.positionAgeMs); put("protocol", o.protocol); put("heard_id", o.heardId)
    }
    private fun track(t: TrackPoint) = buildJsonObject {
        put("session_id", t.sessionId); put("ms", t.ms); put("lat", t.lat); put("lon", t.lon); put("accuracy_m", t.accuracyM)
        put("radio_ready", t.radioReady); put("source", t.source.name)
    }
    private fun testSession(s: TestSession) = buildJsonObject {
        put("id", s.id); put("role", s.role.name); put("mode", s.mode.name); put("peer_node", s.peerNode); put("local_node", s.localNode)
        put("started_ms", s.startedMs); put("ended_ms", s.endedMs); put("interval_s", s.intervalS); put("duration_s", s.durationS)
        put("end_reason", s.endReason); put("source", s.source.name); put("preset", s.preset); put("delivery_mode", s.deliveryMode?.name)
        put("participation", s.participation?.name); put("ref_code", s.refCode); put("planned_end_ms", s.plannedEndMs)
        put("air_util_tx_start", s.airUtilTxStart); put("ch_util_start", s.chUtilStart)
        put("air_util_tx_end", s.airUtilTxEnd); put("ch_util_end", s.chUtilEnd)
    }
    private fun testTx(t: TestTx) = buildJsonObject {
        put("test_session_id", t.testSessionId); put("seq", t.seq); put("sent_ms", t.sentMs); put("packet_id", t.packetId)
        put("to", t.toNode); put("from", t.fromNode); put("lat", t.lat); put("lon", t.lon); put("accuracy_m", t.accuracyM)
        put("fix_age_ms", t.fixAgeMs); put("want_ack", t.wantAck); put("status", t.status.name); put("status_ms", t.statusMs)
        put("routing_error", t.routingError); put("source", t.source.name)
        put("delivery_mode", t.deliveryMode?.name); put("hop_limit", t.hopLimit); put("preset", t.preset)
        put("frequency_mhz", t.frequencyMhz); put("frequency_source", t.frequencySource); put("airtime_ms", t.airtimeMs)
    }
    private fun testRx(r: TestRx) = buildJsonObject {
        put("test_session_id", r.testSessionId); put("seq", r.seq); put("from", r.fromNode); put("to", r.toNode)
        put("packet_id", r.packetId); put("rx_ms", r.rxMs); put("sender_time_s", r.senderTimeS); put("rssi", r.rssi)
        put("snr", r.snr); put("hop_start", r.hopStart); put("hop_limit", r.hopLimit); put("relay_byte", r.relayByte)
        put("lat", r.lat); put("lon", r.lon); put("accuracy_m", r.accuracyM); put("source", r.source.name)
        put("preset", r.preset); put("frequency_mhz", r.frequencyMhz); put("frequency_source", r.frequencySource)
        put("ref_session_id", r.refSessionId); put("sender_lat", r.senderLat); put("sender_lon", r.senderLon)
    }

    private class Counts { var obs = 0; var tr = 0; var tx = 0; var rx = 0; var w = 0; var skipped = 0; var dupes = 0; val conflicts = ArrayList<String>() }
    private class Rollback(val result: ImportResult) : Exception()
    private class Duplicate(val origin: String?) : Exception()

    /** Imports a bundle held in memory (any version). */
    fun import(text: String, store: SqlStore, ownDevice: String, nowMs: Long, dryRun: Boolean = false): ImportResult =
        import(text.lineSequence(), store, ownDevice, nowMs, { text }, dryRun)

    /**
     * Imports a bundle read line by line. A version 3 bundle is never held in memory whole; an older one-document bundle is
     * joined back into one text (as [legacyText] gives it, when the caller still has it).
     */
    fun import(lines: Sequence<String>, store: SqlStore, ownDevice: String, nowMs: Long, legacyText: (() -> String)? = null,
               dryRun: Boolean = false): ImportResult {
        val it = lines.iterator()
        val head = ArrayList<String>()
        var header: JsonObject? = null
        while (it.hasNext()) {
            val l = it.next(); head += l
            if (l.isBlank()) continue
            header = runCatching { Json.parseToJsonElement(l).jsonObject }.getOrNull()
            break
        }
        if (header == null || header.s("layout") != "lines")
            return importDocument(legacyText?.invoke() ?: (head.asSequence() + it.asSequence()).joinToString("\n"), store, ownDevice, nowMs, dryRun)
        checkHeader(header, ownDevice)?.let { return it }
        val origin = header.s("origin_device")!!
        val sha = Sha256.Stream()
        head.forEach { sha.update(it + "\n") }
        val c = Counts()
        return try {
            store.transaction {
                for (l in it) {
                    sha.update(l + "\n")
                    if (l.isBlank()) continue
                    val o = runCatching { Json.parseToJsonElement(l) as? JsonObject }.getOrNull()
                    if (o == null) { c.skipped++; continue }
                    row(o.s("t"), o, store, origin, c)
                }
                val hash = sha.hex()
                store.findImport(hash)?.let { throw Duplicate(it.originDevice) }  // rolls back what this pass inserted
                if (dryRun) throw Rollback(result(origin, c, preview = true))        // a preview stores nothing
                store.insertImport(ImportRecord(hash, nowMs, origin, "bundle", c.obs + c.tr + c.tx + c.rx + c.w))
            }
            result(origin, c)
        } catch (d: Duplicate) { ImportResult(duplicateFile = true, ownExport = false, originDevice = d.origin, preview = dryRun) }
        catch (r: Rollback) { r.result }
    }

    private fun checkHeader(root: JsonObject, ownDevice: String): ImportResult? {
        if (root.s("format") != FORMAT) return ImportResult(false, false, null, error =
            if (root.s("type") == "FeatureCollection") "This is a GeoJSON map export, which cannot be imported. On the other device use Export… → Full bundle (JSON)."
            else "Not a MeshSurvey bundle")
        val ver = root.i("version") ?: 0
        if (ver > VERSION) return ImportResult(false, false, null, error = "Bundle version $ver is newer than this app supports")
        val origin = root.s("origin_device") ?: return ImportResult(false, false, null, error = "Bundle has no origin_device")
        if (origin == ownDevice) return ImportResult(false, true, origin, error = "This is this device's own export")
        return null
    }

    /** Version 1 and 2: one JSON document with an array per table. */
    private fun importDocument(text: String, store: SqlStore, ownDevice: String, nowMs: Long, dryRun: Boolean = false): ImportResult {
        val sha = Sha256.hex(text.encodeToByteArray())
        store.findImport(sha)?.let { return ImportResult(duplicateFile = true, ownExport = false, originDevice = it.originDevice, preview = dryRun) }
        val root: JsonObject = try { Json.parseToJsonElement(text).jsonObject } catch (e: Exception) {
            return ImportResult(false, false, null, error = "Not valid JSON: ${e.message}")
        }
        checkHeader(root, ownDevice)?.let { return it }
        val origin = root.s("origin_device")!!
        val c = Counts()
        try {
            store.transaction {
                for (table in listOf("observations", "sessions", "equipment_profiles", "track", "logging_windows", "test_sessions", "test_tx", "test_rx"))
                    root.arr(table).forEach { e -> (e as? JsonObject)?.let { row(table, it, store, origin, c) } ?: c.skipped++ }
                if (dryRun) throw Rollback(result(origin, c, preview = true))
                store.insertImport(ImportRecord(sha, nowMs, origin, "bundle", c.obs + c.tr + c.tx + c.rx + c.w))
            }
        } catch (r: Rollback) { return r.result }
        return result(origin, c)
    }

    private fun result(origin: String, c: Counts, preview: Boolean = false) =
        ImportResult(false, false, origin, c.obs, c.tr, c.tx, c.rx, c.w, c.skipped, preview = preview, alreadyHere = c.dupes, conflicts = c.conflicts.toList())

    /** Stores one row of [table]; a row that cannot be read, or is already there, counts as skipped. */
    private fun row(table: String?, o: JsonObject, store: SqlStore, origin: String, c: Counts) {
        when (table) {
            "observations" -> {
                try {
                    val id = store.insertObservation(Observation(
                        sessionId = o.s("session_id"), receiverNode = o.l("receiver_node"), rxMs = o.l("rx_ms")!!, nodeRxTime = o.l("node_rx_time"),
                        lat = o.d("lat"), lon = o.d("lon"), accuracyM = o.d("accuracy_m"), fixAgeMs = o.l("fix_age_ms"),
                        rssi = o.i("rssi"), snr = o.d("snr"), packetId = o.l("packet_id")!!, fromNode = o.l("from")!!, toNode = o.l("to")!!,
                        channel = o.i("channel"), portnum = o.i("portnum"), type = PacketType.valueOf(o.s("type")!!),
                        status = RxStatus.valueOf(o.s("status")!!), hopStart = o.i("hop_start"), hopLimit = o.i("hop_limit"),
                        hopsAway = o.i("hops_away"), relayByte = o.i("relay_byte"), payloadLen = o.i("payload_len"),
                        preset = o.s("preset"), region = o.s("region"), frequencyMhz = o.d("frequency_mhz"), summary = o.s("summary"),
                        source = src(o), originDevice = origin, frequencySource = o.s("frequency_source"), fixSource = o.s("fix_source"),
                        positionAgeMs = o.l("position_age_ms"), protocol = o.s("protocol") ?: "meshtastic", heardId = o.s("heard_id")))
                    if (id > 0) c.obs++ else { c.skipped++; c.dupes++ }
                } catch (_: Exception) { c.skipped++ }
            }
            "sessions" -> {
                val s = o
                try {
                    s.s("id")?.let { id -> store.sessions().firstOrNull { it.id == id } }?.let { here ->
                        if (here.startedMs != s.l("started_ms") || here.receiverNode != s.l("receiver_node"))
                            c.conflicts += "session ${here.id.take(8)} differs (start or radio)"
                    }
                    store.insertSession(SurveySession(id = s.s("id")!!, startedMs = s.l("started_ms")!!, endedMs = s.l("ended_ms"),
                        status = s.s("status")?.let { v -> runCatching { SessionStatus.valueOf(v) }.getOrNull() } ?: SessionStatus.ENDED,
                        receiverNode = s.l("receiver_node"), linkKind = s.s("link_kind"), firmware = s.s("firmware"),
                        preset = s.s("preset"), region = s.s("region"), source = src(s), duplicatesSuppressed = s.b("duplicates_suppressed") ?: true,
                        notes = s.s("notes"), profileId = s.s("profile_id"), hwModel = s.i("hw_model"), txPowerDbm = s.i("tx_power_dbm"),
                        frequencyMhz = s.d("frequency_mhz"), frequencySource = s.s("frequency_source"), originDevice = origin,
                        protocol = s.s("protocol") ?: "meshtastic"))
                } catch (_: Exception) { c.skipped++ }
            }
            "equipment_profiles" -> {
                meshsurvey.core.model.EquipmentCodec.fromJson(o, origin)?.let { store.upsertProfile(it) } ?: c.skipped++
            }
            "track" -> {
                val t = o
                try {
                    val id = store.insertTrack(TrackPoint(sessionId = t.s("session_id"), ms = t.l("ms")!!, lat = t.d("lat")!!, lon = t.d("lon")!!,
                        accuracyM = t.d("accuracy_m"), radioReady = t.b("radio_ready") ?: false, source = src(t), originDevice = origin))
                    if (id > 0) c.tr++ else { c.skipped++; c.dupes++ }
                } catch (_: Exception) { c.skipped++ }
            }
            "logging_windows" -> {
                val w = o
                val s = w.l("start_ms"); val en = w.l("end_ms")
                if (s != null && en != null && en >= s) { store.insertWindow(LoggingWindow(s, en, origin, w.l("receiver_node"))); c.w++ } else c.skipped++
            }
            "test_sessions" -> {
                val s = o
                try {
                    s.s("id")?.let { id -> store.testSessions().firstOrNull { it.id == id } }?.let { here ->
                        if (here.startedMs != s.l("started_ms") || here.peerNode != s.l("peer_node"))
                            c.conflicts += "test ${here.id.take(8)} differs (start or peer)"
                    }
                    store.insertTestSession(TestSession(s.s("id")!!, TestRole.valueOf(s.s("role")!!), TestMode.valueOf(s.s("mode")!!),
                        s.l("peer_node")!!, s.l("local_node"), s.l("started_ms")!!, s.l("ended_ms"), s.i("interval_s"), s.i("duration_s"),
                        s.s("end_reason"), src(s), origin, s.s("preset"), s.s("delivery_mode")?.let { m -> runCatching { DeliveryMode.valueOf(m) }.getOrNull() },
                        s.s("participation")?.let { m -> runCatching { Participation.valueOf(m) }.getOrNull() }, s.i("ref_code"),
                        s.d("air_util_tx_start"), s.d("ch_util_start"), s.d("air_util_tx_end"), s.d("ch_util_end"), s.l("planned_end_ms")))
                } catch (_: Exception) { c.skipped++ }
            }
            "test_tx" -> {
                val t = o
                try {
                    val id = store.insertTestTx(TestTx(testSessionId = t.s("test_session_id")!!, seq = t.i("seq")!!, sentMs = t.l("sent_ms")!!,
                        packetId = t.l("packet_id"), toNode = t.l("to")!!, fromNode = t.l("from"), lat = t.d("lat"), lon = t.d("lon"),
                        accuracyM = t.d("accuracy_m"), fixAgeMs = t.l("fix_age_ms"), wantAck = t.b("want_ack") ?: false,
                        status = txStatus(t.s("status")!!, t.s("routing_error")), statusMs = t.l("status_ms"), routingError = t.s("routing_error"),
                        source = src(t), originDevice = origin, deliveryMode = t.s("delivery_mode")?.let { m -> runCatching { DeliveryMode.valueOf(m) }.getOrNull() },
                        hopLimit = t.i("hop_limit"), preset = t.s("preset"), frequencyMhz = t.d("frequency_mhz"),
                        frequencySource = t.s("frequency_source"), airtimeMs = t.d("airtime_ms")))
                    if (id > 0) c.tx++ else { c.skipped++; c.dupes++ }
                } catch (_: Exception) { c.skipped++ }
            }
            "test_rx" -> {
                val r = o
                try {
                    val ok = store.insertTestRx(TestRx(testSessionId = r.s("test_session_id")!!, seq = r.i("seq")!!, fromNode = r.l("from")!!,
                        toNode = r.l("to"), packetId = r.l("packet_id")!!, rxMs = r.l("rx_ms")!!, senderTimeS = r.l("sender_time_s"),
                        rssi = r.i("rssi"), snr = r.d("snr"), hopStart = r.i("hop_start"), hopLimit = r.i("hop_limit"), relayByte = r.i("relay_byte"),
                        lat = r.d("lat"), lon = r.d("lon"), accuracyM = r.d("accuracy_m"), source = src(r), originDevice = origin,
                        preset = r.s("preset"), frequencyMhz = r.d("frequency_mhz"), frequencySource = r.s("frequency_source"),
                        refSessionId = r.s("ref_session_id"), senderLat = r.d("sender_lat"), senderLon = r.d("sender_lon")))
                    if (ok) c.rx++ else { c.skipped++; c.dupes++ }
                } catch (_: Exception) { c.skipped++ }
            }
            "clock_events" -> {}  // exported for the record, not imported (as before)
            else -> c.skipped++
        }
    }

    /** Accepts v1 status names from older bundles. */
    private fun txStatus(s: String, err: String?): TxStatus = when (s) {
        "IMPLICIT_ACK" -> TxStatus.RELAY_OBSERVED
        "NOT_CONFIRMED" -> TxStatus.UNKNOWN
        "NOT_SENT" -> TxStatus.NOT_TRANSMITTED
        "FAILED" -> if (err in setOf("NO_INTERFACE", "TOO_LARGE", "DUTY_CYCLE_LIMIT", "BAD_REQUEST", "RATE_LIMIT_EXCEEDED")) TxStatus.NOT_TRANSMITTED else TxStatus.NO_ACK
        else -> TxStatus.valueOf(s)
    }

    private fun src(o: JsonObject): Source = o.s("source")?.let { runCatching { Source.valueOf(it) }.getOrNull() } ?: Source.IMPORTED
    private fun JsonObject.p(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.s(k: String) = p(k)?.takeIf { it.isString }?.content
    private fun JsonObject.l(k: String) = p(k)?.longOrNull
    private fun JsonObject.i(k: String) = p(k)?.intOrNull
    private fun JsonObject.d(k: String) = p(k)?.doubleOrNull
    private fun JsonObject.b(k: String) = p(k)?.booleanOrNull
    private fun JsonObject.arr(k: String): List<JsonElement> = (this[k] as? JsonArray) ?: emptyList()

}

