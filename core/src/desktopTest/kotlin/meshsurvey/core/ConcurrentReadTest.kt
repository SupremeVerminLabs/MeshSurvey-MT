package meshsurvey.core

import meshsurvey.core.store.JdbcSqlDriver
import meshsurvey.core.store.ObsFilter
import meshsurvey.core.store.SqlStore
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The map and History read the database on a background thread while the radio loop writes: no errors, no torn reads. */
class ConcurrentReadTest {
    @Test fun backgroundReadsWhileWritingInTransactions() {
        val f = File.createTempFile("meshsurvey-conc", ".db").also { it.delete(); it.deleteOnExit() }
        val store = SqlStore(JdbcSqlDriver("jdbc:sqlite:${f.absolutePath}"))
        val err = AtomicReference<Throwable?>(null)
        val writer = thread {
            try {
                repeat(200) { i ->
                    store.transaction { repeat(5) { j -> store.insertObservation(PredictionTest.obs(45.0, -75.0, -100).copy(packetId = (i * 5 + j).toLong())) } }
                }
            } catch (t: Throwable) { err.set(t) }
        }
        val reader = thread {
            try {
                repeat(300) { val n = store.observations(ObsFilter()).size; check(n % 5 == 0) { "saw half a transaction: $n" } }
            } catch (t: Throwable) { err.set(t) }
        }
        writer.join(); reader.join()
        assertNull(err.get())
        assertEquals(1000, store.observations(ObsFilter()).size)
    }

    @Test fun aBackgroundReadDoesNotWaitForAnOpenTransaction() {
        val f = File.createTempFile("meshsurvey-conc2", ".db").also { it.delete(); it.deleteOnExit() }
        val store = SqlStore(JdbcSqlDriver("jdbc:sqlite:${f.absolutePath}"))
        store.insertObservation(PredictionTest.obs(45.0, -75.0, -100).copy(packetId = 1))
        val inTx = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        val writer = thread {
            store.transaction {
                store.insertObservation(PredictionTest.obs(45.0, -75.0, -100).copy(packetId = 2))
                assertEquals(2, store.observations(ObsFilter()).size)      // the writer sees its own uncommitted row
                inTx.countDown(); release.await()
            }
        }
        inTx.await()
        val seen = AtomicReference<Int?>(null)
        val reader = thread { seen.set(store.observations(ObsFilter()).size) }
        reader.join(5_000)
        val finished = !reader.isAlive
        release.countDown(); writer.join()
        kotlin.test.assertTrue(finished, "the read waited for the writer's transaction")
        assertEquals(1, seen.get())                                         // only committed rows
        assertEquals(2, store.observations(ObsFilter()).size)               // and the commit is visible right after
    }
}
