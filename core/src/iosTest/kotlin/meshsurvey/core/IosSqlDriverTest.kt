@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package meshsurvey.core

import meshsurvey.core.store.IosSqlDriver
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class IosSqlDriverTest {
    @Test
    fun rollbackAndReopenPreserveCommittedValues() {
        val path = "${NSTemporaryDirectory().trimEnd('/')}/meshsurvey-${NSUUID().UUIDString}.db"
        val value = "signal · \u0000 test"
        try {
            val first = IosSqlDriver(path)
            try {
                first.execute("CREATE TABLE sample(label TEXT, payload BLOB)")
                first.transaction {
                    first.insert("INSERT INTO sample VALUES (?,?)", listOf(value, byteArrayOf(0, -1)))
                }
                assertFailsWith<IllegalStateException> {
                    first.transaction<Unit> {
                        first.insert("INSERT INTO sample VALUES (?,?)", listOf("rolled back", ByteArray(0)))
                        error("abort transaction")
                    }
                }
            } finally { first.close() }
            val reopened = IosSqlDriver(path)
            try {
                val rows = reopened.query("SELECT label, payload FROM sample") { it.string(0) to it.blob(1) }
                assertEquals(1, rows.size)
                assertEquals(value, rows.single().first)
                assertContentEquals(byteArrayOf(0, -1), rows.single().second)
            } finally { reopened.close() }
        } finally {
            listOf(path, "$path-wal", "$path-shm").forEach { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
        }
    }
}
