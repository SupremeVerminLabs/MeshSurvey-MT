package meshsurvey.core.hardware

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import meshsurvey.core.util.Sha256

/**
 * Hardware packs: a folder of models, pictures and catalog entries that another tool (or person) makes and the app picks up
 * without being rebuilt. A pack is checked before it is used and kept only on this device.
 *
 * Three layouts are read:
 * - **MeshSurvey pack**: a `pack.json` with `"format": "meshsurvey-hardware-pack"`, an `id`, a `name`, the catalog `items`
 *   (same fields as [HwJson]) and `files`, a map of every other file to its SHA-256.
 * - **Sidecar pack** (the WisBlock hand-off): a `Batch*.json` manifest with `parts` and `sha256`, beside schema 2 sidecars
 *   (`SKU.json`), models (`SKU.glb`) and pictures (`SKU.png`). Catalog entries are made from the sidecars.
 * - **Catalog pack** (packs 12 and 13): `manifest.json` naming `hardware/index.json`, read by [CatalogPack].
 * - **Loose sidecars** with no manifest: read the same way, without checksums, and the screen says so.
 *
 * Checksums catch damaged or mixed-up files; they don't prove who made a pack. Nothing in a pack is ever run.
 */
object HardwarePacks {
    const val FORMAT = "meshsurvey-hardware-pack"
    const val MAX_FILE_BYTES = 12L * 1024 * 1024
    const val MAX_PACK_BYTES = 96L * 1024 * 1024
    const val MAX_FILES = 800
    private val ALLOWED = setOf("glb", "gltf", "bin", "png", "jpg", "jpeg", "webp", "json", "txt", "md", "license") // .license: plain licence text, kept with credits

    /** A pack that passed its checks: what goes in the catalog, which files it keeps, and plain notes for the screen. */
    class Staged(
        val id: String,
        val name: String,
        val version: Int,
        val items: List<HwItem>,
        /** Sidecars by SKU, for packs that carry builder parts. */
        val sidecars: Map<String, String>,
        /** Every file kept, with its SHA-256. */
        val files: Map<String, String>,
        val deviceOnly: Boolean,
        val checked: Boolean,
        val notes: List<String>,
    ) {
        /** Same id and the same files with the same checksums: importing again changes nothing. */
        fun sameAs(other: Staged) = id == other.id && files == other.files
    }

    class Rejected(message: String) : Exception(message)

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Checks [files] (path to bytes, as picked or as found in a folder) and returns the pack, or throws [Rejected] with a
     * plain reason. Paths must be relative with no "..", and file kinds are limited to models, pictures and text.
     */
    const val DEFAULT_NAME = "Hardware pack"

    fun stage(picked: Map<String, ByteArray>, fallbackName: String = DEFAULT_NAME): Staged {
        if (picked.isEmpty()) throw Rejected("No files picked")
        val all = stripTopFolder(picked)
        val skipped = all.keys.filter { it.substringAfterLast('.', "").lowercase() !in ALLOWED }
        val files = all - skipped.toSet()
        if (files.isEmpty()) throw Rejected("None of the picked files are models, pictures or text")
        if (files.size > MAX_FILES) throw Rejected("Too many files (${files.size}); a pack can hold $MAX_FILES")
        var total = 0L
        for ((path, bytes) in files) {
            if (!HwJson.safePath(path)) throw Rejected("$path isn't a plain file name inside the pack")
            if (bytes.size > MAX_FILE_BYTES) throw Rejected("$path is over ${MAX_FILE_BYTES / 1024 / 1024} MB")
            total += bytes.size
        }
        if (total > MAX_PACK_BYTES) throw Rejected("The pack is over ${MAX_PACK_BYTES / 1024 / 1024} MB")
        val lower = files.keys.groupBy { it.lowercase() }.filterValues { it.size > 1 }
        if (lower.isNotEmpty()) throw Rejected("Two files differ only by capital letters: ${lower.values.first().joinToString()}")

        val text = { p: String -> files.getValue(p).decodeToString() }
        val catalogManifest = files.keys.firstOrNull { it == "manifest.json" && CatalogPack.isCatalogManifest(text(it)) }
        val staged = if ("pack.json" in files) ownPack("pack.json", files, text) else if (catalogManifest != null) CatalogPack.stage(catalogManifest, files, text) else {
            val manifests = files.keys.filter { p ->
                p.endsWith(".json", true) && runCatching { (json.parseToJsonElement(text(p)) as? JsonObject)?.let { it["sha256"] is JsonObject && it["parts"] is JsonArray } }.getOrNull() == true
            }
            sidecarPack(files, text, manifests, fallbackName)
        }
        if (skipped.isEmpty()) return staged
        return Staged(staged.id, staged.name, staged.version, staged.items, staged.sidecars, staged.files, staged.deviceOnly, staged.checked,
            staged.notes + "Left out ${skipped.size} file(s) that aren't models, pictures or text (nothing in a pack is run): ${skipped.take(4).joinToString()}")
    }

    /**
     * A catalog pack that comes with the app: [listing] holds "sha256  path" for every bundled file, and [text] reads one of
     * them. Only the manifest and catalog are read; null when the app has no such pack or it can't be read.
     */
    fun stageBuiltIn(listing: String, text: (String) -> String?): Staged? = CatalogPack.stageBuiltIn(listing, text)

    /** When every file sits in one folder (a pack unzipped into its own folder), drop that folder from the names. */
    fun stripTopFolder(files: Map<String, ByteArray>): Map<String, ByteArray> {
        val tops = files.keys.map { it.substringBefore('/', "") }.toSet()
        if (tops.size != 1 || tops.first().isEmpty() || files.keys.any { '/' !in it }) return files
        val top = tops.first() + "/"
        return files.mapKeys { it.key.removePrefix(top) }
    }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun verify(files: Map<String, ByteArray>, listed: Map<String, String>, owner: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((path, want) in listed) {
            val bytes = files[path] ?: throw Rejected("$path is listed in $owner but wasn't picked")
            val got = Sha256.hex(bytes)
            if (!got.equals(want, ignoreCase = true)) throw Rejected("$path doesn't match its checksum in $owner, so it may be damaged or a different version")
            out[path] = got
        }
        return out
    }

    private fun ownPack(manifestPath: String, files: Map<String, ByteArray>, text: (String) -> String): Staged {
        val o = runCatching { json.parseToJsonElement(text(manifestPath)) as JsonObject }.getOrElse { throw Rejected("pack.json isn't valid JSON") }
        if (o.s("format") != FORMAT) throw Rejected("pack.json doesn't say it's a MeshSurvey hardware pack")
        val id = o.s("id")?.takeIf { ID.matches(it) } ?: throw Rejected("pack.json needs an id (letters, digits, dot, dash, underscore)")
        val listed = (o["files"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap() ?: emptyMap()
        listed.keys.firstOrNull { !HwJson.safePath(it) }?.let { throw Rejected("$it isn't a plain file name inside the pack") }
        val checked = verify(files, listed, "pack.json")
        val extra = files.keys.filter { it != manifestPath && it !in listed }
        val parsed = HwJson.parse(buildJsonObject { put("items", o["items"] ?: JsonArray(emptyList())) }.toString(), id)
        val notes = buildList {
            addAll(parsed.problems)
            if (extra.isNotEmpty()) add("Left out ${extra.size} file(s) not listed in pack.json: ${extra.take(3).joinToString()}")
            parsed.items.forEach { i -> i.assets.values.forEach { a -> if (a.path !in checked) add("${i.id}: ${a.path} isn't in the pack") } }
        }
        if (parsed.items.isEmpty()) throw Rejected("pack.json has no usable hardware entries" + (parsed.problems.firstOrNull()?.let { ": $it" } ?: ""))
        val sidecars = checked.keys.filter { it.endsWith(".json", true) }.mapNotNull { p ->
            runCatching { PartSidecar.parse(text(p)) }.getOrNull()?.takeIf { it.schemaVersion == 2 }?.let { it.sku to text(p) }
        }.toMap()
        return Staged(id, o.s("name") ?: id, (o["version"] as? JsonPrimitive)?.intOrNull ?: 1, parsed.items, sidecars, checked,
            o.s("distribution") == "device-only", listed.isNotEmpty(), notes)
    }

    private val ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")

    private fun sidecarPack(files: Map<String, ByteArray>, text: (String) -> String, manifests: List<String>, fallbackName: String): Staged {
        val checked = LinkedHashMap<String, String>()
        var deviceOnly = false
        val notes = mutableListOf<String>()
        val partsListed = LinkedHashSet<String>()
        val manifestNames = mutableListOf<String>()
        for (m in manifests) {
            val o = json.parseToJsonElement(text(m)) as JsonObject
            val listed = (o["sha256"] as JsonObject).mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
            checked += verify(files, listed, m.substringAfterLast('/'))
            (o["parts"] as JsonArray).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.forEach { partsListed += it }
            if (o.s("distribution") == "device-only") deviceOnly = true
            manifestNames += m.substringAfterLast('/').substringBeforeLast('.')
        }
        // Sidecars: schema 2 part files (not manifests). With manifests, only the parts they list.
        val sidecars = LinkedHashMap<String, Pair<String, PartSidecar>>() // sku -> (path, parsed)
        for (p in files.keys.filter { it.endsWith(".json", true) && it !in manifests }) {
            val sc = runCatching { PartSidecar.parse(text(p)) }.getOrNull() ?: continue
            if (sc.schemaVersion != 2 || sc.sku == "part") continue
            if (manifests.isNotEmpty() && sc.sku !in partsListed) { notes += "Left out ${sc.sku}: not listed in the manifest"; continue }
            if (sc.sku in sidecars) throw Rejected("Two sidecars for ${sc.sku}")
            sidecars[sc.sku] = p to sc
        }
        if (sidecars.isEmpty()) throw Rejected("No hardware found: pick a pack.json, or the parts' .json sidecars with their models")
        if (manifests.isEmpty()) {
            notes += "No manifest, so the files weren't checked against checksums"
            for ((_, v) in sidecars) {
                val sku = v.second.sku
                listOf("$sku.json", "$sku.glb", "$sku.png").forEach { n ->
                    files[n]?.let { b -> checked[n] = Sha256.hex(b) }
                }
            }
        } else {
            (partsListed - sidecars.keys).forEach { notes += "$it is listed but its sidecar wasn't picked" }
        }
        fun find(name: String) = name.takeIf { it in files }
        val items = sidecars.values.map { (path, sc) ->
            val glb = find("${sc.sku}.glb")
            val png = find("${sc.sku}.png")
            if (glb == null) notes += "${sc.sku} has no .glb model"
            val cat = when {
                sc.isBase -> HwCategory.BASEBOARD
                sc.slotType == "core" -> HwCategory.CORE
                else -> HwCategory.MODULE
            }
            val e = sc.envelopeMm
            val size = sc.sizeMm?.let { s -> listOfNotNull(s[0].takeIf { it.isFinite() }, s[1].takeIf { it.isFinite() }) + listOfNotNull(e?.get(2)?.takeIf { it.isFinite() }) }
                ?.takeIf { it.size >= 2 }
            HwItem(
                id = sc.sku.lowercase(), category = cat, manufacturer = vendorOf(text(path)), model = sc.sku,
                summary = sc.name, sizeMm = size,
                fitsWith = (sc.allowedSlots ?: emptyList()).map { "${(sc.baseSku ?: "base").lowercase()}:$it" },
                tags = listOf("pack-part") + listOfNotNull(sc.chip?.let { "chip:$it" }),
                assets = buildMap {
                    if (glb != null) { put(VisualLevel.POPULATED, HwAsset(glb, pack = "")); put(VisualLevel.LOW, HwAsset(glb, pack = "")) }
                },
                icon = png,
                notes = "From the pack's sidecar. Slot transforms are estimates; wiring, power and firmware aren't checked.",
            )
        }
        val clean = { n: String -> n.replace(Regex("[^A-Za-z0-9._-]"), "-").trim('-', '.').take(48) }
        val id = manifestNames.firstOrNull()?.let(clean)
            ?: clean(fallbackName).takeIf { fallbackName != DEFAULT_NAME && it.isNotEmpty() && ID.matches(it) }
            ?: ("parts-" + Sha256.hex(sidecars.keys.sorted().joinToString(",").encodeToByteArray()).take(10))
        val name = manifestNames.joinToString(" + ").ifEmpty { fallbackName }
        val withPack = items.map { i -> i.copy(source = id, assets = i.assets.mapValues { it.value.copy(pack = id) }) }
        return Staged(id, name, 1, withPack, sidecars.mapValues { text(it.value.first) }, checked, deviceOnly, manifests.isNotEmpty(), notes)
    }

    private fun vendorOf(sidecarText: String): String =
        runCatching { ((json.parseToJsonElement(sidecarText) as JsonObject)["vendor"] as? JsonPrimitive)?.contentOrNull }.getOrNull() ?: ""

    /** The record kept beside an installed pack's files, so it isn't checked again on every start. */
    fun record(p: Staged): String = buildJsonObject {
        put("format", "meshsurvey-installed-pack"); put("id", p.id); put("name", p.name); put("version", p.version)
        put("deviceOnly", p.deviceOnly); put("checked", p.checked)
        put("files", buildJsonObject { p.files.forEach { (k, v) -> put(k, v) } })
        put("items", Json.parseToJsonElement(HwJson.write(p.items)).let { (it as JsonObject)["items"]!! })
        put("sidecars", buildJsonObject { p.sidecars.forEach { (k, v) -> put(k, v) } })
        put("notes", JsonArray(p.notes.map { JsonPrimitive(it) }))
    }.toString()

    fun fromRecord(text: String): Staged? = runCatching {
        val o = json.parseToJsonElement(text) as JsonObject
        val id = o.s("id")!!
        val items = HwJson.parse(buildJsonObject { put("items", o["items"]!!) }.toString(), id).items
        Staged(id, o.s("name") ?: id, (o["version"] as? JsonPrimitive)?.intOrNull ?: 1, items,
            (o["sidecars"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap() ?: emptyMap(),
            (o["files"] as JsonObject).mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap(),
            (o["deviceOnly"] as? JsonPrimitive)?.contentOrNull == "true", (o["checked"] as? JsonPrimitive)?.contentOrNull == "true",
            (o["notes"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList())
    }.getOrNull()
}
