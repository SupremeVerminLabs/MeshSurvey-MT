package meshsurvey.ui

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainTile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileTerrainStoreTest {
    private val dir = File.createTempFile("terrain", "").also { it.delete(); it.mkdirs() }
    private val store = FileTerrainStore(dir, "test")
    private val hgt = Terrain.toHgt(TerrainTile(37, -122, 1201, ShortArray(1201 * 1201) { 100 }))

    @AfterTest fun cleanUp() { dir.deleteRecursively() }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return bos.toByteArray()
    }

    @Test fun importReplacesATileInPlaceAndLeavesNoPartFile(): Unit = runBlocking {
        assertIs<TerrainStore.Result.Saved>(store.import("N37W122.hgt", hgt).single())
        assertIs<TerrainStore.Result.Saved>(store.import("N37W122.hgt", hgt).single())
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".part") })
        assertEquals(100, assertNotNull(store.load(37, -122)).nearest(37.5, -121.5).toInt())
    }

    @Test fun aDamagedZipIsReportedAndEarlierEntriesAreKept(): Unit = runBlocking {
        val whole = zip("N38W122.hgt" to hgt, "N38W123.hgt" to hgt)
        val r = store.import("pack.zip", whole.copyOf(whole.size * 6 / 10))   // cut inside the second entry
        assertTrue(r.any { it is TerrainStore.Result.Failed }, "$r")
        assertNotNull(store.load(38, -122))
    }

    @Test fun zipsWithoutTerrainAndJunkAreRefused(): Unit = runBlocking {
        assertIs<TerrainStore.Result.Failed>(store.import("readme.zip", zip("readme.txt" to byteArrayOf(1))).single())
        assertIs<TerrainStore.Result.Failed>(store.import("junk.zip", ByteArray(50) { 7 }).single())
        assertIs<TerrainStore.Result.Failed>(store.import("N37W122.hgt", ByteArray(1000)).single())
    }

    @Test fun onlyS3SaysATileIsMissing() {
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/s3") { e -> e.responseHeaders.add("x-amz-request-id", "abc"); e.sendResponseHeaders(403, -1); e.close() }
        srv.createContext("/proxy") { e -> e.sendResponseHeaders(403, -1); e.close() }
        srv.createContext("/gone") { e -> e.sendResponseHeaders(404, -1); e.close() }
        srv.createContext("/redir") { e -> e.responseHeaders.add("Location", "/ok"); e.sendResponseHeaders(302, -1); e.close() }
        srv.createContext("/ok") { e -> e.sendResponseHeaders(200, 3); e.responseBody.write(byteArrayOf(1, 2, 3)); e.close() }
        srv.start()
        try {
            val base = "http://127.0.0.1:${srv.address.port}"
            assertNull(store.getBytes("$base/s3", 1000))                         // the bucket's answer for a missing key
            assertNull(store.getBytes("$base/gone", 1000))
            val e = assertFailsWith<IOException> { store.getBytes("$base/proxy", 1000) }   // a firewall must not mean "ocean"
            assertTrue(e.message!!.contains("403"))
            assertContentEquals(byteArrayOf(1, 2, 3), store.getBytes("$base/redir", 1000))  // relative Location
        } finally { srv.stop(0) }
    }
}
