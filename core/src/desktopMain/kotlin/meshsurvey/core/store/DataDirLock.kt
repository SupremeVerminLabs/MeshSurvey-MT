package meshsurvey.core.store

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException

/**
 * One normal app process per data directory (audit IND-01).
 *
 * Opening the store runs startup recovery, which marks every ACTIVE survey interrupted and ends open test sessions. A
 * second process doing that against a live store corrupts the first process's recording while its window still looks
 * fine, so the lock must be taken **before** the database is opened, migrated or recovered.
 *
 * The lock is an OS file lock on `<dir>/meshsurvey.lock`, so the operating system drops it when the holder exits or is
 * killed: no stale-lock cleanup is needed. The file itself is left in place (deleting it would race a starting process).
 */
class DataDirLock private constructor(val dir: File, private val raf: RandomAccessFile, private val lock: FileLock) : AutoCloseable {

    sealed interface Result {
        class Acquired(val lock: DataDirLock) : Result
        /** Another process (or this one) already holds the data directory. */
        data class Busy(val dir: File) : Result
        /** The lock could not be taken at all (for example a file system without locking). Treated as not safe to open. */
        data class Failed(val dir: File, val reason: String) : Result
    }

    val isHeld: Boolean get() = lock.isValid

    override fun close() {
        runCatching { lock.release() }
        runCatching { raf.close() }
    }

    companion object {
        const val FILE_NAME = "meshsurvey.lock"

        /** The canonical directory, so two spellings of the same path (`a/../a`, symlinks) share one lock. */
        fun effectiveDir(dir: File): File = runCatching { dir.canonicalFile }.getOrDefault(dir.absoluteFile)

        /**
         * [tryAcquire], retrying while the folder reads as busy for up to [waitMs]. When the app is killed or crashes, Windows
         * frees its file lock "after a delay that depends on available system resources", so starting the app again right
         * away could be refused although nothing else runs. A real second copy still holds the lock and is refused after
         * the wait.
         */
        fun acquireWaiting(dir: File, waitMs: Long = 8_000L, stepMs: Long = 250L): Result {
            val deadline = System.nanoTime() + waitMs * 1_000_000L
            while (true) {
                val r = tryAcquire(dir)
                if (r !is Result.Busy || System.nanoTime() >= deadline) return r
                Thread.sleep(stepMs)
            }
        }

        fun tryAcquire(dir: File): Result {
            val d = effectiveDir(dir)
            if (!d.isDirectory && !d.mkdirs()) return Result.Failed(d, "cannot create the data folder")
            val raf = try { RandomAccessFile(File(d, FILE_NAME), "rw") } catch (e: IOException) {
                return Result.Failed(d, e.message ?: e.javaClass.simpleName)
            }
            val ch: FileChannel = raf.channel
            val lock = try { ch.tryLock() } catch (e: OverlappingFileLockException) {
                null // already held inside this JVM
            } catch (e: IOException) {
                raf.close(); return Result.Failed(d, e.message ?: e.javaClass.simpleName)
            }
            if (lock == null) { raf.close(); return Result.Busy(d) }
            return Result.Acquired(DataDirLock(d, raf, lock))
        }
    }
}
