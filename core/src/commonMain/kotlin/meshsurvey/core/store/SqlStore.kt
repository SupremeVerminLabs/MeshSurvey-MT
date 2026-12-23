package meshsurvey.core.store

import meshsurvey.core.history.HistObs
import meshsurvey.core.history.History
import meshsurvey.core.history.HistoryPage
import meshsurvey.core.history.Places
import meshsurvey.core.model.ClockEvent
import meshsurvey.core.model.ClockEventKind
import meshsurvey.core.model.DeliveryMode
import meshsurvey.core.model.Participation
import meshsurvey.core.model.ImportRecord
import meshsurvey.core.model.PresetChange
import meshsurvey.core.model.PresetChangeStatus
import meshsurvey.core.util.hexToBytes
import meshsurvey.core.util.toHex
import meshsurvey.core.model.LoggingWindow
import meshsurvey.core.model.Observation
import meshsurvey.core.model.PacketType
import meshsurvey.core.model.RxStatus
import meshsurvey.core.model.SessionStatus
import meshsurvey.core.model.Source
import meshsurvey.core.model.SurveySession
import meshsurvey.core.model.TestDevice
import meshsurvey.core.model.TestMode
import meshsurvey.core.model.TestRole
import meshsurvey.core.model.TestRx
import meshsurvey.core.model.TestSession
import meshsurvey.core.model.TestTx
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.model.TxStatus

/** Thin SQLite abstraction implemented per platform (Android SQLiteDatabase, desktop sqlite-jdbc). */
interface SqlDriver {
    /** Executes a statement; returns number of changed rows. */
    fun execute(sql: String, args: List<Any?> = emptyList()): Int
    /** Executes an INSERT; returns the new rowid (or -1 if ignored). */
    fun insert(sql: String, args: List<Any?> = emptyList()): Long
    fun <T> query(sql: String, args: List<Any?> = emptyList(), map: (SqlRow) -> T): List<T>
    fun <T> transaction(block: () -> T): T
    fun close()
}

interface SqlRow {
    fun long(i: Int): Long?
    fun double(i: Int): Double?
    fun string(i: Int): String?
    fun int(i: Int): Int? = long(i)?.toInt()
    fun blob(i: Int): ByteArray? = null
}

/** Versioned schema. Append new migrations; never edit a released one. */
object Schema {
    val migrations: List<List<String>> = listOf(
        // v1 — Lite edition
        listOf(
            """CREATE TABLE kv(key TEXT PRIMARY KEY, value TEXT)""",
            """CREATE TABLE survey_session(
                id TEXT PRIMARY KEY, started_ms INTEGER NOT NULL, ended_ms INTEGER, status TEXT NOT NULL,
                receiver_node INTEGER, link_kind TEXT, firmware TEXT, preset TEXT, region TEXT,
                source TEXT NOT NULL, duplicates_suppressed INTEGER NOT NULL, notes TEXT)""",
            """CREATE TABLE observation(
                id INTEGER PRIMARY KEY AUTOINCREMENT, session_id TEXT, receiver_node INTEGER,
                rx_ms INTEGER NOT NULL, node_rx_time INTEGER, lat REAL, lon REAL, accuracy_m REAL, fix_age_ms INTEGER,
                rssi INTEGER, snr REAL, packet_id INTEGER NOT NULL, from_node INTEGER NOT NULL, to_node INTEGER NOT NULL,
                channel INTEGER, portnum INTEGER, type TEXT NOT NULL, status TEXT NOT NULL,
                hop_start INTEGER, hop_limit INTEGER, hops_away INTEGER, relay_byte INTEGER, payload_len INTEGER,
                preset TEXT, region TEXT, frequency_mhz REAL, summary TEXT,
                source TEXT NOT NULL, origin_device TEXT NOT NULL DEFAULT '')""",
            """CREATE INDEX observation_time ON observation(rx_ms)""",
            """CREATE INDEX observation_pos ON observation(lat, lon)""",
            """CREATE UNIQUE INDEX observation_import_dedupe ON observation(origin_device, receiver_node, packet_id, rx_ms) WHERE origin_device <> ''""",
            """CREATE TABLE track_point(
                id INTEGER PRIMARY KEY AUTOINCREMENT, session_id TEXT, ms INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL,
                accuracy_m REAL, radio_ready INTEGER NOT NULL, source TEXT NOT NULL, origin_device TEXT NOT NULL DEFAULT '')""",
            """CREATE INDEX track_time ON track_point(ms)""",
            """CREATE UNIQUE INDEX track_import_dedupe ON track_point(origin_device, ms, lat, lon) WHERE origin_device <> ''""",
            """CREATE TABLE logging_window(
                id INTEGER PRIMARY KEY AUTOINCREMENT, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL,
                origin_device TEXT NOT NULL DEFAULT '', UNIQUE(origin_device, start_ms))""",
            """CREATE TABLE test_device(node_num INTEGER PRIMARY KEY, label TEXT NOT NULL, added_ms INTEGER NOT NULL)""",
            """CREATE TABLE test_session(
                id TEXT NOT NULL, role TEXT NOT NULL, mode TEXT NOT NULL, peer_node INTEGER NOT NULL, local_node INTEGER,
                started_ms INTEGER NOT NULL, ended_ms INTEGER, interval_s INTEGER, duration_s INTEGER, end_reason TEXT,
                source TEXT NOT NULL, origin_device TEXT NOT NULL DEFAULT '', PRIMARY KEY(id, role, origin_device))""",
            """CREATE TABLE test_tx(
                id INTEGER PRIMARY KEY AUTOINCREMENT, test_session_id TEXT NOT NULL, seq INTEGER NOT NULL, sent_ms INTEGER NOT NULL,
                packet_id INTEGER, to_node INTEGER NOT NULL, from_node INTEGER, lat REAL, lon REAL, accuracy_m REAL, fix_age_ms INTEGER,
                want_ack INTEGER NOT NULL, status TEXT NOT NULL, status_ms INTEGER, routing_error TEXT,
                source TEXT NOT NULL, origin_device TEXT NOT NULL DEFAULT '', UNIQUE(origin_device, test_session_id, seq))""",
            """CREATE TABLE test_rx(
                id INTEGER PRIMARY KEY AUTOINCREMENT, test_session_id TEXT NOT NULL, seq INTEGER NOT NULL, from_node INTEGER NOT NULL,
                to_node INTEGER, packet_id INTEGER NOT NULL, rx_ms INTEGER NOT NULL, sender_time_s INTEGER,
                rssi INTEGER, snr REAL, hop_start INTEGER, hop_limit INTEGER, relay_byte INTEGER,
                lat REAL, lon REAL, accuracy_m REAL, source TEXT NOT NULL, origin_device TEXT NOT NULL DEFAULT '',
                UNIQUE(origin_device, test_session_id, seq, packet_id))""",
            """CREATE TABLE node_name(node_num INTEGER PRIMARY KEY, long_name TEXT, short_name TEXT, role TEXT, updated_ms INTEGER NOT NULL)""",
            """CREATE TABLE import_record(sha256 TEXT PRIMARY KEY, imported_ms INTEGER NOT NULL, origin_device TEXT, kind TEXT NOT NULL, rows INTEGER NOT NULL)""",
        ),
        // v2 — delivery-status model verified against firmware, RF tagging, temporary preset changes
        listOf(
            """ALTER TABLE observation ADD COLUMN frequency_source TEXT""",
            """ALTER TABLE test_session ADD COLUMN preset TEXT""",
            """ALTER TABLE test_session ADD COLUMN delivery_mode TEXT""",
            """ALTER TABLE test_tx ADD COLUMN delivery_mode TEXT""",
            """ALTER TABLE test_tx ADD COLUMN hop_limit INTEGER""",
            """ALTER TABLE test_tx ADD COLUMN preset TEXT""",
            """ALTER TABLE test_tx ADD COLUMN frequency_mhz REAL""",
            """ALTER TABLE test_tx ADD COLUMN frequency_source TEXT""",
            """ALTER TABLE test_tx ADD COLUMN airtime_ms REAL""",
            """ALTER TABLE test_rx ADD COLUMN preset TEXT""",
            """ALTER TABLE test_rx ADD COLUMN frequency_mhz REAL""",
            """ALTER TABLE test_rx ADD COLUMN frequency_source TEXT""",
            // v1 frequencies were only ever configured overrides
            """UPDATE observation SET frequency_source='CONFIGURED_OVERRIDE' WHERE frequency_mhz IS NOT NULL""",
            // v1 status names -> v2
            """UPDATE test_tx SET status='RELAY_OBSERVED' WHERE status='IMPLICIT_ACK'""",
            """UPDATE test_tx SET status='UNKNOWN' WHERE status='NOT_CONFIRMED'""",
            """UPDATE test_tx SET status='NOT_TRANSMITTED' WHERE status='NOT_SENT'""",
            """UPDATE test_tx SET status=CASE WHEN routing_error IN ('NO_INTERFACE','TOO_LARGE','DUTY_CYCLE_LIMIT','BAD_REQUEST','RATE_LIMIT_EXCEEDED')
                THEN 'NOT_TRANSMITTED' ELSE 'NO_ACK' END WHERE status='FAILED'""",
            """CREATE TABLE preset_change(
                id INTEGER PRIMARY KEY AUTOINCREMENT, node_num INTEGER NOT NULL, created_ms INTEGER NOT NULL,
                original_raw TEXT NOT NULL, temp_raw TEXT NOT NULL, original_preset TEXT, target_preset TEXT NOT NULL,
                status TEXT NOT NULL, status_ms INTEGER NOT NULL, auto_restore INTEGER NOT NULL, note TEXT)""",
        ),
        // v3 — B participation, radio-reported airtime, GPS source, timing integrity
        listOf(
            """ALTER TABLE test_session ADD COLUMN participation TEXT""",
            """ALTER TABLE test_session ADD COLUMN ref_code INTEGER""",
            """ALTER TABLE test_session ADD COLUMN air_util_tx_start REAL""",
            """ALTER TABLE test_session ADD COLUMN ch_util_start REAL""",
            """ALTER TABLE test_session ADD COLUMN air_util_tx_end REAL""",
            """ALTER TABLE test_session ADD COLUMN ch_util_end REAL""",
            """ALTER TABLE test_session ADD COLUMN planned_end_ms INTEGER""",
            """ALTER TABLE test_rx ADD COLUMN ref_session_id TEXT""",
            """ALTER TABLE observation ADD COLUMN fix_source TEXT""",
            """CREATE INDEX test_tx_packet ON test_tx(packet_id)""",
            """CREATE TABLE clock_event(id INTEGER PRIMARY KEY AUTOINCREMENT, wall_ms INTEGER NOT NULL, kind TEXT NOT NULL,
                magnitude_ms INTEGER NOT NULL, session_id TEXT)""",
        ),
        // v4 — equipment profiles, radio-reported session snapshot, position provenance
        listOf(
            """CREATE TABLE equipment_profile(id TEXT NOT NULL, origin_device TEXT NOT NULL DEFAULT '', name TEXT NOT NULL,
                fields TEXT NOT NULL, created_ms INTEGER NOT NULL, updated_ms INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(id, origin_device))""",
            """ALTER TABLE survey_session ADD COLUMN profile_id TEXT""",
            """ALTER TABLE survey_session ADD COLUMN hw_model INTEGER""",
            """ALTER TABLE survey_session ADD COLUMN tx_power_dbm INTEGER""",
            """ALTER TABLE survey_session ADD COLUMN frequency_mhz REAL""",
            """ALTER TABLE survey_session ADD COLUMN frequency_source TEXT""",
            """ALTER TABLE observation ADD COLUMN position_age_ms INTEGER""",
        ),
        // v5 — sessions imported from other devices (for multi-device comparison)
        listOf(
            """ALTER TABLE survey_session ADD COLUMN origin_device TEXT NOT NULL DEFAULT ''""",
        ),
        // v6 — several radios at once: logging windows per receiver (table rebuilt for the new unique key)
        listOf(
            """CREATE TABLE logging_window_v6(
                id INTEGER PRIMARY KEY AUTOINCREMENT, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL,
                origin_device TEXT NOT NULL DEFAULT '', receiver_node INTEGER NOT NULL DEFAULT -1,
                UNIQUE(origin_device, receiver_node, start_ms))""",
            """INSERT INTO logging_window_v6(start_ms,end_ms,origin_device,receiver_node) SELECT start_ms,end_ms,origin_device,-1 FROM logging_window""",
            """DROP TABLE logging_window""",
            """ALTER TABLE logging_window_v6 RENAME TO logging_window""",
        ),
        // v7 — MeshCore radios: protocol tag, the node each reception was heard from, known node positions
        listOf(
            """ALTER TABLE observation ADD COLUMN protocol TEXT NOT NULL DEFAULT 'meshtastic'""",
            """ALTER TABLE observation ADD COLUMN heard_id TEXT""",
            """ALTER TABLE survey_session ADD COLUMN protocol TEXT NOT NULL DEFAULT 'meshtastic'""",
            """UPDATE observation SET heard_id = 'mt:!' || printf('%08x', from_node) WHERE hops_away = 0""",
            """UPDATE observation SET heard_id = 'mt:~' || printf('%02x', relay_byte) WHERE heard_id IS NULL AND hops_away > 0 AND relay_byte > 0""",
            """CREATE INDEX observation_heard ON observation(heard_id)""",
            """CREATE TABLE known_node(protocol TEXT NOT NULL, node_id TEXT NOT NULL, name TEXT, kind TEXT, lat REAL, lon REAL,
                updated_ms INTEGER NOT NULL, source TEXT NOT NULL, PRIMARY KEY(protocol, node_id))""",
        ),
        // v8 — imported coverage predictions (Site Planner GeoJSON), kept as imported, with the transmitter they describe
        listOf(
            """CREATE TABLE prediction(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, file_name TEXT, imported_ms INTEGER NOT NULL,
                geojson TEXT NOT NULL, target TEXT)""",
        ),
        // v9 — community contributions per session and destination (frozen upload parts, receipts, private withdrawal token),
        // and the cached community map
        listOf(
            """CREATE TABLE contribution(session_id TEXT NOT NULL, destination TEXT NOT NULL, status TEXT NOT NULL, session_key TEXT NOT NULL,
                parts_json TEXT, acked TEXT NOT NULL DEFAULT '', accepted_cells INTEGER NOT NULL DEFAULT 0, cells INTEGER NOT NULL DEFAULT 0,
                receipt TEXT, delete_token TEXT, uploaded_ms INTEGER, error TEXT, next_retry_ms INTEGER, updated_ms INTEGER NOT NULL,
                PRIMARY KEY(session_id, destination))""",
            """CREATE TABLE community_cache(area TEXT PRIMARY KEY, json TEXT NOT NULL, version TEXT, fetched_ms INTEGER NOT NULL)""",
        ),
        // v10 — indices for per-session / per-receiver queries (results, Lab, replay, delete, side by side): review FN-12
        listOf(
            "CREATE INDEX IF NOT EXISTS observation_session ON observation(session_id)",
            "CREATE INDEX IF NOT EXISTS observation_receiver_time ON observation(receiver_node, rx_ms)",
            "CREATE INDEX IF NOT EXISTS track_session ON track_point(session_id)",
            "CREATE INDEX IF NOT EXISTS test_rx_session ON test_rx(test_session_id)",
            "CREATE INDEX IF NOT EXISTS test_rx_ref_session ON test_rx(ref_session_id)",
        ),
        // v11 — sender's coarse position from v3 test pings (centre of its ≈37 m square), for "ping heard from here" tiles
        listOf(
            "ALTER TABLE test_rx ADD COLUMN sender_lat REAL",
            "ALTER TABLE test_rx ADD COLUMN sender_lon REAL",
        ),
        // v12 — time-bounded test layers on the map
        listOf("CREATE INDEX IF NOT EXISTS test_tx_time ON test_tx(sent_ms)",
            "CREATE INDEX IF NOT EXISTS test_rx_time ON test_rx(rx_ms)"),
        // v13 — active probes: MeshCore TX ping / discovery / trace, Meshtastic traceroute / private-channel ping
        listOf(
            """CREATE TABLE probe(id TEXT PRIMARY KEY, session_id TEXT, radio_node INTEGER, kind TEXT NOT NULL, sent_ms INTEGER NOT NULL,
                lat REAL, lon REAL, accuracy_m REAL, target TEXT, outcome TEXT NOT NULL, detail TEXT, heard_json TEXT NOT NULL,
                match_key TEXT NOT NULL)""",
            "CREATE INDEX IF NOT EXISTS probe_time ON probe(sent_ms)",
        ),
        // v14 — imported observations from other technologies (ChirpStack, APRS, Reticulum), kept apart from own receptions
        listOf(
            """CREATE TABLE external_obs(id TEXT PRIMARY KEY, technology TEXT NOT NULL, transport TEXT NOT NULL, provenance TEXT NOT NULL,
                measurement TEXT NOT NULL, event_id TEXT NOT NULL, identity_ns TEXT NOT NULL, identity TEXT NOT NULL, observer TEXT,
                source_ms INTEGER, receive_ms INTEGER, time_uncertainty_ms INTEGER, lat REAL, lon REAL, position_source TEXT,
                observer_lat REAL, observer_lon REAL, rssi REAL, snr REAL, hops INTEGER, detail TEXT, import_sha TEXT NOT NULL)""",
            "CREATE INDEX IF NOT EXISTS external_obs_time ON external_obs(source_ms)",
            "CREATE INDEX IF NOT EXISTS external_obs_event ON external_obs(event_id)",
        ),
    )
    val version get() = migrations.size
}

/** SQL form of [meshsurvey.core.map.Heard.group]: MeshCore by first key byte, Meshtastic by last node-number byte. */
private const val HEARD_GROUP_SQL = "(CASE WHEN heard_id LIKE 'mc:%' THEN substr(heard_id,1,5) ELSE 'mt:~' || substr(heard_id,-2) END)"

/** Longest text read from one row at once, in characters (at most 4 bytes each, so inside Android's window of about 2 MB). */
private const val TEXT_PIECE = 400_000L

class SqlStore(private val db: SqlDriver) {

    init { migrate() }

    private fun migrate() {
        val current = db.query("PRAGMA user_version") { it.long(0) ?: 0 }.firstOrNull()?.toInt() ?: 0
        if (current > Schema.version) throw IllegalStateException("database is newer (v$current) than this app (v${Schema.version})")
        for (v in current until Schema.version) {
            db.transaction {
                Schema.migrations[v].forEach { db.execute(it) }
                db.execute("PRAGMA user_version = ${v + 1}")
            }
        }
    }

    fun schemaVersion(): Int = db.query("PRAGMA user_version") { it.int(0) ?: 0 }.first()

    fun getMeta(key: String): String? = bigText("value", "kv", "key=?", key)

    /**
     * One text value of any size. Android hands query results over in a window of about 2 MB and throws when one row is bigger
     * (a photo, a large coverage prediction), so long values are read in pieces. A piece is at most 4 bytes a character.
     */
    private fun bigText(column: String, table: String, where: String, arg: Any): String? {
        val (whole, length) = db.query("SELECT CASE WHEN length($column) <= $TEXT_PIECE THEN $column END, length($column) FROM $table WHERE $where",
            listOf(arg)) { it.string(0) to it.long(1) }.firstOrNull() ?: return null
        if (whole != null || length == null) return whole
        return buildString {
            var at = 1L
            while (at <= length) {
                append(db.query("SELECT substr($column, ?, $TEXT_PIECE) FROM $table WHERE $where", listOf(at, arg)) { it.string(0) }.firstOrNull() ?: return null)
                at += TEXT_PIECE
            }
        }
    }
    fun setMeta(key: String, value: String) { db.execute("INSERT OR REPLACE INTO kv(key,value) VALUES(?,?)", listOf(key, value)) }

    private fun b(v: Boolean) = if (v) 1 else 0
    private fun o(s: String?) = s ?: ""
    private fun un(s: String?) = s?.takeIf { it.isNotEmpty() }

    // ---------------- sessions ----------------

    fun insertSession(s: SurveySession) {
        db.execute("""INSERT OR IGNORE INTO survey_session(id,started_ms,ended_ms,status,receiver_node,link_kind,firmware,preset,region,source,duplicates_suppressed,notes,
            profile_id,hw_model,tx_power_dbm,frequency_mhz,frequency_source,origin_device,protocol)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            listOf(s.id, s.startedMs, s.endedMs, s.status.name, s.receiverNode, s.linkKind, s.firmware, s.preset, s.region,
                s.source.name, b(s.duplicatesSuppressed), s.notes, s.profileId, s.hwModel, s.txPowerDbm, s.frequencyMhz, s.frequencySource,
                o(s.originDevice), s.protocol))
        // a newer bundle from the same device closes a session imported while it was still running
        if (o(s.originDevice) != "" && s.endedMs != null)
            db.execute("UPDATE survey_session SET ended_ms=?, status=? WHERE id=? AND origin_device=? AND ended_ms IS NULL",
                listOf(s.endedMs, s.status.name, s.id, o(s.originDevice)))
    }

    fun endSession(id: String, endedMs: Long, status: SessionStatus) {
        db.execute("UPDATE survey_session SET ended_ms=?, status=? WHERE id=? AND origin_device=''", listOf(endedMs, status.name, id))
    }

    fun sessions(): List<SurveySession> = db.query(
        "SELECT id,started_ms,ended_ms,status,receiver_node,link_kind,firmware,preset,region,source,duplicates_suppressed,notes," +
            "profile_id,hw_model,tx_power_dbm,frequency_mhz,frequency_source,origin_device,protocol FROM survey_session ORDER BY started_ms DESC"
    ) { r ->
        SurveySession(r.string(0)!!, r.long(1)!!, r.long(2), SessionStatus.valueOf(r.string(3)!!), r.long(4), r.string(5),
            r.string(6), r.string(7), r.string(8), Source.valueOf(r.string(9)!!), r.long(10) == 1L, r.string(11),
            r.string(12), r.int(13), r.int(14), r.double(15), r.string(16), un(r.string(17)), r.string(18) ?: "meshtastic")
    }

    // ---------------- equipment profiles ----------------

    fun upsertProfile(p: meshsurvey.core.model.EquipmentProfile) {
        db.execute("""INSERT OR REPLACE INTO equipment_profile(id,origin_device,name,fields,created_ms,updated_ms,deleted) VALUES(?,?,?,?,?,?,0)""",
            listOf(p.id, o(p.originDevice), p.name, meshsurvey.core.model.EquipmentCodec.encode(p), p.createdMs, p.updatedMs))
    }

    fun deleteProfile(id: String) {
        db.execute("UPDATE equipment_profile SET deleted=1 WHERE id=? AND origin_device=''", listOf(id))
    }

    fun profiles(includeDeleted: Boolean = false): List<meshsurvey.core.model.EquipmentProfile> = db.query(
        "SELECT fields, origin_device FROM equipment_profile" + (if (includeDeleted) "" else " WHERE deleted=0") + " ORDER BY name"
    ) { r -> meshsurvey.core.model.EquipmentCodec.decode(r.string(0)!!, un(r.string(1))) }.filterNotNull()

    fun recoverInterrupted(nowMs: Long): Int = db.transaction {
        // end time = last thing we logged for that session, if any
        val n = db.execute("""UPDATE survey_session SET status='INTERRUPTED',
            ended_ms=COALESCE((SELECT MAX(rx_ms) FROM observation WHERE session_id=survey_session.id),
                              (SELECT MAX(ms) FROM track_point WHERE session_id=survey_session.id), started_ms)
            WHERE status='ACTIVE' AND origin_device=''""")
        val t = db.execute("""UPDATE test_session SET end_reason='interrupted (app closed or crashed)',
            ended_ms=COALESCE((SELECT MAX(sent_ms) FROM test_tx WHERE test_session_id=test_session.id AND test_tx.origin_device=test_session.origin_device), started_ms)
            WHERE ended_ms IS NULL AND origin_device='' AND role='A_SURVEY'""")
        // B reference sessions: closed at the last reception (or start); never silently extended
        val b = db.execute("""UPDATE test_session SET end_reason='interrupted (app closed or crashed)',
            ended_ms=COALESCE((SELECT MAX(rx_ms) FROM test_rx WHERE ref_session_id=test_session.id AND test_rx.origin_device=''), started_ms)
            WHERE ended_ms IS NULL AND origin_device='' AND role='B_REFERENCE' AND ref_code IS NOT NULL""")
        // tests still awaiting an outcome: unknown (a late ACK can still upgrade them via packet-id lookup)
        db.execute("""UPDATE test_tx SET status='UNKNOWN', routing_error='INTERRUPTED', status_ms=? WHERE status='SENT' AND origin_device=''""", listOf(nowMs))
        n + t + b
    }

    // ---------------- observations ----------------

    fun insertObservation(o: Observation): Long = db.insert(
        """INSERT OR IGNORE INTO observation(session_id,receiver_node,rx_ms,node_rx_time,lat,lon,accuracy_m,fix_age_ms,rssi,snr,packet_id,
            from_node,to_node,channel,portnum,type,status,hop_start,hop_limit,hops_away,relay_byte,payload_len,preset,region,frequency_mhz,
            summary,source,origin_device,frequency_source,fix_source,position_age_ms,protocol,heard_id) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
        listOf(o.sessionId, o.receiverNode, o.rxMs, o.nodeRxTime, o.lat, o.lon, o.accuracyM, o.fixAgeMs, o.rssi, o.snr, o.packetId,
            o.fromNode, o.toNode, o.channel, o.portnum, o.type.name, o.status.name, o.hopStart, o.hopLimit, o.hopsAway, o.relayByte,
            o.payloadLen, o.preset, o.region, o.frequencyMhz, o.summary, o.source.name, o(o.originDevice), o.frequencySource, o.fixSource,
            o.positionAgeMs, o.protocol, o.heardId)
    )

    private fun where(f: ObsFilter, args: MutableList<Any?>): String {
        val w = ArrayList<String>()
        f.fromMs?.let { w += "rx_ms >= ?"; args += it }
        f.toMs?.let { w += "rx_ms < ?"; args += it }
        f.preset?.let { w += "preset = ?"; args += it }
        f.minSnr?.let { w += "snr >= ?"; args += it }
        f.minRssi?.let { w += "rssi >= ?"; args += it }
        f.maxAccuracyM?.let { w += "accuracy_m IS NOT NULL AND accuracy_m <= ?"; args += it }
        f.sessionId?.let { w += "session_id = ?"; args += it }
        f.receiverNode?.let { w += "receiver_node = ?"; args += it }
        f.protocol?.let { w += "protocol = ?"; args += it }
        f.heardIds?.let { s -> w += if (s.isEmpty()) "0" else "heard_id IN (${s.joinToString(",") { "?" }})"; args.addAll(s) }
        f.heardGroups?.let { s -> w += if (s.isEmpty()) "0" else "$HEARD_GROUP_SQL IN (${s.joinToString(",") { "?" }})"; args.addAll(s) }
        f.fromNodes?.let { s -> w += if (s.isEmpty()) "0" else "from_node IN (${s.joinToString(",") { "?" }})"; args.addAll(s) }
        f.types?.let { s -> w += if (s.isEmpty()) "0" else "type IN (${s.joinToString(",") { "?" }})"; args.addAll(s.map { it.name }) }
        f.sources?.let { s -> w += if (s.isEmpty()) "0" else "source IN (${s.joinToString(",") { "?" }})"; args.addAll(s.map { it.name }) }
        if (f.withPositionOnly) w += "lat IS NOT NULL AND lon IS NOT NULL"
        f.bbox?.let { bb -> w += "lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?"; args.addAll(listOf(bb[0], bb[1], bb[2], bb[3])) }
        return if (w.isEmpty()) "1" else w.joinToString(" AND ")
    }

    fun observations(f: ObsFilter = ObsFilter()): List<Observation> {
        val args = ArrayList<Any?>()
        return obsWhere("WHERE ${where(f, args)} ORDER BY rx_ms${if (f.newestFirst) " DESC" else ""}" + (f.limit?.let { " LIMIT $it" } ?: ""), args)
    }

    /** This device's own rows (not imported) after [afterId], in id order: a page of a streamed export. */
    fun ownObservationsAfter(afterId: Long, limit: Int): List<Observation> =
        obsWhere("WHERE origin_device = '' AND id > ? ORDER BY id LIMIT ?", listOf(afterId, limit))
    fun ownTrackAfter(afterId: Long, limit: Int): List<TrackPoint> =
        trackWhere("WHERE origin_device = '' AND id > ? ORDER BY id LIMIT ?", listOf(afterId, limit))
    fun ownTestTxAfter(afterId: Long, limit: Int): List<TestTx> =
        testTxWhere("WHERE origin_device = '' AND id > ?", listOf(afterId, limit), "ORDER BY id LIMIT ?")
    fun ownTestRxAfter(afterId: Long, limit: Int): List<TestRx> =
        testRxWhere("WHERE origin_device = '' AND id > ?", listOf(afterId, limit), "ORDER BY id LIMIT ?")
    /** Whether any reception or test send (own or imported) was simulated. */
    fun containsSimulated(): Boolean = db.query("""SELECT EXISTS(SELECT 1 FROM observation WHERE source = 'SIMULATED')
        OR EXISTS(SELECT 1 FROM test_tx WHERE source = 'SIMULATED')""", emptyList()) { it.long(0) == 1L }.firstOrNull() ?: false

    private fun obsWhere(tail: String, args: List<Any?>): List<Observation> {
        val sql = """SELECT id,session_id,receiver_node,rx_ms,node_rx_time,lat,lon,accuracy_m,fix_age_ms,rssi,snr,packet_id,from_node,to_node,
            channel,portnum,type,status,hop_start,hop_limit,hops_away,relay_byte,payload_len,preset,region,frequency_mhz,summary,source,origin_device,
            frequency_source,fix_source,position_age_ms,protocol,heard_id FROM observation $tail"""
        return db.query(sql, args) { r ->
            Observation(r.long(0)!!, r.string(1), r.long(2), r.long(3)!!, r.long(4), r.double(5), r.double(6), r.double(7), r.long(8),
                r.int(9), r.double(10), r.long(11)!!, r.long(12)!!, r.long(13)!!, r.int(14), r.int(15),
                PacketType.valueOf(r.string(16)!!), RxStatus.valueOf(r.string(17)!!), r.int(18), r.int(19), r.int(20), r.int(21),
                r.int(22), r.string(23), r.string(24), r.double(25), r.string(26), Source.valueOf(r.string(27)!!), un(r.string(28)), r.string(29), r.string(30),
                r.long(31), r.string(32) ?: "meshtastic", r.string(33))
        }
    }

    // ---------------- known node positions (local display only) ----------------

    fun upsertKnownNode(n: meshsurvey.core.model.KnownNode) {
        db.execute("""INSERT INTO known_node(protocol,node_id,name,kind,lat,lon,updated_ms,source) VALUES(?,?,?,?,?,?,?,?)
            ON CONFLICT(protocol,node_id) DO UPDATE SET name=COALESCE(excluded.name,name), kind=COALESCE(excluded.kind,kind),
            lat=COALESCE(excluded.lat,lat), lon=COALESCE(excluded.lon,lon), updated_ms=excluded.updated_ms, source=excluded.source""",
            listOf(n.protocol, n.nodeId, n.name, n.kind, n.lat, n.lon, n.updatedMs, n.source))
    }

    fun knownNodes(protocol: String? = null): List<meshsurvey.core.model.KnownNode> =
        db.query("SELECT protocol,node_id,name,kind,lat,lon,updated_ms,source FROM known_node" +
            (if (protocol != null) " WHERE protocol=?" else "") + " ORDER BY protocol, name", listOfNotNull(protocol)) { r ->
            meshsurvey.core.model.KnownNode(r.string(0)!!, r.string(1)!!, r.string(2), r.string(3), r.double(4), r.double(5), r.long(6)!!, r.string(7)!!)
        }

    // ---------------- history ----------------

    /** At most seven local calendar days, anchored on the newest activity before the cursor. */
    fun historyPage(beforeMs: Long?, localDayStart: (Long, Long) -> Long, utcOffsetMs: (Long) -> Long, places: Places?): HistoryPage {
        val before = beforeMs ?: Long.MAX_VALUE
        val newest = newestHistoryTime(before) ?: return HistoryPage(emptyList(), null)
        val from = localDayStart(newest, 6)
        val to = minOf(before, localDayStart(newest, -1))
        val obs = db.query("""SELECT rx_ms,lat,lon,from_node,snr,receiver_node,preset,protocol,source
            FROM observation WHERE rx_ms >= ? AND rx_ms < ? ORDER BY id""", listOf(from, to)) { r ->
            HistObs(r.long(0)!!, r.double(1), r.double(2), r.long(3)!!, r.double(4), r.long(5), r.string(6),
                r.string(7) ?: "meshtastic", Source.valueOf(r.string(8)!!))
        }
        val days = History.days(track(from, to), obs, utcOffsetMs, places)
        return HistoryPage(days, from.takeIf { newestHistoryTime(it) != null })
    }

    private fun newestHistoryTime(beforeMs: Long): Long? = db.query("""SELECT MAX(latest) FROM (
        SELECT MAX(rx_ms) AS latest FROM observation WHERE rx_ms < ?
        UNION ALL SELECT MAX(ms) AS latest FROM track_point WHERE ms < ?)""", listOf(beforeMs, beforeMs)) { it.long(0) }.single()

    // ---------------- community contributions ----------------

    fun contribution(sessionId: String, destination: String): meshsurvey.core.community.Contribution? =
        db.query("""SELECT session_id,destination,status,session_key,parts_json,acked,accepted_cells,cells,receipt,delete_token,uploaded_ms,error,
            next_retry_ms,updated_ms FROM contribution WHERE session_id=? AND destination=?""", listOf(sessionId, destination)) { r -> contributionFrom(r) }.firstOrNull()

    fun contributions(destination: String): Map<String, meshsurvey.core.community.Contribution> =
        db.query("""SELECT session_id,destination,status,session_key,parts_json,acked,accepted_cells,cells,receipt,delete_token,uploaded_ms,error,
            next_retry_ms,updated_ms FROM contribution WHERE destination=?""", listOf(destination)) { r -> contributionFrom(r) }.associateBy { it.sessionId }

    private fun contributionFrom(r: SqlRow) = meshsurvey.core.community.Contribution(r.string(0)!!, r.string(1)!!,
        meshsurvey.core.community.ContributionStatus.valueOf(r.string(2)!!), r.string(3)!!, r.string(4), r.string(5).orEmpty().split(',').mapNotNull { it.toIntOrNull() }.toSet(),
        r.int(6) ?: 0, r.int(7) ?: 0, r.string(8), r.string(9), r.long(10), r.string(11), r.long(12), r.long(13)!!)

    fun saveContribution(c: meshsurvey.core.community.Contribution) {
        db.execute("""INSERT OR REPLACE INTO contribution(session_id,destination,status,session_key,parts_json,acked,accepted_cells,cells,receipt,delete_token,
            uploaded_ms,error,next_retry_ms,updated_ms) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            listOf(c.sessionId, c.destination, c.status.name, c.sessionKey, c.partsJson, c.acked.sorted().joinToString(","), c.acceptedCells, c.cells,
                c.receipt, c.deleteToken, c.uploadedMs, c.error, c.nextRetryMs, c.updatedMs))
    }

    fun deleteContribution(sessionId: String, destination: String) {
        db.execute("DELETE FROM contribution WHERE session_id=? AND destination=?", listOf(sessionId, destination))
    }

    fun communityCache(area: String): Triple<String, String?, Long>? =
        db.query("SELECT version,fetched_ms FROM community_cache WHERE area=?", listOf(area)) { it.string(0) to it.long(1)!! }.firstOrNull()
            ?.let { (version, at) -> bigText("json", "community_cache", "area=?", area)?.let { Triple(it, version, at) } }
    fun saveCommunityCache(area: String, json: String, version: String?, fetchedMs: Long) {
        db.execute("INSERT OR REPLACE INTO community_cache(area,json,version,fetched_ms) VALUES(?,?,?,?)", listOf(area, json, version, fetchedMs))
    }

    // ---------------- per-session management ----------------

    /** Reception counts per session (for the session list). */
    fun observationCountsBySession(): Map<String, Int> =
        db.query("SELECT session_id, COUNT(*) FROM observation WHERE session_id IS NOT NULL GROUP BY session_id") { r -> r.string(0)!! to (r.int(1) ?: 0) }.toMap()

    /**
     * Deletes one survey session with its receptions and track points (own or imported). An active session is refused
     * (end it by disconnecting first). Returns false if nothing was deleted.
     */
    fun deleteSession(id: String): Boolean = db.transaction {
        val active = db.query("SELECT COUNT(*) FROM survey_session WHERE id=? AND status='ACTIVE' AND origin_device=''", listOf(id)) { it.int(0) ?: 0 }.first()
        if (active > 0) return@transaction false
        // the session's time span and owner, for the rows that are not tied to it by id (A/B tests, logging windows)
        val span = db.query("SELECT started_ms, COALESCE(ended_ms, started_ms), origin_device, receiver_node FROM survey_session WHERE id=?", listOf(id)) {
            SessionSpan(it.long(0)!!, it.long(1)!!, it.string(2).orEmpty(), it.long(3))
        }.firstOrNull()
        db.execute("DELETE FROM observation WHERE session_id=?", listOf(id))
        db.execute("DELETE FROM track_point WHERE session_id=?", listOf(id))
        db.execute("DELETE FROM clock_event WHERE session_id=?", listOf(id))
        db.execute("DELETE FROM probe WHERE session_id=?", listOf(id))
        if (span != null) {
            val (from, to, origin, rx) = span
            // test pings sent and heard by this session's radio carry exact positions too. Only that radio's: with two radios
            // in one app, the other radio's tests in the same hours belong to its own session. Rows with no radio recorded
            // (older data) go with any session that spans them, as before.
            fun radio(col: String) = if (rx == null) "" else " AND ($col IS NULL OR $col=?)"
            val radioArg = listOfNotNull(rx)
            db.execute("DELETE FROM test_tx WHERE origin_device=? AND sent_ms BETWEEN ? AND ?" + radio("from_node"), listOf(origin, from, to) + radioArg)
            db.execute("DELETE FROM test_rx WHERE origin_device=? AND rx_ms BETWEEN ? AND ?" + radio("to_node"), listOf(origin, from, to) + radioArg)
            db.execute("""DELETE FROM test_session WHERE origin_device=? AND started_ms BETWEEN ? AND ?
                ${radio("local_node")}
                AND NOT EXISTS (SELECT 1 FROM test_tx t WHERE t.test_session_id=test_session.id AND t.origin_device=test_session.origin_device)
                AND NOT EXISTS (SELECT 1 FROM test_rx r WHERE r.test_session_id=test_session.id AND r.origin_device=test_session.origin_device)""",
                listOf(origin, from, to) + radioArg)
            if (rx != null) db.execute("DELETE FROM logging_window WHERE origin_device=? AND receiver_node=? AND start_ms>=? AND end_ms<=?",
                listOf(origin, rx, from, to))
        }
        forgetUploadContents("session_id=?", listOf(id))
        db.execute("DELETE FROM survey_session WHERE id=?", listOf(id)) > 0
    }

    private data class SessionSpan(val from: Long, val to: Long, val origin: String, val rx: Long?)

    /**
     * Upload records of deleted data keep only what a withdrawal needs (destination, session key, token, receipt, status); the
     * frozen upload parts (the squares that were sent) are dropped, and records that cannot be withdrawn are removed.
     */
    private fun forgetUploadContents(where: String, args: List<Any?>) {
        db.execute("DELETE FROM contribution WHERE ($where) AND (delete_token IS NULL OR status='WITHDRAWN')", args)
        // an upload interrupted mid-way (app killed) can never resume once its session is gone: show it as what it is, so it
        // stays withdrawable (a part may be on the server even with no reply saved)
        db.execute("UPDATE contribution SET status=CASE WHEN acked<>'' THEN 'PARTIAL' ELSE 'FAILED' END WHERE ($where) AND status IN ('PENDING','UPLOADING')", args)
        db.execute("UPDATE contribution SET parts_json=NULL, acked='' WHERE $where", args)
    }

    // ---------------- coverage predictions ----------------

    data class StoredPrediction(val id: Long, val name: String, val fileName: String?, val importedMs: Long, val target: String?)

    fun insertPrediction(name: String, fileName: String?, geojson: String, nowMs: Long): Long =
        db.insert("INSERT INTO prediction(name,file_name,imported_ms,geojson) VALUES(?,?,?,?)", listOf(name, fileName, nowMs, geojson))
    fun predictions(): List<StoredPrediction> = db.query("SELECT id,name,file_name,imported_ms,target FROM prediction ORDER BY imported_ms DESC") { r ->
        StoredPrediction(r.long(0)!!, r.string(1)!!, r.string(2), r.long(3)!!, r.string(4))
    }
    fun predictionGeoJson(id: Long): String? = bigText("geojson", "prediction", "id=?", id)
    fun setPredictionTarget(id: Long, target: String?) { db.execute("UPDATE prediction SET target=? WHERE id=?", listOf(target, id)) }
    fun deletePrediction(id: Long) { db.execute("DELETE FROM prediction WHERE id=?", listOf(id)) }

    /**
     * Transmitters a prediction can be compared against, with how many receptions were heard directly from each:
     * Meshtastic by exact node ("mt:!xxxxxxxx", zero hops), MeshCore by key-prefix group ("mc:xx").
     */
    fun directTransmitters(): Map<String, Int> =
        db.query("""SELECT CASE WHEN heard_id LIKE 'mc:%' THEN substr(heard_id,1,5) ELSE heard_id END AS t, COUNT(*) FROM observation
            WHERE heard_id LIKE 'mt:!%' OR heard_id LIKE 'mc:%' GROUP BY t ORDER BY 2 DESC""") { r -> r.string(0)!! to (r.int(1) ?: 0) }.toMap()

    /** Distinct heard groups with reception counts (for the map's per-node filter). */
    fun heardGroupCounts(protocol: String? = null): Map<String, Int> {
        val args = ArrayList<Any?>()
        val w = "heard_id IS NOT NULL" + (protocol?.let { args += it; " AND protocol = ?" } ?: "")
        return db.query("SELECT $HEARD_GROUP_SQL AS g, COUNT(*) FROM observation WHERE $w GROUP BY g ORDER BY 2 DESC", args) { r ->
            r.string(0)!! to (r.int(1) ?: 0)
        }.toMap()
    }

    /** Which of [nodes] were heard (any receiver, any source) before [toMs]. Only node ids come back, so a long history stays cheap. */
    fun nodesHeardBefore(toMs: Long, nodes: Collection<Long>): Set<Long> =
        nodes.distinct().chunked(500).flatMap { part ->
            db.query("SELECT DISTINCT from_node FROM observation WHERE rx_ms < ? AND from_node IN (${part.joinToString(",") { "?" }})",
                listOf<Any?>(toMs) + part) { it.long(0)!! }
        }.toSet()

    fun countObservations(f: ObsFilter = ObsFilter()): Int {
        val args = ArrayList<Any?>()
        return db.query("SELECT COUNT(*) FROM observation WHERE ${where(f, args)}", args) { it.int(0) ?: 0 }.first()
    }

    fun insertTrack(t: TrackPoint): Long = db.insert(
        "INSERT OR IGNORE INTO track_point(session_id,ms,lat,lon,accuracy_m,radio_ready,source,origin_device) VALUES(?,?,?,?,?,?,?,?)",
        listOf(t.sessionId, t.ms, t.lat, t.lon, t.accuracyM, b(t.radioReady), t.source.name, o(t.originDevice))
    )

    /** [bbox] = latMin, latMax, lonMin, lonMax, as in [ObsFilter.bbox]. */
    fun track(fromMs: Long? = null, toMs: Long? = null, sessionId: String? = null, bbox: DoubleArray? = null): List<TrackPoint> {
        val w = ArrayList<String>(); val a = ArrayList<Any?>()
        fromMs?.let { w += "ms >= ?"; a += it }
        toMs?.let { w += "ms < ?"; a += it }
        sessionId?.let { w += "session_id = ?"; a += it }
        bbox?.let { bb -> w += "lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?"; a.addAll(listOf(bb[0], bb[1], bb[2], bb[3])) }
        return trackWhere("WHERE " + (if (w.isEmpty()) "1" else w.joinToString(" AND ")) + " ORDER BY ms", a)
    }

    private fun trackWhere(tail: String, a: List<Any?>): List<TrackPoint> {
        return db.query("SELECT id,session_id,ms,lat,lon,accuracy_m,radio_ready,source,origin_device FROM track_point $tail", a) { r ->
            TrackPoint(r.long(0)!!, r.string(1), r.long(2)!!, r.double(3)!!, r.double(4)!!, r.double(5), r.long(6) == 1L,
                Source.valueOf(r.string(7)!!), un(r.string(8)))
        }
    }

    /**
     * Review timeline: per receiver (device, node, protocol) and minute, the unique receptions (sender + packet id) in
     * [fromMs, toMs), split by path the way [meshsurvey.core.analysis.PairCompare.path] does (direct if any copy was direct).
     * Aggregated in the database so a long day never loads every reception.
     */
    fun minuteActivity(fromMs: Long, toMs: Long): List<meshsurvey.core.review.ReviewTimeline.Activity> = db.query(
        """SELECT origin_device, receiver_node, protocol, minute, COUNT(*), SUM(d), SUM(CASE WHEN d = 1 THEN 0 ELSE r END), MAX(last), MAX(best)
           FROM (SELECT origin_device, receiver_node, protocol, (rx_ms / 60000) AS minute, from_node, packet_id,
                        MAX(CASE WHEN hop_start IS NOT NULL THEN (hop_start = hop_limit) WHEN hops_away IS NOT NULL THEN (hops_away = 0) ELSE 0 END) AS d,
                        MAX(CASE WHEN hop_start IS NOT NULL THEN (hop_start <> hop_limit) WHEN hops_away IS NOT NULL THEN (hops_away > 0) ELSE 0 END) AS r,
                        MAX(rx_ms) AS last, MAX(snr) AS best
                 FROM observation WHERE rx_ms >= ? AND rx_ms < ?
                 GROUP BY origin_device, receiver_node, protocol, minute, from_node, packet_id)
           GROUP BY origin_device, receiver_node, protocol, minute ORDER BY minute""", listOf(fromMs, toMs)) { r ->
        meshsurvey.core.review.ReviewTimeline.Activity(
            meshsurvey.core.review.ReviewTimeline.observerKey(un(r.string(0)), r.long(1), r.string(2)),
            r.long(3)!! * 60_000L, r.int(4)!!, r.int(5) ?: 0, r.int(6) ?: 0, r.long(7)!!, r.double(8))
    }

    /** Logging windows that overlap [fromMs, toMs). */
    fun windowsBetween(fromMs: Long, toMs: Long): List<LoggingWindow> =
        db.query("SELECT start_ms,end_ms,origin_device,receiver_node FROM logging_window WHERE start_ms < ? AND end_ms >= ? ORDER BY start_ms",
            listOf(toMs, fromMs)) { LoggingWindow(it.long(0)!!, it.long(1)!!, un(it.string(2)), it.long(3)?.takeIf { n -> n != -1L }) }

    fun insertWindow(w: LoggingWindow) {
        db.execute("INSERT OR REPLACE INTO logging_window(start_ms,end_ms,origin_device,receiver_node) VALUES(?,?,?,?)",
            listOf(w.startMs, w.endMs, o(w.originDevice), w.receiverNode ?: -1L))
    }

    fun windows(originDevice: String? = null): List<LoggingWindow> =
        db.query("SELECT start_ms,end_ms,origin_device,receiver_node FROM logging_window WHERE origin_device=? ORDER BY start_ms", listOf(o(originDevice))) {
            LoggingWindow(it.long(0)!!, it.long(1)!!, un(it.string(2)), it.long(3)?.takeIf { n -> n != -1L })
        }

    fun allWindows(): List<LoggingWindow> =
        db.query("SELECT start_ms,end_ms,origin_device,receiver_node FROM logging_window ORDER BY start_ms", emptyList()) {
            LoggingWindow(it.long(0)!!, it.long(1)!!, un(it.string(2)), it.long(3)?.takeIf { n -> n != -1L })
        }

    // ---------------- A/B ----------------

    fun upsertTestDevice(d: TestDevice) {
        db.execute("INSERT OR REPLACE INTO test_device(node_num,label,added_ms) VALUES(?,?,?)", listOf(d.nodeNum, d.label, d.addedMs))
    }
    fun removeTestDevice(nodeNum: Long) { db.execute("DELETE FROM test_device WHERE node_num=?", listOf(nodeNum)) }
    fun testDevices(): List<TestDevice> =
        db.query("SELECT node_num,label,added_ms FROM test_device ORDER BY label") { TestDevice(it.long(0)!!, it.string(1)!!, it.long(2)!!) }

    fun insertTestSession(s: TestSession) {
        db.execute("""INSERT OR IGNORE INTO test_session(id,role,mode,peer_node,local_node,started_ms,ended_ms,interval_s,duration_s,end_reason,source,origin_device,preset,delivery_mode,
            participation,ref_code,air_util_tx_start,ch_util_start,air_util_tx_end,ch_util_end,planned_end_ms)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            listOf(s.id, s.role.name, s.mode.name, s.peerNode, s.localNode, s.startedMs, s.endedMs, s.intervalS, s.durationS, s.endReason,
                s.source.name, o(s.originDevice), s.preset, s.deliveryMode?.name, s.participation?.name, s.refCode,
                s.airUtilTxStart, s.chUtilStart, s.airUtilTxEnd, s.chUtilEnd, s.plannedEndMs))
        // a newer bundle from the same device ends a test imported while it was still running, so scoring uses its real end
        if (o(s.originDevice) != "" && s.endedMs != null)
            db.execute("""UPDATE test_session SET ended_ms=?, end_reason=?, air_util_tx_end=?, ch_util_end=?
                WHERE id=? AND role=? AND origin_device=? AND ended_ms IS NULL""",
                listOf(s.endedMs, s.endReason, s.airUtilTxEnd, s.chUtilEnd, s.id, s.role.name, o(s.originDevice)))
    }

    fun endTestSession(id: String, endedMs: Long, reason: String) {
        db.execute("UPDATE test_session SET ended_ms=?, end_reason=? WHERE id=? AND origin_device='' AND ended_ms IS NULL", listOf(endedMs, reason, id))
    }

    fun findTestTxByPacketId(packetId: Long, sinceMs: Long): TestTx? =
        testTxWhere("WHERE packet_id=? AND origin_device='' AND sent_ms >= ?", listOf(packetId, sinceMs)).lastOrNull()

    fun insertClockEvent(e: ClockEvent) {
        db.execute("INSERT INTO clock_event(wall_ms,kind,magnitude_ms,session_id) VALUES(?,?,?,?)", listOf(e.wallMs, e.kind.name, e.magnitudeMs, e.sessionId))
    }

    fun clockEvents(sessionId: String? = null): List<ClockEvent> {
        val a = ArrayList<Any?>()
        val w = sessionId?.let { a += it; "WHERE session_id=?" } ?: ""
        return db.query("SELECT id,wall_ms,kind,magnitude_ms,session_id FROM clock_event $w ORDER BY wall_ms", a) {
            ClockEvent(it.long(0)!!, it.long(1)!!, ClockEventKind.valueOf(it.string(2)!!), it.long(3)!!, it.string(4))
        }
    }

    fun testSessions(): List<TestSession> = db.query(
        """SELECT id,role,mode,peer_node,local_node,started_ms,ended_ms,interval_s,duration_s,end_reason,source,origin_device,preset,delivery_mode,
            participation,ref_code,air_util_tx_start,ch_util_start,air_util_tx_end,ch_util_end,planned_end_ms FROM test_session ORDER BY started_ms DESC"""
    ) { r ->
        TestSession(r.string(0)!!, TestRole.valueOf(r.string(1)!!), TestMode.valueOf(r.string(2)!!), r.long(3)!!, r.long(4), r.long(5)!!,
            r.long(6), r.int(7), r.int(8), r.string(9), Source.valueOf(r.string(10)!!), un(r.string(11)), r.string(12),
            r.string(13)?.let { DeliveryMode.valueOf(it) }, r.string(14)?.let { Participation.valueOf(it) }, r.int(15),
            r.double(16), r.double(17), r.double(18), r.double(19), r.long(20))
    }

    /** Records radio-reported airtime at session end (A) and closes it. */
    fun setTestSessionAirtimeEnd(id: String, airUtilTx: Double?, chUtil: Double?) {
        db.execute("UPDATE test_session SET air_util_tx_end=?, ch_util_end=? WHERE id=? AND origin_device=''", listOf(airUtilTx, chUtil, id))
    }

    fun insertTestTx(t: TestTx): Long = db.insert(
        """INSERT OR IGNORE INTO test_tx(test_session_id,seq,sent_ms,packet_id,to_node,from_node,lat,lon,accuracy_m,fix_age_ms,want_ack,status,status_ms,routing_error,source,origin_device,
            delivery_mode,hop_limit,preset,frequency_mhz,frequency_source,airtime_ms)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
        listOf(t.testSessionId, t.seq, t.sentMs, t.packetId, t.toNode, t.fromNode, t.lat, t.lon, t.accuracyM, t.fixAgeMs, b(t.wantAck),
            t.status.name, t.statusMs, t.routingError, t.source.name, o(t.originDevice), t.deliveryMode?.name, t.hopLimit, t.preset,
            t.frequencyMhz, t.frequencySource, t.airtimeMs)
    )

    // ---- active probes ----
    /** A probe that was never transmitted (STOP or RX-only before it reached the radio) leaves no point behind. */
    fun deleteProbe(id: String) { db.execute("DELETE FROM probe WHERE id=?", listOf(id)) }

    fun insertProbe(p: meshsurvey.core.probe.ProbeResult) {
        db.execute("""INSERT OR REPLACE INTO probe(id,session_id,radio_node,kind,sent_ms,lat,lon,accuracy_m,target,outcome,detail,heard_json,match_key)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            listOf(p.id, p.sessionId, p.radioNode, p.kind.name, p.sentMs, p.lat, p.lon, p.accuracyM, p.target, p.outcome.name, p.detail,
                meshsurvey.core.probe.ProbeJson.encode(p.heard), p.matchKey))
    }

    /** Positions of heard probes of [kinds] sent since [sinceMs] inside the box (Hybrid's smart pinging). */
    fun heardProbePositions(kinds: List<String>, sinceMs: Long, latMin: Double, latMax: Double, lonMin: Double, lonMax: Double): List<Pair<Double, Double>> {
        if (kinds.isEmpty()) return emptyList()
        val (loLat, hiLat) = minOf(latMin, latMax) to maxOf(latMin, latMax)
        val (loLon, hiLon) = minOf(lonMin, lonMax) to maxOf(lonMin, lonMax)
        return db.query("""SELECT lat, lon FROM probe WHERE outcome='HEARD' AND kind IN (${kinds.joinToString(",") { "?" }})
            AND sent_ms>=? AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ? LIMIT 50""",
            kinds + listOf(sinceMs, loLat, hiLat, loLon, hiLon)) { r -> (r.double(0) ?: 0.0) to (r.double(1) ?: 0.0) }
    }

    fun probes(sinceMs: Long = 0, untilMs: Long = Long.MAX_VALUE, limit: Int = 5000): List<meshsurvey.core.probe.ProbeResult> = db.query(
        """SELECT id,session_id,radio_node,kind,sent_ms,lat,lon,accuracy_m,target,outcome,detail,heard_json,match_key FROM probe
            WHERE sent_ms>=? AND sent_ms<=? ORDER BY sent_ms DESC LIMIT ?""", listOf(sinceMs, untilMs, limit)) { r -> probeRow(r) }

    /**
     * Probes that are evidence under [scope], newest first, with the scope applied in SQL before the LIMIT (toolkit M1):
     * a second radio's probes can't fill the cap or colour the chosen radio's squares. Each row is checked again with
     * [meshsurvey.core.map.Evidence.matchesProbe], so the SQL and the shared rule can't quietly drift apart.
     */
    fun mapProbes(sinceMs: Long, untilMs: Long, limit: Int, scope: meshsurvey.core.map.EvidenceScope): meshsurvey.core.map.Scoped<meshsurvey.core.probe.ProbeResult> {
        val kinds = meshsurvey.core.map.Evidence.probeKinds(scope.protocol).map { it.name }
        if (kinds.isEmpty()) return meshsurvey.core.map.Scoped(emptyList(), false)
        val rows = db.query(
            """SELECT p.id,p.session_id,p.radio_node,p.kind,p.sent_ms,p.lat,p.lon,p.accuracy_m,p.target,p.outcome,p.detail,p.heard_json,p.match_key,
                s.receiver_node FROM probe p LEFT JOIN survey_session s ON s.id = p.session_id
                WHERE p.sent_ms>=? AND p.sent_ms<=? AND p.lat IS NOT NULL AND p.lon IS NOT NULL
                AND p.kind IN (${kinds.joinToString(",") { "?" }})
                AND NOT (p.radio_node IS NOT NULL AND s.receiver_node IS NOT NULL AND p.radio_node <> s.receiver_node)
                AND (? IS NULL OR COALESCE(p.radio_node, s.receiver_node) = ?)
                AND (? IS NULL OR (p.accuracy_m IS NOT NULL AND p.accuracy_m >= 0 AND p.accuracy_m <= ?))
                ORDER BY p.sent_ms DESC LIMIT ?""",
            listOf<Any?>(sinceMs, untilMs) + kinds + listOf(scope.receiverNode, scope.receiverNode, scope.maxAccuracyM, scope.maxAccuracyM, limit + 1),
        ) { r -> probeRow(r) to r.long(13) }
        val kept = rows.filter { (p, rx) -> meshsurvey.core.map.Evidence.matchesProbe(p, scope, rx) }.map { it.first }
        return meshsurvey.core.map.Scoped(kept.take(limit), rows.size > limit)
    }

    private fun probeRow(r: SqlRow): meshsurvey.core.probe.ProbeResult =
        meshsurvey.core.probe.ProbeResult(
            id = r.string(0)!!, sessionId = r.string(1), radioNode = r.long(2),
            kind = meshsurvey.core.probe.ProbeKind.entries.firstOrNull { it.name == r.string(3) } ?: meshsurvey.core.probe.ProbeKind.MC_PING,
            sentMs = r.long(4) ?: 0, lat = r.double(5), lon = r.double(6), accuracyM = r.double(7), target = r.string(8),
            outcome = meshsurvey.core.probe.ProbeOutcome.entries.firstOrNull { it.name == r.string(9) } ?: meshsurvey.core.probe.ProbeOutcome.FAILED,
            detail = r.string(10), heard = meshsurvey.core.probe.ProbeJson.decode(r.string(11)), matchKey = r.string(12) ?: "",
        )

    fun updateTestTx(id: Long, status: TxStatus, statusMs: Long, routingError: String?) {
        db.execute("UPDATE test_tx SET status=?, status_ms=?, routing_error=? WHERE id=?", listOf(status.name, statusMs, routingError, id))
    }

    fun testTx(sessionId: String? = null): List<TestTx> {
        val a = ArrayList<Any?>()
        val w = sessionId?.let { a += it; "WHERE test_session_id=?" } ?: ""
        return testTxWhere(w, a)
    }

    /** Positioned tests in the time range, newest [limit], oldest first. Independent of the Map's receiver selector. */
    /** A/B test sends on the map. [sender] (the chosen receiver radio) is applied before the LIMIT; an unknown sender is then left out. */
    fun mapTestTx(fromMs: Long?, toMs: Long?, maxAccuracyM: Double?, limit: Int, sender: Long? = null): List<TestTx> =
        testTxWhere("""WHERE sent_ms >= ? AND sent_ms < ? AND lat IS NOT NULL AND lon IS NOT NULL
            AND (? IS NULL OR COALESCE(accuracy_m, 1e9) <= ?) AND (? IS NULL OR from_node = ?)""",
            listOf(fromMs ?: Long.MIN_VALUE, toMs ?: Long.MAX_VALUE, maxAccuracyM, maxAccuracyM, sender, sender, limit),
            "ORDER BY sent_ms DESC, id DESC LIMIT ?").asReversed()

    private fun testTxWhere(w: String, a: List<Any?>, order: String = "ORDER BY sent_ms"): List<TestTx> {
        return db.query("""SELECT id,test_session_id,seq,sent_ms,packet_id,to_node,from_node,lat,lon,accuracy_m,fix_age_ms,want_ack,status,status_ms,routing_error,source,origin_device,
            delivery_mode,hop_limit,preset,frequency_mhz,frequency_source,airtime_ms
            FROM test_tx $w $order""", a) { r ->
            TestTx(r.long(0)!!, r.string(1)!!, r.int(2)!!, r.long(3)!!, r.long(4), r.long(5)!!, r.long(6), r.double(7), r.double(8), r.double(9),
                r.long(10), r.long(11) == 1L, TxStatus.valueOf(r.string(12)!!), r.long(13), r.string(14), Source.valueOf(r.string(15)!!), un(r.string(16)),
                r.string(17)?.let { DeliveryMode.valueOf(it) }, r.int(18), r.string(19), r.double(20), r.string(21), r.double(22))
        }
    }

    fun insertTestRx(r: TestRx): Boolean = db.execute(
        """INSERT OR IGNORE INTO test_rx(test_session_id,seq,from_node,to_node,packet_id,rx_ms,sender_time_s,rssi,snr,hop_start,hop_limit,relay_byte,lat,lon,accuracy_m,source,origin_device,
            preset,frequency_mhz,frequency_source,ref_session_id,sender_lat,sender_lon)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
        listOf(r.testSessionId, r.seq, r.fromNode, r.toNode, r.packetId, r.rxMs, r.senderTimeS, r.rssi, r.snr, r.hopStart, r.hopLimit, r.relayByte,
            r.lat, r.lon, r.accuracyM, r.source.name, o(r.originDevice), r.preset, r.frequencyMhz, r.frequencySource, r.refSessionId,
            r.senderLat, r.senderLon)
    ) > 0

    fun testRx(sessionId: String? = null): List<TestRx> {
        val a = ArrayList<Any?>()
        val w = sessionId?.let { a += it; "WHERE test_session_id=?" } ?: ""
        return testRxWhere(w, a, "ORDER BY rx_ms")
    }

    /** Pings with a sender square in the time range, newest [limit], oldest first. `to_node` is the packet's destination, not the logging radio, so it is not filtered. */
    /** Where test senders were when this side heard them. [receiver] keeps only what that local radio heard, before the LIMIT. */
    fun mapPingSenders(fromMs: Long?, toMs: Long?, limit: Int, receiver: Long? = null): List<TestRx> =
        testRxWhere("""WHERE rx_ms >= ? AND rx_ms < ? AND sender_lat IS NOT NULL AND sender_lon IS NOT NULL AND (? IS NULL OR to_node = ?)""",
            listOf(fromMs ?: Long.MIN_VALUE, toMs ?: Long.MAX_VALUE, receiver, receiver, limit),
            "ORDER BY rx_ms DESC, id DESC LIMIT ?").asReversed()

    private fun testRxWhere(w: String, a: List<Any?>, order: String): List<TestRx> {
        return db.query("""SELECT id,test_session_id,seq,from_node,to_node,packet_id,rx_ms,sender_time_s,rssi,snr,hop_start,hop_limit,relay_byte,lat,lon,accuracy_m,source,origin_device,
            preset,frequency_mhz,frequency_source,ref_session_id,sender_lat,sender_lon
            FROM test_rx $w $order""", a) { r ->
            TestRx(r.long(0)!!, r.string(1)!!, r.int(2)!!, r.long(3)!!, r.long(4), r.long(5)!!, r.long(6)!!, r.long(7), r.int(8), r.double(9),
                r.int(10), r.int(11), r.int(12), r.double(13), r.double(14), r.double(15), Source.valueOf(r.string(16)!!), un(r.string(17)),
                r.string(18), r.double(19), r.string(20), r.string(21), r.double(22), r.double(23))
        }
    }

    // ---------------- node names (local display only, never uploaded) ----------------

    fun upsertNodeName(num: Long, longName: String?, shortName: String?, role: String?, nowMs: Long) {
        db.execute("""INSERT INTO node_name(node_num,long_name,short_name,role,updated_ms) VALUES(?,?,?,?,?)
            ON CONFLICT(node_num) DO UPDATE SET long_name=COALESCE(excluded.long_name,long_name),
            short_name=COALESCE(excluded.short_name,short_name), role=COALESCE(excluded.role,role), updated_ms=excluded.updated_ms""",
            listOf(num, longName, shortName, role, nowMs))
    }

    fun nodeNames(): Map<Long, NodeName> =
        db.query("SELECT node_num,long_name,short_name,role FROM node_name") { NodeName(it.long(0)!!, it.string(1), it.string(2), it.string(3)) }
            .associateBy { it.num }

    // ---------------- temporary preset changes ----------------

    fun insertPresetChange(c: PresetChange): Long = db.insert(
        """INSERT INTO preset_change(node_num,created_ms,original_raw,temp_raw,original_preset,target_preset,status,status_ms,auto_restore,note)
            VALUES(?,?,?,?,?,?,?,?,?,?)""",
        listOf(c.nodeNum, c.createdMs, c.originalRaw.toHex(), c.tempRaw.toHex(), c.originalPreset, c.targetPreset, c.status.name, c.statusMs,
            b(c.autoRestore), c.note))

    fun updatePresetChange(id: Long, status: PresetChangeStatus, statusMs: Long, note: String?) {
        db.execute("UPDATE preset_change SET status=?, status_ms=?, note=COALESCE(?, note) WHERE id=?", listOf(status.name, statusMs, note, id))
    }

    fun presetChanges(): List<PresetChange> = db.query(
        "SELECT id,node_num,created_ms,original_raw,temp_raw,original_preset,target_preset,status,status_ms,auto_restore,note FROM preset_change ORDER BY id"
    ) { r ->
        PresetChange(r.long(0)!!, r.long(1)!!, r.long(2)!!, r.string(3)!!.hexToBytes()!!, r.string(4)!!.hexToBytes()!!, r.string(5), r.string(6)!!,
            PresetChangeStatus.valueOf(r.string(7)!!), r.long(8)!!, r.long(9) == 1L, r.string(10))
    }

    // ---------------- imports ----------------

    fun findImport(sha256: String): ImportRecord? =
        db.query("SELECT sha256,imported_ms,origin_device,kind,rows FROM import_record WHERE sha256=?", listOf(sha256)) {
            ImportRecord(it.string(0)!!, it.long(1)!!, it.string(2), it.string(3)!!, it.int(4)!!)
        }.firstOrNull()

    fun insertImport(r: ImportRecord) {
        db.execute("INSERT INTO import_record(sha256,imported_ms,origin_device,kind,rows) VALUES(?,?,?,?,?)",
            listOf(r.sha256, r.importedMs, r.originDevice, r.kind, r.rows))
    }

    // ---------------- imported observations from other technologies ----------------

    /** Stores [rows]; a row whose id is already there is left as it was. Returns the ids that were new. */
    fun insertExternal(rows: List<meshsurvey.core.external.ExternalObservation>): Set<String> = db.transaction {
        val added = HashSet<String>()
        for (r in rows) {
            if (db.insert("""INSERT OR IGNORE INTO external_obs(id,technology,transport,provenance,measurement,event_id,identity_ns,identity,observer,
                source_ms,receive_ms,time_uncertainty_ms,lat,lon,position_source,observer_lat,observer_lon,rssi,snr,hops,detail,import_sha)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                listOf(r.id, r.technology, r.transport, r.provenance.name, r.measurement, r.eventId, r.identityNamespace, r.identity, r.observer,
                    r.sourceMs, r.receiveMs, r.timeUncertaintyMs, r.lat, r.lon, r.positionSource, r.observerLat, r.observerLon, r.rssi, r.snr,
                    r.hops?.toLong(), r.detail, r.importSha)) > 0) added += r.id
        }
        added
    }

    /** Imported rows of one technology (all when null), newest first, at most [limit]. */
    fun externalObservations(technology: String? = null, limit: Int = 5000): List<meshsurvey.core.external.ExternalObservation> =
        db.query("""SELECT id,technology,transport,provenance,measurement,event_id,identity_ns,identity,observer,source_ms,receive_ms,
            time_uncertainty_ms,lat,lon,position_source,observer_lat,observer_lon,rssi,snr,hops,detail,import_sha FROM external_obs
            WHERE (? IS NULL OR technology=?) ORDER BY source_ms DESC, id LIMIT ?""", listOf(technology, technology, limit.toLong())) { r ->
            meshsurvey.core.external.ExternalObservation(r.string(0)!!, r.string(1)!!, r.string(2)!!,
                runCatching { meshsurvey.core.external.Provenance.valueOf(r.string(3)!!) }.getOrDefault(meshsurvey.core.external.Provenance.NON_RADIO),
                r.string(4)!!, r.string(5)!!, r.string(6)!!, r.string(7)!!, r.string(8), r.long(9), r.long(10), r.long(11),
                r.double(12), r.double(13), r.string(14), r.double(15), r.double(16), r.double(17), r.double(18), r.int(19), r.string(20), r.string(21)!!)
        }

    fun externalCount(technology: String? = null): Int =
        db.query("SELECT COUNT(*) FROM external_obs WHERE (? IS NULL OR technology=?)", listOf(technology, technology)) { it.int(0) ?: 0 }.first()

    fun <T> transaction(block: () -> T): T = db.transaction(block)

    /**
     * Deletes everything logged or heard: receptions, tracks, tests, probes, heard node names and positions, predictions, the
     * community map cache, finished preset changes. Kept: settings, equipment profiles, test-device labels, a preset change whose
     * restore is not confirmed (the original radio config is needed to restore it), and upload records reduced to what a
     * withdrawal needs (see [forgetUploadContents]). Refused (false, nothing removed) while a survey session or an A/B test
     * is recording: its rows would be deleted while the logger keeps writing under them.
     */
    /** Counts successful [clearAll] calls, so in-memory caches of what was written (node names) know to start over. */
    var clearCount = 0
        private set

    fun clearAll(): Boolean = db.transaction {
        val recording = db.query("""SELECT (SELECT COUNT(*) FROM survey_session WHERE status='ACTIVE' AND origin_device='') +
            (SELECT COUNT(*) FROM test_session WHERE ended_ms IS NULL AND origin_device='')""") { it.int(0) ?: 0 }.first()
        if (recording > 0) return@transaction false
        listOf("observation", "track_point", "logging_window", "survey_session", "test_session", "test_tx", "test_rx", "import_record",
            "clock_event", "probe", "known_node", "node_name", "prediction", "community_cache", "external_obs")
            .forEach { db.execute("DELETE FROM $it") }
        db.execute("DELETE FROM preset_change WHERE status='RESTORED'")
        forgetUploadContents("1=1", emptyList())
        clearCount++
        true
    }

    /** Node numbers of this device's own radios: every radio that recorded a session here, and the registered test devices. */
    fun ownRadioNodes(): Set<Long> = db.query("""SELECT receiver_node FROM survey_session WHERE origin_device='' AND receiver_node IS NOT NULL
        UNION SELECT node_num FROM test_device""") { it.long(0) }.filterNotNull().toSet()

    /** Upload records whose session no longer exists here and that can still be withdrawn from the server. */
    fun orphanContributions(destination: String): List<meshsurvey.core.community.Contribution> =
        contributions(destination).values.let { all -> val ids = sessions().map { it.id }.toSet(); all.filter { it.sessionId !in ids } }
}

