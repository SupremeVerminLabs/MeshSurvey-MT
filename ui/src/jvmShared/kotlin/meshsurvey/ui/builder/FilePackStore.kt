package meshsurvey.ui.builder

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.hardware.HardwarePacks
import meshsurvey.core.hardware.HwJson
import meshsurvey.ui.PickedFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

/** [HardwarePackStore] in a folder: one sub-folder per pack, holding its files and a checked record (`.installed.json`). */
class FilePackStore(private val dir: File) : HardwarePackStore {
    override val folderHint: String get() = dir.absolutePath

    override suspend fun list(): HardwarePackStore.Listing = withContext(Dispatchers.IO) {
        val packs = mutableListOf<HardwarePacks.Staged>()
        val problems = mutableListOf<String>()
        for (d in dir.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name }) {
            val rec = File(d, RECORD)
            val known = if (rec.isFile) HardwarePacks.fromRecord(rec.readText()) else null
            if (known != null) { packs += known; continue }
            // A folder copied in by hand: check it now and keep the record if it passes.
            try {
                val staged = HardwarePacks.stage(readFolder(d), d.name)
                if (folderName(staged.id) != d.name) {
                    problems += "${d.name}: holds the pack ${staged.id}; rename the folder to ${folderName(staged.id)} to use it"
                    continue
                }
                rec.writeText(HardwarePacks.record(staged))
                packs += staged
            } catch (e: Exception) {
                problems += "${d.name}: ${e.message ?: "couldn't be read"}"
            }
        }
        HardwarePackStore.Listing(packs.distinctBy { it.id }, problems)
    }

    override suspend fun install(files: List<PickedFile>): HardwarePackStore.Installed = withContext(Dispatchers.IO) {
        val flat = LinkedHashMap<String, ByteArray>()
        for (f in files) {
            if (f.name.endsWith(".zip", true)) unzip(f.read(), flat) else flat[f.name.substringAfterLast('/').substringAfterLast('\\')] = f.read()
        }
        val name = files.firstOrNull { it.name.endsWith(".zip", true) }?.name?.substringAfterLast('/')?.substringAfterLast('\\')?.substringBeforeLast('.')
        val staged = HardwarePacks.stage(flat, name ?: HardwarePacks.DEFAULT_NAME)
        dir.mkdirs()
        val target = File(dir, folderName(staged.id))
        val old = File(target, RECORD).takeIf { it.isFile }?.let { HardwarePacks.fromRecord(it.readText()) }
        if (old != null && old.sameAs(staged)) return@withContext HardwarePackStore.Installed(old, unchanged = true, replacedVersion = false)
        // Write beside the old pack first, then swap, so a failure keeps the old one.
        val tmp = File(dir, ".incoming-" + folderName(staged.id))
        tmp.deleteRecursively(); tmp.mkdirs()
        val all = HardwarePacks.stripTopFolder(flat)
        for (path in staged.files.keys) {
            val out = File(tmp, path)
            require(out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) { "unsafe path $path" }
            out.parentFile.mkdirs(); out.writeBytes(all.getValue(path))
        }
        File(tmp, RECORD).writeText(HardwarePacks.record(staged))
        val backup = File(dir, ".previous-" + folderName(staged.id))
        backup.deleteRecursively()
        if (target.exists() && !target.renameTo(backup)) throw IllegalStateException("couldn't replace the old copy of ${staged.name}")
        if (!tmp.renameTo(target)) { backup.renameTo(target); throw IllegalStateException("couldn't keep ${staged.name}") }
        backup.deleteRecursively()
        HardwarePackStore.Installed(staged, unchanged = false, replacedVersion = old != null)
    }

    override suspend fun remove(id: String): Boolean = withContext(Dispatchers.IO) {
        val t = File(dir, folderName(id)); t.exists() && t.deleteRecursively()
    }

    override suspend fun read(packId: String, path: String): ByteArray? = withContext(Dispatchers.IO) {
        if (!HwJson.safePath(path)) return@withContext null
        val root = File(dir, folderName(packId))
        val f = File(root, path)
        if (!f.canonicalPath.startsWith(root.canonicalPath + File.separator) || !f.isFile) null else f.readBytes()
    }

    private fun folderName(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "-")

    private fun readFolder(d: File): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var total = 0L
        d.walkTopDown().filter { it.isFile && it.name != RECORD }.forEach { f ->
            val rel = f.relativeTo(d).invariantSeparatorsPath
            total += f.length()
            if (out.size > HardwarePacks.MAX_FILES || total > HardwarePacks.MAX_PACK_BYTES) throw HardwarePacks.Rejected("The folder is too big for a pack")
            out[rel] = f.readBytes()
        }
        return out
    }

    /** Opens a picked .zip within the pack limits; skips folders and anything whose name climbs out of the pack. */
    private fun unzip(bytes: ByteArray, into: MutableMap<String, ByteArray>) {
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val name = e.name.replace('\\', '/')
                if (!HwJson.safePath(name) || name.split('/').any { it.startsWith("__MACOSX") || it.equals(".git", true) }) continue
                val buf = ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                while (true) {
                    val n = z.read(chunk); if (n < 0) break
                    buf.write(chunk, 0, n); total += n
                    if (buf.size() > HardwarePacks.MAX_FILE_BYTES) throw HardwarePacks.Rejected("$name is over ${HardwarePacks.MAX_FILE_BYTES / 1024 / 1024} MB")
                    if (total > HardwarePacks.MAX_PACK_BYTES) throw HardwarePacks.Rejected("The zip unpacks to over ${HardwarePacks.MAX_PACK_BYTES / 1024 / 1024} MB")
                }
                into[name] = buf.toByteArray()
                if (into.size > HardwarePacks.MAX_FILES * 2) throw HardwarePacks.Rejected("The zip holds too many files")
            }
        }
    }

    private companion object { const val RECORD = ".installed.json" }
}
