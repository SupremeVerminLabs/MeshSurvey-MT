package meshsurvey.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import meshsurvey.core.map.MbTiles
import meshsurvey.core.map.MbTilesCache
import meshsurvey.core.store.SqlDriver
import meshsurvey.core.store.SqlRow
import meshsurvey.core.testsupport.testDriver

class MbTilesCacheTest {
    @Test fun remembersAMissingSourceUntilItIsRetired() {
        var opens = 0
        val cache = MbTilesCache { opens++; null }
        assertNull(cache.tile("missing", 0, 0, 0))
        assertNull(cache.tile("missing", 1, 0, 0))
        assertEquals(1, opens)
        cache.retain(null)
        assertNull(cache.tile("missing", 0, 0, 0))
        assertEquals(2, opens)
    }

    @Test fun switchingSourcesWaitsForTheInFlightReadAndClosesTheOldDatabase() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val switchStarted = CountDownLatch(1)
        val closed = AtomicBoolean()
        val db = testDriver()
        val old = object : SqlDriver by db {
            override fun <T> query(sql: String, args: List<Any?>, map: (SqlRow) -> T): List<T> {
                if ("tile_data" in sql) {
                    entered.countDown()
                    check(release.await(5, SECONDS))
                }
                return db.query(sql, args, map)
            }

            override fun close() {
                closed.set(true)
                db.close()
            }
        }
        fun source(driver: SqlDriver, value: String): MbTiles {
            driver.execute("CREATE TABLE tiles(zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
            driver.execute("INSERT INTO tiles VALUES(0,0,0,X'$value')")
            return MbTiles(driver)
        }
        val cache = MbTilesCache { path -> if (path == "old") source(old, "01") else source(testDriver(), "02") }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val read = executor.submit<ByteArray?> { cache.tile("old", 0, 0, 0) }
            assertTrue(entered.await(5, SECONDS))
            val switched = executor.submit<ByteArray?> {
                switchStarted.countDown()
                cache.tile("new", 0, 0, 0)
            }
            assertTrue(switchStarted.await(5, SECONDS))
            assertFalse(closed.get())
            release.countDown()
            assertContentEquals(byteArrayOf(1), read.get(5, SECONDS))
            assertContentEquals(byteArrayOf(2), switched.get(5, SECONDS))
            assertTrue(closed.get())
            assertContentEquals(byteArrayOf(2), cache.tile("new", 0, 0, 0))
        } finally {
            release.countDown()
            executor.shutdownNow()
            cache.retain(null)
        }
    }
}
