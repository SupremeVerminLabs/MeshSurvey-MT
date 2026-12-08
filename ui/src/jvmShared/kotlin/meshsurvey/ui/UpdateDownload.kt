package meshsurvey.ui

import meshsurvey.core.update.UpdateFiles
import meshsurvey.core.update.UpdateOffer
import meshsurvey.core.update.Updates
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** Downloads an update file over HTTPS into [dir] (emptied first) and verifies it against update.json. Blocking. */
object UpdateDownload {
    fun fetch(offer: UpdateOffer, dir: File, progress: (Float) -> Unit): File {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val expected = offer.file
        val target = File(dir, expected.name)
        val part = File(dir, expected.name + ".part")
        var url = offer.url
        for (hop in 0 until 6) {
            require(url.startsWith("https://")) { "Refusing a non-HTTPS download address" }
            val c = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false; connectTimeout = 20_000; readTimeout = 60_000
                setRequestProperty("User-Agent", "MeshSurvey (update check)")
            }
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    url = URI(url).resolve(c.getHeaderField("Location") ?: throw IOException("redirect without location")).toString()
                    continue
                }
                if (code == 404) throw IOException("the file is no longer published (a newer build may have replaced it); check again")
                if (code != 200) throw IOException("HTTP $code")
                var done = 0L
                c.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            done += n
                            if (done > expected.size || done > Updates.MAX_FILE_BYTES) throw IOException("download is larger than update.json says")
                            out.write(buf, 0, n)
                            progress(done.toFloat() / expected.size)
                        }
                    }
                }
                if (!part.renameTo(target)) throw IOException("could not save the download")
                UpdateFiles.verify(target, expected)
                return target
            } catch (e: Exception) {
                part.delete(); target.takeIf { it.exists() && e !is IllegalStateException }?.delete()
                throw e
            } finally { c.disconnect() }
        }
        throw IOException("too many redirects")
    }
}
