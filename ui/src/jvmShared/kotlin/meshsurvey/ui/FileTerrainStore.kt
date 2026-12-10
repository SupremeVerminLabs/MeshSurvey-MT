package meshsurvey.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meshsurvey.core.predict.Terrain
import meshsurvey.core.predict.TerrainTile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipInputStream

/**
 * Terrain tiles in a folder of the app's own storage: N37W122.hgt.gz (3 arc-second HGT, gzipped). Imported 1 arc-second
 * tiles are averaged to 3 arc-seconds first (the resolution the Site Planner uses by default).
 */
class FileTerrainStore(private val dir: File, private val userAgent: String) : TerrainStore {
    private val noDataFile get() = File(dir, "no-data.txt")

    override suspend fun list(): List<TerrainStore.Entry> = withContext(Dispatchers.IO) {
        dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".hgt.gz") }.mapNotNull { f ->
            val (la, lo) = Terrain.parseName(f.name) ?: return@mapNotNull null
            TerrainStore.Entry(Terrain.tileName(la, lo), la, lo, f.length())
        }.sortedWith(compareByDescending<TerrainStore.Entry> { it.latS }.thenBy { it.lonW })
    }

    override suspend fun load(latS: Int, lonW: Int): TerrainTile? = withContext(Dispatchers.IO) {
        val f = File(dir, Terrain.tileName(latS, lonW) + ".hgt.gz")
        if (!f.isFile) null else try { Terrain.fromHgt(gunzip(f.readBytes()), latS, lonW) } catch (_: Exception) { null }
    }

    override suspend fun delete(name: String): Boolean = withContext(Dispatchers.IO) {
        val (la, lo) = Terrain.parseName(name) ?: return@withContext false
        File(dir, Terrain.tileName(la, lo) + ".hgt.gz").delete()
    }

    override suspend fun noData(): Set<String> = withContext(Dispatchers.IO) {
        if (noDataFile.isFile) noDataFile.readLines().map { it.trim() }.filter { it.isNotEmpty() }.toSet() else emptySet()
    }

    override suspend fun download(latS: Int, lonW: Int): TerrainStore.Result = withContext(Dispatchers.IO) {
        val name = Terrain.tileName(latS, lonW)
        var notFound = 0
        var lastError: String? = null
        for (url in Terrain.skadiUrls(latS, lonW)) {
            try {
                val gz = getBytes(url, MAX_DOWNLOAD)
                if (gz == null) { notFound++; continue }
                save(Terrain.fromHgt(gunzip(gz), latS, lonW))
                return@withContext TerrainStore.Result.Saved(name)
            } catch (e: java.net.UnknownHostException) { lastError = "no network connection"
            } catch (e: java.net.SocketTimeoutException) { lastError = "the connection timed out"
            } catch (e: Exception) { lastError = e.message ?: e.toString() }
        }
        if (notFound == 2) {
            // remembered so the dialog stops offering it; a failure to write the note must not hide the answer
            try { dir.mkdirs(); noDataFile.appendText(name + "\n") } catch (_: Exception) {}
            TerrainStore.Result.NoData(name)
        } else TerrainStore.Result.Failed(name, lastError ?: "download failed")
    }

    override suspend fun import(fileName: String, bytes: ByteArray): List<TerrainStore.Result> = withContext(Dispatchers.IO) {
        val lower = fileName.lowercase()
        if (lower.endsWith(".zip")) {
            val out = ArrayList<TerrainStore.Result>()
            try {
                ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        val n = e.name.lowercase()
                        if (!e.isDirectory && (n.endsWith(".tif") || n.endsWith(".tiff") || n.endsWith(".hgt") || n.endsWith(".hgt.gz")))
                            out += try { importOne(e.name, readLimited(z, MAX_DOWNLOAD)) }
                                catch (x: IOException) { TerrainStore.Result.Failed(e.name, x.message ?: "unreadable entry") }
                    }
                }
            } catch (e: IOException) { // truncated or damaged zip: keep what was already stored from earlier entries
                out += TerrainStore.Result.Failed(fileName, "the zip is damaged or incomplete (${e.message ?: e::class.simpleName})")
            }
            if (out.isEmpty()) out += TerrainStore.Result.Failed(fileName, "no .tif or .hgt terrain file inside the zip")
            out
        } else listOf(importOne(fileName, bytes))
    }

    private fun importOne(fileName: String, bytes: ByteArray): TerrainStore.Result {
        val lower = fileName.lowercase()
        return try {
            val tile = when {
                lower.endsWith(".tif") || lower.endsWith(".tiff") -> Terrain.fromGeoTiff(bytes)
                lower.endsWith(".hgt") || lower.endsWith(".hgt.gz") -> {
                    val (la, lo) = Terrain.parseName(fileName) ?: throw IllegalArgumentException("the file name does not say which tile it is (expected e.g. N37W122.hgt)")
                    Terrain.fromHgt(if (lower.endsWith(".gz")) gunzip(bytes) else bytes, la, lo)
                }
                else -> throw IllegalArgumentException("not a terrain file (.tif, .hgt, .hgt.gz or .zip)")
            }
            save(tile)
            TerrainStore.Result.Saved(tile.name)
        } catch (e: Exception) { TerrainStore.Result.Failed(fileName, e.message ?: e.toString()) }
    }

    private fun save(t: TerrainTile) {
        val small = if (t.size == 1201) t else Terrain.downsample(t)
        dir.mkdirs()
        val target = File(dir, small.name + ".hgt.gz")
        val tmp = File(dir, small.name + ".hgt.gz.part")
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(Terrain.toHgt(small)) }
        try {
            tmp.writeBytes(bos.toByteArray())
            // replace in one step, so a good stored tile is never deleted before its replacement is in place
            try {
                java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            tmp.delete()
            throw IOException("could not store ${small.name}: ${e.message ?: e::class.simpleName}")
        }
        // a tile that now exists is no longer "no data" (best effort: the tile is already stored)
        try {
            if (noDataFile.isFile) noDataFile.writeText(noDataFile.readLines().filter { it.trim() != small.name }.joinToString("") { it + "\n" })
        } catch (_: Exception) {}
    }

    /**
     * GET into memory; null when the tile does not exist: 404, or the 403 the bucket gives for a missing key. A 403 counts
     * only when it comes from S3 itself (it carries an x-amz header); a proxy, captive portal or firewall 403 is an error,
     * so such a tile is not remembered as "ocean".
     */
    internal fun getBytes(start: String, max: Int): ByteArray? {
        var url = start
        repeat(5) {
            val c = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                instanceFollowRedirects = false; connectTimeout = 15_000; readTimeout = 60_000
                setRequestProperty("User-Agent", userAgent)
            }
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw IOException("redirect without location")
                    val next = java.net.URL(java.net.URL(url), loc).toString() // also handles a relative Location
                    if (url.startsWith("https:") && !next.startsWith("https:")) throw IOException("redirected from https to http")
                    url = next; return@repeat
                }
                if (code == 404) return null
                if (code == 403) {
                    if (c.getHeaderField("x-amz-request-id") != null) return null
                    throw IOException("HTTP 403 (blocked by a network, proxy or firewall?)")
                }
                if (code >= 400) throw IOException("HTTP $code")
                return c.inputStream.use { readLimited(it, max) }
            } finally { c.disconnect() }
        }
        throw IOException("too many redirects")
    }

    private fun readLimited(input: java.io.InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("file larger than ${max / 1_000_000} MB")
        }
        return out.toByteArray()
    }

    private fun gunzip(b: ByteArray): ByteArray = GZIPInputStream(ByteArrayInputStream(b)).use { readLimited(it, MAX_TILE) }

    companion object {
        private const val MAX_DOWNLOAD = 60_000_000
        /** A 1 arc-second tile is 3601² × 2 bytes ≈ 26 MB. */
        private const val MAX_TILE = 27_000_000
    }
}
