package meshsurvey.core.io

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Outcome of a file operation. [Failed.reason] is plain language for the user. */
sealed class FileIoResult<out T> {
    data class Ok<T>(val value: T) : FileIoResult<T>()
    data class Failed(val reason: String) : FileIoResult<Nothing>()
}

/**
 * File operations behind Android's document picker. A provider can hand back no stream at all, or report a write error
 * only when the stream closes, so success is returned only after the data was written and the stream closed cleanly.
 * Nothing here throws.
 */
object FileIo {
    private fun why(e: Throwable) = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName

    /** Writes [bytes] to the stream from [open]. */
    fun write(open: () -> OutputStream?, bytes: ByteArray): FileIoResult<Unit> = try {
        val out = open() ?: return FileIoResult.Failed("the app that owns this location did not open it for writing")
        out.use { it.write(bytes); it.flush() }   // use() closes, and a close error propagates to the catch below
        FileIoResult.Ok(Unit)
    } catch (e: Exception) { FileIoResult.Failed(why(e)) }

    /** Writes text given line by line by [write] to the stream from [open] (UTF-8), without holding it all in memory. */
    fun writeLines(open: () -> OutputStream?, write: ((String) -> Unit) -> Unit): FileIoResult<Unit> = try {
        val out = open() ?: return FileIoResult.Failed("the app that owns this location did not open it for writing")
        out.bufferedWriter(Charsets.UTF_8).use { w -> write { w.write(it) }; w.flush() }
        FileIoResult.Ok(Unit)
    } catch (e: Exception) { FileIoResult.Failed(why(e)) }
    catch (e: OutOfMemoryError) { FileIoResult.Failed("out of memory") }

    /** As [writeLines], to [dest] through a temporary file: [dest] appears only when complete; a failure leaves no partial file. */
    fun writeLines(dest: File, write: ((String) -> Unit) -> Unit): FileIoResult<Unit> {
        val part = File(dest.parentFile, dest.name + ".part")
        return try {
            val r = writeLines({ part.outputStream() }, write)
            if (r is FileIoResult.Ok && !(part.renameTo(dest) || (dest.delete() && part.renameTo(dest))))
                FileIoResult.Failed("could not move the saved file into place") else r
        } finally { part.delete() }
    }

    /** Reads all text from the stream from [open]. A missing stream is a failure, not a cancelled pick. */
    fun readText(open: () -> InputStream?): FileIoResult<String> = try {
        val input = open() ?: return FileIoResult.Failed("the app that owns this file did not open it for reading")
        FileIoResult.Ok(input.use { String(it.readBytes(), Charsets.UTF_8) })
    } catch (e: Exception) { FileIoResult.Failed(why(e)) }

    /**
     * Copies the stream from [open] to [dest] through a temporary file in the same folder. [dest] appears only when
     * the copy is complete and closed; a failure leaves neither [dest] nor a partial file.
     */
    fun copy(open: () -> InputStream?, dest: File): FileIoResult<Unit> {
        val part = File(dest.parentFile, dest.name + ".part")
        return try {
            val input = open() ?: return FileIoResult.Failed("the app that owns this file did not open it for reading")
            input.use { i -> part.outputStream().use { o -> i.copyTo(o); o.flush() } }
            if (!part.renameTo(dest)) throw java.io.IOException("could not move the copied file into place")
            FileIoResult.Ok(Unit)
        } catch (e: Exception) { FileIoResult.Failed(why(e)) }
        finally { part.delete() }   // no-op after a successful rename
    }
}
