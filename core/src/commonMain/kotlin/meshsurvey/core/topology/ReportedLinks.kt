package meshsurvey.core.topology

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import meshsurvey.core.proto.Wire
import meshsurvey.core.proto.all
import meshsurvey.core.proto.f

/**
 * Links other radios tell you about, kept between launches. Both are read-only: nothing here is sent to a radio.
 *
 * - [NeighbourReports]: Meshtastic nodes with the Neighbor Info module broadcast the nodes they hear directly. Each entry becomes
 *   a REPORTED "neighbour report" link from the neighbour to the node that reported it.
 * - [ContactPaths]: a MeshCore radio's contact list carries the route it learned to each contact (repeater hash prefixes, nearest
 *   first). Each route becomes a chain of REPORTED "contact path" links from your radio through the repeaters to the contact.
 */
object NeighbourReports {
    data class Neighbour(val node: Long, val snr: Double?)
    data class Report(val reporter: Long, val ms: Long, val neighbours: List<Neighbour>)

    const val META_KEY = "neighbour_reports"
    const val MAX_REPORTERS = 300
    const val MAX_NEIGHBOURS = 40
    const val KEEP_MS = 7 * 86_400_000L

    private fun valid(n: Long) = n in 1..0xfffffffeL

    /** NeighborInfo: node_id (1), last_sent_by_id (2), interval (3), neighbors (4: node_id 1, snr 2). Null if nothing usable. */
    fun decode(from: Long, payload: ByteArray, ms: Long): Report? {
        val f = try { Wire.parse(payload) } catch (_: Exception) { return null }
        val reporter = f.f(1)?.u32?.takeIf(::valid) ?: from.takeIf(::valid) ?: return null
        val ns = f.all(4).mapNotNull { e ->
            val b = e.bytes ?: return@mapNotNull null
            val n = try { Wire.parse(b) } catch (_: Exception) { return@mapNotNull null }
            val id = n.f(1)?.u32?.takeIf { valid(it) && it != reporter } ?: return@mapNotNull null
            Neighbour(id, n.f(2)?.float?.toDouble()?.takeIf { it.isFinite() && it in -40.0..40.0 })
        }.distinctBy { it.node }.take(MAX_NEIGHBOURS)
        return Report(reporter, ms, ns)
    }

    /** Keeps the newest report per reporter (an empty report replaces an older one: that node now hears nobody). */
    fun merge(old: List<Report>, r: Report, nowMs: Long): List<Report> =
        (listOf(r) + old.filter { it.reporter != r.reporter })
            .filter { nowMs - it.ms <= KEEP_MS }
            .sortedByDescending { it.ms }
            .take(MAX_REPORTERS)

    fun encode(list: List<Report>): String = buildJsonArray {
        list.forEach { r ->
            add(buildJsonObject {
                put("r", r.reporter); put("ms", r.ms)
                put("n", buildJsonArray { r.neighbours.forEach { n -> add(buildJsonArray { add(JsonPrimitive(n.node)); add(JsonPrimitive(n.snr)) }) } })
            })
        }
    }.toString()

    fun parse(text: String?): List<Report> {
        if (text == null) return emptyList()
        return try { (Json.parseToJsonElement(text) as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val r = (o["r"] as? JsonPrimitive)?.longOrNull?.takeIf(::valid) ?: return@mapNotNull null
            val ms = (o["ms"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            val ns = (o["n"] as? JsonArray)?.mapNotNull { p ->
                val a = p as? JsonArray ?: return@mapNotNull null
                val id = (a.getOrNull(0) as? JsonPrimitive)?.longOrNull?.takeIf(::valid) ?: return@mapNotNull null
                Neighbour(id, (a.getOrNull(1) as? JsonPrimitive)?.doubleOrNull)
            } ?: emptyList()
            Report(r, ms, ns)
        } } catch (_: Exception) { emptyList() }
    }

    fun load(getMeta: (String) -> String?): List<Report> = parse(getMeta(META_KEY))
    fun record(getMeta: (String) -> String?, setMeta: (String, String) -> Unit, r: Report, nowMs: Long) =
        setMeta(META_KEY, encode(merge(load(getMeta), r, nowMs)))
}

object ContactPaths {
    /** [contact] is the contact's public key in hex; [hops] are the repeater hash prefixes in hex, nearest to your radio first. */
    data class Path(val contact: String, val hops: List<String>, val ms: Long)

    const val META_KEY = "contact_paths"
    const val MAX_CONTACTS = 500
    const val KEEP_MS = 30 * 86_400_000L

    /**
     * out_path_len as the radio gives it: 0xFF (or any negative) = no route known yet (flood), 0 = heard directly; otherwise the low
     * six bits are the hop count and the top two bits the hash size minus one. Null when no route is known or the bytes don't fit.
     */
    fun hops(outPathLen: Int, outPath: ByteArray): List<String>? {
        val len = outPathLen and 0xff
        if (len == 0xff) return null
        val count = len and 0x3f
        val size = (len ushr 6) + 1
        if (count * size > outPath.size) return null
        return (0 until count).map { i -> outPath.copyOfRange(i * size, (i + 1) * size).joinToString("") { b -> (b.toInt() and 0xff).toString(16).padStart(2, '0') } }
    }

    fun merge(old: List<Path>, p: Path, nowMs: Long): List<Path> =
        (listOf(p) + old.filter { it.contact != p.contact })
            .filter { nowMs - it.ms <= KEEP_MS }
            .sortedByDescending { it.ms }
            .take(MAX_CONTACTS)

    fun encode(list: List<Path>): String = buildJsonArray {
        list.forEach { p -> add(buildJsonObject { put("c", p.contact); put("ms", p.ms); put("h", buildJsonArray { p.hops.forEach { add(JsonPrimitive(it)) } }) }) }
    }.toString()

    private val HEX = Regex("[0-9a-f]+")

    fun parse(text: String?): List<Path> {
        if (text == null) return emptyList()
        return try { (Json.parseToJsonElement(text) as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val c = (o["c"] as? JsonPrimitive)?.content?.lowercase()?.takeIf { it.length >= 12 && HEX.matches(it) } ?: return@mapNotNull null
            val ms = (o["ms"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            val h = (o["h"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.lowercase()?.takeIf { s -> s.isNotEmpty() && HEX.matches(s) } } ?: emptyList()
            Path(c, h, ms)
        } } catch (_: Exception) { emptyList() }
    }

    fun load(getMeta: (String) -> String?): List<Path> = parse(getMeta(META_KEY))
    fun record(getMeta: (String) -> String?, setMeta: (String, String) -> Unit, p: Path, nowMs: Long) =
        setMeta(META_KEY, encode(merge(load(getMeta), p, nowMs)))
}
