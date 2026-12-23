package meshsurvey.ui.builder

import meshsurvey.core.hardware.HardwarePacks
import meshsurvey.ui.PickedFile

/**
 * Hardware packs kept in the app's own storage on this device (Android app files, or the app's folder on Windows). Packs
 * are never uploaded (the one pack that comes with the app is [BundledHardware], read separately). On a computer a pack folder can also be copied straight into [folderHint];
 * it is checked the next time the builder opens.
 */
interface HardwarePackStore {
    /** Where packs live, to tell people (Windows: a folder they can open). */
    val folderHint: String
    /** Installed packs, plus any folder dropped in by hand that passes its checks. Problems with a dropped folder are reported, not thrown. */
    suspend fun list(): Listing
    /**
     * Checks the picked files (a .zip is opened first, keeping only plain model, picture and text files) and keeps the pack.
     * Importing the same pack again changes nothing; a pack that fails its checks leaves the one already kept as it was.
     */
    suspend fun install(files: List<PickedFile>): Installed
    suspend fun remove(id: String): Boolean
    /** One file of an installed pack; null if it isn't there. */
    suspend fun read(packId: String, path: String): ByteArray?

    class Listing(val packs: List<HardwarePacks.Staged>, val problems: List<String>)
    class Installed(val pack: HardwarePacks.Staged, val unchanged: Boolean, val replacedVersion: Boolean)
}
