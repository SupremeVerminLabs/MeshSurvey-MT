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
        models.clear(); modelOrder.clear(); sidecarsById = null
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

    /** A part's sidecar from an installed pack, by catalog id (later packs win); null when no pack has one. */
    fun sidecar(itemId: String): meshsurvey.core.hardware.PartSidecar? {
        val map = sidecarsById ?: buildMap {
            for (p in packs) for ((sku, text) in p.sidecars) runCatching { meshsurvey.core.hardware.PartSidecar.parse(text) }.getOrNull()?.let { put(sku.lowercase(), it) }
        }.also { sidecarsById = it }
        return map[itemId.lowercase()]
    }

    /** A module's own child-to-base transform per slot, from a catalog pack; empty when it has none. */
    fun mounts(itemId: String): Map<String, DoubleArray> = mounts(itemId, null)

    /** A data file from the first installed pack that has it, with the pack's id; null when none does. */
    suspend fun packText(path: String): Pair<String, String>? {
        val p = packs.firstOrNull { path in it.files } ?: return null
        return readFile(p.id, path)?.decodeToString()?.let { p.id to it }
    }

    /** Base boards with slot positions, RAK19007 first, for the slot picker; empty when no pack has one. */
    fun slotBases(): List<meshsurvey.core.hardware.PartSidecar> {
        sidecar("") // fills the map
        return sidecarsById.orEmpty().values.filter { it.slots.isNotEmpty() }.distinctBy { it.sku.lowercase() }
            .sortedWith(compareBy({ !it.sku.equals("RAK19007", true) }, { it.previewOnly }, { it.sku }))
    }

    /** The base the slot picker opens on: RAK19007 when a pack has it; null when no pack has a base with slots. */
    fun slotBase(): meshsurvey.core.hardware.PartSidecar? = slotBases().firstOrNull()

    /** Every module in installed packs that some base can place (its sidecar), by SKU; bases left out. */
    fun slotModules(): List<meshsurvey.core.hardware.PartSidecar> {
        val onBases = slotBases().flatMap { it.childMounts.keys }.map { it.lowercase() }.toSet()
        return sidecarsById.orEmpty().values.filter { !it.isBase && (it.mounts.isNotEmpty() || it.sku.lowercase() in onBases) }.distinctBy { it.sku.lowercase() }
    }

    /** A module's transform per slot on [baseId] (or on the pack's own base when null or that base has none of its own). */
    fun mounts(itemId: String, baseId: String?): Map<String, DoubleArray> {
        val base = baseId?.let { sidecar(it) }?.takeIf { it.childMounts.isNotEmpty() }
        val sc = sidecar(itemId) ?: return emptyMap()
        return base?.childMounts?.get(sc.sku) ?: if (baseId == null || baseId.equals("rak19007", true) || base == null) sc.mounts else emptyMap()
    }

    /** WisBlock cores and modules in installed packs that have no slot placement yet, so the picker can name them. */
    fun unplacedModules(): List<HwItem> {
        val ids = packs.map { it.id }.toSet()
        return catalog.items.filter { it.source in ids && (it.category == meshsurvey.core.hardware.HwCategory.CORE || it.category == meshsurvey.core.hardware.HwCategory.MODULE) &&
            "wired-telemetry" !in it.tags && slotModules().none { m -> m.sku.equals(it.id, true) } }.distinctBy { it.id }
    }

    /** The model for a part by SKU (the catalog entry's own model); null when it has none or it can't be read. */
    suspend fun partModel(sku: String): GlbModel? = catalog[sku.lowercase()]?.let { model(it, VisualLevel.POPULATED)?.first }

    companion object {
        const val USER_KEY = "builder_user_hardware"
        const val USER_SOURCE = "user"
        const val MAX_MODELS = 48
        /** A starting point for someone writing their own entry. */
        val TEMPLATE: String = HwJson.write(listOfNotNull(BuiltInHardware.items.firstOrNull { it.id == "custom-pcb" }?.copy(id = "my-board", model = "My board")))
    }
}
