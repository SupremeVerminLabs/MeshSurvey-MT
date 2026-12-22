package meshsurvey.core.hardware

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** What kind of thing a catalog entry is. The builder groups and filters by this. */
enum class HwCategory(val label: String) {
    BASEBOARD("Base boards"),
    CORE("Cores"),
    MODULE("Modules and sensors"),
    DEVICE("Complete radios"),
    SOLAR_REPEATER("Solar repeaters"),
    HANDHELD("Handhelds"),
    DEV_BOARD("Development boards"),
    TRANSCEIVER("LoRa transceivers"),
    ANTENNA("Antennas"),
    FEEDLINE("Cable"),
    CONNECTOR("Connectors and adapters"),
    BATTERY("Batteries"),
    SOLAR_PANEL("Solar panels"),
    CHARGER("Chargers and power"),
    ENCLOSURE("Enclosures"),
    MOUNT("Mounts"),
    CUSTOM("Custom PCBs"),
}

/** How a part is drawn. A pack can give a model for each; anything missing falls back to a plain shape from the sizes. */
enum class VisualLevel(val label: String) {
    BARE("Bare board"),
    POPULATED("Populated board"),
    EXPLODED("Exploded"),
    ENCLOSED("In its case"),
    TRANSPARENT("See-through case"),
    DEPLOYED("Installed"),
    LOW("Simple"),
}

/**
 * One entry in the hardware catalog: a board, module, complete radio, antenna, cable, battery, panel, charger, case or mount.
 *
 * Every figure is optional. Built-in entries fill in only what is well known (a board's outline, a radio chip's top power);
 * the rest is left empty and shown as "not filled in" rather than guessed. Figures come from makers' pages and differ by
 * revision, so the screen always says to check the maker's page. Sizes are millimetres; power is milliamps at the stated volts.
 */
data class HwItem(
    val id: String,
    val category: HwCategory,
    val manufacturer: String,
    val model: String,
    val revision: String? = null,
    val summary: String = "",
    /** Width (X), depth (Z) and, when known, height (Y) in mm, matching the glTF axes the builder uses. */
    val sizeMm: List<Double>? = null,
    val massG: Double? = null,
    val connectors: List<HwConnector> = emptyList(),
    val mounts: List<HwMount> = emptyList(),
    val power: HwPower? = null,
    val radio: HwRadio? = null,
    val antenna: HwAntenna? = null,
    val feedline: HwFeedline? = null,
    val battery: HwBattery? = null,
    val solar: HwSolar? = null,
    val charger: HwCharger? = null,
    /** Firmware that lists this hardware, as named by the firmware project (Meshtastic, MeshCore, Reticulum ...). */
    val firmware: List<String> = emptyList(),
    /** Catalog ids or tags this works with (a core's base boards, a module's slots, a panel's charger). */
    val fitsWith: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    /** Price in US dollars when known; null when not filled in. Prices change, so the screen shows where it came from. */
    val costUsd: Double? = null,
    val costNote: String? = null,
    val links: List<HwLink> = emptyList(),
    /** Model or picture per visual level, by path inside the pack that brought it (or the device's builder files). */
    val assets: Map<VisualLevel, HwAsset> = emptyMap(),
    val icon: String? = null,
    val notes: String = "",
    /** Where this entry came from: "built-in", or the id of the pack or file that added it. */
    val source: String = BUILT_IN,
) {
    val name: String get() = listOfNotNull(manufacturer.takeIf { it.isNotBlank() }, model, revision?.let { "rev $it" }).joinToString(" ")

    companion object { const val BUILT_IN = "built-in" }
}

/** A named connector, with where it sits on the part in mm from the part's origin when known. */
data class HwConnector(val name: String, val kind: String, val atMm: List<Double>? = null)
/** A mounting hole or point in mm from the part's origin, with its hole size when known. */
data class HwMount(val name: String, val atMm: List<Double>? = null, val holeMm: Double? = null)

/**
 * Typical currents at [volts]: idle listening with the radio on, the extra while sending at full power, deep sleep, GPS and
 * screen. Rough figures that change with firmware and settings; a build can override them with measured ones.
 */
data class HwPower(
    val volts: Double = 3.7,
    val listenMa: Double? = null,
    val txExtraMa: Double? = null,
    val sleepMa: Double? = null,
    val gpsMa: Double? = null,
    val screenMa: Double? = null,
    val inputVolts: String? = null,
)

/** The LoRa side: chip, bands it covers and its highest output in dBm at the chip. */
data class HwRadio(val chip: String, val bandsMhz: List<String> = emptyList(), val maxTxDbm: Double? = null, val protocols: List<String> = emptyList())
data class HwAntenna(
    val gainDbi: Double? = null, val bandMhz: String? = null, val connector: String? = null, val kind: String? = null, val lengthMm: Double? = null,
    /** Half-power beam widths in degrees: across (horizontal; 360 for an omni) and up and down (vertical). */
    val beamH: Double? = null, val beamV: Double? = null,
    /** How far the main beam points below the horizon, in degrees (electrical plus mechanical). */
    val downtiltDeg: Double? = null,
) {
    /**
     * Rough gain toward a direction [elevationDeg] above the horizon and [offAxisDeg] off the beam's heading, from the beam
     * widths: a Gaussian main lobe (3 dB down at half the beam width) with a floor 25 dB under the peak. A model for
     * planning, not a measured pattern; null when the gain or the vertical beam width isn't filled in.
     */
    fun gainToward(elevationDeg: Double, offAxisDeg: Double = 0.0): Double? {
        val g = gainDbi ?: return null
        val v = beamV ?: return null
        val tilt = downtiltDeg ?: 0.0
        fun loss(angle: Double, beam: Double) = 3.0 * (2 * angle / beam) * (2 * angle / beam)
        val dv = loss(elevationDeg + tilt, v)
        val h = beamH ?: 360.0
        val off = ((offAxisDeg % 360) + 540) % 360 - 180
        val dh = if (h >= 360) 0.0 else loss(off, h)
        return g - minOf(25.0, dv + dh)
    }
}
/** A cable: its type (matching the RF calculator's list where it can) and length in metres. */
data class HwFeedline(val coax: String, val metres: Double? = null)
data class HwBattery(val mah: Double, val volts: Double, val chemistry: String)
data class HwSolar(val watts: Double, val volts: Double? = null)
/** Charger efficiency, panel to battery, including wiring and the panel angle (0.6 for a simple board charger, 0.75 MPPT). */
data class HwCharger(val efficiency: Double, val kind: String)
data class HwLink(val label: String, val url: String, val affiliate: Boolean = false)

/**
 * A model or picture for one visual level. [path] is inside the pack. [offsetMm] and [rotationDeg] place it relative to the
 * part's origin (the same origin the sizes use); [scaleToMeters] is what one unit of the file is in metres (1 for glTF).
 */
data class HwAsset(val path: String, val offsetMm: List<Double>? = null, val rotationDeg: List<Double>? = null, val scaleToMeters: Double = 1.0,
                   /** The pack the file lives in (set when read), so a model added to a built-in entry is still found. */
                   val pack: String = "")

/**
 * Reads and writes catalog entries as JSON: the built-in list, packs, and the hardware files people write themselves.
 * Unknown fields are ignored and bad entries are skipped with a plain note, so one mistake never hides the rest.
 */
object HwJson {
    class Parsed(val items: List<HwItem>, val problems: List<String>)

    private val json = Json { ignoreUnknownKeys = true }

    /** Reads a list of entries: either a JSON array, or an object with an "items" array. [source] is stamped on each entry. */
    fun parse(text: String, source: String): Parsed {
        val root = runCatching { json.parseToJsonElement(text) }.getOrElse { return Parsed(emptyList(), listOf("Not valid JSON: ${it.message}")) }
        val arr = when (root) {
            is JsonArray -> root
            is JsonObject -> root["items"] as? JsonArray ?: return Parsed(emptyList(), listOf("No \"items\" list in the file"))
            else -> return Parsed(emptyList(), listOf("Expected a list of hardware entries"))
        }
        val problems = mutableListOf<String>()
        val items = arr.mapIndexedNotNull { i, el ->
            val o = el as? JsonObject ?: run { problems += "Entry ${i + 1} isn't an object"; return@mapIndexedNotNull null }
            runCatching { item(o, source) }.getOrElse { problems += "Entry ${i + 1} (${o.str("id") ?: "no id"}): ${it.message}"; null }
        }
        return Parsed(items, problems)
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull?.takeIf { it.isFinite() }
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    private fun JsonObject.strs(k: String) = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } } ?: emptyList()
    private fun JsonObject.nums(k: String, n: Int) = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }?.takeIf { it.size == n && it.all { d -> d.isFinite() } }
    private fun JsonObject.objs(k: String) = (this[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

    private val ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")

    private fun item(o: JsonObject, source: String): HwItem {
        val id = o.str("id") ?: throw IllegalArgumentException("missing id")
        require(ID.matches(id)) { "id may use letters, digits, dot, dash and underscore only" }
        val cat = o.str("category")?.let { c -> HwCategory.entries.firstOrNull { it.name.equals(c, true) } } ?: throw IllegalArgumentException("unknown category ${o.str("category")}")
        val model = o.str("model") ?: throw IllegalArgumentException("missing model")
        val size = (o.nums("sizeMm", 3) ?: o.nums("sizeMm", 2))?.also { s -> require(s.all { it > 0 && it < 5000 }) { "sizes must be between 0 and 5000 mm" } }
        val power = o.obj("power")?.let { p -> HwPower(p.num("volts") ?: 3.7, p.num("listenMa"), p.num("txExtraMa"), p.num("sleepMa"), p.num("gpsMa"), p.num("screenMa"), p.str("inputVolts")) }
        val radio = o.obj("radio")?.let { r -> HwRadio(r.str("chip") ?: "", r.strs("bandsMhz"), r.num("maxTxDbm"), r.strs("protocols")) }
        val ant = o.obj("antenna")?.let { a -> HwAntenna(a.num("gainDbi"), a.str("bandMhz"), a.str("connector"), a.str("kind"), a.num("lengthMm"),
            a.num("beamH")?.takeIf { it in 1.0..360.0 }, a.num("beamV")?.takeIf { it in 1.0..180.0 }, a.num("downtiltDeg")?.takeIf { it in -90.0..90.0 }) }
        val feed = o.obj("feedline")?.let { f -> HwFeedline(f.str("coax") ?: throw IllegalArgumentException("feedline needs coax"), f.num("metres")) }
        val batt = o.obj("battery")?.let { b ->
            HwBattery(b.num("mah")?.takeIf { it > 0 } ?: throw IllegalArgumentException("battery needs mah"), b.num("volts") ?: 3.7, b.str("chemistry") ?: "Li-ion")
        }
        val sol = o.obj("solar")?.let { s -> HwSolar(s.num("watts")?.takeIf { it > 0 } ?: throw IllegalArgumentException("solar needs watts"), s.num("volts")) }
        val chg = o.obj("charger")?.let { c -> HwCharger((c.num("efficiency") ?: 0.6).coerceIn(0.05, 1.0), c.str("kind") ?: "charger") }
        val links = o.objs("links").mapNotNull { l ->
            val url = l.str("url")?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            HwLink(l.str("label") ?: "Maker's page", url, (l["affiliate"] as? JsonPrimitive)?.booleanOrNull ?: false)
        }
        val assets = o.obj("assets")?.mapNotNull { (k, v) ->
            val level = VisualLevel.entries.firstOrNull { it.name.equals(k, true) } ?: return@mapNotNull null
            val a = v as? JsonObject ?: return@mapNotNull null
            val path = a.str("path")?.takeIf { safePath(it) } ?: return@mapNotNull null
            level to HwAsset(path, a.nums("offsetMm", 3), a.nums("rotationDeg", 3), a.num("scaleToMeters")?.takeIf { it > 0 } ?: 1.0, source)
        }?.toMap() ?: emptyMap()
        return HwItem(
            id, cat, o.str("manufacturer") ?: "", model, o.str("revision"), o.str("summary") ?: "", size, o.num("massG"),
            o.objs("connectors").mapNotNull { c -> c.str("name")?.let { HwConnector(it, c.str("kind") ?: "", c.nums("atMm", 3)) } },
            o.objs("mounts").mapNotNull { m -> m.str("name")?.let { HwMount(it, m.nums("atMm", 3), m.num("holeMm")) } },
            power, radio, ant, feed, batt, sol, chg, o.strs("firmware"), o.strs("fitsWith"), o.strs("tags"),
            o.num("costUsd")?.takeIf { it >= 0 }, o.str("costNote"), links, assets, o.str("icon")?.takeIf { safePath(it) }, o.str("notes") ?: "", source,
        )
    }

    /** A pack path: relative, forward slashes, no ".." or absolute parts. */
    fun safePath(p: String): Boolean = p.isNotBlank() && p.length < 200 && !p.startsWith("/") && !p.contains('\\') && !p.contains(':') &&
        p.split('/').none { it.isEmpty() || it == "." || it == ".." }

    fun write(items: List<HwItem>): String = buildJsonObject {
        put("format", "meshsurvey-hardware")
        put("version", 1)
        put("items", buildJsonArray { items.forEach { add(toJson(it)) } })
    }.toString()

    private fun nums(l: List<Double>) = JsonArray(l.map { JsonPrimitive(it) })
    private fun strs(l: List<String>) = JsonArray(l.map { JsonPrimitive(it) })

    fun toJson(i: HwItem): JsonElement = buildJsonObject {
        put("id", i.id); put("category", i.category.name); put("manufacturer", i.manufacturer); put("model", i.model)
        i.revision?.let { put("revision", it) }
        if (i.summary.isNotBlank()) put("summary", i.summary)
        i.sizeMm?.let { put("sizeMm", nums(it)) }
        i.massG?.let { put("massG", it) }
        if (i.connectors.isNotEmpty()) put("connectors", JsonArray(i.connectors.map { c -> buildJsonObject { put("name", c.name); put("kind", c.kind); c.atMm?.let { put("atMm", nums(it)) } } }))
        if (i.mounts.isNotEmpty()) put("mounts", JsonArray(i.mounts.map { m -> buildJsonObject { put("name", m.name); m.atMm?.let { put("atMm", nums(it)) }; m.holeMm?.let { put("holeMm", it) } } }))
        i.power?.let { p -> put("power", buildJsonObject {
            put("volts", p.volts); p.listenMa?.let { put("listenMa", it) }; p.txExtraMa?.let { put("txExtraMa", it) }; p.sleepMa?.let { put("sleepMa", it) }
            p.gpsMa?.let { put("gpsMa", it) }; p.screenMa?.let { put("screenMa", it) }; p.inputVolts?.let { put("inputVolts", it) } }) }
        i.radio?.let { r -> put("radio", buildJsonObject { put("chip", r.chip); if (r.bandsMhz.isNotEmpty()) put("bandsMhz", strs(r.bandsMhz)); r.maxTxDbm?.let { put("maxTxDbm", it) }
            if (r.protocols.isNotEmpty()) put("protocols", strs(r.protocols)) }) }
        i.antenna?.let { a -> put("antenna", buildJsonObject { a.gainDbi?.let { put("gainDbi", it) }; a.bandMhz?.let { put("bandMhz", it) }; a.connector?.let { put("connector", it) }
            a.kind?.let { put("kind", it) }; a.lengthMm?.let { put("lengthMm", it) }
            a.beamH?.let { put("beamH", it) }; a.beamV?.let { put("beamV", it) }; a.downtiltDeg?.let { put("downtiltDeg", it) } }) }
        i.feedline?.let { f -> put("feedline", buildJsonObject { put("coax", f.coax); f.metres?.let { put("metres", it) } }) }
        i.battery?.let { b -> put("battery", buildJsonObject { put("mah", b.mah); put("volts", b.volts); put("chemistry", b.chemistry) }) }
        i.solar?.let { s -> put("solar", buildJsonObject { put("watts", s.watts); s.volts?.let { put("volts", it) } }) }
        i.charger?.let { c -> put("charger", buildJsonObject { put("efficiency", c.efficiency); put("kind", c.kind) }) }
        if (i.firmware.isNotEmpty()) put("firmware", strs(i.firmware))
        if (i.fitsWith.isNotEmpty()) put("fitsWith", strs(i.fitsWith))
        if (i.tags.isNotEmpty()) put("tags", strs(i.tags))
        i.costUsd?.let { put("costUsd", it) }; i.costNote?.let { put("costNote", it) }
        if (i.links.isNotEmpty()) put("links", JsonArray(i.links.map { l -> buildJsonObject { put("label", l.label); put("url", l.url); if (l.affiliate) put("affiliate", true) } }))
        if (i.assets.isNotEmpty()) put("assets", buildJsonObject {
            i.assets.forEach { (lv, a) -> put(lv.name.lowercase(), buildJsonObject {
                put("path", a.path); a.offsetMm?.let { put("offsetMm", nums(it)) }; a.rotationDeg?.let { put("rotationDeg", nums(it)) }
                if (a.scaleToMeters != 1.0) put("scaleToMeters", a.scaleToMeters) }) } })
        i.icon?.let { put("icon", it) }
        if (i.notes.isNotBlank()) put("notes", i.notes)
    }

    @Suppress("unused") private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
}

/**
 * The catalog the builder shows: built-in entries, then entries from packs, then the user's own files. A later source with
 * the same id replaces an earlier one (so a pack can add a model to a built-in board), and the screen names where each came from.
 */
class HardwareCatalog(layers: List<List<HwItem>>) {
    val items: List<HwItem>
    init {
        val byId = LinkedHashMap<String, HwItem>()
        for (layer in layers) for (it in layer) byId[it.id] = byId[it.id]?.let { old -> merge(old, it) } ?: it
        items = byId.values.toList()
    }

    operator fun get(id: String): HwItem? = items.firstOrNull { it.id == id }
    fun inCategory(c: HwCategory) = items.filter { it.category == c }
    val categories: List<HwCategory> get() = HwCategory.entries.filter { c -> items.any { it.category == c } }

    /** Case-insensitive search over name, summary and tags. */
    fun search(text: String, category: HwCategory? = null): List<HwItem> {
        val words = text.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return items.filter { i ->
            (category == null || i.category == category) &&
                words.all { w -> (i.name + " " + i.summary + " " + i.tags.joinToString(" ") + " " + (i.radio?.chip ?: "")).lowercase().contains(w) }
        }
    }

    companion object {
        /**
         * A later entry for the same id replaces the earlier one, but fills only what it gives: a pack that adds models to
         * a built-in board keeps the board's figures, and its own figures win where it has them.
         */
        fun merge(old: HwItem, new: HwItem): HwItem = new.copy(
            revision = new.revision ?: old.revision,
            summary = new.summary.ifBlank { old.summary },
            sizeMm = new.sizeMm ?: old.sizeMm, massG = new.massG ?: old.massG,
            connectors = new.connectors.ifEmpty { old.connectors }, mounts = new.mounts.ifEmpty { old.mounts },
            power = new.power ?: old.power, radio = new.radio ?: old.radio, antenna = new.antenna ?: old.antenna,
            feedline = new.feedline ?: old.feedline, battery = new.battery ?: old.battery, solar = new.solar ?: old.solar,
            charger = new.charger ?: old.charger, firmware = new.firmware.ifEmpty { old.firmware },
            fitsWith = new.fitsWith.ifEmpty { old.fitsWith }, tags = (old.tags + new.tags).distinct(),
            costUsd = new.costUsd ?: old.costUsd, costNote = new.costNote ?: old.costNote,
            links = (old.links + new.links).distinctBy { it.url }, assets = old.assets + new.assets, icon = new.icon ?: old.icon,
            notes = new.notes.ifBlank { old.notes },
        )
    }
}
