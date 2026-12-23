package meshsurvey.ui.builder

import meshsurvey.ui.PickedFile

/**
 * Where the wiring and solar field screens read Astra's pack files from: the pack that comes with the app or an installed
 * hardware pack that holds [marker] (found by path ending, so a pack kept with or without its top folder both work), or
 * files picked on this device. Reading is all that happens here.
 */
class PackFiles(val label: String, private val reader: suspend (String) -> ByteArray?) {
    suspend fun read(path: String): ByteArray? = runCatching { reader(path) }.getOrNull()
    suspend fun text(path: String): String? = read(path)?.decodeToString()

    companion object {
        /** The first installed pack with [marker] among its files, reading paths relative to the folder that holds it. */
        fun installed(lib: BuilderLibrary, marker: String): PackFiles? {
            for (pack in lib.packs) {
                val hit = pack.files.keys.firstOrNull { it == marker || it.endsWith("/$marker") } ?: continue
                val prefix = hit.removeSuffix(marker)
                return PackFiles(if (lib.isBuiltIn(pack)) "Comes with the app (${pack.name})" else "Pack: ${pack.name}") { path -> lib.readFile(pack.id, prefix + path) }
            }
            return null
        }

        /**
         * Picked files, matched by their path ending or, since most pickers give bare names, by file name alone. A picked
         * file that isn't asked for is never read.
         */
        fun picked(files: List<PickedFile>): PackFiles? {
            if (files.isEmpty()) return null
            return PackFiles("Files you picked") { path ->
                val name = path.substringAfterLast('/')
                (files.firstOrNull { it.name == path || it.name.endsWith("/$path") } ?: files.firstOrNull { it.name == name })?.read?.invoke()
            }
        }
    }
}
