package meshsurvey.ui.builder

import kotlinx.coroutines.runBlocking
import meshsurvey.core.hardware.HardwarePacks
import meshsurvey.core.util.Sha256
import meshsurvey.ui.PickedFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FilePackStoreTest {
    private val dir: File = Files.createTempDirectory("packs").toFile()
    private val store = FilePackStore(dir)

    private fun pack(model: ByteArray, checksum: String = Sha256.hex(model), version: Int = 1) = """{"format":"meshsurvey-hardware-pack","id":"demo","name":"Demo",
        "version":$version,"files":{"m/box.glb":"$checksum"},"items":[{"id":"demo-box","category":"module","model":"Box","assets":{"populated":{"path":"m/box.glb"}}}]}"""

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    @Test
    fun zipInstallsOnceAndADamagedUpdateKeepsTheOldPack() = runBlocking {
        val model = byteArrayOf(1, 2, 3, 4)
        val z = zip("demo/pack.json" to pack(model).encodeToByteArray(), "demo/m/box.glb" to model, "demo/run.sh" to "rm -rf /".encodeToByteArray(),
            "../escape.txt" to byteArrayOf(9))
        val first = store.install(listOf(PickedFile("Demo.zip") { z }))
        assertTrue(!first.unchanged && !first.replacedVersion)
        assertContentEquals(model, store.read("demo", "m/box.glb"))
        assertNull(store.read("demo", "../../etc/passwd"))
        assertTrue(!File(dir, "escape.txt").exists() && !File(dir, "demo/run.sh").exists())
        assertTrue(store.install(listOf(PickedFile("Demo.zip") { z })).unchanged)
        val damaged = zip("pack.json" to pack(byteArrayOf(5, 5), checksum = Sha256.hex(byteArrayOf(6))).encodeToByteArray(), "m/box.glb" to byteArrayOf(5, 5))
        assertFailsWith<HardwarePacks.Rejected> { store.install(listOf(PickedFile("Demo2.zip") { damaged })) }
        assertContentEquals(model, store.read("demo", "m/box.glb"), "the old pack is still there")
        val newer = byteArrayOf(7, 7, 7)
        val z3 = zip("pack.json" to pack(newer, version = 2).encodeToByteArray(), "m/box.glb" to newer)
        val upd = store.install(listOf(PickedFile("Demo3.zip") { z3 }))
        assertTrue(upd.replacedVersion); assertEquals(2, upd.pack.version)
        assertContentEquals(newer, store.read("demo", "m/box.glb"))
    }

    @Test
    fun aFolderCopiedInByHandIsCheckedAndListed() = runBlocking {
        val model = byteArrayOf(4, 3, 2, 1)
        val d = File(dir, "demo").apply { mkdirs() }
        File(d, "pack.json").writeText(pack(model))
        File(d, "m").mkdirs(); File(d, "m/box.glb").writeBytes(model)
        File(dir, "broken").mkdirs(); File(dir, "broken/notes.txt").writeText("hello")
        val l = store.list()
        assertEquals(listOf("demo"), l.packs.map { it.id })
        assertTrue(l.problems.any { it.startsWith("broken") })
        assertTrue(File(d, ".installed.json").isFile)
        assertTrue(store.remove("demo"))
        assertTrue(store.list().packs.isEmpty())
    }
}
