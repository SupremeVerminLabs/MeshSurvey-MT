package meshsurvey.ui.builder

import meshsurvey.core.hardware.HardwarePacks
import meshsurvey.core.hardware.HwJson
import meshsurvey.ui.bundledBytes

/**
 * Astra's MeshSurvey 13 hardware pack, shipped inside the app (Vermin, Dec 23: "Dont exclude anything"): the 150-part
 * catalog with lite models and pictures, the wiring data and drawings, the Mini V2 field models and the credits. It shows in
 * Packs like an imported pack; importing the same pack again takes its place. Files are read from the app only when a screen
 * needs them.
 */
object BundledHardware {
    const val PACK_ID = "catalog-14"
    private const val ROOT = "hardware-packs/catalog-14/"

    fun read(path: String): ByteArray? = if (HwJson.safePath(path)) bundledBytes(ROOT + path) else null

    val pack: HardwarePacks.Staged? by lazy {
        bundledBytes(ROOT + "files.txt")?.decodeToString()?.let { listing -> HardwarePacks.stageBuiltIn(listing) { p -> read(p)?.decodeToString() } }
    }
}
