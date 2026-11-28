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
}
