package meshsurvey.core.external

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import meshsurvey.core.store.SqlStore
import meshsurvey.core.util.Sha256

/**
 * Reads saved ChirpStack v4 uplink events (the JSON an HTTP or MQTT integration delivers for event "up", as defined by
 * ChirpStack's integration.proto UplinkEvent with gw.UplinkRxInfo, in protobuf's JSON field names). A file may hold one event,
 * a JSON array of events, or one event per line. Nothing is fetched: no broker, no server, no login.
 *
 * One uplink heard by three gateways becomes one event and three observations: each gateway's RSSI and SNR stay its own, the
 * gateway's position is the observer's position (the device's position is unknown and stays empty), and the hop count is 0
 * (a LoRaWAN gateway hears the device directly; 1 when the event names a LoRaWAN relay). These rows never enter MeshSurvey's
 * own reception table, so they never mix with mesh receptions or their delivery figures.
 */
object ChirpStackImport {
    const val TECHNOLOGY = "lorawan"

    data class Uplink(
        val eventId: String,
        val devEui: String,
        val deviceName: String?,
        val timeMs: Long?,
        val fCnt: Long?,
        val frequencyHz: Long?,
        val relayed: Boolean,
        val gateways: List<GatewayRx>,
    )

    data class GatewayRx(val gatewayId: String, val rssi: Double?, val snr: Double?, val lat: Double?, val lon: Double?,
                         val gwTimeMs: Long?, val nsTimeMs: Long?)

    data class Parsed(val uplinks: List<Uplink>, val otherEvents: Int, val unreadable: Int, val olderFormat: Int)

    data class Result(val uplinks: Int, val observations: Int, val alreadyHad: Int, val otherEvents: Int, val unreadable: Int,
                      val olderFormat: Int) {
        val message: String get() = buildString {
            if (uplinks == 0 && alreadyHad == 0) append("No ChirpStack uplink events found")
            else append("Imported $uplinks uplinks with $observations gateway receptions")
            if (alreadyHad > 0) append(", $alreadyHad receptions were already here")
            if (otherEvents > 0) append(", $otherEvents other events skipped (only uplinks are read)")
            if (olderFormat > 0) append(", $olderFormat events look like ChirpStack v3 and were skipped")
            if (unreadable > 0) append(", $unreadable entries could not be read")
        }
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Events from [text]: a single object, an array, or one object per line. */
    fun events(text: String): Pair<List<JsonObject>, Int> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList<JsonObject>() to 0
        runCatching { json.parseToJsonElement(trimmed) }.getOrNull()?.let { el ->
            return when (el) {
                is JsonObject -> listOf(el) to 0
                is JsonArray -> el.filterIsInstance<JsonObject>() to el.count { it !is JsonObject }
                else -> emptyList<JsonObject>() to 1
            }
        }
        var bad = 0
        val out = trimmed.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { line ->
            (runCatching { json.parseToJsonElement(line) }.getOrNull() as? JsonObject).also { if (it == null) bad++ }
        }.toList()
        return out to bad
    }

    fun parse(text: String): Parsed {
        val (objs, bad) = events(text)
        var other = 0; var older = 0; var unreadable = bad
        val ups = ArrayList<Uplink>()
        for (raw in objs) {
            val e = unwrap(raw)
            when {
                e.has("rxInfo", "rx_info") && e.has("deviceInfo", "device_info") -> uplink(e)?.let { ups += it } ?: unreadable++
                e.has("rxInfo") && (e.has("devEUI") || e.has("applicationID")) -> older++
                e.has("deviceInfo", "device_info") -> other++
                else -> unreadable++
            }
        }
        return Parsed(ups.distinctBy { it.eventId }, other, unreadable, older)
    }

    /** Some tools save the MQTT message with its topic around the payload; read the payload. */
    private fun unwrap(o: JsonObject): JsonObject = (o["payload"] as? JsonObject)?.takeIf { it.has("deviceInfo", "device_info") } ?: o

    private fun uplink(e: JsonObject): Uplink? {
        val dev = e.obj("deviceInfo", "device_info") ?: return null
        val devEui = dev.str("devEui", "dev_eui")?.lowercase() ?: return null
        val timeMs = IsoTime.parseMs(e.str("time"))
        val fCnt = e.num("fCnt", "f_cnt")?.toLong()
        val dedup = e.str("deduplicationId", "deduplication_id")
            ?: "$devEui:${fCnt ?: "?"}:${timeMs ?: "?"}"
        val rx = (e["rxInfo"] ?: e["rx_info"]) as? JsonArray ?: return null
        val gws = rx.filterIsInstance<JsonObject>().mapNotNull { r ->
            val id = r.str("gatewayId", "gateway_id")?.lowercase() ?: return@mapNotNull null
            val loc = r.obj("location")
            val lat = loc?.num("latitude"); val lon = loc?.num("longitude")
            val hasPos = lat != null && lon != null && !(lat == 0.0 && lon == 0.0)
            GatewayRx(id, r.num("rssi"), r.num("snr"), if (hasPos) lat else null, if (hasPos) lon else null,
                IsoTime.parseMs(r.str("gwTime", "gw_time")), IsoTime.parseMs(r.str("nsTime", "ns_time")))
        }.distinctBy { it.gatewayId }
        if (gws.isEmpty()) return null
        val freq = e.obj("txInfo", "tx_info")?.num("frequency")?.toLong()
        val relayed = e.obj("relayRxInfo", "relay_rx_info") != null
        return Uplink(dedup, devEui, dev.str("deviceName", "device_name"), timeMs, fCnt, freq, relayed, gws)
    }

    /** One observation per gateway record. Ids are stable, so the same event imported again adds nothing. */
    fun observations(u: Uplink, importSha: String): List<ExternalObservation> = u.gateways.map { g ->
        ExternalObservation(
            id = "lorawan:${u.eventId}:${g.gatewayId}", technology = TECHNOLOGY, transport = "file",
            provenance = Provenance.NETWORK_SERVER, measurement = "uplink_gateway", eventId = "lorawan:${u.eventId}",
            identityNamespace = "deveui", identity = u.devEui, observer = "gw:${g.gatewayId}",
            sourceMs = u.timeMs, receiveMs = g.nsTimeMs ?: g.gwTimeMs, timeUncertaintyMs = null,
            lat = null, lon = null, positionSource = if (g.lat != null) "gateway location (network server)" else null,
            observerLat = g.lat, observerLon = g.lon, rssi = g.rssi, snr = g.snr, hops = if (u.relayed) 1 else 0,
            detail = listOfNotNull(u.deviceName?.let { "device $it" }, u.fCnt?.let { "fCnt $it" },
                u.frequencyHz?.let { "${it / 1000} kHz" }).joinToString(" · ").ifEmpty { null },
            importSha = importSha,
        )
    }

    fun import(text: String, store: SqlStore): Result {
        val p = parse(text)
        val sha = Sha256.hex(text.encodeToByteArray())
        val rows = p.uplinks.flatMap { observations(it, sha) }
        val added = store.insertExternal(rows)
        val newEvents = rows.filter { it.id in added }.map { it.eventId }.distinct().size
        return Result(newEvents, added.size, rows.size - added.size, p.otherEvents, p.unreadable, p.olderFormat)
    }

    // --- small JSON helpers that accept protobuf's camelCase and the original snake_case names ---
    private fun JsonObject.has(vararg k: String) = k.any { containsKey(it) }
    private fun JsonObject.obj(vararg k: String): JsonObject? = k.firstNotNullOfOrNull { this[it] as? JsonObject }
    private fun JsonObject.str(vararg k: String): String? = k.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }
    private fun JsonObject.num(vararg k: String): Double? = k.firstNotNullOfOrNull { el(it)?.let { p -> p.doubleOrNull ?: p.longOrNull?.toDouble() } }
    private fun JsonObject.el(k: String): JsonPrimitive? = this[k] as? JsonPrimitive
}
