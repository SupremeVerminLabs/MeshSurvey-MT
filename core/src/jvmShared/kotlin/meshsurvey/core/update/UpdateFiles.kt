package meshsurvey.core.update

import java.io.File
import java.security.MessageDigest

/** Checks a downloaded update file against its update.json entry before it is handed to the installer. */
object UpdateFiles {
    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Throws [IllegalStateException] and deletes [f] if its size or SHA-256 differs from [expected]. */
    fun verify(f: File, expected: UpdateFile) {
        val problem = when {
            f.length() != expected.size -> "size ${f.length()} bytes, expected ${expected.size}"
            sha256(f) != expected.sha256 -> "checksum does not match update.json"
            else -> null
        }
        if (problem != null) {
            f.delete()
            throw IllegalStateException("Downloaded ${expected.name} failed verification ($problem); it was deleted")
        }
    }
}
