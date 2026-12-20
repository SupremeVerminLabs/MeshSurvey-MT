package meshsurvey.core.external

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import meshsurvey.core.model.TrackPoint
import meshsurvey.core.store.SqlStore
import meshsurvey.core.util.Sha256

/**
 * Reads MeshSurvey's own Reticulum event export, version 1 (docs/RETICULUM_IMPORT.md). Reticulum has no standard event
 * export, so this format is ours: a header line naming the format, the Reticulum version and the instance's interfaces with
 * their configured types, then one announce per line. Producing the file (an announce handler on the user's own Reticulum
 * instance) is a separate piece of work and is not part of MeshSurvey; MeshSurvey never opens an RNode or a serial port for
 * Reticulum, and an import says nothing about USB control, Android radio control or LXMF.
 *
 * RF claims: an announce counts as heard over the air only when it arrived on an interface the header declares with a radio
 * type ([RADIO_TYPES]). Anything else (TCP, UDP, AutoInterface, I2P, a pipe, an interface the header does not list) is a
 * NON_RADIO observation: kept, shown in lists, never on an RF layer, and its RSSI or SNR is dropped. A radio announce can be
 * placed at the user's own MeshSurvey track position when a track point lies within [TRACK_MATCH_MS] of it.
 */
object ReticulumImport {
    const val TECHNOLOGY = "reticulum"
    const val FORMAT = "meshsurvey.reticulum.events"
    const val VERSION = 1
    const val TRACK_MATCH_MS = 30_000L
    val RADIO_TYPES = setOf("RNodeInterface", "RNodeMultiInterface", "KISSInterface", "AX25KISSInterface")

    data class Iface(val name: String, val type: String) { val radio: Boolean get() = type in RADIO_TYPES }
    data class Announce(val line: Int, val timeMs: Long, val destination: String, val aspect: String?, val name: String?, val iface: String?,
                        val hops: Int?, val rssi: Double?, val snr: Double?, val packetHash: String?)
    data class Parsed(val rnsVersion: String?, val interfaces: List<Iface>, val announces: List<Announce>, val otherEvents: Int,
                      val unreadable: Int, val error: String?)
    data class Result(val announces: Int, val overAir: Int, val notOverAir: Int, val placed: Int, val alreadyHad: Int, val otherEvents: Int,
                      val unreadable: Int, val error: String?) {
        val message: String get() = error ?: buildString {
            if (announces == 0 && alreadyHad == 0) append("No Reticulum announces found")
            else append("Imported $announces announces: $overAir heard over the air, $notOverAir on other interfaces (not radio)")
            if (placed > 0) append(", $placed placed on your track")
            if (alreadyHad > 0) append(", $alreadyHad were already here")
            if (otherEvents > 0) append(", $otherEvents other events skipped")
            if (unreadable > 0) append(", $unreadable lines could not be read")
        }
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val hexDest = Regex("^[0-9a-f]{32}$")

    fun parse(text: String): Parsed {
        val lines = text.lineSequence().withIndex().filter { it.value.isNotBlank() }.toList()
        val head = lines.firstOrNull()?.let { runCatching { json.parseToJsonElement(it.value) }.getOrNull() as? JsonObject }
        if (head == null || head.str("format") != FORMAT)
            return Parsed(null, emptyList(), emptyList(), 0, 0, "Not a MeshSurvey Reticulum event export: the first line should name the format $FORMAT")
        val v = head.num("version")?.toInt()
        if (v == null || v > VERSION)
            return Parsed(null, emptyList(), emptyList(), 0, 0, "This export is version ${v ?: "?"}; this app reads version $VERSION. Update MeshSurvey to read it.")
        val ifaces = (head["interfaces"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { o ->
            val n = o.str("name") ?: return@mapNotNull null; Iface(n, o.str("type") ?: "unknown")
        }.distinctBy { it.name }
        var other = 0; var bad = 0
        val out = ArrayList<Announce>()
        for ((i, l) in lines.drop(1)) {
            val o = runCatching { json.parseToJsonElement(l) }.getOrNull() as? JsonObject
            if (o == null) { bad++; continue }
            if (o.str("type") != "announce") { other++; continue }
            val t = o.num("unix")?.let { (it * 1000).toLong() } ?: IsoTime.parseMs(o.str("time"))
            val dest = o.str("destination")?.lowercase()
            if (t == null || dest == null || !hexDest.matches(dest)) { bad++; continue }
            out += Announce(i + 1, t, dest, o.str("aspect"), o.str("name")?.take(64), o.str("interface"), o.num("hops")?.toInt()?.takeIf { it in 0..128 },
                o.num("rssi"), o.num("snr"), o.str("packet_hash")?.lowercase())
        }
        return Parsed(head.str("rns_version"), ifaces, out, other, bad, null)
    }

    /** Rows for [p]; radio announces get a position from [track] (sorted by time) when one is close enough in time. */
    fun observations(p: Parsed, importSha: String, track: List<TrackPoint> = emptyList()): List<ExternalObservation> {
        val byName = p.interfaces.associateBy { it.name }
        return p.announces.map { a ->
            val iface = a.iface?.let { byName[it] }
            val radio = iface?.radio == true
            val eventId = "reticulum:" + (a.packetHash ?: "${a.destination}:${a.timeMs}")
            val at = if (radio) nearest(track, a.timeMs) else null
            ExternalObservation(
                id = "$eventId:${a.iface ?: "?"}", technology = TECHNOLOGY, transport = "file",
                provenance = if (radio) Provenance.LOCAL_RADIO else Provenance.NON_RADIO,
                measurement = "announce", eventId = eventId, identityNamespace = "rns_destination", identity = a.destination,
                observer = a.iface?.let { n -> "$n" + (iface?.type?.let { " ($it)" } ?: " (not declared in the export)") },
                sourceMs = a.timeMs, receiveMs = a.timeMs, timeUncertaintyMs = null,
                lat = null, lon = null,
                positionSource = at?.let { "your MeshSurvey track, ${kotlin.math.abs(it.ms - a.timeMs) / 1000} s from the announce" },
                observerLat = at?.lat, observerLon = at?.lon,
                rssi = if (radio) a.rssi else null, snr = if (radio) a.snr else null, hops = a.hops,
                detail = listOfNotNull(a.name?.let { "name $it" }, a.aspect?.let { "aspect $it" }, p.rnsVersion?.let { "RNS $it" })
                    .joinToString(" · ").ifEmpty { null },
                importSha = importSha,
            )
        }
    }

    private fun nearest(track: List<TrackPoint>, ms: Long): TrackPoint? =
        track.minByOrNull { kotlin.math.abs(it.ms - ms) }?.takeIf { kotlin.math.abs(it.ms - ms) <= TRACK_MATCH_MS }

    fun import(text: String, store: SqlStore): Result {
        val p = parse(text)
        if (p.error != null) return Result(0, 0, 0, 0, 0, 0, 0, p.error)
        val times = p.announces.map { it.timeMs }
        val track = if (times.isEmpty()) emptyList() else store.track(times.min() - TRACK_MATCH_MS, times.max() + TRACK_MATCH_MS)
            .filter { it.originDevice.isNullOrEmpty() && it.source == meshsurvey.core.model.Source.LOCAL_RF }   // this device's own real track
        val rows = observations(p, Sha256.hex(text.encodeToByteArray()), track)
        val added = store.insertExternal(rows)
        val new = rows.filter { it.id in added }
        return Result(new.map { it.eventId }.distinct().size, new.count { it.isRf }, new.count { !it.isRf }, new.count { it.observerLat != null },
            rows.size - added.size, p.otherEvents, p.unreadable, null)
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.num(k: String): Double? = (this[k] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.longOrNull?.toDouble() }
}
