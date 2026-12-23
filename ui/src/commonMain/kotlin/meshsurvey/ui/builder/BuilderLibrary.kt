package meshsurvey.ui.builder

import meshsurvey.core.hardware.BuiltInHardware
import meshsurvey.core.hardware.Glb
import meshsurvey.core.hardware.GlbModel
import meshsurvey.core.hardware.HardwareCatalog
import meshsurvey.core.hardware.HardwarePacks
import meshsurvey.core.hardware.HwAsset
import meshsurvey.core.hardware.HwItem
import meshsurvey.core.hardware.HwJson
import meshsurvey.core.hardware.VisualLevel
import meshsurvey.core.store.SqlStore
import meshsurvey.ui.PickedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Everything the builder knows about hardware on this device: the built-in catalog, installed packs and the user's own
 * hardware file, merged in that order. The pack that comes with the app is read from the app's own files; imported packs
 * through the pack store.
 */
class BuilderLibrary(private val store: SqlStore, val packStore: HardwarePackStore?) {
    var packs: List<HardwarePacks.Staged> = emptyList(); private set
    var problems: List<String> = emptyList(); private set
    var userItems: List<HwItem> = emptyList(); private set
    var catalog: HardwareCatalog = HardwareCatalog(listOf(BuiltInHardware.items)); private set
    /** Models by file checksum (or pack/path), newest last; a few dozen at most, since packs can hold hundreds of parts. */
    private val models = HashMap<String, GlbModel?>()
    private val modelOrder = ArrayDeque<String>()
    private var sidecarsById: Map<String, meshsurvey.core.hardware.PartSidecar>? = null

    suspend fun reload() {
        // The first call parses the bundled pack's index (hundreds of KB) and reads the database: off the UI thread.
        val (listing, builtInPack, user) = withContext(Dispatchers.Default) {
            val listing = packStore?.list()
            Triple(listing, BundledHardware.pack, HwJson.parse(store.getMeta(USER_KEY) ?: "[]", USER_SOURCE).items)
        }
        val installed = listing?.packs ?: emptyList()
        val builtIn = builtInPack?.takeIf { b -> installed.none { it.id == b.id } }
        packs = listOfNotNull(builtIn) + installed
        problems = listing?.problems ?: emptyList()
        userItems = user
        catalog = HardwareCatalog(listOf(BuiltInHardware.items) + packs.map { it.items } + listOf(userItems))
        models.clear(); modelOrder.clear(); sidecarsById = null; showcase.clear()
    }

    fun sourceLabel(source: String): String = when (source) {
        HwItem.BUILT_IN -> "Comes with the app"
        USER_SOURCE -> "Your hardware file"
        else -> packs.firstOrNull { it.id == source }?.let { if (isBuiltIn(it)) "Comes with the app (${it.name})" else "Pack: ${it.name}" } ?: "Pack $source"
    }

    /** The model for [level] (or the nearest level the entry has a model for); null when it has none or it can't be read. */
    suspend fun model(item: HwItem, level: VisualLevel): Pair<GlbModel, HwAsset>? {
        val asset = item.assets[level] ?: item.assets[VisualLevel.POPULATED]?.takeIf { level == VisualLevel.LOW } ?: return null
        // Parts that share a model file share one loaded copy; each keeps its own catalog entry.
        val key = packs.firstOrNull { it.id == asset.pack }?.files?.get(asset.path) ?: (asset.pack + "/" + asset.path)
        val m = if (key in models) { modelOrder.remove(key); modelOrder.addLast(key); models[key] }
        else withContext(Dispatchers.Default) { runCatching { readFile(asset.pack, asset.path)?.let { Glb.read(it) } }.getOrNull() }.also {
            models[key] = it; modelOrder.addLast(key)
            while (modelOrder.size > MAX_MODELS) models.remove(modelOrder.removeFirst())
        }
        return m?.let { it to asset }
    }

    suspend fun icon(item: HwItem): ByteArray? = item.icon?.let { path -> readFile(item.source, path) }

    /** Adds the entries in a hardware file to the user's own list (same id replaces), and returns what was read. */
    fun importUserFile(text: String): HwJson.Parsed {
        val parsed = HwJson.parse(text, USER_SOURCE)
        if (parsed.items.isNotEmpty()) {
            val merged = LinkedHashMap<String, HwItem>()
            (userItems + parsed.items).forEach { merged[it.id] = it }
            store.setMeta(USER_KEY, HwJson.write(merged.values.toList()))
        }
        return parsed
    }

    fun exportUserFile(): String = HwJson.write(userItems)
    fun clearUserFile() = store.setMeta(USER_KEY, HwJson.write(emptyList()))

    /** Whether [p] is the hardware pack that comes with the app (not one imported on this device). */
    fun isBuiltIn(p: HardwarePacks.Staged): Boolean = p === BundledHardware.pack

    /** One file of a pack, from the app itself for the built-in pack or from the pack store for imported ones. */
    suspend fun readFile(packId: String, path: String): ByteArray? {
        val p = packs.firstOrNull { it.id == packId }
        return if (p != null && isBuiltIn(p)) BundledHardware.read(path) else packStore?.read(packId, path)
    }

    private val showcase = HashMap<String, Set<String>>()
    /** The base and the parts in a pack's own example layouts (its telemetry/builds.json); just the base when it has none. */
    private suspend fun showcaseFor(p: HardwarePacks.Staged): Set<String> {
        showcase[p.id]?.let { return it }
        val text = if ("telemetry/builds.json" in p.files || isBuiltIn(p)) readFile(p.id, "telemetry/builds.json")?.decodeToString() else null
        val set = buildSet {
            add("rak19007")
            text?.let { t -> meshsurvey.core.hardware.CatalogRecipes.builds(t, "rak19007", 0L).forEach { b -> b.lines.forEach { add(it.itemId.lowercase()) } } }
        }
        showcase[p.id] = set
        return set
    }

    /** A part's sidecar from an installed pack, by catalog id (later packs win); null when no pack has one. */
    fun sidecar(itemId: String): meshsurvey.core.hardware.PartSidecar? {
        val map = sidecarsById ?: buildMap {
            for (p in packs) for ((sku, text) in p.sidecars) runCatching { meshsurvey.core.hardware.PartSidecar.parse(text) }.getOrNull()?.let { put(sku.lowercase(), it) }
        }.also { sidecarsById = it }
        return map[itemId.lowercase()]
    }

    /** A module's own child-to-base transform per slot, from a catalog pack; empty when it has none. */
    fun mounts(itemId: String): Map<String, DoubleArray> = sidecar(itemId)?.mounts ?: emptyMap()

    /** A data file from the first installed pack that has it, with the pack's id; null when none does. */
    suspend fun packText(path: String): Pair<String, String>? {
        val p = packs.firstOrNull { path in it.files } ?: return null
        return readFile(p.id, path)?.decodeToString()?.let { p.id to it }
    }

    /** Every builder part (sidecar plus model) in installed packs, as files the assembly view can read. */
    suspend fun packParts(): List<PickedFile> = withContext(Dispatchers.Default) {
        val out = mutableListOf<PickedFile>()
        for (p in packs) for ((sku, text) in p.sidecars) {
            // A big pack (the built-in one, or the same pack imported) has over a hundred parts; loading them all at once is
            // slow on a phone and can run out of memory, so the assembly view gets the base and the parts in the pack's example
            // layouts. Every part is still in the catalog and in builds.
            if (p.sidecars.size > SHOWCASE_OVER && sku.lowercase() !in showcaseFor(p)) continue
            val named = runCatching { meshsurvey.core.hardware.PartSidecar.parse(text).modelFile }.getOrNull()?.takeIf { it in p.files }
            val glbPath = named ?: p.files.keys.firstOrNull { it.substringAfterLast('/') == "$sku.glb" } ?: continue
            val bytes = readFile(p.id, glbPath) ?: continue
            out += PickedFile("$sku.glb") { bytes }
            out += PickedFile("$sku.json") { text.encodeToByteArray() }
        }
        out
    }

    companion object {
        const val USER_KEY = "builder_user_hardware"
        const val USER_SOURCE = "user"
        const val MAX_MODELS = 48
        /** Packs with more builder parts than this give the assembly view only their showcase parts. */
        const val SHOWCASE_OVER = 24
        /** A starting point for someone writing their own entry. */
        val TEMPLATE: String = HwJson.write(listOfNotNull(BuiltInHardware.items.firstOrNull { it.id == "custom-pcb" }?.copy(id = "my-board", model = "My board")))
    }
}
