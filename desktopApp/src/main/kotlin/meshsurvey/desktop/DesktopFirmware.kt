package meshsurvey.desktop

import com.fazecast.jSerialComm.SerialPort
import meshsurvey.core.toolkit.Firmware
import meshsurvey.ui.FirmwareSupport
import meshsurvey.ui.FirmwareZip
import meshsurvey.ui.Uf2Drive
import java.io.File
import java.security.MessageDigest

/** Firmware installs on a computer: download, 1200-baud reset, find the board's USB drive, copy the UF2 file. */
internal class DesktopFirmware(private val home: File) : FirmwareSupport {
    private val cache = File(home, "firmware").apply { mkdirs() }
    private val maxZip = 120L * 1024 * 1024

    override fun download(asset: Firmware.Asset, progress: (Float) -> Unit): FirmwareZip {
        if (!asset.url.startsWith("https://")) throw IllegalStateException("Refused a download that isn't https.")
        val safe = asset.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val f = File(cache, safe)
        if (!(f.exists() && asset.sha256 != null && sha256(f) == asset.sha256)) {
            val tmp = File(cache, "$safe.part")
            var url = asset.url
            var done = false
            for (hop in 0 until 6) {
                val c = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                    instanceFollowRedirects = false; connectTimeout = 15_000; readTimeout = 60_000
                    setRequestProperty("User-Agent", "MeshSurvey Toolkit firmware check")
                }
                val code = c.responseCode
                if (code in 300..399) {
                    val next = java.net.URL(java.net.URL(url), c.getHeaderField("Location") ?: throw IllegalStateException("Download moved without saying where."))
                    if (next.protocol != "https") throw IllegalStateException("Download tried to leave https.")
                    url = next.toString(); continue
                }
                if (code != 200) throw IllegalStateException("The download server answered $code.")
                val total = c.contentLengthLong.takeIf { it > 0 } ?: asset.size
                if (total > maxZip) throw IllegalStateException("The file is larger than expected (${total / 1_000_000} MB).")
                c.inputStream.use { inp -> tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024); var got = 0L
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); got += n
                        if (got > maxZip) throw IllegalStateException("The file is larger than expected.")
                        if (total > 0) progress((got.toFloat() / total).coerceIn(0f, 1f))
                    }
                } }
                done = true; break
            }
            if (!done) throw IllegalStateException("Too many redirects.")
            if (asset.sha256 != null && sha256(tmp) != asset.sha256) { tmp.delete(); throw IllegalStateException("The download didn't match its published checksum, so it was thrown away.") }
            if (asset.size > 0 && tmp.length() != asset.size) { tmp.delete(); throw IllegalStateException("The download is the wrong size, so it was thrown away.") }
            f.delete(); tmp.renameTo(f)
        }
        val zip = java.util.zip.ZipFile(f)
        val names = zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
        return FirmwareZip(names) { n ->
            val e = zip.getEntry(n) ?: throw IllegalStateException("$n isn't in the zip.")
            if (e.size > 32L * 1024 * 1024) throw IllegalStateException("$n is larger than any firmware file should be.")
            zip.getInputStream(e).use { it.readBytes() }
        }
    }

    override fun resetToBootloader(portName: String): String? = runCatching {
        val p = SerialPort.getCommPort(portName)
        p.setComPortParameters(1200, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
        if (!p.openPort()) return "Couldn't open $portName. Close anything else using the radio and try again."
        p.setDTR(); Thread.sleep(100); p.clearDTR(); Thread.sleep(100)
        p.closePort()
        null
    }.getOrElse { "Couldn't restart the radio: ${it.message}" }

    override fun uf2Drives(): List<Uf2Drive> {
        val roots = buildList<File> {
            addAll(File.listRoots())
            listOf("/Volumes", "/media/${System.getProperty("user.name")}", "/run/media/${System.getProperty("user.name")}", "/media")
                .map(::File).filter { it.isDirectory }.forEach { d -> d.listFiles()?.filter { it.isDirectory }?.let(::addAll) }
        }
        return roots.mapNotNull { r ->
            val info = File(r, "INFO_UF2.TXT")
            if (!runCatching { info.isFile }.getOrDefault(false)) return@mapNotNull null
            val text = runCatching { info.readText().take(2000) }.getOrDefault("")
            val board = text.lineSequence().firstOrNull { it.startsWith("Board-ID:", ignoreCase = true) }?.substringAfter(':')?.trim()
            val label = runCatching { javax.swing.filechooser.FileSystemView.getFileSystemView().getSystemDisplayName(r) }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: r.name.ifEmpty { r.path }
            Uf2Drive(r.path, label, board)
        }
    }

    override fun copyToDrive(drive: Uf2Drive, fileName: String, bytes: ByteArray, progress: (Float) -> Unit): String? {
        val target = File(drive.path, fileName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_"))
        var off = 0
        return try {
            target.outputStream().use { out ->
                while (off < bytes.size) {
                    val n = minOf(32 * 1024, bytes.size - off)
                    out.write(bytes, off, n); off += n
                    progress(off.toFloat() / bytes.size)
                }
                out.flush()
            }
            null
        } catch (e: java.io.IOException) {
            // the board restarts the moment the last block arrives, so a late error with everything written is expected
            if (off == bytes.size && !File(drive.path).exists()) null else "Copy stopped: ${e.message}"
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
