package meshsurvey.core.hardware

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import meshsurvey.core.util.Sha256

/**
 * The catalog hand-off layout (Astra's MeshSurvey packs 12 and 13): `manifest.json` naming `hardware/index.json`, one record
 * per product with its lite model, picture, direct maker links, size and, for WisBlock modules, a mounting matrix per slot on
 * the base. Also carried, as data for other screens: `telemetry/profiles.json` (wiring), `telemetry/builds.json` (example
 * layouts) and `field/` (Mini V2 enclosure layouts).
 *
 * Only the files those screens use are kept; scripts, web pages and drawings are left out and nothing is run. Files are
 * checked against `SHA256SUMS.txt` and each model against its record's checksum. An imported pack is always device-only:
 * most of its models come from makers' CAD files. The copy of pack 13 that ships with the app is read by [stageBuiltIn].
 */
internal object CatalogPack {
    private val json = Json { ignoreUnknownKeys = true }

    fun isCatalogManifest(text: String): Boolean = runCatching {
        (json.parseToJsonElement(text) as? JsonObject)?.let { (it["catalog"] as? JsonPrimitive)?.contentOrNull?.endsWith(".json") == true }
    }.getOrNull() == true

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    private fun JsonObject.arr(k: String) = this[k] as? JsonArray
    private fun JsonObject.nums(k: String) = arr(k)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }

    /** Which kept files a screen reads, besides the models and pictures the records name. */
    private val DATA_FILES = setOf("telemetry/profiles.json", "telemetry/builds.json", "field/variants.json", "placement-review.json", "tier.csv")
    /** Model extensions the app's reader takes; a standard tier that needs any other (Draco) is left out and lite used. */
    private val READABLE = setOf("EXT_meshopt_compression", "KHR_mesh_quantization")

    fun stage(manifestPath: String, files: Map<String, ByteArray>, text: (String) -> String): HardwarePacks.Staged =
        assemble(manifestPath, text(manifestPath), files.keys, { p -> text(p) }, builtIn = false) { keep, wantSha, notes ->
            // Checksums: the pack's list, then each model's own.
            val sumsPath = files.keys.firstOrNull { it.equals("SHA256SUMS.txt", true) || it.equals("SHA256SUMS", true) }
            val listed = sumsPath?.let { parseSums(text(it)) } ?: emptyMap()
            val checked = LinkedHashMap<String, String>()
            for (p in keep) {
                val got = Sha256.hex(files.getValue(p))
                listed[p]?.let { want -> if (!want.equals(got, true)) throw HardwarePacks.Rejected("$p doesn't match its checksum in ${sumsPath?.substringAfterLast('/')}, so it may be damaged or a different version") }
                wantSha[p]?.let { want -> if (!want.equals(got, true)) throw HardwarePacks.Rejected("$p doesn't match the checksum in its catalog record") }
                checked[p] = got
            }
            if (sumsPath == null) notes += "No SHA256SUMS list, so only the models' own checksums were checked"
            else (keep - listed.keys).takeIf { it.isNotEmpty() }?.let { notes += "${it.size} kept file(s) aren't in the checksum list: ${it.take(3).joinToString()}" }
            checked to (sumsPath != null)
        }

    /**
     * The copy that comes with the app: its files were checked when the app was built, so [listing] ("sha256  path" lines for
     * every bundled file) stands in for reading them all at start-up. Only the manifest and catalog are read here.
     */
    fun stageBuiltIn(listing: String, text: (String) -> String?): HardwarePacks.Staged? {
        val shas = parseSums(listing)
        val manifestText = text("manifest.json") ?: return null
        return runCatching {
            assemble("manifest.json", manifestText, shas.keys, { p -> text(p) ?: throw HardwarePacks.Rejected("$p is missing from the app") }, builtIn = true) { keep, _, _ ->
                LinkedHashMap<String, String>().also { m -> keep.forEach { k -> shas[k]?.let { m[k] = it } } } to true
            }
        }.getOrNull()
    }

    private fun assemble(
        manifestPath: String, manifestText: String, present: Set<String>, text: (String) -> String, builtIn: Boolean,
        verify: (keep: Set<String>, wantSha: Map<String, String>, notes: MutableList<String>) -> Pair<Map<String, String>, Boolean>,
    ): HardwarePacks.Staged {
        val manifest = runCatching { json.parseToJsonElement(manifestText) as JsonObject }.getOrElse { throw HardwarePacks.Rejected("manifest.json isn't valid JSON") }
        val catalogPath = manifest.s("catalog")?.takeIf { HwJson.safePath(it) } ?: throw HardwarePacks.Rejected("manifest.json doesn't name its catalog file")
        if (catalogPath !in present) throw HardwarePacks.Rejected("$catalogPath is named in manifest.json but wasn't picked")
        val folder = catalogPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val records = runCatching { json.parseToJsonElement(text(catalogPath)) as JsonArray }.getOrElse { throw HardwarePacks.Rejected("$catalogPath isn't a list of parts") }
            .mapNotNull { it as? JsonObject }
        if (records.isEmpty()) throw HardwarePacks.Rejected("$catalogPath has no parts")
        val notes = mutableListOf<String>()
        val version = (manifest["version"] as? JsonPrimitive)?.intOrNull ?: 1
        val id = "catalog-$version"
        val baseSku = manifest.s("base")

        // Files to keep: the manifest, the catalog, each record's lite model and picture, the data files and drawings, field
        // and assembly models, and the credits text.
        val keep = LinkedHashSet<String>(listOf(manifestPath, catalogPath))
        val modelOf = HashMap<String, String>(); val pictureOf = HashMap<String, String>(); val wantSha = HashMap<String, String>()
        val standardOf = HashMap<String, String>()
        val seen = HashSet<String>()
        for (r in records) {
            val sku = r.s("id") ?: continue
            if (!seen.add(sku.lowercase())) { notes += "$sku appears twice in the catalog; the first record is used"; continue }
            val lite = r.obj("lods")?.obj("lite")
            lite?.s("file")?.let { folder + it }?.takeIf { HwJson.safePath(it) }?.let { p ->
                if (p in present) { keep += p; modelOf[sku] = p; lite.s("sha256")?.let { wantSha[p] = it } } else notes += "$sku: its model ${p.substringAfterLast('/')} wasn't picked"
            }
            r.s("thumbnail")?.let { folder + it }?.takeIf { HwJson.safePath(it) && it in present }?.let { keep += it; pictureOf[sku] = it }
            // The sharper tier, when the app can read it (packs as made may need Draco, which it can't: then lite stands in).
            val std = r.obj("lods")?.obj("standard")
            val needs = std?.arr("requiredExtensions")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
            if (std != null && needs.all { it in READABLE }) std.s("file")?.let { folder + it }?.takeIf { HwJson.safePath(it) && it in present }?.let { p ->
                keep += p; standardOf[sku] = p; std.s("sha256")?.let { wantSha[p] = it }
            }
        }
        // Per-base slot data (pack 14 on): each base names its own file.
        val basePaths = manifest.obj("bases")?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.takeIf { HwJson.safePath(it) && it in present }?.let { k to it } }
            ?.toMap() ?: emptyMap()
        keep += basePaths.values
        for (p in present) {
            val ext = p.substringAfterLast('.', "").lowercase()
            if (p in DATA_FILES || p.startsWith("telemetry/") || (ext == "svg" && p.startsWith(folder)) ||
                (ext == "glb" && (p.startsWith("field/") || p.startsWith("assemblies/"))) ||
                (p.startsWith("credits/") && ext in setOf("md", "txt", "license"))) keep += p
        }
        val sumsName = present.firstOrNull { it.equals("SHA256SUMS.txt", true) || it.equals("SHA256SUMS", true) }
        val left = present - keep - setOfNotNull(sumsName)
        if (left.isNotEmpty() && !builtIn) notes += "Left out ${left.size} file(s) this app doesn't use (higher-detail models, notes, scripts): ${left.take(3).joinToString()}"
        val (checked, hadList) = verify(keep, wantSha, notes)

        val bases = basePaths.mapNotNull { (k, p) ->
            runCatching { json.parseToJsonElement(text(p)) as JsonObject }.getOrNull()?.let { k to it } ?: run { notes += "$p couldn't be read, so ${k}'s slots are left out"; null }
        }.toMap()
        val inBases = HashMap<String, MutableList<String>>() // module sku (lower) -> "base:slot" tags
        for ((b, o) in bases) o.obj("mounts")?.forEach { (child, v) -> (v as? JsonObject)?.keys?.forEach { slot -> inBases.getOrPut(child.lowercase()) { mutableListOf() } += "${b.lowercase()}:$slot" } }
        val slotsByManifest = manifest.obj("slots")?.mapValues { (_, v) -> (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet() ?: emptySet() } ?: emptyMap()
        val items = mutableListOf<HwItem>(); val sidecars = LinkedHashMap<String, String>()
        val done = HashSet<String>()
        for (r in records) {
            val sku = r.s("id") ?: continue
            if (!done.add(sku.lowercase())) continue
            val mounts = r.obj("mounts")?.mapNotNull { (slot, v) -> matrix(v)?.let { slot to it } }?.toMap() ?: emptyMap()
            val category = categoryOf(r.s("category"), r.s("vendor"))
            val dims = r.nums("sourceDimensionsXYZmm")?.takeIf { it.size == 3 && it.all { d -> d.isFinite() && d >= 0 } }
            val links = buildList {
                r.s("productUrl")?.takeIf { it.startsWith("https://") }?.let { add(HwLink("Maker's product page", it)) }
                r.s("cadUrl")?.takeIf { it.startsWith("https://") }?.let { add(HwLink("Maker's design file", it)) }
            }
            val checks = buildList {
                if ((r["physicalCheck"] as? JsonPrimitive)?.booleanOrNull != true) add("not checked against a real board")
                if ((r["manufacturerApproved"] as? JsonPrimitive)?.booleanOrNull != true) add("not approved by the maker")
            }
            val isBase = category == HwCategory.BASEBOARD
            val tel = r.obj("telemetry")
            items += HwItem(
                id = sku.lowercase(), category = category, manufacturer = r.s("vendor") ?: "", model = sku,
                summary = r.s("name")?.substringAfter(" · ") ?: "",
                sizeMm = dims?.let { listOf(round1(it[0]), round1(it[2]), round1(it[1])) },
                fitsWith = (mounts.keys.map { "${(baseSku ?: "base").lowercase()}:$it" } + inBases[sku.lowercase()].orEmpty()).distinct(),
                tags = listOfNotNull("catalog-$version", r.s("category")?.lowercase()?.replace(Regex("[^a-z0-9]+"), "-"),
                    if (tel != null) "wired-telemetry" else null, tel?.s("assumedAddress")?.let { "i2c:$it" }).distinct(),
                links = links,
                assets = modelOf[sku]?.let { p -> mapOf(VisualLevel.POPULATED to HwAsset(standardOf[sku] ?: p, pack = id), VisualLevel.LOW to HwAsset(p, pack = id)) } ?: emptyMap(),
                icon = pictureOf[sku],
                notes = listOfNotNull(r.s("notes"), r.s("modelBasis")?.let { "Model: $it." }, checks.takeIf { it.isNotEmpty() }?.let { "Model ${it.joinToString(" and ")}." },
                    tel?.s("license")?.let { "Drawing and model credit: $it." }).joinToString(" "),
                source = id,
            )
            val baseFile = bases[sku]
            if (baseFile != null) sidecars[sku] = baseSidecar(r, sku, baseFile, modelOf[sku])
            else if (sku == baseSku || mounts.isNotEmpty() || isBase || sku.lowercase() in inBases) sidecars[sku] = sidecar(r, sku, baseSku, mounts, slotsByManifest, isBase, modelOf[sku])
        }
        if (items.isEmpty()) throw HardwarePacks.Rejected("$catalogPath has no usable parts")
        notes += if (builtIn) "Comes with the app. Every model is a visual estimate; placements aren't a fit, wiring or firmware check."
            else "Every model in this pack is a visual estimate kept on this device only; placements aren't a fit, wiring or firmware check."
        return HardwarePacks.Staged(id, "MeshSurvey $version hardware", version, items, sidecars, checked, !builtIn, hadList, notes)
    }

    /** "hash  path" or "hash *path" lines. */
    fun parseSums(text: String): Map<String, String> = text.lineSequence().mapNotNull { line ->
        val t = line.trim(); if (t.isEmpty() || t.startsWith("#")) return@mapNotNull null
        val hash = t.substringBefore(' '); val path = t.substringAfter(' ').trim().removePrefix("*")
        if (hash.length == 64 && hash.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } && path.isNotEmpty()) path to hash.lowercase() else null
    }.toMap()

    /** A row-major 4 × 4 of finite numbers, or null. */
    private fun matrix(v: kotlinx.serialization.json.JsonElement): List<List<Double>>? {
        val rows = (v as? JsonArray)?.takeIf { it.size == 4 } ?: return null
        val out = rows.map { r -> (r as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }?.takeIf { it.size == 4 && it.all { d -> d.isFinite() } } ?: return null }
        return out
    }

    private fun categoryOf(cat: String?, vendor: String?): HwCategory = when (cat?.lowercase()) {
        "baseboards" -> HwCategory.BASEBOARD
        "cores" -> HwCategory.CORE
        "heltec", "lilygo", "seeed studio" -> HwCategory.DEV_BOARD
        else -> if (vendor?.lowercase() in setOf("heltec", "lilygo", "seeed studio")) HwCategory.DEV_BOARD else HwCategory.MODULE
    }

    /**
     * A schema 2 sidecar for the assembly view. The base gets its slots (CORE, A, B and IO on top, C and D underneath) with
     * no shared transform; each module brings its own matrix per slot, which places it on the base.
     */
    private fun sidecar(r: JsonObject, sku: String, baseSku: String?, mounts: Map<String, List<List<Double>>>, bySlot: Map<String, Set<String>>,
                        isBase: Boolean, model: String?): String = buildJsonObject {
        put("schemaVersion", 2); put("sku", sku); put("name", r.s("name") ?: sku); r.s("vendor")?.let { put("vendor", it) }
        val cat = r.s("category")?.lowercase()
        if (sku == baseSku) {
            put("slotType", "base")
            put("slots", buildJsonObject {
                for (slot in listOf("CORE", "A", "B", "IO", "C", "D").filter { it in bySlot || bySlot.isEmpty() }) put(slot, buildJsonObject {
                    put("side", if (slot == "C" || slot == "D") "bottom" else "top")
                    put("status", "estimated from connector engagement, not a mated drawing")
                })
            })
        } else if (isBase) {
            put("slotType", "base") // inspectable only: no socket frames for this base yet
        } else {
            put("slotType", when { cat == "cores" -> "core"; mounts.keys == setOf("IO") -> "io"; else -> "sensor" })
            baseSku?.let { put("baseSku", it) }
            put("allowedSlots", buildJsonArray { mounts.keys.forEach { add(JsonPrimitive(it)) } })
            put("mountsToBaseMeters", buildJsonObject {
                for ((slot, m) in mounts) put(slot, buildJsonArray { m.forEach { row -> add(buildJsonArray { row.forEach { add(JsonPrimitive(it)) } }) } })
            })
        }
        put("glb", buildJsonObject {
            put("metersPerUnit", 1.0); model?.let { put("file", it) }
            // The model's own box, so the assembly view can mark each slot where its modules sit without loading them.
            r.obj("lods")?.obj("lite")?.arr("boundsMm")?.takeIf { it.size == 2 && it.all { c -> (c as? JsonArray)?.size == 3 } }?.let { put("boundsMm", it) }
        })
        put("validation", buildJsonObject { put("mechanical", "visual-estimate"); put("electrical", "not-verified"); put("firmware", "not-verified") })
    }.toString()

    /** A base's sidecar from its own slot file (pack 14 on): slots and sides, markers, every module's pose, covers and locks. */
    private fun baseSidecar(r: JsonObject, sku: String, b: JsonObject, model: String?): String = buildJsonObject {
        put("schemaVersion", 2); put("sku", sku); put("name", r.s("name") ?: sku); r.s("vendor")?.let { put("vendor", it) }
        put("slotType", "base")
        val sides = b.obj("sides")
        put("slots", buildJsonObject {
            for (slot in b.obj("slots")?.keys ?: emptySet()) put(slot, buildJsonObject {
                put("side", if (sides?.s(slot) == "underside" || sides?.s(slot) == "bottom") "bottom" else "top")
                put("status", "estimated from connector engagement, not a mated drawing")
            })
        })
        b.obj("slotMarkerPositionsMm")?.let { put("slotMarkersMm", it) }
        b.obj("mounts")?.let { put("childMountsToBaseMeters", it) }
        b.arr("covers")?.let { put("covers", it) }
        b.arr("disabled")?.let { put("locked", it) }
        put("previewOnly", (b["previewOnly"] as? JsonPrimitive)?.booleanOrNull ?: false)
        b.s("notes")?.let { put("notes", it) }
        put("glb", buildJsonObject {
            put("metersPerUnit", 1.0); model?.let { put("file", it) }
            r.obj("lods")?.obj("lite")?.arr("boundsMm")?.takeIf { it.size == 2 }?.let { put("boundsMm", it) }
        })
        put("validation", buildJsonObject { put("mechanical", "visual-estimate"); put("electrical", "not-verified"); put("firmware", "not-verified") })
    }.toString()

    private fun round1(d: Double) = kotlin.math.round(d * 10) / 10
}

/** A catalog pack's example layouts (`telemetry/builds.json`) as builds the user can open and change. Ids start "example-". */
object CatalogRecipes {
    private val json = Json { ignoreUnknownKeys = true }

    fun builds(text: String, baseId: String, nowMs: Long): List<NodeBuild> {
        val arr = runCatching { json.parseToJsonElement(text) as JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapIndexedNotNull { i, e ->
            val o = e as? JsonObject ?: return@mapIndexedNotNull null
            val name = (o["name"] as? JsonPrimitive)?.contentOrNull?.take(60) ?: return@mapIndexedNotNull null
            val slots = (o["slots"] as? JsonObject)?.mapNotNull { (slot, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { slot to it } } ?: emptyList()
            val goal = (o["goal"] as? JsonPrimitive)?.contentOrNull ?: ""
            NodeBuild(
                id = "example-${i + 1}-" + name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-'),
                name = "$name (example)",
                lines = listOf(BuildLine(baseId)) + slots.map { (slot, sku) -> BuildLine(sku.lowercase(), slot = slot) },
                notes = listOf(goal, "Example layout from the hardware pack: placement only, not a checked wiring, power or firmware combination.")
                    .filter { it.isNotBlank() }.joinToString(" "),
                createdMs = nowMs, updatedMs = nowMs,
            )
        }
    }
}
