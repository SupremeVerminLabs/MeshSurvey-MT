package meshsurvey.core

import meshsurvey.core.store.DataDirLock
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Child process standing in for a recording app instance: takes the lock, reports, then waits to be killed. */
object LockHoldingInstance {
    @JvmStatic fun main(args: Array<String>) {
        val r = DataDirLock.tryAcquire(File(args[0]))
        println(if (r is DataDirLock.Result.Acquired) "LOCKED" else "NOT_LOCKED $r"); System.out.flush()
        // Pretend to record: keep writing a heartbeat file until killed.
        val beat = File(args[0], "heartbeat.txt")
        while (true) { beat.appendText("x"); Thread.sleep(50) }
    }
}

class DataDirLockTest {
    private fun tmp(name: String) = Files.createTempDirectory(name).toFile()

    private fun startHolder(dir: File): Process {
        val java = File(System.getProperty("java.home"), "bin/java").absolutePath
        val p = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), LockHoldingInstance::class.java.name, dir.absolutePath)
            .redirectErrorStream(true).start()
        // skip JVM noise such as "Picked up JAVA_TOOL_OPTIONS" on the merged stream
        val first = p.inputStream.bufferedReader().lineSequence().first { it.startsWith("LOCKED") || it.startsWith("NOT_LOCKED") }
        assertEquals("LOCKED", first)
        return p
    }

    @Test fun secondLaunchWhileFirstIsRecordingIsRefusedBeforeOpeningTheStore() {
        val dir = tmp("ms-lock-live")
        val first = startHolder(dir)
        try {
            var opened = false
            val r = DataDirLock.tryAcquire(dir)
            if (r is DataDirLock.Result.Acquired) opened = true // what Main would do next: open the store and run recovery
            assertIs<DataDirLock.Result.Busy>(r)
            assertTrue(!opened, "the second launch must not reach store open / recovery")
            assertTrue(first.isAlive, "the first instance keeps running")
        } finally { first.destroyForcibly().waitFor(10, TimeUnit.SECONDS) }
    }

    @Test fun lockIsReacquiredAfterTheHolderIsKilled() {
        val dir = tmp("ms-lock-death")
        val first = startHolder(dir)
        assertIs<DataDirLock.Result.Busy>(DataDirLock.tryAcquire(dir))
        first.destroyForcibly() // abrupt death: no shutdown hooks, no release() call
        assertTrue(first.waitFor(10, TimeUnit.SECONDS))
        // Windows can take a moment to drop a killed process's file lock after waitFor() returns (≈0.2 s on 2026-12-09)
        var r = DataDirLock.tryAcquire(dir)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (r !is DataDirLock.Result.Acquired && System.nanoTime() < deadline) { Thread.sleep(100); r = DataDirLock.tryAcquire(dir) }
        assertIs<DataDirLock.Result.Acquired>(r)
        r.lock.close()
    }

    @Test fun lockIsReacquiredAfterNormalExit() {
        val dir = tmp("ms-lock-exit")
        val a = DataDirLock.tryAcquire(dir)
        assertIs<DataDirLock.Result.Acquired>(a)
        assertIs<DataDirLock.Result.Busy>(DataDirLock.tryAcquire(dir), "same process, same folder")
        a.lock.close()
        assertTrue(!a.lock.isHeld)
        val b = DataDirLock.tryAcquire(dir)
        assertIs<DataDirLock.Result.Acquired>(b)
        b.lock.close()
    }

    @Test fun differentDataDirectoriesDoNotBlockEachOther() {
        val one = tmp("ms-lock-one"); val two = tmp("ms-lock-two")
        val holder = startHolder(one)
        try {
            val r = DataDirLock.tryAcquire(two)
            assertIs<DataDirLock.Result.Acquired>(r)
            r.lock.close()
        } finally { holder.destroyForcibly().waitFor(10, TimeUnit.SECONDS) }
    }

    @Test fun anotherSpellingOfTheSameFolderIsTheSameLock() {
        val dir = tmp("ms-lock-alias")
        File(dir, "sub").mkdirs()
        val a = DataDirLock.tryAcquire(dir)
        assertIs<DataDirLock.Result.Acquired>(a)
        try {
            assertIs<DataDirLock.Result.Busy>(DataDirLock.tryAcquire(File(dir, "sub/..")))
        } finally { a.lock.close() }
    }

    @Test fun missingFolderIsCreatedAndLocked() {
        val dir = File(tmp("ms-lock-new"), "fresh/home")
        val r = DataDirLock.tryAcquire(dir)
        assertIs<DataDirLock.Result.Acquired>(r)
        assertTrue(File(dir, DataDirLock.FILE_NAME).exists())
        r.lock.close()
    }

    @Test fun waitingAcquireGetsTheLockOnceTheHolderLetsGo() {
        val dir = kotlin.io.path.createTempDirectory("lockwait").toFile()
        val a = assertIs<DataDirLock.Result.Acquired>(DataDirLock.tryAcquire(dir))
        val t = Thread { Thread.sleep(600); a.lock.close() }.also { it.start() }
        val r = DataDirLock.acquireWaiting(dir, waitMs = 5_000, stepMs = 50)
        t.join()
        assertIs<DataDirLock.Result.Acquired>(r).lock.close()
        // a holder that never lets go is still refused once the wait is over
        val b = assertIs<DataDirLock.Result.Acquired>(DataDirLock.tryAcquire(dir))
        val t0 = System.nanoTime()
        assertIs<DataDirLock.Result.Busy>(DataDirLock.acquireWaiting(dir, waitMs = 300, stepMs = 50))
        kotlin.test.assertTrue(System.nanoTime() - t0 >= 300_000_000L)
        b.lock.close()
    }
}
