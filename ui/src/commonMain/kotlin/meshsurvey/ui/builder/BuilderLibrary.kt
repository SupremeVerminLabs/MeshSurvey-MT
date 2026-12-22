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

/**
 * Everything the builder knows about hardware on this device: the built-in catalog, installed packs and the user's own
 * hardware file, merged in that order. Reading a pack's model goes through the pack store, so nothing is bundled.
 */
class BuilderLibrary(private val store: SqlStore, val packStore: HardwarePackStore?) {
    var packs: List<HardwarePacks.Staged> = emptyList(); private set
    var problems: List<String> = emptyList(); private set
    var userItems: List<HwItem> = emptyList(); private set
    var catalog: HardwareCatalog = HardwareCatalog(listOf(BuiltInHardware.items)); private set
    private val models = HashMap<String, GlbModel?>()

    suspend fun reload() {
        val listing = packStore?.list()
        packs = listing?.packs ?: emptyList()
        problems = listing?.problems ?: emptyList()
        userItems = HwJson.parse(store.getMeta(USER_KEY) ?: "[]", USER_SOURCE).items
        catalog = HardwareCatalog(listOf(BuiltInHardware.items) + packs.map { it.items } + listOf(userItems))
        models.clear()
    }

    fun sourceLabel(source: String): String = when (source) {
        HwItem.BUILT_IN -> "Comes with the app"
        USER_SOURCE -> "Your hardware file"
        else -> packs.firstOrNull { it.id == source }?.let { "Pack: ${it.name}" } ?: "Pack $source"
    }

    /** The model for [level] (or the nearest level the entry has a model for); null when it has none or it can't be read. */
    suspend fun model(item: HwItem, level: VisualLevel): Pair<GlbModel, HwAsset>? {
        val asset = item.assets[level] ?: item.assets[VisualLevel.POPULATED]?.takeIf { level == VisualLevel.LOW } ?: return null
        val key = asset.pack + "/" + asset.path
        val m = if (key in models) models[key] else runCatching { packStore?.read(asset.pack, asset.path)?.let { Glb.read(it) } }.getOrNull().also { models[key] = it }
        return m?.let { it to asset }
    }

    suspend fun icon(item: HwItem): ByteArray? = item.icon?.let { path -> packStore?.read(item.source, path) }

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

    /** Every builder part (sidecar plus model) in installed packs, as files the assembly view can read. */
    suspend fun packParts(): List<PickedFile> {
        val out = mutableListOf<PickedFile>()
        for (p in packs) for ((sku, text) in p.sidecars) {
            val glbPath = p.files.keys.firstOrNull { it.substringAfterLast('/') == "$sku.glb" } ?: continue
            val bytes = packStore?.read(p.id, glbPath) ?: continue
            out += PickedFile("$sku.glb") { bytes }
            out += PickedFile("$sku.json") { text.encodeToByteArray() }
        }
        return out
    }

    companion object {
        const val USER_KEY = "builder_user_hardware"
        const val USER_SOURCE = "user"
        /** A starting point for someone writing their own entry. */
        val TEMPLATE: String = HwJson.write(listOfNotNull(BuiltInHardware.items.firstOrNull { it.id == "custom-pcb" }?.copy(id = "my-board", model = "My board")))
    }
}
